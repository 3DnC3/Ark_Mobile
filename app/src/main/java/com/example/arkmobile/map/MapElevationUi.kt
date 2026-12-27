package com.example.arkmobile.map

import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.example.arkmobile.R
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.storage.StorageCapacity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

internal object MapElevationUi {
    fun offer(
        activity: AppCompatActivity,
        archives: List<File>,
        style: (AlertDialog) -> Unit,
        onReady: () -> Unit,
    ) {
        if (archives.isEmpty()) {
            tell(activity, activity.getString(R.string.map_elevation_no_region), style)
            return
        }
        val ask = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_elevation_prompt_title)
            .setMessage(R.string.map_elevation_prompt)
            .setPositiveButton(R.string.map_elevation_check, null)
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        ask.setOnShowListener {
            style(ask)
            ask.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                ask.dismiss()
                measure(activity, archives, style, onReady)
            }
        }
        ask.show()
    }

    fun confirmDelete(activity: AppCompatActivity, style: (AlertDialog) -> Unit, onDelete: () -> Unit) {
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_elevation_delete)
            .setMessage(R.string.map_elevation_delete_confirm)
            .setPositiveButton(R.string.map_elevation_delete) { _, _ -> onDelete() }
            .setNegativeButton(android.R.string.cancel, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private fun measure(
        activity: AppCompatActivity,
        archives: List<File>,
        style: (AlertDialog) -> Unit,
        onReady: () -> Unit,
    ) {
        val stop = AtomicBoolean(false)
        val progress = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setTitle(R.string.map_elevation_prompt_title)
            .setMessage(R.string.map_elevation_checking)
            .setNegativeButton(android.R.string.cancel) { _, _ -> stop.set(true) }
            .create()
        progress.setOnShowListener { style(progress) }
        progress.show()
        activity.lifecycleScope.launch {
            val plan = withContext(Dispatchers.IO) {
                runCatching { measurePlan(activity, archives) { done, total ->
                    activity.runOnUiThread {
                        progress.setMessage(activity.getString(R.string.map_elevation_checking_count, done, total))
                    }
                } }.getOrNull()
            }
            if (progress.isShowing) progress.dismiss()
            if (stop.get()) return@launch
            if (plan == null) {
                tell(activity, activity.getString(R.string.map_layer_download_unavailable, activity.getString(R.string.map_elevation_prompt)), style)
                return@launch
            }
            if (plan.jobs.isEmpty()) {
                val skipped = if (plan.offer.skipped.isEmpty()) {
                    ""
                } else {
                    "\n" + activity.getString(R.string.map_elevation_skipped, plan.offer.skipped.joinToString(", "))
                }
                if (plan.verified == 0) {
                    tell(activity, activity.getString(R.string.map_layer_download_unavailable, activity.getString(R.string.map_elevation_prompt)), style)
                } else {
                    tell(activity, activity.getString(R.string.map_elevation_current) + skipped, style)
                    onReady()
                }
                return@launch
            }
            val usable = StorageCapacity.forDirectory(ElevationFiles.directory(activity))?.usableBytes
            val message = Skadi.describeOffer(plan.offer, usable, plan.replacingBytes, LibraryDownloadService::formatBytes)
            if (plan.offer.downloadBytes == null) {
                tell(activity, message, style)
                return@launch
            }
            if (usable != null && Skadi.remainingBytes(usable, plan.offer.downloadBytes, plan.replacingBytes) < 0L) {
                tell(activity, activity.getString(R.string.map_elevation_space, message), style)
                return@launch
            }
            val confirm = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
                .setTitle(R.string.map_elevation_prompt_title)
                .setMessage(message)
                .setPositiveButton(R.string.map_elevation_download) { _, _ ->
                    writePlan(activity, plan.jobs)
                    ElevationDownloadService.start(activity)
                    onReady()
                }
                .setNegativeButton(android.R.string.cancel, null)
                .create()
            confirm.setOnShowListener { style(confirm) }
            confirm.show()
        }
    }

    private fun measurePlan(activity: AppCompatActivity, archives: List<File>, onProgress: (Int, Int) -> Unit): Measured {
        val boxes = archives.mapNotNull { archive ->
            RoadArchive.header(archive)?.bounds
        }
        val cells = Skadi.cellsCovering(boxes)
        val directory = ElevationFiles.directory(activity)
        val existing = ElevationFiles.records(directory).associateBy { it.name }
        val measures = ArrayList<Skadi.TileMeasure>()
        val jobs = ArrayList<String>()
        var replacing = 0L
        cells.forEachIndexed { index, cell ->
            onProgress(index + 1, cells.size)
            val remote = runCatching { ElevationTransfer.head(cell.url) }.getOrDefault(ElevationTransfer.Remote(null, null))
            measures += Skadi.TileMeasure(cell.name, remote.bytes)
            val bytes = remote.bytes ?: return@forEachIndexed
            val file = ElevationFiles.fileFor(directory, cell.name)
            val record = existing[cell.name]
            val etag = remote.etag.orEmpty()
            val sameFile = file.isFile && file.length() == bytes
            val sameEtag = record == null || record.etag.isBlank() || etag.isBlank() || record.etag == etag
            if (sameFile && sameEtag && record != null) return@forEachIndexed
            if (file.isFile) replacing += bytes
            jobs += listOf(cell.name, cell.url, bytes.toString(), etag).joinToString("\t")
        }
        val skipped = measures.filter { it.bytes == null }.map { it.name }
        val download = if (jobs.isEmpty()) null else jobs.sumOf { line -> line.split('\t')[2].toLong() }
        val offer = Skadi.Offer(download, jobs.size, skipped)
        return Measured(offer, jobs, replacing, measures.count { it.bytes != null })
    }

    private fun writePlan(activity: AppCompatActivity, jobs: List<String>) {
        val directory = ElevationFiles.directory(activity)
        File(directory, "pending-plan.txt").writeText(jobs.joinToString("\n"))
    }

    private fun tell(activity: AppCompatActivity, message: String, style: (AlertDialog) -> Unit) {
        val dialog = AlertDialog.Builder(activity, R.style.ThemeOverlay_Ark_DisplayDialog)
            .setMessage(message)
            .setPositiveButton(android.R.string.ok, null)
            .create()
        dialog.setOnShowListener { style(dialog) }
        dialog.show()
    }

    private data class Measured(
        val offer: Skadi.Offer,
        val jobs: List<String>,
        val replacingBytes: Long,
        val verified: Int,
    )
}
