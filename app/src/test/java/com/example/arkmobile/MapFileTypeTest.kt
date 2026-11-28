package com.example.arkmobile

import com.example.arkmobile.map.MapFileType
import org.junit.Assert.assertEquals
import org.junit.Test

class MapFileTypeTest {

    @Test
    fun mapFileTypeFromExtension_identifiesFormatsCorrectly() {
        assertEquals(MapFileType.MBTILES, MapFileType.fromExtension("mbtiles"))
        assertEquals(MapFileType.PMTILES, MapFileType.fromExtension("pmtiles"))
        assertEquals(MapFileType.GPKG, MapFileType.fromExtension("gpkg"))
        assertEquals(MapFileType.OSM, MapFileType.fromExtension("osm"))
        assertEquals(MapFileType.OSM_PBF, MapFileType.fromExtension("pbf"))
        assertEquals(MapFileType.GPX, MapFileType.fromExtension("gpx"))
        assertEquals(MapFileType.KML, MapFileType.fromExtension("kml"))
        assertEquals(MapFileType.KMZ, MapFileType.fromExtension("kmz"))
        assertEquals(MapFileType.GEOJSON, MapFileType.fromExtension("geojson"))
        assertEquals(MapFileType.SHP, MapFileType.fromExtension("shp"))
        assertEquals(MapFileType.GEOTIFF, MapFileType.fromExtension("tif"))
        assertEquals(MapFileType.DEM, MapFileType.fromExtension("hgt"))
        assertEquals(MapFileType.UNKNOWN, MapFileType.fromExtension("invalid_map"))
    }
}
