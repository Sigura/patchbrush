package com.patchbrush.editor

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import org.jetbrains.compose.resources.StringResource
import kotlinx.coroutines.flow.Flow
import java.awt.Toolkit
import java.awt.datatransfer.StringSelection
import java.text.DateFormat
import java.util.Date

// The desktop has no back: Esc goes through the shortcuts.
@Composable
actual fun EditorBackHandler(enabled: Boolean, onBack: () -> Unit) = Unit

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
