package com.patchbrush

import android.app.Application
import android.content.ComponentName
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.graphics.Bitmap
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.core.content.IntentCompat
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.bitmap
import com.patchbrush.editor.file
import com.patchbrush.editor.testImage
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.util.ReflectionHelpers
import java.io.ByteArrayOutputStream

private const val CHAT = "org.example.chat"

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w400dp-h900dp-mdpi")
class SendBackTest {
    @get:Rule
    val rule = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<Application>()

    /** FileProvider keeps it in a static field, but it is another one in every test, also in those of other classes. */
    @Before
    @After
    fun forgetCacheFolder() = ReflectionHelpers.getStaticField<MutableMap<*, *>>(FileProvider::class.java, "sCache").clear()

    private fun waitFor(what: String, condition: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000
        while (!condition()) {
            check(System.nanoTime() < end) { "Timed out: $what" }
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(5)
        }
    }

    private fun installChat(takesImages: Boolean = true) {
        val info = ApplicationInfo().apply { packageName = CHAT; nonLocalizedLabel = "Chat"; flags = ApplicationInfo.FLAG_INSTALLED }
        val packages = shadowOf(app.packageManager)
        packages.installPackage(PackageInfo().apply { packageName = CHAT; applicationInfo = info })
        if (takesImages) {
            val activity = ComponentName(CHAT, "$CHAT.Main")
            packages.addActivityIfNotPresent(activity)
            packages.addIntentFilterForActivity(activity, IntentFilter(Intent.ACTION_SEND, "image/*").apply { addCategory(Intent.CATEGORY_DEFAULT) })
        }
    }

    private fun photo(name: String): Uri {
        val png = ByteArrayOutputStream().also { testImage().bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return Uri.parse("content://test/$name").also { uri ->
            shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { png.toByteArray().inputStream() }
        }
    }

    private fun sent(photo: Uri) = Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, photo)
        .putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://$CHAT"))

    private fun window(intent: Intent): ActivityController<MainActivity> {
        val controller = Robolectric.buildActivity(MainActivity::class.java, intent).setup()
        waitFor("the image") { controller.model.canvas.image != null }
        rule.onNodeWithContentDescription("More options").performClick()
        return controller
    }

    private val ActivityController<MainActivity>.model get() = ViewModelProvider(get())[EditorViewModel::class.java]

    @Test
    fun aSharedPhotoOpensTheEditorInItsOwnTaskAndKeepsTheSender() {
        val photo = photo("a.png")
        val share = Robolectric.buildActivity(ShareActivity::class.java, sent(photo)).setup()
        val started = shadowOf(share.get()).nextStartedActivity
        assertEquals(ComponentName(app, MainActivity::class.java), started.component)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK, started.flags and Intent.FLAG_ACTIVITY_NEW_TASK)
        assertEquals(Intent.ACTION_SEND, started.action)
        assertEquals(photo, IntentCompat.getParcelableExtra(started, Intent.EXTRA_STREAM, Uri::class.java))
        assertEquals(Uri.parse("android-app://$CHAT"), IntentCompat.getParcelableExtra(started, Intent.EXTRA_REFERRER, Uri::class.java))
        assertEquals(true, share.get().isFinishing)
    }

    @Test
    fun aPhotoFromAChatGoesBackToThatChatApp() {
        installChat()
        val controller = window(sent(photo("a.png")))
        rule.onNodeWithText("Send back to Chat").performClick()
        var started: Intent? = null
        waitFor("the chat app") {
            rule.waitForIdle()
            started = started ?: shadowOf(controller.get()).nextStartedActivity
            started != null
        }
        assertEquals(Intent.ACTION_SEND, started!!.action)
        assertEquals(CHAT, started!!.`package`)
        assertNotNull(IntentCompat.getParcelableExtra(started!!, Intent.EXTRA_STREAM, Uri::class.java))
        assertNull(controller.model.ui.value.shared)
    }

    @Test
    fun shareStillLetsTheUserChooseTheApp() {
        installChat()
        val controller = window(sent(photo("a.png")))
        rule.onNodeWithText("Share").performClick()
        var started: Intent? = null
        waitFor("the chooser") {
            rule.waitForIdle()
            started = started ?: shadowOf(controller.get()).nextStartedActivity
            started != null
        }
        assertEquals(Intent.ACTION_CHOOSER, started!!.action)
    }

    @Test
    fun anotherPhotoIsNotSentBack() {
        installChat()
        val controller = window(sent(photo("a.png")))
        rule.onNodeWithText("Send back to Chat").assertExists()
        val other = photo("b.png")
        controller.model.open(other)
        waitFor("the other image") { controller.model.canvas.image?.file?.uri == other }
        rule.waitForIdle()
        rule.onNodeWithText("Share").assertExists()
        rule.onNodeWithText("Send back to Chat").assertDoesNotExist()
    }

    @Test
    fun anAppThatTakesNoImagesIsNotOffered() {
        installChat(takesImages = false)
        window(sent(photo("a.png")))
        rule.onNodeWithText("Share").assertExists()
        rule.onNodeWithText("Send back to Chat").assertDoesNotExist()
    }

    @Test
    fun aPhotoThatWasOnlyOpenedIsNotOffered() {
        installChat()
        window(Intent(Intent.ACTION_VIEW, photo("a.png")).putExtra(Intent.EXTRA_REFERRER, Uri.parse("android-app://$CHAT")))
        rule.onNodeWithText("Share").assertExists()
        rule.onNodeWithText("Send back to Chat").assertDoesNotExist()
    }
}
