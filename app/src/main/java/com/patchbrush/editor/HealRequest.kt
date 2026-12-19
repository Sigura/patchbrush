package com.patchbrush.editor

import android.graphics.Bitmap
import core.IntRect
import core.Point
import core.inpaint.contextRect
import core.mask.strokeBounds
import core.mask.strokeMask

/** The part of the bitmap around a stroke, ready for an Inpainter. */
class HealRequest(val area: IntRect, val rgba: ByteArray, val hole: ByteArray)

/** Returns null when the stroke covers no pixel of the image. */
fun healRequest(image: EditorImage, points: List<Point>, diameter: Double): HealRequest? {
    val bitmap = image.bitmap
    val k = bitmap.width.toDouble() / image.width
    val path = points.map { Point(it.x * k, it.y * k) }
    val bounds = strokeBounds(path, diameter * k, bitmap.width, bitmap.height) ?: return null
    val area = contextRect(bounds, bitmap.width, bitmap.height)
    val hole = strokeMask(path.map { Point(it.x - area.x, it.y - area.y) }, diameter * k, area.w, area.h)
    if (hole.all { it.toInt() == 0 }) return null
    return HealRequest(area, bitmap.rgba(area), hole)
}

private fun Bitmap.rgba(area: IntRect): ByteArray {
    val out = ByteArray(area.w * area.h * 4)
    val row = IntArray(area.w)
    var o = 0
    for (y in area.y until area.y + area.h) {
        getPixels(row, 0, area.w, area.x, y, area.w, 1)
        for (argb in row) {
            out[o++] = (argb shr 16).toByte()
            out[o++] = (argb shr 8).toByte()
            out[o++] = argb.toByte()
            out[o++] = (argb ushr 24).toByte()
        }
    }
    return out
}
