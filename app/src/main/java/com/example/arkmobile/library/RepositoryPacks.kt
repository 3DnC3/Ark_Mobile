package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.LibraryStorageManager
import com.example.arkmobile.importing.ImportPlacement
import com.example.arkmobile.importing.ZipArchiveImport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import timber.log.Timber
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipFile

/**
 * Pulls the zip document packs published in the `Repositories` folder of the
 * Ark Mobile GitHub repository, unpacks supported documents into the local
 * library, and indexes them. [com.example.arkmobile.library.work.RepositoryPackWorker]
 * runs this on first launch after install, with no user input.
 *
 * Each pack is remembered by its GitHub blob SHA. A fresh install has no
 * saved SHA, so every pack is downloaded once. Re-runs skip finished packs.
 */
object RepositoryPacks {

    const val LISTING_URL =
        "https://api.github.com/repos/3DnC3/Ark_Mobile/contents/Repositories"

    private const val PREFS_NAME = "repository_packs"
    private const val KEY_COMPLETE = "complete"
    private const val USER_AGENT = "ArkMobile/1.0"
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 30_000

    /** Subject category for each published pack name. */
    private val CATEGORY_BY_PACK = mapOf(
        "Cooking" to "03_Food_Cooking",
        "Food" to "03_Food_Cooking",
        "Water" to "01_Preparedness_Survival",
        "Emergency Logistics, Documents, and Planning" to "01_Preparedness_Survival",
        "Fire" to "01_Preparedness_Survival",
        "Natural Disasters and Regional Hazards" to "01_Preparedness_Survival",
        "Shelter and Warmth" to "01_Preparedness_Survival",
        "Survival Psychology and Leadership" to "01_Preparedness_Survival",
        "First Aid and Emergency Care" to "02_Medical_Health",
        "Medical and Health" to "02_Medical_Health",
        "Medicines" to "02_Medical_Health",
        "Sanitation, Hygiene, and Waste" to "02_Medical_Health",
        "Navigation" to "06_Nature_Outdoor_Geography",
        "Power and Comms" to "04_Engineering_Technology",
        "Tools, Gear, Knots, and Repairs" to "04_Engineering_Technology",
        "Security and Defense" to "07_Security_Privacy",
    )

    data class Pack(
        val name: String,
        val downloadUrl: String,
        val sha: String,
        val sizeBytes: Long,
    )

    /**
     * Downloads and installs every pack from the GitHub folder that is not
     * yet recorded on this install. Returns true when all packs are done.
     * Returns false when at least one pack still needs another attempt.
     */
    suspend fun sync(context: Context): Boolean = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (prefs.getBoolean(KEY_COMPLETE, false)) return@withContext true

        val packs = fetchListing()
        if (packs.isEmpty()) {
            prefs.edit().putBoolean(KEY_COMPLETE, true).apply()
            return@withContext true
        }

        val libraryDir = LibraryStorageManager(appContext).libraryDir
        val tempDir = File(appContext.cacheDir, "repository-packs")
        var pending = 0
        for (pack in packs) {
            if (pack.sha.isNotBlank() && prefs.getString(pack.name, null) == pack.sha) {
                continue
            }
            val temp = File(tempDir, LibraryPaths.sanitizeFileName(pack.name).ifBlank { "pack.zip" })
            try {
                downloadPack(pack, temp)
                val unpacked = unpack(appContext, libraryDir, temp, categoryFor(pack.name))
                if (!unpacked) {
                    pending += 1
                    continue
                }
                prefs.edit().putString(pack.name, pack.sha).apply()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.tag(TAG).w(error, "repository pack %s failed", pack.name)
                pending += 1
            } finally {
                temp.delete()
            }
        }
        if (pending == 0) {
            prefs.edit().putBoolean(KEY_COMPLETE, true).apply()
            true
        } else {
            false
        }
    }

    /** Reads the GitHub folder listing and keeps only the zip files. */
    fun parsePacks(listingJson: String): List<Pack> {
        val array = JSONArray(listingJson)
        val packs = ArrayList<Pack>()
        for (index in 0 until array.length()) {
            val item = array.optJSONObject(index) ?: continue
            if (!"file".equals(item.optString("type"), ignoreCase = true)) continue
            val name = item.optString("name").trim()
            if (!name.endsWith(".zip", ignoreCase = true)) continue
            val url = item.optString("download_url").trim()
            if (!url.startsWith("https://")) continue
            packs += Pack(
                name = name,
                downloadUrl = url,
                sha = item.optString("sha").trim(),
                sizeBytes = item.optLong("size").coerceAtLeast(0L),
            )
        }
        return packs
    }

    /** Subject folder for a pack, with keyword fallbacks for new zip files. */
    fun categoryFor(packName: String): String {
        val key = packName.substringAfterLast('/').substringAfterLast('\\')
            .let { if (it.endsWith(".zip", ignoreCase = true)) it.dropLast(4) else it }
            .trim()
        CATEGORY_BY_PACK[key]?.let { return it }
        val folded = key.lowercase()
        return when {
            folded.contains("cook") || folded.contains("food") -> "03_Food_Cooking"
            folded.contains("medic") || folded.contains("first aid") ||
                folded.contains("health") || folded.contains("sanitation") ||
                folded.contains("hygiene") -> "02_Medical_Health"
            folded.contains("navigat") || folded.contains("outdoor") ||
                folded.contains("nature") || folded.contains("geograph") ->
                "06_Nature_Outdoor_Geography"
            folded.contains("power") || folded.contains("comms") ||
                folded.contains("tool") || folded.contains("repair") ||
                folded.contains("gear") || folded.contains("engineer") ||
                folded.contains("technology") -> "04_Engineering_Technology"
            folded.contains("security") || folded.contains("defense") ||
                folded.contains("privacy") -> "07_Security_Privacy"
            else -> "01_Preparedness_Survival"
        }.takeIf { it in LibraryPaths.categories } ?: LibraryPaths.OTHER_INTERESTS
    }

    private fun fetchListing(): List<Pack> {
        val connection = (URL(LISTING_URL).openConnection() as HttpURLConnection).apply {
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", USER_AGENT)
            setRequestProperty("X-GitHub-Api-Version", "2022-11-28")
        }
        try {
            val code = connection.responseCode
            if (code !in 200..299) {
                error("GitHub returned HTTP $code for the Repositories folder.")
            }
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parsePacks(body)
        } finally {
            connection.disconnect()
        }
    }

    private fun downloadPack(pack: Pack, destination: File) {
        destination.parentFile?.mkdirs()
        destination.delete()
        val result = ArchiveTransfer.download(
            url = pack.downloadUrl,
            partial = destination,
            expectedBytes = pack.sizeBytes.takeIf { it > 0L },
            extension = "zip",
            onProgress = { _, _ -> },
            skipFileTypeCheck = true,
            cancelled = { false },
            sourceName = pack.name,
        )
        when (result) {
            is TransferResult.Success -> Unit
            is TransferResult.Failure -> error(result.message)
        }
    }

    /**
     * Extracts supported members into the pack's subject folder and starts
     * keyword/passage indexing for each file. Returns false when a member
     * could not be extracted so the pack is tried again later.
     */
    private suspend fun unpack(
        context: Context,
        libraryDir: File,
        zipFile: File,
        category: String,
    ): Boolean {
        val inspection = ZipArchiveImport.inspect(zipFile)
        if (inspection.archiveError != null) error(inspection.archiveError)
        if (inspection.members.isEmpty()) {
            error("${zipFile.name} has no supported documents.")
        }
        var complete = true
        ZipFile(zipFile).use { zip ->
            for (member in inspection.members) {
                if (!LibraryPaths.canStore(member.extension)) continue
                val directory = ImportPlacement.directory(libraryDir, category, member.extension)
                val safeName = LibraryPaths.sanitizeFileName(member.fileName)
                if (directory == null || safeName.isBlank()) {
                    complete = false
                    continue
                }
                val destination = File(directory, safeName)
                if (!LibraryPaths.isInside(libraryDir, destination)) {
                    complete = false
                    continue
                }
                if (!destination.isFile || destination.length() <= 0L) {
                    val extracted = runCatching {
                        if (!directory.isDirectory && !directory.mkdirs()) {
                            error("Could not create ${directory.name}.")
                        }
                        val partial = File(directory, "$safeName.partial")
                        try {
                            partial.outputStream().use { output ->
                                ZipArchiveImport.copyMember(zip, member.entryName, output)
                            }
                            if (partial.length() <= 0L) error("$safeName is empty.")
                            if (destination.exists()) destination.delete()
                            if (!partial.renameTo(destination)) {
                                error("Could not save $safeName.")
                            }
                        } finally {
                            partial.delete()
                        }
                    }
                    if (extracted.isFailure) {
                        Timber.tag(TAG).w(extracted.exceptionOrNull(), "extract %s failed", member.fileName)
                        complete = false
                        continue
                    }
                }
                index(context, libraryDir, destination)
            }
        }
        return complete
    }

    private suspend fun index(context: Context, libraryDir: File, file: File) {
        val indexed = try {
            IndexCoordinator.indexVerifiedDownload(
                context = context,
                libraryDir = libraryDir,
                file = file,
                expectedBytes = file.length(),
            )
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Timber.tag(TAG).w(error, "index %s failed", file.name)
            false
        }
        if (indexed) {
            try {
                LibraryAnalysisService.analyzeFile(
                    context = context,
                    libraryDir = libraryDir,
                    file = file,
                    fileIntoCategory = false,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Timber.tag(TAG).w(error, "analyze %s failed", file.name)
            }
        } else {
            IndexCoordinator.scheduleIfNeeded(context, libraryDir, file)
        }
    }

    private const val TAG = "RepositoryPacks"
}
