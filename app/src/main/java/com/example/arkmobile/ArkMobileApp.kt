package com.example.arkmobile

import android.app.Application
import android.content.pm.ApplicationInfo
import com.example.arkmobile.ai.resource.PowerResourceManager
import com.example.arkmobile.bible.BibleDatabaseWorker
import com.example.arkmobile.diagnose.SurvivalDiagnosticsStore
import com.example.arkmobile.library.work.LibraryMaintenanceWorker
import com.example.arkmobile.library.work.RepositoryPackWorker
import com.example.arkmobile.synthesize.LlamaPassageSynthesizer
import dagger.hilt.android.HiltAndroidApp
import org.meshtastic.sdk.storage.sqldelight.AndroidContextHolder
import timber.log.Timber

@HiltAndroidApp
class ArkMobileApp : Application() {
    override fun onCreate() {
        super.onCreate()
        runCatching { DisplayController.applyNightMode(this) }
        AndroidContextHolder.context = applicationContext
        if ((applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0) {
            Timber.plant(Timber.DebugTree())
        }
        // The chat model loads when AI Chat opens. The manual answer model
        // loads only from its button. Library reconciliation is scheduled
        // here so it is not tied to an activity.
        LlamaPassageSynthesizer.register(this)
        PowerResourceManager.ensureRegistered(this)
        PowerResourceManager.addResumeListener {
            runCatching { LibraryMaintenanceWorker.enqueue(this) }
            runCatching { RepositoryPackWorker.enqueue(this) }
        }
        SurvivalDiagnosticsStore.noteProcess(this)
        // WorkManager's first database open can take long enough to freeze
        // the first frame, and on a fresh install that becomes an "app isn't
        // responding" dialog. Schedule the workers after onCreate returns.
        android.os.Handler(mainLooper).post {
            Thread({
                runCatching { BibleDatabaseWorker.enqueue(this@ArkMobileApp) }
                runCatching { LibraryMaintenanceWorker.enqueue(this@ArkMobileApp) }
                runCatching { RepositoryPackWorker.enqueue(this@ArkMobileApp) }
            }, "ark-startup").start()
        }
    }
}
