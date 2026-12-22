package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Edge
import com.bompotis.etesian.launcher.GestureDeck.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the Home screen and gestures page offers in each edition ([DeckEditor]). */
class DeckEditorTest {
    private val n9 = GestureDeck.N9

    @Test fun theRomHasTheWholeDeckAndNoServiceRow() {
        val p = DeckEditor.parts(rom = true)
        assertTrue(p.views); assertTrue(p.swipes); assertTrue(p.swipeDistance); assertTrue(p.homeSwipes)
        assertFalse(p.serviceRow)
    }

    @Test fun theStandaloneAppHasTheViewsAndTheServiceRowOnly() {
        val p = DeckEditor.parts(rom = false)
        assertTrue(p.views); assertTrue(p.serviceRow)
        assertFalse(p.swipes); assertFalse(p.swipeDistance); assertFalse(p.homeSwipes)
    }

    @Test fun aCardGoesToTheDeckTheHooksOrOutAndWithoutHooksToTheDeckOrOut() {
        assertEquals(listOf("deck", "hook:top", "hook:left", "hook:right", "hook:bottom", "tray"), DeckEditor.zones(swipes = true))
        assertEquals(listOf("deck", "tray"), DeckEditor.zones(swipes = false))
    }

    @Test fun theTrayOffersWidgetsAndHomeAlwaysAndGlanceOnlyWhenInstalled() {
        for (swipes in listOf(true, false)) {
            assertEquals(listOf(Type.WIDGETS, Type.HOME), DeckEditor.tray(n9, glance = false, swipes = swipes))
            assertEquals(listOf(Type.WIDGETS, Type.GLANCE, Type.HOME), DeckEditor.tray(n9, glance = true, swipes = swipes))
            val full = n9.withCards(n9.cards + Card(Type.WIDGETS, 0) + Card(Type.HOME, 0) + Card(Type.GLANCE))
            assertEquals("each Widgets and Home card is a new screen", listOf(Type.WIDGETS, Type.HOME), DeckEditor.tray(full, glance = true, swipes = swipes))
            val noEvents = n9.withCards(n9.cards.filter { it.type != Type.EVENTS })
            assertEquals(listOf(Type.EVENTS, Type.WIDGETS, Type.HOME), DeckEditor.tray(noEvents, glance = false, swipes = swipes))
        }
    }

    @Test fun withoutHooksAViewOnASwipeAloneCanStillBePutOnTheHomeScreen() {
        // a setup restored from the ROM: Events only from the left edge
        val d = n9.withCards(n9.cards.filter { it.type != Type.EVENTS }).setHookCard(Edge.LEFT, Card(Type.EVENTS))
        assertFalse(Type.EVENTS in DeckEditor.tray(d, glance = false, swipes = true))
        assertTrue(Type.EVENTS in DeckEditor.tray(d, glance = false, swipes = false))
    }

    @Test fun theServiceRowSaysWhetherTheServiceIsOn() {
        assertTrue(DeckEditor.serviceSummary(on = true).startsWith("On"))
        val off = DeckEditor.serviceSummary(on = false)
        assertTrue(off.startsWith("Off")); assertTrue("accessibility service" in off)
    }
}
