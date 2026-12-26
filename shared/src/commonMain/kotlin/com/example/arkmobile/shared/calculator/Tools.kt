package com.example.arkmobile.shared.calculator

import kotlin.math.*

// ---------- Form tool framework ----------
data class Field(val key: String, val label: String, val default: String = "",
                 val optional: Boolean = false, val options: List<String> = emptyList())
data class Output(val label: String, val value: String)
class InputError(msg: String) : Exception(msg)

class Inputs(private val values: Map<String, Double?>, private val labels: Map<String, String>) {
    operator fun get(key: String): Double = values[key] ?: throw InputError("Enter ${labels[key] ?: key}")
    fun opt(key: String): Double? = values[key]
    fun pos(key: String): Double = get(key).also { if (it <= 0) throw InputError("${labels[key]} must be more than 0") }
    fun choice(key: String): Int = values[key]?.toInt() ?: 0
}

class FormTool(val id: String, val title: String, val fields: List<Field>, val note: String? = null,
               val compute: (Inputs) -> List<Output>)

class ToolGroup(val title: String, val converters: List<UnitCategory> = emptyList(), val tools: List<FormTool> = emptyList())

private fun num(key: String, label: String, default: String = "") = Field(key, label, default)
private fun opt(key: String, label: String) = Field(key, label, optional = true)
private fun pick(key: String, label: String, options: List<String>, default: String = "0") =
    Field(key, label, default, options = options)

fun fmt(x: Double, dp: Int = 2): String {
    if (x.isNaN() || x.isInfinite()) return "—"
    val neg = x < 0
    val scale = 10.0.pow(dp)
    val v = kotlin.math.round(kotlin.math.abs(x) * scale).toLong()
    val head = v / scale.toLong()
    val frac = (v % scale.toLong()).toString().padStart(dp, '0').trimEnd('0')
    val body = if (frac.isEmpty()) head.toString() else "$head.$frac"
    return if (neg && v != 0L) "-$body" else body
}

private fun hm(hours: Double): String {
    if (hours.isNaN() || hours.isInfinite() || hours < 0) return "—"
    val totalMin = (hours * 60).roundToLong()
    val d = totalMin / 1440; val h = (totalMin % 1440) / 60; val m = totalMin % 60
    return buildString { if (d > 0) append("${d}d "); append("${h}h ${m}m") }
}

/** Nearest 1/8 for kitchen measures, e.g. "1 1/4". */
private fun kitchen(x: Double): String {
    val n = (x * 8).roundToLong()
    return if (n == 0L) "under 1/8" else Fractions.format(n / 8.0) ?: fmt(x)
}

private const val GAL_L = 3.785411784
private const val IN3_PER_GAL = 231.0

// ---------- Electrical ----------
private val awgLabels = listOf("18", "16", "14", "12", "10", "8", "6", "4", "2", "1", "1/0", "2/0", "3/0", "4/0")
private val awgN = listOf(18, 16, 14, 12, 10, 8, 6, 4, 2, 1, 0, -1, -2, -3)

private val electrical = ToolGroup("Electrical", tools = listOf(
    FormTool("ohm", "Ohm's law & watts",
        listOf(opt("v", "Voltage (V)"), opt("i", "Current (A)"), opt("r", "Resistance (Ω)"), opt("p", "Power (W)")),
        note = "Enter any two values; the other two are calculated.") { x ->
        val v0 = x.opt("v"); val i0 = x.opt("i"); val r0 = x.opt("r"); val p0 = x.opt("p")
        val (v, i) = when {
            v0 != null && i0 != null -> v0 to i0
            v0 != null && r0 != null -> v0 to v0 / r0
            v0 != null && p0 != null -> v0 to p0 / v0
            i0 != null && r0 != null -> i0 * r0 to i0
            i0 != null && p0 != null -> p0 / i0 to i0
            r0 != null && p0 != null -> sqrt(p0 * r0) to sqrt(p0 / r0)
            else -> throw InputError("Enter any two values")
        }
        if (!v.isFinite() || !i.isFinite() || v <= 0 || i <= 0)
            throw InputError("Values must be greater than 0")
        listOf(Output("Voltage", "${fmt(v, 3)} V"), Output("Current", "${fmt(i, 3)} A"),
            Output("Resistance", "${fmt(v / i, 3)} Ω"), Output("Power", "${fmt(v * i, 3)} W"))
    },
    FormTool("battery", "Battery runtime",
        listOf(num("ah", "Battery capacity (Ah)"), num("v", "Battery voltage (V)", "12"), num("w", "Load (W)"),
            num("u", "Usable capacity (%)", "80"), num("eff", "Inverter efficiency (%)", "90")),
        note = "Usable: about 50% for lead-acid, 80–100% for lithium. Use 100% efficiency for DC loads.") { x ->
        val wh = x.pos("ah") * x.pos("v")
        val usable = wh * x.pos("u") / 100 * x.pos("eff") / 100
        listOf(Output("Total energy", "${fmt(wh, 0)} Wh"), Output("Usable energy", "${fmt(usable, 0)} Wh"),
            Output("Runtime", hm(usable / x.pos("w"))),
            Output("Battery current", "${fmt(x["w"] / (x["v"] * x["eff"] / 100), 1)} A"))
    },
    FormTool("vdrop", "Wire voltage drop",
        listOf(num("len", "One-way wire length (ft)"), num("i", "Current (A)"), num("v", "System voltage (V)", "12"),
            pick("awg", "Wire gauge", awgLabels.map { "$it AWG" }, "3"), pick("mat", "Conductor", listOf("Copper", "Aluminum"))),
        note = "Includes the return wire. Aim for 3% drop or less.") { x ->
        val n = awgN[x.choice("awg")]
        val dMm = 0.127 * 92.0.pow((36 - n) / 39.0)
        val areaMm2 = PI / 4 * dMm * dMm
        val rho = if (x.choice("mat") == 0) 1.724e-8 else 2.82e-8   // Ω·m at 20 °C
        val r = rho * (x.pos("len") * 0.3048 * 2) / (areaMm2 * 1e-6)
        val drop = x.pos("i") * r
        val v = x.pos("v")
        listOf(Output("Voltage drop", "${fmt(drop, 3)} V"), Output("Drop", "${fmt(drop / v * 100, 2)} %"),
            Output("Voltage at load", "${fmt(v - drop, 2)} V"), Output("Wire cross-section", "${fmt(areaMm2, 2)} mm²"))
    }
))

// ---------- Solar ----------
private val solar = ToolGroup("Solar", tools = listOf(
    FormTool("panel", "Panel output",
        listOf(num("w", "Panel rating (W)"), num("n", "Number of panels", "1"),
            num("sun", "Peak sun hours per day", "4"), num("eff", "System efficiency (%)", "75")),
        note = "Peak sun hours change with season and location (about 3–6 in most of the US).") { x ->
        val array = x.pos("w") * x.pos("n")
        val day = array * x.pos("sun") * x.pos("eff") / 100
        listOf(Output("Array size", "${fmt(array, 0)} W"), Output("Energy per day", "${fmt(day, 0)} Wh"),
            Output("Energy per 30 days", "${fmt(day * 30 / 1000, 1)} kWh"),
            Output("At 12 V", "${fmt(day / 12, 1)} Ah per day"))
    },
    FormTool("load", "Daily consumption",
        (1..4).flatMap { listOf(opt("w$it", "Device $it watts"), opt("h$it", "Device $it hours per day")) }) { x ->
        val wh = (1..4).sumOf { (x.opt("w$it") ?: 0.0) * (x.opt("h$it") ?: 0.0) }
        if (wh == 0.0) throw InputError("Enter watts and hours for at least one device")
        listOf(Output("Daily use", "${fmt(wh, 0)} Wh"), Output("Average load", "${fmt(wh / 24, 1)} W"),
            Output("From a 12 V battery", "${fmt(wh / 12, 1)} Ah per day"),
            Output("Monthly use", "${fmt(wh * 30 / 1000, 1)} kWh"))
    },
    FormTool("bank", "Battery bank size",
        listOf(num("wh", "Daily use (Wh)"), num("days", "Days of backup", "1"),
            num("v", "Battery voltage (V)", "12"), num("dod", "Usable depth of discharge (%)", "50")),
        note = "About 50% for lead-acid, 80–100% for lithium (LiFePO4).") { x ->
        val need = x.pos("wh") * x.pos("days") / (x.pos("dod") / 100)
        val ah = need / x.pos("v")
        listOf(Output("Capacity needed", "${fmt(need, 0)} Wh"), Output("At ${fmt(x["v"], 0)} V", "${fmt(ah, 0)} Ah"),
            Output("100 Ah batteries (in parallel)", "${ceil(ah / 100).toInt()}"))
    },
    FormTool("charge", "Charging time",
        listOf(num("ah", "Battery capacity (Ah)"), num("v", "Battery voltage (V)", "12"),
            num("from", "Charge now (%)", "20"), num("to", "Target charge (%)", "100"),
            num("w", "Charging power (W)"), num("eff", "Charge efficiency (%)", "85")),
        note = "For solar, use real output (often 70–80% of panel rating) and count only sun hours.") { x ->
        val wh = x.pos("ah") * x.pos("v") * (x["to"] - x["from"]) / 100
        if (wh <= 0) throw InputError("Target charge must be above current charge")
        listOf(Output("Energy to add", "${fmt(wh, 0)} Wh"),
            Output("Charging time", hm(wh / (x.pos("w") * x.pos("eff") / 100))),
            Output("Charge current", "${fmt(x["w"] / x["v"], 1)} A"))
    },
    FormTool("offgrid", "Off-grid runtime",
        listOf(num("bank", "Battery bank (Wh)"), num("dod", "Usable (%)", "80"),
            num("solar", "Solar energy per day (Wh)", "0"), num("load", "Daily use (Wh)")),
        note = "Get solar per day and daily use from the tools above.") { x ->
        val usable = x.pos("bank") * x.pos("dod") / 100
        val load = x.pos("load")
        val net = x["solar"] - load
        listOf(Output("Usable storage", "${fmt(usable, 0)} Wh"),
            Output("Net per day", "${if (net >= 0) "+" else ""}${fmt(net, 0)} Wh"),
            Output("Runtime with no sun", hm(usable / load * 24)),
            Output("Runtime with this solar", if (net >= 0) "Indefinite – solar covers use" else hm(usable / -net * 24)))
    }
))

// ---------- Fuel ----------
private val fuel = ToolGroup("Fuel", converters = listOf(Units.fuelEconomy), tools = listOf(
    FormTool("mpg", "Fuel economy", listOf(num("mi", "Distance driven (mi)"), num("gal", "Fuel used (gal)"))) { x ->
        val mpg = x.pos("mi") / x.pos("gal")
        listOf(Output("MPG (US)", fmt(mpg, 1)), Output("L/100 km", fmt(235.214583 / mpg, 2)),
            Output("km per liter", fmt(mpg * 0.425143707, 2)))
    },
    FormTool("range", "Range",
        listOf(num("tank", "Fuel in tank (gal)"), num("mpg", "Fuel economy (MPG)"), num("res", "Keep in reserve (%)", "10"))) { x ->
        val r = x.pos("tank") * (1 - x["res"] / 100) * x.pos("mpg")
        listOf(Output("Range", "${fmt(r, 0)} mi"), Output("Range (km)", "${fmt(r * 1.609344, 0)} km"))
    },
    FormTool("need", "Fuel needed for a trip",
        listOf(num("mi", "Trip distance (mi)"), num("mpg", "Fuel economy (MPG)"),
            num("res", "Extra reserve (%)", "15"), opt("price", "Price per gallon"))) { x ->
        val base = x.pos("mi") / x.pos("mpg")
        val gal = base * (1 + x["res"] / 100)
        buildList {
            add(Output("Fuel for trip", "${fmt(base, 2)} gal"))
            add(Output("With reserve", "${fmt(gal, 2)} gal (${fmt(gal * GAL_L, 1)} L)"))
            x.opt("price")?.let { add(Output("Trip cost", "\$${fmt(base * it, 2)}")) }
        }
    },
    FormTool("gen", "Generator runtime",
        listOf(num("fuel", "Fuel available (gal)"), num("gph", "Burn rate at your load (gal/h)"),
            num("hpd", "Hours run per day", "24")),
        note = "Burn rate is in the generator manual, usually listed at 25%, 50% and full load.") { x ->
        val hrs = x.pos("fuel") / x.pos("gph")
        listOf(Output("Total runtime", hm(hrs)), Output("Days at ${fmt(x["hpd"], 0)} h per day", fmt(hrs / x.pos("hpd"), 1)))
    },
    FormTool("genneed", "Generator fuel needed",
        listOf(num("gph", "Burn rate (gal/h)"), num("hpd", "Hours per day"), num("days", "Days"))) { x ->
        val g = x.pos("gph") * x.pos("hpd") * x.pos("days")
        listOf(Output("Fuel needed", "${fmt(g, 1)} gal (${fmt(g * GAL_L, 0)} L)"),
            Output("5-gallon cans", "${ceil(g / 5).toInt()}"))
    }
))

// ---------- Construction ----------
private fun concrete(ft3: Double) = listOf(
    Output("Volume", "${fmt(ft3 / 27, 2)} yd³ (${fmt(ft3, 1)} ft³)"),
    Output("Metric", "${fmt(ft3 * 0.0283168466, 2)} m³"),
    Output("80 lb bags", "${ceil(ft3 / 0.6).toInt()}"),
    Output("60 lb bags", "${ceil(ft3 / 0.45).toInt()}"),
    Output("40 lb bags", "${ceil(ft3 / 0.3).toInt()}"))

private val construction = ToolGroup("Construction", tools = listOf(
    FormTool("bf", "Board feet",
        listOf(num("t", "Thickness (in)"), num("w", "Width (in)"), num("l", "Length (ft)"),
            num("q", "Quantity", "1"), opt("price", "Price per board foot")),
        note = "Hardwood is priced on nominal (rough) thickness, e.g. 4/4 = 1 in.") { x ->
        val bf = x.pos("t") * x.pos("w") * x.pos("l") / 12 * x.pos("q")
        buildList {
            add(Output("Board feet", fmt(bf, 2)))
            add(Output("Linear feet", fmt(x["l"] * x["q"], 1)))
            x.opt("price")?.let { add(Output("Cost", "\$${fmt(bf * it, 2)}")) }
        }
    },
    FormTool("slab", "Concrete slab",
        listOf(num("l", "Length (ft)"), num("w", "Width (ft)"), num("t", "Thickness (in)", "4"), num("waste", "Waste (%)", "10"))) { x ->
        concrete(x.pos("l") * x.pos("w") * x.pos("t") / 12 * (1 + x["waste"] / 100))
    },
    FormTool("holes", "Concrete for post holes",
        listOf(num("d", "Hole diameter (in)"), num("depth", "Hole depth (in)"),
            num("post", "Square post width (in), 0 if none", "3.5"), num("n", "Number of holes", "1"))) { x ->
        val hole = PI * (x.pos("d") / 2).pow(2) * x.pos("depth")
        val post = x["post"].pow(2) * x["depth"]
        concrete((hole - post).coerceAtLeast(0.0) * x.pos("n") / 1728)
    },
    FormTool("roof", "Roofing area",
        listOf(num("l", "Length incl. overhang (ft)"), num("w", "Width incl. overhang (ft)"),
            num("pitch", "Pitch (rise per 12 in run)", "6"), num("waste", "Waste (%)", "10"))) { x ->
        val factor = sqrt(1 + (x["pitch"] / 12).pow(2))
        val area = x.pos("l") * x.pos("w") * factor
        val total = area * (1 + x["waste"] / 100)
        listOf(Output("Pitch factor", fmt(factor, 3)), Output("Roof area", "${fmt(area, 0)} ft²"),
            Output("With waste", "${fmt(total, 0)} ft²"), Output("Squares (100 ft²)", fmt(total / 100, 2)),
            Output("Shingle bundles (3 per square)", "${ceil(total / 100 * 3).toInt()}"))
    },
    FormTool("studs", "Wall framing",
        listOf(num("l", "Wall length (ft)"), num("s", "Stud spacing (in)", "16"), num("plates", "Plates (top + bottom)", "3"),
            num("extra", "Extra studs (corners, openings)", "0"), num("waste", "Waste (%)", "10"))) { x ->
        val studs = ceil(x.pos("l") * 12 / x.pos("s")).toInt() + 1 + x["extra"].toInt()
        val plateLf = x["l"] * x["plates"]
        listOf(Output("Studs", "$studs"), Output("Studs with waste", "${ceil(studs * (1 + x["waste"] / 100)).toInt()}"),
            Output("Plate lumber", "${fmt(plateLf, 0)} linear ft"),
            Output("8 ft boards for plates", "${ceil(plateLf * (1 + x["waste"] / 100) / 8).toInt()}"))
    },
    FormTool("cover", "Material quantity",
        listOf(num("l", "Area length (ft)"), num("w", "Area width (ft)"), num("cov", "Coverage per unit (ft²)", "32"),
            num("waste", "Waste (%)", "10"), opt("price", "Price per unit")),
        note = "Examples: 4×8 sheet = 32 ft², paint ≈ 350 ft² per gallon per coat.") { x ->
        val area = x.pos("l") * x.pos("w")
        val units = ceil(area * (1 + x["waste"] / 100) / x.pos("cov")).toInt()
        buildList {
            add(Output("Area", "${fmt(area, 1)} ft²"))
            add(Output("Units needed", "$units"))
            x.opt("price")?.let { add(Output("Cost", "\$${fmt(units * it, 2)}")) }
        }
    }
))

// ---------- Cooking ----------
private val ingredients = listOf(   // grams per US cup (typical averages)
    "Water" to 236.6, "Milk" to 245.0, "All-purpose flour" to 120.0, "Bread flour" to 127.0,
    "Granulated sugar" to 200.0, "Brown sugar (packed)" to 213.0, "Powdered sugar" to 120.0,
    "Butter" to 227.0, "Vegetable oil" to 218.0, "Honey" to 340.0, "White rice (uncooked)" to 185.0,
    "Rolled oats" to 90.0, "Dry beans" to 185.0, "Table salt" to 288.0, "Cocoa powder" to 85.0)

private val cooking = ToolGroup("Cooking",
    converters = listOf(Units.cookingVolume, Units.cookingWeight),
    tools = listOf(
        FormTool("recipe", "Recipe scaler",
            listOf(num("orig", "Recipe makes (servings)"), num("want", "Servings wanted")) +
                (1..6).map { opt("a$it", "Ingredient $it amount") },
            note = "Amounts can be in any unit; results stay in that unit.") { x ->
            val f = x.pos("want") / x.pos("orig")
            listOf(Output("Scale factor", "×${fmt(f, 3)}")) + (1..6).mapNotNull { i ->
                x.opt("a$i")?.let { Output("Ingredient $i", "${fmt(it * f, 3)}  (≈ ${kitchen(it * f)})") }
            }
        },
        FormTool("ingredient", "Cups ↔ grams",
            listOf(pick("ing", "Ingredient", ingredients.map { it.first }), num("amt", "Amount"),
                pick("unit", "Unit", listOf("Cups", "Tablespoons", "Teaspoons", "Grams", "Ounces (weight)"))),
            note = "Typical densities; flour is spooned and leveled.") { x ->
            val gpc = ingredients[x.choice("ing")].second
            val a = x["amt"]
            val g = when (x.choice("unit")) { 0 -> a * gpc; 1 -> a * gpc / 16; 2 -> a * gpc / 48; 3 -> a; else -> a * 28.349523125 }
            val cups = g / gpc
            listOf(Output("Grams", fmt(g, 1)), Output("Ounces", fmt(g / 28.349523125, 2)),
                Output("Cups", "${fmt(cups, 3)} (≈ ${kitchen(cups)})"),
                Output("Tablespoons", fmt(cups * 16, 2)), Output("Teaspoons", fmt(cups * 48, 1)))
        },
        FormTool("oven", "Oven temperature",
            listOf(num("t", "Temperature", "350"), pick("u", "Unit", listOf("°F", "°C")))) { x ->
            val c = if (x.choice("u") == 0) (x["t"] - 32) * 5 / 9 else x["t"]
            val f = c * 9 / 5 + 32
            val marks = listOf(1 to 140, 2 to 150, 3 to 170, 4 to 180, 5 to 190, 6 to 200, 7 to 220, 8 to 230, 9 to 240)
            val gas = when {
                c < 130 -> "below 1"
                c > 250 -> "above 9"
                else -> marks.minBy { abs(it.second - c) }.first.toString()
            }
            listOf(Output("Fahrenheit", "${fmt(f, 0)} °F"), Output("Celsius", "${fmt(c, 0)} °C"),
                Output("Gas mark", gas), Output("Fan / convection oven", "${fmt((c - 20) * 9 / 5 + 32, 0)} °F  /  ${fmt(c - 20, 0)} °C"))
        }
    ))

// ---------- Tanks & water ----------
private fun segmentArea(r: Double, h: Double) = r * r * acos((r - h) / r) - (r - h) * sqrt(2 * r * h - h * h)

private val tanks = ToolGroup("Tanks & water", tools = listOf(
    FormTool("tank", "Tank capacity & fill level",
        listOf(pick("shape", "Tank shape", listOf("Vertical cylinder", "Horizontal cylinder", "Rectangular")),
            num("d", "Diameter (in) – cylinders"), num("len", "Length (in) – horizontal or rectangular"),
            num("wid", "Width (in) – rectangular"), num("h", "Height (in) – vertical or rectangular"),
            opt("fill", "Liquid depth (in)")),
        note = "Use inside dimensions. Leave liquid depth empty if the tank is full.") { x ->
        val total: Double
        val filled: Double
        when (x.choice("shape")) {
            0 -> { val r = x.pos("d") / 2; val h = x.pos("h")
                total = PI * r * r * h; filled = PI * r * r * (x.opt("fill") ?: h).coerceIn(0.0, h) }
            1 -> { val r = x.pos("d") / 2; val l = x.pos("len")
                total = PI * r * r * l; filled = segmentArea(r, (x.opt("fill") ?: (2 * r)).coerceIn(0.0, 2 * r)) * l }
            else -> { val l = x.pos("len"); val w = x.pos("wid"); val h = x.pos("h")
                total = l * w * h; filled = l * w * (x.opt("fill") ?: h).coerceIn(0.0, h) }
        }
        val liters = 0.016387064
        listOf(Output("Total capacity", "${fmt(total / IN3_PER_GAL, 1)} gal (${fmt(total * liters, 1)} L)"),
            Output("Liquid now", "${fmt(filled / IN3_PER_GAL, 1)} gal (${fmt(filled * liters, 1)} L)"),
            Output("Fill level", "${fmt(filled / total * 100, 1)} %"),
            Output("Room left", "${fmt((total - filled) / IN3_PER_GAL, 1)} gal"),
            Output("Weight of water now", "${fmt(filled / IN3_PER_GAL * 8.34, 0)} lb"))
    },
    FormTool("water", "Water supply days",
        listOf(num("gal", "Stored water (gal)"), num("p", "People", "1"), num("gpp", "Gallons per person per day", "1"),
            num("pets", "Pets", "0"), num("gpet", "Gallons per pet per day", "0.5")),
        note = "1 gallon per person per day is a minimum for drinking and basic hygiene; heat, illness and nursing need more.") { x ->
        val daily = x["p"] * x["gpp"] + x["pets"] * x["gpet"]
        if (daily <= 0) throw InputError("Enter people or pets")
        listOf(Output("Use per day", "${fmt(daily, 2)} gal"), Output("Lasts", "${fmt(x.pos("gal") / daily, 1)} days"),
            Output("Needed for 14 days", "${fmt(daily * 14, 0)} gal"), Output("Needed for 30 days", "${fmt(daily * 30, 0)} gal"))
    },
    FormTool("filltime", "Fill or drain time", listOf(num("gal", "Volume (gal)"), num("gpm", "Flow rate (gal/min)"))) { x ->
        listOf(Output("Time", hm(x.pos("gal") / x.pos("gpm") / 60)), Output("Flow", "${fmt(x["gpm"] * GAL_L, 1)} L/min"))
    }
))

// ---------- Scale ----------
private val lenUnits = listOf("mm" to 0.001, "cm" to 0.01, "m" to 1.0, "km" to 1000.0,
    "in" to 0.0254, "ft" to 0.3048, "yd" to 0.9144, "mi" to 1609.344)

private val scale = ToolGroup("Scale", tools = listOf(
    FormTool("scaleconv", "Scale converter",
        listOf(pick("mode", "Direction", listOf("Map/drawing → real world", "Real world → map/drawing")),
            num("n", "Scale 1 :", "24000"), num("v", "Length"), pick("u", "Unit", lenUnits.map { it.first }, "1")),
        note = "Common: USGS topo 1:24000, 1/4\" = 1' is 1:48, 1/8\" = 1' is 1:96, metric plans 1:50 or 1:100.") { x ->
        val m = x["v"] * lenUnits[x.choice("u")].second
        val out = if (x.choice("mode") == 0) m * x.pos("n") else m / x.pos("n")
        lenUnits.map { (name, f) -> Output(name, NumFmt.format(out / f)) }
    },
    FormTool("findscale", "Find the scale",
        listOf(num("a", "Length on map/drawing"), pick("ua", "Unit", lenUnits.map { it.first }, "1"),
            num("b", "Real-world length"), pick("ub", "Unit", lenUnits.map { it.first }, "3"))) { x ->
        val n = x.pos("b") * lenUnits[x.choice("ub")].second / (x.pos("a") * lenUnits[x.choice("ua")].second)
        listOf(Output("Scale", "1 : ${fmt(n, 1)}"), Output("1 inch on map", "${NumFmt.format(n * 0.0254 / 0.3048)} ft"),
            Output("1 cm on map", "${NumFmt.format(n * 0.01)} m"))
    },
    FormTool("ratio", "Ratio solver (A : B = C : ?)", listOf(num("a", "A"), num("b", "B"), num("c", "C"))) { x ->
        val a = x.pos("a"); val b = x["b"]
        val simple = Fractions.approx(a / b, 10_000)?.let { "${it.first} : ${it.second}" } ?: "1 : ${fmt(b / a, 4)}"
        listOf(Output("?", NumFmt.format(b * x["c"] / a)), Output("A : B simplified", simple))
    }
))

object Catalog {
    val groups: List<ToolGroup> = listOf(
        ToolGroup("Units", converters = listOf(Units.length, Units.area, Units.volume, Units.weight, Units.temperature,
            Units.speed, Units.pressure, Units.energy, Units.power, Units.data)),
        ToolGroup("Engineering", converters = listOf(Units.pressure, Units.torque, Units.force, Units.density,
            Units.flow, Units.voltage, Units.current, Units.resistance, Units.charge, Units.power)),
        scale, electrical, solar, fuel, construction, cooking, tanks
    )
}
