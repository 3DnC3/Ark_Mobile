package com.example.arkmobile.map

/**
 * Survival layers on top of the regional Protomaps extract.
 * Area rows are filters in that extract. Point rows are drawn from the
 * survival file installed with the same state map. Elevation, hillshade,
 * and slope share one height-tile download. Byte counts stay empty until a
 * real response supplies them.
 */
internal enum class MapAvailability {
    AVAILABLE,
    PARTIAL,
    UNAVAILABLE,
    TEMPORARY,
}

internal data class CatalogLayer(
    val id: String,
    val category: String,
    val name: String,
    val description: String,
    val provider: String,
    val license: String,
    val availability: MapAvailability,
    val styleIds: List<String> = emptyList(),
    val defaultOn: Boolean = false,
    /** Extra bytes past the basic map. 0 when the layer is already in that file. Null when unknown. */
    val extraDownloadBytes: Long? = null,
    val extraInstalledBytes: Long? = null,
    val downloadUrl: String? = null,
    val checksum: String? = null,
    val version: String? = null,
    val updated: String? = null,
)

internal object MapDataCatalog {
    const val BASIC_ID = "basemap"
    const val ELEVATION_ID = "elevation"
    /** One height-tile download. Each id is an independent display switch. */
    val DEM_IDS = setOf(ELEVATION_ID, "hillshade", "slope")
    const val BASIC_PROVIDER = "Protomaps daily build (OpenStreetMap and Natural Earth)"
    const val BASIC_LICENSE =
        "OpenStreetMap is ODbL. Natural Earth is public domain. Ark downloads an extract onto this phone and does not redistribute the planet file."
    const val BASIC_VERSION = "The newest build named by build-metadata.protomaps.dev at download time"

    private const val OSM = "OpenStreetMap, already stored in the basic map"
    private const val ODBL = "ODbL, same terms as the basic map"

    val layers: List<CatalogLayer> = listOf(
        dem(
            ELEVATION_ID,
            "Elevation and Topography",
            "One set of 1-degree height tiles, shared with hillshade and slope. Ark reads each tile's Content-Length before anything is saved. Tiles north of about 60°N are often missing. This is height on a flat map, not 3D terrain.",
        ),
        dem(
            "hillshade",
            "Hillshade and Terrain Relief",
            "Shaded relief drawn on the phone from the shared elevation tiles. Checking this does not download a second file and does not make the map 3D.",
        ),
        dem(
            "slope",
            "Slope and Steepness",
            "Slope colors drawn on the phone from the shared elevation tiles. Checking this does not download a second file.",
        ),
        toggle(
            "forest",
            TERRAIN,
            "Forest and Tree Cover",
            "OpenStreetMap forest and wood polygons already in the regional map. This is not a forestry inventory, and it does not name tree species.",
            listOf("opt-forest"),
        ),

        toggle(
            "rivers",
            WATER,
            "Rivers and Streams",
            "River and stream lines already in the regional map. The basic Waterways layer still draws all water. This switch only emphasizes rivers and streams.",
            listOf("opt-rivers"),
        ),
        toggle(
            "lakes",
            WATER,
            "Lakes and Ponds",
            "Lake polygons already in the regional map. A pond that OpenStreetMap stored only as generic water stays on the basic Waterways layer and is not drawn again here.",
            listOf("opt-lakes"),
        ),
        toggle(
            "springs",
            WATER,
            "Springs and Wells",
            "OpenStreetMap springs and watering places in the regional map. Wells are not in this basemap, so this layer does not show wells and does not call a spring a well.",
            listOf("opt-spring"),
        ),
        toggle(
            "wetlands",
            WATER,
            "Wetlands and Marshes",
            "OpenStreetMap wetland polygons already in the regional map. This is not an official wetland inventory.",
            listOf("opt-wetland"),
        ),

        toggle(
            "public-lands",
            SHELTER,
            "Public Lands and Protected Areas",
            "OpenStreetMap national parks, nature reserves, and protected areas in the regional map. This is not an official ownership or access map.",
            listOf("opt-protected"),
        ),
        toggle(
            "campsites",
            SHELTER,
            "Campsites and Campgrounds",
            "OpenStreetMap camp sites in the regional map. A missing point does not mean camping is allowed or forbidden.",
            listOf("opt-camp"),
        ),
        toggle(
            "shelters",
            SHELTER,
            "Wilderness Shelters and Cabins",
            "OpenStreetMap alpine huts and wilderness huts in the regional map. Emergency shelters are a separate switch. A point does not say the building is open.",
            listOf("opt-hut"),
        ),
        toggle(
            "farmland",
            SHELTER,
            "Agricultural Land",
            "OpenStreetMap farmland, farmyards, and orchards in the regional map. Crop type is usually missing.",
            listOf("opt-farmland"),
        ),

        toggle(
            "hospitals",
            EMERGENCY,
            "Hospitals and Medical Facilities",
            "OpenStreetMap hospitals, clinics, doctors, and dentists in the regional map. Coverage is incomplete, and this is not a live emergency feed.",
            listOf("opt-hospital"),
        ),
        toggle(
            "fire-stations",
            EMERGENCY,
            "Fire and Rescue Services",
            "OpenStreetMap fire stations in the regional map. Other rescue sites are included only when they were mapped as a fire station.",
            listOf("opt-fire"),
        ),
        toggle(
            "emergency-shelters",
            EMERGENCY,
            "Emergency Shelters",
            "OpenStreetMap shelters and social facilities in the regional map. Wilderness huts are a separate switch. This is not an official shelter list.",
            listOf("opt-emergency"),
        ),
        toggle(
            "drinking-water",
            EMERGENCY,
            "Public Drinking Water",
            "OpenStreetMap drinking-water and water points in the regional map. Potability is not verified. Springs are a separate switch.",
            listOf("opt-water"),
        ),
        toggle(
            "police",
            EMERGENCY,
            "Police and Law Enforcement",
            "OpenStreetMap police stations in the regional map. Many areas have none. This is not a live dispatch feed.",
            listOf("opt-police"),
        ),
    )

    fun byId(id: String): CatalogLayer? = layers.firstOrNull { it.id == id }

    fun categories(): List<String> = layers.map { it.category }.distinct()

    /**
     * True when the phone can show this layer without another download.
     * A missing package stays false even if a basic map is present.
     */
    fun onPhone(layer: CatalogLayer, hasBasicMap: Boolean, hasElevation: Boolean = false): Boolean {
        if (layer.id in DEM_IDS) return hasElevation
        if (layer.availability == MapAvailability.UNAVAILABLE || layer.availability == MapAvailability.TEMPORARY) {
            return false
        }
        if (layer.downloadUrl != null) return false
        return layer.extraDownloadBytes == 0L && hasBasicMap
    }

    /**
     * Switches selected when no saved preference exists. Installed elevation
     * files from older builds were never persisted as an enabled switch, so
     * elevation is shown by default until the user explicitly turns it off.
     */
    fun defaultOptionalIds(hasElevation: Boolean): Set<String> {
        return layers.filter { layer ->
            (layer.styleIds.isNotEmpty() || layer.id in DEM_IDS) &&
                (layer.defaultOn || (hasElevation && layer.id == ELEVATION_ID))
        }.map { it.id }.toSet()
    }

    private fun toggle(
        id: String,
        category: String,
        name: String,
        description: String,
        styleIds: List<String>,
        defaultOn: Boolean = false,
    ): CatalogLayer = CatalogLayer(
        id = id,
        category = category,
        name = name,
        description = description,
        provider = OSM,
        license = ODBL,
        availability = MapAvailability.PARTIAL,
        styleIds = styleIds,
        defaultOn = defaultOn,
        extraDownloadBytes = 0L,
        extraInstalledBytes = 0L,
        version = "Same Protomaps build as the basic map for each downloaded region",
    )

    private fun dem(id: String, name: String, description: String): CatalogLayer = CatalogLayer(
        id = id,
        category = TERRAIN,
        name = name,
        description = description,
        provider = "Mapzen terrain tiles on AWS (SRTM and other public sources)",
        license = "NASA SRTM is public domain. Ark downloads tiles onto this phone and does not ship the rasters in the app.",
        availability = MapAvailability.PARTIAL,
        updated = "The tile server is checked when a download is confirmed",
        version = "skadi 1-degree HGT gzip",
    )

    private const val TERRAIN = "Terrain and Navigation"
    private const val WATER = "Water"
    private const val SHELTER = "Shelter and Resources"
    private const val EMERGENCY = "Emergency Services"
}
