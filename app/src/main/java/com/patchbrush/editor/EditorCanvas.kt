package com.patchbrush.editor

import android.view.PointerIcon as AndroidPointerIcon
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.patchbrush.R
import core.LRect
import core.Point
import core.view.ViewTransform
import kotlin.math.max
import kotlin.math.min

private val PAINTING = Color(0x73FF00FF)
private val FILLING = Color(0x73FFAA00)

/** Shows the image with zoom and pan, the painted mask and the brush outline. */
@Composable
fun EditorCanvas(canvas: CanvasState, tool: Tool, settings: ToolSettings, busy: Boolean, input: ToolInput, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val background = MaterialTheme.colorScheme.surfaceDim
    val description = stringResource(R.string.canvas)
    val focus = remember { FocusRequester() }
    var spaceHeld by remember { mutableStateOf(false) }
    val currentTool by rememberUpdatedState(tool)
    val hiddenIcon = remember(context) {
        PointerIcon(AndroidPointerIcon.getSystemIcon(context, AndroidPointerIcon.TYPE_NULL))
    }

    Canvas(
        modifier
            .fillMaxSize()
            .clipToBounds()
            .testTag("canvas")
            .semantics { contentDescription = description }
            .onSizeChanged(canvas::resize)
            .onKeyEvent {
                if (it.key != Key.Spacebar) return@onKeyEvent false
                spaceHeld = it.type == KeyEventType.KeyDown
                true
            }
            .onFocusChanged { if (!it.isFocused) spaceHeld = false }
            .focusRequester(focus)
            .focusable()
            .pointerInput(Unit) {
                // Space + drag needs the keyboard as soon as the pointer is over the image.
                awaitPointerEventScope {
                    while (true) {
                        val type = awaitPointerEvent(PointerEventPass.Initial).type
                        if (type == PointerEventType.Enter || type == PointerEventType.Press) focus.requestFocus()
                    }
                }
            }
            .pointerHoverIcon(if (tool == Tool.HEAL) hiddenIcon else PointerIcon.Default)
            // A double tap in Heal is two spots to heal.
            .canvasGestures(canvas, input, { spaceHeld }, { currentTool != Tool.HEAL }),
    ) {
        val image = canvas.image ?: return@Canvas
        // The bitmap is edited in place: reading the revision draws it again after a change.
        canvas.revision
        val strokes = if (canvas.comparing || !settings.showMask) emptyList() else canvas.mask + listOfNotNull(canvas.stroke)
        val color = if (busy) FILLING else PAINTING
        drawScene(image, canvas.comparing, canvas.view, strokes, color)
        if (!canvas.comparing) drawSelection(canvas, image)

        val cursor = canvas.cursor
        if (tool != Tool.HEAL || cursor == null) return@Canvas
        val position = Offset(cursor.x, cursor.y)
        val radius = max(1f, (settings.diameterInImage(canvas.view.scale) * canvas.view.scale / 2).toFloat())
        drawOutline(position, radius)
        if (cursor.touch) drawLoupe(position, radius, background) { drawScene(image, canvas.comparing, canvas.view, strokes, color) }
    }
}

private fun DrawScope.drawScene(image: EditorImage, comparing: Boolean, view: ViewTransform, strokes: List<HealStroke>, color: Color) {
    val document = image.document
    val scale = view.scale * image.width / document.width
    fun draw(surface: BitmapSurface, place: LRect) = withTransform({
        translate((view.tx + place.x * scale).toFloat(), (view.ty + place.y * scale).toFloat())
        scale((scale * place.w / surface.width).toFloat(), (scale * place.h / surface.height).toFloat(), Offset.Zero)
    }) {
        drawImage(
            surface.drawable,
            dstSize = IntSize(surface.width, surface.height),
            filterQuality = if (view.scale > 4) FilterQuality.None else FilterQuality.Medium,
        )
    }
    if (comparing) {
        draw(document.original, LRect(0.0, 0.0, document.width.toDouble(), document.height.toDouble()))
    } else {
        val left = view.tx.toFloat()
        val top = view.ty.toFloat()
        clipRect(left, top, left + (document.width * scale).toFloat(), top + (document.height * scale).toFloat()) {
            for (layer in document.layers) if (layer.visible) draw(layer.surface, layer.place)
        }
    }
    withTransform({
        translate(view.tx.toFloat(), view.ty.toFloat())
        scale(view.scale.toFloat(), view.scale.toFloat(), Offset.Zero)
    }) { strokes.forEach { drawStroke(it, color) } }
}

private fun DrawScope.drawStroke(stroke: HealStroke, color: Color) {
    val points = stroke.points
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

private fun DrawScope.drawSelection(canvas: CanvasState, image: EditorImage) {
    val view = canvas.view
    fun screen(x: Double, y: Double) = view.toScreen(Point(x, y)).let { Offset(it.x.toFloat(), it.y.toFloat()) }
    val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 6.dp.toPx()))
    fun line(a: Offset, b: Offset) {
        drawLine(Color.Black, a, b, 1.5.dp.toPx())
        drawLine(Color.White, a, b, 1.5.dp.toPx(), pathEffect = dash)
    }
    val dragged = canvas.dragged
    if (dragged != null) {
        val a = screen(dragged.x, dragged.y)
        val b = screen(dragged.x + dragged.w, dragged.y + dragged.h)
        val corners = listOf(a, Offset(b.x, a.y), b, Offset(a.x, b.y))
        for (i in corners.indices) line(corners[i], corners[(i + 1) % 4])
        return
    }
    val outline = canvas.selection?.outline ?: return
    val k = image.width.toDouble() / image.bitmap.width
    for (i in outline.indices step 4) line(screen(outline[i] * k, outline[i + 1] * k), screen(outline[i + 2] * k, outline[i + 3] * k))
}

private fun DrawScope.drawOutline(centre: Offset, radius: Float) {
    drawCircle(Color(0x99000000), radius, centre, style = Stroke(3.dp.toPx()))
    drawCircle(Color(0xE6FFFFFF), radius, centre, style = Stroke(1.dp.toPx()))
}

/** A magnified view of what the finger covers, above it or, near the top edge, beside it. */
private fun DrawScope.drawLoupe(finger: Offset, brushRadius: Float, background: Color, scene: DrawScope.() -> Unit) {
    val r = 56.dp.toPx()
    val gap = 40.dp.toPx()
    val above = finger.y - gap - r
    val centre = if (above >= r) {
        Offset(finger.x.coerceIn(r, max(r, size.width - r)), above)
    } else {
        Offset(if (finger.x < size.width / 2) finger.x + gap + r else finger.x - gap - r, r)
    }
    // A large brush is shown smaller, so its outline still fits.
    val zoom = min(2f, 0.85f * r / brushRadius)
    val circle = Path().apply { addOval(Rect(centre, r)) }
    clipPath(circle) {
        drawRect(background, centre - Offset(r, r), Size(2 * r, 2 * r))
        withTransform({
            translate(centre.x, centre.y)
            scale(zoom, zoom, Offset.Zero)
            translate(-finger.x, -finger.y)
        }) { scene() }
        drawOutline(centre, brushRadius * zoom)
    }
    drawCircle(Color.White, r, centre, style = Stroke(2.dp.toPx()))
}
