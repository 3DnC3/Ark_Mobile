package com.example.arkmobile

import android.app.Application
import android.content.pm.ApplicationInfo
import com.example.arkmobile.diagnose.SurvivalDiagnosticsStore
import com.example.arkmobile.library.work.LibraryMaintenanceWorker
import com.example.arkmobile.synthesize.LlamaPassageSynthesizer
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
        // The chat model loads when AI Chat opens. The manual answer model
        // loads only from its button. Library reconciliation is scheduled
        // here so it is not tied to an activity.
        LlamaPassageSynthesizer.register(this)
        SurvivalDiagnosticsStore.noteProcess(this)
        LibraryMaintenanceWorker.enqueue(this)
    }
}
