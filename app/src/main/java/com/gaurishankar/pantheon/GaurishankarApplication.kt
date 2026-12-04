package com.gaurishankar.pantheon

import android.app.Application

/** Intentionally lightweight: crash diagnostics only. Gecko and Shield start from BrowserActivity. */
class GaurishankarApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashRecorder.install(this)
    }
}
