package com.patchbrush.editor

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MergeType
import androidx.compose.material.icons.outlined.ArrowDownward
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import core.document.Layer
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.min

/** The layers from top to bottom, and what can be done with the active one. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LayerList(ui: EditorUiState, canvas: CanvasState, actions: EditorActions, modifier: Modifier) {
    Column(modifier.fillMaxWidth()) {
        Text(stringResource(Res.string.layers), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleMedium)
        val document = canvas.image?.document
        if (document == null) {
            Text(stringResource(Res.string.no_image), Modifier.padding(vertical = 16.dp))
            return@Column
        }
        // The document is no Compose state: the revision tells when it has changed.
        canvas.revision
        val layers = document.layers
        val active = document.activeIndex
        for (i in layers.indices.reversed()) LayerRow(layers[i], i, i == active, !ui.busy, canvas.revision, actions)
        FlowRow {
            val ready = !ui.busy
            LayerButton(Icons.Outlined.ArrowUpward, Res.string.layer_up, ready && active < layers.lastIndex) { actions.moveLayer(active, active + 1) }
            LayerButton(Icons.Outlined.ArrowDownward, Res.string.layer_down, ready && active > 0) { actions.moveLayer(active, active - 1) }
            LayerButton(Icons.AutoMirrored.Outlined.MergeType, Res.string.layer_merge, ready && active > 0) { actions.mergeLayerDown(active) }
            LayerButton(Icons.Outlined.Delete, Res.string.layer_delete, ready && layers.size > 1) { actions.removeLayer(active) }
            LayerButton(Icons.Outlined.ContentPaste, Res.string.layer_paste, ready, actions.pasteLayer)
        }
    }
}

@Composable
private fun LayerButton(icon: ImageVector, label: StringResource, enabled: Boolean, onClick: () -> Unit) =
    TipIconButton(icon, stringResource(label), enabled = enabled, onClick = onClick)

@Composable
private fun LayerRow(layer: Layer<ImageSurface>, index: Int, active: Boolean, enabled: Boolean, revision: Int, actions: EditorActions) {
    val name = layer.name.ifEmpty { stringResource(Res.string.background_layer) }
    Surface(color = if (active) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surface) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .heightIn(min = 56.dp)
                    .testTag("layer-$index")
                    .hand()
                    .selectable(active, enabled, Role.RadioButton) { actions.setActiveLayer(index) }
                    .dragOut(layer.surface) { actions.exportLayer(index) }
                    .padding(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Thumbnail(layer.surface, revision)
                Text(name, Modifier.padding(start = 12.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            val icon = if (layer.visible) Icons.Outlined.Visibility else Icons.Outlined.VisibilityOff
            TipIconButton(icon, stringResource(if (layer.visible) Res.string.layer_hide else Res.string.layer_show, name), enabled = enabled) {
                actions.setLayerVisible(index, !layer.visible)
            }
        }
    }
}

/** `revision` draws it again when the pixels change. */
@Composable
private fun Thumbnail(surface: ImageSurface, @Suppress("UNUSED_PARAMETER") revision: Int) {
    Canvas(Modifier.size(40.dp)) { drawFitted(surface) }
}

/** The whole surface, as large as it fits. */
internal fun DrawScope.drawFitted(surface: ImageSurface) {
    val fit = min(size.width / surface.width, size.height / surface.height)
    withTransform({
        translate((size.width - surface.width * fit) / 2, (size.height - surface.height * fit) / 2)
        scale(fit, fit, Offset.Zero)
    }) { drawSurface(surface, fit) }
}
