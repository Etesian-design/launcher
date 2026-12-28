package com.bompotis.etesian.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    // ---- names and icons ----

    @Test fun anApplicationKeepsItsOwnNameAndIconUntilGivenOthers() {
        val none = AppTweaks.parseCustom(null)
        assertEquals("Chrome", AppTweaks.label(none, "a/.Main", "Chrome"))
        assertNull(AppTweaks.icon(none, "a/.Main"))
        assertEquals("{}", AppTweaks.storeCustom(none))
    }

    @Test fun aCustomNameIsShownAndResetBringsTheOwnNameBack() {
        var c = AppTweaks.withName(emptyMap(), "a/.Main", "  Web  ", original = "Chrome")
        assertEquals("Web", AppTweaks.label(c, "a/.Main", "Chrome"))
        assertEquals("Drive", AppTweaks.label(c, "b/.Main", "Drive"))
        c = AppTweaks.withName(c, "a/.Main", null, original = "Chrome")
        assertEquals("Chrome", AppTweaks.label(c, "a/.Main", "Chrome"))
        assertTrue(c.isEmpty())
        // an empty name, or the application's own, is no custom name
        assertTrue(AppTweaks.withName(emptyMap(), "a/.Main", "   ", "Chrome").isEmpty())
        assertTrue(AppTweaks.withName(emptyMap(), "a/.Main", "Chrome", "Chrome").isEmpty())
    }

    @Test fun aCustomIconIsAPackIconOrAPicture() {
        var c = AppTweaks.withIcon(emptyMap(), "a/.Main", AppTweaks.packIcon("org.example.pack", "ic_browser"))
        assertEquals("org.example.pack" to "ic_browser", AppTweaks.packIconOf(AppTweaks.icon(c, "a/.Main")))
        assertNull(AppTweaks.imageOf(AppTweaks.icon(c, "a/.Main")))
        c = AppTweaks.withIcon(c, "a/.Main", AppTweaks.imageIcon("QUJD"))
        assertEquals("QUJD", AppTweaks.imageOf(AppTweaks.icon(c, "a/.Main")))
        assertNull(AppTweaks.packIconOf(AppTweaks.icon(c, "a/.Main")))
        // Reset
        assertTrue(AppTweaks.withIcon(c, "a/.Main", null).isEmpty())
        assertNull(AppTweaks.packIconOf("pack:"))
        assertNull(AppTweaks.packIconOf("pack:org.example.pack"))
    }

    @Test fun nameAndIconAreKeptApartAndStoredTogether() {
        var c = AppTweaks.withName(emptyMap(), "a/.Main", "Web", "Chrome")
        c = AppTweaks.withIcon(c, "a/.Main", "pack:p:d")
        c = AppTweaks.withIcon(c, "b/.Main", "image:QUJD")
        // resetting the name keeps the icon
        val reset = AppTweaks.withName(c, "a/.Main", null, "Chrome")
        assertEquals(AppTweaks.Custom(null, "pack:p:d"), reset["a/.Main"])
        val back = AppTweaks.parseCustom(AppTweaks.storeCustom(c))
        assertEquals(c, back)
        assertEquals("Web", AppTweaks.label(back, "a/.Main", "Chrome"))
    }

    @Test fun aStoredValueThatCannotBeReadIsNoChoice() {
        assertTrue(AppTweaks.parseCustom("not json").isEmpty())
        assertTrue(AppTweaks.parseCustom("{\"a/.Main\":{}}").isEmpty())
        assertTrue(AppTweaks.parseCustom("{\"a/.Main\":\"text\"}").isEmpty())
    }

    // ---- name size ----

    @Test fun mediumNamesAreTheGridsOwnSizeAndTheOthersStepFromIt() {
        assertEquals(12.5f, AppTweaks.nameSizeSp(3, AppTweaks.NAMES_MEDIUM))
        assertEquals(12.5f, AppTweaks.nameSizeSp(4, AppTweaks.NAMES_MEDIUM))
        assertEquals(11.5f, AppTweaks.nameSizeSp(5, AppTweaks.NAMES_MEDIUM))
        assertEquals(10.5f, AppTweaks.nameSizeSp(6, AppTweaks.NAMES_MEDIUM))
        assertEquals(10.5f, AppTweaks.nameSizeSp(12, AppTweaks.NAMES_MEDIUM))
        for (columns in 3..6) {
            val medium = AppTweaks.nameSizeSp(columns, AppTweaks.NAMES_MEDIUM)
            assertTrue(AppTweaks.nameSizeSp(columns, AppTweaks.NAMES_SMALL) < medium)
            assertTrue(AppTweaks.nameSizeSp(columns, AppTweaks.NAMES_LARGE) > medium)
            // a value this version does not know is Medium
            assertEquals(medium, AppTweaks.nameSizeSp(columns, "huge"))
        }
    }

    // ---- order ----

    /** The grid in the user's own order: name, time in use, when installed. */
    private val grid = listOf(
        AppTweaks.Ranked("maps", "Maps", used = 50, installed = 300),
        AppTweaks.Ranked("clock", "clock", used = 0, installed = 100),
        AppTweaks.Ranked("folder:games", "Games", used = 900, installed = 400),
        AppTweaks.Ranked("browser", "Browser", used = 700, installed = 200),
        AppTweaks.Ranked("notes", "Notes", used = 0, installed = 100),
    )
    private val mine = listOf("maps", "clock", "folder:games", "browser", "notes")

    @Test fun myOrderIsLeftAsItIs() {
        assertEquals(mine, AppTweaks.ordered(grid, AppTweaks.ORDER_MINE))
        assertEquals(mine, AppTweaks.ordered(grid, null))
        assertEquals(mine, AppTweaks.ordered(grid, "an-order-of-a-later-version"))
        assertTrue(AppTweaks.ownOrder(AppTweaks.ORDER_MINE))
        assertTrue(AppTweaks.ownOrder(null))
    }

    @Test fun aToZIgnoresCapitals() {
        assertEquals(listOf("browser", "clock", "folder:games", "maps", "notes"), AppTweaks.ordered(grid, AppTweaks.ORDER_AZ))
        assertFalse(AppTweaks.ownOrder(AppTweaks.ORDER_AZ))
    }

    @Test fun mostUsedComeFirstAndTheUnusedKeepMyOrder() {
        assertEquals(listOf("folder:games", "browser", "maps", "clock", "notes"), AppTweaks.ordered(grid, AppTweaks.ORDER_USED))
        assertFalse(AppTweaks.ownOrder(AppTweaks.ORDER_USED))
    }

    @Test fun withoutUsageAccessMostUsedIsMyOrder() {
        val unknown = grid.map { AppTweaks.Ranked(it.item, it.label, used = 0, installed = it.installed) }
        assertEquals(mine, AppTweaks.ordered(unknown, AppTweaks.ORDER_USED))
    }

    @Test fun newestComeFirstAndTheSameDayKeepsMyOrder() {
        assertEquals(listOf("folder:games", "maps", "browser", "clock", "notes"), AppTweaks.ordered(grid, AppTweaks.ORDER_NEWEST))
        assertFalse(AppTweaks.ownOrder(AppTweaks.ORDER_NEWEST))
    }

    @Test fun anAutomaticOrderNeverChangesTheListItIsGiven() {
        listOf(AppTweaks.ORDER_AZ, AppTweaks.ORDER_USED, AppTweaks.ORDER_NEWEST).forEach { AppTweaks.ordered(grid, it) }
        assertEquals(mine, grid.map { it.item })
    }

    @Test fun anUninstalledHiddenApplicationChangesNothing() {
        assertEquals(apps, AppTweaks.shown(apps, setOf("gone/.Main")) { it })
    }

    @Test fun lastOpenedComesFirstAndTheNeverOpenedKeepTheUsersOrder() {
        val cells = listOf("a" to 0L, "b" to 20L, "c" to 0L, "d" to 90L).map { (k, t) -> AppTweaks.Ranked(k, k, used = 0, installed = 0, opened = t) }
        assertEquals(listOf("d", "b", "a", "c"), AppTweaks.ordered(cells, AppTweaks.ORDER_OPENED))
        assertFalse(AppTweaks.ownOrder(AppTweaks.ORDER_OPENED))
    }
}
