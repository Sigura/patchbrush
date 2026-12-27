package com.patchbrush.desktop

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelProvider
import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.EditorImage
import com.patchbrush.editor.EditorShell
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.ErrorLog
import com.patchbrush.editor.FileLog
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.Res
import com.patchbrush.editor.SaveStep
import com.patchbrush.editor.SettingsStore
import com.patchbrush.editor.ToolSettings
import com.patchbrush.editor.UnsavedDialog
import com.patchbrush.editor.UnsavedWork
import com.patchbrush.editor.UnsavedWorkStore
import com.patchbrush.editor.ViewState
import com.patchbrush.editor.WindowMemory
import com.patchbrush.editor.actions
import com.patchbrush.editor.copyName
import com.patchbrush.editor.droppedImages
import com.patchbrush.editor.editorLayout
import com.patchbrush.editor.paste_failed
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import java.awt.FileDialog
import java.io.File

private class Memory : WindowMemory {
    private val uri = MutableStateFlow<PlatformUri?>(null)
    private val senders = mutableMapOf<PlatformUri, String?>()
    override val opened: StateFlow<PlatformUri?> = uri.asStateFlow()
    override fun setOpened(uri: PlatformUri?) {
        this.uri.value = uri
    }

    override var tool: String? = null
    override fun sender(of: PlatformUri) = senders[of]
    override fun setSender(of: PlatformUri, sender: String?) {
        senders[of] = sender
    }

    // A desktop window is never made again while the app runs.
    override val keptView: ViewState? get() = null
    override fun keepView(view: () -> ViewState) = Unit
}

/** Shared by the windows while the app runs. */
private class SessionSettings : SettingsStore {
    private val state = MutableStateFlow(ToolSettings())
    override val settings = state.asStateFlow()
    override suspend fun load() = state.value
    override suspend fun save(s: ToolSettings) {
        state.value = s
    }
}

private object NoUnsavedWork : UnsavedWorkStore, UnsavedWork {
    override suspend fun open(uri: PlatformUri) = this
    override suspend fun forget(uri: PlatformUri) = Unit
    override suspend fun attach(image: EditorImage) = false
    override fun saved(mark: Int) = Unit
    override fun discard() = Unit
    override fun close() = Unit
}

private fun folder(variable: String, fallback: String) =
    File(System.getenv(variable)?.takeIf { it.isNotEmpty() } ?: (System.getProperty("user.home") + fallback), "patchbrush")

private val dataFolder = folder("XDG_DATA_HOME", "/.local/share")
private val cacheFolder = folder("XDG_CACHE_HOME", "/.cache")

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

private fun chooseFile(window: ComposeWindow, title: String, save: String? = null): File? {
    val dialog = FileDialog(window, title, if (save == null) FileDialog.LOAD else FileDialog.SAVE)
    if (save != null) dialog.file = save else dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in imageExtensions }
    dialog.isVisible = true
    return dialog.file?.let { File(dialog.directory, it) }
}

private class Session {
    val settings = SessionSettings()
    val errors = ErrorLog(FileLog(File(dataFolder.apply { mkdirs() }, "error_log.txt")), text = { runBlocking { getString(it) } })
}

@Composable
private fun EditorWindow(session: Session, first: File?, onNewWindow: (File) -> Unit, onClose: () -> Unit) {
    val owner = remember { object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() } }
    DisposableEffect(owner) { onDispose { owner.viewModelStore.clear() } }
    val model = remember {
        val factory = viewModelFactory {
            initializer {
                EditorViewModel(
                    Memory(), session.settings, PatchMatchInpainter(),
                    load = { loadImage(it.file) },
                    write = { image, uri -> saveImage(image, uri.file) },
                    share = { DesktopFile(exportImage(it, File(cacheFolder, "shared")).path) },
                    toClipboard = ::copyToClipboard,
                    NoUnsavedWork,
                    session.errors,
                )
            }
        }
        ViewModelProvider.create(owner, factory)[EditorViewModel::class].also { model -> first?.let { model.open(DesktopFile(it.path)) } }
    }
    val ui by model.ui.collectAsState()
    var closing by remember { mutableStateOf(false) }
    val name = model.canvas.image?.source?.name
    val title = if (name == null) APP_NAME else "${if (ui.dirty) "*" else ""}$name — $APP_NAME"
    val state = rememberWindowState(size = DpSize(1280.dp, 800.dp))
    Window(onCloseRequest = { if (ui.dirty) closing = true else onClose() }, state = state, title = title) {
        val window = this.window
        fun open(file: File?) = file?.let { model.open(DesktopFile(it.path)) }
        fun paste(into: (PlatformUri) -> Unit) {
            val file = clipboardImage(File(cacheFolder, "pasted"))
            if (file != null) into(DesktopFile(file.path)) else model.showMessage(Res.string.paste_failed)
        }
        LaunchedEffect(ui.saveStep) {
            if (ui.saveStep == SaveStep.CHOOSE_FILE) {
                model.saveStepShown()
                val image = model.canvas.image
                val file = image?.let { chooseFile(window, title, save = it.copyName) }
                if (file != null) model.save(DesktopFile(file.path)) else model.cancelSave()
            }
        }
        val actions = model.actions(
            openImage = { open(chooseFile(window, title)) },
            openFile = { open(chooseFile(window, title)) },
            openInNewWindow = { chooseFile(window, title)?.let(onNewWindow) },
            // There is no share sheet: the copy goes where the user saves it.
            share = { model.requestSave(asNewFile = true) },
            pasteImage = { paste(model::open) },
            pasteLayer = { paste { model.pasteLayer(it) } },
            dropImage = { event, at ->
                val file = event.droppedImages().firstOrNull()
                when {
                    file == null || ui.busy -> false
                    model.canvas.image == null -> { model.openDropped(file) {}; true }
                    else -> { model.pasteLayer(file, at); true }
                }
            },
            exit = onClose,
        )
        EditorTheme {
            Surface(Modifier.fillMaxSize()) {
                BoxWithConstraints {
                    EditorShell(ui, model.canvas, model, editorLayout(maxWidth), actions, isShort = maxHeight < 400.dp)
                }
            }
            if (closing) {
                UnsavedDialog(canSave = model.canvas.image != null, onSave = { model.requestSave() }, onDiscard = actions.exit, onClose = { closing = false })
            }
        }
    }
}

private const val APP_NAME = "Patchbrush"

private class OpenWindow(val first: File?)

fun main(args: Array<String>) = application {
    val session = remember { Session() }
    val windows = remember { mutableStateListOf<OpenWindow>().apply { if (args.isEmpty()) add(OpenWindow(null)) else args.forEach { add(OpenWindow(File(it))) } } }
    for (window in windows) {
        androidx.compose.runtime.key(window) {
            EditorWindow(session, window.first, onNewWindow = { windows += OpenWindow(it) }, onClose = {
                windows -= window
                if (windows.isEmpty()) exitApplication()
            })
        }
    }
}
