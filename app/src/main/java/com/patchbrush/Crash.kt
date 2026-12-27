package com.patchbrush

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.RECOVERY_FOLDER
import com.patchbrush.editor.Res
import com.patchbrush.editor.close
import com.patchbrush.editor.crash_copied
import com.patchbrush.editor.crash_copy
import com.patchbrush.editor.crash_discard
import com.patchbrush.editor.crash_no_report
import com.patchbrush.editor.crash_restart
import com.patchbrush.editor.crash_text
import com.patchbrush.editor.crash_title
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import java.io.File
import java.text.DateFormat
import java.util.Date
import kotlin.system.exitProcess
import kotlinx.coroutines.runBlocking

private const val TAG = "Patchbrush"

/**
 * Catches what nothing else caught: writes a report, opens [CrashActivity] in its own `:crash` process and ends this one.
 * When Android does not let the screen open, because the app was in the background, the next start shows it.
 */
object CrashHandler {
    private const val PENDING = "crash_pending.txt"
    private const val LAST = "last_crash.txt"

    fun install(context: Context) {
        val app = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, e ->
            try {
                Log.e(TAG, "Uncaught exception in ${thread.name}", e)
                File(app.filesDir, PENDING).writeText(report(app, thread, e))
                app.startActivity(Intent(app, CrashActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            } catch (t: Throwable) {
                e.addSuppressed(t)
                previous?.uncaughtException(thread, e)
                return@setDefaultUncaughtExceptionHandler
            }
            Process.killProcess(Process.myPid())
            exitProcess(10)
        }
    }

    fun isCrashProcess(): Boolean {
        val name = if (Build.VERSION.SDK_INT >= 28) Application.getProcessName() else File("/proc/self/cmdline").readText().trimEnd('\u0000')
        return name.endsWith(":crash")
    }

    fun hasPending(context: Context): Boolean = File(context.filesDir, PENDING).exists()

    /** The report to show. It is marked as seen, so the next start opens the editor again. */
    fun takeReport(context: Context): String? {
        val pending = File(context.filesDir, PENDING)
        val last = File(context.filesDir, LAST)
        if (pending.exists() && !pending.renameTo(last)) {
            pending.copyTo(last, overwrite = true)
            pending.delete()
        }
        return if (last.exists()) last.readText() else null
    }

    /** For a crash that comes back after each start: the unsaved changes are what the editor opens first. */
    fun discardUnsavedChanges(context: Context) {
        File(context.noBackupFilesDir, RECOVERY_FOLDER).deleteRecursively()
    }

    internal fun report(context: Context, thread: Thread, e: Throwable): String = buildString {
        val version = context.packageManager.getPackageInfo(context.packageName, 0).versionName
        appendLine("Patchbrush $version")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.MANUFACTURER} ${Build.MODEL}")
        appendLine("Time: ${DateFormat.getDateTimeInstance().format(Date())}")
        appendLine("Thread: ${thread.name}")
        appendLine()
        append(e.stackTraceToString())
    }
}

/** Runs in its own process, so it opens even when the editor cannot start. */
class CrashActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        val report = CrashHandler.takeReport(this) ?: runBlocking { getString(Res.string.crash_no_report) }
        // The exception itself is the first line after the header.
        val summary = report.substringAfter("\n\n", report).lineSequence().first()
        setContent {
            EditorTheme {
                Surface(Modifier.fillMaxSize()) { CrashScreen(summary, report) }
            }
        }
    }

    @Composable
    private fun CrashScreen(summary: String, report: String) {
        val restart = remember { FocusRequester() }
        Column(Modifier.windowInsetsPadding(WindowInsets.safeDrawing).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(Res.string.crash_title), style = MaterialTheme.typography.headlineSmall)
            Text(summary, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Text(stringResource(Res.string.crash_text), style = MaterialTheme.typography.bodyMedium)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(::restart, Modifier.focusRequester(restart)) { Text(stringResource(Res.string.crash_restart)) }
                OutlinedButton({
                    CrashHandler.discardUnsavedChanges(this@CrashActivity)
                    restart()
                }) { Text(stringResource(Res.string.crash_discard)) }
                TextButton({ copy(report) }) { Text(stringResource(Res.string.crash_copy)) }
                TextButton(::quit) { Text(stringResource(Res.string.close)) }
            }
            Surface(Modifier.fillMaxWidth().weight(1f), RoundedCornerShape(8.dp), MaterialTheme.colorScheme.surfaceVariant) {
                Text(
                    report, Modifier.verticalScroll(rememberScrollState()).horizontalScroll(rememberScrollState()).padding(12.dp),
                    fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        // A TV remote needs a focused button to start from.
        LaunchedEffect(Unit) { restart.requestFocus() }
    }

    private fun copy(report: String) {
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(runBlocking { getString(Res.string.crash_title) }, report))
        Toast.makeText(this, runBlocking { getString(Res.string.crash_copied) }, Toast.LENGTH_SHORT).show()
    }

    private fun restart() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        quit()
    }

    private fun quit() {
        finishAndRemoveTask()
        Process.killProcess(Process.myPid())
        exitProcess(0)
    }
}
