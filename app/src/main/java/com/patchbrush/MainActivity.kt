package com.patchbrush

import android.Manifest
import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.os.StrictMode
import android.view.InputDevice
import android.view.KeyboardShortcutGroup
import android.view.Menu
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider.AndroidViewModelFactory.Companion.APPLICATION_KEY
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.patchbrush.editor.CLIPBOARD_FOLDER
import com.patchbrush.editor.CanvasState
import com.patchbrush.editor.CanvasWindow
import com.patchbrush.editor.Desktop
import com.patchbrush.editor.EditorScreen
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.ErrorLog
import com.patchbrush.editor.FileLog
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.RECOVERY_FOLDER
import com.patchbrush.editor.RecoveryStore
import com.patchbrush.editor.SavedWindow
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.canRequestWrite
import com.patchbrush.editor.file
import com.patchbrush.editor.galleryItemOf
import com.patchbrush.editor.editorLayout
import com.patchbrush.editor.imageLimits
import com.patchbrush.editor.isGalleryItem
import com.patchbrush.editor.loadImage
import com.patchbrush.editor.penIndex
import com.patchbrush.editor.saveImage
import com.patchbrush.editor.severalWindows
import com.patchbrush.editor.shareImage
import com.patchbrush.editor.shortcutGroups
import com.patchbrush.editor.toolSettingsData
import org.jetbrains.compose.resources.getString
import java.io.File
import kotlinx.coroutines.runBlocking

/** Shared by every window, so that two with the same image keep their changes apart. Only used on the main thread. */
private var recoveries: RecoveryStore? = null
private var errorLog: ErrorLog? = null

/** Of every window. Only used on the main thread. */
private val openCanvases = mutableSetOf<CanvasState>()

open class MainActivity : ComponentActivity() {
    /** Null keeps the canvas in this window. */
    protected open val canvasWindow: CanvasWindow? get() = null

    /** Offers Smart Patch in TV mode. Only a debug activity does, until it is known to be usable. */
    protected open val removesAreas: Boolean get() = false

    protected val model by viewModels<EditorViewModel> {
        viewModelFactory {
            initializer {
                val app = checkNotNull(this[APPLICATION_KEY])
                // Still null when a restored window loads its image from the constructor.
                var own: CanvasState? = null
                EditorViewModel(
                    SavedWindow(createSavedStateHandle()), ToolSettingsStore(app.toolSettingsData, app.resources.displayMetrics.density), PatchMatchInpainter(),
                    load = {
                        app.contentResolver.keepAccess(it)
                        val held = openCanvases.sumOf { other -> if (other === own) 0 else other.image?.openedPixels ?: 0 }
                        val target = galleryItemOf(it)
                        loadImage(app.contentResolver, it, app.mayWrite(target), canRequestWrite(target), app.imageLimits(held), target)
                    },
                    write = { image, uri -> saveImage(app.contentResolver, app.cacheDir, image, uri) },
                    share = { shareImage(app, it) },
                    toClipboard = {
                        val clip = ClipData.newUri(app.contentResolver, app.getString(R.string.app_name), shareImage(app, it, CLIPBOARD_FOLDER))
                        app.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
                    },
                    // Not in the backup: it would not fit, and the image is not on the next device.
                    recoveries ?: RecoveryStore(File(app.noBackupFilesDir, RECOVERY_FOLDER)).also { recoveries = it },
                    errorLog ?: ErrorLog(FileLog(File(app.filesDir, "error_log.txt")), text = { runBlocking { getString(it) } }).also { errorLog = it },
                ).also {
                    val canvas = it.canvas
                    own = canvas
                    openCanvases += canvas
                    it.addCloseable { openCanvases -= canvas }
                }
            }
        }
    }

    private val rightClickGuard by lazy { RightClickGuard(onBackPressedDispatcher) }

    override fun onCreate(savedInstanceState: Bundle?) {
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            // Reports disk work on the main thread, which pixel work, decoding and saving must avoid.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectDiskReads().detectDiskWrites().penaltyLog().build())
        }
        super.onCreate(savedInstanceState)
        if (CrashHandler.hasPending(this)) {
            startActivity(Intent(this, CrashActivity::class.java))
            return finish()
        }
        if (savedInstanceState == null) imageOf(intent)?.let {
            rememberSender(it, intent)
            model.open(it)
        }
        enableEdgeToEdge()
        setContent { EditorScreen(model, onSaved = ::returnResult, onNewWindow = ::openInNewWindow, onExit = ::finish, canvasWindow, removesAreas = removesAreas) }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        imageOf(intent)?.let {
            rememberSender(it, intent)
            model.offer(it)
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isFromSource(InputDevice.SOURCE_MOUSE) &&
            event.isButtonPressed(MotionEvent.BUTTON_SECONDARY)
        ) {
            rightClickGuard.rightPressed()
        }
        model.canvas.inputTime = event.eventTime
        val pen = event.penIndex()
        val pressure = if (pen != null && event.actionMasked == MotionEvent.ACTION_MOVE) event.getPressure(pen).coerceIn(0f, 1f) else null
        return super.dispatchTouchEvent(event).also { pressure?.let(model::press) }
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_BUTTON_PRESS && event.actionButton == MotionEvent.BUTTON_SECONDARY) {
            rightClickGuard.rightPressed()
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onProvideKeyboardShortcuts(data: MutableList<KeyboardShortcutGroup>, menu: Menu?, deviceId: Int) {
        super.onProvideKeyboardShortcuts(data, menu, deviceId)
        data += shortcutGroups(severalWindows(Desktop.isDesktop(this), editorLayout(resources.configuration.screenWidthDp.dp)))
    }

    /** The grant of a picked image ends with this window, so the new one gets its own. */
    private fun openInNewWindow(uri: Uri) = startActivity(
        Intent(Intent.ACTION_VIEW, uri, this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_DOCUMENT or Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION,
        ),
    )

    /** An app that asked for an edit gets the file it was saved to. */
    private fun returnResult(saved: Uri) {
        if (intent.action != Intent.ACTION_EDIT || model.canvas.image?.file?.uri != intent.data) return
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
        checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED ||
            // Before Android 11 one permission covers the whole gallery.
            Build.VERSION.SDK_INT < Build.VERSION_CODES.R && isGalleryItem(uri) &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    private fun rememberSender(image: Uri, intent: Intent) {
        val from = referrer?.takeIf { it.scheme == "android-app" }?.host
        model.sentBy(image, from.takeIf { intent.action == Intent.ACTION_SEND && it != packageName })
    }

    private fun imageOf(intent: Intent): Uri? = when (intent.action) {
        Intent.ACTION_VIEW, Intent.ACTION_EDIT -> intent.data
        Intent.ACTION_SEND -> IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
        else -> null
    }
}

/**
 * Takes images shared from another app and opens them in Patchbrush's own task. In the sender's task the editor
 * closed whenever the sender's process was ended, as Telegram does when it changes its own components.
 */
class ShareActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val open = Intent(intent).setClass(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        // MainActivity offers to send the image back to the app that shared it, which it reads from the referrer.
        referrer?.let { open.putExtra(Intent.EXTRA_REFERRER, it) }
        startActivity(open)
        finish()
    }
}
