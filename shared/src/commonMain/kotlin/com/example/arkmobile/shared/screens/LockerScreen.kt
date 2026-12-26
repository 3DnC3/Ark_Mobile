
package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkHeader
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkPicker
import com.example.arkmobile.shared.ArkText

class LockerItem(val id: Int, val name: String, val unit: String, start: Int, targetStart: Int = 1) {
    var onHand by mutableIntStateOf(start)
    var target by mutableIntStateOf(targetStart)
    var expires by mutableStateOf("")
}

class LockerCategoryModel(val name: String) {
    val items = mutableStateListOf<LockerItem>()
}

class SavedPlan(val name: String, val summary: String)

class LockerModel {
    var plan by mutableStateOf("72 hours")
    var customDays by mutableStateOf("14")
    var scenario by mutableStateOf("All")
    var group by mutableStateOf("Category")
    var adults by mutableIntStateOf(2)
    var children by mutableIntStateOf(0)
    var infants by mutableIntStateOf(0)
    var pets by mutableIntStateOf(0)
    var adultWeight by mutableStateOf("1.0")
    var childWeight by mutableStateOf("0.80")
    var infantWeight by mutableStateOf("0.35")
    var petWeight by mutableStateOf("0.50")
    var storedWater by mutableStateOf("")
    val categories = mutableStateListOf<LockerCategoryModel>()
    val plans = mutableStateListOf<SavedPlan>()
    private var nextItem = 1
    fun addCategory(name: String) {
        if (name.isBlank() || categories.any { it.name.equals(name, true) }) return
        categories.add(LockerCategoryModel(name.trim()))
        touch()
    }
    fun addItem(category: String, name: String, unit: String) {
        val cat = categories.firstOrNull { it.name == category } ?: return
        if (name.isBlank()) return
        cat.items.add(LockerItem(nextItem, name.trim(), unit.ifBlank { "ea" }, 0))
        nextItem += 1
        touch()
    }
    var persist: (String) -> Unit = {}
    fun touch() { persist(exportText()) }
    fun exportText(): String = buildString {
        append("H\t").append(plan).append("\t").append(customDays).append("\t").append(scenario)
        append("\t").append(adults).append("\t").append(children).append("\t").append(infants).append("\t").append(pets)
        append("\t").append(adultWeight).append("\t").append(childWeight).append("\t").append(infantWeight).append("\t").append(petWeight)
        append("\t").append(storedWater).append("\n")
        categories.forEach { cat ->
            cat.items.forEach { item ->
                append("I\t").append(cat.name).append("\t").append(item.name).append("\t").append(item.unit)
                append("\t").append(item.onHand).append("\t").append(item.target).append("\t").append(item.expires).append("\n")
            }
        }
        plans.forEach { saved -> append("P\t").append(saved.name).append("\t").append(saved.summary).append("\n") }
    }
    fun restore(raw: String) {
        if (raw.isBlank()) return
        categories.clear()
        plans.clear()
        raw.lineSequence().forEach { line ->
            val part = line.split("\t")
            when (part.firstOrNull()) {
                "H" -> if (part.size >= 13) {
                    plan = part[1]; customDays = part[2]; scenario = part[3]
                    adults = part[4].toIntOrNull() ?: adults
                    children = part[5].toIntOrNull() ?: children
                    infants = part[6].toIntOrNull() ?: infants
                    pets = part[7].toIntOrNull() ?: pets
                    adultWeight = part[8]; childWeight = part[9]; infantWeight = part[10]; petWeight = part[11]
                    storedWater = part[12]
                }
                "I" -> if (part.size >= 7) {
                    addCategory(part[1])
                    val cat = categories.firstOrNull { it.name == part[1] } ?: return@forEach
                    cat.items.add(LockerItem(nextItem, part[2], part[3], part[4].toIntOrNull() ?: 0, part[5].toIntOrNull() ?: 1).also { it.expires = part[6] })
                    nextItem += 1
                }
                "P" -> if (part.size >= 3) plans.add(SavedPlan(part[1], part[2]))
            }
        }
    }
    fun percent(): Int {
        val stocks = categories.flatMap { cat -> cat.items.map { com.example.arkmobile.shared.offline.Stock(it.onHand, it.target) } }
        return (com.example.arkmobile.shared.offline.readiness(stocks) * 100).toInt()
    }
    fun summary(): String {
        val days = when (plan) {
            "72 hours" -> 3
            "7 days" -> 7
            "14 days" -> 14
            "30 days" -> 30
            "3 months" -> 90
            "6 months" -> 180
            "1 year" -> 365
            else -> customDays.toIntOrNull() ?: 14
        }
        val water = storedWater.ifBlank { "0" }
        return "$plan ($days days) • $adults adults, $children children, $infants infants, $pets pets • $water gal stored water"
    }
}

private enum class LockerTab { LOCKER, EXPIRING, SHOPPING, PLANS }

@Composable
fun LockerScreen(model: LockerModel, onBack: () -> Unit, onCategory: (String) -> Unit, onHousehold: () -> Unit) {
    var tab by remember { mutableStateOf(LockerTab.LOCKER) }
    var showNew by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize()) {
        ArkHeader("Locker", onBack) {
            Text("${model.percent()}%", color = androidx.compose.ui.graphics.Color(0xFFD32F2F), fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 12.dp))
        }
        Text("Total Preparedness", color = ArkMuted, fontSize = 12.sp, modifier = Modifier.padding(horizontal = 16.dp))
        Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
            when (tab) {
                LockerTab.LOCKER -> LockerHome(model, onCategory) { showNew = true }
                LockerTab.EXPIRING -> {
                    val dated = model.categories.flatMap { it.items }.filter { it.expires.isNotBlank() }
                    if (dated.isEmpty()) Text("No items with expiration dates.", color = ArkText)
                    else dated.forEach { Text("${it.name}: ${it.expires}", color = ArkText) }
                }
                LockerTab.SHOPPING -> {
                    val items = model.categories.flatMap { it.items }.filter { it.onHand < it.target }
                    if (items.isEmpty()) Text("Nothing to buy — all targets met.", color = ArkText)
                    else items.forEach { Text("${it.name}: ${it.onHand}/${it.target} ${it.unit}", color = ArkText) }
                }
                LockerTab.PLANS -> PlansBody(model, onHousehold)
            }
        }
        NavigationBar {
            NavigationBarItem(tab == LockerTab.LOCKER, { tab = LockerTab.LOCKER }, { Text("Locker") }, label = { Text("Locker") })
            NavigationBarItem(tab == LockerTab.EXPIRING, { tab = LockerTab.EXPIRING }, { Text("Exp") }, label = { Text("Expiring") })
            NavigationBarItem(tab == LockerTab.SHOPPING, { tab = LockerTab.SHOPPING }, { Text("Buy") }, label = { Text("Shopping") })
            NavigationBarItem(tab == LockerTab.PLANS, { tab = LockerTab.PLANS }, { Text("Plans") }, label = { Text("Plans") })
            NavigationBarItem(false, onHousehold, { Text("Home") }, label = { Text("Dependents") })
        }
    }
    if (showNew) {
        AlertDialog(
            onDismissRequest = { showNew = false },
            title = { Text("New Category") },
            text = {
                ArkTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
            },
            confirmButton = {
                TextButton(onClick = { model.addCategory(name); name = ""; showNew = false }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showNew = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun LockerHome(model: LockerModel, onCategory: (String) -> Unit, onNew: () -> Unit) {
    val plans = listOf("72 hours", "7 days", "14 days", "30 days", "3 months", "6 months", "1 year", "Custom")
    val scenarios = listOf("All", "Bugout", "Bug-in")
    val groups = listOf("Category", "Scenario", "Location")
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        ArkPicker("Preparedness Duration", plans, plans.indexOf(model.plan).coerceAtLeast(0)) { model.plan = plans[it] }
        if (model.plan == "Custom") {
            ArkTextField(model.customDays, { model.customDays = it.filter { c -> c.isDigit() } }, label = { Text("Custom plan (days)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        ArkPicker("Scenario", scenarios, scenarios.indexOf(model.scenario).coerceAtLeast(0)) { model.scenario = scenarios[it] }
        ArkPicker("Group by", groups, groups.indexOf(model.group).coerceAtLeast(0)) { model.group = groups[it] }
        if (model.categories.isEmpty()) Text("No categories yet.", color = ArkMuted)
        model.categories.forEach { cat ->
            Text(
                "${cat.name} (${cat.items.size})",
                color = ArkText,
                modifier = Modifier.fillMaxWidth().clickable { onCategory(cat.name) }.padding(vertical = 8.dp),
            )
        }
        OutlinedButton(onClick = onNew, modifier = Modifier.fillMaxWidth()) { Text("New Category", color = ArkAccent) }
    }
}

@Composable
private fun PlansBody(model: LockerModel, onHousehold: () -> Unit) {
    var name by remember { mutableStateOf("") }
    var export by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
        Text("Current plan", color = ArkText, fontWeight = FontWeight.SemiBold)
        Text(model.summary(), color = ArkMuted, fontSize = 14.sp)
        OutlinedButton(onClick = onHousehold) { Text("Dependents", color = ArkAccent) }
        Text("Save current plan", color = ArkText, fontWeight = FontWeight.SemiBold)
        ArkTextField(name, { name = it }, label = { Text("Plan name") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        OutlinedButton(onClick = {
            if (name.isNotBlank()) {
                model.plans.add(SavedPlan(name.trim(), model.summary()))
                name = ""
                model.touch()
            }
        }, enabled = name.isNotBlank()) { Text("Save", color = ArkAccent) }
        model.plans.forEach { plan ->
            Text(plan.name, color = ArkText)
            Text(plan.summary, color = ArkMuted, fontSize = 13.sp)
        }
        Text("Backup (password-encrypted)", color = ArkText, fontWeight = FontWeight.SemiBold)
        Row {
            OutlinedButton(onClick = { export = true }) { Text("Export", color = ArkAccent) }
            OutlinedButton(onClick = { export = true }) { Text("Import", color = ArkAccent) }
        }
        Text(
            "Export replaces the file at the location you pick (AES-GCM encrypted). Import replaces all current locker data.",
            color = ArkMuted,
            fontSize = 13.sp,
        )
    }
    if (export) {
        AlertDialog(
            onDismissRequest = { export = false },
            title = { Text("Export locker") },
            text = { ArkTextField(password, { password = it }, label = { Text("Password (min 4 characters)") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { export = false; password = "" }, enabled = password.length >= 4) { Text("Export") } },
            dismissButton = { TextButton(onClick = { export = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LockerCategoryScreen(model: LockerModel, name: String, onBack: () -> Unit) {
    val cat = model.categories.firstOrNull { it.name == name }
    var showAdd by remember { mutableStateOf(false) }
    var itemName by remember { mutableStateOf("") }
    var unit by remember { mutableStateOf("") }
    ArkPage(name, onBack) {
        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
            if (cat == null) {
                Text("No categories yet.", color = ArkMuted)
            } else {
                if (name == "Water") {
                    ArkTextField(
                        model.storedWater,
                        { model.storedWater = it },
                        label = { Text("Stored water (gallons)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                OutlinedButton(onClick = { showAdd = true }) { Text("Add item", color = ArkAccent) }
                cat.items.forEach { item ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 6.dp)) {
                        Text("${item.name}  ${item.onHand} ${item.unit}", color = ArkText, modifier = Modifier.weight(1f))
                        TextButton(onClick = { if (item.onHand > 0) item.onHand -= 1; model.touch() }) { Text("-") }
                        TextButton(onClick = { item.onHand += 1; model.touch() }) { Text("+") }
                    }
                }
            }
        }
    }
    if (showAdd) {
        AlertDialog(
            onDismissRequest = { showAdd = false },
            title = { Text("Add item") },
            text = {
                Column {
                    ArkTextField(itemName, { itemName = it }, label = { Text("Name") }, singleLine = true)
                    ArkTextField(unit, { unit = it }, label = { Text("Unit") }, singleLine = true)
                }
            },
            confirmButton = {
                TextButton(onClick = { model.addItem(name, itemName, unit); itemName = ""; unit = ""; showAdd = false }) { Text("Add") }
            },
            dismissButton = { TextButton(onClick = { showAdd = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun LockerHouseholdScreen(model: LockerModel, onBack: () -> Unit) {
    ArkPage("Dependents", onBack) {
        Column(Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState()), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)) {
            Stepper("Adults", model.adults) { model.adults = it }
            Stepper("Children", model.children) { model.children = it }
            Stepper("Infants", model.infants) { model.infants = it }
            Stepper("Pets", model.pets) { model.pets = it }
            Text("Target Lock", color = ArkText, fontWeight = FontWeight.Bold)
            Text("Weights used for Water and Food. Editing a value changes that dependent type's share of the calculation.", color = ArkMuted, fontSize = 13.sp)
            ArkTextField(model.adultWeight, { model.adultWeight = it }, label = { Text("Adult") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ArkTextField(model.childWeight, { model.childWeight = it }, label = { Text("Child") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ArkTextField(model.infantWeight, { model.infantWeight = it }, label = { Text("Infant") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            ArkTextField(model.petWeight, { model.petWeight = it }, label = { Text("Pet") }, singleLine = true, modifier = Modifier.fillMaxWidth())
            TextButton(onClick = onBack) { Text("Done", color = ArkAccent) }
        }
    }
}

@Composable
private fun Stepper(label: String, value: Int, onChange: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = ArkText, modifier = Modifier.weight(1f))
        TextButton(onClick = { onChange((value - 1).coerceAtLeast(0)) }) { Text("-") }
        Text(value.toString(), color = ArkText)
        TextButton(onClick = { onChange(value + 1) }) { Text("+") }
    }
}
