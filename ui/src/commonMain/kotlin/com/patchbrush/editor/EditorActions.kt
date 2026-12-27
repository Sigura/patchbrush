package com.patchbrush.editor

import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.graphics.ImageBitmap
import core.Point
import core.document.Turn
import core.mask.MaskOp

/** An image opened before, for the start screen. */
class RecentImage(val uri: PlatformUri, val name: String)

/** Hands the image to the app that sent it. */
class SendBack(val app: String, val send: () -> Unit)

/** Everything the user can do outside the canvas. */
class EditorActions(
    val selectTool: (Tool) -> Unit = {},
    val changeSettings: (ToolSettings) -> Unit = {},
    val openImage: () -> Unit = {},
    val openFile: () -> Unit = {},
    /** Opens the image on the clipboard. */
    val pasteImage: () -> Unit = {},
    val recentImages: suspend () -> List<RecentImage> = { emptyList() },
    val recentThumbnail: suspend (uri: PlatformUri, size: Int) -> ImageBitmap? = { _, _ -> null },
    val openRecent: (PlatformUri) -> Unit = {},
    /** Shows the folders, where a folder can be reviewed. */
    val browse: () -> Unit = {},
    /** Null where windows do not fit side by side. */
    val openInNewWindow: (() -> Unit)? = null,
    val undo: () -> Unit = {},
    val redo: () -> Unit = {},
    val save: () -> Unit = {},
    val saveAs: () -> Unit = {},
    val share: () -> Unit = {},
    /** Null when no app sent the image, or when that app takes none. */
    val sendBack: SendBack? = null,
    val confirmSaveStep: () -> Unit = {},
    val cancelSave: () -> Unit = {},
    val cancelFill: () -> Unit = {},
    val applyMask: () -> Unit = {},
    val clearMask: () -> Unit = {},
    val fillSelection: () -> Unit = {},
    val deselect: () -> Unit = {},
    val setCloneSource: (Boolean) -> Unit = {},
    val resetCloneSource: () -> Unit = {},
    val setSelectionMode: (MaskOp) -> Unit = {},
    val clearSelection: () -> Unit = {},
    val invertSelection: () -> Unit = {},
    val selectAll: () -> Unit = {},
    val applyCrop: () -> Unit = {},
    val cancelCrop: () -> Unit = {},
    val turn: (Turn) -> Unit = {},
    val setActiveLayer: (Int) -> Unit = {},
    val setLayerVisible: (Int, Boolean) -> Unit = { _, _ -> },
    val moveLayer: (Int, Int) -> Unit = { _, _ -> },
    val mergeLayerDown: (Int) -> Unit = {},
    val removeLayer: (Int) -> Unit = {},
    val pasteLayer: () -> Unit = {},
    /** Of the selection, or of the active layer when nothing is selected. */
    val copy: () -> Unit = {},
    val cut: () -> Unit = {},
    /** The file of a layer, for other apps. */
    val exportLayer: suspend (Int) -> PlatformUri? = { null },
    /** False when the event has nothing to open. The point is in image coordinates. */
    val dropImage: (DragAndDropEvent, Point) -> Boolean = { _, _ -> false },
    val nudgeLayer: (Int, Int) -> Unit = { _, _ -> },
    val endNudge: () -> Unit = {},
    val messageShown: (Message) -> Unit = {},
    val discardRestored: () -> Unit = {},
    val openOffered: (PlatformUri) -> Unit = {},
    val saveThenOpen: (PlatformUri) -> Unit = {},
    val declineOffer: () -> Unit = {},
    val exit: () -> Unit = {},
    val errorLog: ErrorLog? = null,
    val setCompact: (Boolean) -> Unit = {},
    val startColorPick: () -> Unit = {},
    val skipColorPick: () -> Unit = {},
)
