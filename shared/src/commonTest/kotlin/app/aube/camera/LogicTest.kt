package app.aube.camera

import app.aube.camera.ui.Path
import kotlin.math.abs
import kotlin.math.log2
import kotlin.math.pow
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LogicTest {
    private val ns = 100_000L..500_000_000L
    private val isos = 100..3200

    @Test fun tvKeepsSpeedAndSolvesIso() {
        val e = Expo.solve(Expo.product(10_000_000, 400), 5_000_000, null, ns, isos)
        assertEquals(5_000_000L, e.ns); assertEquals(800, e.iso); assertFalse(e.outOfRange)
    }

    @Test fun tvFlagsImpossibleExposure() {
        val e = Expo.solve(Expo.product(30_000_000, 3200), 250_000, null, ns, isos)
        assertEquals(3200, e.iso); assertTrue(e.outOfRange)
    }

    @Test fun isoFixedSolvesSpeed() {
        val e = Expo.solve(Expo.product(10_000_000, 400), null, 100, ns, isos)
        assertEquals(40_000_000L, e.ns); assertEquals(100, e.iso)
    }

    @Test fun manualIsUntouched() {
        val e = Expo.solve(1.0, 8_000_000, 200, ns, isos)
        assertEquals(8_000_000L, e.ns); assertEquals(200, e.iso)
    }

    @Test fun longExposurePreviewKeepsBrightness() {
        val (t, i) = Expo.forPreview(500_000_000, 100, isos)
        assertTrue(t <= Expo.MAX_PREVIEW_NS)
        assertEquals(1.0, Expo.product(t, i) / Expo.product(500_000_000, 100), 0.02)
    }

    /** Closed loop: with a simulated sensor and a fixed scene, exposure must converge to the requested compensation. */
    @Test fun autoExposureConverges() {
        for (target in listOf(-2.0, 0.0, 1.0)) for (start in listOf(1e7, 1e9, 1e11)) {
            val scene = 0.18 / 2e9 // 18% grey for a product of 2e9
            var p = start
            repeat(25) { p = Expo.step(p, Expo.meterEv((p * scene).coerceAtMost(1.0)), target) }
            assertTrue(abs(log2(p / 2e9) - target) < 0.1, "target $target from $start")
        }
    }

    @Test fun evStepsMatchDevice() {
        assertEquals(6, Expo.evToSteps(3, 1.0 / 6, -12..12))
        assertEquals(12, Expo.evToSteps(9, 1.0 / 6, -12..12))
        assertEquals(0, Expo.evToSteps(3, 0.0, 0..0))
    }

    @Test fun evLabels() {
        assertEquals("±0", Stops.evLabel(0)); assertEquals("+1/3", Stops.evLabel(1))
        assertEquals("-1 2/3", Stops.evLabel(-5)); assertEquals("+3", Stops.evLabel(9))
    }

    @Test fun speedTableIsSortedAndMatched() {
        assertTrue(Stops.speeds.zipWithNext().all { (a, b) -> a.ns > b.ns })
        assertEquals("1/125", Stops.nearestSpeed(8_100_000).label)
        assertEquals("1\"", Stops.nearestSpeed(1_000_000_000).label)
        assertEquals(400, Stops.nearestIso(390))
    }

    @Test fun displaySensorRoundTrip() {
        for (rot in listOf(0, 90, 180, 270)) for (mirror in listOf(false, true)) {
            val p = Geometry.displayToSensor(0.2f, 0.7f, rot, mirror)
            val q = Geometry.sensorToDisplay(p.x, p.y, rot, mirror)
            assertEquals(0.2f, q.x, 1e-5f); assertEquals(0.7f, q.y, 1e-5f)
        }
    }

    @Test fun usualPhoneInLandscape() {
        // Sensor at 90°, screen rotated by 90°: the sensor image is already upright.
        assertEquals(0, Geometry.sensorToDisplay(90, 90, false))
        assertEquals(180, Geometry.sensorToDisplay(90, 270, false))
        // Held in landscape (270° per OrientationEventListener): no JPEG rotation; in portrait: 90°.
        assertEquals(0, Geometry.jpegOrientation(90, 270, false))
        assertEquals(90, Geometry.jpegOrientation(90, 0, false))
        assertEquals(270, Geometry.jpegOrientation(270, 0, true))
    }

    @Test fun cropMatchesRatio() {
        val r = Geometry.centerCrop(4000, 3000, 16.0 / 9)
        assertEquals(4000, r[2] - r[0]); assertEquals(2250, r[3] - r[1]); assertEquals(375, r[1])
    }

    @Test fun kelvinDirectionAndNeutrality() {
        // Matrix of a common sensor (XYZ → sensor).
        val m = doubleArrayOf(0.8, -0.3, -0.1, -0.4, 1.3, 0.1, 0.0, 0.15, 0.6)
        val warm = ColorMath.gains(3000, m, 5003, null, 0)
        val cool = ColorMath.gains(9000, m, 5003, null, 0)
        assertTrue(cool[0] > warm[0], "a high setting warms the image: more red")
        assertTrue(cool[2] < warm[2], "and less blue")
        for (k in 2500..10000 step 100) assertTrue(ColorMath.gains(k, m, 5003, null, 0).all { it in 1.0..8.0 })
        val (x, y) = ColorMath.chromaticity(6504)
        assertEquals(0.3127, x, 0.001); assertEquals(0.3290, y, 0.002)
    }

    @Test fun toneCurveIsMonotonic() {
        for (c in listOf(-0.35, 0.6)) {
            val t = ColorMath.toneCurve(c, 64)
            assertEquals(0f, t[0], 0f); assertEquals(1f, t[126], 1e-4f); assertEquals(1f, t[127], 1e-3f)
            for (i in 1 until 64) { assertTrue(t[i * 2] > t[i * 2 - 2]); assertTrue(t[i * 2 + 1] >= t[i * 2 - 1]) }
        }
    }

    @Test fun analyzerMetersGreyAndSpot() {
        val a = Analyzer()
        val v = (255 * (1.055 * 0.18.pow(1 / 2.4) - 0.055)).toInt()
        val grey = -0x1000000 or (v shl 16) or (v shl 8) or v
        val r = a.run(IntArray(96 * 128) { grey }, 96, 128, 90, Metering.EVALUATIVE, 0.5f, 0.5f, false)
        assertEquals(128, r.width); assertEquals(96, r.height)
        assertEquals(0.0, Expo.meterEv(r.linear), 0.05)
        // White spot at the top left of the screen, hence at the top right of the natural image (screen at 90°).
        val px = IntArray(96 * 128) { i -> if (i % 96 > 72 && i / 96 < 32) -1 else -0x1000000 }
        assertTrue(a.run(px, 96, 128, 90, Metering.SPOT, 0.1f, 0.1f, false).linear > 0.9)
        assertTrue(a.run(px, 96, 128, 90, Metering.SPOT, 0.9f, 0.9f, false).linear < 0.01)
    }

    @Test fun peakingOnlyOnEdges() {
        val px = IntArray(64 * 64) { if (it % 64 < 32) -0x1000000 else -1 }
        val e = Analyzer().run(px, 64, 64, 0, Metering.EVALUATIVE, 0.5f, 0.5f, true).peaking!!
        assertTrue(e[10 * 64 + 32] != 0); assertEquals(0, e[10 * 64 + 10])
    }

    @Test fun textsMatchInBothLanguages() {
        val slot = Regex("\\{\\d}")
        for (t in Str.entries) {
            val (en, fr) = t.versions
            assertEquals(slot.findAll(en).map { it.value }.toSet(), slot.findAll(fr).map { it.value }.toSet(), "$t")
            assertTrue(en.isNotBlank() && fr.isNotBlank(), "$t")
        }
    }

    @Test fun decimals() {
        assertEquals("12.2", decimal(12.19)); assertEquals("0.3", decimal(0.31)); assertEquals("44", decimal(43.6, 0)); assertEquals("-1.05", decimal(-1.049, 2))
        assertEquals("F1.8", apertureLabel(1.8f)); assertEquals("F2", apertureLabel(2f)); assertEquals("F--", apertureLabel(0f))
    }

    @Test fun bodyFitsEveryPhone() {
        // 16:9, 20:9 with a notch, and a 4:3 tablet.
        for ((w, h, cut) in listOf(Triple(640f, 360f, 0f), Triple(852f, 393f, 59f), Triple(1024f, 768f, 0f))) for (a in Aspect.entries) {
            val b = BodyLayout(w, h, cut, cut, a.ratio.toFloat())
            assertTrue(b.lcd.left >= cut - 0.01f && b.lcd.right <= b.grip.left + 0.01f && b.grip.right == w)
            assertTrue(b.image.left >= b.lcd.left - 0.01f && b.image.right <= b.lcd.right + 0.01f && b.image.top >= b.lcd.top - 0.01f && b.image.bottom <= b.lcd.bottom + 0.01f)
            assertEquals(a.ratio.toFloat(), b.image.width() / b.image.height(), 0.01f)
        }
    }
}
