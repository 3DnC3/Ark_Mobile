package com.example.arkmobile.map

internal object PlaceQuery {
    val EMERGENCY_KINDS = mapOf(
        "hospital" to setOf("hospital"),
        "pharmacy" to setOf("pharmacy"),
        "police" to setOf("police"),
        "fire" to setOf("fire_station", "fire"),
        "water" to setOf("drinking_water", "water_point", "spring"),
        "shelter" to setOf("shelter", "hut", "camp_site", "campground"),
        "fuel" to setOf("fuel", "charging_station"),
        "food" to setOf("supermarket", "grocery", "convenience", "marketplace"),
    )

    fun search(places: List<PlaceRecord>, query: String, near: LonLat?, limit: Int = 40): List<PlaceHit> {
        val needle = query.trim()
        val matched = if (needle.isEmpty()) {
            places
        } else {
            places.filter { place ->
                place.name.contains(needle, ignoreCase = true) ||
                    place.address.contains(needle, ignoreCase = true) ||
                    place.kind.contains(needle, ignoreCase = true)
            }
        }
        return rank(matched, near, limit)
    }

    fun nearby(places: List<PlaceRecord>, near: LonLat, kinds: Set<String>, limit: Int = 40): List<PlaceHit> {
        val wanted = kinds.map { it.lowercase() }.toSet()
        val matched = places.filter { place ->
            val kind = place.kind.lowercase()
            wanted.any { kind == it || kind.contains(it) }
        }
        return rank(matched, near, limit)
    }

    private fun rank(places: List<PlaceRecord>, near: LonLat?, limit: Int): List<PlaceHit> {
        val hits = places.map { place ->
            val distance = if (near == null) Double.POSITIVE_INFINITY else Geo.meters(near, LonLat(place.lon, place.lat))
            val direction = if (near == null) {
                ""
            } else {
                MapNavigation.compassPoint(Geo.bearingDegrees(near, LonLat(place.lon, place.lat)))
            }
            PlaceHit(place.name, place.kind, place.lat, place.lon, place.address, place.phone, distance, direction)
        }
        val sorted = if (near == null) {
            hits.sortedWith(compareBy({ it.name.lowercase() }, { it.kind }))
        } else {
            hits.sortedBy { it.distanceMeters }
        }
        return sorted.take(limit.coerceAtLeast(1))
    }
}
