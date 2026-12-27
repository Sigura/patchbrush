package com.patchbrush.editor

import android.util.Log
import java.io.File
import java.io.IOException

class FileLog(private val file: File) : LogFile {
    override fun readLines(): List<String> = try {
        if (file.exists()) file.readLines() else emptyList()
    } catch (e: IOException) {
        Log.w("Patchbrush", "The error log could not be read", e)
        emptyList()
    }

    override fun writeText(text: String) {
        try {
            file.writeText(text)
        } catch (e: IOException) {
            Log.w("Patchbrush", "The error log could not be saved", e)
        }
    }
}
