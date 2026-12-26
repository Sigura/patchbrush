package com.patchbrush.desktop

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import core.IntRect
import core.document.EditDocument
import core.document.PixelSurface
import core.document.SurfaceFactory
import core.document.composite
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import java.io.File
import org.jetbrains.skia.Image as SkiaImage

/** Premultiplied RGBA bytes, row-major, as `core` reads and writes them. */
private class ArraySurface(override val width: Int, override val height: Int, val data: ByteArray = ByteArray(width * height * 4)) :
    PixelSurface {
    override fun read(area: IntRect) = ByteArray(area.w * area.h * 4).also {
        for (y in 0 until area.h) {
            val from = ((area.y + y) * width + area.x) * 4
            data.copyInto(it, y * area.w * 4, from, from + area.w * 4)
        }
    }

    override fun write(area: IntRect, pixels: ByteArray) {
        for (y in 0 until area.h) {
            pixels.copyInto(data, ((area.y + y) * width + area.x) * 4, y * area.w * 4, (y + 1) * area.w * 4)
        }
    }
}

private object ArraySurfaces : SurfaceFactory<ArraySurface> {
    override fun create(width: Int, height: Int, opaque: Boolean) = ArraySurface(width, height)
    override fun copy(surface: ArraySurface) = ArraySurface(surface.width, surface.height, surface.data.copyOf())
}

private fun rgbaInfo(width: Int, height: Int) = ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.PREMUL)

private fun decode(file: File): ArraySurface {
    val image = SkiaImage.makeFromEncoded(file.readBytes())
    val bitmap = Bitmap()
    bitmap.allocPixels(rgbaInfo(image.width, image.height))
    check(image.readPixels(bitmap)) { "Could not read the pixels of $file" }
    val pixels = checkNotNull(bitmap.readPixels()) { "Could not read the pixels of $file" }
    return ArraySurface(image.width, image.height, pixels)
}

private fun shown(file: File): ImageBitmap {
    val document = EditDocument(decode(file), file.name, ArraySurfaces, Runtime.getRuntime().maxMemory() / 4)
    val pixels = composite(document.layers, IntRect(0, 0, document.width, document.height))
    return SkiaImage.makeRaster(rgbaInfo(document.width, document.height), pixels, document.width * 4).toComposeImageBitmap()
}

private sealed interface Loading {
    data object Busy : Loading
    data class Done(val image: ImageBitmap) : Loading
    data class Failed(val message: String) : Loading
}

@Composable
private fun Viewer(path: String?) {
    val state by produceState<Loading>(Loading.Busy, path) {
        value = if (path == null) {
            Loading.Failed("Pass the path of an image as the first argument.")
        } else {
            withContext(Dispatchers.Default) {
                runCatching { Loading.Done(shown(File(path))) }.getOrElse { Loading.Failed("Could not open $path: ${it.message}") }
            }
        }
    }
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        when (val s = state) {
            Loading.Busy -> Text("Opening…")
            is Loading.Done -> Image(s.image, contentDescription = path, modifier = Modifier.fillMaxSize())
            is Loading.Failed -> Text(s.message)
        }
    }
}

fun main(args: Array<String>) = application {
    val path = args.firstOrNull()
    Window(onCloseRequest = ::exitApplication, title = path?.let { "${File(it).name} — Patchbrush" } ?: "Patchbrush") {
        MaterialTheme {
            Surface(Modifier.fillMaxSize()) { Viewer(path) }
        }
    }
}
