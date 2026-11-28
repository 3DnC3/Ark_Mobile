package com.example.arkmobile.map

/**
 * Supported file formats for the Offline Maps subsystem.
 */
enum class MapFileType(
    val extension: String,
    val mimeType: String,
    val displayName: String,
    val category: MapCategory,
) {
    MBTILES("mbtiles", "application/x-sqlite3", "MBTiles Map Database", MapCategory.TILES),
    PMTILES("pmtiles", "application/octet-stream", "PMTiles Vector/Raster Map", MapCategory.TILES),
    GPKG("gpkg", "application/geopackage+sqlite3", "GeoPackage Spatial Database", MapCategory.DATABASE),
    OSM("osm", "application/vnd.openstreetmap.data+xml", "OpenStreetMap XML", MapCategory.VECTOR_DATA),
    OSM_PBF("pbf", "application/x-protobuf", "OpenStreetMap PBF Vector", MapCategory.VECTOR_DATA),
    GPX("gpx", "application/gpx+xml", "GPS Exchange Format (GPX)", MapCategory.OVERLAY),
    KML("kml", "application/vnd.google-earth.kml+xml", "Keyhole Markup Language (KML)", MapCategory.OVERLAY),
    KMZ("kmz", "application/vnd.google-earth.kmz", "Compressed KML (KMZ)", MapCategory.OVERLAY),
    GEOJSON("geojson", "application/geo+json", "GeoJSON Spatial Data", MapCategory.OVERLAY),
    SHP("shp", "application/x-esri-shapefile", "ESRI Shapefile", MapCategory.VECTOR_DATA),
    GEOTIFF("tif", "image/tiff", "GeoTIFF Raster Map", MapCategory.RASTER_IMAGE),
    DEM("dem", "application/octet-stream", "DEM Elevation Data", MapCategory.ELEVATION),
    UNKNOWN("", "application/octet-stream", "Unknown Map Format", MapCategory.OTHER);

    companion object {
        fun fromExtension(ext: String): MapFileType {
            val normalized = ext.lowercase().trimStart('.')
            return when {
                normalized == "mbtiles" -> MBTILES
                normalized == "pmtiles" -> PMTILES
                normalized == "gpkg" -> GPKG
                normalized == "osm" -> OSM
                normalized == "pbf" || normalized == "osm.pbf" -> OSM_PBF
                normalized == "gpx" -> GPX
                normalized == "kml" -> KML
                normalized == "kmz" -> KMZ
                normalized == "geojson" || normalized == "json" -> GEOJSON
                normalized == "shp" -> SHP
                normalized == "tif" || normalized == "tiff" -> GEOTIFF
                normalized == "dem" || normalized == "hgt" -> DEM
                else -> UNKNOWN
            }
        }
    }
}

enum class MapCategory {
    TILES,
    DATABASE,
    VECTOR_DATA,
    OVERLAY,
    RASTER_IMAGE,
    ELEVATION,
    OTHER,
}
