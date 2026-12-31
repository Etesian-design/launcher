package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.AppMenu.Found
import com.bompotis.etesian.launcher.AppMenu.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The menu a hold on an application opens ([AppMenu]). */
class AppMenuTest {
    private val fixed = listOf(Row.Edit, Row.Info, Row.EditHome)

    @Test fun shortcutsComeFirstThenEditAppInfoAndEditHomeScreen() {
        val rows = AppMenu.rows(listOf(Found("tab", "New tab", manifest = true, rank = 0), Found("incognito", "New Incognito tab", manifest = true, rank = 1)), own = true)
        assertEquals(listOf(Row.Shortcut("tab", "New tab"), Row.Shortcut("incognito", "New Incognito tab")) + fixed, rows)
        assertEquals(listOf("New tab", "New Incognito tab", "Edit", "App info", "Edit home screen"), rows.map(AppMenu::title))
    }

    @Test fun withoutAccessToShortcutsTheMenuIsTheSameWithoutThem() {
        // not the default home app: Android gives the launcher none (null), or the application has none (empty)
        assertEquals(fixed, AppMenu.rows(null, own = true))
        assertEquals(fixed, AppMenu.rows(emptyList(), own = true))
    }

    @Test fun amongSearchResultsThereIsNothingToMoveAbout() =
        assertEquals(listOf(Row.Edit, Row.AddHome, Row.Info), AppMenu.rows(null, own = true, home = true, editHome = false))

    @Test fun anApplicationOfAnotherProfileHasNoEdit() {
        assertEquals(listOf(Row.Info, Row.EditHome), AppMenu.rows(null, own = false))
        assertEquals(listOf(Row.Shortcut("a", "A"), Row.Info, Row.EditHome), AppMenu.rows(listOf(Found("a", "A", true, 0)), own = false))
    }

    @Test fun theApplicationsOwnShortcutsLeadInTheirOrderAndDisabledOrUnnamedOnesAreLeftOut() {
        val rows = AppMenu.rows(listOf(
            Found("d1", "Chat with Ann", manifest = false, rank = 0),
            Found("m2", "Compose", manifest = true, rank = 1),
            Found("off", "Old", manifest = true, rank = 0, enabled = false),
            Found("blank", " ", manifest = true, rank = 0),
            Found("m1", "Search", manifest = true, rank = 0),
        ), own = true)
        assertEquals(listOf("Search", "Compose", "Chat with Ann", "Edit", "App info", "Edit home screen"), rows.map(AppMenu::title))
    }

    @Test fun noMoreShortcutsThanAMenuHolds() {
        val many = (1..9).map { Found("s$it", "Shortcut $it", manifest = true, rank = it) }
        val rows = AppMenu.rows(many, own = true)
        assertEquals(AppMenu.MAX_SHORTCUTS, rows.count { it is Row.Shortcut })
        assertEquals("Shortcut ${AppMenu.MAX_SHORTCUTS}", AppMenu.title(rows[AppMenu.MAX_SHORTCUTS - 1]))
        assertEquals(fixed, rows.takeLast(3))
    }

    @Test fun onlyEditAndEditHomeScreenSayMore() {
        assertNull(AppMenu.subtitle(Row.Shortcut("a", "A"))); assertNull(AppMenu.subtitle(Row.Info))
        assertEquals("Its name and icon", AppMenu.subtitle(Row.Edit))
        assertEquals("Move, remove, folders", AppMenu.subtitle(Row.EditHome))
    }

    @Test fun whereThereIsAHomeViewAnApplicationCanGoOnIt() {
        assertEquals(listOf("Edit", "Add to Home view", "App info", "Edit home screen"), AppMenu.rows(null, own = true, home = true).map(AppMenu::title))
    }
}
