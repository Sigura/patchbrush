package core.document

import core.IntRect

class ArraySurface(override val width: Int, override val height: Int, value: (Int) -> Int = { it * 7 }) : PixelSurface {
    override val isOpaque get() = (3 until data.size step 4).all { data[it].toInt() == -1 }
    var writesUntilFailure = Int.MAX_VALUE
    val data = ByteArray(width * height * 4) { value(it).toByte() }

    override fun read(area: IntRect) = ByteArray(area.w * area.h * 4).also {
        for (y in 0 until area.h) {
            val from = ((area.y + y) * width + area.x) * 4
            data.copyInto(it, y * area.w * 4, from, from + area.w * 4)
        }
    }

    override fun write(area: IntRect, pixels: ByteArray) {
        if (writesUntilFailure-- == 0) throw OutOfMemoryError()
        for (y in 0 until area.h) {
            pixels.copyInto(data, ((area.y + y) * width + area.x) * 4, y * area.w * 4, (y + 1) * area.w * 4)
        }
    }
}

object ArraySurfaces : SurfaceFactory<ArraySurface> {
    override fun create(width: Int, height: Int, opaque: Boolean) = ArraySurface(width, height) { 0 }
    override fun copy(surface: ArraySurface) = ArraySurface(surface.width, surface.height) { surface.data[it].toInt() }
}
