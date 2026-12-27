package com.patchbrush.editor

import org.junit.Assert.assertEquals
import org.junit.Test

class ShortcutTableTest {
    @Test
    fun keysAreNamedAsOnAndroid() {
        assertEquals("Ctrl+Z", Shortcut.UNDO.keys)
        assertEquals("Ctrl+Shift+Z, Ctrl+Y", Shortcut.REDO.keys)
        assertEquals("B", Shortcut.of(Tool.BRUSH).keys)
        assertEquals("Ctrl+0", Shortcut.FIT.keys)
        assertEquals("Ctrl++", Shortcut.ZOOM_IN.keys)
        assertEquals("?", Shortcut.HELP.keys)
    }
}
