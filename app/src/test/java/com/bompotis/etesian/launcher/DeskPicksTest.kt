package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeskPicksTest {
    private val picks = DeskPicks { true }
    private fun window(vararg tasks: Int) = DeskThing.Window(tasks.toList(), "w", null)
    private val event = DeskThing.Event("e", "Lunch", null) { throw IllegalStateException() }

    @Test fun pickedAndLetGo() {
        picks.toggle(listOf(window(1))); picks.toggle(listOf(event))
        assertTrue(picks.has(listOf(window(1)))); assertEquals(2, picks.size)
        picks.toggle(listOf(window(1)))
        assertFalse(picks.has(listOf(window(1)))); assertEquals(1, picks.size)
    }

    @Test fun ordinaryWorkspacesTakeWindowsAlone() {
        assertEquals(listOf(1, 2, 3), DeskLoad(listOf(window(1, 2), window(3))).windows)
        assertNull(DeskLoad(listOf(window(1), event)).windows)
    }

    @Test fun aDragUpOrDownStillScrolls() {
        assertTrue(DeskPull.sideways(20f, 0f)); assertTrue(DeskPull.sideways(-20f, 30f))
        assertFalse(DeskPull.sideways(2f, 30f)); assertFalse(DeskPull.sideways(0f, -30f))
    }
}
