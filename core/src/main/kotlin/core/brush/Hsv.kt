package core.brush

import kotlin.math.floor
import kotlin.math.roundToInt

/** Hue in degrees from 0 to 360, saturation and value from 0 to 1, of an sRGB colour; alpha is left out. */
fun hsvOf(argb: Int): FloatArray {
    val r = argb shr 16 and 255
    val g = argb shr 8 and 255
    val b = argb and 255
    val max = maxOf(r, g, b)
    val delta = max - minOf(r, g, b)
    if (max == 0) return floatArrayOf(0f, 0f, 0f)
    val sixth = when {
        delta == 0 -> 0f
        r == max -> (g - b).toFloat() / delta
        g == max -> 2 + (b - r).toFloat() / delta
        else -> 4 + (r - g).toFloat() / delta
    }
    val hue = sixth * 60
    return floatArrayOf(if (hue < 0) hue + 360 else hue, delta.toFloat() / max, max / 255f)
}

/** The opaque sRGB colour of `hsv` as [hsvOf] gives it. */
fun argbOf(hsv: FloatArray): Int {
    val s = hsv[1].coerceIn(0f, 1f)
    val v = hsv[2].coerceIn(0f, 1f) * 255
    val level = v.roundToInt()
    if (s <= 0f) return rgb(level, level, level)
    val sixth = if (hsv[0] < 0 || hsv[0] >= 360) 0f else hsv[0] / 60
    val whole = floor(sixth).toInt()
    val part = sixth - whole
    val p = ((1 - s) * v).roundToInt()
    val q = ((1 - s * part) * v).roundToInt()
    val t = ((1 - s * (1 - part)) * v).roundToInt()
    return when (whole) {
        0 -> rgb(level, t, p)
        1 -> rgb(q, level, p)
        2 -> rgb(p, level, t)
        3 -> rgb(p, q, level)
        4 -> rgb(t, p, level)
        else -> rgb(level, p, q)
    }
}

private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
