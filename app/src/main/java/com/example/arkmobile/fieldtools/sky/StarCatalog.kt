package com.example.arkmobile.fieldtools.sky

/**
 * Compact naked-eye catalog. Right ascension is hours and declination is degrees,
 * J2000, rounded. Enough to recognize patterns. Not a navigation-grade ephemeris.
 */
data class Star(
    val id: String,
    val name: String,
    val raHours: Double,
    val decDeg: Double,
    val mag: Double,
    val constellation: String,
    val labeled: Boolean = true,
)

data class SkyLine(val a: String, val b: String)

object StarCatalog {
    val stars: List<Star> = listOf(
        Star("polaris", "Polaris", 2.530, 89.264, 2.0, "Ursa Minor"),
        Star("yildun", "", 17.537, 86.586, 4.4, "Ursa Minor", labeled = false),
        Star("epsUmi", "", 16.766, 82.037, 4.2, "Ursa Minor", labeled = false),
        Star("zetaUmi", "", 15.735, 77.794, 4.3, "Ursa Minor", labeled = false),
        Star("etaUmi", "", 16.292, 75.755, 4.9, "Ursa Minor", labeled = false),
        Star("kochab", "Kochab", 14.845, 74.155, 2.1, "Ursa Minor"),
        Star("pherkad", "Pherkad", 15.345, 71.834, 3.0, "Ursa Minor"),
        Star("alkaid", "Alkaid", 13.792, 49.313, 1.9, "Ursa Major"),
        Star("mizar", "Mizar", 13.399, 54.925, 2.3, "Ursa Major"),
        Star("alioth", "Alioth", 12.900, 55.960, 1.8, "Ursa Major"),
        Star("megrez", "Megrez", 12.257, 57.033, 3.3, "Ursa Major"),
        Star("phecda", "Phecda", 11.897, 53.695, 2.4, "Ursa Major"),
        Star("merak", "Merak", 11.031, 56.382, 2.4, "Ursa Major"),
        Star("dubhe", "Dubhe", 11.062, 61.751, 1.8, "Ursa Major"),
        Star("segin", "Segin", 1.906, 63.670, 3.4, "Cassiopeia"),
        Star("ruchbah", "Ruchbah", 1.430, 60.235, 2.7, "Cassiopeia"),
        Star("gammaCas", "Gamma Cas", 0.945, 60.717, 2.2, "Cassiopeia"),
        Star("schedar", "Schedar", 0.675, 56.537, 2.2, "Cassiopeia"),
        Star("caph", "Caph", 0.153, 59.150, 2.3, "Cassiopeia"),
        Star("betelgeuse", "Betelgeuse", 5.919, 7.407, 0.5, "Orion"),
        Star("bellatrix", "Bellatrix", 5.418, 6.350, 1.6, "Orion"),
        Star("mintaka", "Mintaka", 5.533, -0.299, 2.2, "Orion"),
        Star("alnilam", "Alnilam", 5.603, -1.202, 1.7, "Orion"),
        Star("alnitak", "Alnitak", 5.679, -1.943, 1.8, "Orion"),
        Star("saiph", "Saiph", 5.796, -9.670, 2.1, "Orion"),
        Star("rigel", "Rigel", 5.242, -8.202, 0.1, "Orion"),
        Star("sirius", "Sirius", 6.752, -16.716, -1.5, "Canis Major"),
        Star("procyon", "Procyon", 7.655, 5.225, 0.4, "Canis Minor"),
        Star("pollux", "Pollux", 7.755, 28.026, 1.1, "Gemini"),
        Star("castor", "Castor", 7.576, 31.888, 1.6, "Gemini"),
        Star("capella", "Capella", 5.278, 45.998, 0.1, "Auriga"),
        Star("aldebaran", "Aldebaran", 4.599, 16.509, 0.9, "Taurus"),
        Star("vega", "Vega", 18.616, 38.784, 0.0, "Lyra"),
        Star("deneb", "Deneb", 20.690, 45.280, 1.3, "Cygnus"),
        Star("altair", "Altair", 19.846, 8.868, 0.8, "Aquila"),
        Star("arcturus", "Arcturus", 14.261, 19.182, 0.0, "Bo\u00f6tes"),
        Star("spica", "Spica", 13.420, -11.161, 1.0, "Virgo"),
        Star("regulus", "Regulus", 10.139, 11.967, 1.4, "Leo"),
        Star("antares", "Antares", 16.490, -26.432, 1.1, "Scorpius"),
        Star("alpheratz", "Alpheratz", 0.140, 29.091, 2.1, "Andromeda"),
        Star("fomalhaut", "Fomalhaut", 22.961, -29.622, 1.2, "Piscis Austrinus"),
        Star("acrux", "Acrux", 12.443, -63.099, 0.8, "Crux"),
        Star("mimosa", "Mimosa", 12.795, -59.689, 1.3, "Crux"),
        Star("gacrux", "Gacrux", 12.519, -57.113, 1.6, "Crux"),
        Star("decrux", "", 12.252, -58.749, 2.8, "Crux", labeled = false),
        Star("alphaCen", "Alpha Centauri", 14.660, -60.834, -0.3, "Centaurus"),
        Star("hadar", "Hadar", 14.064, -60.373, 0.6, "Centaurus"),
        Star("canopus", "Canopus", 6.400, -52.696, -0.7, "Carina"),
        Star("achernar", "Achernar", 1.628, -57.237, 0.5, "Eridanus"),
    )

    val lines: List<SkyLine> = listOf(
        SkyLine("polaris", "yildun"), SkyLine("yildun", "epsUmi"), SkyLine("epsUmi", "zetaUmi"),
        SkyLine("zetaUmi", "kochab"), SkyLine("kochab", "pherkad"), SkyLine("pherkad", "etaUmi"),
        SkyLine("etaUmi", "zetaUmi"),
        SkyLine("alkaid", "mizar"), SkyLine("mizar", "alioth"), SkyLine("alioth", "megrez"),
        SkyLine("megrez", "phecda"), SkyLine("phecda", "merak"), SkyLine("merak", "dubhe"),
        SkyLine("dubhe", "megrez"),
        SkyLine("segin", "ruchbah"), SkyLine("ruchbah", "gammaCas"), SkyLine("gammaCas", "schedar"),
        SkyLine("schedar", "caph"),
        SkyLine("betelgeuse", "bellatrix"), SkyLine("bellatrix", "mintaka"), SkyLine("mintaka", "alnilam"),
        SkyLine("alnilam", "alnitak"), SkyLine("alnitak", "betelgeuse"), SkyLine("betelgeuse", "saiph"),
        SkyLine("saiph", "rigel"), SkyLine("rigel", "mintaka"),
        SkyLine("vega", "deneb"), SkyLine("deneb", "altair"), SkyLine("altair", "vega"),
        SkyLine("acrux", "gacrux"), SkyLine("mimosa", "decrux"), SkyLine("gacrux", "decrux"),
        SkyLine("decrux", "mimosa"),
    )

    val byId: Map<String, Star> = stars.associateBy { it.id }

    data class Guide(val title: String, val body: String)

    val guides: List<Guide> = listOf(
        Guide(
            "SURVIVAL SKY NAVIGATION: Overview & Limitations",
            "The sky is a reliable natural compass when used correctly, but astronomical navigation has strict limitations. Weather, haze, moonlight, your exact latitude, and incorrect time all affect observations. Star positions are approximations and do not substitute for a calibrated magnetic compass or GPS when precision is required.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Finding North with Polaris",
            "In the Northern Hemisphere, Polaris (the North Star) stays within approximately one degree of true celestial north. Its altitude above the horizon equals your approximate latitude. Polaris is not visible south of the equator.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Finding Polaris via Big Dipper",
            "Locate the Big Dipper in Ursa Major. The two outer pointer stars of the bowl (Merak and Dubhe) form a line that points directly to Polaris at roughly 5 times the distance between those two stars.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Finding Polaris via Cassiopeia",
            "Cassiopeia forms a distinctive W or M shape on the opposite side of Polaris from the Big Dipper. When the Big Dipper is low on the horizon, Cassiopeia is high overhead, serving as a reliable backup pointer to Polaris.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Estimating South with Southern Cross",
            "In the Southern Hemisphere, there is no bright pole star. Use the Southern Cross (Crux). Extend a line lengthwise through Gacrux and Acrux about 4.5 times its length, and drop down to intersect with pointer stars Alpha Centauri and Hadar to estimate true south.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Stellar Motion & Time",
            "Stars appear to rotate counter-clockwise around Polaris in the North and clockwise around the South celestial pole due to Earth's rotation (15 degrees per hour). You can estimate elapsed time at night by tracking major constellation positions.",
        ),
        Guide(
            "SURVIVAL SKY NAVIGATION: Using the Moon & Directions",
            "The Moon rises in the east and sets in the west. In the Northern Hemisphere, a waxing crescent moon has its illuminated side facing west/right towards the sun, while a waning crescent faces east/left. Cardinal directions can be estimated from the horizon.",
        ),
        Guide(
            "What this can and cannot do",
            "The chart is a finding aid. Clouds, haze, moonlight, your latitude, the date, and the time all change what you can see. Star places here are rounded and do not include proper motion or refraction. Do not treat a phone compass or this chart as a guaranteed position fix.",
        ),
        Guide(
            "Polaris and latitude",
            "In the northern hemisphere, Polaris stays within about a degree of true north. Its height above the horizon is roughly your latitude: near 40\u00b0 above the horizon at 40\u00b0 N, low in the sky in the tropics, and overhead near the north pole. Measuring that angle by eye is only a rough check. Polaris is not useful south of the equator.",
        ),
        Guide(
            "Finding the north star",
            "Find the Big Dipper. The two stars at the outer edge of the bowl are Merak and Dubhe. A line from Merak through Dubhe points to Polaris, about five times the gap between those two stars. Polaris is the end of the Little Dipper's handle. The Little Dipper is faint. Cassiopeia's W sits on the opposite side of Polaris from the Big Dipper, so when the Dipper is low, Cassiopeia is high.",
        ),
    )
}
