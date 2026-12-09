@file:OptIn(ExperimentalMaterial3Api::class)

package com.example.arkmobile.locker.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.ShoppingCart
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import com.example.arkmobile.locker.data.*
import com.example.arkmobile.locker.domain.*

internal fun fmt(d: Double) = if ((d % 1.0) == 0.0) d.toLong().toString() else "%.1f".format(d)
internal fun statusColor(s: Status) = when (s) {
    Status.RED -> Color(0xFFD32F2F); Status.YELLOW -> Color(0xFFF9A825); Status.GREEN -> Color(0xFF2E7D32)
}
internal fun presetLabel(p: PlanPreset) = when (p) {
    PlanPreset.H72 -> "72 hours"; PlanPreset.D30 -> "30 days"; PlanPreset.M3 -> "3 months"
    PlanPreset.M6 -> "6 months"; PlanPreset.Y1 -> "1 year"; PlanPreset.CUSTOM -> "Custom"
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
                    selected = tab == LockerTab.LOCKER,
                    onClick = { tab = LockerTab.LOCKER },
                    icon = { Icon(Icons.Filled.Home, contentDescription = null) },
                    label = { Text("Locker") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.EXPIRING,
                    onClick = { tab = LockerTab.EXPIRING },
                    icon = { Icon(Icons.Filled.DateRange, contentDescription = null) },
                    label = { Text("Expiring") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.SHOPPING,
                    onClick = { tab = LockerTab.SHOPPING },
                    icon = { Icon(Icons.Filled.ShoppingCart, contentDescription = null) },
                    label = { Text("Shopping List") },
                )
                NavigationBarItem(
                    selected = tab == LockerTab.PLANS,
                    onClick = { tab = LockerTab.PLANS },
                    icon = { Icon(Icons.AutoMirrored.Filled.List, contentDescription = null) },
                    label = { Text("Plans") },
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
                    if (cat == null) HomeScreen(ui, vm, onOpen = { openCategory = it }, onOpenHousehold = { showHousehold = true }) { selectedItemId = it.id }
                    else CategoryScreen(cat, vm) { selectedItemId = it.id }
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

private fun fmtWeight(grams: Double): String =
    if (grams >= 1000.0) "%.1f kg".format(grams / 1000.0) else "${grams.toLong()} g"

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
private fun GroupCard(title: String, states: List<ItemState>, showWeight: Boolean, onOpenItem: (ItemEntity) -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val weight = if (showWeight) " • bag ${fmtWeight(states.sumOf { it.item.weightGrams ?: 0.0 })}" else ""
            Text("$title (${states.size})$weight", style = MaterialTheme.typography.titleSmall)
            LinearProgressIndicator(
                progress = { TargetEngine.readiness(states).toFloat().coerceIn(0f, 1f) },
                modifier = Modifier.fillMaxWidth(),
            )
            states.forEach { ItemRow(it, onOpenItem) }
        }
    }
}

@Composable
private fun HomeScreen(
    ui: LockerUiState,
    vm: LockerViewModel,
    onOpen: (Long) -> Unit,
    onOpenHousehold: () -> Unit,
    onOpenItem: (ItemEntity) -> Unit,
) {
    var mode by remember { mutableStateOf(GroupMode.CATEGORY) }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PlanPreset.entries.forEach { p ->
                FilterChip(selected = ui.settings.planPreset == p, onClick = { vm.selectPlan(p) }, label = { Text(presetLabel(p)) })
            }
        }
        if (ui.settings.planPreset == PlanPreset.CUSTOM) {
            OutlinedTextField(
                value = ui.settings.customPlanDays.toString(),
                onValueChange = { it.toIntOrNull()?.let(vm::setCustomDays) },
                label = { Text("Custom plan (days)") }, singleLine = true
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            listOf("All" to null, "Bugout" to Scenario.BUGOUT, "Bug-in" to Scenario.BUG_IN).forEach { (l, s) ->
                FilterChip(selected = ui.scenarioFilter == s, onClick = { vm.setScenarioFilter(s) }, label = { Text(l) })
            }
            TextButton(onClick = onOpenHousehold) { Text("Household") }
        }
        Text("Readiness ${(ui.readiness * 100).toInt()}% for ${ui.planDays} days", style = MaterialTheme.typography.titleMedium)
        ui.waterCoverage?.let {
            Text("Water: ${fmt(it.storedDays)} days stored + ${fmt(it.treatableDays)} treatable = ${fmt(it.total)} of ${ui.planDays} days")
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            GroupMode.entries.forEach { m ->
                FilterChip(
                    selected = mode == m,
                    onClick = { mode = m },
                    label = { Text(m.name.lowercase().replaceFirstChar { it.titlecase() }) },
                )
            }
        }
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
                    items(groups) { (title, states) -> GroupCard(title, states, showWeight = false, onOpenItem) }
                }
            }
            GroupMode.LOCATION -> {
                val all = ui.categories.flatMap { it.items }
                val groups = all.groupBy { it.item.location?.takeIf { l -> l.isNotBlank() } ?: "Unassigned" }
                    .entries.asSequence().sortedWith(compareBy({ it.key == "Unassigned" }, { it.key.lowercase() })).toList()
                    .map { it.key to it.value }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(groups) { (title, states) -> GroupCard(title, states, showWeight = true, onOpenItem) }
                }
            }
        }
    }
}

@Composable
private fun CategoryScreen(c: CategoryUi, vm: LockerViewModel, onOpenItem: (ItemEntity) -> Unit) {
    Column {
        Text(c.category.name, style = MaterialTheme.typography.titleLarge)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(c.items, key = { it.item.id }) { st ->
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
        }
    }
}

@Composable
private fun AddItemDialog(
    categories: List<CategoryEntity>, defaultCategoryId: Long,
    onDismiss: () -> Unit, onSave: (ItemEntity, String?) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("each") }
    var onHand by remember { mutableStateOf("0") }
    var rate by remember { mutableStateOf("1") }
    var rule by remember { mutableStateOf(RuleType.PER_HOUSEHOLD) }
    var catId by remember { mutableLongStateOf(defaultCategoryId) }
    var newCat by remember { mutableStateOf("") }
    var manualTarget by remember { mutableStateOf("") }
    var scenario by remember { mutableStateOf(Scenario.BOTH) }
    var ruleMenu by remember { mutableStateOf(false) }
    var catMenu by remember { mutableStateOf(false) }
    var scenarioMenu by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add supply") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                OutlinedTextField(unit, { unit = it }, label = { Text("Unit") }, singleLine = true)
                OutlinedTextField(onHand, { onHand = it }, label = { Text("On hand") }, singleLine = true)
                Box {
                    TextButton(onClick = { catMenu = true }) { Text("Category: ${categories.firstOrNull { it.id == catId }?.name ?: "-"}") }
                    DropdownMenu(catMenu, { catMenu = false }) {
                        categories.forEach { c -> DropdownMenuItem(text = { Text(c.name) }, onClick = { catId = c.id; catMenu = false }) }
                    }
                }
                OutlinedTextField(newCat, { newCat = it }, label = { Text("Or new category (optional)") }, singleLine = true)
                Box {
                    TextButton(onClick = { ruleMenu = true }) { Text("Rule: ${rule.name}") }
                    DropdownMenu(ruleMenu, { ruleMenu = false }) {
                        RuleType.entries.forEach { r -> DropdownMenuItem(text = { Text(r.name) }, onClick = { rule = r; ruleMenu = false }) }
                    }
                }
                OutlinedTextField(rate, { rate = it }, label = { Text("Rate / amount") }, singleLine = true)
                OutlinedTextField(
                    manualTarget, { manualTarget = it },
                    label = { Text("Manual target (blank = rule-based, 0 = no target)") }, singleLine = true
                )
                Box {
                    TextButton(onClick = { scenarioMenu = true }) { Text("Scenario: ${scenarioLabel(scenario)}") }
                    DropdownMenu(scenarioMenu, { scenarioMenu = false }) {
                        Scenario.entries.forEach { s ->
                            DropdownMenuItem(text = { Text(scenarioLabel(s)) }, onClick = { scenario = s; scenarioMenu = false })
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(enabled = name.isNotBlank(), onClick = {
                onSave(
                    ItemEntity(
                        categoryId = catId, name = name.trim(), unit = unit.trim(),
                        onHand = onHand.toDoubleOrNull() ?: 0.0,
                        ruleType = rule, rate = rate.toDoubleOrNull() ?: 1.0, isCustom = true,
                        manualTarget = manualTarget.takeIf { it.isNotBlank() }?.toDoubleOrNull(),
                        scenario = scenario,
                    ),
                    newCat.ifBlank { null }
                )
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
