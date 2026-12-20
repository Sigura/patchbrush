package com.patchbrush.taptest

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts.PickVisualMedia
import androidx.activity.viewModels
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.drawFitted
import com.patchbrush.editor.imageLimits
import com.patchbrush.editor.loadImage
import com.patchbrush.editor.toolSettingsData
import com.patchbrush.migan.ImageModel
import com.patchbrush.migan.LiteRtModel
import com.patchbrush.migan.ModelException
import core.Point
import core.inpaint.NotEnoughSurroundingsException
import core.mask.maskAgreement
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.ByteBuffer
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.roundToInt

/** Selects what the user taps with MagicTouch, see docs/TESTING.md. */
class TapTestActivity : ComponentActivity() {
    private val model by viewModels<TapTestModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent { EditorTheme { TapTestScreen(model) } }
    }
}

/** Selected pixels for drawing. */
internal class ShownMask(val pixels: ByteArray, val picture: Bitmap)

internal fun shownMask(pixels: ByteArray, w: Int, h: Int): ShownMask {
    val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ALPHA_8)
    val padded = ByteArray(picture.rowBytes * h)
    for (i in pixels.indices) if (pixels[i].toInt() != 0) padded[i / w * picture.rowBytes + i % w] = -1
    picture.copyPixelsFromBuffer(ByteBuffer.wrap(padded))
    return ShownMask(pixels, picture)
}

class TapTestModel(private val app: Application) : AndroidViewModel(app) {
    var status by mutableStateOf("Measure the model first. Then choose a photo and tap an object.")
        private set
    var running by mutableStateOf(false)
        private set
    var report by mutableStateOf<String?>(null)
        private set
    var photo by mutableStateOf<EditorImage?>(null)
        private set
    internal var mask by mutableStateOf<ShownMask?>(null)
        private set
    var filled by mutableStateOf<Bitmap?>(null)
        private set
    var taps by mutableIntStateOf(0)
        private set
    val votes = mutableStateListOf<String>()
    private val seconds = mutableListOf<Double>()

    private val thread = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private var model: ImageModel? = null

    private fun work(doing: String, block: suspend () -> String) {
        if (running) return
        running = true
        status = doing
        viewModelScope.launch {
            status = try {
                withContext(thread) { block() }
            } catch (e: ModelException) {
                "The model does not run on this device: ${e.message}"
            } catch (e: UnsatisfiedLinkError) {
                "LiteRT does not run on this device: ${e.message}"
            } catch (e: IOException) {
                "The photo could not be opened: ${e.message}"
            } catch (e: NotEnoughSurroundingsException) {
                e.message ?: "Not enough surroundings"
            } catch (_: OutOfMemoryError) {
                "Out of memory"
            } finally {
                running = false
            }
        }
    }

    fun measure() = work("Measuring the model") {
        model?.close()
        model = null
        val cpu = measureTaps { LiteRtModel.magicTouch(app, false) }
        report = "Processor: $cpu"
        val gpu = try {
            measureTaps { LiteRtModel.magicTouch(app, true) }
        } catch (e: ModelException) {
            report = "Processor: $cpu\nGraphics chip: does not run the model, ${e.message}"
            return@work "Measured. Now choose a photo."
        }
        val same = (maskAgreement(cpu.mask, gpu.mask) * 100).roundToInt()
        report = "Processor: $cpu\nGraphics chip: $gpu\nBoth select the same: $same%"
        "Measured. Now choose a photo."
    }

    fun open(uri: Uri) = work("Opening the photo") {
        clear()
        photo = null
        photo = loadImage(app.contentResolver, uri, limits = app.imageLimits())
        "Tap the object that has to go."
    }

    fun tap(at: Point) = work("Looking for the object") {
        val document = checkNotNull(photo).document
        val loaded = model ?: LiteRtModel.magicTouch(app, false).also { model = it }
        val start = System.nanoTime()
        val pixels = addObject(document, mask?.pixels, at, loaded)
        seconds += (System.nanoTime() - start) / 1e9
        mask = shownMask(pixels, document.width, document.height)
        filled = null
        taps++
        "Is the whole object magenta? Tap a missing part to add it."
    }

    fun fill() = work("Filling with Smart Patch") {
        val settings = ToolSettingsStore(app.toolSettingsData, app.resources.displayMetrics.density).load()
        filled = fillSelected(checkNotNull(photo).document, checkNotNull(mask).pixels, settings, PatchMatchInpainter())
        if (filled == null) "Nothing is selected." else "Could you use this selection as it is?"
    }

    fun vote(usable: Boolean) {
        val times = seconds.joinToString { String.format(Locale.ROOT, "%.2f s", it) }
        votes += "${votes.size + 1}. ${if (usable) "usable" else "not usable"} after $taps taps ($times)"
        status = "Noted. Choose the next photo."
        clear()
    }

    fun clear() {
        mask = null
        filled = null
        taps = 0
        seconds.clear()
    }

    override fun onCleared() {
        thread.executor.execute { model?.close() }
        thread.close()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TapTestScreen(model: TapTestModel) {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) model.open(it) }
    val idle = !model.running
    Surface(Modifier.fillMaxSize()) {
        Column(
            Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(model::measure, enabled = idle) { Text("Measure model") }
                Button({ picker.launch(PickVisualMediaRequest(PickVisualMedia.ImageOnly)) }, enabled = idle) { Text("Choose photo") }
            }
            Text(model.status, style = MaterialTheme.typography.titleMedium)
            model.photo?.let { photo ->
                val tapped = idle && model.taps > 0
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(model::fill, enabled = tapped) { Text("Fill") }
                    Button({ model.vote(true) }, enabled = tapped) { Text("Usable") }
                    Button({ model.vote(false) }, enabled = tapped) { Text("Not usable") }
                    OutlinedButton(model::clear, enabled = idle) { Text("Clear") }
                }
                TappedPhoto(photo, model.mask, idle) { model.tap(it) }
                model.filled?.let { Image(it.asImageBitmap(), "Filled", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
            }
            SelectionContainer {
                Text(
                    listOfNotNull(
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                        model.report,
                        model.votes.joinToString("\n").ifEmpty { null },
                    ).joinToString("\n"),
                )
            }
        }
    }
}

/** Taps are in document pixels. */
@Composable
internal fun TappedPhoto(photo: EditorImage, mask: ShownMask?, enabled: Boolean, onTap: (Point) -> Unit) {
    val document = photo.document
    val selected = remember(mask) { mask?.picture?.asImageBitmap() }
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(document.width.toFloat() / document.height).pointerInput(photo, enabled) {
            if (!enabled) return@pointerInput
            detectTapGestures { onTap(Point(it.x.toDouble() * document.width / size.width, it.y.toDouble() * document.height / size.height)) }
        },
    ) {
        drawFitted(document.original)
        if (selected != null) {
            drawImage(
                selected, dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                alpha = 0.6f, colorFilter = ColorFilter.tint(Color.Magenta),
            )
        }
    }
}
