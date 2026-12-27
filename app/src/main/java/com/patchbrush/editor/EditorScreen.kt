package com.patchbrush.editor

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.adaptive.currentWindowSize
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.draganddrop.toAndroidDragEvent
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import com.patchbrush.tv.ReviewStore
import com.patchbrush.tv.TvLibrary
import com.patchbrush.tv.TvScreen
import com.patchbrush.tv.rememberMediaLibrary
import com.patchbrush.tv.rememberReviewStore
import com.patchbrush.tv.rememberTvMode
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(
    model: EditorViewModel, onSaved: (Uri) -> Unit, onNewWindow: (Uri) -> Unit, onExit: () -> Unit, canvasWindow: CanvasWindow? = null,
    library: TvLibrary = rememberMediaLibrary(), reviews: ReviewStore = rememberReviewStore(), removesAreas: Boolean = false,
) {
    val ui by model.ui.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val recent = remember(context) { RecentImages(context.applicationContext.toolSettingsData, context.contentResolver) }
    val scope = rememberCoroutineScope()
    fun openPicked(uri: Uri) {
        model.open(uri)
        scope.launch { recent.add(uri) }
    }
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) openPicked(it) }
    val newWindow = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) onNewWindow(it) }
    val window = with(LocalDensity.current) { currentWindowSize().toSize().toDpSize() }
    val layout = editorLayout(window.width)
    val severalWindows = severalWindows(rememberIsDesktop(), layout)
    val files = rememberLauncherForActivityResult(OpenDocument()) { if (it != null) openPicked(it) }
    val image = model.canvas.image
    var browsing by rememberSaveable { mutableStateOf(false) }
    val saveAs = rememberLauncherForActivityResult(CreateDocument((image?.format ?: ImageFormat.PNG).mimeType)) { if (it != null) model.save(it) else model.cancelSave() }
    val askAccess = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) model.accessGranted() else model.requestSave(asNewFile = true)
    }
    val activity = LocalActivity.current
    LaunchedEffect(ui.saveStep) {
        val source = image?.file
        when (ui.saveStep) {
            SaveStep.CHOOSE_FILE -> {
                model.saveStepShown()
                try {
                    if (image != null) saveAs.launch(image.copyName)
                } catch (_: ActivityNotFoundException) {
                    model.cancelSave()
                    model.showMessage(Res.string.no_save_dialog)
                }
            }
            SaveStep.ASK_ACCESS -> if (source != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                model.saveStepShown()
                val request = MediaStore.createWriteRequest(context.contentResolver, listOf(source.target))
                askAccess.launch(IntentSenderRequest.Builder(request.intentSender).build())
            }
            else -> Unit
        }
    }
    LaunchedEffect(ui.savedTo) { ui.savedTo?.let(onSaved) }
    LaunchedEffect(ui.shared) {
        val uri = ui.shared ?: return@LaunchedEffect
        val to = ui.sharedTo
        val send = Intent(Intent.ACTION_SEND).setType(context.contentResolver.getType(uri))
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = ClipData.newRawUri(null, uri)
        model.shareShown()
        try {
            context.startActivity(if (to == null) Intent.createChooser(send, null) else send.setPackage(to))
        } catch (_: ActivityNotFoundException) {
            model.showMessage(Res.string.share_failed)
        }
    }
    fun pickImage(launcher: ActivityResultLauncher<PickVisualMediaRequest>) = try {
        launcher.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly))
    } catch (_: ActivityNotFoundException) {
        model.showMessage(Res.string.no_picker)
    }
    val sender = model.sender
    val senderName = remember(sender) { sender?.let(context.packageManager::imageReceiverName) }
    val actions = EditorActions(
        selectTool = model::selectTool,
        changeSettings = model::changeSettings,
        openImage = { pickImage(picker) },
        openInNewWindow = if (severalWindows) ({ pickImage(newWindow) }) else null,
        undo = model::undo,
        redo = model::redo,
        openFile = {
            try {
                files.launch(arrayOf("image/*"))
            } catch (_: ActivityNotFoundException) {
                model.showMessage(Res.string.no_picker)
            }
        },
        browse = { browsing = true },
        save = { model.requestSave() },
        saveAs = { model.requestSave(asNewFile = true) },
        share = { model.share() },
        sendBack = if (sender != null && senderName != null) SendBack(senderName) { model.share(sender) } else null,
        confirmSaveStep = model::confirmSaveStep,
        cancelSave = model::cancelSave,
        openOffered = model::open,
        saveThenOpen = { model.openAfterSave(it); model.requestSave() },
        declineOffer = model::declineOffer,
        cancelFill = model::cancelFill,
        errorLog = model.errors,
        setCompact = model::setCompact,
        startColorPick = model::startColorPick,
        skipColorPick = model::skipColorPick,
        applyMask = model::applyMask,
        clearMask = model::clearMask,
        fillSelection = model::fillSelection,
        deselect = model::deselect,
        setCloneSource = model::setCloneSource,
        resetCloneSource = model::resetCloneSource,
        setSelectionMode = model::setSelectionMode,
        clearSelection = model::clearSelection,
        invertSelection = model::invertSelection,
        selectAll = model::selectAll,
        applyCrop = model::applyCrop,
        cancelCrop = model::resetCrop,
        turn = model::turn,
        setActiveLayer = model::setActiveLayer,
        setLayerVisible = model::setLayerVisible,
        moveLayer = model::moveLayer,
        mergeLayerDown = model::mergeLayerDown,
        removeLayer = model::removeLayer,
        nudgeLayer = model::nudgeLayer,
        endNudge = model::endNudge,
        pasteImage = {
            val uri = context.getSystemService(ClipboardManager::class.java).primaryClip?.contentUri
            if (uri != null) model.open(uri) else model.showMessage(Res.string.paste_failed)
        },
        recentImages = recent::list,
        recentThumbnail = { uri, size -> recent.thumbnail(uri, size)?.asImageBitmap() },
        openRecent = model::open,
        pasteLayer = {
            val uri = context.getSystemService(ClipboardManager::class.java).primaryClip?.contentUri
            if (uri != null) model.pasteLayer(uri) else model.showMessage(Res.string.paste_failed)
        },
        copy = model::copy,
        cut = model::cut,
        exportLayer = model::exportLayer,
        dropImage = { dropped, at ->
            val event = dropped.toAndroidDragEvent()
            val uri = event.clipData?.contentUri
            if (uri == null || ui.busy) {
                false
            } else {
                val access = activity?.requestDragAndDropPermissions(event)
                val release = { access?.release() ?: Unit }
                if (model.canvas.image == null) model.openDropped(uri, release) else model.pasteLayer(uri, at, release)
                true
            }
        },
        messageShown = model::messageShown,
        discardRestored = model::discardRestored,
        exit = { model.discardChanges(); onExit() },
    )
    when {
        rememberTvMode() -> TvScreen(model, ui, actions, library, reviews, removesAreas)
        browsing -> TvScreen(model, ui, actions, library, reviews, onLeave = { browsing = false })
        else -> EditorTheme { EditorShell(ui, model.canvas, model, layout, actions, canvasWindow, currentFold(), isShort = window.height < 400.dp) }
    }
}

/** The name of an app that other apps can send images to, or null when it takes none. */
private fun PackageManager.imageReceiverName(app: String): String? =
    resolveActivity(Intent(Intent.ACTION_SEND).setType("image/png").setPackage(app), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.applicationInfo?.loadLabel(this)?.toString()

/** Below this, a half has no room for the controls or the canvas, as in a small window across the hinge. */
private val SMALLEST_HALF = 240.dp

@Composable
private fun currentFold(): Fold? {
    val activity = LocalActivity.current ?: return null
    val info by remember(activity) { WindowInfoTracker.getOrCreate(activity).windowLayoutInfo(activity) }.collectAsState(null)
    val feature = info?.displayFeatures?.firstNotNullOfOrNull { it as? FoldingFeature }?.takeIf { it.isSeparating } ?: return null
    val isTabletop = feature.orientation == FoldingFeature.Orientation.HORIZONTAL
    val window = currentWindowSize()
    return with(LocalDensity.current) {
        val before = (if (isTabletop) feature.bounds.top else feature.bounds.left).toDp()
        val hinge = (if (isTabletop) feature.bounds.height() else feature.bounds.width()).toDp()
        val after = (if (isTabletop) window.height else window.width).toDp() - before - hinge
        if (before < SMALLEST_HALF || after < SMALLEST_HALF) null else Fold(isTabletop, before, hinge, after)
    }
}

/** The resolved androidx.window has no width class above 840 dp. */
fun editorLayout(width: Dp): EditorLayout = when {
    width < 600.dp -> EditorLayout.COMPACT
    width < 840.dp -> EditorLayout.MEDIUM
    width < 1600.dp -> EditorLayout.EXPANDED
    else -> EditorLayout.EXTRA_LARGE
}

fun severalWindows(isDesktop: Boolean, layout: EditorLayout) = isDesktop || layout != EditorLayout.COMPACT

@Composable
fun EditorTheme(content: @Composable () -> Unit) =
    MaterialTheme(if (isSystemInDarkTheme()) darkColorScheme() else lightColorScheme(), content = content)

private object NoInput : ToolInput {
    override fun down(x: Float, y: Float, keys: HeldKeys, pressure: Float, eraser: Boolean) = Unit
    override fun move(x: Float, y: Float, pressure: Float) = Unit
    override fun up(x: Float, y: Float) = Unit
    override fun cancel() = Unit
}

@Composable
private fun PreviewShell(layout: EditorLayout) =
    EditorTheme { EditorShell(EditorUiState(tool = Tool.BRUSH), CanvasState(), NoInput, layout, EditorActions()) }

@Preview(name = "Compact", widthDp = 400, heightDp = 800)
@Composable
private fun CompactPreview() = PreviewShell(EditorLayout.COMPACT)

@Preview(name = "Medium", widthDp = 700, heightDp = 900)
@Composable
private fun MediumPreview() = PreviewShell(EditorLayout.MEDIUM)

@Preview(name = "Expanded", widthDp = 1280, heightDp = 800)
@Composable
private fun ExpandedPreview() = PreviewShell(EditorLayout.EXPANDED)

@Preview(name = "Extra-large", widthDp = 1800, heightDp = 1000)
@Composable
private fun ExtraLargePreview() = PreviewShell(EditorLayout.EXTRA_LARGE)
