package com.patchbrush.editor

import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.test.core.app.ApplicationProvider
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h800dp-mdpi")
class StartScreenTest {
    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    private val opened = mutableListOf<String>()

    private fun show(recent: List<RecentImage>, openFile: (() -> Unit)? = { opened += "files" }) {
        val model = testModel()
        rule.setContent {
            EditorTheme {
                Box(Modifier.requiredSize(400.dp, 800.dp)) {
                    EditorShell(
                        EditorUiState(), model.canvas, model, EditorLayout.COMPACT,
                        EditorActions(
                            openImage = { opened += "picker" },
                            openFile = openFile,
                            pasteImage = { opened += "clipboard" },
                            recentImages = { recent },
                            openRecent = { opened += it.toString() },
                        ),
                    )
                }
            }
        }
        rule.waitForIdle()
    }

    @Test
    fun theStartScreenOpensFromThePickerFilesTheClipboardOrTheRecentImages() {
        show(listOf(RecentImage(Uri.parse("content://test/1"), "beach.jpg"), RecentImage(Uri.parse("content://test/2"), "wire.png")))
        rule.onNodeWithText("Open image").performClick()
        rule.onNodeWithText("Open from Files").performClick()
        rule.onNodeWithText("Paste").performClick()
        rule.onNodeWithText("Recent").assertExists()
        rule.onNodeWithText("wire.png").performClick()
        assertEquals(listOf("picker", "files", "clipboard", "content://test/2"), opened)
    }

    @Test
    fun whereFilesWouldOpenTheSameDialogThereIsOneOpenButtonAndNoShareOrBrowse() {
        show(emptyList(), openFile = null)
        rule.onNodeWithText("Open image").assertExists()
        rule.onNodeWithText("Open from Files").assertDoesNotExist()
        rule.onNodeWithContentDescription("More options").performClick()
        rule.onNodeWithText("Gestures and shortcuts").assertExists()
        rule.onNodeWithText("Open from Files").assertDoesNotExist()
        rule.onNodeWithText("Browse and review folders").assertDoesNotExist()
        rule.onNodeWithText("Share").assertDoesNotExist()
    }

    @Test
    fun withoutRecentImagesThereIsNoRecentRow() {
        show(emptyList())
        rule.onNodeWithText("Open image").assertExists()
        rule.onNodeWithText("Recent").assertDoesNotExist()
    }

    @Test
    fun theListKeepsTheEightNewestImagesThatCanStillBeRead() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<android.content.Context>()
        val dir = File.createTempFile("recent", null).apply { delete(); mkdirs() }
        val files = (1..10).map { File(dir, "image$it.png").apply { writeText("x") } }
        val data = PreferenceDataStoreFactory.create { File(dir, "recent.preferences_pb") }
        val recent = RecentImages(data, context.contentResolver)
        files.forEach { recent.add(Uri.fromFile(it)) }
        recent.add(Uri.fromFile(files[4]))
        assertEquals(listOf(5, 10, 9, 8, 7, 6, 4, 3).map { "image$it.png" }, recent.list().map { it.name })

        files[8].delete()
        assertEquals(listOf(5, 10, 8, 7, 6, 4, 3).map { "image$it.png" }, recent.list().map { it.name })
        assertEquals("a deleted image stays off the list", 7, recent.list().size)
    }
}
