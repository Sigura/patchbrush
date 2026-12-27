package com.patchbrush.editor

import androidx.compose.foundation.border
import androidx.compose.foundation.draganddrop.dragAndDropTarget
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTarget
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp

/** Whether the dragged content can be an image. When nothing says so, opening the file decides. */
expect fun DragAndDropEvent.mayBeImage(): Boolean

/** Where the pointer is, in the window. */
expect val DragAndDropEvent.position: Offset

/**
 * Drags a file out of the window: with a mouse at once, with a finger after a long press. `export`
 * makes the file, and the pointer has to stay down until it is done.
 */
@Composable
expect fun Modifier.dragOut(shown: ImageSurface, export: suspend () -> PlatformUri?): Modifier

/** Takes images dragged from any window, with an outline while one is over it. `onDrop` gets the position in this element. */
@Composable
fun Modifier.imageDropTarget(onDrop: (DragAndDropEvent, Offset) -> Boolean): Modifier {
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
                return currentOnDrop(event, event.position - origin)
            }
        }
    }
    return onGloballyPositioned { origin = it.positionInRoot() }
        .dragAndDropTarget({ it.mayBeImage() }, target)
        .then(if (over) Modifier.border(3.dp, MaterialTheme.colorScheme.primary) else Modifier)
}
