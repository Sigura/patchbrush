package com.patchbrush.editor

import android.net.Uri
import android.os.Bundle
import androidx.compose.ui.unit.IntSize
import androidx.lifecycle.SavedStateHandle
import core.view.ViewTransform
import kotlinx.coroutines.flow.StateFlow

/** Keeps the window's image, tool and view in Android's saved instance state. */
class SavedWindow(private val saved: SavedStateHandle) : WindowMemory {
    override val opened: StateFlow<Uri?> = saved.getStateFlow(KEY_URI, null)

    override fun setOpened(uri: Uri?) {
        saved[KEY_URI] = uri
    }

    override var tool: String?
        get() = saved[KEY_TOOL]
        set(value) {
            saved[KEY_TOOL] = value
        }

    override fun sender(of: Uri): String? = saved[KEY_SENDER + of]

    override fun setSender(of: Uri, sender: String?) {
        saved[KEY_SENDER + of] = sender
    }

    override val keptView: ViewState? get() = saved.get<Bundle>(KEY_VIEW)?.toViewState()

    override fun keepView(view: () -> ViewState) = saved.setSavedStateProvider(KEY_VIEW) { view().toBundle() }

    private companion object {
        const val KEY_TOOL = "tool"
        const val KEY_URI = "uri"
        const val KEY_SENDER = "sender "
        const val KEY_VIEW = "view"
    }
}

private fun ViewState.toBundle() = Bundle().apply {
    putBoolean("fitted", fitted)
    putDouble("scale", view.scale)
    putDouble("tx", view.tx)
    putDouble("ty", view.ty)
    putInt("w", size.width)
    putInt("h", size.height)
}

private fun Bundle.toViewState() = ViewState(
    getBoolean("fitted"), ViewTransform(getDouble("scale"), getDouble("tx"), getDouble("ty")), IntSize(getInt("w"), getInt("h")),
)
