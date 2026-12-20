package com.patchbrush.neuraltest

import android.app.Application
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
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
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
import core.inpaint.Stroke
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.random.Random
import androidx.compose.ui.graphics.drawscope.Stroke as Outline

/** Compares Smart Patch with MI-GAN, see docs/TESTING.md. */
class NeuralTestActivity : ComponentActivity() {
    private val model by viewModels<NeuralTestModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent { EditorTheme { NeuralTestScreen(model) } }
    }
}

class NeuralTestModel(private val app: Application) : AndroidViewModel(app) {
    var status by mutableStateOf("Measure the model first. Then choose a photo and paint over what has to go.")
        private set
    var running by mutableStateOf(false)
        private set
    var report by mutableStateOf<ModelReport?>(null)
        private set
    var photo by mutableStateOf<EditorImage?>(null)
        private set
    var comparison by mutableStateOf<Comparison?>(null)
        private set
    val strokes = mutableStateListOf<Stroke>()
    val votes = mutableStateListOf<String>()

    // The GPU context of LiteRT stays on the thread that made it.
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
        report = measureModel({ LiteRtModel.miGan(app) })
        "Measured. Now choose a photo."
    }

    fun open(uri: Uri) = work("Opening the photo") {
        comparison = null
        strokes.clear()
        photo = null
        photo = loadImage(app.contentResolver, uri, limits = app.imageLimits())
        "Paint over what has to go, a little wider than the object."
    }

    fun fill() = work("Filling with both engines") {
        val document = checkNotNull(photo).document
        val settings = ToolSettingsStore(app.toolSettingsData, app.resources.displayMetrics.density).load()
        val loaded = model ?: LiteRtModel.miGan(app).also { model = it }
        comparison = compareEngines(document, strokes.toList(), settings, PatchMatchInpainter(), loaded, Random.nextBoolean())
        if (comparison == null) "The strokes are outside the photo." else "Which fill looks better?"
    }

    /** `choice` is the index of the better fill, or null when they are equally good. */
    fun vote(choice: Int?) {
        val shown = comparison ?: return
        val times = shown.fills.sortedBy { it.engine }
            .joinToString { String.format(Locale.ROOT, "%s %.2f s", it.engine.label, it.seconds) }
        val winner = choice?.let { shown.fills[it].engine.label } ?: "same"
        votes += "${votes.size + 1}. $winner (hole ${shown.hole.w} x ${shown.hole.h} px, $times)"
        status = if (choice == null) "Noted: the same." else "You chose $winner."
        clear()
    }

    fun clear() {
        comparison = null
        strokes.clear()
    }

    override fun onCleared() {
        thread.executor.execute { model?.close() }
        thread.close()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NeuralTestScreen(model: NeuralTestModel) {
    val picker = rememberLauncherForActivityResult(PickVisualMedia()) { if (it != null) model.open(it) }
    var brush by remember { mutableFloatStateOf(0.05f) }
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
            val comparison = model.comparison
            val photo = model.photo
            if (comparison != null) {
                comparison.fills.forEachIndexed { i, fill ->
                    Text("Fill ${'A' + i}")
                    Image(fill.picture.asImageBitmap(), "Fill ${'A' + i}", Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth)
                }
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ model.vote(0) }) { Text("A is better") }
                    Button({ model.vote(1) }) { Text("B is better") }
                    OutlinedButton({ model.vote(null) }) { Text("Same") }
                }
            } else if (photo != null) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(model::fill, enabled = idle && model.strokes.isNotEmpty()) { Text("Fill with both") }
                    OutlinedButton(model::clear, enabled = idle) { Text("Clear") }
                }
                Text("Brush size")
                Slider(brush, { brush = it }, valueRange = 0.01f..0.2f)
                PaintedPhoto(photo, model.strokes, brush, idle) { model.strokes += it }
            }
            SelectionContainer {
                Text(
                    listOfNotNull(
                        "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}",
                        model.report?.toString(),
                        model.votes.joinToString("\n").ifEmpty { null },
                    ).joinToString("\n"),
                )
            }
        }
    }
}

/** `brush` is a share of the longer side of the photo. Strokes are in document pixels. */
@Composable
internal fun PaintedPhoto(photo: EditorImage, strokes: List<Stroke>, brush: Float, enabled: Boolean, onStroke: (Stroke) -> Unit) {
    var current by remember(photo) { mutableStateOf(emptyList<Point>()) }
    val document = photo.document
    val diameter = brush.toDouble() * max(document.width, document.height)
    Canvas(
        Modifier.fillMaxWidth().aspectRatio(document.width.toFloat() / document.height).pointerInput(photo, diameter, enabled) {
            if (!enabled) return@pointerInput
            fun onPhoto(p: Offset) = Point(p.x.toDouble() * document.width / size.width, p.y.toDouble() * document.width / size.width)
            detectDragGestures(
                onDragStart = { current = listOf(onPhoto(it)) },
                onDragEnd = {
                    onStroke(Stroke(current, diameter))
                    current = emptyList()
                },
                onDragCancel = { current = emptyList() },
            ) { change, _ ->
                change.consume()
                current = current + onPhoto(change.position)
            }
        },
    ) {
        val scale = size.width / document.width
        drawFitted(document.original)
        (strokes + Stroke(current, diameter)).forEach { drawStroke(it, scale) }
    }
}

private fun DrawScope.drawStroke(stroke: Stroke, scale: Float) {
    if (stroke.points.isEmpty()) return
    val path = Path()
    stroke.points.forEachIndexed { i, p ->
        val x = p.x.toFloat() * scale
        val y = p.y.toFloat() * scale
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    drawPath(path, Color.Magenta, 0.6f, Outline(stroke.diameter.toFloat() * scale, cap = StrokeCap.Round, join = StrokeJoin.Round))
}
