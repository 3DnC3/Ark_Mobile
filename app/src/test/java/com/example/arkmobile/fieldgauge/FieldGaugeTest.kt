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
        // left edge down (top edge right) = landscape; right edge down = reverse landscape.
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE,
            sideOrientation(leftDown),
        )
        assertEquals(
            android.content.pm.ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE,
            sideOrientation(rightDown),
        )
    }

    @Test fun cameraElevationMath() {
        // Upright facing the target: optical axis horizontal -> 0°.
        assertEquals(0f, cameraElevation(Tilt(gy = 9.81f, gz = 0f)), 1e-3f)
        // Looking up 30°: gravity Z = -sin(30°) * 9.81.
        assertEquals(30f, cameraElevation(Tilt(gy = 8.496f, gz = -4.905f)), 0.01f)
        // Looking down 20°: gravity Z = +sin(20°) * 9.81.
        assertEquals(-20f, cameraElevation(Tilt(gy = 9.218f, gz = 3.355f)), 0.01f)
    }

    @Test fun cameraZeroOffset() {
        // Raw elevation +30 with a +1.5° zero bias corrects to 28.5°.
        val t = Tilt(gy = 8.496f, gz = -4.905f)
        assertEquals(28.5f, cameraElevation(t, zero = 1.5f), 0.01f)
        assertEquals(30f, cameraElevation(t), 0.01f)
    }

    @Test fun lengthParsingAndFormatting() {
        assertEquals(20f, parseLengthToMetres("20", feet = false)!!, 1e-4f)
        assertEquals(6.096f, parseLengthToMetres("20", feet = true)!!, 1e-4f)
        assertEquals(1.8288f, parseLengthToMetres("6'", feet = true)!!, 1e-4f)
        assertEquals(1.8796f, parseLengthToMetres("6'2\"", feet = true)!!, 1e-4f)
        assertEquals(1.8288f, parseLengthToMetres("72in", feet = true)!!, 1e-4f)
        assertEquals(1.8288f, parseLengthToMetres("6ft", feet = true)!!, 1e-4f)
        assertEquals(null, parseLengthToMetres("abc", feet = true))
        assertEquals("1.83 m", formatLength(1.8288f, feet = false))
        assertEquals("6'", formatLength(1.8288f, feet = true))
        assertEquals("6' 2.0\"", formatLength(1.8796f, feet = true))
    }

    @Test fun formatting() {
        assertEquals("12.3°", f(12.34f))
        assertEquals("12.34°", f(12.344f, 2))
    }
}
