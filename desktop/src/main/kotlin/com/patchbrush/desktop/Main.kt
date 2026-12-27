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
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.lifecycle.ViewModelProvider
import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.EditorShell
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.ErrorLog
import com.patchbrush.editor.FileLog
import com.patchbrush.editor.NeuralInpainter
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.RecoveryStore
import com.patchbrush.editor.Res
import com.patchbrush.editor.SaveStep
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.UnsavedDialog
import com.patchbrush.editor.ViewState
import com.patchbrush.editor.WindowMemory
import com.patchbrush.editor.actions
import com.patchbrush.editor.copyName
import com.patchbrush.editor.droppedImages
import com.patchbrush.editor.editorLayout
import com.patchbrush.editor.logWarning
import com.patchbrush.editor.paste_failed
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import java.awt.FileDialog
import java.io.File
import java.io.IOException
import java.net.StandardProtocolFamily
import java.net.UnixDomainSocketAddress
import java.nio.channels.Channels
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.ServerSocketChannel
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.StandardOpenOption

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

private fun folder(variable: String, fallback: String) =
    File(System.getenv(variable)?.takeIf { it.isNotEmpty() } ?: (System.getProperty("user.home") + fallback), "patchbrush")

private val dataFolder = folder("XDG_DATA_HOME", "/.local/share")
private val cacheFolder = folder("XDG_CACHE_HOME", "/.cache")
private val configFolder = folder("XDG_CONFIG_HOME", "/.config")
private val stateFolder = folder("XDG_STATE_HOME", "/.local/state")
// A socket path has at most 107 bytes, which the runtime folder is made for.
private val instanceSocket = File(System.getenv("XDG_RUNTIME_DIR")?.takeIf { it.isNotEmpty() }?.let { File(it, "patchbrush") } ?: stateFolder, "instance.socket")

private val imageExtensions = setOf("png", "jpg", "jpeg", "webp", "bmp", "gif")

private fun chooseFile(window: ComposeWindow, title: String, save: String? = null): File? {
    val dialog = FileDialog(window, title, if (save == null) FileDialog.LOAD else FileDialog.SAVE)
    if (save != null) dialog.file = save else dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in imageExtensions }
    dialog.isVisible = true
    return dialog.file?.let { File(dialog.directory, it) }
}

private class Session {
    // Shared by the windows. The density of 1 is for the pixel sizes of old Android versions, which the desktop never wrote.
    val settings = ToolSettingsStore(PreferenceDataStoreFactory.create { File(configFolder, "tool_settings.preferences_pb") }, density = 1f)
    val unsavedWork = RecoveryStore(File(stateFolder, "unsaved"))
    // Loaded with the first AI fill, then kept for every window.
    val neural = NeuralInpainter(OnnxFillModel::miGan)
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
                    session.unsavedWork,
                    session.errors,
                    session.neural,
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
            hasBack = false,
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

/** Holds the lock that makes this the one process of the app, and takes the files of later launches. */
private const val HAND_OVER = "open"
private const val HANDED_OVER = "end"

// The lock goes when its channel is collected, so the instance keeps it.
internal class Instance(private val lock: FileLock, private val server: ServerSocketChannel) {
    /** Waits for a later launch. Empty when it was started without files. */
    fun nextPaths(): List<String> {
        val lines = server.accept().use { String(Channels.newInputStream(it).readBytes()) }.lines()
        if (lines.size < 2 || lines.first() != HAND_OVER || lines.last() != HANDED_OVER) throw IOException("A launch ended before it handed over its files")
        return lines.subList(1, lines.size - 1)
    }
}

/**
 * The stores keep their files in `folder` for one process only, so a second launch hands its files
 * over and ends. Null when another process has the lock.
 */
internal fun claimInstance(folder: File, socket: File): Instance? {
    folder.mkdirs()
    val lock = FileChannel.open(File(folder, "instance.lock").toPath(), StandardOpenOption.CREATE, StandardOpenOption.WRITE).tryLock() ?: return null
    socket.parentFile.mkdirs()
    val address = UnixDomainSocketAddress.of(socket.toPath())
    // Left behind by a process that ended without closing it.
    Files.deleteIfExists(address.path)
    return Instance(lock, ServerSocketChannel.open(StandardProtocolFamily.UNIX).bind(address))
}

/** Gives `paths` to the process that has the lock. */
internal fun handOver(socket: File, paths: List<String>) {
    val address = UnixDomainSocketAddress.of(socket.toPath())
    // The running process may have the lock but not the socket yet: the last try gives the error.
    val channel = run {
        repeat(49) {
            try {
                return@run SocketChannel.open(address)
            } catch (_: IOException) {
                Thread.sleep(100)
            }
        }
        SocketChannel.open(address)
    }
    channel.use { Channels.newOutputStream(it).write((listOf(HAND_OVER) + paths + HANDED_OVER).joinToString("\n").toByteArray()) }
}

fun main(args: Array<String>) {
    val paths = args.map { File(it).absolutePath }
    val instance = claimInstance(stateFolder, instanceSocket) ?: return handOver(instanceSocket, paths)
    application {
        val session = remember { Session() }
        val windows = remember { mutableStateListOf<OpenWindow>().apply { if (paths.isEmpty()) add(OpenWindow(null)) else paths.forEach { add(OpenWindow(File(it))) } } }
        LaunchedEffect(instance) {
            while (true) {
                val more = try {
                    withContext(Dispatchers.IO) { instance.nextPaths() }
                } catch (e: IOException) {
                    // A launch that ended halfway; the next one still gets through.
                    logWarning("Could not take the files of another launch", e)
                    continue
                }
                if (more.isEmpty()) windows += OpenWindow(null) else more.forEach { windows += OpenWindow(File(it)) }
            }
        }
        for (window in windows) {
            androidx.compose.runtime.key(window) {
                EditorWindow(session, window.first, onNewWindow = { windows += OpenWindow(it) }, onClose = {
                    windows -= window
                    if (windows.isEmpty()) exitApplication()
                })
            }
        }
    }
}
