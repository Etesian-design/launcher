package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.GestureDeck.Type

/**
 * What Etesian settings → Home screen and gestures offers in each edition (2026-12-22, owner). The ROM owns the system
 * gestures, so its page is the whole gesture deck: the views, the four edge swipes, their actions and shortcuts, two
 * and three fingers. The standalone app, on another system, has the views only: there a swipe over an application is
 * the accessibility service's ([GestureService]: the sides to the task list, the top closes), with nothing to set, so
 * the page shows the deck without its hooks and a row that says whether that service is on.
 */
object DeckEditor {
    /**
     * [views]: the deck's cards (add, remove, reorder). [swipes]: the edge hooks, with the palette's actions and
     * shortcuts and the two and three finger decks. [swipeDistance]: how far a swipe must go to leave an application.
     * [homeSwipes]: two and three finger swipes inside a view. [serviceRow]: the accessibility service's row.
     */
    data class Parts(val views: Boolean, val swipes: Boolean, val swipeDistance: Boolean, val homeSwipes: Boolean, val serviceRow: Boolean)

    fun parts(rom: Boolean) = Parts(views = true, swipes = rom, swipeDistance = rom, homeSwipes = rom, serviceRow = !rom)

    private val HOOKS = GestureDeck.Edge.entries.map { "hook:${it.id}" }

    /** Where a card may be sent ([GestureDeckView]'s zones): the deck, the hooks where there are any, and out. */
    fun zones(swipes: Boolean) = listOf("deck") + (if (swipes) HOOKS else emptyList()) + "tray"

    /**
     * The cards offered to add: Widgets and Home always (each one is a new screen), Glance news only with Glance and Smartspacer
     * only with Smartspacer (both may be on the deck, each once), Application only in the ROM ([Offered.appPanes]), the others while not in use. With hooks a card on one is in use; without them only the deck counts, so a view that
     * a restored setup has on a swipe alone can still be put on the home screen.
     */
    fun tray(deck: GestureDeck, glance: Boolean, swipes: Boolean, smartspacer: Boolean = false, apps: Boolean = false) = Type.entries.filter { t ->
        (t.multi || if (swipes) !deck.placed(t) else deck.cards.none { it.type == t }) && (t != Type.GLANCE || glance) &&
            (t != Type.SMARTSPACER || smartspacer) && (t != Type.APP || apps)
    }

    /** Why Smartspacer's card goes first and stays there: shown while it is on the deck or being dragged ([firstNote]). */
    const val SMARTSPACER_FIRST = "Smartspacer is always the first view. Its page can only be left by swiping one way, so it sits at the start."

    /** A card that is always the first home view: Smartspacer's (2026-12-23, owner). It can be taken out, not moved. */
    fun first(c: GestureDeck.Card) = c.type == Type.SMARTSPACER

    /**
     * The home views after [c] is dropped among [cards] (the deck without [c]) at [at], the end if null. Smartspacer
     * lands first wherever it is dropped; no other card goes in front of it: one dropped before it lands second.
     */
    fun place(cards: List<GestureDeck.Card>, c: GestureDeck.Card, at: Int?): List<GestureDeck.Card> {
        return GestureDeck.smartspacerFirst(cards.toMutableList().apply { add(slot(cards, c, at), c) })
    }

    /** Where among [cards] (the deck without [c]) a drop of [c] at [at] lands: [place]'s rule, and where the gap opens. */
    fun slot(cards: List<GestureDeck.Card>, c: GestureDeck.Card, at: Int?): Int {
        val least = if (!first(c) && cards.firstOrNull()?.let(::first) == true) 1 else 0
        return if (first(c)) 0 else (at ?: cards.size).coerceIn(least, cards.size)
    }

    /**
     * How far each of the deck's cards moves aside while a card is held over slot [slot] (counted without it): the
     * row as it will be after the drop. [lefts]: the cards' left edges now, all one [width] wide, [step] from one to
     * the next. [from]: the held card's own place on the deck (it goes to the gap), or -1 for a new one: then the gap
     * opens in the middle of the [room] the row has free, or to the right when it has none.
     */
    fun aside(lefts: List<Int>, from: Int, slot: Int, step: Int, room: Int): List<Int> {
        if (from >= 0) return lefts.indices.map { i ->
            val to = if (i == from) slot else (if (i < from) i else i - 1).let { r -> if (r < slot) r else r + 1 }
            lefts[to.coerceIn(0, lefts.lastIndex)] - lefts[i]
        }
        val before = if (room >= step) step / 2 else 0
        return lefts.indices.map { i -> if (i < slot) -before else step - before }
    }

    /** Whether a card on the deck may be given another place on it: all but the one that is always first. */
    fun movable(c: GestureDeck.Card) = !first(c)

    /** What Smartspacer among the home views does to the row ([GestureDeck.loops]): said after [SMARTSPACER_FIRST]. */
    const val SMARTSPACER_NO_LOOP = "While Smartspacer is here the views do not loop."

    /**
     * The line under the deck: [SMARTSPACER_FIRST] while Smartspacer is among [cards] or is the card being [dragged],
     * and [SMARTSPACER_NO_LOOP] while it is among them (with a view beside it: one alone never loops).
     */
    fun firstNote(cards: List<GestureDeck.Card>, dragged: GestureDeck.Card? = null) = when {
        cards.any(::first) -> if (cards.size > 1) "$SMARTSPACER_FIRST $SMARTSPACER_NO_LOOP" else SMARTSPACER_FIRST
        dragged?.let(::first) == true -> SMARTSPACER_FIRST
        else -> null
    }

    /** The service row's line under its title. */
    fun serviceSummary(on: Boolean) =
        if (on) "On: swipe in from the left or right edge of an application for the task list, down from the top to close it"
        else "Off: swiping an application away needs the accessibility service “Etesian swipe gestures”. Tap to open Android's accessibility settings"
}
