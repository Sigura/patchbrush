package com.patchbrush

import android.app.Application

class PatchbrushApp : Application() {
    override fun onCreate() {
        super.onCreate()
        if (!CrashHandler.isCrashProcess()) CrashHandler.install(this)
    }
}
