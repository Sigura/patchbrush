package com.patchbrush.desktop

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.awt.ComposeWindow
import androidx.compose.ui.draganddrop.DragAndDropEvent
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.res.loadImageBitmap
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.isSpecified
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.WindowState
import androidx.compose.ui.window.application
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.patchbrush.editor.BackKeys
import com.patchbrush.editor.DesktopFile
import com.patchbrush.editor.EditorShell
import com.patchbrush.editor.EditorTheme
import com.patchbrush.editor.EditorViewModel
import com.patchbrush.editor.ErrorLog
import com.patchbrush.editor.FileLog
import com.patchbrush.editor.MessageAction
import com.patchbrush.editor.NeuralInpainter
import com.patchbrush.editor.PatchMatchInpainter
import com.patchbrush.editor.PlatformUri
import com.patchbrush.editor.RecentImage
import com.patchbrush.editor.RecoveryStore
import com.patchbrush.editor.Res
import com.patchbrush.editor.SaveStep
import com.patchbrush.editor.ToolSettingsStore
import com.patchbrush.editor.UnsavedDialog
import com.patchbrush.editor.ViewState
import com.patchbrush.editor.WindowMemory
import com.patchbrush.editor.actions
import com.patchbrush.editor.copyName
import com.patchbrush.editor.crash_last_time
import com.patchbrush.editor.droppedImages
import com.patchbrush.editor.editorLayout
import com.patchbrush.editor.formatTime
import com.patchbrush.editor.imageMimeTypes
import com.patchbrush.editor.logWarning
import com.patchbrush.editor.paste_failed
import com.patchbrush.tv.ReviewStore
import com.patchbrush.tv.TvPlatform
import com.patchbrush.tv.TvScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.Image
import org.jetbrains.skia.MipmapMode
import org.jetbrains.skia.Rect
import org.jetbrains.skia.Surface as RasterSurface
import java.awt.FileDialog
import java.awt.dnd.DropTargetDropEvent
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
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.util.Properties
import kotlin.system.exitProcess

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

/** The images last opened, newest first, one path a line. */
internal class RecentFiles(private val file: File) {
    @Synchronized
    fun add(path: String) {
        val paths = listOf(path) + read().filter { it != path }
        write(paths.take(COUNT))
    }

    /** Those that still exist. The others are taken off the list. */
    @Synchronized
    fun list(): List<File> {
        val all = read()
        val existing = all.map(::File).filter { it.isFile }
        if (existing.size < all.size) write(existing.map { it.path })
        return existing
    }

    private fun read(): List<String> = try {
        file.readLines().filter { it.isNotEmpty() }
    } catch (_: IOException) {
        emptyList()
    }

    private fun write(paths: List<String>) {
        try {
            file.parentFile.mkdirs()
            file.writeText(paths.joinToString("\n"))
        } catch (e: IOException) {
            logWarning("The recent images could not be saved", e)
        }
    }

    private companion object {
        const val COUNT = 8
    }
}

/** Where the last window was, how large and whether it was maximized, in dp. */
internal data class WindowPlace(val width: Float, val height: Float, val x: Float?, val y: Float?, val maximized: Boolean)

internal class WindowPlaces(private val file: File) {
    fun load(): WindowPlace? = try {
        val p = Properties().apply { file.inputStream().use(::load) }
        WindowPlace(
            p.getProperty("width").toFloat(), p.getProperty("height").toFloat(),
            p.getProperty("x")?.toFloat(), p.getProperty("y")?.toFloat(), p.getProperty("maximized").toBoolean(),
        )
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // Missing or broken values: the window opens at its default place.
        null
    }

    fun save(place: WindowPlace) {
        val p = Properties()
        p.setProperty("width", place.width.toString())
        p.setProperty("height", place.height.toString())
        place.x?.let { p.setProperty("x", it.toString()) }
        place.y?.let { p.setProperty("y", it.toString()) }
        p.setProperty("maximized", place.maximized.toString())
        try {
            file.parentFile.mkdirs()
            file.outputStream().use { p.store(it, null) }
        } catch (e: IOException) {
            logWarning("The window size could not be saved", e)
        }
    }
}

private fun WindowState.place(before: WindowPlace?): WindowPlace {
    // A maximized or full-screen window keeps the size it goes back to.
    if (placement != WindowPlacement.Floating && before != null) return before.copy(maximized = placement == WindowPlacement.Maximized)
    val at = position.takeIf { it.isSpecified }
    return WindowPlace(size.width.value, size.height.value, at?.x?.value, at?.y?.value, placement == WindowPlacement.Maximized)
}

private fun WindowPlace?.toWindowState(first: Boolean) = WindowState(
    placement = if (this?.maximized == true) WindowPlacement.Maximized else WindowPlacement.Floating,
    // Later windows go where the system puts them, so they do not cover the first one exactly.
    position = if (first && this?.x != null && y != null) WindowPosition(x.dp, y.dp) else WindowPosition.PlatformDefault,
    size = if (this == null) DpSize(1280.dp, 800.dp) else DpSize(width.dp, height.dp),
)

/** A small picture of `file` that fits in `size` px. */
internal fun thumbnail(file: File, size: Int): ImageBitmap? = try {
    Image.makeFromEncoded(file.readBytes()).use { image ->
        val k = minOf(1f, size.toFloat() / maxOf(image.width, image.height))
        val w = maxOf(1, (image.width * k).toInt())
        val h = maxOf(1, (image.height * k).toInt())
        RasterSurface.makeRasterN32Premul(w, h).use { surface ->
            surface.canvas.drawImageRect(image, Rect.makeWH(image.width.toFloat(), image.height.toFloat()), Rect.makeWH(w.toFloat(), h.toFloat()), FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR), null, true)
            surface.makeImageSnapshot().toComposeImageBitmap()
        }
    }
} catch (e: IOException) {
    logWarning("No thumbnail for ${file.name}", e)
    null
} catch (e: IllegalArgumentException) {
    // Skia cannot decode the file.
    logWarning("No thumbnail for ${file.name}", e)
    null
}

private fun chooseFile(window: ComposeWindow, title: String, save: String? = null): File? {
    val dialog = FileDialog(window, title, if (save == null) FileDialog.LOAD else FileDialog.SAVE)
    if (save != null) dialog.file = save else dialog.setFilenameFilter { _, name -> name.substringAfterLast('.').lowercase() in imageMimeTypes }
    dialog.isVisible = true
    return dialog.file?.let { File(dialog.directory, it) }
}

/** The picture dragged from another app, written to `folder`. */
@OptIn(ExperimentalComposeUiApi::class)
private fun DragAndDropEvent.droppedPicture(folder: File): DesktopFile? =
    (nativeEvent as? DropTargetDropEvent)?.transferable?.let { transferredImage(it, folder, "dropped") }?.let { DesktopFile(it.path) }

private class Session {
    // Shared by the windows. The density of 1 is for the pixel sizes of old Android versions, which the desktop never wrote.
    val settings = ToolSettingsStore(PreferenceDataStoreFactory.create { File(configFolder, "tool_settings.preferences_pb") }, density = 1f)
    val unsavedWork = RecoveryStore(File(stateFolder, "unsaved"))
    // Loaded with the first AI fill, then kept for every window.
    val neural = NeuralInpainter(OnnxFillModel::miGan)
    val errors = ErrorLog(FileLog(File(dataFolder.apply { mkdirs() }, "error_log.txt")), text = { runBlocking { getString(it) } })
    val recent = RecentFiles(File(stateFolder, "recent_images.txt"))
    val places = WindowPlaces(File(stateFolder, "window.properties"))
    val library = DesktopLibrary(
        roots = { listOf(picturesFolder(configFolder.parentFile, File(System.getProperty("user.home")))) },
        recent = { recent.list() },
    )
    val reviews = ReviewStore(PreferenceDataStoreFactory.create { File(stateFolder, "reviews.preferences_pb") })
    /** The first window says that the last run crashed. */
    var crashed = takeCrash(crashFile)?.also { errors.add(Res.string.crash_last_time, "", it) } != null
    var lastPlace = places.load()
    var windowsOpened = 0

    /** Each window closes, asking first when it has unsaved changes. */
    val quitRequests = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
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
        ViewModelProvider.create(owner, factory)[EditorViewModel::class].also { model ->
            first?.let { model.open(DesktopFile(it.path)) }
            if (session.crashed) {
                session.crashed = false
                model.showMessage(Res.string.crash_last_time, MessageAction.DETAILS)
            }
        }
    }
    val ui by model.ui.collectAsState()
    var closing by remember { mutableStateOf(false) }
    var browsing by remember { mutableStateOf(false) }
    val name = model.canvas.image?.source?.name
    val title = if (name == null) APP_NAME else "${if (ui.dirty) "*" else ""}$name — $APP_NAME"
    val state = remember { session.lastPlace.toWindowState(first = session.windowsOpened++ == 0) }
    val requestClose = { if (ui.dirty) closing = true else onClose() }
    LaunchedEffect(state) {
        snapshotFlow { state.place(session.lastPlace) }.collectLatest {
            // Waits until a drag or resize has stopped.
            delay(500)
            session.lastPlace = it
            withContext(Dispatchers.IO) { session.places.save(it) }
        }
    }
    LaunchedEffect(Unit) { session.quitRequests.collect { requestClose() } }
    val fullScreen = model.canvas.fullScreen
    var beforeFullScreen by remember { mutableStateOf(WindowPlacement.Floating) }
    LaunchedEffect(fullScreen) {
        if (fullScreen && state.placement != WindowPlacement.Fullscreen) {
            beforeFullScreen = state.placement
            state.placement = WindowPlacement.Fullscreen
        } else if (!fullScreen && state.placement == WindowPlacement.Fullscreen) {
            state.placement = beforeFullScreen
        }
    }
    val opened = model.canvas.image?.source?.uri
    LaunchedEffect(opened) {
        val file = opened?.file ?: return@LaunchedEffect
        // Pasted pictures live in the cache only while they are needed.
        if (file.isFile && !file.startsWith(cacheFolder)) withContext(Dispatchers.IO) { session.recent.add(file.path) }
    }
    Window(onCloseRequest = requestClose, state = state, title = title, icon = appIcon) {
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
            openFile = null,
            openInNewWindow = { chooseFile(window, title)?.let(onNewWindow) },
            // There is no share sheet, and Save as already saves a copy.
            share = null,
            browse = { browsing = true },
            pasteImage = { paste(model::open) },
            pasteLayer = { paste { model.pasteLayer(it) } },
            dropImage = { event, at ->
                // A browser hands over the picture itself rather than a file.
                val file = event.droppedImages().firstOrNull() ?: event.droppedPicture(File(cacheFolder, "dropped"))
                when {
                    file == null || ui.busy -> false
                    model.canvas.image == null -> { model.openDropped(file) {}; true }
                    else -> { model.pasteLayer(file, at); true }
                }
            },
            exit = onClose,
            hasBack = false,
            quit = { session.quitRequests.tryEmit(Unit) },
            recentImages = { withContext(Dispatchers.IO) { session.recent.list().map { RecentImage(DesktopFile(it.path), it.name) } } },
            recentThumbnail = { uri, size -> withContext(Dispatchers.IO) { thumbnail(uri.file, size) } },
        )
        EditorTheme {
            if (browsing) {
                BackKeys { TvScreen(model, ui, actions, session.library, session.reviews, TvPlatform(), onLeave = { browsing = false }) }
            } else {
                Surface(Modifier.fillMaxSize()) {
                    BoxWithConstraints {
                        EditorShell(ui, model.canvas, model, editorLayout(maxWidth), actions, isShort = maxHeight < 400.dp)
                    }
                }
            }
            if (closing) {
                UnsavedDialog(canSave = model.canvas.image != null, onSave = { model.requestSave() }, onDiscard = actions.exit, onClose = { closing = false })
            }
        }
    }
}

private const val APP_NAME = "Patchbrush"

/** The icon that the build draws for the package, see `appIcon` in build.gradle.kts. */
private val appIcon: Painter? = Session::class.java.getResourceAsStream("/patchbrush.png")?.use { BitmapPainter(loadImageBitmap(it)) }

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

private val crashFile = File(dataFolder, "crash_pending.txt")

/** Keeps a report of what nothing else caught in `file`, for the next start. */
internal fun writeCrash(file: File, thread: Thread, e: Throwable) {
    val version = PlatformUri::class.java.`package`?.implementationVersion ?: "dev"
    file.parentFile.mkdirs()
    file.writeText(
        buildString {
            appendLine(e.toString().lineSequence().first())
            appendLine("Patchbrush $version")
            appendLine("${System.getProperty("os.name")} ${System.getProperty("os.version")}, Java ${System.getProperty("java.version")}")
            appendLine("Time: ${formatTime(System.currentTimeMillis())}")
            appendLine("Thread: ${thread.name}")
            appendLine()
            append(e.stackTraceToString())
        },
    )
}

/** The exception of the crash `file` reports, if there was one. The report moves to last_crash.txt beside it. */
internal fun takeCrash(file: File): String? {
    if (!file.exists()) return null
    val last = File(file.parentFile, "last_crash.txt")
    return try {
        Files.move(file.toPath(), last.toPath(), StandardCopyOption.REPLACE_EXISTING)
        last.useLines { it.firstOrNull() }.orEmpty()
    } catch (e: IOException) {
        // Failing here would only write the report again and fail at each start.
        logWarning("Could not take the crash report", e)
        null
    }
}

// What is left of the app after an uncaught exception may be broken, so it ends. Unsaved work is on disk already.
private fun crash(thread: Thread, e: Throwable): Nothing {
    System.err.println("Uncaught exception in ${thread.name}")
    e.printStackTrace()
    try {
        writeCrash(crashFile, thread, e)
    } catch (io: IOException) {
        io.printStackTrace()
    }
    exitProcess(1)
}

@OptIn(ExperimentalComposeUiApi::class)
fun main(args: Array<String>) {
    val paths = args.map { File(it).absolutePath }
    val instance = claimInstance(stateFolder, instanceSocket) ?: return handOver(instanceSocket, paths)
    Thread.setDefaultUncaughtExceptionHandler(::crash)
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
        // An error in a window ends the app the same way.
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides WindowExceptionHandlerFactory { WindowExceptionHandler { crash(Thread.currentThread(), it) } }) {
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
}
