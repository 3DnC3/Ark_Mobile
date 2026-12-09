@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.arkmobile.locker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import com.example.arkmobile.locker.data.*
import java.text.SimpleDateFormat
import java.util.*

internal fun formatDate(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(millis))

internal fun daysUntil(millis: Long): Long {
    val startOfDay = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis
    val endOfDay = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.apply { timeInMillis = millis }.timeInMillis
    return (endOfDay - startOfDay) / 86_400_000L
}

@Composable
internal fun ExpiringScreen(ui: LockerUiState, onOpenItem: (ItemEntity) -> Unit) {
    if (ui.expiring.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("No items with expiration dates.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ui.expiring, key = { it.id }) { item ->
            val days = item.expirationDate?.let { daysUntil(it) } ?: 0
            val color = when {
                days < 0 -> Color(0xFFD32F2F)
                days < 7 -> Color(0xFFD32F2F)
                days < 30 -> Color(0xFFF9A825)
                else -> MaterialTheme.colorScheme.onSurface
            }
            Card(Modifier.fillMaxWidth().clickable { onOpenItem(item) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(item.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Expires ${item.expirationDate?.let { formatDate(it) } ?: "-"}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    Text(
                        when {
                            days < 0 -> "Expired ${-days}d ago"
                            days == 0L -> "Today"
                            else -> "in ${days}d"
                        },
                        color = color,
                        style = MaterialTheme.typography.titleSmall,
                    )
                }
            }
        }
    }
}

@Composable
internal fun ShoppingScreen(ui: LockerUiState, vm: LockerViewModel, onOpenItem: (ItemEntity) -> Unit) {
    if (ui.shoppingList.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("Nothing to buy — all targets met.", style = MaterialTheme.typography.bodyLarge)
        }
        return
    }
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(ui.shoppingList, key = { it.item.id }) { st ->
            Card(Modifier.fillMaxWidth().clickable { onOpenItem(st.item) }) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    // Checking an item adds its shortfall to on-hand.
                    Checkbox(
                        checked = false,
                        onCheckedChange = { checked -> if (checked) vm.adjust(st.item.id, st.shortfall) },
                    )
                    Column(Modifier.weight(1f)) {
                        Text(st.item.name, style = MaterialTheme.typography.bodyLarge)
                        Text(
                            "Need ${fmt(st.shortfall)} ${st.item.unit} (have ${fmt(st.onHand)} / ${fmt(st.target)})",
                            color = statusColor(st.status),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        LinearProgressIndicator(
                            progress = { st.ratio.toFloat().coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun PlansScreen(ui: LockerUiState, vm: LockerViewModel, onOpenHousehold: () -> Unit) {
    var name by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Current plan", style = MaterialTheme.typography.titleMedium)
        Text(
            "${presetLabel(ui.settings.planPreset)} (${ui.planDays} days) • " +
                "${ui.settings.adults} adults, ${ui.settings.children} children, ${ui.settings.infants} infants, " +
                "${ui.pets.size} pets, ${ui.settings.devices} devices • ${ui.settings.storedWaterDays} days stored water",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenHousehold) { Text("Household settings") }
        }
        HorizontalDivider()
        Text("Save current plan", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = name, onValueChange = { name = it },
                label = { Text("Plan name") }, singleLine = true,
                modifier = Modifier.weight(1f),
            )
            Button(
                enabled = name.isNotBlank(),
                onClick = { vm.saveCurrentPlan(name); name = "" },
            ) { Text("Save") }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(ui.plans, key = { it.id }) { plan ->
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(12.dp)) {
                        Text(plan.name, style = MaterialTheme.typography.titleSmall)
                        Text(
                            "${presetLabel(plan.planPreset)} • ${plan.adults}A/${plan.children}C/${plan.infants}I • " +
                                "${plan.devices} devices • ${plan.storedWaterDays}d stored water",
                            style = MaterialTheme.typography.bodySmall,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { vm.applyPlan(plan) }) { Text("Apply") }
                            TextButton(onClick = { vm.deletePlan(plan) }) { Text("Delete") }
                        }
                    }
                }
            }
            item {
                HorizontalDivider()
                BackupSection(vm)
            }
        }
    }
}

@Composable
private fun BackupSection(vm: LockerViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var exportPassword by remember { mutableStateOf("") }
    var importPassword by remember { mutableStateOf("") }
    var pendingImport by remember { mutableStateOf<ByteArray?>(null) }
    var showExportDialog by remember { mutableStateOf(false) }
    var showImportDialog by remember { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream"),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val bytes = vm.buildExport(exportPassword)
                withContext(Dispatchers.IO) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                }
                Toast.makeText(context, "Locker exported.", Toast.LENGTH_SHORT).show()
            }
        }
    }
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            scope.launch(Dispatchers.IO) {
                pendingImport = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                withContext(Dispatchers.Main) { if (pendingImport != null) showImportDialog = true }
            }
        }
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Backup (password-encrypted)", style = MaterialTheme.typography.titleMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { showExportDialog = true }) { Text("Export") }
            Button(onClick = { importLauncher.launch(arrayOf("application/octet-stream")) }) { Text("Import") }
        }
        Text(
            "Export replaces the file at the location you pick (AES-GCM encrypted). " +
                "Import replaces all current locker data.",
            style = MaterialTheme.typography.bodySmall,
        )
    }

    if (showExportDialog) {
        AlertDialog(
            onDismissRequest = { showExportDialog = false },
            title = { Text("Export locker") },
            text = {
                OutlinedTextField(
                    exportPassword, { exportPassword = it },
                    label = { Text("Password (min 4 characters)") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = exportPassword.length >= 4,
                    onClick = { showExportDialog = false; exportLauncher.launch("locker-export.lrk") },
                ) { Text("Export") }
            },
            dismissButton = { TextButton(onClick = { showExportDialog = false }) { Text("Cancel") } },
        )
    }
    if (showImportDialog) {
        AlertDialog(
            onDismissRequest = { showImportDialog = false; pendingImport = null },
            title = { Text("Import locker") },
            text = {
                OutlinedTextField(
                    importPassword, { importPassword = it },
                    label = { Text("Password") },
                    visualTransformation = PasswordVisualTransformation(), singleLine = true,
                )
            },
            confirmButton = {
                TextButton(
                    enabled = (importPassword.isNotEmpty() && (pendingImport != null)),
                    onClick = {
                        val bytes = pendingImport!!
                        showImportDialog = false
                        vm.importEncrypted(bytes, importPassword) { ok ->
                            Toast.makeText(
                                context,
                                if (ok) "Locker imported." else "Import failed: wrong password or corrupt file.",
                                Toast.LENGTH_LONG,
                            ).show()
                        }
                        pendingImport = null
                    },
                ) { Text("Import") }
            },
            dismissButton = {
                TextButton(onClick = { showImportDialog = false; pendingImport = null }) { Text("Cancel") }
            },
        )
    }
}

@Composable
private fun StepperRow(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyLarge)
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { onChange(value - 1) }) { Text("−") }
            Text(value.toString(), style = MaterialTheme.typography.titleMedium)
            TextButton(onClick = { onChange(value + 1) }) { Text("+") }
        }
    }
}

@Composable
internal fun HouseholdScreen(ui: LockerUiState, vm: LockerViewModel, onBack: () -> Unit) {
    val s = ui.settings
    var adults by remember { mutableIntStateOf(s.adults) }
    var children by remember { mutableIntStateOf(s.children) }
    var infants by remember { mutableIntStateOf(s.infants) }
    var devices by remember { mutableIntStateOf(s.devices) }
    var storedWater by remember { mutableStateOf(s.storedWaterDays.toString()) }
    var petName by remember { mutableStateOf("") }
    var petType by remember { mutableStateOf("dog") }
    var confirmReset by remember { mutableStateOf(false) }

    fun applyHousehold() = vm.setHousehold(adults, children, infants, devices)

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onBack) { Text("Done") }
            }
            Text("Household", style = MaterialTheme.typography.titleLarge)
        }
        item { StepperRow("Adults", adults) { adults = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Children", children) { children = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Infants", infants) { infants = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Devices", devices) { devices = it.coerceAtLeast(0); applyHousehold() } }
        item {
            OutlinedTextField(
                value = storedWater,
                onValueChange = { v ->
                    storedWater = v
                    v.toIntOrNull()?.let(vm::setStoredWaterDays)
                },
                label = { Text("Stored water days") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item { Text("Pets", style = MaterialTheme.typography.titleMedium) }
        items(ui.pets, key = { it.id }) { pet ->
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("${pet.name} (${pet.type})", style = MaterialTheme.typography.bodyLarge)
                TextButton(onClick = { vm.removePet(pet) }) { Text("Remove") }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(petName, { petName = it }, label = { Text("Pet name") }, singleLine = true, modifier = Modifier.weight(1f))
                OutlinedTextField(petType, { petType = it }, label = { Text("Type") }, singleLine = true, modifier = Modifier.weight(0.6f))
                Button(
                    enabled = petName.isNotBlank(),
                    onClick = { vm.addPet(petName.trim(), petType.trim().ifBlank { "dog" }); petName = "" },
                ) { Text("Add") }
            }
        }
        item {
            HorizontalDivider()
            TextButton(onClick = { confirmReset = true }) { Text("Reset to defaults") }
            Text(
                "Restores preloaded items; custom items are kept.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
    if (confirmReset) {
        AlertDialog(
            onDismissRequest = { confirmReset = false },
            title = { Text("Reset to defaults?") },
            text = { Text("Preloaded items are restored. Custom items are kept.") },
            confirmButton = {
                TextButton(onClick = { vm.resetToDefaults(); confirmReset = false }) { Text("Reset") }
            },
            dismissButton = { TextButton(onClick = { confirmReset = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun <T> LabeledDropdown(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    Box {
        TextButton(onClick = { open = true }) { Text("$label: $value") }
        DropdownMenu(open, { open = false }) {
            options.forEach { o ->
                DropdownMenuItem(text = { Text(optionLabel(o)) }, onClick = { onSelect(o); open = false })
            }
        }
    }
}

internal fun scenarioLabel(s: Scenario) = when (s) {
    Scenario.BUGOUT -> "Bugout"
    Scenario.BUG_IN -> "Bug-in"
    Scenario.BOTH -> "Both"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun ItemDetailSheet(
    item: ItemEntity,
    onDismiss: () -> Unit,
    onSave: (ItemEntity) -> Unit,
    onDelete: (ItemEntity) -> Unit,
) {
    var name by remember(item.id) { mutableStateOf(item.name) }
    var unit by remember(item.id) { mutableStateOf(item.unit) }
    var onHand by remember(item.id) { mutableStateOf(item.onHand.toString()) }
    var rule by remember(item.id) { mutableStateOf(item.ruleType) }
    var rate by remember(item.id) { mutableStateOf(item.rate.toString()) }
    var periodDays by remember(item.id) { mutableStateOf(item.periodDays.toString()) }
    var childFactor by remember(item.id) { mutableStateOf(item.childFactor.toString()) }
    var infantFactor by remember(item.id) { mutableStateOf(item.infantFactor.toString()) }
    var manualTarget by remember(item.id) { mutableStateOf(item.manualTarget?.toString() ?: "") }
    var excluded by remember(item.id) { mutableStateOf(item.excluded) }
    var hidden by remember(item.id) { mutableStateOf(item.hidden) }
    var scenario by remember(item.id) { mutableStateOf(item.scenario) }
    var location by remember(item.id) { mutableStateOf(item.location ?: "") }
    var expiration by remember(item.id) { mutableStateOf(item.expirationDate) }
    var notes by remember(item.id) { mutableStateOf(item.notes ?: "") }
    var photoUri by remember(item.id) { mutableStateOf(item.photoUri ?: "") }
    var weight by remember(item.id) { mutableStateOf(item.weightGrams?.toString() ?: "") }
    var showDatePicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val context = LocalContext.current
    val photoLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(
                    uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
            }
            photoUri = uri.toString()
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            AssistChip(onClick = {}, label = { Text(item.basis.name) })
            OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(unit, { unit = it }, label = { Text("Unit") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(onHand, { onHand = it }, label = { Text("On hand") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            LabeledDropdown("Rule", rule.name, RuleType.entries, { it.name }) { rule = it }
            OutlinedTextField(rate, { rate = it }, label = { Text("Rate") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(periodDays, { periodDays = it }, label = { Text("Period days") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(childFactor, { childFactor = it }, label = { Text("Child factor") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(infantFactor, { infantFactor = it }, label = { Text("Infant factor") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(
                manualTarget, { manualTarget = it },
                label = { Text("Manual target lock (blank = rule-based, 0 = no target)") },
                singleLine = true, modifier = Modifier.fillMaxWidth(),
            )
            LabeledDropdown("Scenario", scenarioLabel(scenario), Scenario.entries, { scenarioLabel(it) }) { scenario = it }
            OutlinedTextField(location, { location = it }, label = { Text("Location") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showDatePicker = true }) {
                    Text("Expiration: ${expiration?.let { formatDate(it) } ?: "None"}")
                }
                if (expiration != null) {
                    TextButton(onClick = { expiration = null }) { Text("Clear") }
                }
            }
            OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(photoUri, { photoUri = it }, label = { Text("Photo URI") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = { photoLauncher.launch(arrayOf("image/*")) }) { Text("Pick photo") }
            OutlinedTextField(weight, { weight = it }, label = { Text("Weight (grams)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(excluded, { excluded = it })
                Text("Exclude from score & shopping list")
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(hidden, { hidden = it })
                Text("Hide item")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = {
                    onSave(
                        item.copy(
                            name = name.trim().ifBlank { item.name },
                            unit = unit.trim().ifBlank { item.unit },
                            onHand = onHand.toDoubleOrNull() ?: item.onHand,
                            ruleType = rule,
                            rate = rate.toDoubleOrNull() ?: item.rate,
                            periodDays = periodDays.toIntOrNull() ?: item.periodDays,
                            childFactor = childFactor.toDoubleOrNull() ?: item.childFactor,
                            infantFactor = infantFactor.toDoubleOrNull() ?: item.infantFactor,
                            manualTarget = manualTarget.takeIf { it.isNotBlank() }?.toDoubleOrNull(),
                            excluded = excluded,
                            hidden = hidden,
                            scenario = scenario,
                            location = location.trim().takeIf { it.isNotEmpty() },
                            expirationDate = expiration,
                            notes = notes.trim().takeIf { it.isNotEmpty() },
                            photoUri = photoUri.trim().takeIf { it.isNotEmpty() },
                            weightGrams = weight.takeIf { it.isNotBlank() }?.toDoubleOrNull(),
                        )
                    )
                },
                ) { Text("Save") }
                TextButton(onClick = { confirmDelete = true }) { Text("Delete") }
            }
        }
    }

    if (showDatePicker) {
        val dateState = rememberDatePickerState(initialSelectedDateMillis = expiration ?: System.currentTimeMillis())
        DatePickerDialog(
            onDismissRequest = { showDatePicker = false },
            confirmButton = {
                TextButton(onClick = {
                    dateState.selectedDateMillis?.let { utc ->
                        // DatePicker works in UTC days; convert to local midnight of that date.
                        val utcCal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utc }
                        val local = Calendar.getInstance().apply {
                            set(utcCal[Calendar.YEAR], utcCal[Calendar.MONTH], utcCal[Calendar.DAY_OF_MONTH], 0, 0, 0)
                            set(Calendar.MILLISECOND, 0)
                        }
                        expiration = local.timeInMillis
                    }
                    showDatePicker = false
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { showDatePicker = false }) { Text("Cancel") } },
        ) { DatePicker(state = dateState) }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete item?") },
            text = { Text("Delete ${item.name}?") },
            confirmButton = { TextButton(onClick = { onDelete(item) }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } },
        )
    }
}
