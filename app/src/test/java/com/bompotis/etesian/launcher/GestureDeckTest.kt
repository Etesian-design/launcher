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
        assertEquals(0, n9.nextWidgets())
        val w = n9.withCards(listOf(Card(Type.WIDGETS, 0)) + n9.cards).setHookCard(Edge.RIGHT, Card(Type.WIDGETS, 1))
        assertEquals(2, w.nextWidgets())
        assertFalse(w.onDeck(Card(Type.WIDGETS, 1)))
        assertEquals(w, GestureDeck.parse(w.serialise()))
    }

    @Test fun oneCardDoesNotLoop() {
        val d = n9.withCards(listOf(Card(Type.APPS))).setHookCard(Edge.BOTTOM, Card(Type.TASKS))
        assertFalse(d.loops); assertTrue(n9.loops)
    }

    @Test fun backAndOtherActionsGoAnywhere() {
        val d = n9.addAction(Edge.LEFT, Action.BACK).addAction(Edge.LEFT, Action.CLOSE)
        assertEquals(listOf(Action.BACK, Action.CLOSE), d.actions(Edge.LEFT, inApp = true))
        assertEquals(d, GestureDeck.parse(d.serialise()))
    }
}
