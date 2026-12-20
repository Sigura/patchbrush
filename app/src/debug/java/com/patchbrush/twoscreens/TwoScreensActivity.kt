package com.patchbrush.twoscreens

import android.app.Presentation
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.util.Log
import android.view.Display
import android.view.WindowManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCompositionContext
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.findViewTreeLifecycleOwner
import androidx.lifecycle.findViewTreeViewModelStoreOwner
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.savedstate.findViewTreeSavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.patchbrush.MainActivity
import com.patchbrush.editor.CanvasWindow

private const val TAG = "TwoScreens"

/** The editor with its canvas on an external display while one is connected. See docs/SPIKE_TWO_SCREENS.md. */
class TwoScreensActivity : MainActivity() {
    private val displays by lazy { getSystemService(DisplayManager::class.java) }
    private var target by mutableStateOf<Display?>(null)

    override val canvasWindow: CanvasWindow?
        get() = target?.let { display -> { canvas -> CanvasPresentation(display, onGone = { if (target === display) target = null }, canvas) } }

    private val listener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = findDisplay()
        override fun onDisplayRemoved(displayId: Int) = findDisplay()
        override fun onDisplayChanged(displayId: Int) = findDisplay()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        for (d in displays.displays) Log.i(TAG, "Display ${d.displayId} \"${d.name}\", presentation: ${d.flags and Display.FLAG_PRESENTATION != 0}")
    }

    override fun onStart() {
        super.onStart()
        displays.registerDisplayListener(listener, null)
        findDisplay()
    }

    override fun onStop() {
        displays.unregisterDisplayListener(listener)
        super.onStop()
    }

    /** The activity can be moved to the other display. */
    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        findDisplay()
    }

    private fun findDisplay() {
        val own = ContextCompat.getDisplayOrDefault(this).displayId
        val found = displays.getDisplays(DisplayManager.DISPLAY_CATEGORY_PRESENTATION).firstOrNull { it.displayId != own }
        if (found?.displayId == target?.displayId) return
        Log.i(TAG, "Tools on display $own, canvas on ${found?.displayId ?: own}")
        target = found
    }
}

@Composable
private fun CanvasPresentation(display: Display, onGone: () -> Unit, canvas: @Composable () -> Unit) {
    val view = LocalView.current
    val parent = rememberCompositionContext()
    val content by rememberUpdatedState(canvas)
    val gone by rememberUpdatedState(onGone)
    // Runs on the lifecycle event itself: a stopped activity does not recompose, so the window would stay on the display.
    LifecycleStartEffect(display.displayId) {
        val presentation = Presentation(view.context, display)
        // Back on the display would close it; the system can still cancel it.
        presentation.setCancelable(false)
        presentation.window!!.decorView.apply {
            setViewTreeLifecycleOwner(view.findViewTreeLifecycleOwner())
            setViewTreeViewModelStoreOwner(view.findViewTreeViewModelStoreOwner())
            setViewTreeSavedStateRegistryOwner(view.findViewTreeSavedStateRegistryOwner())
        }
        presentation.setContentView(
            ComposeView(presentation.context).apply {
                setParentCompositionContext(parent)
                setContent { content() }
            },
        )
        presentation.setOnDismissListener {
            Log.i(TAG, "The system closed the presentation")
            gone()
        }
        try {
            presentation.show()
        } catch (e: WindowManager.InvalidDisplayException) {
            Log.w(TAG, "Display ${display.displayId} refused the presentation", e)
            gone()
        }
        onStopOrDispose {
            presentation.setOnDismissListener(null)
            presentation.dismiss()
        }
    }
}
