package io.github.dsavdai.crunchyrollplayerhook

import kotlin.math.abs

/**
 * Pure transformation helpers for Crunchyroll's playback-speed list.
 * Kept Android-free so every edge case can be verified with JVM unit tests.
 */
object SpeedListTransform {

    /**
     * Required extra fast playback speeds requested by the user.
     */
    val REQUIRED_SPEEDS: List<Float> = listOf(
        0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f
    )

    private const val EPS = 0.005f

    /**
     * Checks whether [candidate] looks like Crunchyroll's native playback-speed list
     * (e.g., [1.0f, 0.75f, 0.5f] or [0.5f, 0.75f, 1.0f]) that is missing the higher speeds.
     */
    fun isExpandableSpeedList(candidate: List<*>): Boolean {
        if (candidate.size !in 2..12) return false
        val floats = ArrayList<Float>(candidate.size)
        for (item in candidate) {
            if (item !is Float || !item.isFinite()) return false
            if (item < 0.1f || item > 8.0f) return false
            floats.add(item)
        }
        val hasNormal = floats.any { abs(it - 1.0f) < EPS }
        val hasSlow = floats.any { abs(it - 0.5f) < EPS || abs(it - 0.75f) < EPS }
        if (!hasNormal || !hasSlow) return false

        // Expand if any of our target fast speeds (1.25, 1.5, 1.75, 2.0) is missing.
        val missingAnyRequired = REQUIRED_SPEEDS.any { req ->
            floats.none { abs(it - req) < EPS }
        }
        return missingAnyRequired
    }

    /**
     * Merges [original] with [REQUIRED_SPEEDS], deduplicating values within [EPS]
     * and preserving whether the original list was descending (1.0 -> 0.5) or ascending (0.5 -> 1.0).
     */
    fun expandSpeedList(original: List<Float>): List<Float> {
        val isDescending = original.size >= 2 && original.first() > original.last()
        val merged = ArrayList<Float>()
        for (v in original) {
            if (merged.none { abs(it - v) < EPS }) {
                merged.add(v)
            }
        }
        for (req in REQUIRED_SPEEDS) {
            if (merged.none { abs(it - req) < EPS }) {
                merged.add(req)
            }
        }
        return if (isDescending) {
            merged.sortedDescending()
        } else {
            merged.sorted()
        }
    }

    /**
     * Formats playback speed cleanly for HUD and buttons (e.g., 1.0 -> "1.0x", 1.25 -> "1.25x", 1.5 -> "1.5x").
     */
    fun formatSpeed(speed: Float): String {
        val rounded = (speed * 100f).toInt() / 100f
        val hundredths = ((rounded * 100f) + 0.5f).toInt()
        val whole = hundredths / 100
        val frac = hundredths % 100
        return when {
            frac == 0 -> "$whole.0x"
            frac % 10 == 0 -> "$whole.${frac / 10}x"
            else -> "$whole.${frac.toString().padStart(2, '0')}x"
        }
    }
}
