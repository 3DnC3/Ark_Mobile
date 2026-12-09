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
    }
}
