package com.patchbrush.removearea

import com.patchbrush.MainActivity

/** The app with "Remove area" among the actions of TV mode. See docs/SPIKE_REMOVE_AREA.md. */
class RemoveAreaActivity : MainActivity() {
    override val removesAreas get() = true
}
