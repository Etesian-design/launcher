package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

class AppTweaksTest {
    private val apps = listOf("a/.Main", "b/.Main", "c/.Main")

    @Test fun nothingHiddenShowsEverything() {
        assertEquals(apps, AppTweaks.shown(apps, AppTweaks.parseSet(null)) { it })
        assertEquals(apps, AppTweaks.shown(apps, AppTweaks.parseSet("")) { it })
    }

    @Test fun hiddenApplicationsLeaveTheGrid() {
        val hidden = AppTweaks.withHidden(emptySet(), "b/.Main", true)
        assertEquals(listOf("a/.Main", "c/.Main"), AppTweaks.shown(apps, hidden) { it })
        // shown again
        assertEquals(apps, AppTweaks.shown(apps, AppTweaks.withHidden(hidden, "b/.Main", false)) { it })
    }

    @Test fun hiddenSetIsStoredAndReadBack() {
        val hidden = setOf("c/.Main", "a/.Main")
        assertEquals("a/.Main\nc/.Main", AppTweaks.joinSet(hidden))
        assertEquals(hidden, AppTweaks.parseSet(AppTweaks.joinSet(hidden)))
    }

    @Test fun searchFindsHiddenOnlyWhenAsked() {
        val hidden = setOf("b/.Main")
        assertEquals(listOf("a/.Main", "c/.Main"), AppTweaks.searched(apps, hidden, findHidden = false) { it })
        assertEquals(apps, AppTweaks.searched(apps, hidden, findHidden = true) { it })
    }

    @Test fun aHiddenApplicationKeepsItsPlaceWhenTheGridIsSaved() {
        // b and d are hidden; the user moved e to the front.
        val before = listOf("a", "b", "c", "d", "e")
        assertEquals(listOf("e", "a", "b", "c", "d"), AppTweaks.keepPlaces(before, listOf("e", "a", "c"), setOf("b", "d")))
        // hidden at the very start stays first
        assertEquals(listOf("a", "c", "b"), AppTweaks.keepPlaces(listOf("a", "b", "c"), listOf("c", "b"), setOf("a")))
        // nothing hidden: the saved order as it is
        assertEquals(listOf("c", "a"), AppTweaks.keepPlaces(before, listOf("c", "a"), emptySet()))
    }

    @Test fun anUninstalledHiddenApplicationChangesNothing() {
        assertEquals(apps, AppTweaks.shown(apps, setOf("gone/.Main")) { it })
    }
}
