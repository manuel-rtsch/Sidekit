package hrln.interactive.sidekit.design.components

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The focus band parks a focused row one slot below the title whether the cursor arrived from
 * above or below, so the row before it stays on screen. The first row of a list has nothing above
 * it, which the list's own scroll clamp answers rather than this spec.
 */
class FocusBandTest {
    private val top = 56f
    private val row = 97f
    private val gap = 8f
    private val pitch = row + gap
    private val slot = top + pitch
    private val viewport = 800f
    private val band = FocusBand(top = top, rowGap = gap, hasFocus = { true })

    private fun scroll(offset: Float, size: Float = row) = band.calculateScrollDistance(offset, size, viewport)

    @Test
    fun `a row in the slot stays put`() {
        assertEquals(0f, scroll(slot), TOLERANCE)
    }

    @Test
    fun `a row below the slot scrolls forward one row`() {
        assertEquals(pitch, scroll(slot + pitch), TOLERANCE)
    }

    @Test
    fun `a row flush under the title scrolls back into the slot`() {
        assertEquals(-pitch, scroll(top), TOLERANCE)
    }

    @Test
    fun `a row partly into the slot is completed`() {
        assertEquals(-pitch / 2, scroll(top + pitch / 2), TOLERANCE)
    }

    @Test
    fun `a row above the viewport scrolls back with its predecessor`() {
        assertEquals(-4 * pitch, scroll(top - 3 * pitch), TOLERANCE)
    }

    @Test
    fun `the slot follows the measured row, not a fixed token`() {
        assertEquals(-(150f + gap), scroll(top, size = 150f), TOLERANCE)
    }

    @Test
    fun `focus outside the list does not scroll it`() {
        val unfocused = FocusBand(top = top, rowGap = gap, hasFocus = { false })

        assertEquals(0f, unfocused.calculateScrollDistance(slot + pitch, row, viewport), TOLERANCE)
        assertEquals(0f, unfocused.calculateScrollDistance(top, row, viewport), TOLERANCE)
    }

    private companion object {
        const val TOLERANCE = 0.01f
    }
}
