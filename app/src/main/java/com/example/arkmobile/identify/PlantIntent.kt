package com.example.arkmobile.identify

/**
 * Cheap, deterministic router deciding when the plant knowledge/tool is
 * appropriate.
 *
 * The on-device model is too small for reliable tool calling, so the routing
 * decision is made here instead of by the model: the Identify screen always
 * uses the plant tool, while general chat only includes the plant database
 * when the question is plausibly about plants, food or medicine. Anything
 * else searches the rest of the library.
 */
object PlantIntent {

    private val TERMS = setOf(
        // Plants and their parts
        "plant", "plants", "leaf", "leaves", "flower", "flowers", "tree", "trees",
        "herb", "herbs", "weed", "weeds", "shrub", "vine", "fern", "moss",
        "seed", "seeds", "fruit", "fruits", "root", "roots", "bark", "succulent",
        "cactus", "cacti", "mushroom", "mushrooms", "fungus", "fungi",
        "wildflower", "conifer", "deciduous", "evergreen", "pollinator",
        "species", "genus", "botanical", "botany", "forage", "foraging",
        "garden", "gardening",
        // Food and medicine (the plant database covers edible/medicinal uses)
        "edible", "eat", "eating", "food", "poison", "poisonous", "toxic",
        "medicinal", "medicine", "remedy", "tea", "infusion",
    )

    /** True when [text] mentions a plant, food or medicine topic. */
    fun isPlantQuestion(text: String): Boolean {
        val words = text.lowercase()
            .split(Regex("[^\\p{L}]+"))
            .filter { it.isNotBlank() }
        return words.any { it in TERMS }
    }
}
