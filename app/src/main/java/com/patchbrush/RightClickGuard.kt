package com.patchbrush

import android.os.Handler
import android.os.Looper
import androidx.activity.OnBackPressedCallback
import androidx.activity.OnBackPressedDispatcher

const val RIGHT_CLICK_BACK_MS = 500L

/**
 * DeX can turn a right-click that nothing consumed into Back, which would leave the editor. A Back
 * this soon after a right-click is dropped. From Android 13 on Back may arrive only through the
 * dispatcher, without a key event, so the guard is a callback there; Back keys end up there too.
 */
class RightClickGuard(private val dispatcher: OnBackPressedDispatcher) {
    private val handler = Handler(Looper.getMainLooper())
    private val drop = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() = Unit
    }
    private val end = Runnable { drop.remove() }

    fun rightPressed() {
        handler.removeCallbacks(end)
        // The dispatcher asks the callback that was added last, so it has to be added again each time.
        drop.remove()
        dispatcher.addCallback(drop)
        handler.postDelayed(end, RIGHT_CLICK_BACK_MS)
    }
}
