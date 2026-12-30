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
    /** Null where it would open the same dialog as [openImage]. */
    val openFile: (() -> Unit)? = null,
    /** Opens the image on the clipboard. */
    val pasteImage: () -> Unit = {},
    val recentImages: suspend () -> List<RecentImage> = { emptyList() },
    val recentThumbnail: suspend (uri: PlatformUri, size: Int) -> ImageBitmap? = { _, _ -> null },
    val openRecent: (PlatformUri) -> Unit = {},
    /** Shows the folders, where a folder can be reviewed. */
    /** Null where the app cannot review folders. */
    val browse: (() -> Unit)? = null,
    /** Null where windows do not fit side by side. */
    val openInNewWindow: (() -> Unit)? = null,
    val undo: () -> Unit = {},
    val redo: () -> Unit = {},
    val save: () -> Unit = {},
    val saveAs: () -> Unit = {},
    /** Null where there is no share sheet. */
    val share: (() -> Unit)? = null,
    /** Null when no app sent the image, or when that app takes none. */
    val sendBack: SendBack? = null,
    val confirmSaveStep: () -> Unit = {},
    val cancelSave: () -> Unit = {},
    val cancelFill: () -> Unit = {},
    val applyMask: () -> Unit = {},
    val clearMask: () -> Unit = {},
    val repeatPatch: () -> Unit = {},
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
    /** False where the window has its own close button and nothing lies behind the editor. */
    val hasBack: Boolean = true,
    /** Closes every window of the app. Null where the app has no windows of its own. */
    val quit: (() -> Unit)? = null,
    val errorLog: ErrorLog? = null,
    val setCompact: (Boolean) -> Unit = {},
    val startColorPick: () -> Unit = {},
    val skipColorPick: () -> Unit = {},
)

/** The actions of `model`; the platform adds what it does its own way. */
fun EditorViewModel.actions(
    openImage: () -> Unit,
    openFile: (() -> Unit)?,
    pasteImage: () -> Unit,
    pasteLayer: () -> Unit,
    dropImage: (DragAndDropEvent, Point) -> Boolean,
    exit: () -> Unit,
    hasBack: Boolean = true,
    quit: (() -> Unit)? = null,
    share: (() -> Unit)? = { this.share() },
    sendBack: SendBack? = null,
    openInNewWindow: (() -> Unit)? = null,
    browse: (() -> Unit)? = null,
    recentImages: suspend () -> List<RecentImage> = { emptyList() },
    recentThumbnail: suspend (uri: PlatformUri, size: Int) -> ImageBitmap? = { _, _ -> null },
) = EditorActions(
    selectTool = ::selectTool,
    changeSettings = ::changeSettings,
    openImage = openImage,
    openFile = openFile,
    pasteImage = pasteImage,
    recentImages = recentImages,
    recentThumbnail = recentThumbnail,
    openRecent = ::open,
    browse = browse,
    openInNewWindow = openInNewWindow,
    undo = ::undo,
    redo = ::redo,
    save = { requestSave() },
    saveAs = { requestSave(asNewFile = true) },
    share = share,
    sendBack = sendBack,
    confirmSaveStep = ::confirmSaveStep,
    cancelSave = ::cancelSave,
    cancelFill = ::cancelFill,
    applyMask = ::applyMask,
    clearMask = ::clearMask,
    repeatPatch = ::repeatPatch,
    fillSelection = ::fillSelection,
    deselect = ::deselect,
    setCloneSource = ::setCloneSource,
    resetCloneSource = ::resetCloneSource,
    setSelectionMode = ::setSelectionMode,
    clearSelection = ::clearSelection,
    invertSelection = ::invertSelection,
    selectAll = ::selectAll,
    applyCrop = ::applyCrop,
    cancelCrop = ::resetCrop,
    turn = ::turn,
    setActiveLayer = ::setActiveLayer,
    setLayerVisible = ::setLayerVisible,
    moveLayer = ::moveLayer,
    mergeLayerDown = ::mergeLayerDown,
    removeLayer = ::removeLayer,
    pasteLayer = pasteLayer,
    copy = ::copy,
    cut = ::cut,
    exportLayer = ::exportLayer,
    dropImage = dropImage,
    nudgeLayer = ::nudgeLayer,
    endNudge = ::endNudge,
    messageShown = ::messageShown,
    discardRestored = ::discardRestored,
    openOffered = ::open,
    saveThenOpen = { openAfterSave(it); requestSave() },
    declineOffer = ::declineOffer,
    exit = { discardChanges(); exit() },
    hasBack = hasBack,
    quit = quit,
    errorLog = errors,
    setCompact = ::setCompact,
    startColorPick = ::startColorPick,
    skipColorPick = ::skipColorPick,
)
