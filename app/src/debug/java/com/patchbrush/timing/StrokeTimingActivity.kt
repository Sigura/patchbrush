package com.patchbrush.timing

import android.os.Bundle
import android.view.Gravity
import android.widget.FrameLayout
import com.patchbrush.MainActivity

/** The app with the time from each pen event to the frame that shows it. A tap on the panel switches the layer off and on. */
class StrokeTimingActivity : MainActivity() {
    private lateinit var panel: StrokeTimingPanel

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        panel = StrokeTimingPanel(this)
        val density = resources.displayMetrics.density
        val place = FrameLayout.LayoutParams((300 * density).toInt(), (120 * density).toInt(), Gravity.TOP or Gravity.CENTER_HORIZONTAL)
        place.topMargin = (72 * density).toInt()
        addContentView(panel, place)
        model.canvas.timing = panel
    }

    override fun onDestroy() {
        if (model.canvas.timing === panel) model.canvas.timing = null
        panel.close()
        super.onDestroy()
    }
}
