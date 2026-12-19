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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.patchbrush.R
import kotlin.math.roundToInt

private val COLORS = listOf(
    0xFF000000, 0xFF757575, 0xFFFFFFFF, 0xFFD32F2F, 0xFFF57C00, 0xFFFBC02D,
    0xFF388E3C, 0xFF00897B, 0xFF1976D2, 0xFF512DA8, 0xFFC2185B, 0xFF6D4C41,
).map { it.toInt() }

/** The options of `tool`, as a column that the caller makes scrollable. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ToolOptions(tool: Tool, s: ToolSettings, selectionPresent: Boolean, onChange: (ToolSettings) -> Unit, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (tool.hasBrushSize) {
            ValueSlider(R.string.option_size, s.size, BRUSH_SIZES, stringResource(R.string.value_px, s.size.roundToInt())) { onChange(s.withSize(it)) }
            Choices(SizeMode.entries, s.sizeMode, { stringResource(it.label) }) { onChange(s.copy(sizeMode = it)) }
        }
        if (tool.hasBrushSize && tool != Tool.HEAL) {
            Percent(R.string.option_hardness, s.hardness, 0f) { onChange(s.copy(hardness = it)) }
            Percent(R.string.option_opacity, s.opacity, 0.01f) { onChange(s.copy(opacity = it)) }
            Percent(R.string.option_flow, s.flow, 0.01f) { onChange(s.copy(flow = it)) }
            Percent(R.string.option_spacing, s.spacing, 0.02f) { onChange(s.copy(spacing = it)) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Toggle(R.string.option_pressure_size, s.pressureSize) { onChange(s.copy(pressureSize = it)) }
                Toggle(R.string.option_pressure_flow, s.pressureFlow) { onChange(s.copy(pressureFlow = it)) }
            }
        }
        when (tool) {
            Tool.WET -> {
                Percent(R.string.option_wetness, s.wetness, 0f) { onChange(s.copy(wetness = it)) }
                Percent(R.string.option_mix, s.mix, 0f) { onChange(s.copy(mix = it)) }
            }
            Tool.CLONE -> Toggle(R.string.option_sample_merged, s.cloneMerged) { onChange(s.copy(cloneMerged = it)) }
            Tool.CROP -> {
                Choices(CropRatio.entries, s.cropRatio, { it.text() }) { onChange(s.copy(cropRatio = it)) }
                Choices(
                    listOf(1, 8, 64),
                    s.cropSnap,
                    { if (it == 1) stringResource(R.string.snap_none) else stringResource(R.string.snap_multiple, it) },
                ) { onChange(s.copy(cropSnap = it)) }
            }
            Tool.WAND -> ValueSlider(R.string.option_tolerance, s.tolerance.toFloat(), 0f..255f, s.tolerance.toString()) {
                onChange(s.copy(tolerance = it.roundToInt()))
            }
            Tool.PAN, Tool.MOVE -> Text(stringResource(R.string.no_options))
            else -> Unit
        }
        if (tool == Tool.BRUSH || tool == Tool.WET || tool == Tool.EYEDROPPER) {
            FlowRow { COLORS.forEach { Swatch(it, it == s.color) { onChange(s.copy(color = it)) } } }
            Choices(listOf(1, 3, 5), s.sampleSize, { stringResource(R.string.option_sample_size, it) }) { onChange(s.copy(sampleSize = it)) }
        }
        if (tool == Tool.RECTANGLE || tool == Tool.LASSO || tool == Tool.WAND) {
            FlowRow {
                listOf(
                    R.string.selection_fill, R.string.selection_clear, R.string.selection_invert,
                    R.string.selection_all, R.string.selection_none,
                ).forEach { TextButton(onClick = {}, enabled = selectionPresent) { Text(stringResource(it)) } }
            }
        }
    }
}

@Composable
private fun CropRatio.text(): String = when (this) {
    CropRatio.FREE -> stringResource(R.string.crop_free)
    CropRatio.ORIGINAL -> stringResource(R.string.crop_original)
    else -> label.orEmpty()
}

@Composable
private fun Percent(label: Int, value: Float, min: Float, onChange: (Float) -> Unit) =
    ValueSlider(label, value, min..1f, stringResource(R.string.value_percent, (value * 100).roundToInt()), onChange)

@Composable
private fun ValueSlider(label: Int, value: Float, range: ClosedFloatingPointRange<Float>, text: String, onChange: (Float) -> Unit) {
    val name = stringResource(label)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(name, Modifier.width(80.dp), style = MaterialTheme.typography.labelLarge)
        Slider(value, onChange, Modifier.weight(1f).semantics { contentDescription = name }, valueRange = range)
        Text(text, Modifier.padding(start = 8.dp).width(56.dp), style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun Toggle(label: Int, on: Boolean, onChange: (Boolean) -> Unit) =
    FilterChip(selected = on, onClick = { onChange(!on) }, label = { Text(stringResource(label)) })

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choices(all: List<T>, selected: T, text: @Composable (T) -> String, onSelect: (T) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        all.forEach { FilterChip(selected = it == selected, onClick = { onSelect(it) }, label = { Text(text(it)) }) }
    }
}

@Composable
private fun Swatch(color: Int, selected: Boolean, onClick: () -> Unit) {
    val name = stringResource(R.string.option_color, "#%06X".format(color and 0xFFFFFF))
    val ring = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
    Box(
        Modifier
            .size(48.dp)
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .semantics { contentDescription = name }
            .padding(8.dp)
            .background(Color(color), CircleShape)
            .border(if (selected) 3.dp else 1.dp, ring, CircleShape),
    )
}
