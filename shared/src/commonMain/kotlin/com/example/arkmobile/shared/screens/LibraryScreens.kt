
package com.example.arkmobile.shared.screens

import com.example.arkmobile.shared.ArkTextField

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Checkbox
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import com.example.arkmobile.shared.library.ArkLibrary
import com.example.arkmobile.shared.model.formatBytes
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.arkmobile.shared.ArkAccent
import com.example.arkmobile.shared.ArkMuted
import com.example.arkmobile.shared.ArkPage
import com.example.arkmobile.shared.ArkPicker
import com.example.arkmobile.shared.ArkScroll
import com.example.arkmobile.shared.ArkText
import com.example.arkmobile.shared.rememberFreeStorage
import com.example.arkmobile.shared.generated.resources.Res
import com.example.arkmobile.shared.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
fun LibraryScreen(onBack: () -> Unit, onImport: () -> Unit, onDownload: () -> Unit, onFiles: () -> Unit) {
    val categories = listOf(
        stringResource(Res.string.library_category_all),
        stringResource(Res.string.library_branch_documents),
        stringResource(Res.string.library_branch_zim),
        stringResource(Res.string.library_branch_maps),
        stringResource(Res.string.library_filter_uncategorized),
    )
    var category by remember { mutableStateOf(0) }
    ArkPage(stringResource(Res.string.menu_my_library), onBack) {
        ArkScroll {
            Text(stringResource(Res.string.repository_directory_label), color = ArkMuted, fontSize = 12.sp)
            Text(stringResource(Res.string.storage_app_files), color = ArkText)
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.btn_import_document), color = ArkAccent)
            }
            ArkPicker(stringResource(Res.string.download_category), categories, category) { category = it }
            if (category == 0) {
                Text(stringResource(Res.string.empty_library_title), color = ArkText, fontWeight = FontWeight.SemiBold)
                Text(stringResource(Res.string.empty_library_subtitle), color = ArkMuted, fontSize = 14.sp)
            } else {
                Text(stringResource(Res.string.library_empty_category, categories[category]), color = ArkText)
            }
            OutlinedButton(onClick = onDownload, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.open_download_center), color = ArkAccent)
            }
            OutlinedButton(onClick = onFiles, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.setting_library_title), color = ArkAccent)
            }
        }
    }
}

@Composable
fun LibraryFilesScreen(library: ArkLibrary, onBack: () -> Unit) {
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf(0) }
    var sort by remember { mutableStateOf(0) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    val filters = listOf(
        stringResource(Res.string.library_category_all),
        stringResource(Res.string.library_branch_documents),
        stringResource(Res.string.library_branch_zim),
        stringResource(Res.string.library_branch_maps),
    )
    val sorts = listOf(
        stringResource(Res.string.library_sort_name_asc),
        stringResource(Res.string.library_sort_name_desc),
        stringResource(Res.string.library_sort_largest),
        stringResource(Res.string.library_sort_smallest),
        stringResource(Res.string.library_sort_newest),
        stringResource(Res.string.library_sort_oldest),
        stringResource(Res.string.library_sort_type),
    )
    val shown = library.files
        .filter { file ->
            val nameMatches = query.isBlank() || file.name.contains(query, ignoreCase = true)
            val kindMatches = when (filter) {
                1 -> file.extension != "zim" && file.extension !in mapExtensions
                2 -> file.extension == "zim"
                3 -> file.extension in mapExtensions
                else -> true
            }
            nameMatches && kindMatches
        }
        .let { rows ->
            when (sort) {
                1 -> rows.sortedByDescending { it.name.lowercase() }
                2 -> rows.sortedByDescending { it.bytes }
                3 -> rows.sortedBy { it.bytes }
                4 -> rows.sortedByDescending { it.id }
                5 -> rows.sortedBy { it.id }
                6 -> rows.sortedBy { it.extension.lowercase() }
                else -> rows.sortedBy { it.name.lowercase() }
            }
        }
    ArkPage(stringResource(Res.string.setting_library_title), onBack) {
        ArkScroll {
            OutlinedButton(
                onClick = {
                    selected = if (shown.isNotEmpty() && selected.containsAll(shown.map { it.id })) {
                        emptySet()
                    } else {
                        shown.map { it.id }.toSet()
                    }
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.library_select_all), color = ArkAccent)
            }
            ArkTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(Res.string.library_search_hint)) },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
            )
            ArkPicker(stringResource(Res.string.library_filter_label), filters, filter) { filter = it }
            ArkPicker(stringResource(Res.string.library_sort_label), sorts, sort) { sort = it }
            if (library.notice.isNotBlank()) {
                Text(library.notice, color = ArkMuted, fontSize = 13.sp)
            }
            if (shown.isEmpty()) {
                Text(stringResource(Res.string.library_files_empty), color = ArkMuted)
            }
            shown.forEach { file ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = file.id in selected,
                        onCheckedChange = { checked ->
                            selected = if (checked) selected + file.id else selected - file.id
                        },
                    )
                    Text("${file.name}\n${librarySize(file.bytes)} · ${file.note}", color = ArkText)
                }
            }
            OutlinedButton(
                onClick = {
                    selected.forEach { library.delete(it) }
                    selected = emptySet()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(Res.string.library_delete_files), color = ArkAccent)
            }
        }
    }
}

@Composable
fun ImportScreen(library: ArkLibrary, onBack: () -> Unit) {
    ArkPage(stringResource(Res.string.btn_import_document), onBack) {
        ArkScroll {
            OutlinedButton(onClick = { library.chooseFiles() }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.btn_choose_files), color = ArkAccent)
            }
            if (library.notice.isNotBlank()) {
                Text(library.notice, color = ArkText)
            }
            if (library.files.isEmpty()) {
                Text(stringResource(Res.string.import_empty), color = ArkMuted)
            }
            library.files.forEach { file ->
                Text("${file.name} · ${librarySize(file.bytes)} · ${file.note}", color = ArkText)
            }
            Text(stringResource(Res.string.import_formats), color = ArkMuted, fontSize = 13.sp)
        }
    }
}

private val mapExtensions = setOf("mbtiles", "gpx", "kml")

private fun librarySize(bytes: Long): String {
    return if (bytes < 1024L * 1024L) "$bytes B" else formatBytes(bytes)
}

@Composable
fun DownloadScreen(onBack: () -> Unit, onImport: () -> Unit) {
    var provider by remember { mutableStateOf(0) }
    var guidelines by remember { mutableStateOf(false) }
    var tier by remember { mutableStateOf(-1) }
    val providers = listOf(
        stringResource(Res.string.download_provider_kiwix),
        stringResource(Res.string.download_provider_vault),
        stringResource(Res.string.download_provider_gutenberg),
        stringResource(Res.string.download_provider_survival_codex),
        stringResource(Res.string.download_provider_readiness),
        stringResource(Res.string.download_provider_survival_university),
    )
    val tiers = listOf(
        stringResource(Res.string.wiki_tier_essential) to stringResource(Res.string.wiki_tier_essential_desc),
        stringResource(Res.string.wiki_tier_standard) to stringResource(Res.string.wiki_tier_standard_desc),
        stringResource(Res.string.wiki_tier_comprehensive) to stringResource(Res.string.wiki_tier_comprehensive_desc),
    )
    val storage = rememberFreeStorage()
    ArkPage(stringResource(Res.string.menu_download_center), onBack) {
        ArkScroll {
            OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.download_import), color = ArkAccent)
            }
            Text(stringResource(Res.string.download_storage_info, storage), color = ArkMuted, fontSize = 13.sp)
            OutlinedButton(onClick = { guidelines = !guidelines }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.download_guidelines_title), color = ArkAccent)
            }
            if (guidelines) {
                Text(stringResource(Res.string.download_guidelines_body), color = ArkMuted, fontSize = 13.sp)
            }
            ArkPicker(stringResource(Res.string.download_provider_label), providers, provider) { provider = it }
            when (provider) {
                0 -> {
                    Text(stringResource(Res.string.download_curating_kiwix_list), color = ArkMuted, fontSize = 13.sp)
                    Text(stringResource(Res.string.topic_catalog_empty), color = ArkText)
                }
                1 -> {
                    Text(stringResource(Res.string.download_curating_list), color = ArkMuted, fontSize = 13.sp)
                    OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(Res.string.vault_visit_text), color = ArkAccent)
                    }
                    Text(stringResource(Res.string.vault_categories_title), color = ArkText)
                    Text(stringResource(Res.string.topic_catalog_empty), color = ArkMuted)
                }
                2 -> {
                    Text(stringResource(Res.string.gutenberg_caution), color = ArkMuted, fontSize = 13.sp)
                    Text(stringResource(Res.string.vault_categories_title), color = ArkText)
                    Text(stringResource(Res.string.topic_catalog_empty), color = ArkMuted)
                }
                3 -> Text(stringResource(Res.string.topic_note_codex), color = ArkMuted)
                4 -> Text(stringResource(Res.string.topic_note_readiness), color = ArkMuted)
                else -> Text(stringResource(Res.string.topic_note_university), color = ArkMuted)
            }
            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.download_start), color = ArkAccent)
            }
            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.download_cancel), color = ArkAccent)
            }
            Text(stringResource(Res.string.wiki_title), color = ArkText, fontWeight = FontWeight.SemiBold)
            Text(
                if (tier < 0) stringResource(Res.string.wiki_no_selection) else stringResource(Res.string.wiki_state_selected),
                color = ArkMuted,
                fontSize = 13.sp,
            )
            tiers.forEachIndexed { index, (name, desc) ->
                OutlinedButton(onClick = { tier = index }, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        name + " — " + desc + " — " + stringResource(
                            if (tier == index) Res.string.wiki_state_selected else Res.string.wiki_state_available,
                        ),
                        color = ArkAccent,
                    )
                }
            }
            OutlinedButton(onClick = {}, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(Res.string.survivor_library_window), color = ArkAccent)
            }
            Text(stringResource(Res.string.curated_title), color = ArkText, fontWeight = FontWeight.SemiBold)
            Text(stringResource(Res.string.curated_no_selection), color = ArkMuted)
        }
    }
}
