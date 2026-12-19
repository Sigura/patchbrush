package com.patchbrush.editor

import android.graphics.Bitmap
import android.graphics.Canvas
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import core.inpaint.Inpainter
import java.io.File

/** Counts the fills and remembers the last hole. */
class CountingInpainter(private val inner: Inpainter = FakeInpainter()) : Inpainter {
    @Volatile
    var calls = 0
    var width = 0
    var hole = ByteArray(0)

    override suspend fun fill(rgba: ByteArray, w: Int, h: Int, hole: ByteArray, progress: (Float) -> Unit): ByteArray {
        width = w
        this.hole = hole
        calls++
        return inner.fill(rgba, w, h, hole, progress)
    }
}

fun testImage(width: Int = 400, height: Int = 300): EditorImage {
    val pixels = IntArray(width * height) { if ((it % width / 20 + it / width / 20) % 2 == 0) 0xFF30A040.toInt() else 0xFFD0E0C0.toInt() }
    return EditorImage(Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888), width, height)
}

fun testStore(): ToolSettingsStore {
    val file = File.createTempFile("settings", ".preferences_pb").apply { delete() }
    return ToolSettingsStore(PreferenceDataStoreFactory.create { file })
}

fun testModel(
    inpainter: Inpainter = CountingInpainter(),
    saved: SavedStateHandle = SavedStateHandle(),
    store: ToolSettingsStore = testStore(),
    load: suspend (Uri) -> EditorImage = { testImage() },
) = EditorViewModel(saved, store, inpainter, load)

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
