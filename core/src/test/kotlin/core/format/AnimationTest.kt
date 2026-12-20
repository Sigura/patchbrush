package core.format

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AnimationTest {
    private fun text(s: String) = s.toByteArray(Charsets.ISO_8859_1)

    private fun chunk(type: String, size: Int) = byteArrayOf(0, 0, 0, size.toByte()) + text(type) + ByteArray(size + 4)

    private val signature = text("\u0089PNG\r\n\u001a\n")

    private fun webp(chunk: String, flags: Int) = text("RIFF") + ByteArray(4) + text("WEBP") + text(chunk) + byteArrayOf(10, 0, 0, 0, flags.toByte()) + ByteArray(9)

    @Test
    fun animatedFilesAreRecognisedByTheirHeader() {
        assertTrue(isAnimated((signature + chunk("IHDR", 13) + chunk("acTL", 8) + chunk("IDAT", 5)).inputStream()))
        assertTrue(isAnimated(webp("VP8X", 0x12).inputStream()))
    }

    @Test
    fun stillAndOtherFilesAreNot() {
        assertFalse(isAnimated((signature + chunk("IHDR", 13) + chunk("IDAT", 5) + chunk("acTL", 8)).inputStream()))
        assertFalse(isAnimated(webp("VP8X", 0x10).inputStream()))
        assertFalse(isAnimated(webp("VP8 ", 0x02).inputStream()))
        assertFalse(isAnimated(byteArrayOf(-1, -40, -1).inputStream()))
        assertFalse(isAnimated(ByteArray(40).inputStream()))
    }
}
