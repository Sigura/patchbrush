package com.patchbrush.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.geometry.Offset
import java.awt.dnd.DropTargetDragEvent
import java.awt.dnd.DropTargetDropEvent
import java.io.File
import java.net.URI

/** The MIME type of each file extension the desktop app opens. */
val imageMimeTypes = mapOf(
    "png" to "image/png", "jpg" to "image/jpeg", "jpeg" to "image/jpeg", "webp" to "image/webp", "bmp" to "image/bmp", "gif" to "image/gif",
)

/** The image files among what is dragged, in the order given. */
@OptIn(ExperimentalComposeUiApi::class)
fun DragAndDropEvent.droppedImages(): List<DesktopFile> {
    val files = dragData() as? DragData.FilesList ?: return emptyList()
    return files.readFiles().mapNotNull { runCatching { File(URI(it)) }.getOrNull() }
        .filter { it.extension.lowercase() in imageMimeTypes }
        .map { DesktopFile(it.absolutePath) }
}

@OptIn(ExperimentalComposeUiApi::class)
actual fun DragAndDropEvent.mayBeImage() = droppedImages().isNotEmpty() || dragData() is DragData.Image

// AWT gives the point in the window's units, Compose in pixels of the screen.
@OptIn(ExperimentalComposeUiApi::class)
actual val DragAndDropEvent.position: Offset get() {
    val (point, context) = when (val e = nativeEvent) {
        is DropTargetDropEvent -> e.location to e.dropTargetContext
        is DropTargetDragEvent -> e.location to e.dropTargetContext
        else -> return Offset.Zero
    }
    val scale = context.component.graphicsConfiguration?.defaultTransform?.scaleX ?: 1.0
    return Offset((point.x * scale).toFloat(), (point.y * scale).toFloat())
}

// Dragging a layer out to another app is not built on the desktop yet.
@Composable
actual fun Modifier.dragOut(shown: ImageSurface, export: suspend () -> PlatformUri?): Modifier = this
