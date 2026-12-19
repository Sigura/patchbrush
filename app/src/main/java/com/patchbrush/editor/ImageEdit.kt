package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import core.IntRect
import core.Point
import core.inpaint.FillRegion
import core.inpaint.Stroke
import core.inpaint.strokeRegions

/** A finished fill: the region and its new pixels, 4 bytes each. */
class FilledRegion(val region: FillRegion, val rgba: ByteArray)

/** One applied change. Keeps the old pixels of the changed rectangles. */
class ImageEdit(val image: EditorImage, areas: List<IntRect>, val wasDirty: Boolean) {
    private val before = areas.map { it to Bitmap.createBitmap(image.bitmap, it.x, it.y, it.w, it.h) }

    fun undo() {
        val canvas = Canvas(image.bitmap)
        val replace = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        for ((area, pixels) in before) canvas.drawBitmap(pixels, area.x.toFloat(), area.y.toFloat(), replace)
    }
}

/** What to fill in the bitmap for strokes painted in image coordinates. */
fun EditorImage.regionsOf(strokes: List<Stroke>, marginFactor: Double): List<FillRegion> {
    val k = bitmap.width.toDouble() / width
    val scaled = strokes.map { s -> Stroke(s.points.map { Point(it.x * k, it.y * k) }, s.diameter * k) }
    return strokeRegions(scaled, bitmap.width, bitmap.height, marginFactor)
}

fun Bitmap.rgba(area: IntRect): ByteArray {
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

/** Writes the rebuilt pixels and leaves all others as they are. */
fun Bitmap.write(filled: FilledRegion) {
    val area = filled.region.area
    val hole = filled.region.hole
    val rgba = filled.rgba
    fun channel(i: Int) = rgba[i].toInt() and 0xff
    val row = IntArray(area.w)
    for (y in 0 until area.h) {
        getPixels(row, 0, area.w, area.x, area.y + y, area.w, 1)
        for (x in 0 until area.w) {
            val i = y * area.w + x
            if (hole[i].toInt() == 0) continue
            row[x] = (channel(i * 4 + 3) shl 24) or (channel(i * 4) shl 16) or (channel(i * 4 + 1) shl 8) or channel(i * 4 + 2)
        }
        setPixels(row, 0, area.w, area.x, area.y + y, area.w, 1)
    }
}
