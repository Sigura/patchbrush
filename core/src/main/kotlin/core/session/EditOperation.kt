package core.session

import core.IntRect
import core.LRect
import core.document.EditDocument
import core.document.PixelSurface
import core.layer.cropResult
import core.layer.fitRatio
import core.layer.moveFrame

internal const val MAX_RATIO = 100

/** An edit of a whole document, in document pixels. */
sealed class EditOperation {
    /** Null when the operation can run on a document of this size. */
    abstract fun validate(width: Int, height: Int): EditError?

    internal abstract fun <S : PixelSurface> applyTo(document: EditDocument<S>)

    /** Cuts to a ratio, as large as possible and as close to the centre as the edges allow. Null means the middle. */
    data class CropToRatio(val ratioWidth: Int, val ratioHeight: Int, val centerX: Int? = null, val centerY: Int? = null) : EditOperation() {
        override fun validate(width: Int, height: Int): EditError? = when {
            ratioWidth !in 1..MAX_RATIO || ratioHeight !in 1..MAX_RATIO -> EditError.InvalidRatio()
            centerX != null && centerX !in 0 until width || centerY != null && centerY !in 0 until height -> EditError.PointOutside(width, height)
            else -> null
        }

        fun area(width: Int, height: Int): IntRect {
            val w = width.toDouble()
            val h = height.toDouble()
            val middle = fitRatio(LRect(0.0, 0.0, w, h), ratioWidth.toDouble() / ratioHeight)
            val frame = moveFrame(middle, (centerX ?: (w / 2)).toDouble() - w / 2, (centerY ?: (h / 2)).toDouble() - h / 2, w, h)
            return checkNotNull(cropResult(frame, 1, width, height))
        }

        override fun <S : PixelSurface> applyTo(document: EditDocument<S>) = document.crop(area(document.width, document.height))
    }
}
