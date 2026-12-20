package com.example.arkmobile.library

/**
 * Project Gutenberg EPUB books shown in Download Center.
 * Categories, titles, download URLs, and file sizes come from the workbook.
 * sizeLabel is the sheet's display size. Downloads do not treat it as an exact byte count.
 */
data class GutenbergBook(
    val category: String,
    val title: String,
    val url: String,
    val sizeLabel: String,
) {
    val ebookId: String
        get() = GutenbergEpubCatalog.ebookId(url)

    /** Library file name. The ebook id keeps two similar titles apart. */
    val fileName: String
        get() {
            val named = LibraryPaths.sanitizeFileName("$title ($ebookId).epub")
            return if (named.endsWith(".epub", ignoreCase = true)) named else "$ebookId.epub"
        }
}

object GutenbergEpubCatalog {

    private val ID = Regex("""/ebooks/(\d+)\.epub""")

    /**
     * Sheet labels that differ in spelling still land in the library folders
     * My Library already uses.
     */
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

    fun ebookId(url: String): String = ID.find(url)?.groupValues?.get(1).orEmpty()

    fun folderId(category: String): String =
        folderByCategory[category] ?: LibraryPaths.OTHER_INTERESTS

    fun booksIn(category: String): List<GutenbergBook> =
        books.filter { it.category == category }

    val books: List<GutenbergBook> = listOf(
        GutenbergBook("Engineering & Technology", "Concrete Construction: Methods and Costs", "https://www.gutenberg.org/ebooks/24855.epub3.images", "17.2 MB"),
        GutenbergBook("Engineering & Technology", "The Mechanical Properties of Wood", "https://www.gutenberg.org/ebooks/12299.epub3.images", "2.5 MB"),
        GutenbergBook("Engineering & Technology", "Measuring Tools", "https://www.gutenberg.org/ebooks/43375.epub3.images", "5.0 MB"),
        GutenbergBook("Engineering & Technology", "Practical Mechanics for Boys", "https://www.gutenberg.org/ebooks/22298.epub3.images", "1.4 MB"),
        GutenbergBook("Engineering & Technology", "How it Works", "https://www.gutenberg.org/ebooks/28553.epub3.images", "7.5 MB"),
        GutenbergBook("Engineering & Technology", "Cyclopedia of Telephony and Telegraphy, Vol. 1", "https://www.gutenberg.org/ebooks/15617.epub3.images", "17.8 MB"),
        GutenbergBook("Engineering & Technology", "Cyclopedia of Telephony and Telegraphy, Vol. 2", "https://www.gutenberg.org/ebooks/33437.epub3.images", "13.4 MB"),
        GutenbergBook("Engineering & Technology", "Electricity for Boys", "https://www.gutenberg.org/ebooks/22766.epub3.images", "1.5 MB"),
        GutenbergBook("Engineering & Technology", "How Two Boys Made Their Own Electrical Apparatus", "https://www.gutenberg.org/ebooks/28335.epub3.images", "5.0 MB"),
        GutenbergBook("Engineering & Technology", "Mechanical Drawing Self-Taught", "https://www.gutenberg.org/ebooks/23319.epub3.images", "3.5 MB"),
        GutenbergBook("Engineering & Technology", "The Radio Amateur's Hand Book", "https://www.gutenberg.org/ebooks/6934.epub3.images", "13.4 MB"),
        GutenbergBook("Engineering & Technology", "Oxy-Acetylene Welding and Cutting", "https://www.gutenberg.org/ebooks/7969.epub3.images", "5.0 MB"),
        GutenbergBook("Engineering & Technology", "Steam Turbines", "https://www.gutenberg.org/ebooks/27687.epub3.images", "9.6 MB"),
        GutenbergBook("Engineering & Technology", "Cottage Building in Cob, Pisé, Chalk and Clay", "https://www.gutenberg.org/ebooks/32048.epub3.images", "4.6 MB"),
        GutenbergBook("Engineering & Technology", "Handwork in Wood", "https://www.gutenberg.org/ebooks/20846.epub3.images", "6.7 MB"),
        GutenbergBook("Engineering & Technology", "Woodwork Joints", "https://www.gutenberg.org/ebooks/21531.epub3.images", "2.9 MB"),
        GutenbergBook("Engineering & Technology", "Carpentry for Boys", "https://www.gutenberg.org/ebooks/20763.epub3.images", "3.3 MB"),
        GutenbergBook("Engineering & Technology", "Mission Furniture: How to Make It, Part 1", "https://www.gutenberg.org/ebooks/23770.epub3.images", "3.1 MB"),
        GutenbergBook("Engineering & Technology", "Mission Furniture: How to Make It, Part 2", "https://www.gutenberg.org/ebooks/23991.epub3.images", "2.3 MB"),
        GutenbergBook("Engineering & Technology", "Seasoning of Wood", "https://www.gutenberg.org/ebooks/26598.epub3.images", "4.1 MB"),
        GutenbergBook("Engineering & Technology", "Fire Prevention and Fire Extinction", "https://www.gutenberg.org/ebooks/26440.epub3.images", "550 kB"),
        GutenbergBook("Engineering & Technology", "The Handbook of Soap Manufacture", "https://www.gutenberg.org/ebooks/21724.epub3.images", "1.2 MB"),
        GutenbergBook("Engineering & Technology", "Soap-Making Manual", "https://www.gutenberg.org/ebooks/34114.epub3.images", "1.5 MB"),
        GutenbergBook("Engineering & Technology", "Laboratory Manual of Glass-Blowing", "https://www.gutenberg.org/ebooks/30066.epub3.images", "350 kB"),
        GutenbergBook("Engineering & Technology", "A Handbook of Laboratory Glass-Blowing", "https://www.gutenberg.org/ebooks/32962.epub3.images", "1.0 MB"),
        GutenbergBook("Engineering & Technology", "French Polishing and Enamelling", "https://www.gutenberg.org/ebooks/17935.epub3.images", "118 kB"),
        GutenbergBook("Engineering & Technology", "Glue, Gelatine, Animal Charcoal, Cements, Pastes and Mucilages", "https://www.gutenberg.org/ebooks/53363.epub3.images", "1.9 MB"),
        GutenbergBook("Engineering & Technology", "An Analysis of the Lever Escapement", "https://www.gutenberg.org/ebooks/21978.epub3.images", "479 kB"),
        GutenbergBook("Engineering & Technology", "Traveling Engineers' Association: Locomotive Engine Service", "https://www.gutenberg.org/ebooks/17783.epub3.images", "3.3 MB"),
        GutenbergBook("Food & Cooking", "Cookery and Dining in Imperial Rome", "https://www.gutenberg.org/ebooks/29728.epub3.images", "2.2 MB"),
        GutenbergBook("Food & Cooking", "The Cook's Oracle; and Housekeeper's Manual", "https://www.gutenberg.org/ebooks/28681.epub3.images", "2.2 MB"),
        GutenbergBook("Food & Cooking", "Science in the Kitchen", "https://www.gutenberg.org/ebooks/12238.epub3.images", "2.9 MB"),
        GutenbergBook("Food & Cooking", "The Whitehouse Cookbook (1887)", "https://www.gutenberg.org/ebooks/13923.epub3.images", "2.0 MB"),
        GutenbergBook("Food & Cooking", "The Skilful Cook", "https://www.gutenberg.org/ebooks/29007.epub3.images", "238 kB"),
        GutenbergBook("Food & Cooking", "Directions for Cookery, in its Various Branches", "https://www.gutenberg.org/ebooks/9624.epub3.images", "726 kB"),
        GutenbergBook("Food & Cooking", "The Complete Book of Cheese", "https://www.gutenberg.org/ebooks/14293.epub3.images", "551 kB"),
        GutenbergBook("Food & Cooking", "The Virginia Housewife; Or, Methodical Cook", "https://www.gutenberg.org/ebooks/12519.epub3.images", "200 kB"),
        GutenbergBook("Food & Cooking", "The International Jewish Cook Book", "https://www.gutenberg.org/ebooks/12350.epub3.images", "429 kB"),
        GutenbergBook("Food & Cooking", "Chocolate and Cocoa Recipes and Home Made Candy Recipes", "https://www.gutenberg.org/ebooks/13177.epub3.images", "1.8 MB"),
        GutenbergBook("Food & Cooking", "The Century Cook Book", "https://www.gutenberg.org/ebooks/34822.epub3.images", "21.0 MB"),
        GutenbergBook("Food & Cooking", "Woman's Institute Library of Cookery, Vol. 5 (Canning, Drying, Preserving, Pickling)", "https://www.gutenberg.org/ebooks/9939.epub3.images", "2.8 MB"),
        GutenbergBook("Food & Cooking", "Cassell's Vegetarian Cookery", "https://www.gutenberg.org/ebooks/14594.epub3.images", "318 kB"),
        GutenbergBook("Food & Cooking", "The Italian Cook Book", "https://www.gutenberg.org/ebooks/24407.epub3.images", "147 kB"),
        GutenbergBook("Food & Cooking", "Mrs. Wilson's Cook Book", "https://www.gutenberg.org/ebooks/17438.epub3.images", "437 kB"),
        GutenbergBook("Food & Cooking", "School and Home Cooking", "https://www.gutenberg.org/ebooks/6912.epub3.images", "387 kB"),
        GutenbergBook("Food & Cooking", "Dr. Allinson's Cookery Book", "https://www.gutenberg.org/ebooks/13887.epub3.images", "770 kB"),
        GutenbergBook("Food & Cooking", "A Course of Lectures on the Principles of Domestic Economy and Cookery", "https://www.gutenberg.org/ebooks/35567.epub3.images", "200 kB"),
        GutenbergBook("Food & Cooking", "Human Foods and Their Nutritive Value", "https://www.gutenberg.org/ebooks/20871.epub3.images", "2.6 MB"),
        GutenbergBook("Food & Cooking", "The Chemistry of Food and Nutrition", "https://www.gutenberg.org/ebooks/15237.epub3.images", "607 kB"),
        GutenbergBook("Food & Cooking", "Acetaria: A Discourse of Sallets", "https://www.gutenberg.org/ebooks/15517.epub3.images", "593 kB"),
        GutenbergBook("Food & Cooking", "The Accomplisht Cook", "https://www.gutenberg.org/ebooks/22790.epub3.images", "584 kB"),
        GutenbergBook("Food & Cooking", "The Art of Living in Australia", "https://www.gutenberg.org/ebooks/4219.epub3.images", "343 kB"),
        GutenbergBook("Food & Cooking", "The Perdue Chicken Cookbook", "https://www.gutenberg.org/ebooks/1979.epub3.images", "243 kB"),
        GutenbergBook("General Reference", "The Nuttall Encyclopædia", "https://www.gutenberg.org/ebooks/12342.epub3.images", "2.4 MB"),
        GutenbergBook("General Reference", "The Project Gutenberg Encyclopedia, Vol. 1 of 28", "https://www.gutenberg.org/ebooks/200.epub3.images", "3.2 MB"),
        GutenbergBook("General Reference", "Barkham Burroughs' Encyclopaedia of Astounding Facts and Useful Information", "https://www.gutenberg.org/ebooks/14091.epub3.images", "1.9 MB"),
        GutenbergBook("General Reference", "Robert's Rules of Order", "https://www.gutenberg.org/ebooks/9097.epub3.images", "151 kB"),
        GutenbergBook("General Reference", "Encyclopedia of Needlework", "https://www.gutenberg.org/ebooks/20776.epub3.images", "45.4 MB"),
        GutenbergBook("Medical & Health", "What to Do in Cases of Accidents and Emergencies", "https://www.gutenberg.org/ebooks/79304.epub3.images", "808 kB"),
        GutenbergBook("Medical & Health", "Backwoods Surgery & Medicine", "https://www.gutenberg.org/ebooks/48929.epub3.images", "172 kB"),
        GutenbergBook("Medical & Health", "Mother's Remedies", "https://www.gutenberg.org/ebooks/17439.epub3.images", "1.1 MB"),
        GutenbergBook("Medical & Health", "A Treatise on Adulterations of Food, and Culinary Poisons", "https://www.gutenberg.org/ebooks/19031.epub3.images", "437 kB"),
        GutenbergBook("Medical & Health", "Diet and Health; With Key to the Calories", "https://www.gutenberg.org/ebooks/15069.epub3.images", "233 kB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "The Mushroom, Edible and Otherwise", "https://www.gutenberg.org/ebooks/29086.epub3.images", "53.1 MB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Among the Mushrooms: A Guide For Beginners", "https://www.gutenberg.org/ebooks/18452.epub3.images", "484 kB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Studies of Trees", "https://www.gutenberg.org/ebooks/16116.epub3.images", "7.9 MB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Culinary Herbs: Their Cultivation Harvesting Curing and Uses", "https://www.gutenberg.org/ebooks/21414.epub3.images", "933 kB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Amateur Gardencraft", "https://www.gutenberg.org/ebooks/25278.epub3.images", "1.6 MB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Gardening Indoors and Under Glass", "https://www.gutenberg.org/ebooks/22484.epub3.images", "190 kB"),
        GutenbergBook("Nature, Outdoor & Geophagy", "Camp and Trail", "https://www.gutenberg.org/ebooks/32950.epub3.images", "429 kB"),
        GutenbergBook("Preparedness & Survival", "Woodcraft and Camping", "https://www.gutenberg.org/ebooks/34607.epub3.images", "646 kB"),
        GutenbergBook("Preparedness & Survival", "Woodcraft (Nessmuk)", "https://www.gutenberg.org/ebooks/24579.epub3.images", "162 kB"),
        GutenbergBook("Preparedness & Survival", "The Book of Camp-Lore and Woodcraft", "https://www.gutenberg.org/ebooks/44215.epub3.images", "5.9 MB"),
        GutenbergBook("Preparedness & Survival", "Camp Life in the Woods and the Tricks of Trapping and Trap Making", "https://www.gutenberg.org/ebooks/17093.epub3.images", "7.1 MB"),
        GutenbergBook("Preparedness & Survival", "Woodcraft (Kreps)", "https://www.gutenberg.org/ebooks/34773.epub3.images", "1.5 MB"),
        GutenbergBook("Preparedness & Survival", "Boy Scouts Handbook", "https://www.gutenberg.org/ebooks/29558.epub3.images", "8.0 MB"),
        GutenbergBook("Preparedness & Survival", "Scouting For Girls, Official Handbook of the Girl Scouts", "https://www.gutenberg.org/ebooks/28490.epub3.images", "7.3 MB"),
        GutenbergBook("Preparedness & Survival", "Deadfalls and Snares", "https://www.gutenberg.org/ebooks/34110.epub3.images", "3.2 MB"),
        GutenbergBook("Preparedness & Survival", "Science of Trapping", "https://www.gutenberg.org/ebooks/34098.epub3.images", "2.3 MB"),
        GutenbergBook("Preparedness & Survival", "Fifty Years a Hunter and Trapper", "https://www.gutenberg.org/ebooks/34063.epub3.images", "1.4 MB"),
        GutenbergBook("Preparedness & Survival", "Manual of Gardening", "https://www.gutenberg.org/ebooks/9550.epub3.images", "9.0 MB"),
        GutenbergBook("Preparedness & Survival", "Home Vegetable Gardening", "https://www.gutenberg.org/ebooks/7123.epub3.images", "210 kB"),
        GutenbergBook("Preparedness & Survival", "Gardening without irrigation", "https://www.gutenberg.org/ebooks/4512.epub3.images", "153 kB"),
        GutenbergBook("Preparedness & Survival", "The Field and Garden Vegetables of America", "https://www.gutenberg.org/ebooks/21682.epub3.images", "1.1 MB"),
        GutenbergBook("Preparedness & Survival", "The Culture of Vegetables and Flowers From Seeds and Roots", "https://www.gutenberg.org/ebooks/16232.epub3.images", "5.1 MB"),
        GutenbergBook("Preparedness & Survival", "Agriculture for Beginners", "https://www.gutenberg.org/ebooks/20772.epub3.images", "5.1 MB"),
        GutenbergBook("Preparedness & Survival", "Crops and Methods for Soil Improvement", "https://www.gutenberg.org/ebooks/23682.epub3.images", "1.2 MB"),
        GutenbergBook("Preparedness & Survival", "The English Husbandman", "https://www.gutenberg.org/ebooks/22973.epub3.images", "1.6 MB"),
        GutenbergBook("Preparedness & Survival", "Farm Drainage", "https://www.gutenberg.org/ebooks/23435.epub3.images", "2.0 MB"),
        GutenbergBook("Preparedness & Survival", "Draining for Profit, and Draining for Health", "https://www.gutenberg.org/ebooks/19465.epub3.images", "2.8 MB"),
        GutenbergBook("Preparedness & Survival", "Methods of Destroying Rats", "https://www.gutenberg.org/ebooks/34437.epub3.images", "189 kB"),
        GutenbergBook("Other Interest", "Handbook of Wool Knitting and Crochet", "https://www.gutenberg.org/ebooks/26113.epub3.images", "1.6 MB"),
        GutenbergBook("Other Interest", "How to Make Rugs", "https://www.gutenberg.org/ebooks/28109.epub3.images", "1.5 MB"),
        GutenbergBook("Other Interest", "Quilts: Their Story and How to Make Them", "https://www.gutenberg.org/ebooks/24682.epub3.images", "17.4 MB"),
        GutenbergBook("Other Interest", "Embroidery and Tapestry Weaving", "https://www.gutenberg.org/ebooks/20386.epub3.images", "15.9 MB"),
        GutenbergBook("Other Interest", "Hand-loom Weaving", "https://www.gutenberg.org/ebooks/31630.epub3.images", "3.9 MB"),
        GutenbergBook("Other Interest", "The Ladies' Work-Table Book", "https://www.gutenberg.org/ebooks/29382.epub3.images", "3.9 MB"),
        GutenbergBook("Engineering & Technology", "Wood-Carving: Design and Workmanship", "https://www.gutenberg.org/ebooks/22107.epub3.images", "4.3 MB"),
        GutenbergBook("Other Interest", "The Story of Leather", "https://www.gutenberg.org/ebooks/25823.epub3.images", "917 kB"),
        GutenbergBook("Other Interest", "The Story of Wool", "https://www.gutenberg.org/ebooks/24858.epub3.images", "750 kB"),
        GutenbergBook("Other Interest", "The Story of Silk", "https://www.gutenberg.org/ebooks/25025.epub3.images", "561 kB"),
        GutenbergBook("Other Interest", "Home Taxidermy for Pleasure and Profit", "https://www.gutenberg.org/ebooks/23259.epub3.images", "2.7 MB"),
        GutenbergBook("Other Interest", "Practical Taxidermy", "https://www.gutenberg.org/ebooks/26014.epub3.images", "4.7 MB"),
        GutenbergBook("Other Interest", "Taxidermy", "https://www.gutenberg.org/ebooks/29691.epub3.images", "1.0 MB"),
        GutenbergBook("Other Interest", "Handbook on Japanning", "https://www.gutenberg.org/ebooks/15622.epub3.images", "668 kB"),
        GutenbergBook("Other Interest", "Mink Trapping", "https://www.gutenberg.org/ebooks/34093.epub3.images", "1.6 MB"),
        GutenbergBook("Other Interest", "Fur Farming", "https://www.gutenberg.org/ebooks/33830.epub3.images", "2.1 MB"),
        GutenbergBook("Science and Education", "Prehistoric Textile Fabrics of the United States", "https://www.gutenberg.org/ebooks/17370.epub3.images", "3.8 MB"),
        GutenbergBook("Science and Education", "The Preparation of Plantation Rubber", "https://www.gutenberg.org/ebooks/35510.epub3.images", "4.0 MB"),
        GutenbergBook("Science and Education", "Hemp Hurds as Paper-Making Material", "https://www.gutenberg.org/ebooks/17855.epub3.images", "1.0 MB"),
        GutenbergBook("Security and Privacy", "Protection from Fire and Thieves", "https://www.gutenberg.org/ebooks/49704.epub3.images", "6.8 MB"),
        GutenbergBook("Security and Privacy", "Rudimentary Treatise on the Construction of Locks", "https://www.gutenberg.org/ebooks/63128.epub3.images", "4.6 MB"),
        GutenbergBook("Security and Privacy", "On the Development and Distribution of Primitive Locks and Keys", "https://www.gutenberg.org/ebooks/44022.epub3.images", "706 kB"),
    )

    val categories: List<String> = books.map { it.category }.distinct()

    private val fileNamesLower: Set<String> = books.map { it.fileName.lowercase() }.toSet()
    private val ebookIds: Set<String> = books.map { it.ebookId }.filter { it.isNotEmpty() }.toSet()
    private val fileId = Regex("""\((\d+)\)\.epub""", RegexOption.IGNORE_CASE)

    /**
     * True when [value] is a catalog EPUB path, file name, or citation label
     * such as `Title (id).epub · p. 4`.
     */
    fun isLibraryFile(value: String?): Boolean {
        if (value.isNullOrBlank()) return false
        val base = value.trim().substringAfterLast('/').substringAfterLast('\\')
        val head = base.substringBefore(" · ").trim()
        if (head.lowercase() in fileNamesLower) return true
        val lower = base.lowercase()
        if (fileNamesLower.any { lower.endsWith(it) }) return true
        val id = fileId.find(base)?.groupValues?.get(1) ?: return false
        return id in ebookIds
    }

    fun textMentionsLibraryFile(text: String): Boolean {
        if (text.isEmpty()) return false
        val lower = text.lowercase()
        if (fileNamesLower.any { lower.contains(it) }) return true
        return fileId.findAll(text).any { it.groupValues[1] in ebookIds }
    }

    /**
     * Puts [caution] on its own line at the end when the answer or its
     * citations name a Gutenberg EPUB. A second call leaves that line once.
     */
    fun answerWithOldPublicationCaution(
        text: String,
        references: Iterable<String?>,
        caution: String,
    ): String {
        val referenced = references.any { isLibraryFile(it) } || textMentionsLibraryFile(text)
        if (!referenced) return text
        if (text.lineSequence().any { it.trim() == caution }) return text
        return text.trimEnd() + "\n\n" + caution
    }
}
