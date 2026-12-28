package mon.launcher.core

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class DockTintTest {
    private val width = 200

    private fun photo(gray: (x: Int, y: Int) -> Int) =
        IntArray(width * 20) { i -> gray(i % width, i / width).let { (0xFF shl 24) or (it shl 16) or (it shl 8) or it } }

    private fun tint(gray: (x: Int, y: Int) -> Int) = DockTint.of(photo(gray), width)

    @Test
    fun `a dark calm photo keeps the glass light`() {
        assertEquals(DockTint.LIGHTEST, tint { _, _ -> 30 })
    }

    @Test
    fun `brighter photos darken it more`() {
        val (dark, mid, bright) = listOf(60, 130, 250).map { gray -> tint { _, _ -> gray } }
        assertTrue(dark < mid && mid < bright, "$dark $mid $bright")
    }

    @Test
    fun `a busy photo darkens it more than a calm one as bright`() {
        assertTrue(tint { x, y -> if ((x / 5 + y / 5) % 2 == 0) 70 else 130 } > tint { _, _ -> 100 } + 0.2f)
    }

    @Test
    fun `slowly getting brighter from left to right isn't detail`() {
        assertEquals(tint { _, _ -> 60 }, tint { x, _ -> 20 + x * 80 / width }, 0.02f)
    }

    @Test
    fun `never so dark that the glass is lost`() {
        assertEquals(0.60f, tint { x, _ -> if (x % 10 < 5) 255 else 120 })
        assertEquals(DockTint.LIGHTEST, DockTint.of(IntArray(0), width))
    }
}
