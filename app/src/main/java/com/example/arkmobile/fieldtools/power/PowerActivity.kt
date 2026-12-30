package com.example.arkmobile.fieldtools.power

import android.os.Bundle
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.example.arkmobile.calculator.NumFmt
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import androidx.compose.foundation.layout.ExperimentalLayoutApi

private data class Preset(val label: String, val volts: String, val ah: String, val usable: String, val inverter: String)

private val presets = listOf(
    Preset("12 V lead-acid", "12", "100", "50", "85"),
    Preset("12 V LiFePO4", "12", "100", "90", "90"),
    Preset("24 V lithium", "24", "100", "90", "90"),
    Preset("48 V lithium", "48", "100", "90", "90"),
)

class PowerActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setToolContent {
            FieldToolScaffold("Battery & Power", onBack = { finish() }) { padding ->
                PowerScreen(Modifier.padding(padding))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PowerScreen(modifier: Modifier = Modifier) {
    var preset by rememberSaveable { mutableIntStateOf(0) }
    var volts by rememberSaveable { mutableStateOf(presets[0].volts) }
    var ah by rememberSaveable { mutableStateOf(presets[0].ah) }
    var usable by rememberSaveable { mutableStateOf(presets[0].usable) }
    var inverter by rememberSaveable { mutableStateOf(presets[0].inverter) }
    var soc by rememberSaveable { mutableStateOf("100") }
    var target by rememberSaveable { mutableStateOf("100") }
    var charger by rememberSaveable { mutableStateOf("") }
    var chargeEff by rememberSaveable { mutableStateOf("90") }
    var watts by rememberSaveable { mutableStateOf("100") }
    var count by rememberSaveable { mutableStateOf("1") }
    var hours by rememberSaveable { mutableStateOf("4") }
    var watts2 by rememberSaveable { mutableStateOf("") }
    var count2 by rememberSaveable { mutableStateOf("1") }
    var hours2 by rememberSaveable { mutableStateOf("") }

    val loads = listOf(
        LoadInput(watts.toNum(), count.toIntNum(), hours.toNum()),
        LoadInput(watts2.toNum(), count2.toIntNum(), hours2.toNum()),
    ).filter { it.watts > 0.0 && it.count > 0 }
    val outcome = estimatePower(
        PowerRequest(
            voltage = volts.toNum(),
            capacityAh = ah.toNum(),
            usablePercent = usable.toNum(),
            inverterPercent = inverter.toNum(),
            loads = loads,
            chargerWatts = charger.toNum().takeIf { charger.isNotBlank() },
            chargeEfficiencyPercent = chargeEff.toNum(),
            stateOfChargePercent = soc.toNum(),
            targetChargePercent = target.toNum(),
        ),
    )

    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        Text(
            "Estimates only. Nameplate amp-hours are not fully usable. Cold, high current, and voltage sag shorten real runtime. Use 100% inverter efficiency for a load wired straight to the battery.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            presets.forEachIndexed { index, item ->
                FilterChip(
                    selected = preset == index,
                    onClick = {
                        preset = index
                        volts = item.volts
                        ah = item.ah
                        usable = item.usable
                        inverter = item.inverter
                    },
                    label = { Text(item.label) },
                )
            }
        }
        NumberRow("Battery voltage (V)", volts) { volts = it; preset = -1 }
        NumberRow("Capacity (Ah)", ah) { ah = it; preset = -1 }
        NumberRow("Usable capacity (%)", usable) { usable = it; preset = -1 }
        NumberRow("Inverter efficiency (%)", inverter) { inverter = it; preset = -1 }
        Text("Equipment", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        Text(
            "Hours per day are the daily schedule. Runtime below also shows the case where every listed device is on at once.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DeviceRow("Device 1 watts", watts, { watts = it }, "Count", count, { count = it }, "Hours / day", hours) { hours = it }
        DeviceRow("Device 2 watts", watts2, { watts2 = it }, "Count", count2, { count2 = it }, "Hours / day", hours2) { hours2 = it }
        Text("Charging", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
        NumberRow("Charge now (%)", soc) { soc = it }
        NumberRow("Target charge (%)", target) { target = it }
        NumberRow("Charger watts (optional)", charger) { charger = it }
        NumberRow("Charge efficiency (%)", chargeEff) { chargeEff = it }
        Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                when (outcome) {
                    is PowerOutcome.Invalid -> Text(outcome.message, color = MaterialTheme.colorScheme.error)
                    is PowerOutcome.Ok -> ResultLines(outcome.result, charger.isNotBlank())
                }
            }
        }
    }
}

@Composable
private fun ResultLines(result: PowerResult, askedCharge: Boolean) {
    Line("Nameplate energy", "${NumFmt.format(result.storedWh)} Wh")
    Line("Usable energy", "${NumFmt.format(result.usableWh)} Wh")
    Line("If everything is on", "${NumFmt.format(result.simultaneousWatts)} W")
    result.batteryCurrentAmps?.let { Line("Battery current then", "${NumFmt.format(it)} A") }
    Line("Runtime at that load", formatHours(result.runtimeHours))
    Line("Daily equipment use", "${NumFmt.format(result.dailyLoadWh)} Wh")
    Line("Drawn from the battery", "${NumFmt.format(result.batteryWhPerDay)} Wh  (${NumFmt.format(result.batteryAhPerDay)} Ah)")
    Line("Days at this schedule", if (result.scheduleDays == null) "Enter hours per day" else NumFmt.format(result.scheduleDays))
    Line(
        "Usable left after one day",
        if (result.remainingUsableWh < 0) "Schedule exceeds usable capacity" else "${NumFmt.format(result.remainingUsableWh)} Wh",
    )
    Line(
        "Charging time",
        when {
            !askedCharge -> "Enter charger watts"
            result.chargeHours == null -> "Target charge must be above the charge now"
            else -> formatHours(result.chargeHours)
        },
    )
    Text(
        "These figures assume a steady load and the usable percent you entered. They are not a guarantee.",
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 8.dp),
    )
}

@Composable
private fun Line(label: String, value: String) {
    Row(Modifier.fillMaxWidth()) {
        Text(label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun NumberRow(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 12 && it.all { ch -> ch.isDigit() || ch == '.' || ch == ',' }) onChange(it) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
    )
}

@Composable
private fun DeviceRow(
    wattsLabel: String,
    watts: String,
    onWatts: (String) -> Unit,
    countLabel: String,
    count: String,
    onCount: (String) -> Unit,
    hoursLabel: String,
    hours: String,
    onHours: (String) -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        MiniField(wattsLabel, watts, onWatts, Modifier.weight(1.2f))
        MiniField(countLabel, count, onCount, Modifier.weight(0.7f))
        MiniField(hoursLabel, hours, onHours, Modifier.weight(1f))
    }
}

@Composable
private fun MiniField(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 8 && it.all { ch -> ch.isDigit() || ch == '.' || ch == ',' }) onChange(it) },
        label = { Text(label, maxLines = 1) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        modifier = modifier,
    )
}

private fun String.toNum(): Double = replace(',', '.').toDoubleOrNull() ?: 0.0
private fun String.toIntNum(): Int = toNum().toInt()
