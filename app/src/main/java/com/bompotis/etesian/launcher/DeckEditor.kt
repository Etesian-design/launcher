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
     * only with Smartspacer (both may be on the deck, each once), the others while not in use. With hooks a card on one is in use; without them only the deck counts, so a view that
     * a restored setup has on a swipe alone can still be put on the home screen.
     */
    fun tray(deck: GestureDeck, glance: Boolean, swipes: Boolean, smartspacer: Boolean = false) = Type.entries.filter { t ->
        (t.multi || if (swipes) !deck.placed(t) else deck.cards.none { it.type == t }) && (t != Type.GLANCE || glance) &&
            (t != Type.SMARTSPACER || smartspacer)
    }

    /** The service row's line under its title. */
    fun serviceSummary(on: Boolean) =
        if (on) "On: swipe in from the left or right edge of an application for the task list, down from the top to close it"
        else "Off: swiping an application away needs the accessibility service “Etesian swipe gestures”. Tap to open Android's accessibility settings"
}
