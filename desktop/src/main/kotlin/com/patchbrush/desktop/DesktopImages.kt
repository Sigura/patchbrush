package com.patchbrush.desktop

import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.ImageFormat
import com.patchbrush.editor.ImageLimits
import com.patchbrush.editor.ImageOrigin
import com.patchbrush.editor.ImageSurface
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.Rendering
import com.patchbrush.editor.SkiaSurface
import com.patchbrush.editor.SkiaSurfaces
import com.patchbrush.editor.imageMimeTypes
import com.patchbrush.editor.logWarning
import core.IntRect
import core.document.TiledSurfaces
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.BlendMode
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Rect
import java.awt.Toolkit
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import javax.imageio.ImageIO
import kotlin.math.sqrt

/** An image file on the desktop. The app may replace it when the user may write to it. */
class DesktopSource(val file: File) : ImageOrigin {
    override val uri: PlatformUri = DesktopFile(file.path)
    override val name: String = file.name
    override val mimeType: String? = imageMimeTypes[file.extension.lowercase()]
    override var writable: Boolean = file.canWrite()
}

val PlatformUri.file: File get() = File((this as DesktopFile).path)

/** Decodes `file` into tiles, smaller than the file when it has more pixels than `limits` allow. */
suspend fun loadImage(file: File, limits: ImageLimits = ImageLimits()): EditorImage = withContext(Dispatchers.IO) {
    val image = Image.makeFromEncoded(file.readBytes())
    try {
        val pixels = image.width.toLong() * image.height
        val k = if (pixels > limits.pixels) sqrt(limits.pixels.toDouble() / pixels) else 1.0
        val w = maxOf(1, (image.width * k).toInt())
        val h = maxOf(1, (image.height * k).toInt())
        val opaque = image.imageInfo.colorAlphaType == ColorAlphaType.OPAQUE
        val surface = TiledSurfaces(SkiaSurfaces, limits.bitmap).create(w, h, opaque)
        val scaleX = image.width.toFloat() / w
        val scaleY = image.height.toFloat() / h
        Paint().use { paint ->
            for (tile in surface.tiles) {
                val a = tile.area
                val bitmap = (tile.surface as SkiaSurface).bitmap
                Canvas(bitmap).use {
                    it.drawImageRect(
                        image,
                        Rect.makeXYWH(a.x * scaleX, a.y * scaleY, a.w * scaleX, a.h * scaleY),
                        Rect.makeWH(a.w.toFloat(), a.h.toFloat()),
                        FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR),
                        paint,
                        true,
                    )
                }
                bitmap.notifyPixelsChanged()
            }
        }
        EditorImage(surface, image.width, image.height, DesktopSource(file), limits)
    } finally {
        image.close()
    }
}

private fun rgba(width: Int, height: Int) = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)

/** One bitmap for the whole surface, which the encoder takes. */
private fun ImageSurface.toBitmap(): Bitmap {
    if (tiles.size == 1) return (tiles[0].surface as SkiaSurface).bitmap
    val all = Bitmap()
    check(all.installPixels(rgba(width, height), read(IntRect(0, 0, width, height)), width * 4)) { "No bitmap of $width x $height" }
    return all
}

private fun Rendering.encode(): ByteArray {
    val bitmap = surface.toBitmap()
    // JPEG has no transparency and would show it as black.
    if (format == ImageFormat.JPEG) {
        Paint().use { white ->
            white.color = 0xFFFFFFFF.toInt()
            white.blendMode = BlendMode.DST_OVER
            Canvas(bitmap).use { it.drawPaint(white) }
        }
    }
    val encoded = Image.makeFromBitmap(bitmap).use {
        val as_ = when (format) {
            ImageFormat.PNG -> EncodedImageFormat.PNG
            ImageFormat.JPEG -> EncodedImageFormat.JPEG
            ImageFormat.WEBP -> EncodedImageFormat.WEBP
        }
        it.encodeToData(as_, quality)
    } ?: throw IOException("The image could not be encoded")
    return encoded.bytes
}

/** Writes beside `target` first, so a failed save leaves the file as it was. */
suspend fun saveImage(image: Rendering, target: File) = withContext(Dispatchers.IO) {
    val bytes = image.encode()
    val temp = File.createTempFile(".${target.name}", ".part", target.absoluteFile.parentFile)
    try {
        temp.writeBytes(bytes)
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    } finally {
        temp.delete()
    }
}

/** A PNG in `folder` for other apps to read. */
suspend fun exportImage(image: Rendering, folder: File): File = withContext(Dispatchers.IO) {
    folder.mkdirs()
    File(folder, image.name.substringBeforeLast('.') + ".png").also { it.writeBytes(image.encode()) }
}

private fun Rendering.toBufferedImage(): BufferedImage {
    val w = surface.width
    val h = surface.height
    val bytes = surface.read(IntRect(0, 0, w, h))
    val argb = IntArray(w * h) { i ->
        val p = i * 4
        (bytes[p + 3].toInt() and 255 shl 24) or (bytes[p].toInt() and 255 shl 16) or (bytes[p + 1].toInt() and 255 shl 8) or (bytes[p + 2].toInt() and 255)
    }
    return BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE).apply { setRGB(0, 0, w, h, argb, 0, w) }
}

private class ImageSelection(private val image: java.awt.Image) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
    override fun getTransferData(flavor: DataFlavor): Any = if (flavor == DataFlavor.imageFlavor) image else throw UnsupportedFlavorException(flavor)
}

suspend fun copyToClipboard(image: Rendering) {
    val picture = withContext(Dispatchers.Default) { image.toBufferedImage() }
    Toolkit.getDefaultToolkit().systemClipboard.setContents(ImageSelection(picture), null)
}

/**
 * The image on the clipboard as a file: the first image file copied in a file manager, or a pasted
 * picture written as a PNG into `folder`. Null when the clipboard holds neither.
 */
fun clipboardImage(folder: File): File? = Toolkit.getDefaultToolkit().systemClipboard.getContents(null)?.let { transferredImage(it, folder, "pasted") }

/** The first image file in `data`, or else its picture, written to `folder` as a PNG whose name starts with `name`. */
fun transferredImage(data: Transferable, folder: File, name: String): File? {
    val files = try {
        if (data.isDataFlavorSupported(DataFlavor.javaFileListFlavor)) data.getTransferData(DataFlavor.javaFileListFlavor) as List<*> else null
    } catch (_: UnsupportedFlavorException) {
        null
    } catch (e: IOException) {
        // The other app took the data back while it was read.
        logWarning("Could not read what was dropped or copied", e)
        null
    }
    files?.filterIsInstance<File>()?.firstOrNull { it.extension.lowercase() in imageMimeTypes }?.let { return it }
    val picture = try {
        if (data.isDataFlavorSupported(DataFlavor.imageFlavor)) data.getTransferData(DataFlavor.imageFlavor) as? java.awt.Image else null
    } catch (_: UnsupportedFlavorException) {
        null
    } catch (e: IOException) {
        // The other app took the data back while it was read.
        logWarning("Could not read what was dropped or copied", e)
        null
    } ?: return null
    val copy = BufferedImage(picture.getWidth(null), picture.getHeight(null), BufferedImage.TYPE_INT_ARGB)
    copy.createGraphics().apply { drawImage(picture, 0, 0, null); dispose() }
    folder.mkdirs()
    return File(folder, "$name-${System.currentTimeMillis()}.png").also { ImageIO.write(copy, "png", it) }
}
