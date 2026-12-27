package com.patchbrush.editor

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import androidx.test.core.app.ApplicationProvider
import core.inpaint.InpaintOptions
import core.inpaint.Inpainter
import org.jetbrains.compose.resources.getString
import java.time.Duration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import org.robolectric.Shadows.shadowOf

/** Waits a second and returns the input. */
class FakeInpainter : Inpainter {
    override suspend fun fill(
        rgba: ByteArray,
        w: Int,
        h: Int,
        hole: ByteArray,
        opts: InpaintOptions,
        progress: (Float) -> Unit,
    ): ByteArray {
        for (step in 1..10) {
            delay(100)
            progress(step / 10f)
        }
        return rgba
    }
}

/** Counts the fills and remembers the last hole. */
class CountingInpainter(private val inner: Inpainter = FakeInpainter()) : Inpainter {
    @Volatile
    var calls = 0
    var width = 0
    var hole = ByteArray(0)

    var opts = InpaintOptions()

    override suspend fun fill(
        rgba: ByteArray,
        w: Int,
        h: Int,
        hole: ByteArray,
        opts: InpaintOptions,
        progress: (Float) -> Unit,
    ): ByteArray {
        width = w
        this.opts = opts
        this.hole = hole
        calls++
        return inner.fill(rgba, w, h, hole, opts, progress)
    }
}

fun testImage(width: Int = 400, height: Int = 300): EditorImage {
    val pixels = IntArray(width * height) { if ((it % width / 20 + it / width / 20) % 2 == 0) 0xFF30A040.toInt() else 0xFFD0E0C0.toInt() }
    return EditorImage(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888).copy(Bitmap.Config.ARGB_8888, true), width, height)
}

/** The active layer of an image small enough for one bitmap. */
val EditorImage.bitmap: Bitmap get() = document.active.surface.tiles.single().surface.bitmap

fun EditorImage.pixels() = IntArray(bitmap.width * bitmap.height).also {
    bitmap.getPixels(it, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
}

/** Brush, Line and Wet paint at once unless `pickOnSelect`, which only the tests of colour picking need. */
fun testStore(pickOnSelect: Boolean = false): ToolSettingsStore {
    val file = File.createTempFile("settings", ".preferences_pb").apply { delete() }
    return ToolSettingsStore(PreferenceDataStoreFactory.create { file }, density = 1f).apply {
        runBlocking { save(ToolSettings(pickOnSelect = pickOnSelect)) }
    }
}

fun testModel(
    inpainter: Inpainter = CountingInpainter(),
    saved: SavedStateHandle = SavedStateHandle(),
    store: ToolSettingsStore = testStore(),
    load: suspend (Uri) -> EditorImage = { testImage() },
    write: suspend (Rendering, Uri) -> Unit = { _, _ -> },
    share: suspend (Rendering) -> Uri = { Uri.parse("content://test/shared") },
    toClipboard: suspend (Rendering) -> Unit = {},
    recoveries: RecoveryStore = RecoveryStore(File.createTempFile("recovery", null).apply { delete(); deleteOnExit() }),
    errors: ErrorLog = testErrorLog(),
) = EditorViewModel(saved, store, inpainter, load, write, share, toClipboard, recoveries, errors)

/** Reads and writes on the calling thread. */
fun testErrorLog(file: File = File.createTempFile("errors", ".txt").apply { delete(); deleteOnExit() }) =
    ErrorLog(file, { runBlocking { getString(it) } }, CoroutineScope(Dispatchers.Unconfined))

/** The button, not the one in the top bar. */
val undoInMessage = hasText("Undo") and hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion))

/** Ends with the message that offers to undo the fill. */
fun fillMiddle(model: EditorViewModel, waitUntil: (() -> Boolean) -> Unit) {
    model.startArea()
    model.fillArea {}
    waitUntil {
        // The fake fill waits on this clock, which only moves when told to.
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(100))
        model.ui.value.run { message?.action == MessageAction.UNDO && !busy }
    }
}

/** Draws what a node shows. captureToImage() waits for a hardware frame, which Robolectric never reports. */
fun ComponentActivity.draw(node: SemanticsNodeInteraction): Bitmap {
    val area = node.fetchSemanticsNode().boundsInWindow
    val bitmap = Bitmap.createBitmap(area.width.toInt(), area.height.toInt(), Bitmap.Config.ARGB_8888)
    runOnUiThread { window.decorView.draw(Canvas(bitmap).apply { translate(-area.left, -area.top) }) }
    return bitmap
}

fun Bitmap.saveScreenshot(name: String) {
    val dir = System.getProperty("screenshots") ?: return
    File(dir, "$name.png").outputStream().use { compress(Bitmap.CompressFormat.PNG, 100, it) }
}
