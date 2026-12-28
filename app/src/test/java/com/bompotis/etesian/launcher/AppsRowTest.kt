package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the row beside the Applications grid holds ([AppsRow]). */
class AppsRowTest {
    private val used = mapOf("a" to 5L, "b" to 9L, "c" to 0L, "d" to 1L)
    private val opened = mapOf("a" to 100L, "b" to 0L, "c" to 300L, "d" to 200L)
    private fun pick(shows: String, pinned: List<String> = emptyList(), room: Int = 4) =
        AppsRow.pick(listOf("a", "b", "c", "d"), shows, pinned, room, { it }, used::getValue, opened::getValue)

    @Test fun thePinnedKeepTheirOrderAndOneThatIsGoneLeavesNoGap() {
        assertEquals(listOf("d", "a"), pick(AppsRow.PINNED, listOf("d", "gone", "a")))
        assertTrue(pick(AppsRow.PINNED).isEmpty())
    }

    @Test fun mostUsedAndLastOpenedComeInOrderWithoutTheNeverUsed() {
        assertEquals(listOf("b", "a", "d"), pick(AppsRow.USED))
        assertEquals(listOf("c", "d", "a"), pick(AppsRow.OPENED))
    }

    @Test fun noMoreThanThereIsRoomFor() {
        assertEquals(listOf("b", "a"), pick(AppsRow.USED, room = 2))
        assertEquals(listOf("a"), pick(AppsRow.PINNED, listOf("a", "b"), room = 1))
    }

    @Test fun aNewOrderKeepsThoseNotShown() = assertEquals(listOf("b", "a", "gone"), AppsRow.reordered(listOf("a", "gone", "b"), listOf("b", "a")))

    @Test fun anApplicationIsPinnedWhereItWasDropped() {
        assertEquals(listOf("a", "x", "b"), AppsRow.pinnedAt(listOf("a", "b"), "x", 1))
        assertEquals(listOf("a", "b", "x"), AppsRow.pinnedAt(listOf("a", "b"), "x", 9))
        assertEquals("one already there moves", listOf("b", "c", "a"), AppsRow.pinnedAt(listOf("a", "b", "c"), "a", 2))
        assertEquals(listOf("x"), AppsRow.pinnedAt(emptyList(), "x", 0))
    }

    @Test fun foldersKeepTheirPlacesWhileAnApplicationIsCarriedPast() {
        fun carried(cells: String, from: Int, to: Int) = cells.toMutableList().also { l ->
            AppTweaks.carry(from, to) { cells[it].isUpperCase() }.forEach { (a, b) -> l.add(b, l.removeAt(a)) }
        }.joinToString("")
        assertEquals("bFcad", carried("aFbcd", 0, 3))
        assertEquals("bFGca", carried("aFGbc", 0, 4))
        assertEquals("cFGab", carried("aFGbc", 4, 0))
        assertEquals("ba", carried("ab", 0, 1))
        // Every way across every mix: the folders where they were, the carried one where it was put, the rest in order.
        for (mask in 0 until 64) for (f in 0 until 6) for (t in 0 until 6) {
            val cells = "abcdef".mapIndexed { i, c -> if (mask shr i and 1 == 1) c.uppercaseChar() else c }.joinToString("")
            if (cells[f].isUpperCase() || cells[t].isUpperCase()) continue
            val r = carried(cells, f, t)
            cells.forEachIndexed { i, c -> if (c.isUpperCase()) assertEquals(cells, c, r[i]) }
            assertEquals(cells, cells[f], r[t])
            assertEquals(cells.filter { it.isLowerCase() && it != cells[f] }, r.filter { it.isLowerCase() && it != cells[f] })
        }
    }
}
