package com.example.arkmobile.identify.plant

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * OpenPlants download owned by the process. Leaving Identify does not
 * cancel it, and the activity is not required to stay on screen.
 */
object PlantModelTransfer {

    data class Ui(
        val running: Boolean = false,
        val percent: Int = 0,
        val written: Long = 0L,
        val total: Long = 0L,
        val error: String? = null,
        val finished: Boolean = false,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui.asStateFlow()
    private var job: Job? = null

    fun isRunning(): Boolean = job?.isActive == true

    fun start(context: Context) {
        if (job?.isActive == true) return
        val app = context.applicationContext
        if (PlantIdentificationManager(app).isInstalled()) {
            _ui.value = Ui(finished = true, percent = 100)
            return
        }
        _ui.value = Ui(running = true)
        job = scope.launch {
            val error = try {
                PlantIdentificationManager(app).install { progress ->
                    val percent = if (progress.total <= 0L) {
                        0
                    } else {
                        ((progress.written * 100L) / progress.total).toInt().coerceIn(0, 100)
                    }
                    _ui.value = Ui(
                        running = true,
                        percent = percent,
                        written = progress.written,
                        total = progress.total,
                    )
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                _ui.value = Ui(error = "cancelled")
                throw cancelled
            } catch (error: Throwable) {
                error.message ?: "The plant identifier could not be downloaded."
            }
            if (error == null) {
                _ui.value = Ui(finished = true, percent = 100)
            } else if (!error.contains("cancelled")) {
                _ui.value = Ui(error = error)
            }
        }
    }
}
