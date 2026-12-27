package com.patchbrush.editor

import androidx.compose.ui.unit.IntSize
import core.IntRect
import core.document.SizeLimit
import core.document.SurfaceFactory
import core.document.TiledSurfaces
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** RGBA bytes on the Java heap, as no platform keeps them. */
private class ByteSurface(override val width: Int, override val height: Int) : PlatformSurface {
    val pixels = ByteArray(width * height * 4)
    override val kind: SurfaceFactory<PlatformSurface> get() = ByteSurfaces

    override fun read(area: IntRect) = ByteArray(area.w * area.h * 4).also { out ->
        for (y in 0 until area.h) pixels.copyInto(out, y * area.w * 4, ((area.y + y) * width + area.x) * 4, ((area.y + y) * width + area.x + area.w) * 4)
    }

    override fun write(area: IntRect, pixels: ByteArray) {
        for (y in 0 until area.h) pixels.copyInto(this.pixels, ((area.y + y) * width + area.x) * 4, y * area.w * 4, (y + 1) * area.w * 4)
    }

    override fun copyFrom(from: PlatformSurface, x: Int, y: Int) {
        val left = maxOf(0, x)
        val top = maxOf(0, y)
        val right = minOf(width, x + from.width)
        val bottom = minOf(height, y + from.height)
        if (left >= right || top >= bottom) return
        write(IntRect(left, top, right - left, bottom - top), from.read(IntRect(left - x, top - y, right - left, bottom - top)))
    }
}

private object ByteSurfaces : SurfaceFactory<PlatformSurface> {
    override fun create(width: Int, height: Int, opaque: Boolean): PlatformSurface = ByteSurface(width, height)

    override fun copy(surface: PlatformSurface): PlatformSurface = ByteSurface(surface.width, surface.height).also {
        it.write(IntRect(0, 0, surface.width, surface.height), surface.read(IntRect(0, 0, surface.width, surface.height)))
    }
}

class CanvasStateTest {
    private val whole = IntRect(0, 0, 250, 50)

    /** Opaque, so that every byte is a valid premultiplied colour. */
    private fun pattern() = ByteArray(whole.w * whole.h * 4) { if (it % 4 == 3) -1 else it.toByte() }

    private fun image(tileSide: Int, surfaces: SurfaceFactory<PlatformSurface> = ByteSurfaces): EditorImage {
        val background = TiledSurfaces(surfaces, SizeLimit(tileSide, Long.MAX_VALUE)).create(whole.w, whole.h)
        background.write(whole, pattern())
        return EditorImage(background, whole.w, whole.h, limits = ImageLimits(SizeLimit(tileSide, Long.MAX_VALUE)))
    }

    @Test
    fun anotherImageIsCopiedIntoTheTilesOfThisOne() {
        val other = image(tileSide = 100).document.layers[0].surface
        val copy = image(tileSide = 64).surfaceOf(other)
        assertEquals(4, copy.tiles.size)
        assertArrayEquals(pattern(), copy.read(whole))
    }

    @Test
    fun skiaSurfacesKeepTheBytesTheyAreGiven() {
        val other = image(tileSide = 100, SkiaSurfaces).document.layers[0].surface
        assertArrayEquals(pattern(), other.read(whole))
        val copy = image(tileSide = 64, SkiaSurfaces).surfaceOf(other)
        assertArrayEquals(pattern(), copy.read(whole))
    }

    @Test
    fun theViewComesBackForTheSameImage() {
        val image = image(tileSide = 100)
        val canvas = CanvasState()
        canvas.resize(IntSize(800, 600))
        canvas.show(image)
        canvas.zoomBy(2f, 100f, 100f)
        val saved = canvas.viewState()

        val again = CanvasState()
        again.resize(IntSize(800, 600))
        again.show(image, saved)
        assertEquals(saved, again.viewState())
        assertNull(again.selection)
    }
}
