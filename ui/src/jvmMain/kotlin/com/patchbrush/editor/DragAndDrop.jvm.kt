package com.patchbrush.editor

import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.draganddrop.DragAndDropTransferAction
import androidx.compose.ui.draganddrop.DragAndDropTransferData
import androidx.compose.ui.draganddrop.DragAndDropTransferable
import androidx.compose.ui.draganddrop.DragData
import androidx.compose.ui.draganddrop.dragData
import androidx.compose.ui.geometry.Offset
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.datatransfer.UnsupportedFlavorException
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

@OptIn(ExperimentalComposeUiApi::class)
@Composable
actual fun Modifier.dragOut(shown: ImageSurface, export: suspend () -> PlatformUri?): Modifier {
    val scope = rememberCoroutineScope()
    val currentShown by rememberUpdatedState(shown)
    val currentExport by rememberUpdatedState(export)
    return dragAndDropSource(drawDragDecoration = { drawFitted(currentShown) }) {
        // The file is made while the pointer moves to the other app. Not on the main thread: AWT
        // asks for the data there and waits.
        val file = scope.async(Dispatchers.IO) { currentExport()?.let { File((it as DesktopFile).path) } }
        DragAndDropTransferData(DragAndDropTransferable(FileSelection(file)), listOf(DragAndDropTransferAction.Copy))
    }
}

/** The file that `file` makes, for another app. X11 hands it over as a text/uri-list. */
private class FileSelection(private val file: Deferred<File?>) : Transferable {
    override fun getTransferDataFlavors() = arrayOf(DataFlavor.javaFileListFlavor)
    override fun isDataFlavorSupported(flavor: DataFlavor) = flavor == DataFlavor.javaFileListFlavor
    override fun getTransferData(flavor: DataFlavor): Any {
        if (flavor != DataFlavor.javaFileListFlavor) throw UnsupportedFlavorException(flavor)
        // A message in the window already tells why there is no file.
        return listOfNotNull(runBlocking { file.await() })
    }
}
