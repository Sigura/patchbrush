package com.patchbrush.editor

import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import com.patchbrush.R
import java.io.File
import java.io.IOException
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class ErrorLogTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun theLastTwoHundredErrorsAreKeptAcrossStarts() {
        val file = File.createTempFile("errors", ".txt").apply { delete(); deleteOnExit() }
        val log = testErrorLog(file)
        for (i in 1..205) log.add(R.string.save_failed, "photo\t$i.jpg", IOException("disk\nfull $i"), time = i.toLong())

        val entries = testErrorLog(file).entries.value
        assertEquals(200, entries.size)
        assertEquals(6L, entries.first().time)
        assertEquals("photo 205.jpg", entries.last().image)
        assertEquals("The image could not be saved", entries.last().message)
        assertEquals("java.io.IOException: disk full 205", entries.last().cause)

        log.clear()
        assertEquals(0, testErrorLog(file).entries.value.size)
    }

    @Test
    fun detailsOnAFailedOpenShowsTheCauseAndClearEmptiesTheLog() {
        val model = testModel(load = { throw IOException("Broken header") })
        rule.setContent {
            val ui by model.ui.collectAsState()
            EditorTheme {
                Box(Modifier.requiredSize(400.dp, 800.dp)) {
                    EditorShell(ui, model.canvas, model, EditorLayout.COMPACT, EditorActions(errorLog = model.errors))
                }
            }
        }
        model.open(Uri.parse("content://test/images/broken.jpg"))
        rule.waitUntil(5_000) {
            shadowOf(Looper.getMainLooper()).idle()
            model.ui.value.message != null
        }

        rule.onNodeWithText("Details").performClick()
        rule.onNode(hasText("This image could not be opened") and hasAnyAncestor(isDialog())).assertExists()
        rule.onNodeWithText("java.io.IOException: Broken header").assertExists()
        rule.onNodeWithText("broken.jpg", substring = true).assertExists()
        rule.onNodeWithText("Clear").performClick()
        rule.onNodeWithText("No errors so far").assertExists()
        rule.onNodeWithText("Close").performClick()

        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Error log").performScrollTo().performClick()
        rule.onNodeWithText("No errors so far").assertExists()
    }
}
