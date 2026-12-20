package com.patchbrush.editor

import android.content.Context
import android.content.pm.PackageManager
import android.content.res.Configuration
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

/** Samsung DeX, Chromebooks and Android laptops. */
object Desktop {
    fun isDesktop(context: Context): Boolean =
        isDex(context.resources.configuration) || context.packageManager.hasSystemFeature(PackageManager.FEATURE_PC)

    /** Samsung's own fields, which other devices do not have. */
    private fun isDex(c: Configuration): Boolean = try {
        c.javaClass.getField("semDesktopModeEnabled").getInt(c) == c.javaClass.getField("SEM_DESKTOP_MODE_ENABLED").getInt(null)
    } catch (_: ReflectiveOperationException) {
        false
    }
}

/** Read again on each configuration change: DeX can be switched on and off while the app runs. */
@Composable
fun rememberIsDesktop(): Boolean {
    val context = LocalContext.current
    return remember(context, LocalConfiguration.current) { Desktop.isDesktop(context) }
}
