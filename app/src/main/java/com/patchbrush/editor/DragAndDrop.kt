package com.patchbrush.editor

import android.content.ClipData
import android.content.ClipDescription
import android.content.ContentResolver
import android.graphics.Canvas
import android.graphics.Point
import android.net.Uri
import android.view.DragEvent
import android.view.View
import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitLongPressOrCancellation
import androidx.compose.foundation.gestures.awaitTouchSlopOrCancellation
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.draganddrop.mimeTypes
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.Canvas as ComposeCanvas

/** Types that say nothing about the content. Android adds the URI list to the real type of every file. */
private val GENERAL_TYPES = setOf(ClipDescription.MIMETYPE_TEXT_URILIST, "application/octet-stream", "*/*")

/** Whether dragged content can be an image. When only general types are named, opening the file decides. */
fun mayBeImage(mimeTypes: Collection<String>): Boolean {
    val named = mimeTypes.filter { it !in GENERAL_TYPES }
    return if (named.isEmpty()) mimeTypes.isNotEmpty() else named.any { it.startsWith("image/") }
}

/** The first file in it. */
val ClipData.contentUri: Uri?
    get() = (0 until itemCount).mapNotNull { getItemAt(it).uri }.firstOrNull { it.scheme == ContentResolver.SCHEME_CONTENT }

/** Takes images dragged from any window, with an outline while one is over it. `onDrop` gets the position in this element. */
@Composable
internal fun Modifier.imageDropTarget(onDrop: (DragEvent, Offset) -> Boolean): Modifier {
    val currentOnDrop by rememberUpdatedState(onDrop)
    var over by remember { mutableStateOf(false) }
    var origin by remember { mutableStateOf(Offset.Zero) }
    val target = remember {
        object : DragAndDropTarget {
            override fun onEntered(event: DragAndDropEvent) { over = true }
            override fun onExited(event: DragAndDropEvent) { over = false }
            override fun onEnded(event: DragAndDropEvent) { over = false }
            override fun onDrop(event: DragAndDropEvent): Boolean {
                over = false
                val android = event.toAndroidDragEvent()
                return currentOnDrop(android, Offset(android.x, android.y) - origin)
            }
        }
    }
    return onGloballyPositioned { origin = it.positionInRoot() }
        .dragAndDropTarget({ mayBeImage(it.mimeTypes()) }, target)
        .then(if (over) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
}

/**
 * Drags a file out of the window: with a mouse at once, with a finger after a long press. `export`
 * makes the file, and the pointer has to stay down until it is done.
 */
@Composable
internal fun Modifier.dragOut(shown: ImageSurface, export: suspend () -> Uri?): Modifier {
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    val currentShown by rememberUpdatedState(shown)
    val currentExport by rememberUpdatedState(export)
    return pointerInput(view) {
        awaitEachGesture {
            val down = awaitFirstDown(requireUnconsumed = false)
            val started = when {
                down.type != PointerType.Mouse -> awaitLongPressOrCancellation(down.id)
                currentEvent.buttons.isPrimaryPressed -> awaitTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                else -> null
            }
            if (started == null) return@awaitEachGesture
            val job = scope.launch {
                val uri = currentExport() ?: return@launch
                val clip = ClipData.newUri(view.context.contentResolver, null, uri)
                view.startDragAndDrop(clip, SurfaceShadow(view, currentShown), null, View.DRAG_FLAG_GLOBAL or View.DRAG_FLAG_GLOBAL_URI_READ)
            }
            try {
                do {
                    val event = awaitPointerEvent()
                    // Otherwise the release would also click.
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
            } finally {
                job.cancel()
            }
        }
    }
}

/** The picture under the pointer during a drag. */
private class SurfaceShadow(view: View, private val surface: ImageSurface) : View.DragShadowBuilder(view) {
    private val density = Density(view.context)
    private val side = with(density) { 96.dp.toPx() }

    override fun onProvideShadowMetrics(size: Point, touch: Point) {
        size.set(side.roundToInt(), side.roundToInt())
        touch.set(size.x / 2, size.y / 2)
    }

    override fun onDrawShadow(canvas: Canvas) =
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, ComposeCanvas(canvas), Size(side, side)) { drawFitted(surface) }
}
