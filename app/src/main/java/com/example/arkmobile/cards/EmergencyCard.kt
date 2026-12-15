package com.example.arkmobile.cards

/**
 * One offline emergency card. The text is data. This type does not load a
 * model or a database.
 */
data class EmergencyCard(
    val id: String,
    val title: String,
    val urgency: String,
    val steps: List<String>,
    val warnings: List<String>,
    val sourceName: String,
    val source: String,
    val reviewDate: String,
    val placeholder: Boolean,
    val phrases: List<String>,
)
