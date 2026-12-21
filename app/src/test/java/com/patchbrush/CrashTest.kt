package com.patchbrush

import android.app.Application
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.RECOVERY_FOLDER
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import java.io.File

@RunWith(RobolectricTestRunner::class)
class CrashTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    private fun crash() {
        val report = CrashHandler.report(app, Thread.currentThread(), IllegalStateException("A test crash"))
        File(app.filesDir, "crash_pending.txt").writeText(report)
    }

    @Test
    fun theNextStartShowsACrashThatHadNoScreenOnce() {
        crash()
        val editor = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertEquals(CrashActivity::class.java.name, shadowOf(editor).nextStartedActivity.component?.className)
        assertTrue(editor.isFinishing)

        Robolectric.buildActivity(CrashActivity::class.java).setup()
        rule.onNodeWithText("Patchbrush stopped").assertExists()
        rule.onNodeWithText("java.lang.IllegalStateException: A test crash").assertExists()
        assertFalse(CrashHandler.hasPending(app))

        val again = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertFalse(again.isFinishing)
    }

    @Test
    fun theReportSaysWhereItHappened() {
        val report = CrashHandler.report(app, Thread.currentThread(), IllegalStateException("A test crash"))
        assertTrue(report, report.startsWith("Patchbrush "))
        assertTrue(report, report.contains("Thread: ${Thread.currentThread().name}"))
        assertTrue(report, report.contains("at com.patchbrush.CrashTest"))
    }

    @Test
    fun discardingRemovesOnlyTheUnsavedChanges() {
        val recovery = File(app.noBackupFilesDir, "$RECOVERY_FOLDER/1").apply { mkdirs() }
        File(recovery, "journal").writeText("edits")
        val kept = File(app.filesDir, "kept").apply { writeText("settings") }
        val copied = File(app.cacheDir, "clipboard/image.png").apply { parentFile!!.mkdirs(); writeText("pixels") }
        CrashHandler.discardUnsavedChanges(app)
        assertFalse(File(app.noBackupFilesDir, RECOVERY_FOLDER).exists())
        assertTrue(kept.exists())
        assertTrue("the image on the clipboard stays", copied.exists())
    }
}
