package com.patchbrush.editor

import android.net.Uri
import android.util.Log
import core.document.DocumentBase
import core.document.Journal
import core.document.Step
import core.document.replay
import core.document.writeBase
import core.document.writeSaved
import core.document.writeStep
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "Patchbrush"

/** The folder of [RecoveryStore] in `noBackupFilesDir`. */
const val RECOVERY_FOLDER = "recovery"
private const val NEW = ".new"
private const val MAX_AGE_MS = 30 * 24 * 60 * 60 * 1000L

/**
 * Unsaved work, so that it survives when Android ends the process. Each open image has a file of
 * its own. Above `limitBytes` a file holds the flattened image without the history.
 */
class RecoveryStore(private val dir: File, private val limitBytes: Long = 256L shl 20) : UnsavedWorkStore {
    // Outlives the windows: the last step is still written when one closes.
    @OptIn(ExperimentalCoroutinesApi::class)
    private val thread = Dispatchers.IO.limitedParallelism(1)
    private val writer = CoroutineScope(SupervisorJob() + thread)

    /** Files of images that are open in this process. */
    private val inUse = mutableSetOf<File>()

    /** The unsaved work on `uri` that no window has open, or an empty file. */
    override suspend fun open(uri: Uri): Recovery = withContext(thread) {
        val old = System.currentTimeMillis() - MAX_AGE_MS
        val unused = synchronized(inUse) { dir.listFiles().orEmpty().filter { it !in inUse } }
        // A new file that the end of the process cut off is of no use.
        unused.filter { it.lastModified() < old || it.name.endsWith(NEW) }.forEach { it.delete() }
        val file = unused.filter { it.name.startsWith(uri.key) && it.exists() }.maxByOrNull { it.lastModified() }
            ?: File(dir, "${uri.key}-${UUID.randomUUID()}")
        synchronized(inUse) { inUse += file }
        Recovery(file, limitBytes, writer, thread) { synchronized(inUse) { inUse -= file } }
    }

    /** The image is gone, and with it what its steps belong to. */
    override suspend fun forget(uri: Uri) = withContext(thread) {
        synchronized(inUse) { dir.listFiles().orEmpty().filter { it !in inUse && it.name.startsWith(uri.key) } }.forEach { it.delete() }
    }

    private val Uri.key: String
        get() = MessageDigest.getInstance("SHA-256").digest(toString().toByteArray()).joinToString("") { "%02x".format(it) }
}

/** Writes the changes of one image as they happen. Pixels are copied at once, the file is written later. */
class Recovery(
    private val file: File, private val limitBytes: Long, private val writer: CoroutineScope,
    private val thread: CoroutineDispatcher, private val release: () -> Unit,
) : Journal<ImageSurface>, UnsavedWork {
    private lateinit var image: EditorImage
    private var openedWidth = 0
    private var openedHeight = 0
    private var bytes = 0L
    private var isClosed = false

    /** Too large for steps: the whole image is written after each change. */
    private var isFlat = false
    private val nextFlat = AtomicReference<DocumentBase<ImageSurface>?>()

    /** Only used by the writer. Null after a failure, until the next base. */
    private var out: DataOutputStream? = null
        set(value) {
            val old = field
            field = value
            old?.close()
        }

    @Volatile
    override var hasBase = false
        private set

    /** Follows `image` from now on. True when unsaved changes were brought back. */
    override suspend fun attach(image: EditorImage): Boolean {
        this.image = image
        openedWidth = image.document.width
        openedHeight = image.document.height
        val restored = withContext(thread) { file.exists() && restore() }
        image.document.journal = this
        return restored
    }

    private fun restore(): Boolean {
        val document = image.document
        val found = file.inputStream().buffered().use { input ->
            val size = DataInputStream(input)
            // With less memory than before the image was opened smaller, and the steps do not fit it.
            if (size.readInt() != openedWidth || size.readInt() != openedHeight) return false
            document.replay(input, image.limits.surfaces(document.original.colorSpace))
        } ?: return false
        image.savedMark = found.savedMark
        bytes = SIZE_BYTES + found.bytes
        RandomAccessFile(file, "rw").use { it.setLength(bytes) }
        out = DataOutputStream(FileOutputStream(file, true).buffered())
        hasBase = true
        document.layers.forEach { it.surface.reduce() }
        return document.historyMark() != image.savedMark
    }

    @Synchronized
    override fun start(base: () -> DocumentBase<ImageSurface>) = copying {
        val taken = base()
        bytes = taken.layers.sumOf { it.surface.bytes }
        isFlat = bytes > limitBytes
        hasBase = true
        if (isFlat) writeFlat() else image.savedMark.let { mark -> write { replaceFile(taken, mark) } }
    }

    @Synchronized
    override fun add(active: Int, step: () -> Step<ImageSurface>) = copying {
        if (isFlat) return@copying writeFlat()
        val taken = step()
        bytes += when (taken) {
            is Step.Pixels -> taken.changes.sumOf { it.pixels.size.toLong() }
            is Step.AddLayer -> taken.surface.bytes
            else -> 0
        }
        isFlat = bytes > limitBytes
        if (isFlat) writeFlat() else write { out?.run { writeStep(active, taken); flush() } }
    }

    /** The state with this mark is in a file. Later changes are still unsaved. */
    @Synchronized
    override fun saved(mark: Int) {
        if (!hasBase) return
        if (image.document.historyMark() == mark) return drop()
        // The flattened image is written with the next change.
        if (!isFlat) write { out?.run { writeSaved(mark); flush() } }
    }

    /** The changes are not wanted any more. */
    @Synchronized
    override fun discard() {
        drop()
        close()
    }

    /** The window is gone. What is not saved stays for the next one. */
    @Synchronized
    override fun close() {
        isClosed = true
        if (::image.isInitialized) image.document.journal = null
        write {
            try {
                out = null
            } finally {
                release()
            }
        }
    }

    private fun drop() {
        hasBase = false
        nextFlat.set(null)
        write {
            out = null
            file.delete()
        }
    }

    /** Several changes during one write need only the last image. */
    private fun writeFlat() {
        val base = image.document.flattened()
        val mark = image.savedMark
        nextFlat.set(base)
        write { if (nextFlat.compareAndSet(base, null)) replaceFile(base, mark) }
    }

    /** The old file stays until the new one is complete. */
    private fun replaceFile(base: DocumentBase<ImageSurface>, savedMark: Int) {
        out = null
        file.parentFile?.mkdirs()
        val new = File(file.path + NEW)
        val stream = DataOutputStream(new.outputStream().buffered())
        try {
            stream.writeInt(openedWidth)
            stream.writeInt(openedHeight)
            stream.writeBase(base, savedMark)
            stream.flush()
            if (!new.renameTo(file)) throw IOException("Could not replace $file")
        } catch (e: IOException) {
            stream.close()
            new.delete()
            throw e
        }
        out = stream
    }

    /** Closing writes what is left in the buffer, which can fail once more. */
    private fun dropStream() = try {
        out = null
    } catch (e: IOException) {
        Log.w(TAG, "Could not close the file of the unsaved changes", e)
    }

    /** Recovery must not stop the edit that it follows. The next change starts with a new base. */
    private fun copying(copy: () -> Unit) {
        // An edit can end after the window has closed.
        if (isClosed) return
        try {
            copy()
        } catch (e: OutOfMemoryError) {
            Log.w(TAG, "No memory to keep the unsaved changes", e)
            hasBase = false
        }
    }

    private fun write(action: () -> Unit) {
        writer.launch {
            try {
                action()
            } catch (e: IOException) {
                Log.w(TAG, "Could not keep the unsaved changes", e)
                hasBase = false
                dropStream()
            }
        }
    }

    private val ImageSurface.bytes get() = width * height * 4L

    private companion object {
        const val SIZE_BYTES = 8L
    }
}
