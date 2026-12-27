package com.patchbrush.editor

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.Image
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

private val TILE = 104.dp

/** What the editor shows while no image is open: ways to open one, and the images opened last. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun StartScreen(message: Message?, actions: EditorActions, openFocus: FocusRequester, onDetails: () -> Unit, modifier: Modifier = Modifier) {
    val recent by produceState(emptyList<RecentImage>(), actions.recentImages) { value = actions.recentImages() }
    Column(
        modifier.widthIn(max = 480.dp).verticalScroll(rememberScrollState()).padding(16.dp).testTag("start"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(stringResource(message?.text ?: Res.string.no_image), Modifier.padding(8.dp), textAlign = TextAlign.Center)
        if (message?.action == MessageAction.DETAILS) TextButton(onDetails, Modifier.hand()) { Text(stringResource(Res.string.error_details)) }
        Button(actions.openImage, Modifier.focusRequester(openFocus).hand()) { Label(Icons.Outlined.Image, Res.string.open_image) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(actions.openFile, Modifier.hand()) { Label(Icons.Outlined.FolderOpen, Res.string.open_file) }
            OutlinedButton(actions.pasteImage, Modifier.hand()) { Label(Icons.Outlined.ContentPaste, Res.string.paste) }
        }
        if (recent.isNotEmpty()) {
            Text(stringResource(Res.string.recent_images), Modifier.fillMaxWidth().padding(top = 16.dp).semantics { heading() }, style = MaterialTheme.typography.titleSmall)
            FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                recent.forEach { RecentTile(it, actions) }
            }
        }
    }
}

@Composable
private fun Label(icon: ImageVector, text: StringResource) {
    Icon(icon, null, Modifier.size(18.dp))
    Text(stringResource(text), Modifier.padding(start = 8.dp))
}

@Composable
private fun RecentTile(image: RecentImage, actions: EditorActions) {
    val size = with(LocalDensity.current) { TILE.roundToPx() }
    val thumbnail by produceState<Bitmap?>(null, image.uri) { value = actions.recentThumbnail(image.uri, size) }
    Column(
        Modifier.size(TILE, TILE + 24.dp).clip(RoundedCornerShape(8.dp)).hand().clickable { actions.openRecent(image.uri) },
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(Modifier.size(TILE), shape = RoundedCornerShape(8.dp), tonalElevation = 2.dp) {
            Box(contentAlignment = Alignment.Center) {
                thumbnail?.let { Image(it.asImageBitmap(), null, Modifier.size(TILE), contentScale = ContentScale.Crop) }
            }
        }
        Text(image.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelSmall)
    }
}
