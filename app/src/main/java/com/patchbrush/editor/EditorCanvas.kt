package com.patchbrush.editor

import android.graphics.Canvas as NativeCanvas
import android.graphics.LinearGradient
import android.graphics.Paint as NativePaint
import android.graphics.Path as NativePath
import android.graphics.Shader
import android.view.PointerIcon as AndroidPointerIcon
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import core.LRect
import core.Point
import core.brush.TipShape
import core.brush.strokeBounds
import core.layer.Corner
import core.layer.CropHandle
import core.layer.cropResult
import core.layer.intersectRect
import core.mask.visibleOutline
import core.view.ViewTransform
import org.jetbrains.compose.resources.stringResource
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

val PAINTING = Color(0x73FF00FF)
private val FILLING = Color(0x73FFAA00)

private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val DASH_STEPS = 8
private const val DASH_STEP_MS = 80L

private val LOUPE_RADIUS = 56.dp

/** How much the loupe magnifies while a colour is picked. */
private const val PICK_ZOOM = 4f

/** Drawing in software took about 4 µs per segment. */
private const val MAX_OUTLINE_SEGMENTS = 10_000

/** Shows the image with zoom and pan, the painted mask and the brush outline. `picking` is true while a tap picks a colour. */
@Composable
fun EditorCanvas(
    canvas: CanvasState, tool: Tool, settings: ToolSettings, busy: Boolean, oneTap: Boolean, input: ToolInput, onMenu: (Offset) -> Unit,
    modifier: Modifier = Modifier, picking: Boolean = false,
) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surfaceDim
    val description = stringResource(Res.string.canvas)
    val zoomIn = stringResource(Res.string.shortcut_zoom_in)
    val zoomOut = stringResource(Res.string.shortcut_zoom_out)
    val fit = stringResource(Res.string.shortcut_fit)
    val menu = stringResource(Res.string.canvas_menu)
    var area by remember { mutableStateOf(IntSize.Zero) }
    canvas.revision
    val status = canvas.image?.let { stringResource(Res.string.image_status_spoken, it.width, it.height, (canvas.view.scale * 100).roundToInt()) }
    val focus = remember { FocusRequester() }
    val remote = remember(canvas, input) { RemoteKeys(canvas, input) }
    var spaceHeld by remember { mutableStateOf(false) }
    val currentTool by rememberUpdatedState(tool)
    val penOnly by rememberUpdatedState(settings.penOnly)
    val hiddenIcon = remember(context) {
        PointerIcon(AndroidPointerIcon.getSystemIcon(context, AndroidPointerIcon.TYPE_NULL))
    }

    canvas.density = LocalDensity.current.density
    canvas.handleReach = 24 * canvas.density
    val phase = rememberDashPhase(canvas)
    val outline = remember { VisibleOutline() }

    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag("canvas")
            .semantics {
                contentDescription = description
                if (status != null) stateDescription = status
                // Painting and handles need gestures or keys; the view itself can be changed without them.
                customActions = listOf(
                    CustomAccessibilityAction(zoomIn) { canvas.zoomBy(ZOOM_STEP); true },
                    CustomAccessibilityAction(zoomOut) { canvas.zoomBy(1 / ZOOM_STEP); true },
                    CustomAccessibilityAction(fit) { canvas.fit(); true },
                    CustomAccessibilityAction(menu) { onMenu(Offset(area.width / 2f, area.height / 2f)); true },
                )
            }
            .onSizeChanged {
                canvas.resize(it)
                area = it
            }
            .onKeyEvent {
                if (it.key != Key.Spacebar) return@onKeyEvent remote.onKey(it, tool, oneTap, busy, onMenu)
                spaceHeld = it.type == KeyEventType.KeyDown
                true
            }
            .onFocusChanged {
                if (it.isFocused) return@onFocusChanged
                spaceHeld = false
                remote.leave()
            }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) {
                // Space + drag needs the keyboard as soon as the pointer is over the image.
                awaitPointerEventScope {
                    while (true) {
                        val type = awaitPointerEvent(PointerEventPass.Initial).type
                        if (type == PointerEventType.Press) remote.leave()
                        if (type == PointerEventType.Enter || type == PointerEventType.Press) focus.requestFocus()
                    }
                }
            }
            .pointerHoverIcon(
                when {
                    picking || tool.selects -> PointerIcon.Crosshair
                    tool.hasBrushSize -> hiddenIcon
                    else -> PointerIcon.Default
                },
            )
            .canvasGestures(canvas, input, { spaceHeld }, { !currentTool.actsOnTap }, { penOnly }, onMenu),
    ) {
        val image = canvas.image ?: return@Canvas
        // The bitmap is edited in place: reading the revision draws it again after a change.
        canvas.revision
        val strokes = if (canvas.comparing || !settings.showMask) emptyList() else canvas.mask + listOfNotNull(canvas.stroke?.takeIf { it.layer?.isShown != true })
        val color = if (busy) FILLING else PAINTING
        val line = canvas.line
        val lineColor = if (tool == Tool.CLONE) PAINTING else Color(settings.color).copy(alpha = settings.opacity)
        fun DrawScope.scene(zoom: Float = 1f) {
            drawScene(image, canvas.comparing, canvas.movedTo, canvas.view, strokes, color, zoom)
            if (line != null) drawLinePreview(canvas.view, line, settings.diameterInImage(canvas.view.scale, density, canvas.image), lineColor)
        }
        clipRect { scene() }
        if (!canvas.comparing) drawSelection(canvas, image, outline, phase.intValue)

        if (!canvas.comparing) {
            if (tool == Tool.CROP) canvas.crop?.let { drawCrop(canvas.view, image, it, settings.cropSnap) }
            if (tool == Tool.MOVE) {
                val place = canvas.movedTo ?: image.document.active.place
                val frame = screenRect(canvas.view, image, place)
                drawRect(Color(0x99000000), frame.topLeft, frame.size, style = Stroke(3.dp.toPx()))
                drawRect(Color.White, frame.topLeft, frame.size, style = Stroke(1.dp.toPx()))
                Corner.entries.forEach { drawHandle(screenPoint(canvas.view, image, it.on(place))) }
            }
        }
        val source = canvas.cloneSource
        if (tool == Tool.CLONE && source != null && !canvas.comparing) {
            canvas.view.toScreen(source).let { drawCross(Offset(it.x.toFloat(), it.y.toFloat())) }
        }
        val pointer = canvas.pointer
        if (pointer != null && tool != Tool.PAN && !tool.hasBrushSize) drawCross(pointer)
        val cursor = (canvas.sizingAt ?: pointer)?.let { BrushCursor(it.x, it.y, touch = false) } ?: canvas.cursor
        if (cursor == null) return@Canvas
        val position = Offset(cursor.x, cursor.y)
        if (picking) {
            val sampled = canvas.sampled?.let(::Color)
            if (cursor.touch) drawLoupe(position, PICK_ZOOM, background, { scene(it) }, ring = sampled ?: Color.Gray) { drawHollowCross(it) }
            return@Canvas
        }
        if (!tool.hasBrushSize) return@Canvas
        val radius = max(1f, (settings.diameterInImage(canvas.view.scale, density, canvas.image) * canvas.view.scale / 2).toFloat())
        val shape = if (tool == Tool.HEAL) TipShape.ROUND else settings.tipShape
        drawOutline(position, radius, shape)
        if (cursor.touch) {
            // A large brush is shown smaller, so its outline still fits.
            val zoom = min(2f, 0.85f * LOUPE_RADIUS.toPx() / radius)
            drawLoupe(position, zoom, background, { scene(it) }) { drawOutline(it, radius * zoom, shape) }
        }
    }
}

/** `zoom` is how much larger than in `view` the scene is drawn. */
private fun DrawScope.drawScene(
    image: EditorImage, comparing: Boolean, movedTo: LRect?, view: ViewTransform, strokes: List<HealStroke>, color: Color, zoom: Float = 1f,
) {
    val document = image.document
    val scale = view.scale * image.width / document.width
    fun draw(surface: ImageSurface, place: LRect) = withTransform({
        translate((view.tx + place.x * scale).toFloat(), (view.ty + place.y * scale).toFloat())
        scale((scale * place.w / surface.width).toFloat(), (scale * place.h / surface.height).toFloat(), Offset.Zero)
    }) {
        val size = scale * max(place.w / surface.width, place.h / surface.height)
        drawSurface(surface, size.toFloat() * zoom, smooth = view.scale <= 4)
    }
    if (comparing) {
        // After a crop or a rotation the original has another shape: it is fitted into the document.
        val original = document.original
        val fit = min(document.width.toDouble() / original.width, document.height.toDouble() / original.height)
        val w = original.width * fit
        val h = original.height * fit
        draw(original, LRect((document.width - w) / 2, (document.height - h) / 2, w, h))
    } else {
        val left = view.tx.toFloat()
        val top = view.ty.toFloat()
        clipRect(left, top, left + (document.width * scale).toFloat(), top + (document.height * scale).toFloat()) {
            document.layers.forEachIndexed { i, layer ->
                if (layer.visible) draw(layer.surface, if (i == document.activeIndex && movedTo != null) movedTo else layer.place)
            }
        }
    }
    withTransform({
        translate(view.tx.toFloat(), view.ty.toFloat())
        scale(view.scale.toFloat(), view.scale.toFloat(), Offset.Zero)
    }) { strokes.forEach { drawStroke(it, color) } }
}

private fun DrawScope.drawStroke(stroke: HealStroke, color: Color) {
    val points = stroke.points
    val shares = stroke.shares
    if (shares != null) return drawPath(varyingPath(points, shares.map { it * stroke.diameter / 2 }), color)
    val first = Offset(points[0].x.toFloat(), points[0].y.toFloat())
    if (points.all { it == points[0] }) {
        drawCircle(color, (stroke.diameter / 2).toFloat(), first)
    } else {
        val path = Path().apply {
            moveTo(first.x, first.y)
            for (i in 1 until points.size) lineTo(points[i].x.toFloat(), points[i].y.toFloat())
        }
        drawPath(path, color, style = Stroke(stroke.diameter.toFloat(), cap = StrokeCap.Round, join = StrokeJoin.Round))
    }
}

/**
 * One path, so that the see-through parts do not add up where they overlap. For that, the discs and
 * the pieces between them all have to run clockwise. Pieces that do not touch `within` are left out.
 */
fun varyingPath(points: List<Point>, radii: List<Double>, within: LRect? = null) = Path().apply {
    for (i in points.indices) {
        val piece = max(0, i - 1)..i
        if (within != null && strokeBounds(points.slice(piece), radii.slice(piece))?.let { intersectRect(it, within) } == null) continue
        val b = points[i]
        val rb = radii[i]
        addOval(Rect(Offset(b.x.toFloat(), b.y.toFloat()), rb.toFloat()), Path.Direction.Clockwise)
        if (i == 0) continue
        val a = points[i - 1]
        val ra = radii[i - 1]
        val length = hypot(b.x - a.x, b.y - a.y)
        if (length == 0.0) continue
        val nx = -(b.y - a.y) / length
        val ny = (b.x - a.x) / length
        moveTo((a.x - nx * ra).toFloat(), (a.y - ny * ra).toFloat())
        lineTo((b.x - nx * rb).toFloat(), (b.y - ny * rb).toFloat())
        lineTo((b.x + nx * rb).toFloat(), (b.y + ny * rb).toFloat())
        lineTo((a.x + nx * ra).toFloat(), (a.y + ny * ra).toFloat())
        close()
    }
}

/** Moves the dashes of the selection outline; stands still while the canvas is touched. */
@Composable
private fun rememberDashPhase(canvas: CanvasState): IntState {
    val phase = remember { mutableIntStateOf(0) }
    val moves = canvas.selection != null && !canvas.touched && !canvas.comparing
    LaunchedEffect(moves) {
        while (moves) withInfiniteAnimationFrameMillis { phase.intValue = (it / DASH_STEP_MS % DASH_STEPS).toInt() }
    }
    return phase
}

/** The part of the outline in the window, kept while only the dashes move. */
private class VisibleOutline {
    private var key: Any? = null
    private var lines = FloatArray(0)

    fun lines(selection: Selection, view: ViewTransform, scale: Double, window: Size): FloatArray {
        val now = listOf(selection, view, scale, window)
        if (key != now) {
            key = now
            val area = LRect(-view.tx / scale, -view.ty / scale, window.width / scale, window.height / scale)
            lines = visibleOutline(selection.outline, area, MAX_OUTLINE_SEGMENTS)
        }
        return lines
    }
}

/** Stripes across the screen: the pattern continues from one short segment to the next, which a dash effect would restart. */
private fun DrawScope.dashPaint(scale: Float, phase: Int) = NativePaint().apply {
    val stripe = 6.dp.toPx() / scale
    val shift = 2 * stripe * phase / DASH_STEPS
    shader = LinearGradient(
        shift, shift, shift + stripe, shift + stripe,
        intArrayOf(BLACK, BLACK, WHITE, WHITE), floatArrayOf(0f, 0.5f, 0.5f, 1f), Shader.TileMode.REPEAT,
    )
    style = NativePaint.Style.STROKE
    strokeWidth = 1.5.dp.toPx() / scale
}

private fun DrawScope.drawSelection(canvas: CanvasState, image: EditorImage, outline: VisibleOutline, phase: Int) {
    val view = canvas.view
    fun dashed(scale: Double, draw: (NativeCanvas, NativePaint) -> Unit) = withTransform({
        translate(view.tx.toFloat(), view.ty.toFloat())
        scale(scale.toFloat(), scale.toFloat(), Offset.Zero)
    }) { draw(drawContext.canvas.nativeCanvas, dashPaint(scale.toFloat(), phase)) }

    canvas.selection?.let { selection ->
        val scale = view.scale * image.width / image.document.width
        dashed(scale) { target, paint -> target.drawLines(outline.lines(selection, view, scale, size), paint) }
    }
    when (val shape = canvas.dragged) {
        is RectangleShape -> dashed(view.scale) { target, paint ->
            val r = shape.rect
            target.drawRect(r.x.toFloat(), r.y.toFloat(), (r.x + r.w).toFloat(), (r.y + r.h).toFloat(), paint)
        }
        is LassoShape -> dashed(view.scale) { target, paint ->
            val path = NativePath()
            shape.points.forEachIndexed { i, p -> if (i == 0) path.moveTo(p.x.toFloat(), p.y.toFloat()) else path.lineTo(p.x.toFloat(), p.y.toFloat()) }
            target.drawPath(path, paint)
        }
        else -> Unit
    }
}

private fun DrawScope.drawOutline(centre: Offset, radius: Float, shape: TipShape) {
    for ((color, width) in listOf(Color(0x99000000) to 3.dp, Color(0xE6FFFFFF) to 1.dp)) {
        val style = Stroke(width.toPx())
        when (shape) {
            TipShape.ROUND -> drawCircle(color, radius, centre, style = style)
            TipShape.SQUARE -> drawRect(color, centre - Offset(radius, radius), Size(2 * radius, 2 * radius), style = style)
            // The chisel runs from lower left to upper right, a quarter as wide as long.
            TipShape.FLAT -> rotate(-45f, centre) {
                drawOval(color, centre - Offset(radius, radius / 4), Size(2 * radius, radius / 2), style = style)
            }
        }
    }
}

private fun screenPoint(view: ViewTransform, image: EditorImage, p: Point): Offset {
    val k = image.width.toDouble() / image.document.width
    return view.toScreen(Point(p.x * k, p.y * k)).let { Offset(it.x.toFloat(), it.y.toFloat()) }
}

private fun screenRect(view: ViewTransform, image: EditorImage, r: LRect) =
    Rect(screenPoint(view, image, Point(r.x, r.y)), screenPoint(view, image, Point(r.x + r.w, r.y + r.h)))

private fun DrawScope.drawHandle(at: Offset) {
    val side = 12.dp.toPx()
    drawRect(Color(0x99000000), at - Offset(side / 2 + 1.dp.toPx(), side / 2 + 1.dp.toPx()), Size(side + 2.dp.toPx(), side + 2.dp.toPx()))
    drawRect(Color.White, at - Offset(side / 2, side / 2), Size(side, side))
}

/** Darkens what will be cut off. The grid shows the result, the handles the frame that is dragged. */
private fun DrawScope.drawCrop(view: ViewTransform, image: EditorImage, frame: LRect, snap: Int) {
    val document = image.document
    val whole = screenRect(view, image, LRect(0.0, 0.0, document.width.toDouble(), document.height.toDouble()))
    val result = cropResult(frame, snap, document.width, document.height)
    val kept = screenRect(view, image, result?.run { LRect(x.toDouble(), y.toDouble(), w.toDouble(), h.toDouble()) } ?: frame)
    clipRect(kept.left, kept.top, kept.right, kept.bottom, ClipOp.Difference) { drawRect(Color(0x8C000000), whole.topLeft, whole.size) }
    for (i in 1..2) {
        val x = kept.left + kept.width * i / 3
        val y = kept.top + kept.height * i / 3
        drawLine(Color(0x80FFFFFF), Offset(x, kept.top), Offset(x, kept.bottom), 1.dp.toPx())
        drawLine(Color(0x80FFFFFF), Offset(kept.left, y), Offset(kept.right, y), 1.dp.toPx())
    }
    drawRect(Color.White, kept.topLeft, kept.size, style = Stroke(1.5.dp.toPx()))
    CropHandle.entries.forEach { drawHandle(screenPoint(view, image, it.on(frame))) }
}

private fun DrawScope.drawCross(at: Offset) {
    val arm = 10.dp.toPx()
    for ((color, width) in listOf(Color(0x99000000) to 4.dp, Color.White to 1.5.dp)) {
        drawLine(color, at - Offset(arm, 0f), at + Offset(arm, 0f), width.toPx())
        drawLine(color, at - Offset(0f, arm), at + Offset(0f, arm), width.toPx())
    }
}

/** A cross whose middle stays open, so the pixel it points at can be seen. */
private fun DrawScope.drawHollowCross(at: Offset) {
    val gap = 4.dp.toPx()
    val arm = 14.dp.toPx()
    for ((color, width) in listOf(Color(0x99000000) to 3.dp, Color.White to 1.dp)) {
        for (direction in listOf(Offset(1f, 0f), Offset(-1f, 0f), Offset(0f, 1f), Offset(0f, -1f))) {
            drawLine(color, at + direction * gap, at + direction * arm, width.toPx())
        }
    }
}

/** The line of the Line tool as it will be painted, with the brush's width and colour. */
private fun DrawScope.drawLinePreview(view: ViewTransform, line: Pair<Point, Point>, diameter: Double, color: Color) {
    val (from, to) = line.toList().map { view.toScreen(it).let { p -> Offset(p.x.toFloat(), p.y.toFloat()) } }
    drawLine(color, from, to, max(1f, (diameter * view.scale).toFloat()), cap = StrokeCap.Round)
}

/**
 * A magnified view of what the finger covers, above it or, near the top edge, beside it.
 * `marker` is drawn at the loupe's centre; `ring`, when given, colours the loupe's border.
 */
private fun DrawScope.drawLoupe(
    finger: Offset, zoom: Float, background: Color, scene: DrawScope.(zoom: Float) -> Unit, ring: Color? = null, marker: DrawScope.(Offset) -> Unit,
) {
    val r = LOUPE_RADIUS.toPx()
    val gap = 40.dp.toPx()
    val above = finger.y - gap - r
    val centre = if (above >= r) {
        Offset(finger.x.coerceIn(r, max(r, size.width - r)), above)
    } else {
        Offset(if (finger.x < size.width / 2) finger.x + gap + r else finger.x - gap - r, r)
    }
    val circle = Path().apply { addOval(Rect(centre, r)) }
    clipPath(circle) {
        drawRect(background, centre - Offset(r, r), Size(2 * r, 2 * r))
        withTransform({
            translate(centre.x, centre.y)
            scale(zoom, zoom, Offset.Zero)
            translate(-finger.x, -finger.y)
        }) { scene(zoom) }
        marker(centre)
    }
    if (ring == null) return drawCircle(Color.White, r, centre, style = Stroke(2.dp.toPx()))
    val width = 10.dp.toPx()
    drawCircle(ring, r - width / 2, centre, style = Stroke(width))
    drawCircle(Color(0x99000000), r, centre, style = Stroke(1.dp.toPx()))
    drawCircle(Color(0x99FFFFFF), r - width, centre, style = Stroke(1.dp.toPx()))
}
