package com.example.arkmobile.calculator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class CalculatorTest {
    private fun eval(s: String) = Evaluator(degrees = true).evaluate(s)

    @Test fun evaluatorCases() {
        assertEquals(14.0, eval("2+3×4"), 1e-9)
        assertEquals(220.0, eval("200+10%"), 1e-9)
        assertEquals(5.0, eval("50×10%"), 1e-9)
        assertEquals(512.0, eval("2^3^2"), 1e-9)
        assertEquals(-4.0, eval("−2^2"), 1e-9)
        assertEquals(0.5, eval("sin(30)"), 1e-9)
        assertEquals(0.0, eval("sin(180)"), 1e-9)
        assertEquals(120.0, eval("5!"), 1e-9)
        assertEquals(6.283185307179586, eval("2π"), 1e-9)
        assertEquals(5.0, eval("√(16)+1"), 1e-9)
        assertEquals(3.0, eval("(1+2"), 1e-9)
        assertEquals("1 1/4", Fractions.format(3.0 / 4 + 1.0 / 2))
        try {
            eval("5÷0")
            fail("expected divide by zero")
        } catch (e: ArithmeticException) {
            // expected
        }
    }

    @Test fun unitCases() {
        fun conv(cat: UnitCategory, from: String, to: String, v: Double): Double {
            val f = cat.units.first { it.name.startsWith(from) }
            val t = cat.units.first { it.name.startsWith(to) }
            return cat.convert(v, f, t)
        }
        assertEquals(1.609344, conv(Units.length, "Mile", "Kilometer", 1.0), 1e-9)
        assertEquals(212.0, conv(Units.temperature, "Celsius", "Fahrenheit", 100.0), 1e-9)
        assertEquals(14.5038, conv(Units.pressure, "Bar", "PSI", 1.0), 0.001)
        assertEquals(3.78541, conv(Units.volume, "Gallon (US)", "Liter", 1.0), 0.001)
        assertEquals(7.84, conv(Units.fuelEconomy, "MPG (US)", "L per 100", 30.0), 0.01)
    }

    private fun tool(id: String, vararg pairs: Pair<String, Double>): List<Output> {
        val t = Catalog.groups.flatMap { it.tools }.first { it.id == id }
        val labels = t.fields.associate { it.key to it.label }
        return t.compute(Inputs(mapOf(*pairs), labels))
    }

    @Test fun toolCases() {
        assertEquals(
            "9h 36m",
            tool("battery", "ah" to 100.0, "v" to 12.0, "w" to 100.0, "u" to 80.0, "eff" to 100.0)
                .first { it.label == "Runtime" }.value,
        )
        assertTrue(
            tool("tank", "shape" to 0.0, "d" to 24.0, "h" to 36.0)
                .first { it.label == "Total capacity" }.value.startsWith("70.5 gal"),
        )
        assertTrue(
            tool("slab", "l" to 10.0, "w" to 10.0, "t" to 4.0, "waste" to 0.0)
                .first { it.label == "Volume" }.value.startsWith("1.23 yd"),
        )
        val ohm = tool("ohm", "v" to 12.0, "r" to 6.0)
        assertTrue(ohm.first { it.label == "Current" }.value.startsWith("2"))
        assertTrue(ohm.first { it.label == "Power" }.value.startsWith("24"))
        try {
            tool("ohm", "v" to 0.0, "i" to 5.0)
            fail("expected InputError for zero voltage")
        } catch (e: InputError) {
            // expected
        }
        // Fan/convection pair must convert consistently: 350 F -> 176.7 C -> 156.7 C (157) -> 314 F.
        assertTrue(
            tool("oven", "t" to 350.0, "u" to 0.0)
                .first { it.label == "Fan / convection oven" }.value.startsWith("314"),
        )
    }
}
