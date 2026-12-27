package com.example.arkmobile.ai.resource

import android.content.BroadcastReceiver
import android.content.ComponentCallbacks2
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.content.ContextCompat
import com.example.arkmobile.SettingsManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Small concurrency gate whose effective limit can change between callers.
 * Limit 1 runs one job exclusively; limit 2 allows two jobs. Waiters are
 * served in order, and a waiting single-slot request is never bypassed by
 * later two-slot requests, so shrinking the limit cannot deadlock.
 */
internal class AdaptiveWorkGate {
    private data class Waiter(val limit: Int, val ready: CompletableDeferred<Unit>)

    private val lock = Mutex()
    private var active = 0
    private var exclusiveActive = false
    private val waiters = ArrayDeque<Waiter>()

    suspend fun <T> withLimit(limit: Int, block: suspend () -> T): T {
        val wanted = limit.coerceIn(1, MAX_CONCURRENCY)
        val waiter = lock.withLock {
            if (canStart(wanted)) {
                start(wanted)
                null
            } else {
                Waiter(wanted, CompletableDeferred()).also { waiters.addLast(it) }
            }
        }
        var acquired = waiter == null
        try {
            if (waiter != null) {
                try {
                    waiter.ready.await()
                    acquired = true
                } catch (cancelled: CancellationException) {
                    val removed = lock.withLock { waiters.remove(waiter) }
                    // If a wake-up already granted this waiter its slot before
                    // cancellation was observed, release that slot below.
                    acquired = !removed
                    throw cancelled
                }
            }
            return block()
        } finally {
            if (acquired) {
                lock.withLock {
                    active -= 1
                    if (active == 0) exclusiveActive = false
                    wakeLocked()
                }
            }
        }
    }

    private fun canStart(wanted: Int): Boolean {
        if (exclusiveActive) return false
        return if (wanted == 1) active == 0 else active < MAX_CONCURRENCY
    }

    private fun start(wanted: Int) {
        active += 1
        if (wanted == 1) exclusiveActive = true
    }

    private fun wakeLocked() {
        while (waiters.isNotEmpty()) {
            val next = waiters.first()
            if (!canStart(next.limit)) return
            waiters.removeFirst()
            start(next.limit)
            next.ready.complete(Unit)
        }
    }

    private companion object {
        const val MAX_CONCURRENCY = 2
    }
}

/**
 * Single shared resource governor for the app.
 *
 * - Reads Power Options from [SettingsManager] and device state through
 *   [DeviceCapabilityDetector].
 * - Registers Android's thermal status listener (API 29+) and battery/charging
 *   broadcasts. There is no polling timer.
 * - Respects low-memory callbacks (ComponentCallbacks2) for a short window.
 * - Tracks foreground AI activity and generation so background indexing
 *   yields to the assistant without unloading the active model.
 */
object PowerResourceManager {

    private const val TRIM_MEMORY_HOLD_MS = 60_000L
    private const val THERMAL_RESUME_COOLDOWN_MS = 60_000L

    private val foregroundAiActive = AtomicBoolean(false)
    private val aiGenerating = AtomicBoolean(false)
    private val registered = AtomicBoolean(false)

    @Volatile
    private var thermalStatusCache: Int = -1

    @Volatile
    private var thermalResumeUntilMs: Long = 0L

    @Volatile
    private var trimMemoryUntilMs: Long = 0L

    private val adaptiveLock = Any()
    private var lastAdaptiveProfile: PowerProfile? = null

    private val listeners = CopyOnWriteArraySet<() -> Unit>()
    private val resumeListeners = CopyOnWriteArraySet<() -> Unit>()
    private val notifyPending = AtomicBoolean(false)
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var lastNudgeElapsedMs: Long = 0L

    private val extractionGate = AdaptiveWorkGate()
    private val importGate = AdaptiveWorkGate()
    private val backgroundGate = AdaptiveWorkGate()

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            // Level changes only refresh a visible screen. Plug-in, battery
            // okay, and power-save changes can resume work that was waiting.
            notifyKnownListeners()
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED,
                Intent.ACTION_BATTERY_OKAY,
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED,
                -> nudgeBackgroundWork()
            }
        }
    }

    private val trimCallbacks = object : ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) {
            val pressure = when (level) {
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW,
                ComponentCallbacks2.TRIM_MEMORY_RUNNING_CRITICAL,
                ComponentCallbacks2.TRIM_MEMORY_BACKGROUND,
                ComponentCallbacks2.TRIM_MEMORY_MODERATE,
                ComponentCallbacks2.TRIM_MEMORY_COMPLETE,
                -> true
                else -> false
            }
            if (!pressure) return
            val until = SystemClock.elapsedRealtime() + TRIM_MEMORY_HOLD_MS
            if (until > trimMemoryUntilMs) trimMemoryUntilMs = until
            notifyKnownListeners()
        }

        override fun onLowMemory() {
            val until = SystemClock.elapsedRealtime() + TRIM_MEMORY_HOLD_MS
            if (until > trimMemoryUntilMs) trimMemoryUntilMs = until
            notifyKnownListeners()
        }

        override fun onConfigurationChanged(newConfig: Configuration) = Unit
    }

    /**
     * Registers system listeners once. Called from Application.onCreate and
     * lazily from any decision as a safety net.
     */
    fun ensureRegistered(context: Context) {
        val app = context.applicationContext
        appContext = app
        if (!registered.compareAndSet(false, true)) return
        runCatching {
            val powerManager = app.getSystemService(PowerManager::class.java)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && powerManager != null) {
                runCatching { thermalStatusCache = powerManager.currentThermalStatus }
                runCatching {
                    val mainExecutor = Executor { command -> mainHandler.post(command) }
                    powerManager.addThermalStatusListener(mainExecutor) { status ->
                        val previous = thermalStatusCache
                        if (status >= THERMAL_PAUSE_LEVEL) {
                            thermalResumeUntilMs = SystemClock.elapsedRealtime() +
                                THERMAL_RESUME_COOLDOWN_MS
                        } else if (previous >= THERMAL_PAUSE_LEVEL) {
                            // Cooling down: stay at reduced batches for a
                            // short cooldown instead of jumping to full speed.
                            thermalResumeUntilMs = SystemClock.elapsedRealtime() +
                                THERMAL_RESUME_COOLDOWN_MS
                        }
                        thermalStatusCache = status
                        notifyKnownListeners()
                        if (status < THERMAL_PAUSE_LEVEL) nudgeBackgroundWork()
                    }
                }
            }
        }
        runCatching {
            val filter = IntentFilter().apply {
                addAction(Intent.ACTION_BATTERY_CHANGED)
                addAction(Intent.ACTION_POWER_CONNECTED)
                addAction(Intent.ACTION_POWER_DISCONNECTED)
                addAction(Intent.ACTION_BATTERY_LOW)
                addAction(Intent.ACTION_BATTERY_OKAY)
                addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            }
            // These are protected system broadcasts. A non-exported receiver
            // still gets them and does not accept the same actions from apps.
            ContextCompat.registerReceiver(
                app,
                batteryReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        runCatching { app.registerComponentCallbacks(trimCallbacks) }
    }

    fun snapshot(context: Context): ResourceSnapshot {
        val app = context.applicationContext
        ensureRegistered(app)
        val base = DeviceCapabilityDetector.snapshot(app)
        val cached = thermalStatusCache
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && cached >= 0) {
            base.copy(thermalStatus = cached)
        } else {
            base
        }
    }

    fun decision(context: Context): PowerDecision {
        val app = context.applicationContext
        ensureRegistered(app)
        val settings = SettingsManager(app).powerSettings()
        val snapshot = snapshot(app)
        val now = SystemClock.elapsedRealtime()
        val trimLowMemory = now < trimMemoryUntilMs
        val foreground = foregroundAiActive.get() || aiGenerating.get()
        val coolingDown = snapshot.thermalStatus < THERMAL_PAUSE_LEVEL &&
            now < thermalResumeUntilMs
        synchronized(adaptiveLock) {
            val previous = if (settings.profile == PowerProfile.ADAPTIVE) {
                lastAdaptiveProfile
            } else {
                null
            }
            val decision = PowerPolicy.decide(
                settings = settings,
                snapshot = snapshot,
                foregroundAiActive = foreground,
                trimLowMemory = trimLowMemory,
                lastAdaptiveProfile = previous,
                gradualResume = coolingDown,
            )
            if (settings.profile == PowerProfile.ADAPTIVE) {
                lastAdaptiveProfile = decision.effectiveProfile
            } else {
                lastAdaptiveProfile = null
            }
            return decision
        }
    }

    fun isThermalStatusSupported(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            context.applicationContext.getSystemService(PowerManager::class.java) != null

    /** True during the short window after a low-memory trim callback. */
    fun isUnderMemoryTrim(): Boolean = SystemClock.elapsedRealtime() < trimMemoryUntilMs

    /** True while ARK Chat (or Identify chat) is the visible screen. */
    fun setForegroundAiActive(active: Boolean) {
        if (foregroundAiActive.getAndSet(active) != active) {
            notifyChanged()
            if (!active) nudgeBackgroundWork()
        }
    }

    /** True while the local model is generating a response. */
    fun setAiGenerating(active: Boolean) {
        if (aiGenerating.getAndSet(active) != active) {
            notifyChanged()
            if (!active) nudgeBackgroundWork()
        }
    }

    fun isAiGenerating(): Boolean = aiGenerating.get()

    /** Call after saving Power Options so retries and UI re-evaluate. */
    fun onPowerSettingsChanged() {
        synchronized(adaptiveLock) { lastAdaptiveProfile = null }
        notifyChanged()
        nudgeBackgroundWork(force = true)
    }

    /**
     * Called when background work may run again after a charge, a cooler
     * device, or the user leaving AI Chat. Listeners enqueue the existing
     * maintenance jobs; this object does not poll.
     */
    fun addResumeListener(listener: () -> Unit) {
        resumeListeners.add(listener)
    }

    fun removeResumeListener(listener: () -> Unit) {
        resumeListeners.remove(listener)
    }

    /** Manual invalidation for tests or callers that changed device state. */
    fun notifyStateChanged() = notifyChanged()

    fun addListener(listener: () -> Unit) {
        listeners.add(listener)
    }

    fun removeListener(listener: () -> Unit) {
        listeners.remove(listener)
    }

    /**
     * Shared gate for background extraction/indexing. The policy currently
     * keeps index writes single-writer, so this is one slot.
     */
    suspend fun <T> withBackgroundSlot(context: Context, block: suspend () -> T): T {
        val limit = decision(context).backgroundConcurrency
        return backgroundGate.withLimit(limit) { block() }
    }

    /** Document extraction / OCR slot sized by the shared memory policy. */
    suspend fun <T> withExtractionSlot(context: Context, block: suspend () -> T): T {
        val limit = decision(context).extractionConcurrency
        return extractionGate.withLimit(limit) { block() }
    }

    /** User-started import batch slot sized by the shared memory policy. */
    suspend fun <T> withImportSlot(context: Context, block: suspend () -> T): T {
        val limit = decision(context).importConcurrency
        return importGate.withLimit(limit) { block() }
    }

    private fun notifyKnownListeners() {
        if (listeners.isEmpty()) return
        notifyChanged()
    }

    private fun nudgeBackgroundWork(force: Boolean = false) {
        if (resumeListeners.isEmpty()) return
        val now = SystemClock.elapsedRealtime()
        if (!force && now - lastNudgeElapsedMs < NUDGE_GAP_MS) return
        val app = appContext ?: return
        if (!decision(app).backgroundIndexingAllowed) return
        lastNudgeElapsedMs = now
        mainHandler.post {
            for (listener in resumeListeners) {
                runCatching { listener() }
            }
        }
    }

    private fun notifyChanged() {
        if (listeners.isEmpty()) return
        if (!notifyPending.compareAndSet(false, true)) return
        mainHandler.post {
            notifyPending.set(false)
            for (listener in listeners) {
                runCatching { listener() }
            }
        }
    }

    private const val THERMAL_PAUSE_LEVEL = 2
    private const val NUDGE_GAP_MS = 30_000L
}
