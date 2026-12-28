package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.GestureDeck.Action
import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Edge
import com.bompotis.etesian.launcher.GestureDeck.Result
import com.bompotis.etesian.launcher.GestureDeck.Type
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GestureDeckTest {
    private val n9 = GestureDeck.N9

    @Test fun freshPhoneIsTheN9() {
        assertEquals(listOf(Type.EVENTS, Type.APPS, Type.TASKS), n9.cards.map { it.type })
        assertEquals(listOf(Action.CLOSE), n9.hook(Edge.TOP).actions)
        assertTrue(Edge.entries.filter { it != Edge.TOP }.all { n9.hook(it).empty })
        assertEquals(n9, GestureDeck.parse(null))
        assertEquals(n9, GestureDeck.parse(n9.serialise()))
    }

    @Test fun emptyHooksDoWhatTheN9Does() {
        assertEquals(Result.N9(tasks = true), n9.swipe(Edge.TOP, onHome = false))
        assertEquals(Result.N9(tasks = true), n9.swipe(Edge.LEFT, onHome = false))
        assertEquals(Result.Nothing, n9.swipe(Edge.BOTTOM, onHome = true))
        assertEquals(listOf(Action.CLOSE), n9.actions(Edge.TOP, inApp = true))
        assertEquals(emptyList<Action>(), n9.actions(Edge.TOP, inApp = false))
    }

    @Test fun deckCardOnAHookLandsFromAnAppAndDoesNothingOnHome() {
        val d = n9.setHookCard(Edge.BOTTOM, Card(Type.APPS))
        assertEquals(Result.DeckView(Card(Type.APPS)), d.swipe(Edge.BOTTOM, onHome = false))
        assertEquals(Result.Nothing, d.swipe(Edge.BOTTOM, onHome = true))
    }

    @Test fun cardOffTheDeckIsASwipeOnlyViewAndItsSwipeAgainGoesHome() {
        val g = Card(Type.GLANCE)
        val d = n9.setHookCard(Edge.LEFT, g)
        assertEquals(mapOf(Edge.LEFT to g), d.swipeOnly)
        assertEquals(Result.SwipeView(g), d.swipe(Edge.LEFT, onHome = true))
        assertEquals(Result.N9(tasks = false), d.swipe(Edge.LEFT, onHome = false, showing = g))
    }

    @Test fun statusMenuIsTopOnlyAndTakesTheHookOver() {
        assertEquals(n9, n9.addAction(Edge.LEFT, Action.STATUS))
        val d = n9.addAction(Edge.TOP, Action.STATUS)
        assertEquals(GestureDeck.Hook(null, listOf(Action.STATUS)), d.hook(Edge.TOP))
        assertEquals(Result.StatusMenu, d.swipe(Edge.TOP, onHome = true))
        assertEquals(listOf(Action.CLOSE), d.addAction(Edge.TOP, Action.CLOSE).hook(Edge.TOP).actions)   // page back to default
        val c = d.setHookCard(Edge.TOP, Card(Type.GLANCE)).hook(Edge.TOP)
        assertEquals(Card(Type.GLANCE), c.card); assertTrue(c.actions.isEmpty())                       // hook cleared
        assertEquals(d, GestureDeck.parse(d.serialise()))
    }

    @Test fun requiredCardsAndWidgets() {
        val noTasks = n9.withCards(n9.cards.filter { it.type != Type.TASKS })
        assertEquals(listOf(Type.TASKS), noTasks.missing)
        assertEquals(n9, GestureDeck.parse(noTasks.serialise()))       // an invalid deck never loads
        val fixed = noTasks.setHookCard(Edge.TOP, Card(Type.TASKS))
        assertTrue(fixed.valid)
        assertEquals(0, n9.next(Type.WIDGETS))
        val w = n9.withCards(listOf(Card(Type.WIDGETS, 0)) + n9.cards).setHookCard(Edge.RIGHT, Card(Type.WIDGETS, 1))
        assertEquals(2, w.next(Type.WIDGETS))
        assertFalse(w.onDeck(Card(Type.WIDGETS, 1)))
        assertEquals(w, GestureDeck.parse(w.serialise()))
    }

    /** Home (2026-12-22): not there until added; several, each its own; no other card is limited by it. */
    @Test fun homeViewsAreAddedSeveralTimesAndNeverByDefault() {
        assertFalse(n9.placed(Type.HOME))
        assertFalse(n9.required(Type.HOME)); assertTrue(Type.HOME.multi)
        assertEquals(0, n9.next(Type.HOME))
        val d = n9.withCards(listOf(Card(Type.HOME, 0)) + n9.cards + Card(Type.HOME, 1) + Card(Type.WIDGETS, 0) + Card(Type.WIDGETS, 1))
            .setHookCard(Edge.LEFT, Card(Type.HOME, 2))
        assertTrue(d.valid)
        assertEquals("home#0,events,apps,tasks,home#1,widgets#0,widgets#1;|close;home#2|;|;|", d.serialise())
        assertEquals(d, GestureDeck.parse(d.serialise()))
        assertEquals(3, d.next(Type.HOME)); assertEquals(2, d.next(Type.WIDGETS))      // each type counts its own
        assertTrue(d.onDeck(Card(Type.HOME, 1))); assertFalse(d.onDeck(Card(Type.HOME, 2)))
        assertEquals(mapOf(Edge.LEFT to Card(Type.HOME, 2)), d.swipeOnly)
        assertEquals(Result.SwipeView(Card(Type.HOME, 2)), d.swipe(Edge.LEFT, onHome = true))
        // a Home view may be the only one beside the two that must be somewhere
        assertTrue(n9.withCards(listOf(Card(Type.HOME, 0))).setHookCard(Edge.BOTTOM, Card(Type.APPS)).setHookCard(Edge.TOP, Card(Type.TASKS)).valid)
        // the same card twice in a stored deck is once
        assertEquals(listOf(Card(Type.HOME, 1), Card(Type.APPS), Card(Type.TASKS)), GestureDeck.parse("home#1,apps,home#1,tasks;;;;").cards)
        assertEquals(Card(Type.HOME, 0), GestureDeck.parse("home,apps,tasks;;;;").cards.first())
    }

    /** Decks stored before there were Home views load as they were. */
    @Test fun olderStoredDecksStillLoad() {
        for (old in listOf("events,apps,tasks;|close;;;", "events,apps,tasks,widgets#0;|close;;;", "widgets#1,apps,tasks,glance;|status;widgets#0|;|back;events|torch+media",
            "apps;|close;;;tasks|", "events,apps,tasks;|close;glance|back+torch;;")) {
            val d = GestureDeck.parse(old)
            assertTrue(old, d.valid)
            assertFalse(old, d.placed(Type.HOME))
            assertEquals(old, old.substringBefore(';'), d.cards.joinToString(","))
            assertEquals(d, GestureDeck.parse(d.serialise()))
        }
        // one finger's cards under two fingers' hooks, a Home view on one of them
        val two = GestureDeck.withHooks(n9, "|close;home#0|;;")
        assertEquals(Card(Type.HOME, 0), two.hook(Edge.LEFT).card); assertEquals(n9.cards, two.cards)
    }

    @Test fun oneCardDoesNotLoop() {
        val d = n9.withCards(listOf(Card(Type.APPS))).setHookCard(Edge.BOTTOM, Card(Type.TASKS))
        assertFalse(d.loops); assertTrue(n9.loops)
    }

    @Test fun otherActionsGoAnywhereTogether() {
        val d = n9.addAction(Edge.LEFT, Action.MEDIA).addAction(Edge.LEFT, Action.CLOSE).setHookCard(Edge.LEFT, Card(Type.GLANCE))
        assertEquals(listOf(Action.MEDIA, Action.CLOSE), d.actions(Edge.LEFT, inApp = true))
        assertEquals(Card(Type.GLANCE), d.hook(Edge.LEFT).card)                                    // actions go with a card
        assertEquals(d, GestureDeck.parse(d.serialise()))
    }

    /** Back is alone on its hook, on any edge (2026-11-26, owner: Android's back swipe, made from the deck). */
    @Test fun backIsAloneOnItsHook() {
        for (e in Edge.entries) {
            val withCard = n9.setHookCard(e, Card(Type.GLANCE)).addAction(e, Action.MEDIA)
            val h = withCard.addAction(e, Action.BACK).hook(e)
            assertEquals(listOf(Action.BACK), h.actions); assertEquals(null, h.card)              // takes the hook over
        }
        val back = n9.addAction(Edge.RIGHT, Action.BACK)
        assertEquals(listOf(Action.MEDIA), back.addAction(Edge.RIGHT, Action.MEDIA).hook(Edge.RIGHT).actions)   // replaced
        val c = back.setHookCard(Edge.RIGHT, Card(Type.GLANCE)).hook(Edge.RIGHT)
        assertEquals(Card(Type.GLANCE), c.card); assertTrue(c.actions.isEmpty())                // a card clears it
        assertEquals(GestureDeck.Result.Nothing, back.swipe(Edge.RIGHT, onHome = true))         // on home: nothing
        assertEquals(back, GestureDeck.parse(back.serialise()))
        // an older deck with Back among other things: Back keeps the hook to itself
        val old = GestureDeck.parse("events,apps,tasks;|close;glance|back+torch;;")
        assertEquals(GestureDeck.Hook(null, listOf(Action.BACK)), old.hook(Edge.LEFT))
    }

    /** Shortcuts replace the swipe and are alone on their hook; actions go with cards and each other (2026-11-27). */
    @Test fun shortcutsAreAloneActionsCombine() {
        val shortcuts = Action.entries.filter { it.shortcut }.toSet()
        assertEquals(setOf(Action.STATUS, Action.BACK, Action.PREVIOUS, Action.LOCK, Action.SCREENSHOT, Action.TORCH, Action.SILENT), shortcuts)
        for (a in shortcuts - Action.STATUS) {
            val h = n9.setHookCard(Edge.LEFT, Card(Type.GLANCE)).addAction(Edge.LEFT, Action.MEDIA).addAction(Edge.LEFT, a).hook(Edge.LEFT)
            assertEquals(GestureDeck.Hook(null, listOf(a)), h)
            assertEquals(a, h.shortcut)
        }
        val torch = n9.addAction(Edge.LEFT, Action.TORCH)
        assertEquals(GestureDeck.Hook(null, listOf(Action.SILENT)), torch.addAction(Edge.LEFT, Action.SILENT).hook(Edge.LEFT))
        assertEquals(torch, GestureDeck.parse(torch.serialise()))
        val old = GestureDeck.parse("events,apps,tasks;|close;glance|torch+media;;")
        assertEquals(GestureDeck.Hook(null, listOf(Action.TORCH)), old.hook(Edge.LEFT))
    }

    /** Two and three fingers: their own hooks over one finger's cards; one finger's until set (2026-11-27). */
    @Test fun fingerHooksKeepTheCards() {
        val base = n9.addAction(Edge.RIGHT, Action.BACK)
        assertEquals(base, GestureDeck.withHooks(base, null))
        val two = base.addAction(Edge.LEFT, Action.TORCH).setHookCard(Edge.BOTTOM, Card(Type.GLANCE))
        val back = GestureDeck.withHooks(base, two.serialiseHooks())
        assertEquals(two, back)
        assertEquals(base.cards, back.cards)
        assertEquals(base.serialise(), base.cards.joinToString(",") + ";" + base.serialiseHooks())
        assertEquals(base.copy(hooks = emptyMap()), GestureDeck.withHooks(base, "garbage"))   // unreadable: no hooks
    }

    @Test fun homeSwipesParse() {
        val m = HomeSwipes.parse("apps.2.up=torch,tasks.3.left=status,apps.2.down=close,bad,apps.3.up=nope")
        assertEquals(mapOf("apps.2.up" to HomeTarget.Act(Action.TORCH), "tasks.3.left" to HomeTarget.Act(Action.STATUS)), m)
        assertEquals("apps.2.up", HomeSwipes.key(HomeSwipes.View.APPS, 2, HomeSwipes.Dir.UP))
    }

    /** Another phone (2026-12-28): Android's own list of open applications is always there, so ours may go. */
    @Test fun theTaskListMayGoWhereAndroidHasItsOwn() {
        val phone = GestureDeck.parse(null, needTasks = false)
        assertEquals(n9.cards, phone.cards)
        val without = phone.withCards(phone.cards.filter { it.type != Type.TASKS })
        assertTrue(without.valid); assertFalse(without.required(Type.TASKS)); assertTrue(without.required(Type.APPS))
        assertEquals(without, GestureDeck.parse(without.serialise(), needTasks = false))
        assertFalse("Applications stay", without.withCards(without.cards.filter { it.type != Type.APPS }).valid)
        // that setup restored on the ROM: the task list comes back, and nothing else changes
        val rom = GestureDeck.parse(without.serialise())
        assertTrue(rom.valid); assertTrue(rom.placed(Type.TASKS))
        assertEquals(without.cards, rom.cards.filter { it.type != Type.TASKS })
    }
}
