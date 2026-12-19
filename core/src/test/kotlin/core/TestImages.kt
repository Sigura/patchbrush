package core

fun image(w: Int, h: Int, px: (x: Int, y: Int) -> IntArray): ByteArray {
    val d = ByteArray(w * h * 4)
    for (y in 0 until h) for (x in 0 until w) px(x, y).forEachIndexed { c, v -> d[(y * w + x) * 4 + c] = v.toByte() }
    return d
}

fun rows(m: ByteArray, w: Int): List<String> = m.toList().chunked(w).map { it.joinToString("") }
