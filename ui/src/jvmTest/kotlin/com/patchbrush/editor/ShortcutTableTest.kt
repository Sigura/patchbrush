package com.patchbrush.editor

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShortcutTableTest {
    @Test
    fun keysAreNamedAsOnAndroid() {
        assertEquals("Ctrl+Z", Shortcut.UNDO.keys)
        assertEquals("Ctrl+Shift+Z, Ctrl+Y", Shortcut.REDO.keys)
        assertEquals("B", Shortcut.of(Tool.BRUSH).keys)
        assertEquals("Ctrl+0", Shortcut.FIT.keys)
        assertEquals("Ctrl++, +", Shortcut.ZOOM_IN.keys)
        assertEquals("Ctrl+O", Shortcut.OPEN.keys)
        assertEquals("F11", Shortcut.FULL_SCREEN.keys)
        assertEquals("?", Shortcut.HELP.keys)
    }

    @Test
    fun closeAndQuitAreListedOnlyWhereTheAppHasWindows() {
        assertFalse(Shortcut.QUIT in Shortcut.available(newWindow = true))
        assertFalse(Shortcut.CLOSE_WINDOW in Shortcut.available(newWindow = true))
        assertTrue(Shortcut.QUIT in Shortcut.available(newWindow = true, windows = true))
        assertTrue(Shortcut.CLOSE_WINDOW in Shortcut.available(newWindow = true, windows = true))
    }
}
