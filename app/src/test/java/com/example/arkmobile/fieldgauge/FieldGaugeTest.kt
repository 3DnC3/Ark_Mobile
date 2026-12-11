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

    @Test fun levelModes() {
        // Flat: gravity along screen axis.
        assertEquals(LevelMode.FLAT, levelMode(Tilt(total = 3f, gz = 9.81f)))
        // Vertical: standing on bottom edge, gravity along device Y.
        assertEquals(LevelMode.VERTICAL, levelMode(Tilt(total = 90f, gy = 9.81f, plumb = 0f)))
        // Side: resting on a long edge, gravity along device X (either edge down).
        val leftDown = Tilt(total = 90f, gx = 9.81f, plumb = -90f)
        val rightDown = Tilt(total = 90f, gx = -9.81f, plumb = 90f)
        assertEquals(LevelMode.SIDE, levelMode(leftDown))
        assertEquals(LevelMode.SIDE, levelMode(rightDown))
        assertEquals(0f, sideDeviation(leftDown), 1e-3f)
        assertEquals(0f, sideDeviation(rightDown), 1e-3f)
        // Off-plumb on the side edge reports the deviation from on-edge.
        assertEquals(-10f, sideDeviation(leftDown.copy(plumb = -100f)), 1e-3f)
        assertEquals(5f, sideDeviation(rightDown.copy(plumb = 95f)), 1e-3f)
        // Side-mode presents landscape matched to the down edge:
        // left edge down (top edge right) = reverse landscape; right edge down = landscape.
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            sideOrientation(leftDown),
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            sideOrientation(rightDown),
        )
    }

    @Test fun formatting() {
        assertEquals("12.3°", f(12.34f))
        assertEquals("12.34°", f(12.344f, 2))
    }
}
