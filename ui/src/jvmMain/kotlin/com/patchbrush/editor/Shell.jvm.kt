package com.patchbrush.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.flow.Flow
import org.jetbrains.compose.resources.StringResource
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.text.DateFormat
import java.util.Date

private class BackEntry(var enabled: Boolean, var onBack: () -> Unit)

/** The back handlers inside [BackKeys], the last one first. */
private class BackHandlers {
    val entries = mutableListOf<BackEntry>()

    fun back(): Boolean = entries.lastOrNull { it.enabled }?.onBack?.let { it(); true } ?: false
}

private val LocalBackHandlers = staticCompositionLocalOf<BackHandlers?> { null }

// The editor has no back on the desktop: Esc goes through its shortcuts. Only screens inside BackKeys have one.
@Composable
actual fun EditorBackHandler(enabled: Boolean, onBack: () -> Unit) {
    val handlers = LocalBackHandlers.current ?: return
    val current by rememberUpdatedState(onBack)
    val entry = remember { BackEntry(enabled) { current() } }
    entry.enabled = enabled
    DisposableEffect(handlers, entry) {
        handlers.entries += entry
        onDispose { handlers.entries -= entry }
    }
}

/** Esc, Backspace and Alt+Left act as Android's Back in `content`, for the screens made for a TV remote. */
@Composable
fun BackKeys(content: @Composable () -> Unit) {
    val handlers = remember { BackHandlers() }
    Box(
        Modifier.onPreviewKeyEvent {
            val back = it.key == Key.Escape || it.key == Key.Backspace || it.key == Key.DirectionLeft && it.isAltPressed
            back && it.type == KeyEventType.KeyDown && handlers.back()
        },
    ) {
        CompositionLocalProvider(LocalBackHandlers provides handlers, content = content)
    }
}

@Composable
actual fun EditorPredictiveBackHandler(enabled: Boolean, onBack: suspend (progress: Flow<Float>) -> Unit) = Unit

// A desktop window has no system bars to hide.
@Composable
actual fun SystemBarsHidden(hidden: Boolean) = Unit

@Composable
actual fun rememberTextCopier(): (label: String, text: String) -> Unit =
    { _, text -> Toolkit.getDefaultToolkit().systemClipboard.setContents(StringSelection(text), null) }

private val timeFormat = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)

actual fun formatTime(millis: Long): String = synchronized(timeFormat) { timeFormat.format(Date(millis)) }

@Composable
actual fun appVersion(): String = PlatformUri::class.java.`package`?.implementationVersion ?: "dev"

actual fun Modifier.excludeSystemGestures(): Modifier = this

actual val openByDefaultHelp: List<StringResource>
    get() = listOf(Res.string.open_by_default_linux_choose, Res.string.open_by_default_linux_always)
