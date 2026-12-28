package com.patchbrush.desktop

import com.patchbrush.editor.ImageFormat
import com.patchbrush.editor.ImageLimits
import com.patchbrush.editor.Rendering
import core.IntRect
import core.document.SizeLimit
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import javax.imageio.ImageIO

class DesktopImagesTest {
    @get:Rule
    val folder = TemporaryFolder()

    private fun picture(w: Int, h: Int, argb: (Int, Int) -> Int): File {
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB)
        for (y in 0 until h) for (x in 0 until w) image.setRGB(x, y, argb(x, y))
        return folder.newFile("in.png").also { ImageIO.write(image, "png", it) }
    }

    private fun pixels(file: File): IntArray {
        val image = ImageIO.read(file)
        return image.getRGB(0, 0, image.width, image.height, null, 0, image.width)
    }

    @Test
    fun aPngComesBackWithTheSamePixelsAcrossTiles() = runBlocking {
        val input = picture(150, 90) { x, y -> (0xFF shl 24) or (x shl 16) or (y shl 8) or ((x + y) and 255) }
        val image = loadImage(input, ImageLimits(SizeLimit(64, 64L * 64), pixels = 1L shl 30))
        assertEquals(6, image.document.active.surface.tiles.size)
        val out = File(folder.root, "out.png")
        saveImage(Rendering(image.document.flatten(), "out.png", ImageFormat.PNG, 100, null), out)
        assertArrayEquals(pixels(input), pixels(out))
    }

    @Test
    fun aJpegHasWhiteWhereTheImageWasClear() = runBlocking {
        val image = loadImage(picture(16, 16) { _, _ -> 0 })
        val out = File(folder.root, "out.jpg")
        saveImage(Rendering(image.document.flatten(), "out.jpg", ImageFormat.JPEG, 95, null), out)
        assertEquals(0xFFFFFFFF.toInt(), ImageIO.read(out).getRGB(8, 8))
    }

    @Test
    fun anImageOverThePixelLimitOpensSmaller() = runBlocking {
        val image = loadImage(picture(400, 200) { _, _ -> 0xFF336699.toInt() }, ImageLimits(pixels = 20_000))
        assertEquals(200, image.document.width)
        assertEquals(100, image.document.height)
        val middle = image.document.active.surface.read(IntRect(100, 50, 1, 1))
        assertArrayEquals(byteArrayOf(0x33, 0x66, 0x99.toByte(), -1), middle)
    }

    @Test
    fun aDroppedPictureIsWrittenAsAPng() {
        val dropped = BufferedImage(3, 2, BufferedImage.TYPE_INT_ARGB).apply { setRGB(2, 1, 0xff00ff00.toInt()) }
        val data = object : Transferable {
            override fun getTransferDataFlavors() = arrayOf(DataFlavor.imageFlavor)
            override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.imageFlavor
            override fun getTransferData(flavor: DataFlavor): Any = dropped
        }
        val file = transferredImage(data, folder.root.resolve("dropped"), "dropped")!!
        assertTrue(file.name, file.name.startsWith("dropped-") && file.name.endsWith(".png"))
        val read = ImageIO.read(file)
        assertEquals(3, read.width)
        assertEquals(0xff00ff00.toInt(), read.getRGB(2, 1))
        assertEquals(0, read.getRGB(0, 0))
    }
}
