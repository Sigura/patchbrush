package com.patchbrush.editor

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.unit.IntSize
import core.LRect
import core.document.Layer
import core.IntRect
import core.Point
import core.document.EditDocument
import core.document.PixelSurface
import core.document.SizeLimit
import core.document.SurfaceFactory
import core.document.TiledSurface
import core.document.TiledSurfaces
import core.document.placedPixels
import core.inpaint.FillRegion
import core.inpaint.Stroke
import core.inpaint.strokeRegions
import core.mask.floodFill
import core.mask.maskOutline
import core.mask.polygonMask
import core.mask.rectMask
import core.view.ViewBounds
import core.view.ViewTransform
import kotlin.concurrent.Volatile
import kotlin.math.floor
import kotlin.math.roundToInt

/** The pixels of one tile: an Android bitmap, or a Skia bitmap on the desktop. */
interface PlatformSurface : PixelSurface {
    /** Makes surfaces of the same kind and colour space, so layers can exchange raw bytes. */
    val kind: SurfaceFactory<PlatformSurface>

    /** Replaces the pixels under `from`, placed with its top left corner at `x`, `y` of this surface. */
    fun copyFrom(from: PlatformSurface, x: Int, y: Int)
}

/** The pixels of a layer: one surface, or several side by side when the platform could not draw one. */
typealias ImageSurface = TiledSurface<PlatformSurface>

/** Where a file is: Android's `Uri`, or a [DesktopFile] on the desktop. */
expect abstract class PlatformUri {
    abstract override fun toString(): String
}

/** Draws the whole surface in its own pixels; `scale` is the size of one of them on the screen. */
expect fun DrawScope.drawSurface(surface: ImageSurface, scale: Float, smooth: Boolean = true)

/** Where an image came from. */
interface ImageOrigin {
    val uri: PlatformUri
    val name: String
    val mimeType: String?

    /** The app may replace the file. */
    var writable: Boolean

    /** Saving over the original writes here. */
    val target: PlatformUri get() = uri

    /** The platform can ask the user to allow replacing the file. */
    val mayAsk: Boolean get() = false
}

/** The name of the file at `uri`, where it has one. */
expect val PlatformUri.fileName: String?

/** Prepares drawing at any zoom. Slow for a new surface, so call it off the main thread. */
expect fun ImageSurface.reduce()

/** The three colour channels of an opaque sRGB colour as stored in this image. */
expect fun ImageSurface.components(argb: Int): IntArray

/** The average sRGB colour of a square of the active layer; null when it is transparent there. */
expect fun EditorImage.colorAt(p: Point, size: Int): Int?

/** Android refuses to draw bitmaps over 100 MB, which is 25 million pixels at 4 bytes each. */
const val MAX_PIXELS = 25_000_000L

/** The longest side of one surface that the platform can draw. */
expect fun maxBitmapSide(): Int

/** The most memory the Java heap may take. */
expect fun heapBytes(): Long

/** `bitmap` is for one surface that can be drawn, `pixels` for a whole image made of them. */
class ImageLimits(val bitmap: SizeLimit = SizeLimit(maxBitmapSide(), MAX_PIXELS), val pixels: Long = bitmap.pixels)

/** `openedWidth` and `openedHeight` are the real size of the file; `document` can be smaller. */
class EditorImage(
    background: ImageSurface,
    private val openedWidth: Int,
    private val openedHeight: Int,
    val source: ImageOrigin? = null,
    val limits: ImageLimits = ImageLimits(),
    /** The photo had a gain map, which an edit removes. */
    val isUltraHdr: Boolean = false,
) {
    val surfaces = TiledSurfaces(background.tiles[0].surface.kind, limits.bitmap)

    /** The background layer has no name: the UI shows a translated one. */
    val document = EditDocument(
        background, "", surfaces, heapBytes() / 4, SizeLimit(Int.MAX_VALUE, limits.pixels),
    )

    private val openedAs = document.width to document.height
    val openedPixels = document.width.toLong() * document.height
    private val scale = openedWidth.toDouble() / document.width
    private val isOpenedSize get() = document.width to document.height == openedAs

    /** The size at the resolution of the file. Image coordinates run up to it. */
    val width: Int get() = if (isOpenedSize) openedWidth else (document.width * scale).roundToInt()
    val height: Int get() = if (isOpenedSize) openedHeight else (document.height * scale).roundToInt()

    /** The device has too little memory for the image at its real size, so some detail is missing. */
    val isReduced = background.width != openedWidth || background.height != openedHeight

    /** The pixels of another image in the form the layers of this one have. */
    fun surfaceOf(other: ImageSurface): ImageSurface = surfaces.create(other.width, other.height).also {
        for (to in it.tiles) for (from in other.tiles) {
            to.surface.copyFrom(from.surface, from.area.x - to.area.x, from.area.y - to.area.y)
        }
    }

    /** The history state that is in a file. */
    @Volatile
    var savedMark = document.historyMark()
}

/** A painted path in image coordinates. With `varies`, each point has its own share of the diameter. */
class HealStroke(val diameter: Double, varies: Boolean = false, val layer: PenStroke? = null) {
    val points = mutableStateListOf<Point>()
    val shares = if (varies) mutableStateListOf<Double>() else null

    fun add(p: Point, share: Double) {
        points.add(p)
        shares?.add(share)
    }

    /** A pen that is pressed harder in place makes the last point wider. */
    fun widen(share: Double) {
        if (shares != null && share > shares.last()) shares[shares.lastIndex] = share
    }
}

/**
 * Selected pixels of the bitmap: one byte per pixel of `mask`, 1 where selected. `outline` holds
 * the border as segments, see [maskOutline].
 */
class Selection(val mask: ByteArray, val outline: IntArray) {
    /** Fills so far. Each one uses another seed, so pressing Fill again gives another result. */
    var fills = 0
}

/** Null when no pixel is selected. */
fun EditorImage.selection(mask: ByteArray): Selection? {
    val outline = maskOutline(mask, document.width, document.height)
    return if (outline.isEmpty()) null else Selection(mask, outline)
}

/** A shape being drawn to select an area, in image coordinates. */
sealed interface SelectionShape {
    fun mask(image: EditorImage): ByteArray
}

data class RectangleShape(val rect: LRect) : SelectionShape {
    override fun mask(image: EditorImage): ByteArray {
        val k = image.document.width.toDouble() / image.width
        return rectMask(image.document.width, image.document.height, LRect(rect.x * k, rect.y * k, rect.w * k, rect.h * k))
    }
}

class LassoShape : SelectionShape {
    val points = mutableStateListOf<Point>()

    override fun mask(image: EditorImage): ByteArray {
        val k = image.document.width.toDouble() / image.width
        return polygonMask(image.document.width, image.document.height, points.map { Point(it.x * k, it.y * k) })
    }
}

/** Everything around `at` in the active layer that has nearly the same colour. */
data class WandShape(val at: Point, val tolerance: Int) : SelectionShape {
    override fun mask(image: EditorImage): ByteArray {
        val document = image.document
        val k = document.width.toDouble() / image.width
        val layer = document.active
        return floodFill(document.width, document.height, floor(at.x * k).toInt(), floor(at.y * k).toInt(), tolerance) { placedPixels(layer, it) }
    }
}

/** A pen stroke that a front buffer shows before the canvas does, on devices that have one. */
interface PenStroke {
    /** The front buffer has shown some of it. */
    val isShown: Boolean

    /** Shows `area` of the document, which the stroke has just changed, in the front buffer. */
    fun paint(layers: List<Layer<ImageSurface>>, area: IntRect, inputTime: Long)

    /** Shows the Heal mask of `stroke` in `color`. */
    fun mask(stroke: HealStroke, color: Int, inputTime: Long)

    /** Puts what was painted on the screen. */
    fun show()

    /** The stroke is in the document, so the front buffer can let the canvas show it. */
    fun end()
}

/** Shows the strokes of a pen before the window does. */
interface PenLayer {
    /** A pen stroke is on it. */
    val isDrawing: Boolean

    /** Null when the stroke has to be drawn the normal way. */
    fun start(): PenStroke?
}

/** Measures how long the stroke takes from the pen event to the screen. Only a debug activity sets one. */
interface StrokeTiming {
    /** False draws all strokes the way devices without a front buffer do. */
    val usesLayer: Boolean

    /** The window is about to draw what the event of `inputTime` has changed. */
    fun onWindow(inputTime: Long)

    /** The front buffer has drawn it. */
    fun onLayer(inputTime: Long)
}

/** The zoom and position of the canvas, kept while the window is recreated. */
data class ViewState(val fitted: Boolean, val view: ViewTransform, val size: IntSize)

/** How much one wheel step or key press zooms. */
const val ZOOM_STEP = 1.15f

/** Pointer position in canvas pixels; `touch` is true while a finger covers it. */
data class BrushCursor(val x: Float, val y: Float, val touch: Boolean)

/** What the canvas shows. Lives in the ViewModel, so it outlives layout changes and rotation. */
@Stable
class CanvasState {
    var image by mutableStateOf<EditorImage?>(null)
        private set
    var view by mutableStateOf(ViewTransform(1.0, 0.0, 0.0))
        private set

    /** Goes up whenever the pixels or the image change. */
    var revision by mutableIntStateOf(0)
        private set

    /** The stroke being painted. */
    var stroke by mutableStateOf<HealStroke?>(null)

    /** Finished strokes that wait for a fill or are being filled. */
    val mask = mutableStateListOf<HealStroke>()

    /** The strokes of the last Heal fill, for filling the same place again. */
    var lastPatch by mutableStateOf<List<Stroke>?>(null)
    var selection by mutableStateOf<Selection?>(null)

    /** The selection shape being drawn. */
    var dragged by mutableStateOf<SelectionShape?>(null)

    /** Where the clone stamp copies from, in image coordinates. */
    var cloneSource by mutableStateOf<Point?>(null)

    /** Where the clone source was last set, for going back to it. */
    var cloneSet by mutableStateOf<Point?>(null)

    /** True while a finger, the pen or a mouse button is down on the canvas. */
    var touched by mutableStateOf(false)
    var cursor by mutableStateOf<BrushCursor?>(null)

    /** The line that the Line tool is dragging, from its start to the pointer, in image coordinates. */
    var line by mutableStateOf<Pair<Point, Point>?>(null)

    /** The colour under the pointer while a colour is picked; null where the layer is transparent. */
    var sampled by mutableStateOf<Int?>(null)

    /** Where Shift + drag started; the brush outline stays there while the size changes. */
    var sizingAt by mutableStateOf<Offset?>(null)
    var comparing by mutableStateOf(false)

    /** Where a remote works on the canvas, in canvas pixels; null while its arrows move the focus. */
    var pointer by mutableStateOf<Offset?>(null)
    var pointerDown by mutableStateOf(false)

    /** The crop frame in document pixels, while the crop tool is in use. */
    var crop by mutableStateOf<LRect?>(null)

    /** A pen touched or hovered over the canvas since the app was started. */
    var penSeen by mutableStateOf(false)

    /** A mouse moved over the canvas since the app was started. */
    var mouseSeen by mutableStateOf(false)

    /** The middle button, Space + drag or a trackpad swipe is moving the image. */
    var panning by mutableStateOf(false)

    /** A finger, pen or mouse is drawing or dragging on the image. */
    var drawing by mutableStateOf(false)

    /** Only the image shows, without bars or panes. */
    var fullScreen by mutableStateOf(false)

    /** The newest pointer that went down is a pen. */
    var penDown = false

    /** Shows the stroke of a pen early. Null until a pen was seen, and on devices that cannot do it. */
    var layer: PenLayer? = null
    var timing: StrokeTiming? = null

    /** When the newest touch event happened, by the uptime clock. */
    var inputTime = 0L

    /** Where the active layer is shown while it is dragged, in document pixels. */
    var movedTo by mutableStateOf<LRect?>(null)

    /** Half the size of a handle, in canvas pixels. */
    var handleReach = 24f

    /** Pixels per dp of the display the window is on. */
    var density = 1f

    private var geometry = 0

    private var size = IntSize.Zero

    /** True until the user zooms or pans: the image then follows the window size. */
    private var fitted = true

    private fun bounds(size: IntSize): ViewBounds? {
        val i = image ?: return null
        if (size.width == 0 || size.height == 0) return null
        return ViewBounds(i.width.toDouble(), i.height.toDouble(), size.width.toDouble(), size.height.toDouble())
    }

    /** `saved` is a view stored by [viewState] for the same image. */
    fun show(image: EditorImage, saved: ViewState? = null) {
        this.image = image
        geometry = image.document.geometry
        crop = null
        movedTo = null
        revision++
        stroke = null
        mask.clear()
        lastPatch = null
        selection = null
        dragged = null
        cloneSource = null
        cloneSet = null
        fitted = true
        if (saved == null) {
            bounds(size)?.let { view = it.fit }
            return
        }
        val current = size
        fitted = saved.fitted
        view = saved.view
        size = saved.size
        if (current != IntSize.Zero) resize(current)
    }

    fun close() {
        image = null
        crop = null
        movedTo = null
        selection = null
        comparing = false
        revision++
    }

    /** Call after every change of the document. After a crop or a turn nothing drawn on it fits any more. */
    fun pixelsChanged() {
        revision++
        val now = image?.document?.geometry ?: return
        if (now == geometry) return
        geometry = now
        mask.clear()
        lastPatch = null
        selection = null
        cloneSource = null
        cloneSet = null
        crop = null
        fitted = true
        bounds(this.size)?.let { view = it.fit }
    }

    fun viewState() = ViewState(fitted, view, size)

    fun resize(newSize: IntSize) {
        if (newSize.width == 0 || newSize.height == 0) return
        val old = bounds(size)
        size = newSize
        val now = bounds(newSize) ?: return
        view = if (fitted || old == null) now.fit else now.resizedFrom(old, view, KEEP_VISIBLE)
    }

    /** Zooms around the middle of the canvas unless another point is given. */
    fun zoomBy(factor: Float, focusX: Float = size.width / 2f, focusY: Float = size.height / 2f, panX: Float = 0f, panY: Float = 0f) {
        val b = bounds(size) ?: return
        fitted = false
        view = b.zoom(view, factor.toDouble(), Point(focusX.toDouble(), focusY.toDouble()), panX.toDouble(), panY.toDouble(), KEEP_VISIBLE)
    }

    fun panBy(dx: Float, dy: Float) = zoomBy(1f, 0f, 0f, dx, dy)

    /** Leaves a finger or a mouse button that is down alone. */
    fun releasePointer() {
        if (!pointerDown) return
        pointerDown = false
        touched = false
    }

    fun showPointer() {
        pointer = Offset(size.width / 2f, size.height / 2f)
    }

    /** Past the edge of the canvas the image moves instead, as far as there is more of it. */
    fun movePointer(by: Offset) {
        val to = (pointer ?: return) + by
        pointer = Offset(to.x.coerceIn(0f, size.width.toFloat()), to.y.coerceIn(0f, size.height.toFloat()))
        val pushed = bounds(size)?.pushed(view, Point(to.x.toDouble(), to.y.toDouble())) ?: return
        if (pushed == view) return
        fitted = false
        view = pushed
    }

    /** Switches between the whole image and 100% around the given point. */
    fun toggleFit(focusX: Float, focusY: Float) {
        if (fitted) zoomBy((1 / view.scale).toFloat(), focusX, focusY) else fit()
    }

    fun fit() {
        view = bounds(size)?.fit ?: return
        fitted = true
    }

    fun toImage(x: Float, y: Float): Point = view.toImage(Point(x.toDouble(), y.toDouble()))

    private companion object {
        /** Screen pixels of the image that always stay in view. */
        const val KEEP_VISIBLE = 96.0
    }
}

enum class ImageFormat(val mimeType: String, val extension: String) {
    PNG("image/png", "png"),
    JPEG("image/jpeg", "jpg"),
    WEBP("image/webp", "webp"),
}

/** Formats the app cannot write, such as HEIC, become JPEG, or PNG when they have transparency. */
val EditorImage.format: ImageFormat
    get() = ImageFormat.entries.find { it.mimeType == source?.mimeType }
        ?: if (document.isOpaque) ImageFormat.JPEG else ImageFormat.PNG

val EditorImage.keepsFormat: Boolean get() = !isReduced && source?.mimeType == format.mimeType

/** False when saving would replace the file with another format or with a smaller image. */
val EditorImage.canReplaceSource: Boolean get() = keepsFormat && source?.writable == true

/** What to fill in the active layer, whose box is `box`, for strokes painted in image coordinates. */
fun EditorImage.regionsOf(strokes: List<Stroke>, box: IntRect, marginFactor: Double): List<FillRegion> {
    val k = document.width.toDouble() / width
    val scaled = strokes.map { s -> Stroke(s.points.map { Point(it.x * k - box.x, it.y * k - box.y) }, s.diameter * k, s.shares) }
    return strokeRegions(scaled, box.w, box.h, marginFactor)
}

/** Like [canReplaceSource], once the user has allowed it. */
val EditorImage.canAskToReplaceSource: Boolean get() = keepsFormat && source?.mayAsk == true
