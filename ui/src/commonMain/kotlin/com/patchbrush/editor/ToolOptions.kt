package com.patchbrush.editor

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.RotateLeft
import androidx.compose.material.icons.automirrored.outlined.RotateRight
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Flip
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import core.brush.TipShape
import core.brush.argbOf
import core.brush.hsvOf
import core.document.Turn
import core.layer.cropResult
import core.mask.MaskOp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

private val COLORS = listOf(
    0xFF000000, 0xFF757575, 0xFFFFFFFF, 0xFFD32F2F, 0xFFF57C00, 0xFFFBC02D,
    0xFF388E3C, 0xFF00897B, 0xFF1976D2, 0xFF512DA8, 0xFFC2185B, 0xFF6D4C41,
).map { it.toInt() }

/** The options of `tool`, as a column that the caller makes scrollable. Those that are seldom changed wait under "More settings". */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolOptions(tool: Tool, s: ToolSettings, canvas: CanvasState, onChange: (ToolSettings) -> Unit, modifier: Modifier = Modifier, neuralFill: Boolean = false) {
    val neural = neuralFill && s.fillEngine == FillEngine.NEURAL
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (tool.hasBrushSize) {
            val unit = if (s.sizeMode == SizeMode.SCREEN) Res.string.value_dp else Res.string.value_px
            val image = canvas.image
            val size = s.sizeIn(image)
            ValueSlider(
                Res.string.option_size, sizeToSlider(size), sizeSliderRange(s.sizes(image)), stringResource(unit, size.roundToInt()),
                onStep = { onChange(s.resized(it > 0, image)) },
            ) { onChange(s.withSize(sliderToSize(it))) }
            Choices(SizeMode.entries, s.sizeMode, { stringResource(it.label) }) { onChange(s.copy(sizeMode = it)) }
            val inImage = s.diameterInImage(canvas.view.scale, canvas.density, image)
            val other = if (s.sizeMode == SizeMode.SCREEN) stringResource(Res.string.size_in_image, "%.1f".format(inImage))
            else stringResource(Res.string.size_on_screen, "%.1f".format(inImage * canvas.view.scale / canvas.density))
            Text(other, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        val paints = tool.hasBrushSize && tool != Tool.HEAL
        if (paints) {
            Labelled(Res.string.option_tip_shape) {
                Choices(TipShape.entries, s.tipShape, { stringResource(it.label) }) { onChange(s.copy(tipShape = it)) }
            }
            Percent(Res.string.option_hardness, s.hardness, 0f) { onChange(s.copy(hardness = it)) }
            Percent(Res.string.option_opacity, s.opacity, 0.01f) { onChange(s.copy(opacity = it)) }
        }
        when (tool) {
            Tool.WET -> {
                Percent(Res.string.option_wetness, s.wetness, 0f) { onChange(s.copy(wetness = it)) }
                Percent(Res.string.option_mix, s.mix, 0f) { onChange(s.copy(mix = it)) }
            }
            Tool.CROP -> {
                Choices(CropRatio.entries, s.cropRatio, { it.text() }) { onChange(s.copy(cropRatio = it)) }
                Choices(
                    listOf(1, 8, 64),
                    s.cropSnap,
                    { if (it == 1) stringResource(Res.string.snap_none) else stringResource(Res.string.snap_multiple, it) },
                ) { onChange(s.copy(cropSnap = it)) }
            }
            Tool.WAND -> ValueSlider(Res.string.option_tolerance, s.tolerance.toFloat(), 0f..255f, s.tolerance.toString()) {
                onChange(s.copy(tolerance = it.roundToInt()))
            }
            Tool.HEAL -> {
                Percent(Res.string.option_heal_strength, s.healStrength, 0.05f) { onChange(s.copy(healStrength = it)) }
                if (neuralFill) {
                    Labelled(Res.string.option_engine) {
                        Choices(FillEngine.entries, s.fillEngine, { stringResource(it.label) }) { onChange(s.copy(fillEngine = it)) }
                    }
                }
                // The model sees a square of its own and compares no patches.
                if (!neural) {
                    Labelled(Res.string.option_search_area) {
                        Choices(SearchArea.entries, s.searchArea, { stringResource(it.label) }) { onChange(s.copy(searchArea = it)) }
                    }
                }
            }
            Tool.PAN, Tool.MOVE -> Text(stringResource(Res.string.no_options))
            else -> Unit
        }
        if (tool.usesColor) {
            var picking by rememberSaveable { mutableStateOf(false) }
            FlowRow { COLORS.forEach { Swatch(Res.string.option_color, it, it == s.color) { onChange(s.withColor(it)) } } }
            if (s.recentColors.isNotEmpty()) {
                Text(stringResource(Res.string.recent_colors), style = MaterialTheme.typography.labelLarge)
                FlowRow { s.recentColors.forEach { Swatch(Res.string.option_recent_color, it, it == s.color) { onChange(s.withColor(it)) } } }
            }
            TextButton({ picking = true }, Modifier.hand()) { Text(stringResource(Res.string.other_color)) }
            if (picking) ColorDialog(s.color, onPick = { onChange(s.withColor(it)) }) { picking = false }
            if (tool.picksColorFirst) Toggle(Res.string.option_pick_on_select, s.pickOnSelect) { onChange(s.copy(pickOnSelect = it)) }
        }
        if (!tool.hasBrushSize && !tool.selects && !tool.usesColor) return@Column
        val more = s.moreOptions
        TextButton({ onChange(s.copy(moreOptions = !more)) }, Modifier.hand()) {
            Icon(if (more) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, null)
            Text(stringResource(if (more) Res.string.fewer_settings else Res.string.more_settings), Modifier.padding(start = 8.dp))
        }
        if (!more) return@Column
        if (paints) {
            Percent(Res.string.option_flow, s.flow, 0.01f) { onChange(s.copy(flow = it)) }
            Percent(Res.string.option_spacing, s.spacing, 0.02f) { onChange(s.copy(spacing = it)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Toggle(Res.string.option_pressure_size, s.pressureSize) { onChange(s.copy(pressureSize = it)) }
                Toggle(Res.string.option_pressure_flow, s.pressureFlow) { onChange(s.copy(pressureFlow = it)) }
            }
        }
        if (tool == Tool.CLONE) Toggle(Res.string.option_sample_merged, s.cloneMerged) { onChange(s.copy(cloneMerged = it)) }
        if (tool == Tool.HEAL) {
            if (!neural) {
                ValueSlider(
                    Res.string.option_detail_size, s.patchRadius.toFloat(), PATCH_RADII,
                    stringResource(Res.string.value_px, s.patchRadius), steps = 5,
                ) { onChange(s.copy(patchRadius = it.roundToInt())) }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Toggle(Res.string.option_auto_apply, s.autoApply) { onChange(s.copy(autoApply = it)) }
                Toggle(Res.string.option_show_mask, s.showMask) { onChange(s.copy(showMask = it)) }
                Toggle(Res.string.option_pressure_mask, s.pressureMask) { onChange(s.copy(pressureMask = it)) }
            }
        }
        if (tool.hasBrushSize || tool.selects) Toggle(Res.string.option_pen_only, s.penOnly) { onChange(s.copy(penOnly = it)) }
        if (tool.usesColor) {
            Choices(listOf(1, 3, 5), s.sampleSize, { stringResource(Res.string.option_sample_size, it) }) { onChange(s.copy(sampleSize = it)) }
        }
    }
}

/** Buttons that act on what is painted or selected. They stay visible while the options are closed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
/** `withRepeat` is false where the bar above already has Repeat. */
fun ToolButtons(ui: EditorUiState, canvas: CanvasState, actions: EditorActions, modifier: Modifier = Modifier, withRepeat: Boolean = true) {
    val maskPresent = canvas.mask.isNotEmpty()
    when (ui.tool) {
        Tool.HEAL -> {
            val masking = !ui.settings.autoApply || maskPresent && !ui.busy
            val repeats = withRepeat && canvas.lastPatch != null
            if (masking || repeats) FlowRow(modifier) {
                if (masking) {
                    ActionButton(Res.string.mask_apply, maskPresent && !ui.busy, actions.applyMask)
                    ActionButton(Res.string.mask_clear, maskPresent && !ui.busy, actions.clearMask)
                }
                if (repeats) ActionButton(Res.string.patch_repeat, !ui.busy, actions.repeatPatch)
            }
        }
        Tool.CROP -> canvas.image?.document?.let { document ->
            canvas.revision
            val result = canvas.crop?.let { cropResult(it, ui.settings.cropSnap, document.width, document.height) }
            FlowRow(modifier, verticalArrangement = Arrangement.Center) {
                val size = if (result == null) stringResource(Res.string.crop_too_small) else stringResource(Res.string.crop_size, result.w, result.h)
                Text(size, Modifier.align(Alignment.CenterVertically).padding(end = 8.dp), style = MaterialTheme.typography.labelLarge)
                val changes = result != null && (result.w != document.width || result.h != document.height)
                ActionButton(Res.string.crop_apply, changes && !ui.busy, actions.applyCrop)
                ActionButton(Res.string.cancel, !ui.busy, actions.cancelCrop)
                TurnButton(Icons.AutoMirrored.Outlined.RotateLeft, Res.string.rotate_left, !ui.busy) { actions.turn(Turn.LEFT) }
                TurnButton(Icons.AutoMirrored.Outlined.RotateRight, Res.string.rotate_right, !ui.busy) { actions.turn(Turn.RIGHT) }
                TurnButton(Icons.Outlined.Flip, Res.string.flip_horizontal, !ui.busy) { actions.turn(Turn.FLIP_HORIZONTAL) }
                TurnButton(Icons.Outlined.Flip, Res.string.flip_vertical, !ui.busy, Modifier.rotate(90f)) { actions.turn(Turn.FLIP_VERTICAL) }
            }
        }
        Tool.CLONE -> FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.Center) {
            Toggle(Res.string.clone_set_source, ui.settingCloneSource, actions.setCloneSource)
            ActionButton(Res.string.clone_reset_source, canvas.cloneSet != null && !ui.busy, actions.resetCloneSource)
            Toggle(Res.string.clone_line, ui.settings.cloneLine) { actions.changeSettings(ui.settings.copy(cloneLine = it)) }
        }
        Tool.RECTANGLE, Tool.LASSO, Tool.WAND -> Column(modifier) {
            val ready = ui.selectionPresent && !ui.busy
            Choices(listOf(Tool.RECTANGLE, Tool.LASSO, Tool.WAND), ui.tool, { stringResource(it.selectLabel) }, actions.selectTool)
            Choices(MaskOp.entries, ui.selectionMode, { stringResource(it.label) }, actions.setSelectionMode)
            FlowRow {
                ActionButton(Res.string.selection_fill, ready, actions.fillSelection)
                ActionButton(Res.string.selection_clear, ready, actions.clearSelection)
                ActionButton(Res.string.cut, ready, actions.cut)
                ActionButton(Res.string.copy, ready, actions.copy)
                ActionButton(Res.string.selection_invert, !ui.busy, actions.invertSelection)
                ActionButton(Res.string.selection_all, !ui.busy, actions.selectAll)
                ActionButton(Res.string.selection_none, ready, actions.deselect)
            }
            if (!ui.selectionPresent) Text(stringResource(Res.string.selection_needed), style = MaterialTheme.typography.bodySmall)
        }
        else -> Unit
    }
}

@Composable
private fun TurnButton(icon: ImageVector, label: StringResource, enabled: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) =
    TipIconButton(icon, stringResource(label), modifier, enabled, onClick = onClick)

@Composable
fun ActionButton(label: StringResource, enabled: Boolean, onClick: () -> Unit) =
    TextButton(onClick, Modifier.hand(), enabled = enabled) { Text(stringResource(label)) }

@Composable
private fun Labelled(label: StringResource, content: @Composable () -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(label), Modifier.width(80.dp), style = MaterialTheme.typography.labelLarge)
        content()
    }
}

private val Tool.selectLabel: StringResource
    get() = when (this) {
        Tool.LASSO -> Res.string.select_lasso
        Tool.WAND -> Res.string.select_wand
        else -> Res.string.select_rectangle
    }

private val MaskOp.label: StringResource
    get() = when (this) {
        MaskOp.REPLACE -> Res.string.selection_replace
        MaskOp.ADD -> Res.string.selection_add
        MaskOp.SUBTRACT -> Res.string.selection_subtract
    }

@Composable
private fun CropRatio.text(): String = when (this) {
    CropRatio.FREE -> stringResource(Res.string.crop_free)
    CropRatio.ORIGINAL -> stringResource(Res.string.crop_original)
    else -> label.orEmpty()
}

@Composable
private fun Percent(label: StringResource, value: Float, min: Float, onChange: (Float) -> Unit) =
    ValueSlider(label, value, min..1f, stringResource(Res.string.value_percent, (value * 100).roundToInt()), onChange = onChange)

@Composable
fun ValueSlider(
    label: StringResource,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    text: String,
    steps: Int = 0,
    onStep: ((Int) -> Unit)? = null,
    onChange: (Float) -> Unit,
) {
    val name = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(80.dp), style = MaterialTheme.typography.labelLarge)
        Slider(
            value, onChange, Modifier.weight(1f).sliderKeys(value, range, step = onStep, onChange = onChange).focusRing().semantics {
                contentDescription = name
                stateDescription = text
            },
            valueRange = range, steps = steps,
        )
        Text(text, Modifier.padding(start = 8.dp).width(56.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Toggle(label: StringResource, on: Boolean, onChange: (Boolean) -> Unit) =
    FilterChip(selected = on, onClick = { onChange(!on) }, label = { Text(stringResource(label)) }, modifier = Modifier.hand())

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(all: List<T>, selected: T, text: @Composable (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach {
            FilterChip(
                selected = it == selected, onClick = { onSelect(it) }, label = { Text(text(it)) },
                modifier = Modifier.hand().semantics { role = Role.RadioButton },
            )
        }
    }
}

@Composable
private fun ColorDialog(color: Int, onPick: (Int) -> Unit, onClose: () -> Unit) {
    var hsv by remember { mutableStateOf(hsvOf(color)) }
    val chosen = argbOf(hsv)
    fun with(i: Int, value: Float) = hsv.copyOf().also { it[i] = value }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(Res.string.other_color)) },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(48.dp).background(Color(chosen), MaterialTheme.shapes.small))
                ValueSlider(Res.string.color_hue, hsv[0], 0f..360f, stringResource(Res.string.value_degrees, hsv[0].roundToInt())) { hsv = with(0, it) }
                Percent(Res.string.color_saturation, hsv[1], 0f) { hsv = with(1, it) }
                Percent(Res.string.color_brightness, hsv[2], 0f) { hsv = with(2, it) }
            }
        },
        confirmButton = { TextButton({ onPick(chosen); onClose() }, Modifier.hand()) { Text(stringResource(Res.string.use_color)) } },
        dismissButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(Res.string.cancel)) } },
    )
}

/** Each button can be hidden and moved; changes apply at once. */
@Composable
fun ToolbarDialog(s: ToolSettings, onChange: (ToolSettings) -> Unit, onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(Res.string.edit_toolbar)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                s.railOrder.forEachIndexed { i, item ->
                    val tool = item.tool
                    val name = stringResource(tool?.label ?: Res.string.tool_select)
                    val shown = item !in s.railHidden
                    Row(Modifier.testTag("toolbar-${item.name}"), verticalAlignment = Alignment.CenterVertically) {
                        val show = stringResource(Res.string.toolbar_show, name)
                        // The last button stays, so the rail never goes empty.
                        val last = shown && s.railHidden.size == s.railOrder.size - 1
                        Checkbox(shown, { onChange(s.withRailItemShown(item, it)) }, Modifier.hand().semantics { contentDescription = show }, enabled = !last)
                        Icon((tool ?: Tool.RECTANGLE).icon, null, Modifier.padding(end = 8.dp))
                        Text(name, Modifier.weight(1f))
                        TipIconButton(Icons.Outlined.ArrowUpward, stringResource(Res.string.toolbar_move_up, name), enabled = i > 0) {
                            onChange(s.withRailItemMoved(item, -1))
                        }
                        TipIconButton(Icons.Outlined.ArrowDownward, stringResource(Res.string.toolbar_move_down, name), enabled = i < s.railOrder.lastIndex) {
                            onChange(s.withRailItemMoved(item, 1))
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose, Modifier.hand()) { Text(stringResource(Res.string.close)) } },
        dismissButton = {
            val d = ToolSettings()
            TextButton({ onChange(s.copy(railOrder = d.railOrder, railHidden = d.railHidden)) }, Modifier.hand()) {
                Text(stringResource(Res.string.toolbar_reset))
            }
        },
    )
}

@Composable
private fun Swatch(label: StringResource, color: Int, selected: Boolean, onClick: () -> Unit) {
    val name = stringResource(label, "#%06X".format(color and 0xFFFFFF))
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .size(48.dp)
            .hand()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .padding(8.dp)
            .background(Color(color), CircleShape)
            .border(if (selected) 3.dp else 1.dp, ring, CircleShape),
    )
}

private val TipShape.label get() = when (this) {
    TipShape.ROUND -> Res.string.tip_round
    TipShape.SQUARE -> Res.string.tip_square
    TipShape.FLAT -> Res.string.tip_flat
}
