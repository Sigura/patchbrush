package com.patchbrush

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.patchbrush.editor.EditorScreen
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.canRequestWrite
import com.patchbrush.editor.imageLimits
import com.patchbrush.editor.loadImage
import com.patchbrush.editor.saveImage
import com.patchbrush.editor.shareImage
import com.patchbrush.editor.toolSettingsData

class MainActivity : ComponentActivity() {
    private val model by viewModels<EditorViewModel> {
        viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                EditorViewModel(
                    createSavedStateHandle(), ToolSettingsStore(app.toolSettingsData), PatchMatchInpainter(),
                    load = {
                        app.contentResolver.keepAccess(it)
                        loadImage(app.contentResolver, it, app.mayWrite(it), canRequestWrite(it), app.imageLimits())
                    },
                    write = { image, uri -> saveImage(app.contentResolver, app.cacheDir, image, uri) },
                    share = { shareImage(app, it) },
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) imageOf(intent)?.let(model::open)
        enableEdgeToEdge()
        setContent { EditorScreen(model, onSaved = ::returnResult, onExit = ::finish) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        imageOf(intent)?.let(model::offer)
    }

    /** An app that asked for an edit gets the file it was saved to. */
    private fun returnResult(saved: Uri) {
        if (intent.action != Intent.ACTION_EDIT || model.canvas.image?.source?.uri != intent.data) return
        setResult(RESULT_OK, Intent().setData(saved).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    /** Keeps access after a restart where the sender allows it: files with writing, picked photos without. */
    private fun ContentResolver.keepAccess(uri: Uri) {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        for (flags in listOf(read or Intent.FLAG_GRANT_WRITE_URI_PERMISSION, read)) {
            try {
                return takePersistableUriPermission(uri, flags)
            } catch (_: SecurityException) {
                // Not offered for this file; access lasts until the app closes.
            }
        }
    }

    private fun Context.mayWrite(uri: Uri) =
        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED

    private fun imageOf(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
}
