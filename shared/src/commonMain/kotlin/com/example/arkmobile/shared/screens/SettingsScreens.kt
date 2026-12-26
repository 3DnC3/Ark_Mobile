
package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkPicker
import com.example.arkmobile.shared.ArkScroll
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.Screen
import com.example.arkmobile.shared.SettingsCard
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.*
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

@Composable
fun SettingsScreen(onBack: () -> Unit, onOpen: (Screen) -> Unit) {
    var usb by remember { mutableStateOf(false) }
    ArkPage(stringResource(Res.string.settings_title), onBack) {
        ArkScroll {
            SettingsCard(stringResource(Res.string.setting_ai_title), stringResource(Res.string.setting_ai_subtitle), Res.drawable.ic_settings_ai) {
                onOpen(Screen.AiInfo)
            }
            SettingsCard(stringResource(Res.string.setting_storage_title), stringResource(Res.string.setting_storage_subtitle), Res.drawable.ic_settings_storage) {
                onOpen(Screen.Storage)
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.setting_usb_title), color = ArkAccent)
                    Text(stringResource(Res.string.setting_usb_none), color = ArkMuted, fontSize = 13.sp)
                }
                Switch(checked = usb, onCheckedChange = { usb = it })
            }
            SettingsCard(stringResource(Res.string.setting_library_title), stringResource(Res.string.setting_library_subtitle), Res.drawable.ic_settings_library) {
                onOpen(Screen.LibraryFiles)
            }
            SettingsCard(stringResource(Res.string.setting_import_title), stringResource(Res.string.setting_import_subtitle), Res.drawable.ic_download) {
                onOpen(Screen.ImportSettings)
            }
            SettingsCard(stringResource(Res.string.setting_privacy_title), stringResource(Res.string.setting_privacy_subtitle), Res.drawable.ic_settings_privacy) {
                onOpen(Screen.Privacy)
            }
            SettingsCard(stringResource(Res.string.setting_display_title), stringResource(Res.string.setting_display_subtitle), Res.drawable.ic_settings_display) {
                onOpen(Screen.Display)
            }
            SettingsCard(stringResource(Res.string.setting_diagnostics_title), stringResource(Res.string.setting_diagnostics_subtitle), Res.drawable.ic_settings_info) {
                onOpen(Screen.Diagnostics)
            }
            SettingsCard(stringResource(Res.string.setting_about_title), stringResource(Res.string.setting_about_subtitle), Res.drawable.ic_settings_info) {
                onOpen(Screen.About)
            }
        }
    }
}

@Composable
fun StorageScreen(browser: com.example.arkmobile.shared.offline.StorageBrowser, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(0) }
    var sort by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf("") }
    val filters = listOf(
        stringResource(Res.string.storage_kind_all),
        stringResource(Res.string.storage_kind_folders),
        stringResource(Res.string.storage_kind_documents),
        stringResource(Res.string.storage_kind_maps),
        stringResource(Res.string.storage_kind_pictures),
        stringResource(Res.string.storage_kind_audio),
        stringResource(Res.string.storage_kind_video),
        stringResource(Res.string.storage_kind_other),
    )
    val kinds = listOf("all", "folders", "documents", "maps", "pictures", "audio", "video", "other")
    val sorts = listOf(
        stringResource(Res.string.library_sort_name_asc),
        stringResource(Res.string.library_sort_name_desc),
        stringResource(Res.string.library_sort_largest),
        stringResource(Res.string.library_sort_smallest),
        stringResource(Res.string.library_sort_newest),
        stringResource(Res.string.library_sort_oldest),
    )
    androidx.compose.runtime.LaunchedEffect(browser.path) { browser.reload() }
    val shown = com.example.arkmobile.shared.offline.sortStorage(
        com.example.arkmobile.shared.offline.filterStorage(browser.rows, query, kinds[filter]),
        sort,
    )
    ArkPage(stringResource(Res.string.storage_roots_title), onBack) {
        ArkScroll {
            Text(if (browser.path.isBlank()) stringResource(Res.string.storage_internal) else browser.path, color = ArkText)
            ArkTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(Res.string.storage_search_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            ArkPicker(stringResource(Res.string.library_filter_label), filters, filter) { filter = it }
            ArkPicker(stringResource(Res.string.library_sort_label), sorts, sort) { sort = it }
            OutlinedButton(onClick = {
                browser.maker(browser.path, "folder")
                browser.reload()
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.storage_new_folder), color = ArkAccent)
            }
            Text(stringResource(Res.string.storage_allow_subtitle), color = ArkMuted, fontSize = 13.sp)
            OutlinedButton(onClick = browser.allow, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.storage_allow_access), color = ArkAccent)
            }
            if (shown.isEmpty()) Text(stringResource(Res.string.storage_empty), color = ArkMuted)
            shown.forEach { row ->
                Text(
                    row.name,
                    color = if (selected == row.relative) ArkAccent else ArkText,
                    modifier = Modifier.fillMaxWidth().clickable {
                        selected = row.relative
                        if (row.directory && !row.relative.startsWith("tree/")) browser.path = row.relative
                    }.padding(vertical = 6.dp),
                )
            }
            OutlinedButton(onClick = {
                if (selected.isNotBlank() && !selected.startsWith("tree/")) {
                    browser.remover(selected)
                    selected = ""
                    browser.reload()
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.library_delete_files), color = ArkAccent)
            }
        }
    }
}

@Composable
fun PrivacyScreen(onBack: () -> Unit) {
    var allow by remember { mutableStateOf(true) }
    val radios = remember { mutableStateMapOf<Int, Boolean>() }
    var notice by remember { mutableStateOf("") }
    val rows = listOf(
        stringResource(Res.string.privacy_airplane_title) to stringResource(Res.string.privacy_airplane_subtitle),
        stringResource(Res.string.privacy_wifi_title) to stringResource(Res.string.privacy_wifi_subtitle),
        stringResource(Res.string.privacy_bluetooth_title) to stringResource(Res.string.privacy_bluetooth_subtitle),
        stringResource(Res.string.privacy_nfc_title) to stringResource(Res.string.privacy_nfc_subtitle),
        stringResource(Res.string.privacy_location_title) to stringResource(Res.string.privacy_location_subtitle),
        stringResource(Res.string.privacy_mobile_title) to stringResource(Res.string.privacy_mobile_subtitle),
    )
    val required = stringResource(Res.string.privacy_master_required)
    ArkPage(stringResource(Res.string.setting_privacy_title), onBack) {
        ArkScroll {
            Text(stringResource(Res.string.privacy_intro), color = ArkMuted, fontSize = 14.sp)
            Row(verticalAlignment = Alignment.CenterVertically) {
                androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                    Text(stringResource(Res.string.privacy_master_title), color = ArkText)
                    Text(stringResource(Res.string.privacy_master_subtitle), color = ArkMuted, fontSize = 13.sp)
                }
                Switch(checked = allow, onCheckedChange = { checked ->
                    allow = checked
                    if (!checked) radios.keys.forEach { radios[it] = false }
                    notice = ""
                })
            }
            if (notice.isNotEmpty()) Text(notice, color = ArkAccent, fontSize = 13.sp)
            rows.forEachIndexed { index, (title, subtitle) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
                        Text(title, color = ArkText)
                        Text(subtitle, color = ArkMuted, fontSize = 13.sp)
                    }
                    Switch(
                        checked = radios[index] == true,
                        onCheckedChange = { checked ->
                            if (checked && !allow) {
                                notice = required
                            } else {
                                radios[index] = checked
                                notice = ""
                            }
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun ImportSettingsScreen(onBack: () -> Unit) {
    var folder by remember { mutableStateOf(0) }
    var ask by remember { mutableStateOf(false) }
    var skip by remember { mutableStateOf(true) }
    var open by remember { mutableStateOf(false) }
    val folders = listOf(
        stringResource(Res.string.import_category_auto),
        stringResource(Res.string.import_category_legacy),
        stringResource(Res.string.library_branch_documents),
        stringResource(Res.string.library_branch_zim),
        stringResource(Res.string.library_branch_maps),
    )
    ArkPage(stringResource(Res.string.setting_import_title), onBack) {
        ArkScroll {
            Text(stringResource(Res.string.import_settings_intro), color = ArkMuted, fontSize = 14.sp)
            ArkPicker(stringResource(Res.string.import_category_label), folders, folder) { folder = it }
            SwitchRow(stringResource(Res.string.import_ask_category_title), stringResource(Res.string.import_ask_category_subtitle), ask) { ask = it }
            SwitchRow(stringResource(Res.string.import_skip_duplicates_title), stringResource(Res.string.import_skip_duplicates_subtitle), skip) { skip = it }
            SwitchRow(stringResource(Res.string.import_open_single_title), stringResource(Res.string.import_open_single_subtitle), open) { open = it }
            Text(stringResource(Res.string.import_formats), color = ArkMuted, fontSize = 13.sp)
        }
    }
}

@Composable
private fun SwitchRow(title: String, subtitle: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.foundation.layout.Column(Modifier.weight(1f)) {
            Text(title, color = ArkText)
            Text(subtitle, color = ArkMuted, fontSize = 13.sp)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
fun DisplayScreen(
    redFilter: Boolean,
    onRedFilter: (Boolean) -> Unit,
    redBrightness: Float,
    onRedBrightness: (Float) -> Unit,
    screenBrightness: Float,
    onScreenBrightness: (Float) -> Unit,
    onBack: () -> Unit,
) {
    ArkPage(stringResource(Res.string.setting_display_title), onBack) {
        ArkScroll {
            SwitchRow(stringResource(Res.string.label_red_filter), stringResource(Res.string.sublabel_red_filter_wavelength), redFilter, onRedFilter)
            Text(stringResource(Res.string.label_red_filter_brightness, (redBrightness * 100).roundToInt()), color = ArkText)
            Slider(
                value = (redBrightness * 100).coerceIn(2f, 100f),
                onValueChange = { onRedBrightness(it / 100f) },
                valueRange = 2f..100f,
            )
            Text(stringResource(Res.string.label_screen_brightness, (screenBrightness * 100).roundToInt()), color = ArkText)
            Text(stringResource(Res.string.sublabel_screen_brightness), color = ArkMuted, fontSize = 12.sp)
            Slider(
                value = (screenBrightness * 100).coerceIn(2f, 100f),
                onValueChange = { onScreenBrightness(it / 100f) },
                valueRange = 2f..100f,
            )
        }
    }
}

@Composable
fun AiInfoScreen(installed: String?, onBack: () -> Unit) {
    ArkPage(stringResource(Res.string.setting_ai_title), onBack) {
        ArkScroll {
            Text(
                installed ?: stringResource(Res.string.setting_ai_missing, "—", "—"),
                color = ArkText,
            )
        }
    }
}

@Composable
fun DiagnosticsScreen(report: String, onBack: () -> Unit) {
    var record by remember { mutableStateOf(false) }
    ArkPage(stringResource(Res.string.setting_diagnostics_title), onBack) {
        ArkScroll {
            Text(report, color = ArkText)
            Text(stringResource(Res.string.setting_diagnostics_body), color = ArkMuted, fontSize = 14.sp)
            SwitchRow(stringResource(Res.string.setting_diagnostics_switch), stringResource(Res.string.setting_diagnostics_subtitle), record) { record = it }
            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.setting_diagnostics_export), color = ArkAccent)
            }
            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.setting_diagnostics_recall), color = ArkAccent)
            }
        }
    }
}

@Composable
fun AboutScreen(onBack: () -> Unit) {
    ArkPage(stringResource(Res.string.setting_about_title), onBack) {
        ArkScroll {
            Text(stringResource(Res.string.setting_about_message, "1.0"), color = ArkText)
        }
    }
}
