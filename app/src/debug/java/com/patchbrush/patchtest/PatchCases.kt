package com.patchbrush.patchtest

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.net.Uri
import android.os.Debug
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import com.patchbrush.editor.BitmapSurface
import com.patchbrush.editor.ImageLimits
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.loadImage
import com.patchbrush.editor.toBitmap
import core.IntRect
import core.document.PixelChange
import core.document.layerPixels
import core.inpaint.FillRegion
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import core.inpaint.NotEnoughSurroundingsException
import core.inpaint.maskRegion
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import kotlin.math.max
import kotlin.math.min

private const val MASK_SUFFIX = ".mask.png"
private const val PREVIEW_SIDE = 1600
private const val SAMPLE_MS = 10L

/** `mask` is null when the folder has none for this photo. */
data class PatchCase(val name: String, val photo: Uri, val mask: Uri?)

/**
 * PNG files of the area of the fill before and after, scaled down when it is large. On disk, because
 * bitmaps in memory would count towards the native peak of the cases after this one.
 */
class Previews(val input: File, val mask: File, val result: File)

/** The peaks are those of the whole app while the fill ran. */
class Measured(val millis: Double, val javaBytes: Long, val nativeBytes: Long)

sealed interface CaseResult {
    val name: String

    class Done(
        override val name: String, val width: Int, val height: Int, val area: IntRect,
        val measured: Measured, val previews: Previews,
    ) : CaseResult

    class Failed(override val name: String, val reason: String) : CaseResult
}

/** Pairs name.jpg with name.mask.png, sorted by name. */
fun pairCases(files: Map<String, Uri>): List<PatchCase> = files.keys
    .filter { it.endsWith(".jpg", ignoreCase = true) }
    .map { it.dropLast(4) to files.getValue(it) }
    .map { (name, photo) -> PatchCase(name, photo, files[name + MASK_SUFFIX]) }
    .sortedBy { it.name }

suspend fun findCases(resolver: ContentResolver, folder: Uri): List<PatchCase> = withContext(Dispatchers.IO) {
    val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, DocumentsContract.getTreeDocumentId(folder))
    val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
    val cursor = resolver.query(children, columns, null, null, null) ?: throw IOException("The folder could not be read")
    pairCases(
        cursor.use {
            buildMap {
                while (it.moveToNext()) put(it.getString(1), DocumentsContract.buildDocumentUriUsingTree(folder, it.getString(0)))
            }
        },
    )
}

/** Writes the previews to `previewDir`. */
suspend fun runCase(
    resolver: ContentResolver,
    case: PatchCase,
    settings: ToolSettings,
    inpainter: Inpainter,
    previewDir: File,
    limits: ImageLimits = ImageLimits(),
): CaseResult = try {
    fillCase(resolver, case, settings, inpainter, previewDir, limits)
} catch (e: IOException) {
    CaseResult.Failed(case.name, e.message ?: "The files could not be read")
} catch (e: SecurityException) {
    CaseResult.Failed(case.name, e.message ?: "No access to the files")
} catch (e: NotEnoughSurroundingsException) {
    CaseResult.Failed(case.name, e.message ?: "Not enough surroundings")
} catch (_: OutOfMemoryError) {
    CaseResult.Failed(case.name, "Out of memory")
}

private suspend fun fillCase(
    resolver: ContentResolver,
    case: PatchCase,
    settings: ToolSettings,
    inpainter: Inpainter,
    previewDir: File,
    limits: ImageLimits,
): CaseResult = withContext(Dispatchers.Default) {
    val maskFile = case.mask ?: throw IOException("${case.name}$MASK_SUFFIX is missing")
    val image = loadImage(resolver, case.photo, limits = limits)
    val document = image.document
    try {
        val mask = loadImage(resolver, maskFile, limits = limits).let {
            try {
                if (it.width != image.width || it.height != image.height) {
                    throw IOException("The mask is ${it.width} x ${it.height}, the photo ${image.width} x ${image.height}")
                }
                whitePixels(it.document.original)
            } finally {
                it.document.original.recycle()
            }
        }
        var region: FillRegion? = null
        // The same steps as a fill in the editor.
        val measured = measure {
            val found = maskRegion(mask, document.width, document.height, settings.searchArea.marginFactor)
                ?: throw IOException("The mask has no white pixels")
            region = found
            val area = found.area
            val rgba = layerPixels(document.active, area)
            val filled = inpainter.fill(rgba, area.w, area.h, found.hole, InpaintOptions(settings.patchRadius))
            document.edit(listOf(PixelChange(area, filled)))
        }
        val (area, hole) = checkNotNull(region).let { it.area to it.hole }
        val previews = Previews(
            preview(document.original, area, File(previewDir, "${case.name}.input.png")),
            maskBitmap(hole, area).let {
                try {
                    preview(ImageSurface(BitmapSurface(it)), IntRect(0, 0, area.w, area.h), File(previewDir, "${case.name}.mask.png"))
                } finally {
                    it.recycle()
                }
            },
            preview(document.active.surface, area, File(previewDir, "${case.name}.result.png")),
        )
        CaseResult.Done(case.name, document.width, document.height, area, measured, previews)
    } finally {
        // Without this the next case would start with this photo still in native memory.
        document.original.recycle()
        document.active.surface.recycle()
    }
}

private suspend fun measure(block: suspend () -> Unit): Measured = coroutineScope {
    val runtime = Runtime.getRuntime()
    runtime.gc()
    var java = 0L
    var native = 0L
    fun sample() {
        java = max(java, runtime.totalMemory() - runtime.freeMemory())
        native = max(native, Debug.getNativeHeapAllocatedSize())
    }
    sample()
    val sampler = launch(Dispatchers.IO) {
        while (true) {
            sample()
            delay(SAMPLE_MS)
        }
    }
    val start = System.nanoTime()
    block()
    val millis = (System.nanoTime() - start) / 1e6
    sampler.cancelAndJoin()
    sample()
    Measured(millis, java, native)
}

private fun ImageSurface.recycle() = tiles.forEach { tile ->
    tile.surface.bitmap.recycle()
    (tile.surface as BitmapSurface).reduced.forEach { it.recycle() }
}

private fun whitePixels(mask: ImageSurface): ByteArray {
    val w = mask.width
    val out = ByteArray(w * mask.height)
    for (y in 0 until mask.height step 256) {
        val rgba = mask.read(IntRect(0, y, w, min(256, mask.height - y)))
        // Transparent pixels are black: the bytes are premultiplied.
        for (i in 0 until rgba.size / 4) if ((rgba[i * 4 + 1].toInt() and 255) > 127) out[y * w + i] = 1
    }
    return out
}

private fun maskBitmap(hole: ByteArray, area: IntRect): Bitmap =
    Bitmap.createBitmap(IntArray(hole.size) { if (hole[it].toInt() != 0) Color.WHITE else Color.BLACK }, area.w, area.h, Bitmap.Config.ARGB_8888)

private fun preview(surface: ImageSurface, area: IntRect, file: File): File {
    val scale = (PREVIEW_SIDE.toFloat() / max(area.w, area.h)).coerceAtMost(1f)
    val whole = surface.toBitmap(area)
    val part = Bitmap.createBitmap(whole, 0, 0, area.w, area.h, Matrix().apply { setScale(scale, scale) }, true)
    if (part !== whole) whole.recycle()
    try {
        file.outputStream().use { if (!part.compress(Bitmap.CompressFormat.PNG, 100, it)) throw IOException("The preview could not be written") }
    } finally {
        part.recycle()
    }
    return file
}
