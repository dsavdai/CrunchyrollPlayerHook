package io.github.dsavdai.crunchyrollplayerhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SpeedListTransformTest {

    @Test
    fun detectsAndExpandsDescendingCrunchyrollDefaultList() {
        val original = listOf(1.0f, 0.75f, 0.5f)
        assertTrue(SpeedListTransform.isExpandableSpeedList(original))

        val expanded = SpeedListTransform.expandSpeedList(original)
        assertEquals(
            listOf(2.0f, 1.75f, 1.5f, 1.25f, 1.0f, 0.75f, 0.5f),
            expanded
        )
    }

    @Test
    fun detectsAndExpandsAscendingListPreservingOrderAndExtraSpeeds() {
        val original = listOf(0.25f, 0.5f, 0.75f, 1.0f)
        assertTrue(SpeedListTransform.isExpandableSpeedList(original))

        val expanded = SpeedListTransform.expandSpeedList(original)
        assertEquals(
            listOf(0.25f, 0.5f, 0.75f, 1.0f, 1.25f, 1.5f, 1.75f, 2.0f),
            expanded
        )
    }

    @Test
    fun ignoresAlreadyExpandedOrUnrelatedLists() {
        val alreadyFull = listOf(2.0f, 1.75f, 1.5f, 1.25f, 1.0f, 0.75f, 0.5f)
        assertFalse(SpeedListTransform.isExpandableSpeedList(alreadyFull))

        val unrelatedFloats = listOf(0.0f, 100.0f, 200.0f)
        assertFalse(SpeedListTransform.isExpandableSpeedList(unrelatedFloats))

        val strings = listOf("1.0", "0.75", "0.5")
        assertFalse(SpeedListTransform.isExpandableSpeedList(strings))
    }

    @Test
    fun formatsSpeedLabelsCleanly() {
        assertEquals("0.5x", SpeedListTransform.formatSpeed(0.5f))
        assertEquals("0.75x", SpeedListTransform.formatSpeed(0.75f))
        assertEquals("1.0x", SpeedListTransform.formatSpeed(1.0f))
        assertEquals("1.25x", SpeedListTransform.formatSpeed(1.25f))
        assertEquals("1.5x", SpeedListTransform.formatSpeed(1.5f))
        assertEquals("1.75x", SpeedListTransform.formatSpeed(1.75f))
        assertEquals("2.0x", SpeedListTransform.formatSpeed(2.0f))
        assertEquals("3.5x", SpeedListTransform.formatSpeed(3.5f))
        assertEquals("4.0x", SpeedListTransform.formatSpeed(4.0f))
    }
}
