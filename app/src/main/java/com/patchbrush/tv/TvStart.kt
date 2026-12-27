package com.patchbrush.tv

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.patchbrush.editor.AboutDialog
import com.patchbrush.editor.Res
import com.patchbrush.editor.about
import com.patchbrush.editor.back
import com.patchbrush.editor.review_continue
import com.patchbrush.editor.review_start
import com.patchbrush.editor.tv_access
import com.patchbrush.editor.tv_access_settings
import com.patchbrush.editor.tv_access_text
import com.patchbrush.editor.tv_empty
import com.patchbrush.editor.tv_folder
import com.patchbrush.editor.tv_folders
import com.patchbrush.editor.tv_recent
import com.patchbrush.editor.tv_unnamed_folder
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource

private val ACCESS = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

private fun Context.mayReadImages() = checkSelfPermission(ACCESS[0]) == PackageManager.PERMISSION_GRANTED

/** `key` is the address of an image or the id of a folder. */
internal class Tile(val key: Any, val label: String, val cover: TvImage, val onClick: () -> Unit)

internal class Section(val title: String?, val tiles: List<Tile>)

/** Recent images and folders, or the images of `folder`. `onLeave` is null where there is nothing to go back to. */
@Composable
fun TvStart(
    library: TvLibrary, reviews: ReviewStore, folder: Long?, lastViewed: Uri?, safeArea: PaddingValues,
    onFolder: (Long?) -> Unit, onOpen: (Uri) -> Unit, onReview: (Long) -> Unit, onLeave: (() -> Unit)?,
) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.mayReadImages()) }
    var visits by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        allowed = context.mayReadImages()
        visits++
        onPauseOrDispose {}
    }
    if (!allowed) return AccessPanel(safeArea) { allowed = it }

    var leftFolder by rememberSaveable { mutableStateOf<Long?>(null) }
    var aboutOpen by rememberSaveable { mutableStateOf(false) }
    if (aboutOpen) AboutDialog { aboutOpen = false }
    val goBack: () -> Unit = {
        if (folder != null) {
            leftFolder = folder
            onFolder(null)
        } else {
            onLeave?.invoke()
        }
    }
    BackHandler(enabled = folder != null || onLeave != null, onBack = goBack)
    val recent = stringResource(Res.string.tv_recent)
    val folders = stringResource(Res.string.tv_folders)
    val unnamed = stringResource(Res.string.tv_unnamed_folder)
    val tile = { image: TvImage -> Tile(image.uri, image.name, image) { onOpen(image.uri) } }
    key(folder) {
        val sections by produceState<List<Section>?>(null, library, visits) {
            value = if (folder != null) {
                listOf(Section(null, library.images(folder).map(tile)))
            } else {
                val home = library.home()
                listOf(
                    Section(recent, home.recent.map(tile)),
                    Section(folders, home.folders.map { f ->
                        Tile(f.id, getString(Res.string.tv_folder, f.name.ifEmpty { unnamed }, f.count), f.cover) { onFolder(f.id) }
                    }),
                )
            }.filter { it.tiles.isNotEmpty() }
        }
        val started by produceState(false, reviews, visits) { value = folder != null && reviews.load(folder) != null }
        val shown = sections
        when {
            shown == null -> Unit
            shown.isEmpty() -> Box(Modifier.fillMaxSize(), Alignment.Center) {
                Text(stringResource(Res.string.tv_empty), style = MaterialTheme.typography.titleMedium)
            }
            else -> Column {
                Row(Modifier.padding(safeArea).padding(horizontal = 12.dp), Arrangement.spacedBy(16.dp)) {
                    if (onLeave != null) OutlinedButton(goBack, Modifier.tvFocus()) { Text(stringResource(Res.string.back)) }
                    if (folder != null) {
                        Button({ onReview(folder) }, Modifier.tvFocus()) {
                            Text(stringResource(if (started) Res.string.review_continue else Res.string.review_start))
                        }
                    } else {
                        OutlinedButton({ aboutOpen = true }, Modifier.tvFocus()) { Text(stringResource(Res.string.about)) }
                    }
                }
                TileGrid(library, shown, if (folder == null) leftFolder ?: lastViewed else lastViewed, safeArea)
            }
        }
    }
}

@Composable
private fun AccessPanel(safeArea: PaddingValues, onResult: (Boolean) -> Unit) {
    val context = LocalContext.current
    val focus = remember { FocusRequester() }
    // After a refusal Android may not show its question again.
    var refused by rememberSaveable { mutableStateOf(false) }
    val ask = rememberLauncherForActivityResult(RequestMultiplePermissions()) {
        refused = !context.mayReadImages()
        onResult(!refused)
    }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Column(
        Modifier.fillMaxSize().padding(safeArea), Arrangement.spacedBy(24.dp, Alignment.CenterVertically), Alignment.CenterHorizontally,
    ) {
        Text(stringResource(Res.string.tv_access_text), style = MaterialTheme.typography.titleMedium)
        Button(
            {
                if (refused) {
                    context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                } else {
                    ask.launch(ACCESS)
                }
            },
            Modifier.focusRequester(focus).tvFocus(),
        ) { Text(stringResource(if (refused) Res.string.tv_access_settings else Res.string.tv_access)) }
    }
}

/** The tile `startAt`, or the first one, takes the focus. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun TileGrid(library: TvLibrary, sections: List<Section>, startAt: Any?, safeArea: PaddingValues, takesFocus: Boolean = true) {
    val start = remember { sections.flatMap { it.tiles }.let { all -> (all.find { it.key == startAt } ?: all[0]).key } }
    val state = rememberLazyGridState(
        remember { sections.flatMap { section -> listOfNotNull(section.title) + section.tiles.map { it.key } }.indexOf(start) },
    )
    var waiting by remember { mutableStateOf(takesFocus) }
    // Keeps the focused tile inside the safe area and the title above it in view.
    val margin = with(LocalDensity.current) { 72.dp.toPx() }
    val scrolling = remember(margin) {
        object : BringIntoViewSpec {
            override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float {
                val above = offset - margin
                val below = offset + size + margin - containerSize
                return if (above < 0) above else if (below > 0) below else 0f
            }
        }
    }
    // A focused tile grows by a few dp on each side.
    val padding = PaddingValues(
        safeArea.calculateLeftPadding(LayoutDirection.Ltr) + 12.dp, safeArea.calculateTopPadding() + 12.dp,
    )
    CompositionLocalProvider(LocalBringIntoViewSpec provides scrolling) {
        LazyVerticalGrid(
            GridCells.Adaptive(180.dp), Modifier.fillMaxSize().testTag("tv-grid"), state, padding,
            horizontalArrangement = Arrangement.spacedBy(20.dp), verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            for (section in sections) {
                if (section.title != null) {
                    item(span = { GridItemSpan(maxLineSpan) }, contentType = "title") {
                        Text(section.title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
                    }
                }
                items(section.tiles, key = { "${section.title} ${it.key}" }, contentType = { "tile" }) { tile ->
                    val focus = remember { FocusRequester() }
                    if (waiting && tile.key == start) {
                        LaunchedEffect(Unit) {
                            focus.requestFocus()
                            waiting = false
                        }
                    }
                    TileView(library, tile, Modifier.focusRequester(focus))
                }
            }
        }
    }
}

@Composable
private fun TileView(library: TvLibrary, tile: Tile, modifier: Modifier) {
    val picture by produceState<ImageBitmap?>(null, tile.cover) { value = library.thumbnail(tile.cover)?.asImageBitmap() }
    Column(modifier.tvFocus().clickable(onClick = tile.onClick).padding(6.dp)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f).clip(MaterialTheme.shapes.small).background(MaterialTheme.colorScheme.surfaceVariant)) {
            picture?.let { Image(it, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
        }
        Text(tile.label, Modifier.padding(top = 6.dp), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Makes what has the focus larger and draws an outline around it, to be seen from the sofa. */
@Composable
internal fun Modifier.tvFocus(): Modifier {
    var focused by remember { mutableStateOf(false) }
    val scale by animateFloatAsState(if (focused) 1.08f else 1f, label = "focus")
    val color = if (focused) MaterialTheme.colorScheme.onSurface else Color.Transparent
    return this.onFocusChanged { focused = it.isFocused }.zIndex(if (focused) 1f else 0f).scale(scale)
        .border(3.dp, color, MaterialTheme.shapes.medium)
}
