package com.example.arkmobile.fieldgauge

import org.junit.Assert.assertEquals
import org.junit.Test

class FieldGaugeTest {
    @Test fun slopeMath() {
        assertEquals(
            "45.00°  •  100.00%  •  1:1.0\nRise 1000.0 mm per m  •  12.00 in per ft",
            slopeText(45f),
        )
        assertEquals(
            "0.00°  •  0.00%  •  level\nRise 0.0 mm per m  •  0.00 in per ft",
            slopeText(0f),
        )
    }

    @Test fun angleBetweenMath() {
        val a = Tilt(gx = 0f, gy = 0f, gz = 9.81f)
        val b = Tilt(gx = 9.81f, gy = 0f, gz = 0f)
        assertEquals(0f, angleBetween(a, a), 1e-3f)
        assertEquals(90f, angleBetween(a, b), 1e-3f)
    }

    @Test fun formatting() {
        assertEquals("12.3°", f(12.34f))
        assertEquals("12.34°", f(12.344f, 2))
    }
}
