package com.example.arkmobile.map

import java.util.concurrent.CopyOnWriteArrayList

/** In-process navigation state shared by the map screen and the guidance service. */
internal object RouteSession {
    @Volatile var route: RouteResult? = null
    @Volatile var mode: TravelMode = TravelMode.DRIVE
    @Volatile var destination: LonLat? = null
    @Volatile var destinationName: String = ""
    @Volatile var mapPaths: List<String> = emptyList()
    @Volatile var progress: RouteProgress? = null
    @Volatile var lastFix: LonLat? = null
    @Volatile var following: Boolean = true

    private val listeners = CopyOnWriteArrayList<(RouteProgress?) -> Unit>()

    fun start(
        route: RouteResult,
        mode: TravelMode,
        destination: LonLat,
        destinationName: String,
        mapPaths: List<String>,
    ) {
        this.route = route
        this.mode = mode
        this.destination = destination
        this.destinationName = destinationName
        this.mapPaths = mapPaths
        this.progress = null
        this.lastFix = null
        this.following = true
        listeners.forEach { it(null) }
    }

    fun replaceRoute(route: RouteResult) {
        this.route = route
        this.progress = null
        listeners.forEach { it(null) }
    }

    fun update(progress: RouteProgress) {
        this.progress = progress
        listeners.forEach { it(progress) }
    }

    fun clear() {
        route = null
        destination = null
        destinationName = ""
        mapPaths = emptyList()
        progress = null
        lastFix = null
        listeners.forEach { it(null) }
    }

    val active: Boolean get() = route != null && destination != null

    fun listen(listener: (RouteProgress?) -> Unit) {
        listeners += listener
    }

    fun unlisten(listener: (RouteProgress?) -> Unit) {
        listeners -= listener
    }
}
