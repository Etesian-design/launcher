package com.bompotis.etesian.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Choosing what a home gesture does ([HomeTarget]), for the settings rows of [HomeSwipes] and [HomeGestures]: the N9
 * sheet with Nothing, the deck's actions and shortcuts, and the places to open; a view and an application are picked
 * from a second sheet (the applications as the toolbar's button settings list them: every launcher entry, by name).
 */
object HomeTargetPicker {

    /** A row's summary: what is chosen. */
    fun title(ctx: Context, t: HomeTarget?): String = when (t) {
        null -> "Nothing"
        is HomeTarget.Act -> t.action.title
        is HomeTarget.View -> "Open " + name(ctx, t.card)
        HomeTarget.Search -> "Open search"
        HomeTarget.Settings -> "Open Etesian settings"
        is HomeTarget.App -> "Open " + (runCatching {
            val pm = ctx.packageManager
            pm.getActivityInfo(ComponentName.unflattenFromString(t.component)!!, 0).loadLabel(pm).toString()
        }.getOrNull() ?: "an application")
    }

    /** As the deck names its cards: the Widgets views by number. */
    private fun name(ctx: Context, c: GestureDeck.Card) = if (c.type == GestureDeck.Type.APP) AppPanes.title(ctx, c.variant) else c.type.title + if (c.type.multi) " ${c.variant + 1}" else ""

    /**
     * The actions offered: all of [HomeSwipes.CHOICES] in the ROM; in the standalone app, on another system, only
     * those it may do there ([Offered.homeActions]: Torch and Play / pause, and what the user has allowed).
     */
    private fun actions(ctx: Context) = Offered.homeActions(Capabilities.of(ctx))

    fun show(ctx: Context, title: String, label: String, done: (HomeTarget?) -> Unit) {
        val items = mutableListOf(N9Sheet.Item("Nothing") { done(null) })
        actions(ctx).mapTo(items) { a -> N9Sheet.Item(a.title) { done(HomeTarget.Act(a)) } }
        items += N9Sheet.Item("Open a view", "Events, Applications, Task list…") { views(ctx, title, done) }
        items += N9Sheet.Item("Open search") { done(HomeTarget.Search) }
        items += N9Sheet.Item("Open Etesian settings") { done(HomeTarget.Settings) }
        items += N9Sheet.Item("Open an application", "Choose which") { apps(ctx, title, done) }
        N9Sheet.show(ctx, items, title = title, label = label)
    }

    /** The views there are: the deck's cards, then those only an edge swipe opens. */
    private fun views(ctx: Context, title: String, done: (HomeTarget?) -> Unit) {
        val deck = Prefs.gestureDeck(ctx)
        val cards = (deck.cards + deck.swipeOnly.values).distinct()
        N9Sheet.show(ctx, cards.map { c -> N9Sheet.Item(name(ctx, c)) { done(HomeTarget.View(c)) } },
            title = "$title: open a view", label = "Views")
    }

    private fun apps(ctx: Context, title: String, done: (HomeTarget?) -> Unit) {
        val pm = ctx.packageManager
        val apps = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
            .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name) to it.loadLabel(pm).toString() }
            .filter { HomeTarget.of(HomeTarget.App(it.first.flattenToString()).id) != null }
            .sortedBy { it.second.lowercase() }
        N9Sheet.show(ctx, apps.map { (cn, name) -> N9Sheet.Item(name) { done(HomeTarget.App(cn.flattenToString())) } },
            title = "$title: open an application", label = "Applications")
    }
}
