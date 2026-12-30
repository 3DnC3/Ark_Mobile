package com.example.arkmobile.fieldtools.timer

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import kotlinx.coroutines.delay

class TimerActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setToolContent {
            FieldToolScaffold("Timer & Stopwatch", onBack = { finish() }) { padding ->
                TimerScreen(Modifier.padding(padding))
            }
        }
    }
}

@Composable
private fun TimerScreen(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val store = remember { TimerStore(context.applicationContext) }
    var page by remember { mutableIntStateOf(0) }
    var timers by remember { mutableStateOf(store.loadTimers()) }
    var stopwatch by remember { mutableStateOf(store.loadStopwatch()) }
    var wall by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var elapsed by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    val running = timers.any { it.running } || stopwatch.running

    DisposableEffect(running) {
        val window = (context as android.app.Activity).window
        if (running) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        while (true) {
            wall = System.currentTimeMillis()
            elapsed = SystemClock.elapsedRealtime()
            val due = timers.filter { it.running && it.remaining(wall, elapsed) == 0L }
            if (due.isNotEmpty()) {
                due.forEach { TimerAlerts.complete(context, it.id, it.endsAtWall) }
                timers = store.loadTimers()
            }
            delay(100)
        }
    }

    fun saveTimers(next: List<Countdown>) {
        timers = next
        store.saveTimers(next)
    }

    fun saveWatch(next: Stopwatch) {
        stopwatch = next
        store.saveStopwatch(next)
    }

    Column(modifier.fillMaxSize().padding(16.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = page == 0, onClick = { page = 0 }, label = { Text("Timer") })
            FilterChip(selected = page == 1, onClick = { page = 1 }, label = { Text("Stopwatch") })
        }
        Text(
            "Time is counted from the clock, not from a background loop. A notification sounds when a timer finishes if notifications are allowed. Silent mode and Do Not Disturb still apply. Changing the system clock can shift the alarm.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(vertical = 8.dp),
        )
        if (page == 0) {
            TimerPage(timers, wall, elapsed, ::saveTimers)
        } else {
            StopwatchPage(stopwatch, elapsed, ::saveWatch)
        }
    }
}

@Composable
private fun TimerPage(
    timers: List<Countdown>,
    wall: Long,
    elapsed: Long,
    onChange: (List<Countdown>) -> Unit,
) {
    val context = LocalContext.current
    var name by remember { mutableStateOf("") }
    var hours by remember { mutableStateOf("0") }
    var minutes by remember { mutableStateOf("5") }
    var seconds by remember { mutableStateOf("0") }
    var error by remember { mutableStateOf<String?>(null) }
    var pendingStart by remember { mutableStateOf<Countdown?>(null) }
    val latest = rememberUpdatedState(timers)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        val start = pendingStart
        pendingStart = null
        if (start != null) {
            onChange(latest.value + start)
            TimerAlerts.schedule(context, start)
        }
    }

    fun arm(timer: Countdown) {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingStart = timer
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            onChange(timers + timer)
            TimerAlerts.schedule(context, timer)
        }
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it.take(40) },
                label = { Text("Name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 8.dp)) {
                TimeField("Hours", hours, { hours = it }, Modifier.weight(1f))
                TimeField("Minutes", minutes, { minutes = it }, Modifier.weight(1f))
                TimeField("Seconds", seconds, { seconds = it }, Modifier.weight(1f))
            }
            error?.let {
                Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(top = 4.dp))
            }
            TextButton(onClick = {
                val duration = ((hours.toLongOrNull() ?: -1L) * 3_600 + (minutes.toLongOrNull() ?: -1L) * 60 +
                    (seconds.toLongOrNull() ?: -1L)) * 1000
                if (duration <= 0L) {
                    error = "Enter a time longer than zero."
                } else if (duration > 48L * 3_600_000) {
                    error = "Keep a timer under 48 hours."
                } else {
                    error = null
                    arm(
                        startCountdown(
                            id = System.currentTimeMillis(),
                            name = name,
                            durationMs = duration,
                            wallNow = System.currentTimeMillis(),
                            elapsedNow = SystemClock.elapsedRealtime(),
                        ),
                    )
                }
            }) { Text("Start timer") }
        }
        if (timers.isEmpty()) {
            item {
                Text(
                    "No timers yet. Each one keeps its own name and keeps counting after you leave this screen.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        items(timers, key = { it.id }) { timer ->
            TimerCard(timer, wall, elapsed, onPause = {
                TimerAlerts.cancel(context, timer.id)
                onChange(timers.map { if (it.id == timer.id) it.pause(System.currentTimeMillis(), SystemClock.elapsedRealtime()) else it })
            }, onResume = {
                val next = timer.resume(System.currentTimeMillis(), SystemClock.elapsedRealtime())
                onChange(timers.map { if (it.id == timer.id) next else it })
                if (next.running) TimerAlerts.schedule(context, next)
            }, onReset = {
                TimerAlerts.cancel(context, timer.id)
                onChange(timers.map { if (it.id == timer.id) it.reset() else it })
            }, onDelete = {
                TimerAlerts.cancel(context, timer.id)
                onChange(timers.filter { it.id != timer.id })
            })
        }
    }
}

@Composable
private fun TimerCard(
    timer: Countdown,
    wall: Long,
    elapsed: Long,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onReset: () -> Unit,
    onDelete: () -> Unit,
) {
    val left = timer.remaining(wall, elapsed)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(timer.name, style = MaterialTheme.typography.titleMedium)
            Text(
                if (left == 0L && !timer.running) "Finished" else formatClock(left),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                when {
                    timer.running -> "Running"
                    left == 0L -> "Done"
                    else -> "Paused"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row {
                if (timer.running) TextButton(onClick = onPause) { Text("Pause") }
                else if (left > 0L) TextButton(onClick = onResume) { Text("Resume") }
                TextButton(onClick = onReset) { Text("Reset") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}

@Composable
private fun StopwatchPage(stopwatch: Stopwatch, elapsedNow: Long, onChange: (Stopwatch) -> Unit) {
    Column {
        Text(
            formatStopwatch(stopwatch.elapsed(elapsedNow)),
            style = MaterialTheme.typography.displaySmall,
            fontWeight = FontWeight.SemiBold,
        )
        Row {
            TextButton(onClick = {
                val now = SystemClock.elapsedRealtime()
                onChange(if (stopwatch.running) stopwatch.stop(now) else stopwatch.start(now))
            }) { Text(if (stopwatch.running) "Stop" else "Start") }
            TextButton(
                onClick = { onChange(stopwatch.lap(SystemClock.elapsedRealtime())) },
                enabled = stopwatch.running || stopwatch.accumulatedMs > 0L,
            ) { Text("Lap") }
            TextButton(onClick = { onChange(stopwatch.reset()) }) { Text("Reset") }
        }
        if (stopwatch.laps.isEmpty()) {
            Text("Laps appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            val marks = listOf(0L) + stopwatch.laps
            stopwatch.laps.reversed().forEachIndexed { reverseIndex, total ->
                val index = stopwatch.laps.lastIndex - reverseIndex
                val split = total - marks[index]
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Lap ${index + 1}", Modifier.weight(1f))
                    Text(formatStopwatch(split), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(formatStopwatch(total), Modifier.padding(start = 16.dp), fontWeight = FontWeight.SemiBold)
                }
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun TimeField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { next -> if (next.length <= 4 && next.all { it.isDigit() }) onChange(next) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
