package io.github.dsavdai.crunchyrollplayerhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureLogicTest {

    @Test
    fun longPressInitialSpeedIsDoubleCurrentSpeed() {
        assertEquals(1.0f, GestureLogic.computeLongPressInitialSpeed(0.5f), 0.001f)
        assertEquals(1.5f, GestureLogic.computeLongPressInitialSpeed(0.75f), 0.001f)
        assertEquals(2.0f, GestureLogic.computeLongPressInitialSpeed(1.0f), 0.001f)
        assertEquals(2.5f, GestureLogic.computeLongPressInitialSpeed(1.25f), 0.001f)
        assertEquals(3.0f, GestureLogic.computeLongPressInitialSpeed(1.5f), 0.001f)
        assertEquals(3.5f, GestureLogic.computeLongPressInitialSpeed(1.75f), 0.001f)
        assertEquals(4.0f, GestureLogic.computeLongPressInitialSpeed(2.0f), 0.001f)
    }

    @Test
    fun longPressHorizontalSlideAdjustsTempSpeedWithDeadzoneAndClamping() {
        val density = 3.0f
        // Within 14dp deadzone -> stays at initial 3.0x
        assertEquals(
            3.0f,
            GestureLogic.computeLongPressSlideSpeed(3.0f, 10f * density, density),
            0.001f
        )
        // Slide right by deadzone (14dp) + 32dp -> +0.25x = 3.25x
        assertEquals(
            3.25f,
            GestureLogic.computeLongPressSlideSpeed(3.0f, (14f + 32f) * density, density),
            0.001f
        )
        // Slide right by deadzone + 64dp -> +0.50x = 3.5x
        assertEquals(
            3.5f,
            GestureLogic.computeLongPressSlideSpeed(3.0f, (14f + 64f) * density, density),
            0.001f
        )
        // Slide left by deadzone + 64dp -> -0.50x = 2.5x
        assertEquals(
            2.5f,
            GestureLogic.computeLongPressSlideSpeed(3.0f, -(14f + 64f) * density, density),
            0.001f
        )
        // Extreme slides clamp cleanly to [0.25x, 6.0x]
        assertEquals(
            GestureLogic.MAX_TEMP_SPEED,
            GestureLogic.computeLongPressSlideSpeed(4.0f, 2000f * density, density),
            0.001f
        )
        assertEquals(
            GestureLogic.MIN_TEMP_SPEED,
            GestureLogic.computeLongPressSlideSpeed(1.0f, -2000f * density, density),
            0.001f
        )
    }

    @Test
    fun classifiesHorizontalSeekLeftBrightnessRightVolume() {
        val width = 2400
        val slop = 24f

        assertEquals(GestureMode.SEEK, GestureLogic.classifyDrag(1200f, 60f, 10f, width, slop))
        assertEquals(GestureMode.SEEK, GestureLogic.classifyDrag(400f, -80f, 20f, width, slop))
        assertEquals(GestureMode.BRIGHTNESS, GestureLogic.classifyDrag(500f, 10f, -60f, width, slop))
        assertEquals(GestureMode.VOLUME, GestureLogic.classifyDrag(1900f, 10f, 60f, width, slop))
        assertEquals(GestureMode.PENDING, GestureLogic.classifyDrag(1200f, 10f, 10f, width, slop))
    }

    @Test
    fun horizontalSeekClampsToEpisodeDuration() {
        val episodeDuration = 24 * 60 * 1000L // 24 min
        // Swiping half width forward -> +45s
        val fwd = GestureLogic.computeSeekTarget(
            startPosMs = 60_000L,
            durationMs = episodeDuration,
            dxPx = 1200f,
            viewWidth = 2400
        )
        assertEquals(105_000L, fwd.targetMs)
        assertEquals(45_000L, fwd.deltaMs)

        // Swiping far backward clamps to 0
        val back = GestureLogic.computeSeekTarget(
            startPosMs = 10_000L,
            durationMs = episodeDuration,
            dxPx = -1200f,
            viewWidth = 2400
        )
        assertEquals(0L, back.targetMs)
        assertEquals(-10_000L, back.deltaMs)
    }

    @Test
    fun brightnessAndVolumeScaleSmoothlyAndClamp() {
        val bUp = GestureLogic.computeBrightness(0.5f, dyUpPx = 325f, viewHeight = 1000)
        assertEquals(1.0f, bUp, 0.01f)

        val bDown = GestureLogic.computeBrightness(0.2f, dyUpPx = -500f, viewHeight = 1000)
        assertEquals(GestureLogic.MIN_BRIGHTNESS, bDown, 0.001f)

        val vUp = GestureLogic.computeVolume(startVol = 7, minVol = 0, maxVol = 15, dyUpPx = 325f, viewHeight = 1000)
        assertEquals(15, vUp.targetVolume)
        assertEquals(14.5f / 15f, vUp.fraction, 0.001f)

        val vMax = GestureLogic.computeVolume(startVol = 7, minVol = 0, maxVol = 15, dyUpPx = 650f, viewHeight = 1000)
        assertEquals(15, vMax.targetVolume)
        assertEquals(1.0f, vMax.fraction, 0.001f)

        val vDown = GestureLogic.computeVolume(startVol = 5, minVol = 0, maxVol = 15, dyUpPx = -650f, viewHeight = 1000)
        assertEquals(0, vDown.targetVolume)
        assertEquals(0.0f, vDown.fraction, 0.001f)
    }

    @Test
    fun edgeExclusionProtectsSystemGestures() {
        assertTrue(GestureLogic.isInEdgeExclusionZone(5f, 500f, 2400, 1080, 3f))
        assertTrue(GestureLogic.isInEdgeExclusionZone(1200f, 10f, 2400, 1080, 3f))
        assertTrue(GestureLogic.isInEdgeExclusionZone(1200f, 1070f, 2400, 1080, 3f))
        assertFalse(GestureLogic.isInEdgeExclusionZone(1200f, 540f, 2400, 1080, 3f))
    }

    @Test
    fun formatsSeekTimesAndDeltas() {
        assertEquals("00:00", GestureLogic.formatTimeMs(0L))
        assertEquals("12:34", GestureLogic.formatTimeMs((12 * 60 + 34) * 1000L))
        assertEquals("1:05:09", GestureLogic.formatTimeMs((3600 + 5 * 60 + 9) * 1000L))
        assertEquals("+15s", GestureLogic.formatDeltaMs(15_000L))
        assertEquals("-1:05", GestureLogic.formatDeltaMs(-65_000L))
    }

    @Test
    fun doubleTapDetectionRespectsTimeoutAndSpatialSlop() {
        val slop = 360f
        // Quick second tap on left, center, or right within timeout & slop -> true
        assertTrue(GestureLogic.isDoubleTap(200f, 500f, 1000L, 230f, 520f, 1180L, slop))
        assertTrue(GestureLogic.isDoubleTap(2200f, 500f, 1000L, 2180f, 510f, 1260L, slop))
        // Exceeds timeout (> 260ms) -> false
        assertFalse(GestureLogic.isDoubleTap(200f, 500f, 1000L, 200f, 500f, 1261L, slop))
        // Exceeds spatial slop -> false
        assertFalse(GestureLogic.isDoubleTap(200f, 500f, 1000L, 800f, 500f, 1150L, slop))
        // Negative elapsed time -> false
        assertFalse(GestureLogic.isDoubleTap(200f, 500f, 1000L, 200f, 500f, 950L, slop))
    }
}
