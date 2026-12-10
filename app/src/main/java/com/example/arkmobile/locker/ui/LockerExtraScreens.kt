@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.arkmobile.locker.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.foundation.border
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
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
                "${ui.settings.pets} pets • ${fmt(ui.settings.storedWaterGallons)} gal stored water",
            style = MaterialTheme.typography.bodyMedium,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onOpenHousehold) { Text("Dependents") }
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
                            "${presetLabel(plan.planPreset)} • ${plan.adults}A/${plan.children}C/${plan.infants}I/${plan.pets}P",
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
    var pets by remember { mutableIntStateOf(s.pets) }
    var adultWeight by remember { mutableStateOf(s.adultWeight.toString()) }
    var childWeight by remember { mutableStateOf(s.childWeight.toString()) }
    var infantWeight by remember { mutableStateOf(s.infantWeight.toString()) }
    var petWeight by remember { mutableStateOf(s.petWeight.toString()) }

    fun applyHousehold() = vm.setHousehold(adults, children, infants, pets)
    fun applyWeights() {
        val a = adultWeight.toDoubleOrNull()
        val c = childWeight.toDoubleOrNull()
        val i = infantWeight.toDoubleOrNull()
        val p = petWeight.toDoubleOrNull()
        if (a != null && c != null && i != null && p != null) vm.setWeights(a, c, i, p)
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Row(horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onBack) { Text("Done") }
            }
            Text("Dependents", style = MaterialTheme.typography.titleLarge)
        }
        item { StepperRow("Adults", adults) { adults = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Children", children) { children = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Infants", infants) { infants = it.coerceAtLeast(0); applyHousehold() } }
        item { StepperRow("Pets", pets) { pets = it.coerceAtLeast(0); applyHousehold() } }
        item { HorizontalDivider() }
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Target Lock", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                HelpIcon("Target Lock", HELP_TARGET_LOCK)
            }
            Text(
                "Weights used for Water and Food. Editing a value changes that dependent type's share of the calculation.",
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            WeightEditRow("Adult", adultWeight) { adultWeight = it; applyWeights() }
            WeightEditRow("Child", childWeight) { childWeight = it; applyWeights() }
            WeightEditRow("Infant", infantWeight) { infantWeight = it; applyWeights() }
            WeightEditRow("Pet", petWeight) { petWeight = it; applyWeights() }
        }
    }
}

@Composable
private fun WeightEditRow(label: String, value: String, onChange: (String) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("$label weight:", modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.width(110.dp),
        )
    }
}

private val UNIT_OPTIONS = listOf(
    "Bag (BG)",
    "Barrel (BBL)",
    "Battery (BAT)",
    "Bottle (BTL)",
    "Box (BX)",
    "Bundle (BDL)",
    "Bucket (BKT)",
    "Can (CAN)",
    "Capsule (CAP)",
    "Case (CS)",
    "Carton (CTN)",
    "Container (CON)",
    "Cord (CORD)",
    "Crate (CRT)",
    "Cup (CUP)",
    "Dose (DOSE)",
    "Drum (DRM)",
    "Each (EA)",
    "Foot (FT)",
    "Fluid Ounce (FL OZ)",
    "Gallon (GAL)",
    "Gross (GR)",
    "Inch (IN)",
    "Jar (JAR)",
    "Jug (JUG)",
    "Kilogram (KG)",
    "Kit (KIT)",
    "Serving (SRV)",
    "Pound (LB)",
    "Fluid Ounce (FL OZ)",
    "Dose (DOSE)",
    "Can (CAN)",
    "Pair (PR)",
    "Foot (FT)",
    "Bar (BAR)",
    "Bottle (BTL)",
    "Box (BX)",
    "Tablet (TAB)",
    "Liter (L)",
    "Meal (MEAL)",
    "Meter (M)",
    "Milligram (MG)",
    "Ounce (OZ)",
    "Other (OTHER)",
    "Package (PKG)",
    "Pack (PK)",
    "Pair (PR)",
    "Pallet (PLT)",
    "Packet (PCT)",
    "Pint (PT)",
    "Piece (PC)",
    "Pound (LB)",
    "Quart (QT)",
    "Ration (RAT)",
    "Roll (ROLL)",
    "Serving (SRV)",
    "Set (SET)",
    "Spool (SPOOL)",
    "Tank (TANK)",
)

internal const val HELP_NAME = "The item's name, for example 'Drinking water' or 'First aid kit'."
internal const val HELP_UNIT = "How the item is measured, for example gallons, liters, each, or days' supply. Type to search the list, tap the arrow for all units, or type your own."
internal const val HELP_ON_HAND = "How much of this item you currently have, in the unit above."
internal const val HELP_TARGET_LOCK = "Manually overrides the dependent weights used for Water and Food. Defaults are Adult 1.0, Child 0.80, Infant 0.35, Pet 0.50. Change a value and Water/Food targets recalculate immediately; other items are unaffected."
internal const val HELP_STORED_WATER = "Gallons of drinking water you currently have stored. The Water target is total gallons for the duration minus this amount; the remainder is shown as treatment capacity."
internal const val HELP_CONSUMABLE = "Mark this item as used up over time. The target is then calculated from its use rate per day: rate x (adults + children from Dependents) x Preparedness Duration days. Example: water purification tablets at 0.1/day need 7.2 tablets for a 72-hour plan (1 adult) and 36.5 for a year."
internal const val HELP_RATE_PER_DAY = "How much of this item is used per day, per adult or child. For example, water purification tablets: 0.1 per day. The target multiplies this rate by (adults + children) and by the Preparedness Duration."
internal const val HELP_SCENARIO = "When the item is needed: Bugout (leaving home), Bug-in (staying put), or Both. Used by the Scenario filter and grouping on the Locker page."
internal const val HELP_LOCATION = "Where you store the item, such as 'Bug-out bag' or 'Pantry'. Used when grouping items by Location."
internal const val HELP_EXPIRATION = "The date this item expires, if it has one. Locker checks daily and notifies you when an item is within 7 days of expiring. Tap the row or arrow to pick a date."
internal const val HELP_NOTES = "Anything you want to remember about this item."
internal const val HELP_EXCLUDE = "Excluded items do not count toward your readiness score or appear on the shopping list."
internal const val HELP_CATEGORY = "The category this item belongs to. Choose an existing category, or type a new name below to create one when saving."
internal const val HELP_NEW_CATEGORY = "Type a new category name here to create it and file this item under it instead of the selected category."

@Composable
internal fun HelpIcon(fieldName: String, help: String) {
    var showHelp by remember { mutableStateOf(false) }
    Box(
        Modifier
            .padding(start = 2.dp)
            .size(20.dp)
            .clip(CircleShape)
            .border(1.5.dp, MaterialTheme.colorScheme.onSurfaceVariant, CircleShape)
            .clickable { showHelp = true },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "?",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
        )
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            title = { Text(fieldName) },
            text = { Text(help) },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("OK") } },
        )
    }
}

@Composable
internal fun FieldLabel(text: String, help: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(text)
        HelpIcon(text, help)
    }
}

/** Bold label/value row with a dropdown arrow; used for choice fields that need no typing. */
@Composable
internal fun <T> DropdownRow(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
    help: String? = null,
) {
    var open by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clickable { open = true }.padding(vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("$label:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
            if (help != null) HelpIcon(label, help)
            Text(
                value,
                modifier = Modifier.padding(start = 12.dp).weight(1f),
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
            )
            Icon(Icons.Filled.ArrowDropDown, contentDescription = "Select $label")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            options.forEach { option ->
                DropdownMenuItem(
                    text = { Text(optionLabel(option)) },
                    onClick = {
                        onSelect(option)
                        open = false
                    },
                )
            }
        }
    }
}

private fun filteredUnits(query: String, showAll: Boolean): List<String> {
    val q = query.trim().lowercase()
    if (showAll || q.isEmpty()) return UNIT_OPTIONS
    return UNIT_OPTIONS.filter { it.lowercase().contains(q) }
}

/**
 * Unit field with autocomplete: typing filters [UNIT_OPTIONS] by name or
 * abbreviation, and the arrow at the right end opens the full list.
 * Free text is still accepted for units not in the list.
 */
@Composable
internal fun UnitTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    label: String = "Unit",
    help: String? = null,
) {
    var expanded by remember { mutableStateOf(false) }
    var showAll by remember { mutableStateOf(false) }
    val suggestions = filteredUnits(value, showAll)
    // The suggestion list renders inline directly beneath the field (not as a
    // floating popup), so it never covers the field or flips above it.
    Column(modifier) {
        OutlinedTextField(
            value = value,
            onValueChange = { text ->
                onValueChange(text)
                showAll = false
                expanded = filteredUnits(text, showAll = false).isNotEmpty()
            },
            label = { if (help != null) FieldLabel(label, help) else Text(label) },
            singleLine = true,
            trailingIcon = {
                IconButton(onClick = {
                    if (expanded && showAll) {
                        expanded = false
                    } else {
                        showAll = true
                        expanded = true
                    }
                }) {
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Select unit")
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
        if (expanded) {
            Surface(
                shadowElevation = 8.dp,
                shape = MaterialTheme.shapes.extraSmall,
                modifier = Modifier.fillMaxWidth(),
            ) {
                LazyColumn(Modifier.heightIn(max = 192.dp)) {
                    if (suggestions.isEmpty()) {
                        item {
                            Box(
                                Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 12.dp),
                            ) {
                                Text("No matching units", style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                    items(suggestions) { unit ->
                        Box(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    onValueChange(unit)
                                    showAll = false
                                    expanded = false
                                }
                                .padding(horizontal = 12.dp, vertical = 12.dp),
                        ) {
                            Text(unit, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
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
    var consumable by remember(item.id) { mutableStateOf(item.ruleType == RuleType.RATE_PER_DAY) }
    var dailyRate by remember(item.id) { mutableStateOf(item.dailyRate.takeIf { it > 0.0 }?.toString() ?: "") }

    var excluded by remember(item.id) { mutableStateOf(item.excluded) }
    var scenario by remember(item.id) { mutableStateOf(item.scenario) }
    var location by remember(item.id) { mutableStateOf(item.location ?: "") }
    var expiration by remember(item.id) { mutableStateOf(item.expirationDate) }
    var notes by remember(item.id) { mutableStateOf(item.notes ?: "") }
    var showDatePicker by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            OutlinedTextField(name, { name = it }, label = { FieldLabel("Name", HELP_NAME) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            UnitTextField(unit, { unit = it }, help = HELP_UNIT)
            OutlinedTextField(onHand, { onHand = it }, label = { FieldLabel("On hand", HELP_ON_HAND) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(consumable, { consumable = it })
                Text("Consumable", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Bold)
                HelpIcon("Consumable", HELP_CONSUMABLE)
            }
            if (consumable) {
                OutlinedTextField(
                    value = dailyRate,
                    onValueChange = { dailyRate = it },
                    label = { FieldLabel("Use rate per day", HELP_RATE_PER_DAY) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            DropdownRow(
                label = "Scenario",
                value = scenarioLabel(scenario),
                options = Scenario.entries,
                optionLabel = { scenarioLabel(it) },
                onSelect = { scenario = it },
                help = HELP_SCENARIO,
            )
            OutlinedTextField(location, { location = it }, label = { FieldLabel("Location", HELP_LOCATION) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).clickable { showDatePicker = true }.padding(vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Expiration:", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.bodyLarge)
                    HelpIcon("Expiration", HELP_EXPIRATION)
                    Text(
                        expiration?.let { formatDate(it) } ?: "None",
                        modifier = Modifier.padding(start = 12.dp).weight(1f),
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Icon(Icons.Filled.ArrowDropDown, contentDescription = "Select expiration date")
                }
                if (expiration != null) {
                    TextButton(onClick = { expiration = null }) { Text("Clear") }
                }
            }
            OutlinedTextField(notes, { notes = it }, label = { FieldLabel("Notes", HELP_NOTES) }, modifier = Modifier.fillMaxWidth())
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(excluded, { excluded = it })
                Text("Exclude from score & shopping list")
                HelpIcon("Exclude from score & shopping list", HELP_EXCLUDE)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    enabled = !consumable || (dailyRate.toDoubleOrNull() ?: 0.0) > 0.0,
                    onClick = {
                    onSave(
                        item.copy(
                            name = name.trim().ifBlank { item.name },
                            unit = unit.trim().ifBlank { item.unit },
                            onHand = onHand.toDoubleOrNull() ?: item.onHand,
                            ruleType = when {
                                consumable -> RuleType.RATE_PER_DAY
                                item.ruleType == RuleType.RATE_PER_DAY -> RuleType.PER_LOCATION
                                else -> item.ruleType
                            },
                            dailyRate = if (consumable) dailyRate.toDoubleOrNull() ?: item.dailyRate else 0.0,

                            excluded = excluded,
                            scenario = scenario,
                            location = location.trim().takeIf { it.isNotEmpty() },
                            expirationDate = expiration,
                            notes = notes.trim().takeIf { it.isNotEmpty() },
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
