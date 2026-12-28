package com.bompotis.etesian.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import android.widget.Toast

/**
 * Applications' own shortcuts on the Home views ([HomePane.Kind.SHORTCUT]). Android gives them to the default home app
 * only, and keeps one that an application made while it runs for as long as the home app says it is pinned ([keep]).
 */
internal object HomeShortcuts {
    private val me = android.os.Process.myUserHandle()
    private fun la(ctx: Context) = ctx.getSystemService(LauncherApps::class.java)

    fun allowed(ctx: Context) = runCatching { la(ctx).hasShortcutHostPermission() }.getOrDefault(false)

    private fun query(ctx: Context, flags: Int, set: LauncherApps.ShortcutQuery.() -> Unit = {}): List<ShortcutInfo> = runCatching {
        la(ctx).getShortcuts(LauncherApps.ShortcutQuery().setQueryFlags(flags).apply(set), me)
    }.getOrNull().orEmpty()

    /** Everything the applications offer now. */
    fun offered(ctx: Context): List<ShortcutInfo> =
        query(ctx, LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC)
            .filter { it.isEnabled && name(it).isNotEmpty() }
            .sortedWith(compareBy<ShortcutInfo> { !it.isDeclaredInManifest }.thenBy { it.rank })

    /** Shortcuts an application asks the user about first (a contact to call, a folder to open). */
    fun setups(ctx: Context): List<LauncherActivityInfo> =
        runCatching { la(ctx).getShortcutConfigActivityList(null, me) }.getOrNull().orEmpty()

    fun name(i: ShortcutInfo) = (i.shortLabel ?: i.longLabel)?.toString()?.trim().orEmpty()

    fun find(ctx: Context, pkg: String, id: String): ShortcutInfo? = query(ctx, LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or
        LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC or LauncherApps.ShortcutQuery.FLAG_MATCH_PINNED) {
        setPackage(pkg); setShortcutIds(listOf(id))
    }.firstOrNull()

    /** Tells Android which of [pkg]'s shortcuts are on the Home views: all of them, each time. */
    fun keep(ctx: Context, pkg: String) {
        val ids = ctx.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE).all.filterKeys(HomePane::isKey).values
            .flatMap { HomePane.parse(it as? String).items }.filter { it.pkg == pkg }.mapNotNull { it.shortcut }.distinct()
        runCatching { la(ctx).pinShortcuts(pkg, ids, me) }
    }

    /** The shortcut's picture in the icons' shape, its application small on the corner; the application's own without one. */
    fun icon(ctx: Context, info: ShortcutInfo?, pkg: String, px: Int): Bitmap? {
        val app = AppRepository.iconFor(ctx, pkg)
        val own = info?.let { i -> runCatching { la(ctx).getShortcutIconDrawable(i, ctx.resources.displayMetrics.densityDpi) }.getOrNull() } ?: return app
        val out = IconFactory.render(own, px).copy(Bitmap.Config.ARGB_8888, true)
        if (app != null) {
            val s = px * 0.4f
            Canvas(out).drawBitmap(app, null, RectF(px - s, px - s, px.toFloat(), px.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        }
        return out
    }

    fun start(ctx: Context, pkg: String, id: String, from: View) {
        val icon = from.findViewWithTag<View>("icon") ?: from
        val at = IntArray(2).also { icon.getLocationOnScreen(it) }
        runCatching {
            la(ctx).startShortcut(pkg, id, Rect(at[0], at[1], at[0] + icon.width, at[1] + icon.height),
                ActivityOptions.makeScaleUpAnimation(icon, 0, 0, icon.width, icon.height).toBundle(), me)
        }.onSuccess { RunningApps.touch(ctx, pkg) }.onFailure {
            Toast.makeText(ctx, if (allowed(ctx)) "The application no longer has this shortcut" else "Shortcuts open while Etesian is the home app", Toast.LENGTH_SHORT).show()
        }
    }
}

/** Something put on a Home view from elsewhere: the application menu, an application's own request ([PinItemActivity]). */
internal object HomeAdd {
    /** The Home views there are, in the deck's order. */
    fun views(ctx: Context): List<Int> = Prefs.gestureDeck(ctx).let { it.cards + it.swipeOnly.values }
        .filter { it.type == GestureDeck.Type.HOME }.map { it.variant }.distinct()

    /** [make] on the view [variant]; false: no room there. */
    fun on(ctx: Context, variant: Int, make: (HomePane.Pane, HomePane.Board) -> HomePane.Pane?): Boolean {
        val grid = HomePanePage.grids[variant] ?: HomePane.Grid(Prefs.gridColumns(ctx), 5)
        val pane = HomePane.load(ctx, variant)
        val next = make(pane, HomePane.Board(grid, pane.items.filter { it.kind != HomePane.Kind.OTHER }.map { it.id }.toSet())) ?: return false
        HomePane.save(ctx, variant, next)
        HomePanePage.changed(variant)
        return true
    }

    /** An application on the first Home view with room for it. */
    fun app(ctx: Context, component: String) {
        val done = views(ctx).any { v -> on(ctx, v) { p, b -> p.addApp(component, b) } }
        Toast.makeText(ctx, if (done) "Added to Home view" else "No room on the Home views", Toast.LENGTH_SHORT).show()
    }
}
