package core.session

import core.document.EditDocument
import core.document.PixelSurface

internal const val IDLE_MINUTES = 10

/** An image file that is open for editing. */
interface ImageFile<S : PixelSurface> {
    val document: EditDocument<S>
    val mimeType: String

    /** Whether [save] can write over the file the image came from. */
    val canOverwrite: Boolean

    /** The file is an Ultra HDR photo, which is saved in standard range. */
    val losesHdr: Boolean

    /** Writes what is visible to `target`, or over the original when it is null. Throws [EditError]. */
    suspend fun save(target: String?): SavedFile
}

/** `mimeType` differs from the one of the opened file when the app cannot write that format. */
data class SavedFile(val uri: String, val mimeType: String, val bytes: Long)

data class DocumentInfo(
    val id: String,
    val width: Int,
    val height: Int,
    val mimeType: String,
    val canOverwrite: Boolean,
    val losesHdr: Boolean,
    /** Since the image was opened, oldest first. */
    val edits: List<EditOperation>,
    val hasUnsavedChanges: Boolean,
)

/**
 * Edits images without a window. Every function throws [EditError] when it cannot do its work.
 * Calls must not overlap, and edits run on the thread of the caller.
 *
 * `openFile` gets a URI and the pixels that the open documents already hold. `now` is in milliseconds.
 */
class EditSession<S : PixelSurface>(
    private val openFile: suspend (uri: String, heldPixels: Long) -> ImageFile<S>,
    private val newId: () -> String,
    private val now: () -> Long,
) {
    private inner class Open(val file: ImageFile<S>) {
        val edits = mutableListOf<EditOperation>()
        val pixels = file.document.run { width.toLong() * height }
        var savedMark = file.document.historyMark()
        var lastUse = now()
    }

    private val documents = mutableMapOf<String, Open>()

    suspend fun open(uri: String): DocumentInfo {
        closeIdle()
        if (documents.size >= MAX_DOCUMENTS) throw EditError.TooManyDocuments(MAX_DOCUMENTS)
        val file = withMemory { openFile(uri, documents.values.sumOf { it.pixels }) }
        val id = newId()
        documents[id] = Open(file)
        return info(id, documents.getValue(id))
    }

    suspend fun describe(id: String): DocumentInfo = use(id) { info(id, it) }

    suspend fun apply(id: String, operation: EditOperation): DocumentInfo = use(id) {
        val document = it.file.document
        operation.validate(document.width, document.height)?.let { error -> throw error }
        val before = document.historyMark()
        operation.applyTo(document)
        if (document.historyMark() != before) it.edits += operation
        info(id, it)
    }

    suspend fun save(id: String, target: String? = null): SavedFile = use(id) {
        val mark = it.file.document.historyMark()
        it.file.save(target).also { _ -> it.savedMark = mark }
    }

    /** Drops the documents that nobody has used for [IDLE_MINUTES], with their unsaved edits. */
    fun closeIdle() {
        documents.values.removeAll { now() - it.lastUse >= IDLE_MS }
    }

    /** When [closeIdle] has the next document to drop, in the time of `now`. Null while none is open. */
    fun nextCloseAt(): Long? = documents.values.minOfOrNull { it.lastUse }?.plus(IDLE_MS)

    private suspend fun <T> use(id: String, action: suspend (Open) -> T): T {
        closeIdle()
        val open = documents[id] ?: throw EditError.UnknownDocument(id)
        try {
            return withMemory { action(open) }
        } finally {
            open.lastUse = now()
        }
    }

    private suspend fun <T> withMemory(action: suspend () -> T): T = try {
        action()
    } catch (e: OutOfMemoryError) {
        throw EditError.OutOfMemory(e)
    }

    private fun info(id: String, open: Open) = open.file.document.run {
        DocumentInfo(id, width, height, open.file.mimeType, open.file.canOverwrite, open.file.losesHdr, open.edits.toList(), historyMark() != open.savedMark)
    }

    private companion object {
        const val MAX_DOCUMENTS = 2
        const val IDLE_MS = IDLE_MINUTES * 60_000L
    }
}
