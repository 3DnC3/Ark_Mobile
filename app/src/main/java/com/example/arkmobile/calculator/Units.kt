package com.example.arkmobile.calculator

/** A unit converts to and from its category's base unit. */
class UnitDef(val name: String, val toBase: (Double) -> Double, val fromBase: (Double) -> Double)

private fun lin(name: String, factor: Double) = UnitDef(name, { it * factor }, { it / factor })

class UnitCategory(val name: String, val units: List<UnitDef>) {
    fun convert(v: Double, from: UnitDef, to: UnitDef): Double = to.fromBase(from.toBase(v))
}

object Units {
    // Base: meter
    val length = UnitCategory("Length", listOf(
        lin("Millimeter (mm)", 0.001), lin("Centimeter (cm)", 0.01), lin("Meter (m)", 1.0),
        lin("Kilometer (km)", 1000.0), lin("Mil / thou", 0.0000254), lin("Inch (in)", 0.0254),
        lin("Foot (ft)", 0.3048), lin("Yard (yd)", 0.9144), lin("Mile (mi)", 1609.344),
        lin("Nautical mile", 1852.0)))

    // Base: square meter
    val area = UnitCategory("Area", listOf(
        lin("Square mm", 1e-6), lin("Square cm", 1e-4), lin("Square meter", 1.0), lin("Hectare", 1e4),
        lin("Square km", 1e6), lin("Square inch", 0.00064516), lin("Square foot", 0.09290304),
        lin("Square yard", 0.83612736), lin("Acre", 4046.8564224), lin("Square mile", 2589988.110336)))

    // Base: liter
    val volume = UnitCategory("Volume", listOf(
        lin("Milliliter (mL)", 0.001), lin("Liter (L)", 1.0), lin("Cubic meter", 1000.0),
        lin("Teaspoon (US)", 0.00492892159375), lin("Tablespoon (US)", 0.01478676478125),
        lin("Fluid ounce (US)", 0.0295735295625), lin("Cup (US)", 0.2365882365),
        lin("Pint (US)", 0.473176473), lin("Quart (US)", 0.946352946), lin("Gallon (US)", 3.785411784),
        lin("Gallon (UK)", 4.54609), lin("Cubic inch", 0.016387064), lin("Cubic foot", 28.316846592),
        lin("Cubic yard", 764.554857984), lin("Barrel (oil)", 158.987294928)))

    // Base: kilogram
    val weight = UnitCategory("Weight", listOf(
        lin("Milligram (mg)", 1e-6), lin("Gram (g)", 0.001), lin("Kilogram (kg)", 1.0),
        lin("Metric ton", 1000.0), lin("Grain", 0.00006479891), lin("Ounce (oz)", 0.028349523125),
        lin("Troy ounce", 0.0311034768), lin("Pound (lb)", 0.45359237), lin("Stone", 6.35029318),
        lin("Short ton (US)", 907.18474), lin("Long ton (UK)", 1016.0469088)))

    // Base: °C
    val temperature = UnitCategory("Temperature", listOf(
        UnitDef("Celsius (°C)", { it }, { it }),
        UnitDef("Fahrenheit (°F)", { (it - 32) * 5 / 9 }, { it * 9 / 5 + 32 }),
        UnitDef("Kelvin (K)", { it - 273.15 }, { it + 273.15 }),
        UnitDef("Rankine (°R)", { (it - 491.67) * 5 / 9 }, { (it + 273.15) * 9 / 5 })))

    // Base: m/s
    val speed = UnitCategory("Speed", listOf(
        lin("Meters per second", 1.0), lin("Kilometers per hour", 1 / 3.6), lin("Miles per hour", 0.44704),
        lin("Feet per second", 0.3048), lin("Knot", 0.514444444444)))

    // Base: pascal
    val pressure = UnitCategory("Pressure", listOf(
        lin("Pascal (Pa)", 1.0), lin("Kilopascal (kPa)", 1000.0), lin("Megapascal (MPa)", 1e6),
        lin("Bar", 1e5), lin("Millibar", 100.0), lin("Atmosphere (atm)", 101325.0),
        lin("PSI", 6894.757293168), lin("kgf/cm²", 98066.5), lin("Inch of mercury", 3386.389),
        lin("mm of mercury / torr", 133.322387415), lin("Inch of water", 249.0889)))

    // Base: joule
    val energy = UnitCategory("Energy", listOf(
        lin("Joule (J)", 1.0), lin("Kilojoule (kJ)", 1000.0), lin("Calorie (cal)", 4.184),
        lin("Kilocalorie (food Cal)", 4184.0), lin("Watt-hour (Wh)", 3600.0), lin("Kilowatt-hour (kWh)", 3.6e6),
        lin("BTU", 1055.05585262), lin("Therm", 105505585.262), lin("Foot-pound", 1.3558179483),
        lin("Electronvolt", 1.602176634e-19)))

    // Base: watt
    val power = UnitCategory("Power", listOf(
        lin("Watt (W)", 1.0), lin("Kilowatt (kW)", 1000.0), lin("Megawatt (MW)", 1e6),
        lin("Horsepower (mech.)", 745.69987158), lin("Horsepower (metric)", 735.49875),
        lin("BTU per hour", 0.29307107), lin("Foot-pound per second", 1.3558179483),
        lin("Ton of refrigeration", 3516.8528)))

    // Base: byte
    val data = UnitCategory("Data storage", listOf(
        lin("Bit", 0.125), lin("Byte (B)", 1.0), lin("Kilobyte (KB)", 1e3), lin("Megabyte (MB)", 1e6),
        lin("Gigabyte (GB)", 1e9), lin("Terabyte (TB)", 1e12), lin("Kibibyte (KiB)", 1024.0),
        lin("Mebibyte (MiB)", 1048576.0), lin("Gibibyte (GiB)", 1073741824.0), lin("Tebibyte (TiB)", 1099511627776.0)))

    // ---------- Engineering ----------
    val torque = UnitCategory("Torque", listOf(
        lin("Newton-meter (N·m)", 1.0), lin("Kilonewton-meter", 1000.0), lin("Pound-foot (lbf·ft)", 1.3558179483),
        lin("Pound-inch (lbf·in)", 0.112984829), lin("Ounce-inch (ozf·in)", 0.00706155181),
        lin("kgf·m", 9.80665), lin("kgf·cm", 0.0980665)))

    val force = UnitCategory("Force", listOf(
        lin("Newton (N)", 1.0), lin("Kilonewton (kN)", 1000.0), lin("Pound-force (lbf)", 4.4482216152605),
        lin("Ounce-force", 0.27801385), lin("Kilogram-force (kgf)", 9.80665), lin("Dyne", 1e-5)))

    val density = UnitCategory("Density", listOf(
        lin("kg/m³", 1.0), lin("g/cm³ (g/mL, kg/L)", 1000.0), lin("g/L", 1.0),
        lin("lb/ft³", 16.01846337), lin("lb/in³", 27679.90471), lin("lb/gal (US)", 119.8264273)))

    // Base: liter per second
    val flow = UnitCategory("Flow rate", listOf(
        lin("Liters per second", 1.0), lin("Liters per minute", 1 / 60.0), lin("Liters per hour", 1 / 3600.0),
        lin("Cubic meters per hour", 1 / 3.6), lin("Cubic meters per second", 1000.0),
        lin("Gallons per minute (US)", 0.0630901964), lin("Gallons per hour (US)", 0.00105150327),
        lin("Cubic feet per minute", 0.4719474432)))

    val voltage = UnitCategory("Voltage", listOf(
        lin("Millivolt (mV)", 0.001), lin("Volt (V)", 1.0), lin("Kilovolt (kV)", 1000.0)))

    val current = UnitCategory("Current", listOf(
        lin("Microamp (µA)", 1e-6), lin("Milliamp (mA)", 0.001), lin("Amp (A)", 1.0), lin("Kiloamp (kA)", 1000.0)))

    val resistance = UnitCategory("Resistance", listOf(
        lin("Milliohm (mΩ)", 0.001), lin("Ohm (Ω)", 1.0), lin("Kilohm (kΩ)", 1000.0), lin("Megohm (MΩ)", 1e6)))

    val charge = UnitCategory("Battery charge", listOf(
        lin("Coulomb (C)", 1.0), lin("Milliamp-hour (mAh)", 3.6), lin("Amp-hour (Ah)", 3600.0)))

    // ---------- Cooking ----------
    val cookingVolume = UnitCategory("Kitchen volume", listOf(
        lin("Teaspoon", 4.92892159375), lin("Tablespoon", 14.78676478125), lin("Fluid ounce", 29.5735295625),
        lin("Cup (US)", 236.5882365), lin("Cup (metric)", 250.0), lin("Pint", 473.176473),
        lin("Quart", 946.352946), lin("Gallon", 3785.411784), lin("Milliliter", 1.0), lin("Liter", 1000.0)))

    val cookingWeight = UnitCategory("Kitchen weight", listOf(
        lin("Gram", 1.0), lin("Kilogram", 1000.0), lin("Ounce", 28.349523125), lin("Pound", 453.59237)))

    // ---------- Fuel ---------- Base: km per liter (non-linear L/100 km)
    val fuelEconomy = UnitCategory("Fuel economy", listOf(
        lin("MPG (US)", 0.425143707), lin("MPG (UK)", 0.354006189), lin("km per liter", 1.0),
        UnitDef("L per 100 km", { 100 / it }, { 100 / it })))

    // Base: liter. Field-tool fuel measures. Not added to the calculator catalog.
    val fuelLiquid = UnitCategory("Fuel & liquids", listOf(
        lin("Milliliter (mL)", 0.001), lin("Liter (L)", 1.0),
        lin("US fluid ounce", 0.0295735295625), lin("US cup", 0.2365882365),
        lin("US pint", 0.473176473), lin("US quart", 0.946352946),
        lin("US gallon", 3.785411784), lin("UK gallon", 4.54609),
        lin("5-gallon can", 18.92705892), lin("Jerry can (20 L)", 20.0),
        lin("Oil barrel (42 US gal)", 158.987294928)))
}
