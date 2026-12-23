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

    // ---- Smartspacer is always the first home view (2026-12-23, owner) ----

    private val ss = Card(Type.SMARTSPACER)
    private val events = Card(Type.EVENTS); private val apps = Card(Type.APPS); private val tasks = Card(Type.TASKS)

    @Test fun smartspacerDroppedAnywhereAmongTheHomeViewsLandsFirst() {
        for (at in listOf(0, 1, 2, 3, null, 99, -4))
            assertEquals("dropped at $at", listOf(ss, events, apps, tasks), DeckEditor.place(n9.cards, ss, at))
        assertEquals(listOf(ss), DeckEditor.place(emptyList(), ss, null))
    }

    @Test fun noOtherCardGoesInFrontOfSmartspacer() {
        val rest = listOf(ss, events, tasks)   // the deck while Applications is in the hand
        assertEquals("before it lands second", listOf(ss, apps, events, tasks), DeckEditor.place(rest, apps, 0))
        assertEquals(listOf(ss, apps, events, tasks), DeckEditor.place(rest, apps, 1))
        assertEquals(listOf(ss, events, apps, tasks), DeckEditor.place(rest, apps, 2))
        assertEquals(listOf(ss, events, tasks, apps), DeckEditor.place(rest, apps, null))
        assertEquals("a new Widgets card too", listOf(ss, Card(Type.WIDGETS, 0), events, tasks), DeckEditor.place(rest, Card(Type.WIDGETS, 0), 0))
    }

    @Test fun withoutSmartspacerACardGoesWhereItIsDropped() {
        val rest = listOf(events, tasks)
        assertEquals(listOf(apps, events, tasks), DeckEditor.place(rest, apps, 0))
        assertEquals(listOf(events, apps, tasks), DeckEditor.place(rest, apps, 1))
        assertEquals(listOf(events, tasks, apps), DeckEditor.place(rest, apps, null))
    }

    @Test fun smartspacerOnTheDeckCannotBeMovedOnlyTakenOut() {
        assertTrue(DeckEditor.first(ss)); assertFalse(DeckEditor.movable(ss))
        for (t in Type.entries.filter { it != Type.SMARTSPACER }) { assertFalse(DeckEditor.first(Card(t))); assertTrue(DeckEditor.movable(Card(t))) }
        // taken out: the others are as they were, and nothing holds the first place
        val out = listOf(ss, events, apps, tasks) - ss
        assertEquals(n9.cards, out)
        assertEquals(listOf(tasks, events, apps), DeckEditor.place(listOf(events, apps), tasks, 0))
        val d = n9.withCards(listOf(ss) + n9.cards)
        assertFalse("on the deck it is not offered again", Type.SMARTSPACER in DeckEditor.tray(d, glance = false, swipes = true, smartspacer = true))
        assertTrue(Type.SMARTSPACER in DeckEditor.tray(n9, glance = false, swipes = true, smartspacer = true))
    }

    @Test fun withGlanceToo_SmartspacerIsFirstAndGlanceGoesAnywhereAfterIt() {
        val glance = Card(Type.GLANCE)
        assertEquals(listOf(ss, glance, events, apps, tasks), DeckEditor.place(listOf(glance) + n9.cards, ss, null))
        assertEquals(listOf(ss, glance, events, apps, tasks), DeckEditor.place(listOf(ss) + n9.cards, glance, 0))
        assertEquals(listOf(ss, events, apps, tasks, glance), DeckEditor.place(listOf(ss) + n9.cards, glance, null))
    }

    @Test fun theNoteIsThereWhileSmartspacerIsOnTheDeckOrInTheHand() {
        assertEquals(null, DeckEditor.firstNote(n9.cards))
        assertEquals(null, DeckEditor.firstNote(n9.cards, dragged = apps))
        assertEquals(DeckEditor.SMARTSPACER_FIRST, DeckEditor.firstNote(n9.cards, dragged = ss))
        assertTrue(DeckEditor.firstNote(listOf(ss) + n9.cards)!!.startsWith(DeckEditor.SMARTSPACER_FIRST))
        assertEquals("Smartspacer is always the first view. Its page can only be left by swiping one way, so it sits at the start.", DeckEditor.SMARTSPACER_FIRST)
    }

    @Test fun aStoredDeckWithSmartspacerElsewhereIsReadWithItFirst() {
        assertEquals("smartspacer,events,apps,tasks", GestureDeck.parse("events,smartspacer,apps,tasks;|close;|;|;|").cards.joinToString(","))
        assertEquals("smartspacer,events,apps,tasks", GestureDeck.parse("events,apps,tasks,smartspacer;|close;|;|;|").cards.joinToString(","))
        assertEquals("smartspacer,glance,events,widgets#1,apps,tasks", GestureDeck.parse("glance,events,widgets#1,smartspacer,apps,tasks;|;|;|;|").cards.joinToString(","))
        // already first, or not there: as stored, and the format does not change
        for (s in listOf("smartspacer,events,apps,tasks;|close;|;|;|", "events,apps,tasks;|close;glance|;|;|", "glance,events,apps,tasks;|close;|;|;smartspacer|"))
            assertEquals(s, GestureDeck.parse(s).serialise())
        assertEquals("smartspacer,events,apps,tasks;|close;events|;|;|", GestureDeck.parse("events,apps,smartspacer,tasks;|close;events|;|;|").serialise())
    }

    @Test fun withoutSmartspacerInstalledTheDeckShownIsAsItWas() {
        for (s in listOf("events,smartspacer,apps,tasks;|close;|;|;|", "events,apps,tasks,smartspacer;|close;|;|;|", "glance,events,apps,smartspacer,tasks;|close;|;|;|")) {
            val shown = Smartspacer.only(GestureDeck.parse(s), here = false)
            assertEquals(s.substringBefore(';').split(',').filter { it != "smartspacer" }, shown.cards.map { it.toString() })
            assertEquals(null, DeckEditor.firstNote(shown.cards))
            // and a card dropped at the front goes to the front
            assertEquals(Card(Type.HOME, 0), DeckEditor.place(shown.cards, Card(Type.HOME, 0), 0).first())
        }
    }

    // ---- The gap while a card is held over the home views ----

    @Test fun theGapOpensWhereTheCardWillLand() {
        assertEquals(0, DeckEditor.slot(n9.cards, Card(Type.HOME, 0), 0))
        assertEquals(2, DeckEditor.slot(n9.cards, Card(Type.HOME, 0), 2))
        assertEquals(3, DeckEditor.slot(n9.cards, Card(Type.HOME, 0), null))
        // no gap opens before Smartspacer; its own is always the first place
        assertEquals(1, DeckEditor.slot(listOf(ss) + n9.cards, Card(Type.HOME, 0), 0))
        assertEquals(0, DeckEditor.slot(n9.cards, ss, 2))
        for (at in listOf(0, 1, 2, 3, null))
            assertEquals(DeckEditor.slot(listOf(ss, events, tasks), apps, at), DeckEditor.place(listOf(ss, events, tasks), apps, at).indexOf(apps))
    }

    @Test fun aCardOfTheDeckHeldOverItTakesTheGapAndTheOthersCloseUp() {
        val lefts = listOf(0, 100, 200, 300)
        assertEquals("held where it is: nothing moves", listOf(0, 0, 0, 0), DeckEditor.aside(lefts, from = 1, slot = 1, step = 100, room = 0))
        assertEquals("the last to the front", listOf(100, 100, 100, -300), DeckEditor.aside(lefts, from = 3, slot = 0, step = 100, room = 0))
        assertEquals("the first to the end", listOf(300, -100, -100, -100), DeckEditor.aside(lefts, from = 0, slot = 3, step = 100, room = 0))
        assertEquals("one place right", listOf(0, 100, -100, 0), DeckEditor.aside(lefts, from = 1, slot = 2, step = 100, room = 0))
    }

    @Test fun aNewCardHeldOverTheDeckOpensAGapOfItsOwn() {
        val lefts = listOf(0, 100, 200)
        assertEquals("with room the row grows from its middle", listOf(-50, 50, 50), DeckEditor.aside(lefts, from = -1, slot = 1, step = 100, room = 400))
        assertEquals(listOf(50, 50, 50), DeckEditor.aside(lefts, from = -1, slot = 0, step = 100, room = 400))
        assertEquals(listOf(-50, -50, -50), DeckEditor.aside(lefts, from = -1, slot = 3, step = 100, room = 400))
        assertEquals("a full row makes room to the right", listOf(0, 100, 100), DeckEditor.aside(lefts, from = -1, slot = 1, step = 100, room = 10))
    }
}
