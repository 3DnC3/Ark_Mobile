package com.example.arkmobile.fieldtools.unit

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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.calculator.NumFmt
import com.example.arkmobile.calculator.UnitCategory
import com.example.arkmobile.calculator.Units
import com.example.arkmobile.fieldtools.FieldToolActivity
import com.example.arkmobile.fieldtools.FieldToolScaffold
import androidx.compose.foundation.layout.ExperimentalLayoutApi

fun fieldUnitCategories(): List<UnitCategory> = listOf(
    Units.length,
    Units.weight,
    Units.temperature,
    Units.volume,
    Units.area,
    Units.speed,
    Units.pressure,
    Units.energy,
    Units.power,
    Units.fuelLiquid,
)

class UnitConverterActivity : FieldToolActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setToolContent {
            FieldToolScaffold("Unit Converter", onBack = { finish() }) { padding ->
                UnitConverterScreen(Modifier.padding(padding))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun UnitConverterScreen(modifier: Modifier = Modifier) {
    val categories = fieldUnitCategories()
    var category by rememberSaveable { mutableIntStateOf(0) }
    val cat = categories[category]
    var input by rememberSaveable { mutableStateOf("1") }
    var from by rememberSaveable(cat.name) { mutableIntStateOf(0) }
    var to by rememberSaveable(cat.name) { mutableIntStateOf(minOf(1, cat.units.lastIndex)) }
    val value = input.replace(',', '.').toDoubleOrNull()

    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
    ) {
        Text(
            "Offline conversions. Results update as you type.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.height(8.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            categories.forEachIndexed { index, item ->
                FilterChip(
                    selected = category == index,
                    onClick = { category = index },
                    label = { Text(item.name) },
                )
            }
        }
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = input,
            onValueChange = { next ->
                if (next.length <= 40 && next.all { it.isDigit() || it in ".-," || (it == '-' && next.indexOf(it) == 0) }) {
                    input = next
                }
            },
            label = { Text("Value") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
            UnitPicker("From", cat, from, { from = it }, Modifier.weight(1f))
            TextButton(onClick = { val swap = from; from = to; to = swap }) { Text("\u21c4", fontSize = 20.sp) }
            UnitPicker("To", cat, to, { to = it }, Modifier.weight(1f))
        }
        when {
            input.isBlank() || input == "-" || input == "." || input == "," ->
                Text("Enter a number.", color = MaterialTheme.colorScheme.onSurfaceVariant)
            value == null ->
                Text("That is not a number.", color = MaterialTheme.colorScheme.error)
            else -> {
                val result = cat.convert(value, cat.units[from], cat.units[to])
                if (!result.isFinite()) {
                    Text("That value is outside the range this converter can show.", color = MaterialTheme.colorScheme.error)
                } else {
                    Text(
                        "${NumFmt.format(result)} ${cat.units[to].name}",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (cat.name == "Temperature") {
                        val kelvin = cat.convert(value, cat.units[from], cat.units.first { it.name.startsWith("Kelvin") })
                        if (kelvin.isFinite() && kelvin < 0.0) {
                            Text(
                                "That is below absolute zero.",
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                        Column(Modifier.padding(16.dp)) {
                            Text("In every unit", style = MaterialTheme.typography.labelLarge)
                            cat.units.forEach { unit ->
                                val converted = cat.convert(value, cat.units[from], unit)
                                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                                    Text(unit.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    Text(
                                        if (converted.isFinite()) NumFmt.format(converted) else "\u2014",
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun UnitPicker(
    label: String,
    cat: UnitCategory,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier,
) {
    var open by rememberSaveable { mutableStateOf(false) }
    Column(modifier) {
        androidx.compose.material3.OutlinedButton(
            onClick = { open = true },
            modifier = Modifier.fillMaxWidth(),
            shape = androidx.compose.foundation.shape.RoundedCornerShape(8.dp),
        ) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(cat.units[selected].name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        androidx.compose.material3.DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            cat.units.forEachIndexed { index, unit ->
                androidx.compose.material3.DropdownMenuItem(
                    text = { Text(unit.name) },
                    onClick = { onSelect(index); open = false },
                )
            }
        }
    }
}
