package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Edge
import com.bompotis.etesian.launcher.GestureDeck.Type
import com.bompotis.etesian.launcher.SmartspacerPaging.Companion.LEFT
import com.bompotis.etesian.launcher.SmartspacerPaging.Companion.RIGHT
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Smartspacer home view: its card on the deck ([GestureDeck], [DeckEditor]) and its panel kept with the row ([SmartspacerPaging]). */
class SmartspacerTest {
    private val n9 = GestureDeck.N9
    private val s = Card(Type.SMARTSPACER)
    private val g = Card(Type.GLANCE)

    // ------------------------------------------------------------ the deck

    @Test fun aFreshPhoneAndAnOldDeckHaveNoSmartspacerView() {
        assertFalse(n9.placed(Type.SMARTSPACER))
        for (old in listOf("events,apps,tasks;|close;|;|;|", "glance,events,apps,tasks,widgets#0,home#1;|close;glance|;|;apps|")) {
            val d = GestureDeck.parse(old)
            assertFalse(d.placed(Type.SMARTSPACER))
            assertEquals("an old deck is stored again as it was", old, d.serialise())
        }
    }

    @Test fun glanceAndSmartspacerAreOnTheDeckTogetherAndStoredSo() {
        val d = n9.withCards(listOf(s, g) + n9.cards)
        assertTrue(d.valid)
        assertEquals("smartspacer,glance,events,apps,tasks;|close;|;|;|", d.serialise())
        assertEquals(d, GestureDeck.parse(d.serialise()))
        // a deck stored before Smartspacer was always first: read with it first, Glance after it
        assertEquals(listOf(Type.SMARTSPACER, Type.GLANCE, Type.EVENTS, Type.APPS, Type.TASKS),
            GestureDeck.parse("glance,smartspacer,events,apps,tasks;|close;|;|;|").cards.map { it.type })
    }

    @Test fun smartspacerIsOnTheDeckOnceOnly() {
        assertFalse(Type.SMARTSPACER.multi)
        val twice = GestureDeck.parse("smartspacer,events,smartspacer,apps,tasks,smartspacer#2;|close;;;")
        assertEquals(1, twice.cards.count { it.type == Type.SMARTSPACER })
        assertEquals("smartspacer", s.toString())
    }

    @Test fun theTrayOffersSmartspacerOnlyWhenInstalledAndNotYetThere() {
        for (swipes in listOf(true, false)) {
            assertFalse(Type.SMARTSPACER in DeckEditor.tray(n9, glance = true, swipes = swipes, smartspacer = false))
            assertEquals("each of the two only with its own application", listOf(Type.WIDGETS, Type.HOME, Type.SMARTSPACER),
                DeckEditor.tray(n9, glance = false, swipes = swipes, smartspacer = true))
            assertEquals(listOf(Type.WIDGETS, Type.GLANCE, Type.HOME, Type.SMARTSPACER), DeckEditor.tray(n9, glance = true, swipes = swipes, smartspacer = true))
            val withGlance = n9.withCards(n9.cards + g)
            assertTrue("Glance on the deck does not take Smartspacer away", Type.SMARTSPACER in DeckEditor.tray(withGlance, glance = true, swipes = swipes, smartspacer = true))
            val withSmartspacer = n9.withCards(n9.cards + s)
            assertTrue("nor Smartspacer Glance", Type.GLANCE in DeckEditor.tray(withSmartspacer, glance = true, swipes = swipes, smartspacer = true))
            assertFalse("once only", Type.SMARTSPACER in DeckEditor.tray(withSmartspacer, glance = true, swipes = swipes, smartspacer = true))
            val both = n9.withCards(n9.cards + g + s)
            assertEquals(listOf(Type.WIDGETS, Type.HOME), DeckEditor.tray(both, glance = true, swipes = swipes, smartspacer = true))
        }
    }

    @Test fun withoutSmartspacerItsViewIsNotShownAndTheOthersStay() {
        val d = n9.withCards(listOf(g, s) + n9.cards).setHookCard(Edge.BOTTOM, s)
        assertEquals("installed: as stored", d, Smartspacer.only(d, here = true))
        val shown = Smartspacer.only(d, here = false)
        assertEquals(listOf(Type.GLANCE, Type.EVENTS, Type.APPS, Type.TASKS), shown.cards.map { it.type })
        assertTrue(shown.hook(Edge.BOTTOM).empty)
        assertTrue(shown.valid)
        assertEquals("the stored deck keeps the card for when Smartspacer is back", "glance,smartspacer,events,apps,tasks;|close;|;|;smartspacer|", d.serialise())
        // a swipe-only Smartspacer view goes with it too, and its hook's actions stay
        val onHook = n9.setHookCard(Edge.TOP, s)
        assertEquals(n9, Smartspacer.only(onHook, here = false))
    }

    @Test fun theViewSaysWhatSmartspacerStillNeeds() {
        assertEquals(Smartspacer.Need.SETUP, Smartspacer.need(never = true, overlay = false))
        assertEquals(Smartspacer.Need.SETUP, Smartspacer.need(never = true, overlay = true))
        assertEquals(Smartspacer.Need.PERMISSION, Smartspacer.need(never = false, overlay = false))
        assertEquals(Smartspacer.Need.READY, Smartspacer.need(never = false, overlay = true))
        assertEquals("", Smartspacer.Need.READY.line)
        for (n in Smartspacer.Need.entries - Smartspacer.Need.READY) assertTrue(n.line.isNotBlank() && '\n' !in n.line)
    }

    // ------------------------------------------------------------ the panel and the row

    private class FakePanel : SmartspacerPaging.Panel {
        val calls = ArrayList<String>()
        override var side: Int? = LEFT
        override fun attach(side: Int) { calls += "attach $side" }
        override fun startScroll() { calls += "start" }
        override fun scroll(progress: Float) { calls += "scroll $progress" }
        override fun endScroll() { calls += "end" }
        override fun open() { calls += "open" }
        override fun close() { calls += "close" }
        fun take() = calls.toList().also { calls.clear() }
    }

    private class FakeRow : SmartspacerPaging.Row {
        val calls = ArrayList<String>()
        override fun follow(position: Float, settled: Boolean) { calls += "$position $settled" }
    }

    /** Events, Applications, Task list, Smartspacer: Smartspacer is right of the task list and (round the end) left of Events. */
    private fun paging(panel: FakePanel = FakePanel(), row: FakeRow = FakeRow()) =
        Triple(SmartspacerPaging(panel, row).apply { index = 3; count = 4 }, panel, row)

    @Test fun howMuchOfTheViewShows() {
        val (p, _, _) = paging()
        assertEquals(0f, p.shown(1f)); assertEquals(1f, p.shown(3f)); assertEquals(0.25f, p.shown(2.25f)); assertEquals(0.5f, p.shown(-0.5f))
        assertEquals(0.5f, p.shown(3.5f))
    }

    @Test fun aSwipeFromTheViewAfterItBringsThePanelInFromTheLeftWithTheFinger() {
        val (p, panel, row) = paging()
        // from Events (0) the row is dragged towards -1, which is Smartspacer (3)
        p.rowMoved(-0.25f); p.rowMoved(-0.5f)
        assertEquals(listOf("start", "scroll 0.25", "scroll 0.5"), panel.take())
        // held there: nothing ends
        p.rowMoved(-0.5f)
        assertEquals(listOf("scroll 0.5"), panel.take())
        p.rowMoved(-1f); p.rowSettled(3)
        assertEquals(listOf("scroll 1.0", "scroll 1.0", "end"), panel.take())
        assertTrue(p.open)
        // what the panel still says about those moves does not pull the row back; once it rests open, a finger on it does
        assertFalse(p.panelMoved(0.5f))
        assertTrue("the row moved itself", row.calls.isEmpty())
        assertTrue(p.panelMoved(1f)); assertTrue(p.panelMoved(0.5f))
        assertEquals(listOf("3.0 false", "3.5 false"), row.calls)
    }

    @Test fun letGoEarlyThePanelGoesBackWithTheRow() {
        val (p, panel, _) = paging()
        p.rowMoved(-0.5f); p.rowMoved(-0.125f); p.rowMoved(0f); p.rowSettled(0)
        // (resting on Events, the view after Smartspacer: the panel stays ready for the left)
        assertEquals(listOf("start", "scroll 0.5", "scroll 0.125", "scroll 0.0", "end", "attach $LEFT"), panel.take())
        assertFalse(p.open)
        // what the panel says while it shuts is not a finger on it
        assertFalse(p.panelMoved(0.1f)); assertFalse(p.panelMoved(0f))
    }

    @Test fun restingBesideSmartspacerThePanelIsMadeReadyForThatSide() {
        val (p, panel, _) = paging()
        p.rowSettled(2); assertEquals(listOf("attach $RIGHT"), panel.take())
        p.rowSettled(0); assertEquals(listOf("attach $LEFT"), panel.take())
        p.rowSettled(1); assertEquals(emptyList<String>(), panel.take())
    }

    @Test fun aSwipeFromTheViewBeforeItBringsThePanelInFromTheRightThenThePageIsPutTheRightWayRound() {
        val (p, panel, row) = paging(FakePanel().apply { side = RIGHT })
        p.rowMoved(2.5f); p.rowMoved(3f); p.rowSettled(3)
        // no scroll end before the change of side (Smartspacer does not survive that)
        assertEquals(listOf("start", "scroll 0.5", "scroll 1.0", "scroll 1.0", "attach $LEFT"), panel.take())
        assertTrue(p.open)
        // the old panel's last words move nothing
        assertFalse(p.panelMoved(0.9f))
        panel.side = LEFT; p.panelAttached()
        assertEquals(listOf("open"), panel.take())
        // a new panel says "away" once before it opens: not a finger
        assertFalse(p.panelMoved(0f)); assertTrue(p.panelMoved(1f))
        assertEquals(listOf("3.0 false"), row.calls)
    }

    @Test fun fromTheOtherSideThePanelWaitsAndOpensWhenTheRowRests() {
        // attached for the left, but the finger comes from the task list (Smartspacer on the right)
        val (p, panel, _) = paging()
        p.rowMoved(2.5f); p.rowMoved(3f)
        assertEquals(listOf("open"), panel.take())
        p.rowSettled(3)
        assertEquals(emptyList<String>(), panel.take())
        assertTrue(p.open)
    }

    @Test fun aFingerOnThePanelTakesTheRowAlongToTheNextView() {
        val (p, panel, row) = paging()
        p.rowMoved(3f); p.rowSettled(3); panel.take()
        assertFalse(p.panelMoved(0f)); assertTrue(p.panelMoved(1f))
        row.calls.clear()
        assertTrue(p.panelMoved(0.75f)); assertTrue(p.panelMoved(0.25f))
        assertEquals(listOf("3.25 false", "3.75 false"), row.calls)
        assertTrue(p.panelMoved(0f))
        assertEquals("3.25 false, 3.75 false, 0.0 true", row.calls.joinToString())
        assertFalse(p.open)
        // the row put there by the panel tells the panel nothing
        assertEquals(emptyList<String>(), panel.take())
        // let go half way, it comes back
        p.rowMoved(3f); p.rowSettled(3); p.panelMoved(1f); row.calls.clear()
        p.panelMoved(0.5f); p.panelMoved(1f)
        assertEquals(listOf("3.5 false", "3.0 false"), row.calls)
        assertTrue(p.open)
    }

    @Test fun leavingWithoutAFingerShutsThePanelAtOnce() {
        val (p, panel, row) = paging()
        p.rowMoved(3f); p.rowSettled(3); p.panelMoved(1f); panel.take(); row.calls.clear()
        // Home: the row is put on Applications
        p.rowMoved(1f); p.rowSettled(1)
        assertEquals(listOf("close"), panel.take())
        assertFalse(p.open)
        // its old words (still open) do not pull the row back
        assertFalse(p.panelMoved(1f)); assertFalse(p.panelMoved(0f))
        assertTrue(row.calls.isEmpty())
    }

    @Test fun shownAtOnceThePanelOpensFromTheLeft() {
        val (p, panel, _) = paging(FakePanel().apply { side = RIGHT })
        p.rowMoved(3f)
        assertEquals(listOf("attach $LEFT"), panel.take())
        panel.side = LEFT; p.panelAttached()
        assertEquals(listOf("open"), panel.take())
    }

    @Test fun noPanelNothingIsAskedOfItAndAPanelThatComesLaterOpensOnItsView() {
        val (p, panel, _) = paging(FakePanel().apply { side = null })
        p.rowMoved(2.5f)
        assertEquals(emptyList<String>(), panel.take())
        p.rowMoved(3f); p.rowSettled(3); panel.take()
        panel.side = LEFT; p.panelAttached()
        assertEquals(listOf("open"), panel.take())
        p.panelGone()
        assertFalse(p.open)
    }

    @Test fun notInTheRowNothingHappens() {
        val panel = FakePanel(); val row = FakeRow()
        val p = SmartspacerPaging(panel, row)
        p.rowMoved(0.5f); p.rowSettled(0); assertFalse(p.panelMoved(0.5f))
        assertTrue(panel.calls.isEmpty() && row.calls.isEmpty())
        assertEquals(0f, p.shown(0f))
    }

    // ------------------------------------------------------------ no loop while Smartspacer is a home view

    @Test fun theViewsDoNotLoopWhileSmartspacerIsAmongThem() {
        assertTrue(n9.loops)
        val with = n9.withCards(listOf(s) + n9.cards)
        assertFalse(with.loops)
        assertFalse("with Glance too", n9.withCards(listOf(s, g) + n9.cards).loops)
        assertTrue("Glance alone changes nothing", n9.withCards(listOf(g) + n9.cards).loops)
        // taken out, the loop is back; nothing about it is stored
        assertTrue(with.withCards(with.cards - s).loops)
        assertEquals("smartspacer,events,apps,tasks;|close;|;|;|", with.serialise())
        // on a swipe alone it is not a home view: the row loops
        assertTrue(n9.setHookCard(Edge.BOTTOM, s).loops)
        // Smartspacer not installed: its card is not shown, and the views loop as they did
        assertTrue(Smartspacer.only(GestureDeck.parse("events,smartspacer,apps,tasks;|close;|;|;|"), here = false).loops)
        assertFalse(Smartspacer.only(GestureDeck.parse("events,smartspacer,apps,tasks;|close;|;|;|"), here = true).loops)
    }

    @Test fun theEditorSaysTheViewsDoNotLoop() {
        assertEquals("While Smartspacer is here the views do not loop.", DeckEditor.SMARTSPACER_NO_LOOP)
        assertEquals("${DeckEditor.SMARTSPACER_FIRST} ${DeckEditor.SMARTSPACER_NO_LOOP}", DeckEditor.firstNote(listOf(s) + n9.cards))
        assertEquals("in the hand it is not here yet", DeckEditor.SMARTSPACER_FIRST, DeckEditor.firstNote(n9.cards, dragged = s))
        assertEquals("one view alone never looped", DeckEditor.SMARTSPACER_FIRST, DeckEditor.firstNote(listOf(s)))
        assertEquals(null, DeckEditor.firstNote(n9.cards))
    }

    /** Smartspacer, Events, Applications, Task list, and no loop: nothing is left of Smartspacer or right of the task list. */
    private fun ends(panel: FakePanel = FakePanel(), row: FakeRow = FakeRow()) =
        Triple(SmartspacerPaging(panel, row).apply { index = 0; count = 4; loops = false }, panel, row)

    @Test fun withoutALoopTheLastViewIsNotBesideSmartspacer() {
        val (p, panel, _) = ends()
        assertEquals(1f, p.shown(0f)); assertEquals(0.5f, p.shown(0.5f)); assertEquals(0f, p.shown(1f))
        assertEquals("the last view, and past it", 0f, p.shown(3f)); assertEquals(0f, p.shown(3.5f))
        // the row on the last view, and held against its end: the panel hears nothing, and is not made ready for the right
        p.rowSettled(3); p.rowMoved(3f); p.rowMoved(3f); p.rowSettled(3)
        assertEquals(emptyList<String>(), panel.take())
        assertFalse(p.open)
        // beside Smartspacer (Events) it is ready from the left, as ever
        p.rowSettled(1); assertEquals(listOf("attach $LEFT"), panel.take())
    }

    @Test fun withoutALoopTheStartEdgeWorksAsBefore() {
        val (p, panel, row) = ends()
        // from Events the row is dragged back to Smartspacer: the panel comes in from the left with the finger
        p.rowMoved(0.75f); p.rowMoved(0.5f); p.rowMoved(0f); p.rowSettled(0)
        assertEquals(listOf("start", "scroll 0.25", "scroll 0.5", "scroll 1.0", "scroll 1.0", "end"), panel.take())
        assertTrue(p.open)
        // a finger on the panel takes it away to the left, on to Events: the only way out
        assertTrue(p.panelMoved(1f)); row.calls.clear()
        assertTrue(p.panelMoved(0.75f)); assertTrue(p.panelMoved(0f))
        assertEquals(listOf("0.25 false", "1.0 true"), row.calls)
        assertFalse(p.open)
    }

    @Test fun withTwoViewsAndNoLoopThePanelIsReadyFromTheLeftOnly() {
        val panel = FakePanel(); val row = FakeRow()
        val p = SmartspacerPaging(panel, row).apply { index = 0; count = 2; loops = false }
        p.rowSettled(1); assertEquals(listOf("attach $LEFT"), panel.take())
        p.rowMoved(0.5f); assertEquals(listOf("start", "scroll 0.5"), panel.take())
    }
}
