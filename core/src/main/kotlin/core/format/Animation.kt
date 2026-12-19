package core.format

import java.io.DataInputStream
import java.io.EOFException
import java.io.InputStream

private const val PNG_SIGNATURE = -0x76afb1b8f2f5e5f6L
private const val MAX_HEADER_CHUNK = 16 shl 20

/** True for an animated WebP or PNG. Reads only the header. */
fun isAnimated(file: InputStream): Boolean {
    val input = DataInputStream(file)
    return try {
        val start = input.readLong()
        when {
            start == PNG_SIGNATURE -> hasAnimationChunk(input)
            start ushr 32 == tag("RIFF") -> {
                val extended = input.readInt().toLong() == tag("WEBP") && input.readInt().toLong() == tag("VP8X")
                input.readInt()
                extended && input.readUnsignedByte() and 2 != 0
            }
            else -> false
        }
    } catch (_: EOFException) {
        false
    }
}

/** An animated PNG has an acTL chunk before its first IDAT chunk. */
private fun hasAnimationChunk(input: DataInputStream): Boolean {
    while (true) {
        val length = input.readInt()
        val type = input.readInt().toLong()
        if (type == tag("acTL")) return true
        if (type == tag("IDAT") || length !in 0..MAX_HEADER_CHUNK) return false
        input.readFully(ByteArray(length + 4))
    }
}

private fun tag(name: String): Long = name.fold(0L) { sum, c -> sum shl 8 or c.code.toLong() }
