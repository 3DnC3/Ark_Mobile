package com.example.arkmobile.library

import com.example.arkmobile.storage.StorageCapacity
import com.example.arkmobile.storage.VolumeCapacity

/**
 * One downloadable entry in the curated ZIM library: a display title and the
 * published Kiwix URL as listed. Downloads never trust this URL blindly —
 * the newest file for the entry's pattern is resolved from the collection
 * folder index first, then HEAD-verified (size/type, `.sha256` sidecar when
 * present) and reserve-checked before anything transfers.
 */
data class CuratedZim(
    val title: String,
    val url: String,
    val category: String,
    /** Display size from the library sheet, such as `1.3 GB`. Not an exact byte count. */
    val sizeLabel: String,
) {
    val fileName: String get() = url.substringAfterLast('/')

    /** Collection folder on the Kiwix mirror, e.g. `stack_exchange`. */
    val folder: String
        get() = url.substringAfter("/zim/", "").substringBefore('/').ifBlank { "other" }

    /**
     * Filename pattern prefix identifying this entry across editions, e.g.
     * `wikipedia_en_medicine_maxi_`. A newer edition keeps the same prefix
     * with a newer `_yyyy-MM` date. Some mirrors add a letter, as in `2026-11a`.
     */
    val prefix: String
        get() = fileName.removeSuffix(".zim")
            .replace(Regex("""_\d{4}-\d{2}[a-z]?$""", RegexOption.IGNORE_CASE), "") + "_"

    val listedDate: String? get() = WikipediaTiers.dateOfFileName(fileName)
}

data class ResolvedCurated(
    val entry: CuratedZim,
    val resolvedFileName: String,
    val resolvedUrl: String,
    /** Exact size from HEAD, or 0 when the server did not report one. */
    val sizeBytes: Long,
    /** `.sha256` sidecar URL when the mirror publishes one, else "". */
    val sha256Url: String,
)

data class CuratedCard(
    val entry: CuratedZim,
    val resolved: ResolvedCurated?,
    val state: WikipediaTierState,
    val requiredNowBytes: Long,
    val reason: String,
)

/**
 * Fixed curated ZIM library replacing free-form catalog search. Titles and
 * base URLs are the published list; everything size/date/checksum related is
 * resolved live per pattern, so a newer edition on the mirror is picked up
 * (and offered as an update) without an app update.
 */
object CuratedZimCatalog {

    val zimEntries: List<CuratedZim> = listOf(
        CuratedZim("True prepper", "https://lb.download.kiwix.org/zim/other/trueprepper.com_en_all_2026-05.zim", "Preparedness & Survival", "1.3 GB"),
        CuratedZim("Urban Prepper", "https://lb.download.kiwix.org/zim/videos/urban-prepper_en_all_2026-11a.zim", "Preparedness & Survival", "2.0 GB"),
        CuratedZim("Post Disaster Resource Library", "https://lb.download.kiwix.org/zim/other/zimgit-post-disaster_en_2024-05.zim", "Preparedness & Survival", "614.8 MB"),
        CuratedZim("Survivor Library", "https://lb.download.kiwix.org/zim/zimit/survivorlibrary.com_en_all_2026-09.zim", "Preparedness & Survival", "205.2 GB"),
        CuratedZim("Canadian Prepper: Winter Prepping", "https://lb.download.kiwix.org/zim/videos/canadian-prepper_en_winterprepping_2026-08.zim", "Preparedness & Survival", "1.2 GB"),
        CuratedZim("Canadian Prepper: Prepping Food", "https://lb.download.kiwix.org/zim/videos/canadian-prepper_en_preppingfood_2026-10.zim", "Preparedness & Survival", "2.0 GB"),
        CuratedZim("Canadian Prepper: Bug Out Roll", "https://lb.download.kiwix.org/zim/videos/canadian-prepper_en_bugoutroll_2026-10.zim", "Preparedness & Survival", "838.4 MB"),
        CuratedZim("Canadian Prepper: Bug Out Concepts", "https://lb.download.kiwix.org/zim/videos/canadian-prepper_en_bugoutconcepts_2026-11.zim", "Preparedness & Survival", "2.7 GB"),
        CuratedZim("Ready.gov", "https://lb.download.kiwix.org/zim/zimit/ready.gov_en_all_2026-10.zim", "Preparedness & Survival", "1.9 GB"),
        CuratedZim("Be ready UK", "https://lb.download.kiwix.org/zim/zimit/beready.campaign.gov.uk_en_all_2026-11a.zim", "Preparedness & Survival", "158.4 MB"),
        CuratedZim("Learning Self-Reliance", "https://lb.download.kiwix.org/zim/videos/lrnselfreliance_en_all_2026-09.zim", "Preparedness & Survival", "3.7 GB"),
        CuratedZim("Army Publishing Directorate", "https://lb.download.kiwix.org/zim/zimit/armypubs_en_all_2024-12.zim", "Preparedness & Survival", "7.7 GB"),
        CuratedZim("A Library of Knots", "https://lb.download.kiwix.org/zim/other/zimgit-knots_en_2024-08.zim", "Preparedness & Survival", "26.7 MB"),
        CuratedZim("Knots by Wikipedia", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_knots_maxi_2026-10.zim", "Preparedness & Survival", "13.4 MB"),
        CuratedZim("Water Treatment Library", "https://lb.download.kiwix.org/zim/other/zimgit-water_en_2024-08.zim", "Preparedness & Survival", "20.0 MB"),
        CuratedZim("The Great Outdoors Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/outdoors.stackexchange.com_en_all_2026-10.zim", "Preparedness & Survival", "135.3 MB"),
        CuratedZim("ScoutWiki [maxi]", "https://lb.download.kiwix.org/zim/other/scoutwiki.org_en_all_maxi_2026-10.zim", "Preparedness & Survival", "24.2 MB"),
        CuratedZim("Solar Powered LowTech Magazine", "https://lb.download.kiwix.org/zim/zimit/solar.lowtechmagazine.com_mul_all_2025-01.zim", "Preparedness & Survival", "668.1 MB"),
        CuratedZim("Permacomputing", "https://lb.download.kiwix.org/zim/zimit/permacomputing.net_en_all_2026-12.zim", "Preparedness & Survival", "1.2 MB"),
        CuratedZim("CD3WD Project", "https://lb.download.kiwix.org/zim/zimit/cd3wdproject.org_en_all_2026-11.zim", "Preparedness & Survival", "546.1 MB"),
        CuratedZim("Sustainable Living Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/sustainability.stackexchange.com_en_all_2026-10.zim", "Preparedness & Survival", "26.4 MB"),
        CuratedZim("Appropedia [maxi]", "https://lb.download.kiwix.org/zim/other/appropedia_en_all_maxi_2026-02.zim", "Preparedness & Survival", "554.7 MB"),
        CuratedZim("Project Gutenberg: Military Science (LCC U)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-u_2026-11a.zim", "Preparedness & Survival", "864.4 MB"),
        CuratedZim("MedlinePlus", "https://lb.download.kiwix.org/zim/zimit/medlineplus.gov_en_all_2025-01.zim", "Medical & Health", "1.8 GB"),
        CuratedZim("Military Medicine", "https://lb.download.kiwix.org/zim/zimit/irp.fas.org_en_military-medicine_2026-10.zim", "Medical & Health", "62.0 MB"),
        CuratedZim("Borden Institute", "https://lb.download.kiwix.org/zim/zimit/medcoe.army.mil_en_borden_2026-12c.zim", "Medical & Health", "5.7 GB"),
        CuratedZim("Libre Pathology [maxi]", "https://lb.download.kiwix.org/zim/other/librepathology_en_all_maxi_2026-11.zim", "Medical & Health", "75.8 MB"),
        CuratedZim("Surviving Residency", "https://lb.download.kiwix.org/zim/videos/quickguidesformedicine_en_all_2026-11.zim", "Medical & Health", "503.3 MB"),
        CuratedZim("MDWiki Medical Encyclopedia", "https://lb.download.kiwix.org/zim/other/mdwiki_en_all_2025-11.zim", "Medical & Health", "10.0 GB"),
        CuratedZim("Medicine LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_med_2025-01.zim", "Medical & Health", "1.1 GB"),
        CuratedZim("Travelers' Health", "https://lb.download.kiwix.org/zim/zimit/wwwnc.cdc.gov_en_all_2024-11.zim", "Medical & Health", "170.1 MB"),
        CuratedZim("WikiMed Medical Encyclopedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_medicine_nopic_2026-10.zim", "Medical & Health", "999.2 MB"),
        CuratedZim("Medical Library (zimgit-medicine)", "https://lb.download.kiwix.org/zim/other/zimgit-medicine_en_2024-08.zim", "Medical & Health", "66.9 MB"),
        CuratedZim("NHS' Medicines A to Z", "https://lb.download.kiwix.org/zim/zimit/nhs.uk_en_medicines_2026-09b.zim", "Medical & Health", "14.6 MB"),
        CuratedZim("Medical Sciences Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/medicalsciences.stackexchange.com_en_all_2026-10.zim", "Medical & Health", "57.8 MB"),
        CuratedZim("Physical Fitness Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/fitness.stackexchange.com_en_all_2026-10.zim", "Medical & Health", "76.1 MB"),
        CuratedZim("Parenting Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/parenting.stackexchange.com_en_all_2026-10.zim", "Medical & Health", "57.3 MB"),
        CuratedZim("WikiVet [maxi]", "https://lb.download.kiwix.org/zim/other/wikivet.net_en_all_maxi_2026-07a.zim", "Medical & Health", "54.3 MB"),
        CuratedZim("Skin of Color Society", "https://lb.download.kiwix.org/zim/other/skin-of-color-society_en_all_2026-11.zim", "Medical & Health", "1.3 GB"),
        CuratedZim("Project Gutenberg: Medicine (LCC R)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-r_2026-11a.zim", "Medical & Health", "1.4 GB"),
        CuratedZim("TED pandemic", "https://lb.download.kiwix.org/zim/ted/ted_mul_pandemic_2026-12.zim", "Medical & Health", "1.1 GB"),
        CuratedZim("TED coronavirus", "https://lb.download.kiwix.org/zim/ted/ted_mul_coronavirus_2026-09.zim", "Medical & Health", "1.3 GB"),
        CuratedZim("TED microbes", "https://lb.download.kiwix.org/zim/ted/ted_mul_microbes_2026-09.zim", "Medical & Health", "72.9 MB"),
        CuratedZim("Psychology & Neuroscience Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/psychology.stackexchange.com_en_all_2026-10.zim", "Medical & Health", "60.9 MB"),
        CuratedZim("FOSS cooking", "https://lb.download.kiwix.org/zim/zimit/foss.cooking_en_all_2026-11.zim", "Food & Cooking", "29.0 MB"),
        CuratedZim("based.cooking LukeSmith", "https://lb.download.kiwix.org/zim/zimit/based.cooking_en_all_2026-11.zim", "Food & Cooking", "22.0 MB"),
        CuratedZim("Public Domain Recipes", "https://lb.download.kiwix.org/zim/zimit/publicdomainrecipes.com_en_all_2026-11.zim", "Food & Cooking", "16.3 MB"),
        CuratedZim("GrimGrains Recipes", "https://lb.download.kiwix.org/zim/zimit/grimgrains_en_all_2026-11.zim", "Food & Cooking", "25.4 MB"),
        CuratedZim("Food for Preppers", "https://lb.download.kiwix.org/zim/other/zimgit-food-preparation_en_2025-04.zim", "Food & Cooking", "93.3 MB"),
        CuratedZim("USDA Guide to Home Canning", "https://lb.download.kiwix.org/zim/other/usda-2015_en_2025-04.zim", "Food & Cooking", "18.9 MB"),
        CuratedZim("Cooking Q&A (Seasoned Advice)", "https://lb.download.kiwix.org/zim/stack_exchange/cooking.stackexchange.com_en_all_2026-10.zim", "Food & Cooking", "227.1 MB"),
        CuratedZim("Homebrewing Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/homebrew.stackexchange.com_en_all_2026-10.zim", "Food & Cooking", "35.6 MB"),
        CuratedZim("Beer, Wine & Spirits Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/alcohol.stackexchange.com_en_all_2026-10.zim", "Food & Cooking", "13.4 MB"),
        CuratedZim("Coffee Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/coffee.stackexchange.com_en_all_2026-10.zim", "Food & Cooking", "16.6 MB"),
        CuratedZim("Veganism & Vegetarianism Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/vegetarianism.stackexchange.com_en_all_2026-10.zim", "Food & Cooking", "9.3 MB"),
        CuratedZim("TED farming", "https://lb.download.kiwix.org/zim/ted/ted_mul_farming_2026-09.zim", "Food & Cooking", "789.8 MB"),
        CuratedZim("Project Gutenberg: Agriculture (LCC S)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-s_2026-11a.zim", "Food & Cooking", "3.2 GB"),
        CuratedZim("iFixit in English", "https://lb.download.kiwix.org/zim/ifixit/ifixit_en_all_2026-12.zim", "Engineering & Technology", "4.0 GB"),
        CuratedZim("Motor Vehicle Mechanics", "https://lb.download.kiwix.org/zim/stack_exchange/mechanics.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "325.8 MB"),
        CuratedZim("Home Improvement Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/diy.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "1.9 GB"),
        CuratedZim("Electronics Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/electronics.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "4.0 GB"),
        CuratedZim("Amateur Radio Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/ham.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "73.5 MB"),
        CuratedZim("Arduino Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/arduino.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "247.6 MB"),
        CuratedZim("Raspberry Pi Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/raspberrypi.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "284.7 MB"),
        CuratedZim("Woodworking Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/woodworking.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "101.7 MB"),
        CuratedZim("Engineering Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/engineering.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "246.6 MB"),
        CuratedZim("Engineering LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_eng_2025-01.zim", "Engineering & Technology", "647.0 MB"),
        CuratedZim("FreeCAD documentation [maxi]", "https://lb.download.kiwix.org/zim/other/wiki.freecad.org_en_all_maxi_2026-12.zim", "Engineering & Technology", "158.7 MB"),
        CuratedZim("OpenWRT", "https://lb.download.kiwix.org/zim/zimit/openwrt.org_en_all_2026-07.zim", "Engineering & Technology", "495.8 MB"),
        CuratedZim("energypedia [maxi]", "https://lb.download.kiwix.org/zim/other/energypedia_en_all_maxi_2026-06.zim", "Engineering & Technology", "762.7 MB"),
        CuratedZim("3D Printing Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/3dprinting.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "114.8 MB"),
        CuratedZim("Robotics Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/robotics.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "232.1 MB"),
        CuratedZim("Bicycles Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/bicycles.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "476.1 MB"),
        CuratedZim("Drones and Model Aircraft Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/drones.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "12.1 MB"),
        CuratedZim("Internet of Things Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/iot.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "19.7 MB"),
        CuratedZim("Termux Wiki [maxi]", "https://lb.download.kiwix.org/zim/other/termux_en_all_maxi_2022-12.zim", "Engineering & Technology", "2.2 MB"),
        CuratedZim("Android Enthusiasts Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/android.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "393.4 MB"),
        CuratedZim("Hundred Rabbits", "https://lb.download.kiwix.org/zim/zimit/100r.co_en_all_2026-11.zim", "Engineering & Technology", "169.4 MB"),
        CuratedZim("ManKier - Linux man pages", "https://lb.download.kiwix.org/zim/zimit/www.mankier.com_en_all_2026-10.zim", "Engineering & Technology", "174.4 MB"),
        CuratedZim("Restarters [maxi]", "https://lb.download.kiwix.org/zim/other/restarters_en_all_maxi_2026-10.zim", "Engineering & Technology", "16.3 MB"),
        CuratedZim("Project Gutenberg: Technology incl. cooking (LCC T)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-t_2026-11a.zim", "Engineering & Technology", "8.9 GB"),
        CuratedZim("Workforce LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_workforce_2026-01.zim", "Engineering & Technology", "489.9 MB"),
        CuratedZim("TED energy", "https://lb.download.kiwix.org/zim/ted/ted_mul_energy_2026-09.zim", "Engineering & Technology", "1.8 GB"),
        CuratedZim("Unix & Linux Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/unix.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "1.2 GB"),
        CuratedZim("ArchWiki [maxi]", "https://lb.download.kiwix.org/zim/other/archlinux_en_all_maxi_2026-10.zim", "Engineering & Technology", "36.5 MB"),
        CuratedZim("Super User", "https://lb.download.kiwix.org/zim/stack_exchange/superuser.com_en_all_2026-10.zim", "Engineering & Technology", "3.7 GB"),
        CuratedZim("Hardware Recommendations Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/hardwarerecs.stackexchange.com_en_all_2026-10.zim", "Engineering & Technology", "40.1 MB"),
        CuratedZim("Wikipedia [mini]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_all_mini_2026-09.zim", "General Reference", "13.4 GB"),
        CuratedZim("Wikipedia in simple English [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en-simple_all_nopic_2026-09.zim", "General Reference", "1.0 GB"),
        CuratedZim("Wikipedia's 1m Top Articles [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_top1m_nopic_2026-11.zim", "General Reference", "21.7 GB"),
        CuratedZim("Best of Wikipedia [mini]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_top_mini_2026-09.zim", "General Reference", "283.1 MB"),
        CuratedZim("Wiktionary [nopic]", "https://lb.download.kiwix.org/zim/wiktionary/wiktionary_en_all_nopic_2026-11.zim", "General Reference", "13.8 GB"),
        CuratedZim("Wiktionary in Simple English [nopic]", "https://lb.download.kiwix.org/zim/wiktionary/wiktionary_en-simple_all_nopic_2026-10.zim", "General Reference", "29.9 MB"),
        CuratedZim("Wikibooks [nopic]", "https://lb.download.kiwix.org/zim/wikibooks/wikibooks_en_all_nopic_2026-10.zim", "General Reference", "3.3 GB"),
        CuratedZim("Wikisource [nopic]", "https://lb.download.kiwix.org/zim/wikisource/wikisource_en_all_nopic_2026-09.zim", "General Reference", "3.6 GB"),
        CuratedZim("Wikiquote [nopic]", "https://lb.download.kiwix.org/zim/wikiquote/wikiquote_en_all_nopic_2026-10.zim", "General Reference", "382.8 MB"),
        CuratedZim("Wikiversity [nopic]", "https://lb.download.kiwix.org/zim/wikiversity/wikiversity_en_all_nopic_2026-11.zim", "General Reference", "1.5 GB"),
        CuratedZim("Webster's 1913 Dictionary", "https://lb.download.kiwix.org/zim/zimit/websters1913_en_all_2026-12a.zim", "General Reference", "92.9 MB"),
        CuratedZim("Encyclopedia of Philosophy", "https://lb.download.kiwix.org/zim/zimit/internet-encyclopedia-philosophy_en_all_2026-11.zim", "General Reference", "117.9 MB"),
        CuratedZim("CIA World Factbook - 2020", "https://lb.download.kiwix.org/zim/other/theworldfactbook_en_all_2026-02.zim", "General Reference", "388.5 MB"),
        CuratedZim("Wikivoyage [nopic]", "https://lb.download.kiwix.org/zim/wikivoyage/wikivoyage_en_all_nopic_2026-12.zim", "General Reference", "unknown"),
        CuratedZim("Citizens Information", "https://lb.download.kiwix.org/zim/zimit/citizensinformation.ie_en_all_2026-08.zim", "General Reference", "111.5 MB"),
        CuratedZim("Law Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/law.stackexchange.com_en_all_2026-10.zim", "General Reference", "178.5 MB"),
        CuratedZim("Personal Finance & Money Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/money.stackexchange.com_en_all_2026-10.zim", "General Reference", "242.4 MB"),
        CuratedZim("Consumer Rights Wiki [maxi]", "https://lb.download.kiwix.org/zim/other/consumerrights.wiki_en_all_maxi_2026-12.zim", "General Reference", "22.8 MB"),
        CuratedZim("Travel Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/travel.stackexchange.com_en_all_2026-10.zim", "General Reference", "440.6 MB"),
        CuratedZim("English Language Learners Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/ell.stackexchange.com_en_all_2026-10.zim", "General Reference", "453.1 MB"),
        CuratedZim("English Language & Usage Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/english.stackexchange.com_en_all_2026-10.zim", "General Reference", "738.5 MB"),
        CuratedZim("Project Gutenberg: General Works (LCC A)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-a_2026-11a.zim", "General Reference", "9.0 GB"),
        CuratedZim("Geography by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_geography_nopic_2026-10.zim", "General Reference", "586.4 MB"),
        CuratedZim("History by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_history_nopic_2026-10.zim", "General Reference", "736.0 MB"),
        CuratedZim("Lifehacks Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/lifehacks.stackexchange.com_en_all_2026-10.zim", "General Reference", "46.7 MB"),
        CuratedZim("Project Gutenberg: Law (LCC K)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-k_2026-11a.zim", "General Reference", "208.2 MB"),
        CuratedZim("Gardenology", "https://lb.download.kiwix.org/zim/other/gardenology.org_en_all_2026-09.zim", "Nature, Outdoor & Geophagy", "107.3 MB"),
        CuratedZim("Gardening & Landscaping Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/gardening.stackexchange.com_en_all_2026-10.zim", "Nature, Outdoor & Geophagy", "889.9 MB"),
        CuratedZim("Wikispecies [nopic]", "https://lb.download.kiwix.org/zim/other/wikispecies_en_all_nopic_2026-10.zim", "Nature, Outdoor & Geophagy", "1.6 GB"),
        CuratedZim("Environment Encyclopedia", "https://lb.download.kiwix.org/zim/zimit/encyclopedie-environnement.org_en_all_2026-11.zim", "Nature, Outdoor & Geophagy", "4.0 GB"),
        CuratedZim("TED wildlife", "https://lb.download.kiwix.org/zim/ted/ted_mul_wildlife_2026-12.zim", "Nature, Outdoor & Geophagy", "154.2 MB"),
        CuratedZim("TED conservation", "https://lb.download.kiwix.org/zim/ted/ted_mul_conservation_2026-09.zim", "Nature, Outdoor & Geophagy", "939.8 MB"),
        CuratedZim("TED environment", "https://lb.download.kiwix.org/zim/ted/ted_mul_environment_2026-09.zim", "Nature, Outdoor & Geophagy", "5.8 GB"),
        CuratedZim("Climate change by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_climate-change_nopic_2026-10.zim", "Nature, Outdoor & Geophagy", "86.1 MB"),
        CuratedZim("Earth Science Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/earthscience.stackexchange.com_en_all_2026-10.zim", "Nature, Outdoor & Geophagy", "126.8 MB"),
        CuratedZim("Geosciences LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_geo_2026-01.zim", "Nature, Outdoor & Geophagy", "1.1 GB"),
        CuratedZim("Biology LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_bio_2025-01.zim", "Nature, Outdoor & Geophagy", "2.1 GB"),
        CuratedZim("Biology Courses", "https://lb.download.kiwix.org/zim/videos/biologycourses_en_all_2026-09.zim", "Nature, Outdoor & Geophagy", "189.8 MB"),
        CuratedZim("Biology Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/biology.stackexchange.com_en_all_2026-10.zim", "Nature, Outdoor & Geophagy", "405.4 MB"),
        CuratedZim("Bioacoustics Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/bioacoustics.stackexchange.com_en_all_2026-10.zim", "Nature, Outdoor & Geophagy", "9.6 MB"),
        CuratedZim("Pets Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/pets.stackexchange.com_en_all_2026-10.zim", "Nature, Outdoor & Geophagy", "82.8 MB"),
        CuratedZim("Offline Map: World", "https://lb.download.kiwix.org/zim/maps/maps_en_all_2026-06.zim", "Nature, Outdoor & Geophagy", "72.4 GB"),
        CuratedZim("Offline Map: Europe", "https://lb.download.kiwix.org/zim/maps/maps_en_europe_2026-08.zim", "Nature, Outdoor & Geophagy", "24.9 GB"),
        CuratedZim("Offline Map: Africa", "https://lb.download.kiwix.org/zim/maps/maps_en_africa_2026-08.zim", "Nature, Outdoor & Geophagy", "7.6 GB"),
        CuratedZim("Offline Map: Asia", "https://lb.download.kiwix.org/zim/maps/maps_en_asia_2026-08.zim", "Nature, Outdoor & Geophagy", "19.6 GB"),
        CuratedZim("Offline Map: Canada", "https://lb.download.kiwix.org/zim/maps/maps_en_canada_2026-06.zim", "Nature, Outdoor & Geophagy", "10.4 GB"),
        CuratedZim("Offline Map: Australia", "https://lb.download.kiwix.org/zim/maps/maps_en_australia_2026-06.zim", "Nature, Outdoor & Geophagy", "1.8 GB"),
        CuratedZim("OpenStreetMap Wiki [nopic]", "https://lb.download.kiwix.org/zim/other/openstreetmap-wiki_en_all_nopic_2026-10.zim", "Nature, Outdoor & Geophagy", "509.5 MB"),
        CuratedZim("TED sustainability", "https://lb.download.kiwix.org/zim/ted/ted_mul_sustainability_2026-12.zim", "Nature, Outdoor & Geophagy", "5.5 GB"),
        CuratedZim("FreeCodeCamp", "https://lb.download.kiwix.org/zim/freecodecamp/freecodecamp_en_all_2026-11.zim", "Science and Education", "11.2 MB"),
        CuratedZim("PhET Interactive Simulations", "https://lb.download.kiwix.org/zim/phet/phet_en_all_2026-11.zim", "Science and Education", "109.6 MB"),
        CuratedZim("Khan Academy (English - US curriculum)", "https://lb.download.kiwix.org/zim/other/khanacademy_en_all_2023-03.zim", "Science and Education", "167.6 GB"),
        CuratedZim("CrashCourse", "https://lb.download.kiwix.org/zim/other/crashcourse_en_all_2026-11.zim", "Science and Education", "23.1 GB"),
        CuratedZim("Chemistry LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_chem_2025-01.zim", "Science and Education", "2.0 GB"),
        CuratedZim("Physics LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_phys_2026-01.zim", "Science and Education", "533.6 MB"),
        CuratedZim("Statistics LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_stats_2026-01.zim", "Science and Education", "205.8 MB"),
        CuratedZim("Mathematics LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_math_2026-01.zim", "Science and Education", "792.2 MB"),
        CuratedZim("K-12 Education LibreTexts", "https://lb.download.kiwix.org/zim/libretexts/libretexts.org_en_k12_2026-01.zim", "Science and Education", "352.7 MB"),
        CuratedZim("Open Textbook Library", "https://lb.download.kiwix.org/zim/other/open-textbook-library_en_all_2026-11c.zim", "Science and Education", "3.1 GB"),
        CuratedZim("Milne Open Textbooks", "https://lb.download.kiwix.org/zim/zimit/milneopentextbooks.org_en_all_2026-11.zim", "Science and Education", "1.5 GB"),
        CuratedZim("Physics by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_physics_nopic_2026-10.zim", "Science and Education", "306.0 MB"),
        CuratedZim("Chemistry by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_chemistry_nopic_2026-10.zim", "Science and Education", "131.5 MB"),
        CuratedZim("Mathematics by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_mathematics_nopic_2026-12.zim", "Science and Education", "385.3 MB"),
        CuratedZim("Astronomy by Wikipedia [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_astronomy_nopic_2026-11.zim", "Science and Education", "557.3 MB"),
        CuratedZim("Physics Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/physics.stackexchange.com_en_all_2026-10.zim", "Science and Education", "1.7 GB"),
        CuratedZim("Chemistry Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/chemistry.stackexchange.com_en_all_2026-10.zim", "Science and Education", "400.5 MB"),
        CuratedZim("Mathematics Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/math.stackexchange.com_en_all_2026-08.zim", "Science and Education", "6.9 GB"),
        CuratedZim("OER4Schools", "https://lb.download.kiwix.org/zim/videos/oer4schools_en_all_2026-10.zim", "Science and Education", "1.2 GB"),
        CuratedZim("EduTech Wiki [maxi]", "https://lb.download.kiwix.org/zim/other/edutechwiki_en_all_maxi_2026-10.zim", "Science and Education", "56.6 MB"),
        CuratedZim("VOA Learning", "https://lb.download.kiwix.org/zim/videos/voa_learning_en_all_2025-01.zim", "Science and Education", "6.6 GB"),
        CuratedZim("Science in the Bath", "https://lb.download.kiwix.org/zim/videos/science-in-the-bath_en_all_2026-10.zim", "Science and Education", "441.4 MB"),
        CuratedZim("Science and Maths History Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/hsm.stackexchange.com_en_all_2026-10.zim", "Science and Education", "48.3 MB"),
        CuratedZim("Project Gutenberg: Science (LCC Q)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-q_2026-11a.zim", "Science and Education", "12.0 GB"),
        CuratedZim("Project Gutenberg: Education (LCC L)", "https://lb.download.kiwix.org/zim/books/gutenberg_en_lcc-l_2026-11a.zim", "Science and Education", "430.3 MB"),
        CuratedZim("Molecular & Cell Biology [nopic]", "https://lb.download.kiwix.org/zim/wikipedia/wikipedia_en_molcell_nopic_2026-10.zim", "Science and Education", "339.0 MB"),
        CuratedZim("The OpSec Bible", "https://lb.download.kiwix.org/zim/zimit/privacydefence.org_en_opsecbible_2026-12.zim", "Security and Privacy", "165.6 MB"),
        CuratedZim("The Guide to Online Anonymity", "https://lb.download.kiwix.org/zim/zimit/anonymousplanet.org_en_all_2026-05.zim", "Security and Privacy", "26.6 MB"),
        CuratedZim("OWASP Top 10", "https://lb.download.kiwix.org/zim/zimit/owasp.org_mul_top10_2026-12c.zim", "Security and Privacy", "3.0 MB"),
        CuratedZim("OWASP Cheat Sheet Series", "https://lb.download.kiwix.org/zim/zimit/owasp.org_en_cheatsheetseries_2026-12a.zim", "Security and Privacy", "38.7 MB"),
        CuratedZim("OWASP Web Security Testing", "https://lb.download.kiwix.org/zim/zimit/owasp.org_en_wstg_2026-12a.zim", "Security and Privacy", "10.3 MB"),
        CuratedZim("OWASP Mobile App Security", "https://lb.download.kiwix.org/zim/zimit/owasp.org_en_mas_2026-12b.zim", "Security and Privacy", "390.7 MB"),
        CuratedZim("OWASP Proactive Controls", "https://lb.download.kiwix.org/zim/zimit/owasp.org_en_proactivecontrols_2026-12a.zim", "Security and Privacy", "537 KB"),
        CuratedZim("OWASP Developer Guide", "https://lb.download.kiwix.org/zim/zimit/owasp.org_mul_devguide_2026-12b.zim", "Security and Privacy", "8.0 MB"),
        CuratedZim("Information Security Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/security.stackexchange.com_en_all_2026-10.zim", "Security and Privacy", "419.4 MB"),
        CuratedZim("Cryptography Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/crypto.stackexchange.com_en_all_2026-10.zim", "Security and Privacy", "177.5 MB"),
        CuratedZim("Tor Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/tor.stackexchange.com_en_all_2026-10.zim", "Security and Privacy", "30.5 MB"),
        CuratedZim("Incognito cat", "https://lb.download.kiwix.org/zim/zimit/incognitocat.me_en_all_2025-09.zim", "Security and Privacy", "8.9 MB"),
        CuratedZim("CloudFlare Learning Center", "https://lb.download.kiwix.org/zim/zimit/cloudflare.com_en_learning-center_2026-12a.zim", "Security and Privacy", "286.6 MB"),
        CuratedZim("Reverse Engineering Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/reverseengineering.stackexchange.com_en_all_2026-10.zim", "Security and Privacy", "110.0 MB"),
        CuratedZim("Network Engineering Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/networkengineering.stackexchange.com_en_all_2026-10.zim", "Security and Privacy", "124.2 MB"),
        CuratedZim("Noted.lol", "https://lb.download.kiwix.org/zim/zimit/noted.lol_en_all_2026-10.zim", "Security and Privacy", "2.1 GB"),
        CuratedZim("Arts & Crafts Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/crafts.stackexchange.com_en_all_2026-10.zim", "Other Interest", "55.8 MB"),
        CuratedZim("Photography Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/photo.stackexchange.com_en_all_2026-10.zim", "Other Interest", "429.8 MB"),
        CuratedZim("Music: Practice & Theory", "https://lb.download.kiwix.org/zim/stack_exchange/music.stackexchange.com_en_all_2026-10.zim", "Other Interest", "329.2 MB"),
        CuratedZim("Open Music Theory", "https://lb.download.kiwix.org/zim/zimit/openmusictheory.com_en_all_2026-12.zim", "Other Interest", "73.7 MB"),
        CuratedZim("TobyRush: Music Theory", "https://lb.download.kiwix.org/zim/other/tobyrush.com_en_music-theory_2026-11.zim", "Other Interest", "44.9 MB"),
        CuratedZim("Mutopia Project", "https://lb.download.kiwix.org/zim/zimit/mutopiaproject.org_en_all_2026-11.zim", "Other Interest", "6.2 GB"),
        CuratedZim("Graphic Design Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/graphicdesign.stackexchange.com_en_all_2026-10.zim", "Other Interest", "887.4 MB"),
        CuratedZim("Genealogy & Family History Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/genealogy.stackexchange.com_en_all_2026-10.zim", "Other Interest", "61.0 MB"),
        CuratedZim("Gramps genealogy Wiki [maxi]", "https://lb.download.kiwix.org/zim/other/gramps-project.org_en_wiki_maxi_2026-06.zim", "Other Interest", "559.0 MB"),
        CuratedZim("Chess Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/chess.stackexchange.com_en_all_2026-10.zim", "Other Interest", "78.4 MB"),
        CuratedZim("Board & Card Games Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/boardgames.stackexchange.com_en_all_2026-10.zim", "Other Interest", "102.7 MB"),
        CuratedZim("Martial Arts Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/martialarts.stackexchange.com_en_all_2026-10.zim", "Other Interest", "26.5 MB"),
        CuratedZim("Sports Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/sports.stackexchange.com_en_all_2026-10.zim", "Other Interest", "41.8 MB"),
        CuratedZim("Explain XKCD [maxi]", "https://lb.download.kiwix.org/zim/other/explainxkcd_en_all_maxi_2026-10.zim", "Other Interest", "138.1 MB"),
        CuratedZim("xkcd", "https://lb.download.kiwix.org/zim/zimit/xkcd.com_en_all_2026-11.zim", "Other Interest", "433.6 MB"),
        CuratedZim("Internet Sacred Text Archive", "https://lb.download.kiwix.org/zim/zimit/sacredtexts.com_en_all_2026-11.zim", "Other Interest", "1.2 MB"),
        CuratedZim("Mythology & Folklore Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/mythology.stackexchange.com_en_all_2026-10.zim", "Other Interest", "29.6 MB"),
        CuratedZim("Literature Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/literature.stackexchange.com_en_all_2026-10.zim", "Other Interest", "70.7 MB"),
        CuratedZim("Writing Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/writing.stackexchange.com_en_all_2026-10.zim", "Other Interest", "97.9 MB"),
        CuratedZim("Ebooks Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/ebooks.stackexchange.com_en_all_2026-10.zim", "Other Interest", "13.8 MB"),
        CuratedZim("History Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/history.stackexchange.com_en_all_2026-10.zim", "Other Interest", "309.0 MB"),
        CuratedZim("Bricks Q&A", "https://lb.download.kiwix.org/zim/stack_exchange/bricks.stackexchange.com_en_all_2026-10.zim", "Other Interest", "147.9 MB"),
    )

    private val folderByCategory = mapOf(
        "Engineering & Technology" to "04_Engineering_Technology",
        "Food & Cooking" to "03_Food_Cooking",
        "General Reference" to "08_General_Reference",
        "Medical & Health" to "02_Medical_Health",
        "Nature, Outdoor & Geophagy" to "06_Nature_Outdoor_Geography",
        "Other Interest" to "09_Other_Interests",
        "Preparedness & Survival" to "01_Preparedness_Survival",
        "Science and Education" to "05_Science_Education",
        "Security and Privacy" to "07_Security_Privacy",
    )

    /** Drawn in its own window under the Wikipedia tiers, not in a category list. */
    const val SURVIVOR_LIBRARY_TITLE = "Survivor Library"

    fun booksIn(category: String): List<CuratedZim> =
        zimEntries.filter { it.category == category }

    /** Category list. [SURVIVOR_LIBRARY_TITLE] is omitted because it has its own window. */
    fun listedIn(category: String): List<CuratedZim> =
        booksIn(category).filter { it.title != SURVIVOR_LIBRARY_TITLE }

    val categories: List<String> = zimEntries.map { it.category }.distinct()

    /** Sheet category to the library folder My Library already uses. */
    fun folderId(category: String): String =
        folderByCategory[category] ?: LibraryPaths.OTHER_INTERESTS

    fun folders(): List<String> = zimEntries.map { it.folder }.distinct()

    fun indexUrl(folder: String): String = "https://download.kiwix.org/zim/$folder/"

    private val zimHref = Regex("""href="([^"?]+\.zim)"""", RegexOption.IGNORE_CASE)

    /** Newest `.zim` filename in a folder-index [indexHtml] matching [prefix]. */
    fun newestInIndex(prefix: String, indexHtml: String): String? {
        val names = zimHref.findAll(indexHtml)
            .map { it.groupValues[1].substringAfterLast('/') }
            .filter { it.startsWith(prefix, ignoreCase = true) }
            .toList()
        return names.maxWithOrNull(
            compareBy<String> { WikipediaTiers.dateOfFileName(it).orEmpty() }.thenBy { it },
        )
    }

    fun newestUrlFor(entry: CuratedZim, indexHtml: String?): String {
        val newest = indexHtml?.let { newestInIndex(entry.prefix, it) }
        return if (newest != null) {
            "https://download.kiwix.org/zim/${entry.folder}/$newest"
        } else {
            entry.url
        }
    }

    /**
     * Drops entries whose card is already installed. A finished download must
     * leave the selection, or the next tap transfers that file again.
     */
    fun withoutInstalled(selection: Collection<CuratedZim>, cards: List<CuratedCard>): List<CuratedZim> {
        val installed = cards.asSequence()
            .filter { it.state == WikipediaTierState.ALREADY_INSTALLED }
            .map { it.entry }
            .toSet()
        return selection.filter { it !in installed }
    }

    /** Newest locally installed file for [prefix] among [fileNames], or null. */
    fun installedFor(prefix: String, fileNames: Collection<String>): String? {
        val matches = fileNames
            .map { it.substringAfterLast('/') }
            .filter { it.startsWith(prefix, ignoreCase = true) }
        return matches.maxWithOrNull(
            compareBy<String> { WikipediaTiers.dateOfFileName(it).orEmpty() }.thenBy { it },
        )
    }

    /** True when an installed file for [prefix] is older than [resolvedFileName]. */
    fun isUpdateAvailable(prefix: String, fileNames: Collection<String>, resolvedFileName: String): Boolean {
        val installed = installedFor(prefix, fileNames) ?: return false
        if (installed == resolvedFileName) return false
        val installedDate = WikipediaTiers.dateOfFileName(installed).orEmpty()
        val resolvedDate = WikipediaTiers.dateOfFileName(resolvedFileName).orEmpty()
        return resolvedDate > installedDate
    }

    /**
     * Evaluates one curated card. Mirrors the Wikipedia-tier rules: peak
     * space (new archive downloads while any old edition is still present)
     * must fit under the 5% reserve; a newer resolved edition of an installed
     * pattern is an update.
     */
    fun evaluate(
        entry: CuratedZim,
        resolved: ResolvedCurated?,
        installedFileNames: Collection<String>,
        capacity: VolumeCapacity?,
        partialBytesForFile: (String) -> Long,
        downloadStateForFile: (String) -> WikipediaTierState?,
    ): CuratedCard {
        if (resolved == null) {
            // A file downloaded in the past is already on disk: show it as
            // installed even before the catalog curation resolves this entry.
            val installed = installedFor(entry.prefix, installedFileNames)
            if (installed != null) {
                return CuratedCard(entry, null, WikipediaTierState.ALREADY_INSTALLED, 0L, "Installed.")
            }
            return CuratedCard(entry, null, WikipediaTierState.NOT_IN_CATALOG, 0L, "Not available on the server right now.")
        }
        val downloadState = downloadStateForFile(resolved.resolvedFileName)
        if (downloadState == WikipediaTierState.DOWNLOADING || downloadState == WikipediaTierState.FAILED) {
            return CuratedCard(
                entry, resolved, downloadState,
                StorageCapacity.requiredNow(resolved.sizeBytes, partialBytesForFile(resolved.resolvedFileName)),
                if (downloadState == WikipediaTierState.DOWNLOADING) "Downloading." else "Last download failed — retry available.",
            )
        }
        val installed = installedFor(entry.prefix, installedFileNames)
        if (installed != null && installed == resolved.resolvedFileName) {
            return CuratedCard(entry, resolved, WikipediaTierState.ALREADY_INSTALLED, 0L, "Installed.")
        }
        val required = StorageCapacity.requiredNow(
            resolved.sizeBytes,
            partialBytesForFile(resolved.resolvedFileName),
        )
        if (resolved.sizeBytes <= 0L) {
            return CuratedCard(
                entry, resolved, WikipediaTierState.AVAILABLE, required,
                "Size verified before download.",
            )
        }
        val fits = capacity != null && capacity.canFit(required)
        if (!fits) {
            val reason = if (capacity?.belowReserve == true) {
                "Less than the mandatory 5% free-storage reserve is available."
            } else {
                "Needs the 5% free-storage reserve to stay intact."
            }
            return CuratedCard(entry, resolved, WikipediaTierState.INSUFFICIENT_STORAGE, required, reason)
        }
        val reason = when {
            installed == null -> "Not installed."
            isUpdateAvailable(entry.prefix, installedFileNames, resolved.resolvedFileName) -> "Update available."
            else -> "Replaces the installed edition."
        }
        val state = if (reason == "Update available.") {
            WikipediaTierState.UPDATE_AVAILABLE
        } else {
            WikipediaTierState.AVAILABLE
        }
        return CuratedCard(entry, resolved, state, required, reason)
    }
}
