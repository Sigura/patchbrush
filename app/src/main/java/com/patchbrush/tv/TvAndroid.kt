package com.patchbrush.tv

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions
import androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.preferencesDataStore
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.patchbrush.editor.Res
import com.patchbrush.editor.tv_access
import com.patchbrush.editor.tv_access_settings
import com.patchbrush.editor.tv_access_text
import org.jetbrains.compose.resources.stringResource

private val Context.reviewData: DataStore<Preferences> by preferencesDataStore("reviews")

@Composable
fun rememberReviewStore(): ReviewStore {
    val context = LocalContext.current
    return remember(context) { ReviewStore(context.applicationContext.reviewData) }
}

/** The photo permission, and Android's own question before images in the gallery are deleted. */
@Composable
fun rememberTvPlatform(library: TvLibrary): TvPlatform {
    var onDeleted by remember { mutableStateOf<(() -> Unit)?>(null) }
    val launcher = rememberLauncherForActivityResult(StartIntentSenderForResult()) {
        if (it.resultCode == Activity.RESULT_OK) onDeleted?.invoke()
        onDeleted = null
    }
    return remember(library, launcher) {
        TvPlatform(
            systemDelete = { uris, then ->
                val request = (library as? MediaLibrary)?.deleteRequest(uris)
                if (request != null) {
                    onDeleted = then
                    launcher.launch(IntentSenderRequest.Builder(request.intentSender).build())
                }
                request != null
            },
            access = { safeArea, content -> MayReadImages(safeArea, content) },
        )
    }
}

@Composable
private fun MayReadImages(safeArea: PaddingValues, content: @Composable (visits: Int) -> Unit) {
    val context = LocalContext.current
    var allowed by remember { mutableStateOf(context.mayReadImages()) }
    var visits by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) {
        allowed = context.mayReadImages()
        visits++
        onPauseOrDispose {}
    }
    if (allowed) content(visits) else AccessPanel(safeArea) { allowed = it }
}

private val ACCESS = when {
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> arrayOf(Manifest.permission.READ_MEDIA_IMAGES)
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    else -> arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE)
}

private fun Context.mayReadImages() = checkSelfPermission(ACCESS[0]) == PackageManager.PERMISSION_GRANTED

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

