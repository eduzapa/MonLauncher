package mon.launcher.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ClockShadeTest {
    private val width = 200

    private fun shade(gray: (x: Int) -> Int) =
        ClockShade.of(IntArray(width * 20) { i -> gray(i % width).let { (0xFF shl 24) or (it shl 16) or (it shl 8) or it } }, width)

    @Test
    fun `nothing on a dark photo, everything on snow, some in between`() {
        assertEquals(0f, shade { 70 })
        assertEquals(1f, shade { 230 })
        assertTrue(shade { 140 } in 0.2f..0.8f)
    }

    @Test
    fun `a photo that is light behind only half of the text still gets it`() {
        assertEquals(1f, shade { x -> if (x < width / 2) 230 else 20 })
    }

    @Test
    fun `no picture needs nothing`() {
        assertEquals(0f, ClockShade.of(IntArray(0), width))
    }
}
