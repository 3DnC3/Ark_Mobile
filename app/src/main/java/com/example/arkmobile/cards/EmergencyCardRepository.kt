package com.example.arkmobile.cards

import android.content.Context
import android.content.pm.ApplicationInfo

/**
 * Loads the bundled card files. This does not open a database or a model.
 * Placeholder cards stay out of a non-debug install.
 */
object EmergencyCardRepository {

    data class Loaded(
        val cards: List<EmergencyCard>,
        val synonyms: Map<String, List<String>>,
    )

    fun load(context: Context): Loaded {
        val allowPlaceholders = isDebuggable(context)
        val cards = readAsset(context, "emergency_cards.json")?.let { text ->
            EmergencyCardLoader.load(text, allowPlaceholders)
        }.orEmpty()
        val synonyms = readAsset(context, "card_synonyms.json")?.let { text ->
            EmergencyCardLoader.loadSynonyms(text)
        }.orEmpty()
        return Loaded(cards, synonyms)
    }

    private fun readAsset(context: Context, name: String): String? =
        runCatching { context.assets.open(name).bufferedReader().use { it.readText() } }.getOrNull()

    private fun isDebuggable(context: Context): Boolean =
        (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
}
