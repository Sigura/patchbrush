package com.patchbrush.editor

import android.view.KeyEvent as AndroidKeyEvent
import android.view.KeyboardShortcutGroup
import android.view.KeyboardShortcutInfo
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.nativeKeyCode
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString

fun Chord.info(label: String): KeyboardShortcutInfo {
    val modifiers = (if (ctrl) AndroidKeyEvent.META_CTRL_ON else 0) or (if (namesShift) AndroidKeyEvent.META_SHIFT_ON else 0)
    // The system names only some key codes, but shows every character.
    return if (name.length == 1) KeyboardShortcutInfo(label, name[0].lowercaseChar(), modifiers) else KeyboardShortcutInfo(label, key.nativeKeyCode, modifiers)
}

/** The table for the system's Keyboard Shortcuts Helper. */
fun shortcutGroups(newWindow: Boolean): List<KeyboardShortcutGroup> = Shortcut.available(newWindow).groupBy { it.group }.map { (group, shortcuts) ->
    KeyboardShortcutGroup(
        runBlocking { getString(group.label) },
        shortcuts.flatMap { s -> s.chords.map { it.info(runBlocking { getString(s.label) }) } },
    )
}

