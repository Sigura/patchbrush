package com.patchbrush.editor

import android.content.ClipData
import android.content.ClipboardManager
import android.net.Uri
import android.os.Build
import android.view.DragEvent
import androidx.activity.compose.BackHandler
import androidx.activity.compose.PredictiveBackHandler
import androidx.compose.foundation.focusable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.captionBar
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Redo
import androidx.compose.material.icons.automirrored.outlined.Undo
import androidx.compose.material.icons.outlined.Approval
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.AutoFixNormal
import androidx.compose.material.icons.outlined.Brush
import androidx.compose.material.icons.outlined.Colorize
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material.icons.outlined.Crop
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Gesture
import androidx.compose.material.icons.outlined.Healing
import androidx.compose.material.icons.outlined.HighlightAlt
import androidx.compose.material.icons.outlined.Layers
import androidx.compose.material.icons.outlined.OpenWith
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.Save
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Slider
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDefaults
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.round
import com.patchbrush.R
import core.document.Turn
import core.Point
import core.mask.MaskOp
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

enum class EditorLayout { COMPACT, MEDIUM, EXPANDED, EXTRA_LARGE }

/** A hinge that divides the window into two halves: `before` is the size of the upper or the left one, `after` of the other. */
class Fold(val isTabletop: Boolean, val before: Dp, val hinge: Dp, val after: Dp)

/** Shows the canvas in a window of its own. */
typealias CanvasWindow = @Composable (canvas: @Composable () -> Unit) -> Unit

/** Hands the image to the app that sent it. */
class SendBack(val app: String, val send: () -> Unit)

/** Everything the user can do outside the canvas. */
class EditorActions(
    val selectTool: (Tool) -> Unit = {},
    val changeSettings: (ToolSettings) -> Unit = {},
    val openImage: () -> Unit = {},
    val openFile: () -> Unit = {},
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
    val exportLayer: suspend (Int) -> Uri? = { null },
    /** False when the event has nothing to open. The point is in image coordinates. */
    val dropImage: (DragEvent, Point) -> Boolean = { _, _ -> false },
    val nudgeLayer: (Int, Int) -> Unit = { _, _ -> },
    val endNudge: () -> Unit = {},
    val messageShown: (Message) -> Unit = {},
    val discardRestored: () -> Unit = {},
    val openOffered: (Uri) -> Unit = {},
    val saveThenOpen: (Uri) -> Unit = {},
    val declineOffer: () -> Unit = {},
    val exit: () -> Unit = {},
    val errorLog: ErrorLog? = null,
)

private val Tool.icon: ImageVector
    get() = when (this) {
        Tool.PAN -> Icons.Outlined.PanTool
        Tool.BRUSH -> Icons.Outlined.Brush
        Tool.ERASER -> Icons.Outlined.AutoFixNormal
        Tool.WET -> Icons.Outlined.WaterDrop
        Tool.CLONE -> Icons.Outlined.Approval
        Tool.HEAL -> Icons.Outlined.Healing
        Tool.EYEDROPPER -> Icons.Outlined.Colorize
        Tool.CROP -> Icons.Outlined.Crop
        Tool.MOVE -> Icons.Outlined.OpenWith
        Tool.RECTANGLE -> Icons.Outlined.HighlightAlt
        Tool.LASSO -> Icons.Outlined.Gesture
        Tool.WAND -> Icons.Outlined.AutoFixHigh
    }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorShell(
    ui: EditorUiState, canvas: CanvasState, input: ToolInput, layout: EditorLayout, actions: EditorActions, canvasWindow: CanvasWindow? = null,
    fold: Fold? = null, isShort: Boolean = false,
) {
    val isTabletop = fold?.isTabletop == true
    val isBook = fold?.isTabletop == false
    val hidesStrip = isShort && layout == EditorLayout.COMPACT && fold == null
    var leave by remember { mutableStateOf<(() -> Unit)?>(null) }
    var layersOpen by rememberSaveable { mutableStateOf(false) }
    var stripOpen by rememberSaveable { mutableStateOf(false) }
    var helpOpen by rememberSaveable { mutableStateOf(false) }
    var openByDefaultHelp by rememberSaveable { mutableStateOf(false) }
    var errorsOpen by rememberSaveable { mutableStateOf(false) }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    val canvasFocus = remember { FocusRequester() }
    var hasFocus by remember { mutableStateOf(false) }
    var canvasFocused by remember { mutableStateOf(false) }
    val keys = ShortcutKeys(ui, canvas, input, actions, canvasFocused, canvasFocus::requestFocus) { helpOpen = true }
    var backProgress by remember { mutableFloatStateOf(0f) }
    val confirmThen = { action: () -> Unit -> if (ui.dirty) leave = action else action() }

    PredictiveBackHandler(enabled = ui.dirty) { events ->
        try {
            events.collect { backProgress = it.progress }
            leave = actions.exit
        } catch (_: CancellationException) {
            // The user swiped back again: stay in the editor.
        } finally {
            backProgress = 0f
        }
    }

    BackHandler(enabled = canvas.pointer != null) {
        if (canvas.pointerDown) {
            input.cancel()
            canvas.releasePointer()
        } else {
            canvas.pointer = null
        }
    }

    // Keys only arrive while something has the focus, and a focused button can disappear.
    LaunchedEffect(hasFocus) {
        if (hasFocus) return@LaunchedEffect
        canvas.comparing = false
        actions.endNudge()
        canvasFocus.requestFocus()
    }

    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.onFocusChanged { hasFocus = it.hasFocus }.onKeyEvent(keys::onKey).graphicsLayer {
                scaleX = 1f - 0.08f * backProgress
                scaleY = scaleX
            },
        ) {
            EditorTopBar(ui, canvas, labels = layout >= EditorLayout.EXPANDED && !isBook, actions, confirmThen, { openByDefaultHelp = true }, { errorsOpen = true }, { aboutOpen = true }) { helpOpen = true }
            // The canvas keeps its place in this tree in every layout, so a resize never restarts a gesture.
            Box(Modifier.weight(1f)) {
                Row(Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    if (if (fold == null) layout != EditorLayout.COMPACT else isBook) SideRail(ui.tool, actions.selectTool)
                    Column(Modifier.weight(1f)) {
                        if (canvasWindow == null) {
                            CanvasArea(
                                ui, canvas, input, actions, Modifier.weight(1f),
                                Modifier.focusRequester(canvasFocus).onFocusChanged { canvasFocused = it.isFocused },
                            ) { errorsOpen = true }
                        } else {
                            // Takes the focus in place of the canvas, so this window still gets keys.
                            Box(Modifier.weight(1f).fillMaxWidth().focusRequester(canvasFocus).focusable())
                        }
                        if (fold == null && layout < EditorLayout.EXPANDED && !hidesStrip) OptionsStrip(ui, canvas, actions) { layersOpen = !layersOpen }
                    }
                    if (isBook) {
                        val insets = WindowInsets.safeDrawing.asPaddingValues()
                        // A mirrored layout has the pane on the left.
                        val half = if (LocalLayoutDirection.current == LayoutDirection.Rtl) {
                            fold!!.before - insets.calculateLeftPadding(LayoutDirection.Rtl)
                        } else {
                            fold!!.after - insets.calculateRightPadding(LayoutDirection.Ltr)
                        }
                        Spacer(Modifier.width(fold.hinge))
                        SidePane(ui, canvas, actions, layers = true, Modifier.width(half))
                    }
                    if (fold == null && layout >= EditorLayout.EXPANDED) SidePane(ui, canvas, actions, layers = layout == EditorLayout.EXPANDED)
                    if (fold == null && (layout == EditorLayout.MEDIUM && layersOpen || layout == EditorLayout.EXTRA_LARGE)) {
                        LayersPane(ui, canvas, actions, Modifier.width(280.dp))
                    }
                }
                if (hidesStrip && stripOpen) {
                    // Over the canvas, which would have no room left next to it.
                    Box(
                        Modifier.align(Alignment.BottomCenter).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                            .verticalScroll(rememberScrollState()),
                    ) {
                        OptionsStrip(ui, canvas, actions, alwaysOpen = true) { layersOpen = !layersOpen }
                    }
                }
            }
            if (isTabletop) {
                Spacer(Modifier.height(fold!!.hinge))
                Row(Modifier.height(fold.after).windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))) {
                    val split = layout != EditorLayout.COMPACT
                    SideRail(ui.tool, actions.selectTool)
                    SidePane(ui, canvas, actions, layers = !split, Modifier.weight(1f))
                    if (split) LayersPane(ui, canvas, actions, Modifier.weight(1f))
                }
            }
            if (fold == null && layout == EditorLayout.COMPACT) {
                BottomRail(ui.tool, actions.selectTool) {
                    if (hidesStrip) {
                        TipIconButton(Icons.Outlined.Tune, stringResource(if (stripOpen) R.string.hide_options else R.string.show_options)) { stripOpen = !stripOpen }
                    }
                }
            }
        }
    }

    canvasWindow?.invoke {
        Surface(Modifier.fillMaxSize().onKeyEvent(keys::onKey)) {
            CanvasArea(ui, canvas, input, actions, Modifier, Modifier.onFocusChanged { canvasFocused = it.isFocused }) { errorsOpen = true }
        }
    }

    if (layersOpen && layout == EditorLayout.COMPACT && fold == null) {
        ModalBottomSheet(onDismissRequest = { layersOpen = false }) {
            LayerList(ui, canvas, actions, Modifier.verticalScroll(rememberScrollState()).padding(16.dp))
        }
    }
    SaveStepDialog(ui.saveStep, canvas.image, actions)
    if (helpOpen) ShortcutsDialog(Shortcut.available(actions.openInNewWindow != null)) { helpOpen = false }
    if (openByDefaultHelp) OpenByDefaultDialog { openByDefaultHelp = false }
    actions.errorLog?.let { if (errorsOpen) ErrorLogDialog(it) { errorsOpen = false } }
    if (aboutOpen) AboutDialog { aboutOpen = false }
    val canSave = !ui.busy && !ui.saving
    leave?.let { UnsavedDialog(canSave, onSave = actions.save, onDiscard = it, onClose = { leave = null }) }
    ui.offered?.let {
        UnsavedDialog(canSave, { actions.saveThenOpen(it) }, { actions.openOffered(it) }, actions.declineOffer)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorTopBar(
    ui: EditorUiState, canvas: CanvasState, labels: Boolean, actions: EditorActions, confirmThen: (() -> Unit) -> Unit,
    onOpenByDefault: () -> Unit, onErrors: () -> Unit, onAbout: () -> Unit, onHelp: () -> Unit,
) {
    val press = remember { MutableInteractionSource() }
    val comparing by press.collectIsPressedAsState()
    LaunchedEffect(comparing) { canvas.comparing = comparing }
    var menuOpen by remember { mutableStateOf(false) }
    TopAppBar(
        title = {},
        navigationIcon = { BarButton(Icons.AutoMirrored.Outlined.ArrowBack, R.string.back, labels) { confirmThen(actions.exit) } },
        actions = {
            BarButton(Icons.AutoMirrored.Outlined.Undo, R.string.undo, labels, ui.canUndo && !ui.busy, Shortcut.UNDO, onClick = actions.undo)
            BarButton(Icons.AutoMirrored.Outlined.Redo, R.string.redo, labels, ui.canRedo && !ui.busy, Shortcut.REDO, onClick = actions.redo)
            BarButton(Icons.Outlined.Compare, R.string.compare, labels, canvas.image != null, Shortcut.COMPARE, press) {}
            Box {
                BarButton(Icons.Outlined.Save, R.string.save_menu, labels) { menuOpen = true }
                DropdownMenu(menuOpen, onDismissRequest = { menuOpen = false }) {
                    val ready = !ui.busy && !ui.saving
                    MenuItem(R.string.save, ui.dirty && ready) { menuOpen = false; actions.save() }
                    MenuItem(R.string.save_as, ui.dirty && ready) { menuOpen = false; actions.saveAs() }
                    MenuItem(R.string.share, canvas.image != null && ready) { menuOpen = false; actions.share() }
                    actions.sendBack?.let {
                        MenuItem(stringResource(R.string.send_back, it.app), canvas.image != null && ready) { menuOpen = false; it.send() }
                    }
                    if (canvas.image != null && canvas.image?.format != ImageFormat.PNG) {
                        val quality = ui.settings.quality
                        Box(Modifier.width(300.dp).padding(horizontal = 12.dp)) {
                            ValueSlider(R.string.quality, quality.toFloat(), QUALITIES, quality.toString()) {
                                actions.changeSettings(ui.settings.copy(quality = it.roundToInt()))
                            }
                        }
                    }
                    HorizontalDivider()
                    MenuItem(R.string.open_image, true) { menuOpen = false; confirmThen(actions.openImage) }
                    MenuItem(R.string.open_file, true) { menuOpen = false; confirmThen(actions.openFile) }
                    MenuItem(R.string.browse, true) { menuOpen = false; confirmThen(actions.browse) }
                    actions.openInNewWindow?.let { open -> MenuItem(R.string.open_in_new_window, true) { menuOpen = false; open() } }
                    MenuItem(R.string.open_by_default, true) { menuOpen = false; onOpenByDefault() }
                    MenuItem(R.string.shortcuts, true) { menuOpen = false; onHelp() }
                    if (actions.errorLog != null) MenuItem(R.string.error_log, true) { menuOpen = false; onErrors() }
                    MenuItem(R.string.about, true) { menuOpen = false; onAbout() }
                }
            }
        },
        // A desktop window reports its title bar as a caption bar, not as a status bar.
        windowInsets = WindowInsets.statusBars.union(WindowInsets.captionBar)
            .union(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal)),
    )
}

@Composable
private fun MenuItem(label: Int, enabled: Boolean, shortcut: Shortcut? = null, onClick: () -> Unit) =
    MenuItem(stringResource(label), enabled, shortcut, onClick)

@Composable
private fun MenuItem(label: String, enabled: Boolean, shortcut: Shortcut? = null, onClick: () -> Unit) = DropdownMenuItem(
    text = { Text(label) }, onClick = onClick, modifier = Modifier.hand(),
    trailingIcon = shortcut?.let { { Text(it.chords.first().text) } }, enabled = enabled,
)

/** For everything that can be clicked. */
internal fun Modifier.hand() = pointerHoverIcon(PointerIcon.Hand).focusRing()

/** Shows which control the keyboard acts on. */
internal fun Modifier.focusRing() = composed {
    var focused by remember { mutableStateOf(false) }
    val visible = focused && LocalInputModeManager.current.inputMode == InputMode.Keyboard
    val color = MaterialTheme.colorScheme.onSurface
    onFocusChanged { focused = it.isFocused }.drawWithContent {
        drawContent()
        if (!visible) return@drawWithContent
        val width = 2.dp.toPx()
        drawRoundRect(
            color, Offset(width / 2, width / 2), Size(size.width - width, size.height - width), CornerRadius(8.dp.toPx()), Stroke(width),
        )
    }
}

private fun withKeys(label: String, shortcut: Shortcut?) = if (shortcut == null) label else "$label (${shortcut.keys})"

private const val TOOLTIP_DELAY_MS = 500L

/** Shows `text` while the mouse rests on the content. Touch shows none: Compare is held down, and a tooltip would end that. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun Tip(text: String, content: @Composable () -> Unit) {
    val state = rememberTooltipState(isPersistent = true)
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    LaunchedEffect(hovered) {
        if (hovered) {
            delay(TOOLTIP_DELAY_MS)
            state.show()
        } else {
            state.dismiss()
        }
    }
    TooltipBox(
        TooltipDefaults.rememberPlainTooltipPositionProvider(), { PlainTooltip { Text(text) } }, state,
        Modifier.hoverable(interaction), focusable = false, enableUserInput = false, content = content,
    )
}

@Composable
internal fun TipIconButton(
    icon: ImageVector,
    label: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shortcut: Shortcut? = null,
    interaction: MutableInteractionSource? = null,
    onClick: () -> Unit,
) = Tip(withKeys(label, shortcut)) {
    IconButton(onClick, Modifier.hand(), enabled, interactionSource = interaction) { Icon(icon, label, modifier) }
}

@Composable
private fun BarButton(
    icon: ImageVector,
    label: Int,
    showLabel: Boolean,
    enabled: Boolean = true,
    shortcut: Shortcut? = null,
    interaction: MutableInteractionSource? = null,
    onClick: () -> Unit,
) {
    val text = stringResource(label)
    if (showLabel) {
        val button = @Composable {
            TextButton(onClick, Modifier.hand(), enabled = enabled, interactionSource = interaction) {
                Icon(icon, contentDescription = null, Modifier.padding(end = 8.dp))
                Text(text)
            }
        }
        if (shortcut == null) button() else Tip(withKeys(text, shortcut), button)
    } else {
        TipIconButton(icon, text, enabled = enabled, shortcut = shortcut, interaction = interaction, onClick = onClick)
    }
}

@Composable
private fun SideRail(selected: Tool, onSelect: (Tool) -> Unit) {
    Surface(Modifier.fillMaxHeight().width(80.dp), tonalElevation = 1.dp) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) { Tool.entries.forEach { ToolButton(it, it == selected, onSelect) } }
    }
}

@Composable
private fun BottomRail(selected: Tool, onSelect: (Tool) -> Unit, before: @Composable () -> Unit) {
    Surface(Modifier.fillMaxWidth(), tonalElevation = 1.dp) {
        Row(
            Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            before()
            Row(Modifier.horizontalScroll(rememberScrollState())) { Tool.entries.forEach { ToolButton(it, it == selected, onSelect) } }
        }
    }
}

@Composable
private fun ToolButton(tool: Tool, selected: Boolean, onSelect: (Tool) -> Unit) {
    val name = stringResource(tool.label)
    val color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
    Tip(withKeys(name, Shortcut.of(tool))) {
        Column(
            Modifier
                .testTag("tool-${tool.name}")
                .size(80.dp, 60.dp)
                .hand()
                .selectable(selected, role = Role.RadioButton) { onSelect(tool) }
                .padding(vertical = 8.dp, horizontal = 4.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(tool.icon, contentDescription = name, tint = color)
            Text(
                name,
                Modifier.clearAndSetSemantics {},
                color = color,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun CanvasArea(
    ui: EditorUiState, canvas: CanvasState, input: ToolInput, actions: EditorActions, modifier: Modifier, canvasModifier: Modifier,
    onDetails: () -> Unit,
) {
    var menuAt by remember { mutableStateOf<Offset?>(null) }
    var focused by remember { mutableStateOf(false) }
    val image = canvas.image
    // The search for the next control skips what lies over the one that has the focus.
    val canvasFocus = remember { FocusRequester() }
    val openFocus = remember { FocusRequester() }
    val sizeFocus = remember { FocusRequester() }
    val cancelFocus = remember { FocusRequester() }
    val undoFocus = remember { FocusRequester() }
    // Two while one message fades out and the next one is already there.
    var undoButtons by remember { mutableIntStateOf(0) }
    var undoFocused by remember { mutableStateOf(false) }
    // While the message fades out. Once its button is gone, Compose gives the focus to the first control, which is Back.
    LaunchedEffect(ui.message) { if (undoFocused) canvasFocus.requestFocus() }
    val links = Modifier.focusRequester(canvasFocus).onFocusChanged { focused = it.isFocused }.focusProperties {
        if (image == null) down = openFocus
        if (image != null && ui.tool.hasBrushSize) left = sizeFocus
        if (image != null && ui.progress != null) up = cancelFocus
        if (undoButtons > 0) down = undoFocus
    }
    val oneTap = when (ui.tool) {
        Tool.WAND, Tool.EYEDROPPER -> true
        Tool.CLONE -> ui.settingCloneSource || canvas.cloneSource == null
        else -> false
    }
    Box(modifier.imageDropTarget { event, at -> actions.dropImage(event, canvas.toImage(at.x, at.y)) }) {
        // Below the canvas, which takes the input. What the layer shows lies over the window all the same.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && image != null && canvas.penSeen) StrokeLayerView(canvas)
        EditorCanvas(canvas, ui.tool, ui.settings, ui.busy, oneTap, input, onMenu = { if (canvas.image != null) menuAt = it }, canvasModifier.then(links))
        if (image == null) {
            Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(stringResource(ui.message?.text ?: R.string.no_image), Modifier.padding(16.dp))
                Button(actions.openImage, Modifier.focusRequester(openFocus).hand()) { Text(stringResource(R.string.open_image)) }
                if (ui.message?.action == MessageAction.DETAILS) TextButton(onDetails, Modifier.hand()) { Text(stringResource(R.string.error_details)) }
            }
            return@Box
        }
        if (ui.tool.hasBrushSize) {
            BrushSizeSlider(ui.settings, actions.changeSettings, Modifier.align(Alignment.CenterStart), Modifier.focusRequester(sizeFocus).focusProperties { right = canvasFocus })
        }
        if (canvas.pointer != null || focused && isTelevision) {
            Chip(Modifier.align(Alignment.BottomStart)) { Text(stringResource(remoteHint(canvas, ui.tool)), style = MaterialTheme.typography.labelMedium) }
        }
        // The size can change with any edit.
        canvas.revision
        val percent = (canvas.view.scale * 100).roundToInt()
        Chip(Modifier.align(Alignment.BottomEnd)) {
            Text(stringResource(R.string.image_status, image.width, image.height, percent), style = MaterialTheme.typography.labelMedium)
        }
        if (ui.progress != null) FillProgress(ui.progress, actions.cancelFill, Modifier.align(Alignment.TopCenter), Modifier.focusRequester(cancelFocus))
        if (ui.saving) Chip(Modifier.align(Alignment.TopCenter)) { Text(stringResource(R.string.saving)) }
        MessageBar(
            ui.message, actions, Modifier.align(Alignment.BottomCenter),
            Modifier.focusRequester(undoFocus).onFocusChanged { undoFocused = it.isFocused }.focusProperties { up = canvasFocus },
            onUndoShown = { shown -> undoButtons += if (shown) 1 else -1 },
            onDetails = onDetails,
        )
        menuAt?.let { at -> Box(Modifier.offset { at.round() }) { CanvasMenu(ui, canvas, at, actions) { menuAt = null } } }
    }
}

private fun remoteHint(canvas: CanvasState, tool: Tool) = when {
    canvas.pointer == null -> R.string.remote_start
    tool == Tool.PAN -> R.string.remote_pan
    canvas.pointerDown -> R.string.remote_drag
    else -> R.string.remote_move
}

/** What a right-click on the image or a held OK key opens. */
@Composable
private fun CanvasMenu(ui: EditorUiState, canvas: CanvasState, at: Offset, actions: EditorActions, onClose: () -> Unit) {
    @Composable
    fun Item(label: Int, enabled: Boolean, action: () -> Unit, shortcut: Shortcut? = null) =
        MenuItem(label, enabled && !ui.busy, shortcut) { onClose(); action() }
    DropdownMenu(expanded = true, onDismissRequest = onClose, Modifier.testTag("canvas-menu")) {
        Item(R.string.undo, ui.canUndo, actions.undo, Shortcut.UNDO)
        Item(R.string.redo, ui.canRedo, actions.redo, Shortcut.REDO)
        Item(R.string.cut, true, actions.cut, Shortcut.CUT)
        Item(R.string.copy, true, actions.copy, Shortcut.COPY)
        Item(R.string.paste_as_layer, true, actions.pasteLayer, Shortcut.PASTE)
        if (ui.selectionPresent) {
            HorizontalDivider()
            Item(R.string.selection_fill, true, actions.fillSelection, Shortcut.FILL_SELECTION)
            Item(R.string.selection_clear, true, actions.clearSelection, Shortcut.CLEAR_SELECTION)
            Item(R.string.selection_invert, true, actions.invertSelection, Shortcut.INVERT_SELECTION)
            Item(R.string.selection_none, true, actions.deselect, Shortcut.DESELECT)
        }
        HorizontalDivider()
        // These leave the menu open, to zoom by several steps.
        MenuItem(R.string.shortcut_zoom_in, true, Shortcut.ZOOM_IN) { canvas.zoomBy(ZOOM_STEP, at.x, at.y) }
        MenuItem(R.string.shortcut_zoom_out, true, Shortcut.ZOOM_OUT) { canvas.zoomBy(1 / ZOOM_STEP, at.x, at.y) }
        MenuItem(R.string.shortcut_fit, true, Shortcut.FIT) { onClose(); canvas.fit() }
    }
}

@Composable
internal fun Chip(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(modifier.padding(8.dp), shape = MaterialTheme.shapes.small, tonalElevation = 3.dp, shadowElevation = 1.dp) {
        Box(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) { content() }
    }
}

@Composable
internal fun MessageBar(
    message: Message?, actions: EditorActions, modifier: Modifier, undoModifier: Modifier = Modifier, onUndoShown: (Boolean) -> Unit = {},
    onDetails: () -> Unit = {},
) {
    val host = remember { SnackbarHostState() }
    val text = message?.let { stringResource(it.text) }
    val label = when (message?.action) {
        MessageAction.UNDO -> stringResource(R.string.undo)
        MessageAction.DISCARD -> stringResource(R.string.discard)
        MessageAction.DETAILS -> stringResource(R.string.error_details)
        null -> null
    }
    LaunchedEffect(message) {
        if (message == null || text == null) return@LaunchedEffect
        val result = if (label != null) {
            host.showSnackbar(text, label, duration = SnackbarDuration.Long)
        } else {
            host.showSnackbar(text)
        }
        if (result == SnackbarResult.ActionPerformed) {
            when (message.action) {
                MessageAction.DISCARD -> actions.discardRestored()
                MessageAction.DETAILS -> onDetails()
                else -> actions.undo()
            }
        }
        actions.messageShown(message)
    }
    SnackbarHost(host, modifier) { data ->
        val action = data.visuals.actionLabel
        Snackbar(
            Modifier.padding(12.dp),
            action = if (action == null) null else ({
                DisposableEffect(Unit) {
                    onUndoShown(true)
                    onDispose { onUndoShown(false) }
                }
                TextButton(data::performAction, undoModifier, colors = ButtonDefaults.textButtonColors(contentColor = SnackbarDefaults.actionColor)) {
                    Text(action)
                }
            }),
        ) { Text(data.visuals.message) }
    }
}

@Composable
private fun FillProgress(progress: Float, onCancel: () -> Unit, modifier: Modifier, buttonModifier: Modifier) = Chip(modifier.testTag("fill-progress")) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator({ progress }, Modifier.size(20.dp))
        Text(stringResource(R.string.filling, (progress * 100).roundToInt()), Modifier.padding(start = 12.dp, end = 4.dp))
        TextButton(onCancel, buttonModifier.hand()) { Text(stringResource(R.string.cancel)) }
    }
}

/** A Material slider turned upright: its left end is at the bottom. */
@Composable
private fun BrushSizeSlider(settings: ToolSettings, onChange: (ToolSettings) -> Unit, modifier: Modifier, sliderModifier: Modifier) {
    val name = stringResource(R.string.brush_size)
    Box(modifier.systemGestureExclusion()) {
        Slider(
            settings.size,
            { onChange(settings.withSize(it)) },
            sliderModifier
                .sliderKeys(settings.size, settings.sizes, upright = true) { onChange(settings.withSize(it)) }
                .focusRing()
                .semantics { contentDescription = name }
                .graphicsLayer {
                    rotationZ = 270f
                    transformOrigin = TransformOrigin(0f, 0f)
                }
                .layout { measurable, c ->
                    val placeable = measurable.measure(Constraints(c.minHeight, c.maxHeight, c.minWidth, c.maxWidth))
                    layout(placeable.height, placeable.width) { placeable.place(-placeable.width, 0) }
                }
                .width(200.dp)
                .height(48.dp),
            valueRange = settings.sizes,
        )
    }
}

@Composable
private fun OptionsStrip(ui: EditorUiState, canvas: CanvasState, actions: EditorActions, alwaysOpen: Boolean = false, onLayers: () -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    Surface(Modifier.fillMaxWidth(), tonalElevation = 2.dp) {
        Column {
            Row(Modifier.padding(start = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(ui.tool.label), Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                TipIconButton(Icons.Outlined.Layers, stringResource(R.string.layers), onClick = onLayers)
                if (!alwaysOpen) {
                    val icon = if (open) Icons.Outlined.ExpandMore else Icons.Outlined.ExpandLess
                    TipIconButton(icon, stringResource(if (open) R.string.hide_options else R.string.show_options)) { open = !open }
                }
            }
            ToolButtons(ui, canvas, actions, Modifier.padding(horizontal = 16.dp))
            if (open || alwaysOpen) {
                ToolOptions(
                    ui.tool, ui.settings, actions.changeSettings,
                    Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                )
            }
        }
    }
}

@Composable
private fun LayersPane(ui: EditorUiState, canvas: CanvasState, actions: EditorActions, modifier: Modifier) {
    Surface(modifier.fillMaxHeight().testTag("layers-pane"), tonalElevation = 1.dp) {
        LayerList(
            ui, canvas, actions,
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        )
    }
}

@Composable
private fun SidePane(ui: EditorUiState, canvas: CanvasState, actions: EditorActions, layers: Boolean, modifier: Modifier = Modifier.width(320.dp)) {
    Surface(modifier.fillMaxHeight().testTag("options-pane"), tonalElevation = 1.dp) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(16.dp)
                .windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)),
        ) {
            Text(stringResource(ui.tool.label), style = MaterialTheme.typography.titleMedium)
            ToolOptions(ui.tool, ui.settings, actions.changeSettings, Modifier.padding(vertical = 8.dp))
            ToolButtons(ui, canvas, actions)
            if (layers) {
                HorizontalDivider()
                LayerList(ui, canvas, actions, Modifier.padding(top = 16.dp))
            }
        }
    }
}

@Composable
internal fun SaveStepDialog(step: SaveStep?, image: EditorImage?, actions: EditorActions) {
    if (image == null || step != SaveStep.HDR_NOTICE && step != SaveStep.REDUCED_SIZE) return
    val reduced = step == SaveStep.REDUCED_SIZE
    val document = image.document
    AlertDialog(
        onDismissRequest = actions.cancelSave,
        title = { Text(stringResource(if (reduced) R.string.reduced_title else R.string.hdr_title)) },
        text = {
            Text(
                if (reduced) {
                    stringResource(R.string.reduced_text, document.width, document.height, image.width, image.height, image.limits.pixels / 1_000_000)
                } else {
                    stringResource(R.string.hdr_text)
                },
            )
        },
        confirmButton = {
            TextButton(actions.confirmSaveStep, Modifier.hand()) {
                Text(if (reduced) stringResource(R.string.save_as_size, document.width, document.height) else stringResource(R.string.save))
            }
        },
        dismissButton = { TextButton(actions.cancelSave, Modifier.hand()) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
internal fun UnsavedDialog(canSave: Boolean, onSave: () -> Unit, onDiscard: () -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.unsaved_title)) },
        text = { Text(stringResource(R.string.unsaved_text)) },
        confirmButton = { TextButton({ onClose(); onSave() }, Modifier.hand(), enabled = canSave) { Text(stringResource(R.string.save)) } },
        dismissButton = {
            Row {
                TextButton({ onClose(); onDiscard() }, Modifier.hand()) { Text(stringResource(R.string.discard)) }
                TextButton(onClose, Modifier.hand()) { Text(stringResource(R.string.cancel)) }
            }
        },
    )
}

@Composable
private fun ShortcutsDialog(available: List<Shortcut>, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.shortcuts)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                for ((group, shortcuts) in available.groupBy { it.group }) {
                    Text(stringResource(group.label), Modifier.padding(top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.titleSmall)
                    for (shortcut in shortcuts) {
                        // Without a pointer, the focus is what scrolls the list.
                        Row(Modifier.fillMaxWidth().focusRing().focusable().padding(4.dp)) {
                            Text(stringResource(shortcut.label), Modifier.weight(1f))
                            Text(shortcut.keys, Modifier.weight(1f).padding(start = 16.dp))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
private fun ErrorLogDialog(log: ErrorLog, onClose: () -> Unit) {
    val entries by log.entries.collectAsState()
    val context = LocalContext.current
    val title = stringResource(R.string.error_log)
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM) }
    fun LoggedError.lines() = listOf(format.format(Date(time)) + if (image.isEmpty()) "" else "  $image", message, cause)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(title) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (entries.isEmpty()) Text(stringResource(R.string.error_log_empty))
                for (entry in entries.asReversed()) {
                    val (heading, message, cause) = entry.lines()
                    // Without a pointer, the focus is what scrolls the list.
                    Column(Modifier.fillMaxWidth().focusRing().focusable().padding(4.dp)) {
                        Text(heading, style = MaterialTheme.typography.labelMedium)
                        Text(message)
                        Text(cause, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(R.string.close)) } },
        dismissButton = {
            Row {
                TextButton(
                    {
                        val report = entries.asReversed().joinToString("\n\n") { it.lines().joinToString("\n") }
                        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(title, report))
                    },
                    Modifier.hand(), enabled = entries.isNotEmpty(),
                ) { Text(stringResource(R.string.copy)) }
                TextButton(log::clear, Modifier.hand(), enabled = entries.isNotEmpty()) { Text(stringResource(R.string.error_log_clear)) }
            }
        },
    )
}

@Composable
private fun OpenByDefaultDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.open_by_default)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                for (text in listOf(R.string.open_by_default_choose, R.string.open_by_default_clear, R.string.open_by_default_share)) {
                    // Without a pointer, the focus is what scrolls the text.
                    Text(stringResource(text), Modifier.focusRing().focusable())
                }
            }
        },
        confirmButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(R.string.close)) } },
    )
}

@Composable
internal fun AboutDialog(onClose: () -> Unit) {
    val context = LocalContext.current
    val version = remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.about)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                val texts = listOf(
                    stringResource(R.string.about_version, version),
                    stringResource(R.string.about_licence),
                    stringResource(R.string.about_source, stringResource(R.string.source_url)),
                    stringResource(R.string.about_licence_text, stringResource(R.string.licence_url)),
                )
                for (text in texts) {
                    // Without a pointer, the focus is what scrolls the text.
                    Text(text, Modifier.focusRing().focusable())
                }
            }
        },
        confirmButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(R.string.close)) } },
    )
}
