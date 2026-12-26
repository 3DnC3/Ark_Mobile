package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkScroll
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.*
import com.example.arkmobile.shared.launchBackground
import com.example.arkmobile.shared.offline.CommsModel
import com.example.arkmobile.shared.onUi
import org.jetbrains.compose.resources.stringResource

@Composable
fun CommsScreen(model: CommsModel, onBack: () -> Unit, onNode: () -> Unit, onNewThread: () -> Unit) {
    DisposableEffect(model) {
        model.requestPermission()
        onDispose { model.bridge?.stop() }
    }
    ArkPage(stringResource(Res.string.menu_comms), onBack) {
        ArkScroll {
            TextButton(onClick = onNode) { Text(stringResource(Res.string.comms_node_name), color = ArkAccent) }
            OutlinedButton(onClick = { model.bridge?.disconnect() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.comms_disconnect), color = ArkAccent)
            }
            Text(model.detail, color = ArkMuted, fontSize = 13.sp)
            Text(stringResource(Res.string.comms_nearby_radios), color = ArkText)
            if (model.radios.isEmpty()) Text(stringResource(Res.string.comms_no_nodes), color = ArkMuted, fontSize = 14.sp)
            model.radios.forEach { radio ->
                Text(radio.name, color = ArkAccent, modifier = Modifier.fillMaxWidth().clickable { model.bridge?.connect(radio.address) }.padding(vertical = 6.dp))
            }
            Text(stringResource(Res.string.comms_conversations), color = ArkText, modifier = Modifier.padding(top = 8.dp))
            if (model.nodes.isEmpty()) Text(stringResource(Res.string.comms_empty), color = ArkMuted, fontSize = 14.sp)
            model.nodes.forEach { node ->
                Text(node.label, color = ArkText, modifier = Modifier.fillMaxWidth().clickable { model.selected = node.id; onNewThread() }.padding(vertical = 4.dp))
            }
            OutlinedButton(onClick = onNewThread, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.comms_new_direct), color = ArkAccent)
            }
        }
    }
}

@Composable
fun CommsNodeScreen(model: CommsModel, onBack: () -> Unit) {
    var note by remember { mutableStateOf("") }
    ArkPage(stringResource(Res.string.comms_node_name), onBack) {
        ArkScroll {
            Text(stringResource(Res.string.comms_name_help), color = ArkMuted, fontSize = 14.sp)
            ArkTextField(model.longName, { model.longName = it }, label = { Text(stringResource(Res.string.comms_long_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            ArkTextField(model.shortName, { model.shortName = it.take(4) }, label = { Text(stringResource(Res.string.comms_short_name)) }, modifier = Modifier.fillMaxWidth(), singleLine = true)
            OutlinedButton(onClick = {
                launchBackground {
                    val message = model.bridge?.saveNames(model.longName, model.shortName)
                    onUi { note = message ?: "Saved" }
                }
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(Res.string.comms_save_name), color = ArkAccent) }
            if (note.isNotEmpty()) Text(note, color = ArkMuted, fontSize = 14.sp)
        }
    }
}

@Composable
fun CommsThreadScreen(model: CommsModel, onBack: () -> Unit) {
    var draft by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    ArkPage(stringResource(Res.string.comms_new_direct), onBack) {
        Column(Modifier.padding(16.dp)) {
            val peer = model.nodes.firstOrNull { it.id == model.selected }
            Text(peer?.label ?: stringResource(Res.string.comms_no_nodes), color = ArkMuted, fontSize = 14.sp)
            model.lines.forEach { line -> Text(line, color = ArkText, modifier = Modifier.padding(top = 8.dp)) }
            ArkTextField(draft, { draft = it }, label = { Text(stringResource(Res.string.comms_message_hint)) }, modifier = Modifier.fillMaxWidth().padding(top = 12.dp))
            TextButton(onClick = {
                val text = draft.trim()
                if (text.isEmpty()) return@TextButton
                draft = ""
                launchBackground {
                    val message = model.bridge?.send(model.selected, text)
                    onUi { if (message != null) note = message }
                }
            }) { Text(stringResource(Res.string.btn_send), color = ArkAccent) }
            if (note.isNotEmpty()) Text(note, color = ArkMuted, fontSize = 13.sp)
        }
    }
}
