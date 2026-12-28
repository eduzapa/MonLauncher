package mon.launcher.core

import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class RotationTest {
    private val photos = listOf("a", "b", "c", "d")

    @Test
    fun `every photo shows once before any repeats`() {
        var state = Rotation()
        val seen = List(photos.size) { i ->
            state = state.advance(photos, now = i.toLong(), Random(7))!!
            state.current
        }
        assertEquals(photos.toSet(), seen.toSet())
    }

    @Test
    fun `a new round never starts with the photo already showing`() {
        repeat(50) { seed ->
            assertNotEquals("a", Rotation("a").advance(photos, 1, Random(seed))!!.current)
        }
    }

    @Test
    fun `photos deleted since the round began are skipped`() {
        val next = Rotation("a", listOf("b", "c"), 0).advance(listOf("a", "c"), 5)!!
        assertEquals(Rotation("c", emptyList(), 5), next)
    }

    @Test
    fun `nothing to change to with no photo or only the one showing`() {
        assertNull(Rotation().advance(emptyList(), 1))
        assertNull(Rotation("a").advance(listOf("a"), 1))
    }

    @Test
    fun `offline shows a downloaded photo and keeps the rest of the round`() {
        val state = Rotation("a", listOf("b", "c", "d"), 0)
        assertEquals(Rotation("c", listOf("b", "d"), 5), state.advanceOffline(listOf("a", "c"), 5))
        assertEquals("a", Rotation("b", listOf("c")).advanceOffline(listOf("a", "b"), 5)!!.current)
        assertEquals(listOf("c"), Rotation("b", listOf("c")).advanceOffline(listOf("a", "b"), 5)!!.upcoming)
        assertNull(state.advanceOffline(listOf("a"), 5))
    }

    @Test
    fun `a photo that fails lets the others go first`() {
        assertEquals(Rotation("a", listOf("c", "d", "b"), 3), Rotation("a", listOf("b", "c", "d"), 3).postponeNext())
        assertEquals(Rotation("a"), Rotation("a").postponeNext())
    }

    @Test
    fun `due once the interval has passed`() {
        val hour = ChangeEvery.Hour
        val state = Rotation("a", changedAt = 1_000)
        assertEquals(hour.ms, state.waitMs(1_000, hour))
        assertEquals(1, state.waitMs(1_000 + hour.ms - 1, hour))
        assertEquals(0, state.waitMs(1_000 + hour.ms * 5, hour))
        assertEquals(0, Rotation().waitMs(1_700_000_000_000, hour))
    }

    @Test
    fun `a clock set back waits at most one interval`() {
        assertEquals(ChangeEvery.Day.ms, Rotation("a", changedAt = 1_700_000_000_000).waitMs(0, ChangeEvery.Day))
    }
}
