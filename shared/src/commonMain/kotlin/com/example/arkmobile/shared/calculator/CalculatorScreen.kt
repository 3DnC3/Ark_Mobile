@file:OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)

package com.example.arkmobile.shared.calculator

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Entry point: call this from your nav graph or setContent { AllInOneCalculatorScreen() }. */
@Composable
fun AllInOneCalculatorScreen(vm: CalculatorState = remember { CalculatorState() }) {
    val groups = Catalog.groups
    val titles = listOf("Calculator") + groups.map { it.title }
    var tab by rememberSaveable { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize()) {
        PrimaryScrollableTabRow(selectedTabIndex = tab, edgePadding = 8.dp) {
            titles.forEachIndexed { i, t -> Tab(selected = tab == i, onClick = { tab = i }, text = { Text(t) }) }
        }
        Box(Modifier.weight(1f)) {
            if (tab == 0) AdvancedCalculator(vm) else GroupScreen(groups[tab - 1])
        }
    }
}

// ---------------- Advanced calculator ----------------

private enum class Kind { Digit, Op, Fn }
private class Key(val label: String, val kind: Kind, val onClick: () -> Unit)

@Composable
private fun AdvancedCalculator(vm: CalculatorState) {
    var scientific by rememberSaveable { mutableStateOf(true) }
    var showHistory by rememberSaveable { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = vm::toggleDegrees) { Text(if (vm.degrees) "DEG" else "RAD") }
            TextButton(onClick = { scientific = !scientific }) { Text(if (scientific) "Basic" else "Scientific") }
            TextButton(onClick = { showHistory = !showHistory }) { Text(if (showHistory) "Keypad" else "History") }
            Spacer(Modifier.weight(1f))
            if (vm.memory != 0.0) Text("M", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
            if (vm.fractions) Text("  a b/c", color = MaterialTheme.colorScheme.primary)
        }

        if (showHistory) {
            HistoryPanel(vm, Modifier.weight(1f)) { showHistory = false }
        } else {
            CalculatorBody(vm, scientific)
        }
    }
}

@Composable
private fun ColumnScope.CalculatorBody(vm: CalculatorState, scientific: Boolean) {
        Column(Modifier.weight(1f).fillMaxWidth().padding(8.dp),
            verticalArrangement = Arrangement.Bottom, horizontalAlignment = Alignment.End) {
            Text(vm.expression.ifEmpty { "0" }, textAlign = TextAlign.End, maxLines = 3, overflow = TextOverflow.Ellipsis,
                style = if (vm.evaluated) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineMedium,
                color = if (vm.evaluated) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface)
            Text(if (vm.evaluated || vm.result.isEmpty()) vm.result else "= ${vm.result}", textAlign = TextAlign.End, maxLines = 1,
                style = if (vm.evaluated) MaterialTheme.typography.displaySmall else MaterialTheme.typography.titleLarge,
                color = if (vm.isError) MaterialTheme.colorScheme.error
                        else if (vm.evaluated) MaterialTheme.colorScheme.onSurface
                        else MaterialTheme.colorScheme.onSurfaceVariant)
        }

        val p: (String) -> () -> Unit = { t -> { vm.press(t) } }
        val rows = buildList {
            if (scientific) {
                add(listOf(Key("sin", Kind.Fn, p("sin(")), Key("cos", Kind.Fn, p("cos(")), Key("tan", Kind.Fn, p("tan(")),
                    Key("ln", Kind.Fn, p("ln(")), Key("log", Kind.Fn, p("log("))))
                add(listOf(Key("sin⁻¹", Kind.Fn, p("asin(")), Key("cos⁻¹", Kind.Fn, p("acos(")), Key("tan⁻¹", Kind.Fn, p("atan(")),
                    Key("√", Kind.Fn, p("√(")), Key("xʸ", Kind.Fn, p("^"))))
                add(listOf(Key("x²", Kind.Fn, p("^2")), Key("1/x", Kind.Fn, p("^(−1)")), Key("π", Kind.Fn, p("π")),
                    Key("e", Kind.Fn, p("e")), Key("n!", Kind.Fn, p("!"))))
            }
            add(listOf(Key("MC", Kind.Fn, vm::memoryClear), Key("MR", Kind.Fn, vm::memoryRecall), Key("M+", Kind.Fn, vm::memoryAdd),
                Key("M−", Kind.Fn, vm::memorySubtract), Key("MS", Kind.Fn, vm::memoryStore)))
            add(listOf(Key("C", Kind.Op, vm::clear), Key("(", Kind.Op, p("(")), Key(")", Kind.Op, p(")")),
                Key("⌫", Kind.Op, vm::backspace), Key("÷", Kind.Op, p("÷"))))
            add(listOf(Key("7", Kind.Digit, p("7")), Key("8", Kind.Digit, p("8")), Key("9", Kind.Digit, p("9")),
                Key("%", Kind.Op, p("%")), Key("×", Kind.Op, p("×"))))
            add(listOf(Key("4", Kind.Digit, p("4")), Key("5", Kind.Digit, p("5")), Key("6", Kind.Digit, p("6")),
                Key("a b/c", if (vm.fractions) Kind.Op else Kind.Fn, vm::toggleFractions), Key("−", Kind.Op, p("−"))))
            add(listOf(Key("1", Kind.Digit, p("1")), Key("2", Kind.Digit, p("2")), Key("3", Kind.Digit, p("3")),
                Key("±", Kind.Op, vm::negate), Key("+", Kind.Op, p("+"))))
            add(listOf(Key("0", Kind.Digit, p("0")), Key(".", Kind.Digit, p(".")), Key("Ans", Kind.Fn, p("Ans")),
                Key("×10ˣ", Kind.Fn, p("×10^")), Key("=", Kind.Op, vm::equals)))
        }
        rows.forEach { row ->
            Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { CalcKey(it) }
            }
        }
}

@Composable
private fun RowScope.CalcKey(key: Key) {
    val mod = Modifier.weight(1f).height(if (key.kind == Kind.Fn) 42.dp else 54.dp)
    val shape = RoundedCornerShape(12.dp)
    val pad = PaddingValues(0.dp)
    val content: @Composable RowScope.() -> Unit = {
        Text(key.label, maxLines = 1, fontSize = if (key.label.length > 3) 13.sp else 18.sp)
    }
    when (key.kind) {
        Kind.Digit -> FilledTonalButton(key.onClick, mod, shape = shape, contentPadding = pad, content = content)
        Kind.Op -> Button(key.onClick, mod, shape = shape, contentPadding = pad, content = content)
        Kind.Fn -> OutlinedButton(key.onClick, mod, shape = shape, contentPadding = pad, content = content)
    }
}

@Composable
private fun HistoryPanel(vm: CalculatorState, modifier: Modifier, onPicked: () -> Unit) {
    Column(modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("History", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f).padding(start = 8.dp))
            TextButton(onClick = vm::clearHistory, enabled = vm.history.isNotEmpty()) { Text("Clear history") }
        }
        if (vm.history.isEmpty()) {
            Text("Calculations you finish with = appear here. Tap one to reuse it.",
                Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        LazyColumn {
            items(vm.history) { line ->
                Text(line, Modifier.fillMaxWidth().clickable { vm.reuse(line); onPicked() }.padding(14.dp),
                    style = MaterialTheme.typography.bodyLarge)
                HorizontalDivider()
            }
        }
    }
}

// ---------------- Converter & tool groups ----------------

@Composable
private fun GroupScreen(group: ToolGroup) {
    val names = group.converters.map { it.name } + group.tools.map { it.title }
    var sel by rememberSaveable(group.title) { mutableIntStateOf(0) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            names.forEachIndexed { i, n -> FilterChip(selected = sel == i, onClick = { sel = i }, label = { Text(n) }) }
        }
        Spacer(Modifier.height(12.dp))
        key(group.title, sel) {
            if (sel < group.converters.size) ConverterPanel(group.converters[sel])
            else FormToolPanel(group.tools[sel - group.converters.size])
        }
    }
}

@Composable
private fun ConverterPanel(cat: UnitCategory) {
    var input by rememberSaveable { mutableStateOf("1") }
    var from by rememberSaveable { mutableIntStateOf(0) }
    var to by rememberSaveable { mutableIntStateOf(minOf(1, cat.units.lastIndex)) }
    val names = cat.units.map { it.name }
    val value = input.replace(',', '.').toDoubleOrNull()

    NumberField("Value", input) { input = it }
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 8.dp)) {
        Picker("From", names, from, { from = it }, Modifier.weight(1f))
        TextButton(onClick = { val t = from; from = to; to = t }) { Text("⇄", fontSize = 20.sp) }
        Picker("To", names, to, { to = it }, Modifier.weight(1f))
    }
    if (value == null) {
        Text("Enter a number to convert.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        return
    }
    Text("${NumFmt.format(cat.convert(value, cat.units[from], cat.units[to]))} ${cat.units[to].name}",
        style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            Text("In every unit", style = MaterialTheme.typography.labelLarge)
            cat.units.forEach { u ->
                Row(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Text(u.name, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(NumFmt.format(cat.convert(value, cat.units[from], u)), fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun FormToolPanel(tool: FormTool) {
    // Saveable encoded form state so entries survive rotation/process death.
    var encoded by rememberSaveable(tool.id) {
        mutableStateOf(
            tool.fields.joinToString(";") { f ->
                "${f.key}=${if (f.options.isNotEmpty()) f.default.ifEmpty { "0" } else f.default}"
            }
        )
    }
    val values = remember(encoded) {
        mutableStateMapOf<String, String>().apply {
            encoded.split(";").forEach { entry ->
                val parts = entry.split("=", limit = 2)
                if (parts.size == 2) put(parts[0], parts[1])
            }
        }
    }
    fun putValue(key: String, value: String) {
        values[key] = value
        encoded = values.entries.joinToString(";") { "${it.key}=${it.value}" }
    }
    val labels = remember(tool.id) { tool.fields.associate { it.key to it.label } }

    tool.note?.let {
        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 8.dp))
    }
    tool.fields.forEach { f ->
        if (f.options.isNotEmpty()) {
            Picker(f.label, f.options, values[f.key]?.toIntOrNull() ?: 0, { putValue(f.key, it.toString()) },
                Modifier.fillMaxWidth().padding(vertical = 4.dp))
        } else {
            NumberField(if (f.optional) "${f.label} (optional)" else f.label, values[f.key] ?: "") { putValue(f.key, it) }
        }
    }

    val parsed = tool.fields.associate { it.key to values[it.key]?.replace(',', '.')?.toDoubleOrNull() }
    val outcome = runCatching { tool.compute(Inputs(parsed, labels)) }

    Card(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Column(Modifier.padding(16.dp)) {
            outcome.onSuccess { outs ->
                outs.forEach { o ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(o.label, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(o.value, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.End)
                    }
                }
            }
            outcome.onFailure { e ->
                Text(if (e is InputError) e.message.orEmpty() else "Check the values entered.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------- Shared inputs ----------------

@Composable
private fun NumberField(label: String, value: String, onChange: (String) -> Unit) {
    ArkTextField(
        value = value,
        onValueChange = { s -> if (s.all { it.isDigit() || it in ".,-" }) onChange(s) },
        label = { Text(label) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        trailingIcon = {
            TextButton(onClick = { onChange(if (value.startsWith("-")) value.drop(1) else "-$value") }) { Text("±") }
        },
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)
    )
}

@Composable
private fun Picker(label: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    var open by remember { mutableStateOf(false) }
    Box(modifier) {
        OutlinedButton(onClick = { open = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(8.dp)) {
            Column(Modifier.fillMaxWidth()) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(options.getOrElse(selected) { "" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEachIndexed { i, o ->
                DropdownMenuItem(text = { Text(o) }, onClick = { onSelect(i); open = false })
            }
        }
    }
}
