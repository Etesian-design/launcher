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
}
