@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.arkmobile.locker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.example.arkmobile.locker.data.*
import com.example.arkmobile.locker.domain.*

internal fun fmt(d: Double) = if ((d % 1.0) == 0.0) d.toLong().toString() else "%.1f".format(d)
internal fun statusColor(s: Status) = when (s) {
    Status.RED -> Color(0xFFD32F2F); Status.YELLOW -> Color(0xFFF9A825); Status.GREEN -> Color(0xFF2E7D32)
}
internal fun presetLabel(p: PlanPreset) = when (p) {
    PlanPreset.H72 -> "72 hours"
    PlanPreset.D7 -> "7 days"
    PlanPreset.D14 -> "14 days"
    PlanPreset.D30 -> "30 days"
    PlanPreset.M3 -> "3 months"
    PlanPreset.M6 -> "6 months"
    PlanPreset.Y1 -> "1 year"
    PlanPreset.CUSTOM -> "Custom"
}

private enum class LockerTab { LOCKER, EXPIRING, SHOPPING, PLANS }

@Composable
fun LockerRoute(vm: LockerViewModel = hiltViewModel()) {
    val state by vm.state.collectAsState()
    var openCategory by remember { mutableStateOf<Long?>(null) }
    var showAdd by remember { mutableStateOf(false) }
    var tab by remember { mutableStateOf(LockerTab.LOCKER) }
    var showHousehold by remember { mutableStateOf(false) }
    var selectedItemId by remember { mutableStateOf<Long?>(null) }
    val ui = state

    BackHandler(enabled = showHousehold || (selectedItemId != null) || (openCategory != null)) {
        when {
            selectedItemId != null -> selectedItemId = null
            showHousehold -> showHousehold = false
            else -> openCategory = null
        }
    }

    val activity = androidx.activity.compose.LocalActivity.current
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Locker") },
                actions = {
                    ui?.let {
                        val status = when {
                            it.readiness < 0.5 -> Status.RED
                            it.readiness < 1.0 -> Status.YELLOW
                            else -> Status.GREEN
                        }
                        Text(
                            text = buildAnnotatedString {
                                withStyle(
                                    SpanStyle(
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 13.sp,
                                    ),
                                ) {
                                    append("Total Preparedness ")
                                }
                                withStyle(
                                    SpanStyle(
                                        color = statusColor(status),
                                        fontSize = 20.sp,
                                        fontWeight = FontWeight.SemiBold,
                                    ),
                                ) {
                                    append("${(it.readiness * 100).toInt()}%")
                                }
                            },
                            maxLines = 1,
                            modifier = Modifier.padding(end = 16.dp),
                        )
                    }
                },
                navigationIcon = {
                    IconButton(
                        onClick = {
                            when {
                                selectedItemId != null -> selectedItemId = null
                                showHousehold -> showHousehold = false
                                openCategory != null -> openCategory = null
                                else -> activity?.finish()
                            }
                        },
                    ) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = tab == LockerTab.LOCKER && !showHousehold,
                    onClick = { tab = LockerTab.LOCKER; showHousehold = false },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Locker") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.EXPIRING && !showHousehold,
                    onClick = { tab = LockerTab.EXPIRING; showHousehold = false },
                    icon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
                    label = { Text("Expiring") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.SHOPPING && !showHousehold,
                    onClick = { tab = LockerTab.SHOPPING; showHousehold = false },
                    icon = { Icon(Icons.Filled.ShoppingCart, contentDescription = null) },
                    label = { Text("Shopping") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.PLANS && !showHousehold,
                    onClick = { tab = LockerTab.PLANS; showHousehold = false },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = { Text("Plans") },
                )
                NavigationBarItem(
                    selected = showHousehold,
                    onClick = { showHousehold = true },
                    icon = { Icon(Icons.Filled.Person, contentDescription = null) },
                    label = { Text("Dependents") },
                )
            }
        },
        floatingActionButton = { FloatingActionButton(onClick = { showAdd = true }) { Text("+") } },
    ) { pad ->
        if (ui == null) {
            Box(Modifier.padding(pad).fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            return@Scaffold
        }
        Column(Modifier.padding(pad).padding(horizontal = 16.dp)) {
            when {
                showHousehold -> HouseholdScreen(ui, vm) { showHousehold = false }
                tab == LockerTab.EXPIRING -> ExpiringScreen(ui) { selectedItemId = it.id }
                tab == LockerTab.SHOPPING -> ShoppingScreen(ui, vm) { selectedItemId = it.id }
                tab == LockerTab.PLANS -> PlansScreen(ui, vm) { showHousehold = true }
                else -> {
                    val cat = ui.categories.firstOrNull { it.category.id == openCategory }
                    if (cat == null) HomeScreen(ui, vm, onOpen = { openCategory = it }) { selectedItemId = it.id }
                    else CategoryScreen(cat, vm, ui.settings.storedWaterGallons) { selectedItemId = it.id }
                }
            }
        }
        val selectedItem = ui.categories.flatMap { it.items }.firstOrNull { it.item.id == selectedItemId }?.item
            ?: ui.expiring.firstOrNull { it.id == selectedItemId }
        selectedItem?.let { selected ->
            ItemDetailSheet(
                item = selected,
                onDismiss = { selectedItemId = null },
                onSave = { vm.saveItem(it); selectedItemId = null },
            ) { vm.deleteItem(it); selectedItemId = null }
        }
        if (showAdd) {
            AddItemDialog(
                categories = ui.categories.map { it.category },
                defaultCategoryId = openCategory ?: ui.categories.firstOrNull()?.category?.id ?: 0L,
                onDismiss = { showAdd = false },
                onSave = { item, newCat -> vm.addCustomItem(item, newCat); showAdd = false },
            )
        }
    }
}

private enum class GroupMode { CATEGORY, SCENARIO, LOCATION }

@Composable
private fun ItemRow(st: ItemState, onOpenItem: (ItemEntity) -> Unit) {
    Card(Modifier.fillMaxWidth().clickable { onOpenItem(st.item) }) {
        Column(Modifier.padding(12.dp)) {
            Text(st.item.name, style = MaterialTheme.typography.bodyLarge)
            Text("${fmt(st.onHand)} / ${fmt(st.target)} ${st.item.unit}", color = statusColor(st.status))
            st.daysOfSupply?.let { Text("${fmt(it)} days of supply", style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun GroupCard(title: String, states: List<ItemState>, onOpenItem: (ItemEntity) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("$title (${states.size})", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(
                progress = { TargetEngine.readiness(states).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            states.forEach { ItemRow(it, onOpenItem) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> SelectField(
    label: String,
    value: String,
    options: List<T>,
    optionLabel: (T) -> String,
    onSelect: (T) -> Unit,
) {
    var open by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }) {
        OutlinedTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable),
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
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

@Composable
private fun HomeScreen(
    ui: LockerUiState,
    vm: LockerViewModel,
    onOpen: (Long) -> Unit,
    onOpenItem: (ItemEntity) -> Unit,
) {
    var mode by remember { mutableStateOf(GroupMode.CATEGORY) }
    val scenarioOptions = listOf("All" to null, "Bugout" to Scenario.BUGOUT, "Bug-in" to Scenario.BUG_IN)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SelectField(
            label = "Preparedness Duration",
            value = presetLabel(ui.settings.planPreset),
            options = PlanPreset.entries,
            optionLabel = { presetLabel(it) },
            onSelect = { vm.selectPlan(it) },
        )
        if (ui.settings.planPreset == PlanPreset.CUSTOM) {
            OutlinedTextField(
                value = ui.settings.customPlanDays.toString(),
                onValueChange = { it.toIntOrNull()?.let(vm::setCustomDays) },
                label = { Text("Custom plan (days)") }, singleLine = true
            )
        }
        SelectField(
            label = "Scenario",
            value = scenarioOptions.first { it.second == ui.scenarioFilter }.first,
            options = scenarioOptions,
            optionLabel = { it.first },
            onSelect = { vm.setScenarioFilter(it.second) },
        )
        SelectField(
            label = "Group by",
            value = mode.name.lowercase().replaceFirstChar { it.titlecase() },
            options = GroupMode.entries,
            optionLabel = { it.name.lowercase().replaceFirstChar { c -> c.titlecase() } },
            onSelect = { mode = it },
        )
        when (mode) {
            GroupMode.CATEGORY -> LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(ui.categories) { c ->
                    Card(Modifier.fillMaxWidth().clickable { onOpen(c.category.id) }) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${c.category.name} (${c.items.size})", style = MaterialTheme.typography.titleSmall)
                            LinearProgressIndicator(progress = { c.progress.toFloat().coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                        }
                    }
                }
            }
            GroupMode.SCENARIO -> {
                val all = ui.categories.flatMap { it.items }
                val groups = listOf(
                    "Bugout" to all.filter { it.item.scenario != Scenario.BUG_IN },
                    "Bug-in" to all.filter { it.item.scenario != Scenario.BUGOUT },
                )
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { (title, states) -> GroupCard(title, states, onOpenItem) }
                }
            }
            GroupMode.LOCATION -> {
                val all = ui.categories.flatMap { it.items }
                val groups = all.groupBy { it.item.location?.takeIf { l -> l.isNotBlank() } ?: "Unassigned" }
                    .entries.asSequence().sortedWith(compareBy({ it.key == "Unassigned" }, { it.key.lowercase() })).toList()
                    .map { it.key to it.value }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { (title, states) -> GroupCard(title, states, onOpenItem) }
                }
            }
        }
    }
}

@Composable
private fun CategoryScreen(
    c: CategoryUi,
    vm: LockerViewModel,
    storedWaterGallons: Double,
    onOpenItem: (ItemEntity) -> Unit,
) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item { Text(c.category.name, style = MaterialTheme.typography.titleLarge) }
        if (c.category.name == "Water") {
            item {
                var gallonsText by remember(storedWaterGallons) {
                    mutableStateOf(if (storedWaterGallons == 0.0) "" else fmt(storedWaterGallons))
                }
                OutlinedTextField(
                    value = gallonsText,
                    onValueChange = { text ->
                        gallonsText = text
                        text.toDoubleOrNull()?.let { vm.setStoredWaterGallons(it) }
                    },
                    label = { FieldLabel("Stored water (gallons)", HELP_STORED_WATER) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp),
                )
            }
        }
            items(c.items.filter { !it.item.hidden }, key = { it.item.id }) { st ->
                Card(Modifier.fillMaxWidth().clickable { onOpenItem(st.item) }) {
                    Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(st.item.name, style = MaterialTheme.typography.bodyLarge)
                            Text("${fmt(st.onHand)} / ${fmt(st.target)} ${st.item.unit}", color = statusColor(st.status))
                            st.daysOfSupply?.let { Text("${fmt(it)} days of supply", style = MaterialTheme.typography.bodySmall) }
                        }
                        TextButton(onClick = { vm.adjust(st.item.id, -1.0) }) { Text("-") }
                        TextButton(onClick = { vm.adjust(st.item.id, 1.0) }) { Text("+") }
                    }
                }
            }
            if (c.hiddenItems.isNotEmpty()) {
                item {
                    Text(
                        "Hidden items",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.padding(top = 12.dp, bottom = 4.dp),
                    )
                }
                items(c.hiddenItems, key = { it.item.id }) { st ->
                    Card(Modifier.fillMaxWidth().clickable { onOpenItem(st.item) }) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(st.item.name, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text("${fmt(st.onHand)} / ${fmt(st.target)} ${st.item.unit}", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            TextButton(onClick = { vm.unhideItem(st.item) }) { Text("Unhide") }
                        }
                    }
                }
            }
        }
}

@Composable
private fun AddItemDialog(
    categories: List<CategoryEntity>, defaultCategoryId: Long,
    onDismiss: () -> Unit, onSave: (ItemEntity, String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    var onHand by remember { mutableStateOf("0") }

    var catId by remember { mutableLongStateOf(defaultCategoryId) }
    var newCat by remember { mutableStateOf("") }
    var scenario by remember { mutableStateOf(Scenario.BOTH) }
    var catMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add supply") },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                OutlinedTextField(name, { name = it }, label = { FieldLabel("Name", HELP_NAME) }, singleLine = true)
                UnitTextField(unit, { unit = it }, help = HELP_UNIT)
                OutlinedTextField(onHand, { onHand = it }, label = { FieldLabel("On hand", HELP_ON_HAND) }, singleLine = true)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) {
                        TextButton(onClick = { catMenu = true }) { Text("Category: ${categories.firstOrNull { it.id == catId }?.name ?: "-"}") }
                        DropdownMenu(catMenu, { catMenu = false }) {
                            categories.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { catId = c.id; catMenu = false }) }
                        }
                    }
                    HelpIcon("Category", HELP_CATEGORY)
                }
                OutlinedTextField(newCat, { newCat = it }, label = { FieldLabel("Or new category (optional)", HELP_NEW_CATEGORY) }, singleLine = true)
                DropdownRow(
                    label = "Scenario",
                    value = scenarioLabel(scenario),
                    options = Scenario.entries,
                    optionLabel = { scenarioLabel(it) },
                    onSelect = { scenario = it },
                    help = HELP_SCENARIO,
                )
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(
                    ItemEntity(
                        categoryId = catId, name = name.trim(), unit = unit.trim().ifBlank { "Each (EA)" },
                        onHand = onHand.toDoubleOrNull() ?: 0.0,
                        ruleType = RuleType.PER_LOCATION, isCustom = true,
                        scenario = scenario,
                    ),
                    newCat.ifBlank { null }
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
