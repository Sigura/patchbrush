package com.patchbrush.patchtest

import android.app.Application
import android.content.ActivityNotFoundException
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts.OpenDocumentTree
import androidx.activity.viewModels
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.imageLimits
import com.patchbrush.editor.toolSettingsData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.util.Locale

/** Runs Smart Patch on a folder of photos, see docs/TESTING.md. */
class PatchTestActivity : ComponentActivity() {
    private val model by viewModels<PatchTestModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent { EditorTheme { PatchTestScreen(model.status, model.running, model.results, model::run, model::noPicker) } }
    }
}

class PatchTestModel(private val app: Application) : AndroidViewModel(app) {
    val results = mutableStateListOf<CaseResult>()
    var running by mutableStateOf(false)
        private set
    var status by mutableStateOf("Choose a folder with name.jpg and name.mask.png files.")
        private set

    fun noPicker() {
        status = "This device has no app for choosing a folder."
    }

    fun run(folder: Uri) {
        if (running) return
        running = true
        results.clear()
        viewModelScope.launch {
            try {
                val settings = ToolSettingsStore(app.toolSettingsData, app.resources.displayMetrics.density).load()
                val options = "search ${settings.searchArea.name.lowercase()}, patch radius ${settings.patchRadius}"
                status = "Reading the folder"
                val previews = File(app.cacheDir, "patchtest")
                withContext(Dispatchers.IO) {
                    previews.deleteRecursively()
                    if (!previews.mkdirs()) throw IOException("no space for previews")
                }
                val cases = findCases(app.contentResolver, folder)
                cases.forEachIndexed { i, case ->
                    status = "Case ${i + 1} of ${cases.size}: ${case.name} ($options)"
                    results += runCase(app.contentResolver, case, settings, PatchMatchInpainter(), previews, app.imageLimits())
                }
                status = if (cases.isEmpty()) "The folder has no .jpg files." else "${total(results)} ($options)"
            } catch (e: IOException) {
                status = "The test could not run: ${e.message}"
            } catch (e: SecurityException) {
                status = "No access to the folder: ${e.message}"
            } finally {
                running = false
            }
        }
    }
}

fun total(results: List<CaseResult>): String {
    val done = results.filterIsInstance<CaseResult.Done>()
    val seconds = done.sumOf { it.measured.millis } / 1000
    val java = done.maxOfOrNull { it.measured.javaBytes } ?: 0
    val native = done.maxOfOrNull { it.measured.nativeBytes } ?: 0
    return "Total: ${done.size} of ${results.size} filled, ${numbers(seconds, java, native)}"
}

private fun numbers(seconds: Double, java: Long, native: Long) =
    String.format(Locale.ROOT, "%.2f s, peak %d MB Java + %d MB native", seconds, java shr 20, native shr 20)

@Composable
fun PatchTestScreen(status: String, running: Boolean, results: List<CaseResult>, onFolder: (Uri) -> Unit, onNoPicker: () -> Unit) {
    val picker = rememberLauncherForActivityResult(OpenDocumentTree()) { if (it != null) onFolder(it) }
    Surface(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.safeDrawingPadding().padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            item {
                val choose = {
                    try {
                        picker.launch(null)
                    } catch (_: ActivityNotFoundException) {
                        onNoPicker()
                    }
                }
                Button(choose, enabled = !running) { Text("Choose folder") }
                Text(status)
            }
            items(results) { CaseRow(it, showsPictures = !running) }
        }
    }
}

@Composable
private fun CaseRow(result: CaseResult, showsPictures: Boolean) {
    var large by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { large = !large }) {
        Text(result.name, style = MaterialTheme.typography.titleMedium)
        when (result) {
            is CaseResult.Failed -> Text("Failed: ${result.reason}", color = MaterialTheme.colorScheme.error)
            is CaseResult.Done -> {
                val m = result.measured
                Text(numbers(m.millis / 1000, m.javaBytes, m.nativeBytes))
                Text("Photo ${result.width} x ${result.height}, filled area ${result.area.w} x ${result.area.h}")
                // Pictures on the screen would count towards the memory of a running case.
                if (!showsPictures) return@Column
                val shown = listOf("Input" to result.previews.input, "Mask" to result.previews.mask, "Result" to result.previews.result)
                if (large) {
                    shown.forEach { (label, file) -> Picture(label, file, Modifier.fillMaxWidth()) }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        shown.forEach { (label, file) -> Picture(label, file, Modifier.weight(1f)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Picture(label: String, file: File, modifier: Modifier) = Column(modifier) {
    val image by produceState<ImageBitmap?>(null, file) {
        value = withContext(Dispatchers.IO) { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }
    }
    Text(label, style = MaterialTheme.typography.labelSmall)
    image?.let { Image(it, label, Modifier.fillMaxWidth(), contentScale = ContentScale.FillWidth) }
}
