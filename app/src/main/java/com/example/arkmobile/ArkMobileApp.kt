package com.example.arkmobile

import android.app.Application
import android.content.pm.ApplicationInfo
import dagger.hilt.android.HiltAndroidApp
import org.meshtastic.sdk.storage.sqldelight.AndroidContextHolder
import timber.log.Timber

@HiltAndroidApp
class ArkMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidContextHolder.context = applicationContext
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Timber.plant(Timber.DebugTree())
        }
        // The last chat model the user selected starts loading with the process,
        // on the LiteRT thread, so AI Chat does not wait for the first open.
        LocalAiManager.shared(this).start()
    }
}
