package com.example.arkmobile

/**
 * Decides what Wireless Shutdown means from radio readings.
 *
 * Airplane Mode is requested on. Every other service is requested off.
 * A reading of [LinkState.UNKNOWN] is never treated as off.
 * The user's request is separate from the verified result: a saved request
 * cannot make the status [Status.ACTIVE] while a service is still on.
 */
object WirelessShutdown {

    enum class Status {
        OFF,
        IN_PROGRESS,
        PARTIALLY_ACTIVE,
        ACTIVE,
    }

    enum class LinkState {
        ON,
        OFF,
        UNKNOWN,
    }

    /** One Android page the user can open. Mixed radios stay on a single page. */
    enum class Guide {
        NONE,
        AIRPLANE,
        WIFI,
        BLUETOOTH,
        NFC,
        LOCATION,
        MOBILE,
        WIRELESS,
    }

    data class Assessment(
        val status: Status,
        val verified: List<PrivacySettingsController.Radio>,
        val needsAction: List<PrivacySettingsController.Radio>,
        val unverified: List<PrivacySettingsController.Radio>,
    )

    fun desiredEnabled(radio: PrivacySettingsController.Radio): Boolean {
        return radio == PrivacySettingsController.Radio.AIRPLANE
    }

    /** Unknown never matches, so a missing reading cannot count as disabled. */
    fun matches(radio: PrivacySettingsController.Radio, state: LinkState): Boolean {
        if (state == LinkState.UNKNOWN) return false
        return (state == LinkState.ON) == desiredEnabled(radio)
    }

    /** The switch shows on only when the service is confirmed on. */
    fun presentsOn(state: LinkState): Boolean = state == LinkState.ON

    fun assess(
        states: Map<PrivacySettingsController.Radio, LinkState>,
        inProgress: Boolean,
        requested: Boolean,
    ): Assessment {
        val verified = ordered(states) { radio, state -> matches(radio, state) }
        val unverified = ordered(states) { _, state -> state == LinkState.UNKNOWN }
        val needsAction = ordered(states) { radio, state ->
            state != LinkState.UNKNOWN && !matches(radio, state)
        }
        val status = when {
            inProgress -> Status.IN_PROGRESS
            states.isNotEmpty() && needsAction.isEmpty() && unverified.isEmpty() -> Status.ACTIVE
            requested -> Status.PARTIALLY_ACTIVE
            else -> Status.OFF
        }
        return Assessment(status, verified, needsAction, unverified)
    }

    /**
     * Picks one settings page for the services that are still wrong or unread.
     * Does not describe a sequence of pages.
     */
    fun guide(remaining: Collection<PrivacySettingsController.Radio>): Guide {
        if (remaining.isEmpty()) return Guide.NONE
        if (remaining.size == 1) return pageFor(remaining.first())
        val wireless = setOf(
            PrivacySettingsController.Radio.AIRPLANE,
            PrivacySettingsController.Radio.WIFI,
            PrivacySettingsController.Radio.BLUETOOTH,
            PrivacySettingsController.Radio.NFC,
        )
        if (remaining.any { it in wireless }) return Guide.WIRELESS
        if (PrivacySettingsController.Radio.LOCATION in remaining) return Guide.LOCATION
        return Guide.MOBILE
    }

    /** Services that are not on the single page [guide] opens. */
    fun otherPages(remaining: Collection<PrivacySettingsController.Radio>): List<PrivacySettingsController.Radio> {
        val covered = covered(guide(remaining))
        return PrivacySettingsController.Radio.entries.filter { it in remaining && it !in covered }
    }

    private fun pageFor(radio: PrivacySettingsController.Radio): Guide {
        return when (radio) {
            PrivacySettingsController.Radio.AIRPLANE -> Guide.AIRPLANE
            PrivacySettingsController.Radio.WIFI -> Guide.WIFI
            PrivacySettingsController.Radio.BLUETOOTH -> Guide.BLUETOOTH
            PrivacySettingsController.Radio.NFC -> Guide.NFC
            PrivacySettingsController.Radio.LOCATION -> Guide.LOCATION
            PrivacySettingsController.Radio.MOBILE_DATA -> Guide.MOBILE
        }
    }

    private fun covered(guide: Guide): Set<PrivacySettingsController.Radio> {
        return when (guide) {
            Guide.NONE -> emptySet()
            Guide.WIRELESS -> setOf(
                PrivacySettingsController.Radio.AIRPLANE,
                PrivacySettingsController.Radio.WIFI,
                PrivacySettingsController.Radio.BLUETOOTH,
                PrivacySettingsController.Radio.NFC,
            )
            Guide.AIRPLANE -> setOf(PrivacySettingsController.Radio.AIRPLANE)
            Guide.WIFI -> setOf(PrivacySettingsController.Radio.WIFI)
            Guide.BLUETOOTH -> setOf(PrivacySettingsController.Radio.BLUETOOTH)
            Guide.NFC -> setOf(PrivacySettingsController.Radio.NFC)
            Guide.LOCATION -> setOf(PrivacySettingsController.Radio.LOCATION)
            Guide.MOBILE -> setOf(PrivacySettingsController.Radio.MOBILE_DATA)
        }
    }

    private fun ordered(
        states: Map<PrivacySettingsController.Radio, LinkState>,
        include: (PrivacySettingsController.Radio, LinkState) -> Boolean,
    ): List<PrivacySettingsController.Radio> {
        return PrivacySettingsController.Radio.entries.filter { radio ->
            val state = states[radio] ?: return@filter false
            include(radio, state)
        }
    }
}
