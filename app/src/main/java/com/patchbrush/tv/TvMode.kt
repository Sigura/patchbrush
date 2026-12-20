package com.patchbrush.tv

import android.content.Context
import android.content.res.Configuration
import android.hardware.input.InputManager
import android.view.InputDevice
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext

private fun InputManager.hasMouse() = inputDeviceIds.any { id ->
    getInputDevice(id)?.let { !it.isVirtual && it.supportsSource(InputDevice.SOURCE_MOUSE) } == true
}

/** True on a TV that has neither a touchscreen nor a mouse. Follows a mouse that is connected or removed. */
@Composable
fun rememberTvMode(): Boolean {
    val configuration = LocalConfiguration.current
    val isTv = configuration.uiMode and Configuration.UI_MODE_TYPE_MASK == Configuration.UI_MODE_TYPE_TELEVISION &&
        configuration.touchscreen == Configuration.TOUCHSCREEN_NOTOUCH
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(Context.INPUT_SERVICE) as InputManager }
    var hasMouse by remember(manager) { mutableStateOf(manager.hasMouse()) }
    DisposableEffect(manager) {
        val listener = object : InputManager.InputDeviceListener {
            override fun onInputDeviceAdded(id: Int) = update()
            override fun onInputDeviceRemoved(id: Int) = update()
            override fun onInputDeviceChanged(id: Int) = update()
            private fun update() {
                hasMouse = manager.hasMouse()
            }
        }
        manager.registerInputDeviceListener(listener, null)
        onDispose { manager.unregisterInputDeviceListener(listener) }
    }
    return isTv && !hasMouse
}
