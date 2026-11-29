package com.example.arkmobile.map

import android.content.Context
import com.example.arkmobile.library.JsonLite
import com.example.arkmobile.library.LibraryDownloadService
import com.example.arkmobile.library.LibraryPaths

data class MapRegion(
    val id: String,
    val name: String,
    val kind: String,
    val poc: Boolean,
    val bounds: BoundingBoxData,
    val sampleAsset: String?,
    val downloadUrl: String,
    val fileName: String,
    val sizeBytes: Long,
    val layers: List<String>,
)

data class RegionDownload(
    val identifier: String,
    val fileName: String,
    val extension: String,
    val category: String,
    val url: String,
    val expectedBytes: Long,
)

/**
 * Offline region index. Maryland is the proof-of-concept region.
 * Other states and multi-state envelopes are listed so a package can be added later.
 */
object MapRegionCatalog {

    const val ASSET_PATH = "map_regions.json"
    const val MARYLAND_ID = "US-MD"

    fun load(context: Context): List<MapRegion> {
        val json = context.assets.open(ASSET_PATH).bufferedReader().use { it.readText() }
        return parse(json)
    }

    fun parse(json: String): List<MapRegion> {
        val root = JsonLite.parse(json) as? Map<*, *> ?: error("Map region catalog is not a JSON object")
        val rows = root["regions"] as? List<*> ?: error("Map region catalog is missing regions")
        return rows.map { row ->
            val obj = row as? Map<*, *> ?: error("A map region is not an object")
            val id = obj.text("id") ?: error("A map region is missing an id")
            val name = obj.text("name") ?: error("Region $id is missing a name")
            val kind = obj.text("kind") ?: error("Region $id is missing a kind")
            MapRegion(
                id = id,
                name = name,
                kind = kind,
                poc = obj["poc"] == true,
                bounds = BoundingBoxData(
                    minLatitude = obj.decimal("minLatitude"),
                    maxLatitude = obj.decimal("maxLatitude"),
                    minLongitude = obj.decimal("minLongitude"),
                    maxLongitude = obj.decimal("maxLongitude"),
                ),
                sampleAsset = obj.text("sampleAsset")?.takeIf { it.isNotBlank() },
                downloadUrl = obj.text("downloadUrl").orEmpty(),
                fileName = obj.text("fileName").orEmpty(),
                sizeBytes = obj.long("sizeBytes") ?: -1L,
                layers = (obj["layers"] as? List<*>)?.mapNotNull { it as? String }.orEmpty(),
            )
        }
    }

    /** Smallest state or district box that contains the point. Multi-state envelopes are skipped. */
    fun containingState(regions: List<MapRegion>, latitude: Double, longitude: Double): MapRegion? {
        return regions
            .asSequence()
            .filter { it.kind != "multi" && it.bounds.contains(latitude, longitude) }
            .minByOrNull { it.bounds.spanArea }
    }

    private fun Map<*, *>.text(key: String): String? = this[key] as? String

    private fun Map<*, *>.decimal(key: String): Double {
        val value = this[key] ?: error("Missing $key")
        return when (value) {
            is Double -> value
            is Float -> value.toDouble()
            is Long -> value.toDouble()
            is Int -> value.toDouble()
            else -> error("$key is not a number")
        }
    }

    private fun Map<*, *>.long(key: String): Long? {
        val value = this[key] ?: return null
        return when (value) {
            is Long -> value
            is Int -> value.toLong()
            is Double -> value.toLong()
            else -> null
        }
    }
}

object MapRegionDownloads {
    const val CATEGORY = "06_Nature_Outdoor_Geography"

    fun spec(region: MapRegion): RegionDownload? {
        val url = region.downloadUrl.trim()
        if (!url.startsWith("https://")) return null
        val fileName = region.fileName.trim()
        val dot = fileName.lastIndexOf('.')
        if (dot <= 0 || dot == fileName.lastIndex) return null
        val extension = fileName.substring(dot + 1)
        if (LibraryPaths.topFolder(extension) != "04_MAPS") return null
        return RegionDownload(
            identifier = region.id,
            fileName = fileName,
            extension = extension,
            category = CATEGORY,
            url = url,
            expectedBytes = region.sizeBytes,
        )
    }

    fun start(context: Context, region: MapRegion): Boolean {
        val download = spec(region) ?: return false
        LibraryDownloadService.start(
            context,
            download.identifier,
            download.fileName,
            download.extension,
            download.category,
            download.url,
            download.expectedBytes,
        )
        return true
    }
}
