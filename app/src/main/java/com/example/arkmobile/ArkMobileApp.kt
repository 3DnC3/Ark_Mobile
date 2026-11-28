package com.example.arkmobile

import android.app.Application
import org.meshtastic.sdk.storage.sqldelight.AndroidContextHolder

class ArkMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AndroidContextHolder.context = applicationContext
    }
}
