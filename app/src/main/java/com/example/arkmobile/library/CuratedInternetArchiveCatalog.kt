package com.example.arkmobile.library

import java.net.URLDecoder

/**
 * One curated Internet Archive entry: a display title and the published
 * archive.org search URL. Tapping an entry runs that search through the
 * existing IA lookup (title phrase → title terms → description tiers);
 * picking a result item and file then downloads through the checked path
 * (HEAD size, 5% reserve, header validation, atomic replace on updates).
 */
data class CuratedInternetArchiveEntry(
    val title: String,
    val searchUrl: String,
) {
    /**
     * Plain search text for [InternetArchive.lookup]: the inner phrase for
     * `title:"…"` Lucene queries, otherwise the decoded plain query.
     */
    val query: String get() = queryOf(searchUrl)

    companion object {
        fun queryOf(searchUrl: String): String {
            val raw = searchUrl.substringAfter("query=", "")
                .substringBefore("&")
                .substringBefore("#")
            val decoded = runCatching { URLDecoder.decode(raw, "UTF-8") }
                .getOrDefault(raw).trim()
            val withoutField = decoded.removePrefix("title:").trim()
            return withoutField.removeSurrounding("\"").trim()
        }
    }
}

/**
 * Fixed curated Internet Archive list replacing free-form search. Entries
 * are the published search links; each runs its search on tap.
 */
object CuratedInternetArchiveCatalog {

    val entries: List<CuratedInternetArchiveEntry> = listOf(
        // Medical & health
        CuratedInternetArchiveEntry("Where There Is No Doctor", "https://archive.org/search?query=title%3A%22Where+There+Is+No+Doctor%22"),
        CuratedInternetArchiveEntry("Where There Is No Dentist", "https://archive.org/search?query=title%3A%22Where+There+Is+No+Dentist%22"),
        CuratedInternetArchiveEntry("Emergency War Surgery", "https://archive.org/search?query=title%3A%22Emergency+War+Surgery%22"),
        CuratedInternetArchiveEntry("Wilderness Medicine", "https://archive.org/search?query=wilderness+medicine"),
        CuratedInternetArchiveEntry("The Merck Manual", "https://archive.org/search?query=title%3A%22Merck+Manual%22"),
        CuratedInternetArchiveEntry("Gray's Anatomy", "https://archive.org/search?query=title%3A%22Gray%27s+Anatomy%22"),
        CuratedInternetArchiveEntry("First Aid Manuals", "https://archive.org/search?query=first+aid+manual"),
        CuratedInternetArchiveEntry("Field Medicine", "https://archive.org/search?query=field+medicine+emergency"),
        CuratedInternetArchiveEntry("United States Pharmacopeia", "https://archive.org/search?query=United+States+Pharmacopeia"),
        CuratedInternetArchiveEntry("National Formulary", "https://archive.org/search?query=National+Formulary+medications"),
        CuratedInternetArchiveEntry("Physicians' Desk Reference", "https://archive.org/search?query=Physicians+Desk+Reference"),
        CuratedInternetArchiveEntry("Drug Identification References", "https://archive.org/search?query=drug+identification+pharmaceutical"),
        CuratedInternetArchiveEntry("Poisoning and Toxicology Manuals", "https://archive.org/search?query=poisoning+toxicology+manual"),
        // Plants & identification
        CuratedInternetArchiveEntry("Sturtevant's Edible Plants of the World", "https://archive.org/search?query=title%3A%22Sturtevant%27s+Edible+Plants%22"),
        CuratedInternetArchiveEntry("Edible Wild Plants", "https://archive.org/search?query=edible+wild+plants"),
        CuratedInternetArchiveEntry("Poisonous Plants of the United States", "https://archive.org/search?query=poisonous+plants+United+States"),
        CuratedInternetArchiveEntry("Medicinal Plants", "https://archive.org/search?query=medicinal+plants+herbal"),
        CuratedInternetArchiveEntry("Mushrooms: Edible and Poisonous", "https://archive.org/search?query=edible+poisonous+mushrooms+identification"),
        CuratedInternetArchiveEntry("Field Guide to North American Wild Plants", "https://archive.org/search?query=North+American+wild+plant+field+guide"),
        CuratedInternetArchiveEntry("Florida Native Plants", "https://archive.org/search?query=Florida+native+plants+identification"),
        // Water
        CuratedInternetArchiveEntry("Water Supply and Sanitation", "https://archive.org/search?query=water+supply+sanitation+manual"),
        CuratedInternetArchiveEntry("Water Purification Manuals", "https://archive.org/search?query=water+purification+manual"),
        CuratedInternetArchiveEntry("Rural Water Supply", "https://archive.org/search?query=rural+water+supply"),
        CuratedInternetArchiveEntry("Handbook of Water Treatment", "https://archive.org/search?query=water+treatment+handbook"),
        CuratedInternetArchiveEntry("Rainwater Harvesting", "https://archive.org/search?query=rainwater+harvesting+manual"),
        CuratedInternetArchiveEntry("Emergency Water Supply", "https://archive.org/search?query=emergency+water+supply"),
        // Food preservation & country living
        CuratedInternetArchiveEntry("USDA Complete Guide to Home Canning", "https://archive.org/search?query=title%3A%22Complete+Guide+to+Home+Canning%22"),
        CuratedInternetArchiveEntry("Food Preservation", "https://archive.org/search?query=food+preservation+manual"),
        CuratedInternetArchiveEntry("Home Canning and Preserving", "https://archive.org/search?query=home+canning+preserving"),
        CuratedInternetArchiveEntry("Dehydrating Food", "https://archive.org/search?query=food+dehydration+manual"),
        CuratedInternetArchiveEntry("Meat Smoking and Curing", "https://archive.org/search?query=meat+smoking+curing"),
        CuratedInternetArchiveEntry("Fermentation and Pickling", "https://archive.org/search?query=food+fermentation+pickling"),
        CuratedInternetArchiveEntry("Root Cellar Storage", "https://archive.org/search?query=root+cellar+food+storage"),
        CuratedInternetArchiveEntry("The Encyclopedia of Country Living", "https://archive.org/search?query=title%3A%22Encyclopedia+of+Country+Living%22"),
        CuratedInternetArchiveEntry("Farmers' Handbooks", "https://archive.org/search?query=farmers+handbook+agriculture"),
        CuratedInternetArchiveEntry("Vegetable Gardening", "https://archive.org/search?query=vegetable+gardening+manual"),
        CuratedInternetArchiveEntry("Seed Saving", "https://archive.org/search?query=seed+saving+manual"),
        CuratedInternetArchiveEntry("Soil Improvement and Composting", "https://archive.org/search?query=soil+improvement+composting"),
        CuratedInternetArchiveEntry("Small Scale Farming", "https://archive.org/search?query=small+scale+farming"),
        CuratedInternetArchiveEntry("Livestock Management", "https://archive.org/search?query=livestock+management+manual"),
        CuratedInternetArchiveEntry("Poultry Raising", "https://archive.org/search?query=poultry+raising+manual"),
        CuratedInternetArchiveEntry("Beekeeping", "https://archive.org/search?query=beekeeping+manual"),
        CuratedInternetArchiveEntry("Foxfire Books", "https://archive.org/search?query=Foxfire+books+traditional+skills"),
        // Shelter & building
        CuratedInternetArchiveEntry("Shelter Construction Manuals", "https://archive.org/search?query=shelter+construction+manual"),
        CuratedInternetArchiveEntry("Log Cabin Construction", "https://archive.org/search?query=log+cabin+construction"),
        CuratedInternetArchiveEntry("Adobe Construction", "https://archive.org/search?query=adobe+building+construction"),
        CuratedInternetArchiveEntry("Traditional Building Techniques", "https://archive.org/search?query=traditional+building+techniques"),
        CuratedInternetArchiveEntry("Insulation and Heating", "https://archive.org/search?query=home+insulation+heating+manual"),
        CuratedInternetArchiveEntry("Camp Craft and Woodcraft", "https://archive.org/search?query=camp+craft+woodcraft"),
        CuratedInternetArchiveEntry("Wood Stove Construction", "https://archive.org/search?query=wood+stove+construction"),
        CuratedInternetArchiveEntry("Rocket Stove Construction", "https://archive.org/search?query=rocket+stove"),
        CuratedInternetArchiveEntry("Charcoal Production", "https://archive.org/search?query=charcoal+production+manual"),
        CuratedInternetArchiveEntry("Fire Starting and Survival", "https://archive.org/search?query=fire+starting+wilderness+survival"),
        CuratedInternetArchiveEntry("Outdoor Cooking", "https://archive.org/search?query=outdoor+camp+cooking+manual"),
        // Energy, electrical & radio
        CuratedInternetArchiveEntry("Solar Energy Handbook", "https://archive.org/search?query=solar+energy+handbook"),
        CuratedInternetArchiveEntry("Solar Electricity", "https://archive.org/search?query=solar+electricity+manual"),
        CuratedInternetArchiveEntry("Photovoltaic Systems", "https://archive.org/search?query=photovoltaic+systems+manual"),
        CuratedInternetArchiveEntry("Wind Power", "https://archive.org/search?query=wind+power+manual"),
        CuratedInternetArchiveEntry("Batteries and Battery Maintenance", "https://archive.org/search?query=battery+maintenance+handbook"),
        CuratedInternetArchiveEntry("Electrical Wiring", "https://archive.org/search?query=electrical+wiring+manual"),
        CuratedInternetArchiveEntry("Generators and Small Engines", "https://archive.org/search?query=generator+repair+manual"),
        CuratedInternetArchiveEntry("ARRL Handbook", "https://archive.org/search?query=ARRL+Handbook"),
        CuratedInternetArchiveEntry("ARRL Antenna Book", "https://archive.org/search?query=ARRL+Antenna+Book"),
        CuratedInternetArchiveEntry("Amateur Radio Manuals", "https://archive.org/search?query=amateur+radio+manual"),
        CuratedInternetArchiveEntry("Radio Communications", "https://archive.org/search?query=radio+communications+manual"),
        CuratedInternetArchiveEntry("Electronic Troubleshooting", "https://archive.org/search?query=electronics+troubleshooting+manual"),
        CuratedInternetArchiveEntry("Morse Code", "https://archive.org/search?query=morse+code+manual"),
        // Mechanics & repair
        CuratedInternetArchiveEntry("Farm Mechanics", "https://archive.org/search?query=title%3A%22Farm+Mechanics%22"),
        CuratedInternetArchiveEntry("Machinery Repair Manuals", "https://archive.org/search?query=machinery+repair+manual"),
        CuratedInternetArchiveEntry("Small Engine Repair", "https://archive.org/search?query=small+engine+repair"),
        CuratedInternetArchiveEntry("Automotive Repair Manuals", "https://archive.org/search?query=automotive+repair+manual"),
        CuratedInternetArchiveEntry("Woodworking Manuals", "https://archive.org/search?query=woodworking+manual"),
        CuratedInternetArchiveEntry("Blacksmithing", "https://archive.org/search?query=blacksmithing+manual"),
        CuratedInternetArchiveEntry("Welding and Metalworking", "https://archive.org/search?query=welding+metalworking+manual"),
        CuratedInternetArchiveEntry("Plumbing Manuals", "https://archive.org/search?query=plumbing+manual"),
        // Survival, sanitation & preparedness
        CuratedInternetArchiveEntry("US Army Survival Manuals", "https://archive.org/search?query=US+Army+survival+manual"),
        CuratedInternetArchiveEntry("Wilderness Survival", "https://archive.org/search?query=wilderness+survival+manual"),
        CuratedInternetArchiveEntry("Camping and Woodcraft", "https://archive.org/search?query=Camping+and+Woodcraft+Kephart"),
        CuratedInternetArchiveEntry("Knots and Ropework", "https://archive.org/search?query=knots+ropework+manual"),
        CuratedInternetArchiveEntry("Land Navigation", "https://archive.org/search?query=land+navigation+military+manual"),
        CuratedInternetArchiveEntry("Tracking and Wilderness Skills", "https://archive.org/search?query=wilderness+tracking+manual"),
        CuratedInternetArchiveEntry("Humanure Handbook", "https://archive.org/search?query=title%3A%22Humanure+Handbook%22"),
        CuratedInternetArchiveEntry("Emergency Sanitation", "https://archive.org/search?query=emergency+sanitation+manual"),
        CuratedInternetArchiveEntry("Rural Sanitation", "https://archive.org/search?query=rural+sanitation+manual"),
        CuratedInternetArchiveEntry("Soap Making", "https://archive.org/search?query=soap+making+manual"),
        CuratedInternetArchiveEntry("Waste Disposal", "https://archive.org/search?query=waste+disposal+sanitation"),
        CuratedInternetArchiveEntry("FEMA Emergency Preparedness Manuals", "https://archive.org/search?query=FEMA+emergency+preparedness"),
        CuratedInternetArchiveEntry("Hurricane Preparedness", "https://archive.org/search?query=hurricane+preparedness+manual"),
        CuratedInternetArchiveEntry("Flood Preparedness", "https://archive.org/search?query=flood+preparedness+manual"),
        CuratedInternetArchiveEntry("Tornado Safety", "https://archive.org/search?query=tornado+safety+manual"),
        CuratedInternetArchiveEntry("Disaster Response", "https://archive.org/search?query=disaster+response+manual"),
        CuratedInternetArchiveEntry("Emergency Management", "https://archive.org/search?query=emergency+management+handbook"),
        // General reference
        CuratedInternetArchiveEntry("The Foxfire Series", "https://archive.org/search?query=Foxfire+traditional+skills"),
        CuratedInternetArchiveEntry("Scientific American Cyclopedia", "https://archive.org/search?query=scientific+cyclopedia+engineering"),
        CuratedInternetArchiveEntry("Encyclopedia of Practical Information", "https://archive.org/search?query=practical+encyclopedia+mechanical+science"),
        CuratedInternetArchiveEntry("Practical Engineering", "https://archive.org/search?query=practical+engineering+handbook"),
        CuratedInternetArchiveEntry("Chemistry Handbooks", "https://archive.org/search?query=chemistry+handbook"),
        CuratedInternetArchiveEntry("Physics Handbooks", "https://archive.org/search?query=physics+handbook"),
    )
}
