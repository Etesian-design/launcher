package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.AppPanes.Open
import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Edge
import com.bompotis.etesian.launcher.GestureDeck.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Applications as home views ([AppPanes]): the card's rules and which task stands in which view. */
class AppPanesTest {
    private val n9 = GestureDeck.N9
    private fun claim(chosen: Map<Int, String>, vararg t: Open, launchers: Set<String> = emptySet()) =
        AppPanes.claim(chosen, t.toList()) { launchers }

    @Test fun aCardIsStoredOnTheDeckAndNeverOnAHook() {
        val d = n9.withCards(n9.cards + Card(Type.APP, 0) + Card(Type.APP, 2))
        assertEquals(d, GestureDeck.parse(d.serialise()))
        val hooked = GestureDeck.parse("events,apps,tasks;app#0|close;app#1|;;")
        assertEquals(null, hooked.hook(Edge.TOP).card); assertEquals(listOf(GestureDeck.Action.CLOSE), hooked.hook(Edge.TOP).actions)
        assertTrue(hooked.hook(Edge.LEFT).empty)
    }

    @Test fun onlyTheRomOffersIt() {
        assertFalse(Type.APP in DeckEditor.tray(n9, glance = true, swipes = false, smartspacer = true))
        assertTrue(Type.APP in DeckEditor.tray(n9.withCards(n9.cards + Card(Type.APP, 0)), glance = false, swipes = true, apps = true))
        assertFalse(Offered.appPanes(Capabilities.of())); assertTrue(Offered.appPanes(Capabilities.of(Capabilities.Can.SYSTEM_GESTURES)))
    }

    @Test fun aNewCardNeverTakesANumberUsedBefore() {
        assertEquals(0, AppPanes.next(n9, setOf("gesture_deck")))
        assertEquals(4, AppPanes.next(n9.withCards(n9.cards + Card(Type.APP, 1)), setOf("app_pane_1", "app_pane_3")))
    }

    @Test fun theChosenActivitysOwnTaskGoesFirstThenOneOfItsPackage() {
        assertEquals(mapOf(0 to 2), claim(mapOf(0 to "a/a.Main"), Open(1, "a/a.Doc", "a/a.Doc"), Open(2, "a/a.Main", "a/a.Real")))
        assertEquals(mapOf(0 to 1), claim(mapOf(0 to "a/a.Main"), Open(1, "a/a.Chat", "a/a.Chat"), Open(2, "b/b.Main", "b/b.Main")))
        assertEquals(emptyMap<Int, Int>(), claim(mapOf(0 to "a/a.Main"), Open(2, "ab/a.Main", "ab/a.Main")))
    }

    @Test fun anotherLauncherActivityOfThePackageIsAnotherApplication() {
        val both = setOf("p/p.Phone", "p/p.Contacts")
        val phone = Open(1, "p/p.Phone", "p/p.Phone")
        assertEquals(emptyMap<Int, Int>(), claim(mapOf(0 to "p/p.Contacts"), phone, launchers = both))
        assertEquals(mapOf(0 to 2, 1 to 1), claim(mapOf(0 to "p/p.Contacts", 1 to "p/p.Phone"), phone, Open(2, "p/p.Contacts", null), launchers = both))
    }

    @Test fun sidewaysTheWindowIsBackEarlyAndThenOnlyMoves() {
        assertEquals(1f, AppPanes.scaleAt(0f, true), 0f)
        assertEquals(AppPanes.SCALE, AppPanes.scaleAt(0.3f, true), 1e-4f)
        assertEquals(AppPanes.SCALE, AppPanes.scaleAt(1f, true), 1e-4f)
        assertEquals((1 + AppPanes.SCALE) / 2, AppPanes.scaleAt(0.5f, false), 1e-4f)
    }
}
