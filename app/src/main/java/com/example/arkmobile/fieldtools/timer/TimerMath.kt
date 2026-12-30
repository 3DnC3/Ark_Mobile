package com.example.arkmobile.fieldtools.timer

import java.util.Locale
import kotlin.math.abs

/**
 * Countdown anchored to wall-clock and elapsedRealtime.
 * Elapsed time stays correct across process death. After a reboot the
 * elapsed anchor is no longer valid and the wall-clock deadline is used.
 */
data class Countdown(
    val id: Long,
    val name: String,
    val durationMs: Long,
    val running: Boolean,
    val endsAtWall: Long,
    val endsAtElapsed: Long,
    val startElapsed: Long,
    val remainingMs: Long,
) {
    fun remaining(wallNow: Long, elapsedNow: Long): Long {
        if (!running) return remainingMs.coerceAtLeast(0)
        val elapsedValid = startElapsed in 1..elapsedNow && endsAtElapsed >= startElapsed
        val left = if (elapsedValid) endsAtElapsed - elapsedNow else endsAtWall - wallNow
        return left.coerceAtLeast(0)
    }

    fun pause(wallNow: Long, elapsedNow: Long): Countdown = copy(
        running = false,
        remainingMs = remaining(wallNow, elapsedNow),
        endsAtWall = 0,
        endsAtElapsed = 0,
        startElapsed = 0,
    )

    fun resume(wallNow: Long, elapsedNow: Long): Countdown {
        val left = remaining(wallNow, elapsedNow)
        if (left <= 0L) return copy(running = false, remainingMs = 0)
        return copy(
            running = true,
            remainingMs = left,
            endsAtWall = wallNow + left,
            endsAtElapsed = elapsedNow + left,
            startElapsed = elapsedNow,
        )
    }

    fun reset(): Countdown = copy(
        running = false,
        remainingMs = durationMs,
        endsAtWall = 0,
        endsAtElapsed = 0,
        startElapsed = 0,
    )

    fun finished(): Countdown = copy(
        running = false,
        remainingMs = 0,
        endsAtWall = 0,
        endsAtElapsed = 0,
        startElapsed = 0,
    )
}

fun startCountdown(
    id: Long,
    name: String,
    durationMs: Long,
    wallNow: Long,
    elapsedNow: Long,
): Countdown {
    val safeName = name.trim().ifBlank { "Timer" }.replace("|", " ").replace("\n", " ").take(40)
    return Countdown(
        id = id,
        name = safeName,
        durationMs = durationMs,
        running = true,
        endsAtWall = wallNow + durationMs,
        endsAtElapsed = elapsedNow + durationMs,
        startElapsed = elapsedNow,
        remainingMs = durationMs,
    )
}

data class Stopwatch(
    val running: Boolean = false,
    val segmentStartedAt: Long = 0,
    val accumulatedMs: Long = 0,
    val laps: List<Long> = emptyList(),
) {
    fun elapsed(now: Long): Long {
        if (!running) return accumulatedMs.coerceAtLeast(0)
        if (now < segmentStartedAt) return accumulatedMs.coerceAtLeast(0)
        return accumulatedMs + (now - segmentStartedAt)
    }

    fun start(now: Long): Stopwatch =
        if (running) this else copy(running = true, segmentStartedAt = now)

    fun stop(now: Long): Stopwatch =
        if (!running) this else copy(running = false, accumulatedMs = elapsed(now))

    fun lap(now: Long): Stopwatch {
        if (!running && accumulatedMs == 0L) return this
        return copy(laps = laps + elapsed(now))
    }

    fun reset(): Stopwatch = Stopwatch()
}

fun formatClock(ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    val h = safe / 3_600_000
    val m = (safe / 60_000) % 60
    val s = (safe / 1000) % 60
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s)
    else String.format(Locale.US, "%d:%02d", m, s)
}

fun formatStopwatch(ms: Long): String {
    val safe = ms.coerceAtLeast(0)
    val h = safe / 3_600_000
    val m = (safe / 60_000) % 60
    val s = (safe / 1000) % 60
    val cs = (safe % 1000) / 10
    return if (h > 0) String.format(Locale.US, "%d:%02d:%02d.%02d", h, m, s, cs)
    else String.format(Locale.US, "%02d:%02d.%02d", m, s, cs)
}

fun encodeCountdown(c: Countdown): String = listOf(
    c.id,
    c.name.replace("|", " "),
    c.durationMs,
    if (c.running) 1 else 0,
    c.endsAtWall,
    c.endsAtElapsed,
    c.startElapsed,
    c.remainingMs,
).joinToString("|")

fun decodeCountdown(line: String): Countdown? {
    val p = line.split("|")
    if (p.size != 8) return null
    return Countdown(
        id = p[0].toLongOrNull() ?: return null,
        name = p[1].ifBlank { "Timer" },
        durationMs = p[2].toLongOrNull() ?: return null,
        running = p[3] == "1",
        endsAtWall = p[4].toLongOrNull() ?: return null,
        endsAtElapsed = p[5].toLongOrNull() ?: return null,
        startElapsed = p[6].toLongOrNull() ?: return null,
        remainingMs = p[7].toLongOrNull() ?: return null,
    )
}

fun encodeStopwatch(s: Stopwatch): String = listOf(
    if (s.running) 1 else 0,
    s.segmentStartedAt,
    s.accumulatedMs,
    s.laps.joinToString(","),
).joinToString("|")

fun decodeStopwatch(line: String): Stopwatch? {
    val p = line.split("|", limit = 4)
    if (p.size != 4) return null
    val laps = if (p[3].isBlank()) emptyList() else p[3].split(",").map { it.toLongOrNull() ?: return null }
    return Stopwatch(
        running = p[0] == "1",
        segmentStartedAt = p[1].toLongOrNull() ?: return null,
        accumulatedMs = p[2].toLongOrNull() ?: return null,
        laps = laps,
    )
}

fun sameDeadline(saved: Long, alarm: Long): Boolean = abs(saved - alarm) <= 5_000L
