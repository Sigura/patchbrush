package com.patchbrush.editor

import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Canvas as NativeCanvas
import android.graphics.Color as NativeColor
import android.graphics.ColorSpace
import android.graphics.Paint
import android.graphics.PorterDuff
import android.os.Build
import android.view.MotionEvent
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.annotation.RequiresApi
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asAndroidPath
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.graphics.lowlatency.LowLatencyCanvasView
import androidx.graphics.surface.SurfaceControlCompat
import androidx.input.motionprediction.MotionEventPredictor
import core.IntRect
import core.LRect
import core.Point
import core.brush.strokeBounds
import core.document.Layer
import core.intersect
import core.layer.intersectRect
import core.layer.unionRect
import core.view.ViewTransform
import core.view.surfacePart
import java.util.concurrent.ConcurrentLinkedQueue
import kotlinx.coroutines.flow.drop

/** Reduced copies go down to 1/32. */
private const val PART_STEP = 32

/** What [StrokeLayer] draws on: a buffer over the window that keeps its content and is on the screen at once. */
interface FrontBuffer {
    val isReady: Boolean

    /** Calls [StrokeLayer.draw] soon, on a thread of its own. */
    fun render()

    /** Empties and hides the buffer. */
    fun clear()

    /** Runs `action` on the main thread when the window has drawn what it shows now. */
    fun afterWindowFrame(action: () -> Unit)

    /** Takes every event of a pen on the canvas. */
    fun record(event: MotionEvent) = Unit

    /** Where the pen is expected to be by the next frame. */
    fun ahead(): Ahead? = null
}

/** Screen pixels from the newest position of the pen, and its pressure there. */
class Ahead(val dx: Float, val dy: Float, val pressure: Float)

/** Measures how long the stroke takes from the pen event to the screen. Only a debug activity sets one. */
interface StrokeTiming {
    /** False draws all strokes the way devices without a front buffer do. */
    val usesLayer: Boolean

    /** The window is about to draw what the event of `inputTime` has changed. */
    fun onWindow(inputTime: Long)

    /** The front buffer has drawn it. */
    fun onLayer(inputTime: Long)
}

/**
 * Shows the stroke of a pen before the window does. Meanwhile the window is not drawn again, which for
 * a large photo would copy all of it to the graphics memory. When the pen is lifted, the window draws
 * the result and the layer is emptied.
 */
class StrokeLayer(private val canvas: CanvasState, private val front: FrontBuffer) {
    private class Drawing(val stroke: LayerStroke, val inputTime: Long, val draw: (NativeCanvas) -> Unit)

    private val waiting = ConcurrentLinkedQueue<Drawing>()

    /** Strokes that were started and are not finished in the document yet. */
    private var running = 0
    private var newest: LayerStroke? = null

    /** Shows through where the document is transparent. */
    @Volatile
    var background = NativeColor.BLACK

    /** The event behind what was drawn last. */
    @Volatile
    var drawnInputTime = 0L
        private set

    val isDrawing get() = running > 0 && newest?.isShown == true

    fun record(event: MotionEvent) {
        if (canvas.timing?.usesLayer != false) front.record(event)
    }

    /** Null when the window has to show the stroke. */
    fun start(): LayerStroke? {
        val image = canvas.image ?: return null
        if (!front.isReady || canvas.comparing || canvas.timing?.usesLayer == false) return null
        running++
        return LayerStroke(image, canvas.view).also { newest = it }
    }

    /** For when the image moves under the layer: the window takes over. */
    fun reset() {
        newest?.isShown = false
        newest = null
        running = 0
        waiting.clear()
        front.clear()
    }

    /** Draws what is new. Runs on the thread of the front buffer. */
    fun draw(target: NativeCanvas) {
        while (true) {
            val next = waiting.poll() ?: return
            if (!next.stroke.isShown) continue
            val count = target.save()
            next.draw(target)
            target.restoreToCount(count)
            drawnInputTime = next.inputTime
        }
    }

    inner class LayerStroke(private val image: EditorImage, private val view: ViewTransform) {
        var isShown by mutableStateOf(true)
            internal set
        private var ended = false

        private val whole = LRect(0.0, 0.0, image.document.width.toDouble(), image.document.height.toDouble())
        private val documentView = view.copy(scale = view.scale * image.width / image.document.width)

        /** Points of the mask that are on the layer. */
        private var drawnPoints = 0
        private var drawnAhead: LRect? = null

        /** Shows the pixels that the document has now in `area`. Nothing may write to them meanwhile. */
        fun paint(layers: List<Layer<ImageSurface>>, area: IntRect, inputTime: Long) {
            if (!isShown) return
            // Smoothing spreads a change by a pixel.
            val shown = documentView.screenArea(LRect(area.x.toDouble(), area.y.toDouble(), area.w.toDouble(), area.h.toDouble()), margin = 1)
            val parts = layers.filter { it.visible }.mapNotNull { layer ->
                val part = surfacePart(shown, documentView, layer.place, layer.surface.width, layer.surface.height, PART_STEP) ?: return@mapNotNull null
                // The window shows sRGB, too.
                val pixels = layer.surface.toBitmap(part, ColorSpace.get(ColorSpace.Named.SRGB)).apply { setHasMipMap(true) }
                Part(pixels, part, layer)
            }
            add(inputTime) { target -> drawParts(target, shown, parts) }
        }

        private fun drawParts(target: NativeCanvas, shown: IntRect, parts: List<Part>) {
            val corner = documentView.toScreen(Point(whole.w, whole.h))
            target.clipRect(shown.x, shown.y, shown.x + shown.w, shown.y + shown.h)
            target.clipRect(documentView.tx.toFloat(), documentView.ty.toFloat(), corner.x.toFloat(), corner.y.toFloat())
            target.drawColor(background)
            val paint = Paint().apply { isFilterBitmap = view.scale <= 4 }
            for (part in parts) {
                val place = part.layer.place
                val at = documentView.toScreen(Point(place.x, place.y))
                val count = target.save()
                target.translate(at.x.toFloat(), at.y.toFloat())
                target.scale(
                    (documentView.scale * place.w / part.layer.surface.width).toFloat(), (documentView.scale * place.h / part.layer.surface.height).toFloat(),
                )
                target.drawBitmap(part.pixels, part.area.x.toFloat(), part.area.y.toFloat(), paint)
                target.restoreToCount(count)
            }
        }

        /** Shows what is new in the mask, with the end where the pen is expected next. */
        fun mask(stroke: HealStroke, color: Int, inputTime: Long) {
            if (!isShown) return
            val points = stroke.points.toMutableList()
            val radii = (stroke.shares?.map { it * stroke.diameter / 2 } ?: points.map { stroke.diameter / 2 }).toMutableList()
            val isFirst = drawnPoints == 0
            // The last point can have become wider.
            val added = strokeBounds(points, radii, from = maxOf(0, drawnPoints - 1)) ?: return
            drawnPoints = points.size
            val ahead = front.ahead()?.let { next ->
                val last = points.last()
                points += Point(last.x + next.dx / view.scale, last.y + next.dy / view.scale)
                radii += if (stroke.shares != null) next.pressure * stroke.diameter / 2 else stroke.diameter / 2
                strokeBounds(points, radii, from = points.size - 2)
            }
            val changed = listOfNotNull(added, drawnAhead, ahead).reduce(::unionRect)
            drawnAhead = ahead
            val shown = view.screenArea(changed, margin = 1)
            val path = varyingPath(points, radii, within = changed).asAndroidPath()
            add(inputTime) { target ->
                if (!isFirst) target.clipRect(shown.x, shown.y, shown.x + shown.w, shown.y + shown.h)
                target.drawColor(NativeColor.TRANSPARENT, PorterDuff.Mode.CLEAR)
                target.translate(view.tx.toFloat(), view.ty.toFloat())
                target.scale(view.scale.toFloat(), view.scale.toFloat())
                target.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color })
            }
        }

        private fun add(inputTime: Long, draw: (NativeCanvas) -> Unit) {
            waiting += Drawing(this, inputTime, draw)
        }

        /** Brings what was added to the screen. Call it on the main thread. */
        fun show() {
            if (isShown) front.render()
        }

        /** Call it once the window has been told to show the result, or that there is none. */
        fun end() {
            if (ended) return
            ended = true
            if (!isShown) return
            running--
            Snapshot.sendApplyNotifications()
            // A stroke that has begun meanwhile goes on over this one.
            front.afterWindowFrame { if (running == 0 && newest === this) reset() }
        }
    }

    private class Part(val pixels: Bitmap, val area: IntRect, val layer: Layer<ImageSurface>)
}

/** Lies over the window, whatever is above it in the layout, but takes no input. */
@RequiresApi(Build.VERSION_CODES.Q)
@Composable
fun StrokeLayerView(canvas: CanvasState, modifier: Modifier = Modifier) {
    // The view would switch an activity to wide colours, and the photo would change its look. Not through a wrapper.
    val context = ContextWrapper(LocalContext.current)
    val view = remember(canvas) { LowLatencyCanvasView(context) }
    val layer = remember(view) { LowLatencyFront(view).let { front -> StrokeLayer(canvas, front).also { front.attach(it, canvas) } } }
    val background = MaterialTheme.colorScheme.surfaceDim.toArgb()
    SideEffect { layer.background = background }
    DisposableEffect(layer) {
        canvas.layer = layer
        onDispose {
            layer.reset()
            if (canvas.layer === layer) canvas.layer = null
        }
    }
    LaunchedEffect(layer) {
        snapshotFlow { Triple(canvas.view, canvas.image, canvas.comparing) }.drop(1).collect { layer.reset() }
    }
    AndroidView({ view }, modifier.fillMaxSize().clipToBounds())
}

@RequiresApi(Build.VERSION_CODES.Q)
private class LowLatencyFront(private val view: LowLatencyCanvasView) : FrontBuffer {
    private val predictor by lazy { MotionEventPredictor.newInstance(view) }
    private var last: MotionEvent.PointerCoords? = null
    private var penId = 0

    override var isReady = false
        private set

    fun attach(layer: StrokeLayer, canvas: CanvasState) {
        view.setRenderCallback(object : LowLatencyCanvasView.Callback {
            override fun onRedrawRequested(canvas: NativeCanvas, width: Int, height: Int) = canvas.drawColor(NativeColor.TRANSPARENT, PorterDuff.Mode.CLEAR)

            override fun onDrawFrontBufferedLayer(canvas: NativeCanvas, width: Int, height: Int) = layer.draw(canvas)

            override fun onFrontBufferedLayerRenderComplete(
                frontBufferedLayerSurfaceControl: SurfaceControlCompat, transaction: SurfaceControlCompat.Transaction,
            ) {
                canvas.timing?.onLayer(layer.drawnInputTime)
            }
        })
        (view.getChildAt(0) as SurfaceView).holder.addCallback(object : SurfaceHolder.Callback {
            override fun surfaceCreated(holder: SurfaceHolder) = Unit

            override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                // The buffer is a new one.
                if (isReady) layer.reset()
                isReady = true
            }

            override fun surfaceDestroyed(holder: SurfaceHolder) {
                isReady = false
                layer.reset()
            }
        })
    }

    override fun render() = view.renderFrontBufferedLayer()

    override fun clear() = view.clear()

    override fun afterWindowFrame(action: () -> Unit) {
        view.viewTreeObserver.registerFrameCommitCallback { view.post(action) }
        view.invalidate()
    }

    override fun record(event: MotionEvent) {
        if (!isReady) return
        val pen = event.penIndex() ?: return
        // Android otherwise holds moves back until the next frame.
        val isDown = event.actionMasked == MotionEvent.ACTION_DOWN || event.actionMasked == MotionEvent.ACTION_POINTER_DOWN
        if (isDown) view.requestUnbufferedDispatch(event)
        penId = event.getPointerId(pen)
        last = MotionEvent.PointerCoords().also { event.getPointerCoords(pen, it) }
        predictor.record(event)
    }

    override fun ahead(): Ahead? {
        val from = last ?: return null
        val next = predictor.predict() ?: return null
        val pen = next.findPointerIndex(penId)
        val ahead = if (pen < 0) null else Ahead(next.getX(pen) - from.x, next.getY(pen) - from.y, next.getPressure(pen).coerceIn(0f, 1f))
        next.recycle()
        return ahead
    }
}

fun MotionEvent.penIndex(): Int? =
    (0 until pointerCount).firstOrNull { getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }
