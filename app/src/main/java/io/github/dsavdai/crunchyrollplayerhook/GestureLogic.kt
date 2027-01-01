package io.github.dsavdai.crunchyrollplayerhook

import kotlin.math.abs
import kotlin.math.roundToInt

enum class GestureMode {
    IDLE,
    PENDING,
    DOUBLE_TAP,
    SEEK,
    BRIGHTNESS,
    VOLUME,
    LONG_PRESS_SPEED,
    IGNORED,
}

data class SeekResult(
    val targetMs: Long,
    val deltaMs: Long,
    val progressFraction: Float,
)

data class VolumeResult(
    val targetVolume: Int,
    val fraction: Float,
)

/**
 * Pure Kotlin gesture math & classification rules for the Crunchyroll player.
 * Kept Android-free so every boundary condition can be thoroughly unit-tested on JVM.
 */
object GestureLogic {

    const val DOUBLE_TAP_TIMEOUT_MS = 260L
    const val LONG_PRESS_DELAY_MS = 380L
    const val LONG_PRESS_MULTIPLIER = 2.0f

    const val SPEED_STEP = 0.25f
    const val MIN_TEMP_SPEED = 0.25f
    const val MAX_TEMP_SPEED = 6.0f
    const val LONG_PRESS_DEADZONE_DP = 14f
    const val LONG_PRESS_STEP_DP = 32f

    const val SEEK_FULL_WIDTH_MS = 90_000L
    const val SEEK_MIN_RANGE_MS = 15_000L
    const val VERTICAL_RANGE_FRACTION = 0.65f
    const val AXIS_RATIO_THRESHOLD = 1.25f

    const val MIN_BRIGHTNESS = 0.01f
    const val MAX_BRIGHTNESS = 1.0f

    private const val EDGE_TOP_DP = 24f
    private const val EDGE_BOTTOM_DP = 28f
    private const val EDGE_SIDE_DP = 18f

    /**
     * Checks whether a second tap qualifies as a global double-tap (pause/resume) based on
     * elapsed time since the previous tap-up and spatial distance within [maxSlopPx].
     */
    fun isDoubleTap(
        firstX: Float,
        firstY: Float,
        firstUpTimeMs: Long,
        secondX: Float,
        secondY: Float,
        secondDownTimeMs: Long,
        maxSlopPx: Float,
    ): Boolean {
        val dt = secondDownTimeMs - firstUpTimeMs
        if (dt !in 0L..DOUBLE_TAP_TIMEOUT_MS) return false
        val dx = secondX - firstX
        val dy = secondY - firstY
        return (dx * dx + dy * dy) <= (maxSlopPx * maxSlopPx)
    }

    /**
     * Excludes screen edges where Android system gestures (status bar pull, nav bar home swipe,
     * back edge swipe) live, preventing accidental conflicts.
     */
    fun isInEdgeExclusionZone(
        x: Float,
        y: Float,
        viewWidth: Int,
        viewHeight: Int,
        density: Float,
    ): Boolean {
        if (viewWidth <= 0 || viewHeight <= 0) return true
        val safeDensity = density.coerceAtLeast(1f)
        val topMargin = EDGE_TOP_DP * safeDensity
        val bottomMargin = EDGE_BOTTOM_DP * safeDensity
        val sideMargin = EDGE_SIDE_DP * safeDensity
        return x < sideMargin ||
            x > viewWidth - sideMargin ||
            y < topMargin ||
            y > viewHeight - bottomMargin
    }

    /**
     * Classifies an initial drag gesture once movement exceeds [touchSlop].
     * - Horizontal drag -> SEEK
     * - Vertical drag on left half -> BRIGHTNESS
     * - Vertical drag on right half -> VOLUME
     */
    fun classifyDrag(
        downX: Float,
        dx: Float,
        dy: Float,
        viewWidth: Int,
        touchSlop: Float,
    ): GestureMode {
        val absDx = abs(dx)
        val absDy = abs(dy)
        if (absDx <= touchSlop && absDy <= touchSlop) {
            return GestureMode.PENDING
        }
        return when {
            absDx > touchSlop && absDx > absDy * AXIS_RATIO_THRESHOLD -> GestureMode.SEEK
            absDy > touchSlop && absDy >= absDx * AXIS_RATIO_THRESHOLD && viewWidth > 0 -> {
                if (downX < viewWidth * 0.5f) GestureMode.BRIGHTNESS else GestureMode.VOLUME
            }
            else -> GestureMode.PENDING
        }
    }

    /**
     * Computes the initial temporary speed when long-press activates:
     * 2x the user's current playback speed, quantized to 0.25x steps and safely clamped.
     */
    fun computeLongPressInitialSpeed(baseSpeed: Float): Float {
        val safeBase = if (baseSpeed.isFinite() && baseSpeed > 0f) baseSpeed else 1.0f
        return quantizeSpeed(safeBase * LONG_PRESS_MULTIPLIER)
    }

    /**
     * Computes the temporary playback speed while sliding left/right during an active long-press.
     * - Small jitter within [LONG_PRESS_DEADZONE_DP] preserves [initialBoostSpeed].
     * - Beyond the deadzone, every [LONG_PRESS_STEP_DP] shifts speed by +/- 0.25x.
     */
    fun computeLongPressSlideSpeed(
        initialBoostSpeed: Float,
        dxFromAnchorPx: Float,
        density: Float,
    ): Float {
        val safeDensity = density.coerceAtLeast(1f)
        val dxDp = dxFromAnchorPx / safeDensity
        val absDp = abs(dxDp)
        if (absDp <= LONG_PRESS_DEADZONE_DP) {
            return quantizeSpeed(initialBoostSpeed)
        }
        val effectiveDp = (absDp - LONG_PRESS_DEADZONE_DP) * if (dxDp >= 0f) 1f else -1f
        val steps = (effectiveDp / LONG_PRESS_STEP_DP).roundToInt()
        val raw = initialBoostSpeed + steps * SPEED_STEP
        return quantizeSpeed(raw)
    }

    fun quantizeSpeed(speed: Float): Float {
        val steps = (speed / SPEED_STEP).roundToInt()
        return (steps * SPEED_STEP).coerceIn(MIN_TEMP_SPEED, MAX_TEMP_SPEED)
    }

    /**
     * Maps horizontal swipe distance [dxPx] across [viewWidth] to a clamped seek target.
     */
    fun computeSeekTarget(
        startPosMs: Long,
        durationMs: Long,
        dxPx: Float,
        viewWidth: Int,
    ): SeekResult {
        if (durationMs <= 0L || viewWidth <= 0) {
            val safePos = startPosMs.coerceAtLeast(0L)
            return SeekResult(targetMs = safePos, deltaMs = 0L, progressFraction = 0f)
        }
        val fullWidthRangeMs = minOf(
            SEEK_FULL_WIDTH_MS,
            maxOf(SEEK_MIN_RANGE_MS, durationMs / 2L)
        ).coerceAtMost(durationMs)
        val rawDelta = ((dxPx / viewWidth.toFloat()) * fullWidthRangeMs).toLong()
        val clampedStart = startPosMs.coerceIn(0L, durationMs)
        val target = (clampedStart + rawDelta).coerceIn(0L, durationMs)
        val actualDelta = target - clampedStart
        val fraction = (target.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        return SeekResult(targetMs = target, deltaMs = actualDelta, progressFraction = fraction)
    }

    /**
     * Computes new window brightness [MIN_BRIGHTNESS..MAX_BRIGHTNESS].
     * [dyUpPx] is positive when dragging upward (downY - currentY).
     */
    fun computeBrightness(
        startBrightness: Float,
        dyUpPx: Float,
        viewHeight: Int,
    ): Float {
        if (viewHeight <= 0) return startBrightness.coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
        val rangePx = (viewHeight * VERTICAL_RANGE_FRACTION).coerceAtLeast(1f)
        val delta = dyUpPx / rangePx
        return (startBrightness + delta).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
    }

    /**
     * Computes new stream volume integer and smooth display fraction [0..1].
     * [dyUpPx] is positive when dragging upward (downY - currentY).
     */
    fun computeVolume(
        startVol: Int,
        minVol: Int,
        maxVol: Int,
        dyUpPx: Float,
        viewHeight: Int,
    ): VolumeResult {
        val safeMax = maxVol.coerceAtLeast(1)
        val safeMin = minVol.coerceIn(0, safeMax - 1)
        val span = (safeMax - safeMin).toFloat()
        if (viewHeight <= 0) {
            val clamped = startVol.coerceIn(safeMin, safeMax)
            return VolumeResult(clamped, ((clamped - safeMin) / span).coerceIn(0f, 1f))
        }
        val rangePx = (viewHeight * VERTICAL_RANGE_FRACTION).coerceAtLeast(1f)
        val deltaSteps = (dyUpPx / rangePx) * span
        val targetFloat = (startVol.toFloat() + deltaSteps).coerceIn(safeMin.toFloat(), safeMax.toFloat())
        val targetInt = targetFloat.roundToInt().coerceIn(safeMin, safeMax)
        val fraction = ((targetFloat - safeMin) / span).coerceIn(0f, 1f)
        return VolumeResult(targetVolume = targetInt, fraction = fraction)
    }

    fun formatTimeMs(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L) / 1000L)
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }

    fun formatDeltaMs(deltaMs: Long): String {
        val sign = if (deltaMs >= 0L) "+" else "-"
        val totalSeconds = abs(deltaMs) / 1000L
        val minutes = totalSeconds / 60L
        val seconds = totalSeconds % 60L
        return if (minutes > 0L) {
            String.format("%s%d:%02d", sign, minutes, seconds)
        } else {
            String.format("%s%ds", sign, seconds)
        }
    }
}
