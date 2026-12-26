package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkFieldGreen
import com.example.arkmobile.shared.ArkHeader
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.*
import com.example.arkmobile.shared.model.ChatEngineState
import com.example.arkmobile.shared.model.EngineStatus
import com.example.arkmobile.shared.model.WeightStage
import com.example.arkmobile.shared.model.formatBytes
import org.jetbrains.compose.resources.stringResource

class ChatLine(val fromUser: Boolean, text: String) {
    var text by mutableStateOf(text)
}

@Composable
fun ChatScreen(
    identify: Boolean,
    lines: MutableList<ChatLine>,
    engine: ChatEngineState,
    plants: com.example.arkmobile.shared.identify.PlantEngineState,
    onBack: () -> Unit,
    onPhoto: () -> Unit,
    onAskInChat: () -> Unit,
    onPlantDatabase: () -> Unit,
    onSend: (String, String, String, String) -> Unit,
    onClear: () -> Unit,
) {
    var mode by remember(identify) { mutableStateOf(identify) }
    var menu by remember { mutableStateOf(false) }
    var prompts by remember { mutableStateOf(false) }
    var showDownload by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    val missing = stringResource(Res.string.setting_ai_missing, "—", "—")
    val missLine = stringResource(Res.string.chat_no_library_match)
    val bibleLine = stringResource(Res.string.chat_no_bible)
    val missingPlant = stringResource(Res.string.identify_model_missing)
    val plantDbNote = stringResource(Res.string.plant_db_not_in_build)
    val promptLabels = listOf(
        stringResource(Res.string.quick_water),
        stringResource(Res.string.quick_first_aid),
        stringResource(Res.string.quick_shelter),
        stringResource(Res.string.quick_fire_starting),
        stringResource(Res.string.quick_food_storage),
        stringResource(Res.string.quick_emergency_comms),
        stringResource(Res.string.quick_medical_triage),
        stringResource(Res.string.quick_bleeding_control),
        stringResource(Res.string.quick_evacuation_plan),
        stringResource(Res.string.quick_power_outage),
        stringResource(Res.string.quick_situational_awareness),
        stringResource(Res.string.quick_survival_checklist),
    )
    val statusText = when (engine.status) {
        EngineStatus.Unloaded -> stringResource(Res.string.ai_status_unloaded)
        EngineStatus.Loading -> stringResource(Res.string.ai_status_loading)
        EngineStatus.Ready -> stringResource(Res.string.ai_status_ready)
        EngineStatus.Generating -> stringResource(Res.string.ai_status_generating)
    }
    ArkPage(
        title = stringResource(Res.string.menu_ai_chat),
        onBack = onBack,
        trailing = {
            TextButton(onClick = { menu = true }) {
                androidx.compose.foundation.Image(
                    painter = org.jetbrains.compose.resources.painterResource(Res.drawable.ic_circle_down),
                    contentDescription = stringResource(Res.string.ai_menu_title),
                    modifier = Modifier.size(24.dp),
                )
            }
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ai_menu_model_management)) },
                    onClick = { showDownload = !showDownload; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ai_menu_chat_mode)) },
                    onClick = { mode = false; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ai_menu_identify_mode)) },
                    onClick = { mode = true; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ai_menu_quick_prompts)) },
                    onClick = { prompts = true; menu = false },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.ai_menu_clear_chat)) },
                    onClick = {
                        onClear()
                        notice = "cleared"
                        menu = false
                    },
                )
            }
            DropdownMenu(expanded = prompts, onDismissRequest = { prompts = false }) {
                promptLabels.forEach { label ->
                    DropdownMenuItem(
                        text = { Text(label) },
                        onClick = { draft = label; prompts = false },
                    )
                }
            }
        },
    ) {
        Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
            if (mode) {
                OutlinedButton(onClick = { notice = plantDbNote; onPlantDatabase() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                    Text(stringResource(Res.string.plant_db_download_button), color = ArkAccent)
                }
                if (plants.note.isNotEmpty()) {
                    Text(plants.note, color = ArkMuted, fontSize = 13.sp)
                }
                if (plants.ready) {
                    Text(stringResource(Res.string.ai_status_ready), color = ArkText)
                    TextButton(onClick = { plants.deleteAll() }) {
                        Text(stringResource(Res.string.ai_delete_model), color = ArkAccent)
                    }
                } else if (plants.busy) {
                    Text(stringResource(Res.string.ai_status_loading), color = ArkText)
                    TextButton(onClick = { plants.cancelDownload() }) {
                        Text(stringResource(Res.string.download_cancel), color = ArkAccent)
                    }
                } else {
                    OutlinedButton(onClick = { plants.startDownload() }, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                        Text(stringResource(Res.string.identify_requirements_download_button), color = ArkAccent)
                    }
                }
            }
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                val menuWidth = maxWidth + 32.dp
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { showDownload = !showDownload }
                        .padding(vertical = 4.dp),
                ) {
                    Text(
                        stringResource(Res.string.label_local_ai_status),
                        color = ArkMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                    Row(
                        Modifier.fillMaxWidth().padding(top = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(statusText, color = ArkText, modifier = Modifier.weight(1f))
                        val online = engine.loadedId != null
                        Text(
                            stringResource(if (online) Res.string.ai_network_online else Res.string.ai_network_offline),
                            color = if (online) ArkFieldGreen else ArkMuted,
                            modifier = Modifier.padding(end = 8.dp),
                        )
                        androidx.compose.foundation.Image(
                            painter = org.jetbrains.compose.resources.painterResource(Res.drawable.ic_circle_down),
                            contentDescription = stringResource(Res.string.ai_menu_model_management),
                            modifier = Modifier.size(20.dp),
                        )
                    }
                    val active = engine.rows.firstOrNull { it.busy || (it.stage == WeightStage.Partial && it.received > 0L) }
                    if (active != null) {
                        val progress = (active.received.toFloat() / active.model.bytes.toFloat()).coerceIn(0f, 1f)
                        LinearProgressIndicator(
                            progress = { progress },
                            modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                            color = ArkAccent,
                        )
                        Text(
                            active.model.name + " · " + formatBytes(active.received) + " / " + formatBytes(active.model.bytes),
                            color = ArkMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp),
                        )
                    }
                }
                DropdownMenu(
                    expanded = showDownload,
                    onDismissRequest = { showDownload = false },
                    modifier = Modifier.width(menuWidth),
                ) {
                    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 2.dp)) {
                        engine.rows.forEach { row ->
                            val selected = engine.selectedId == row.model.id
                            val ramGb = row.model.minRamBytes / (1024L * 1024L * 1024L)
                            val progress = (row.received.toFloat() / row.model.bytes.toFloat()).coerceIn(0f, 1f)
                            val active = row.busy || (row.stage == WeightStage.Partial && row.received > 0L)
                            val installed = row.stage == WeightStage.Ready
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .then(
                                        when {
                                            row.busy -> Modifier
                                            installed -> Modifier.clickable {
                                                engine.loadModel(row.model.id)
                                            }
                                            else -> Modifier.clickable {
                                                engine.startDownload(row.model.id)
                                            }
                                        },
                                    )
                                    .padding(vertical = 2.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        row.model.name + if (row.model.id == engine.recommendedId) " · " + stringResource(Res.string.ai_recommended) else "",
                                        color = if (selected) ArkAccent else ArkText,
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        fontSize = 14.sp,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        formatBytes(row.model.bytes) + " · " + ramGb + " GB RAM",
                                        color = ArkMuted,
                                        fontSize = 11.sp,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    if (active) {
                                        Column(Modifier.weight(1f)) {
                                            LinearProgressIndicator(
                                                progress = { progress },
                                                modifier = Modifier.fillMaxWidth(),
                                                color = ArkAccent,
                                            )
                                            Text(
                                                formatBytes(row.received) + " / " + formatBytes(row.model.bytes),
                                                color = ArkMuted,
                                                fontSize = 10.sp,
                                            )
                                        }
                                    } else if (installed) {
                                        Text(
                                            stringResource(Res.string.ai_installed),
                                            color = ArkFieldGreen,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier.weight(1f),
                                        )
                                    } else {
                                        Text(
                                            when (row.stage) {
                                                WeightStage.Partial -> formatBytes(row.received)
                                                else -> ""
                                            },
                                            color = ArkMuted,
                                            fontSize = 11.sp,
                                            modifier = Modifier.weight(1f),
                                        )
                                    }
                                    if (!row.busy && row.stage != WeightStage.Ready) {
                                        CompactMenuButton(
                                            stringResource(if (row.stage == WeightStage.Partial) Res.string.ai_resume else Res.string.ai_install),
                                        ) { engine.startDownload(row.model.id) }
                                    }
                                    if (row.busy) {
                                        CompactMenuButton(stringResource(Res.string.download_cancel)) { engine.cancelDownload() }
                                    }
                                    if (row.stage != WeightStage.Absent) {
                                        CompactMenuButton(stringResource(Res.string.ai_delete_model)) { engine.delete(row.model.id) }
                                    }
                                }
                                if (row.note.isNotEmpty()) {
                                    Text(row.note, color = ArkAccent, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
            }
            if (notice == "cleared") {
                Text(stringResource(Res.string.ai_menu_chat_cleared), color = ArkMuted, fontSize = 13.sp)
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth().padding(vertical = 8.dp)) {
                items(lines) { line ->
                    Text(
                        line.text,
                        color = if (line.fromUser) ArkAccent else ArkText,
                        fontWeight = if (line.fromUser) FontWeight.SemiBold else FontWeight.Normal,
                        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                    )
                }
            }
            if (mode) {
                OutlinedButton(
                    onClick = {
                        if (plants.ready) onPhoto() else notice = missingPlant
                    },
                    modifier = Modifier.padding(bottom = 8.dp),
                ) {
                    Text(stringResource(Res.string.identify_camera_button), color = ArkAccent)
                }
                if (lines.any { !it.fromUser }) {
                    OutlinedButton(onClick = onAskInChat, modifier = Modifier.padding(bottom = 8.dp)) {
                        Text(stringResource(Res.string.identify_ask_chat), color = ArkAccent)
                    }
                }
                Text(
                    stringResource(Res.string.identify_description_examples),
                    color = ArkMuted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(bottom = 8.dp),
                )
            }
            Row(
                modifier = Modifier.padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArkTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    modifier = Modifier.weight(1f),
                    placeholder = {
                        Text(
                            stringResource(
                                if (mode) Res.string.identify_prompt_hint else Res.string.prompt_hint,
                            ),
                        )
                    },
                )
                if (engine.generating) {
                    TextButton(onClick = { engine.stop() }) {
                        Text(stringResource(Res.string.ai_stop), color = ArkAccent)
                    }
                } else {
                    TextButton(
                        onClick = {
                            val text = draft.trim()
                            if (text.isNotEmpty()) {
                                onSend(text, missing, missLine, bibleLine)
                                draft = ""
                            }
                        },
                    ) { Text(stringResource(Res.string.btn_send), color = ArkAccent) }
                }
            }
        }
    }
}

@Composable
private fun CompactMenuButton(label: String, onClick: () -> Unit) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp),
        modifier = Modifier.height(28.dp),
    ) {
        Text(label, color = ArkAccent, fontSize = 12.sp)
    }
}
