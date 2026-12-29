package com.bompotis.etesian.launcher

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import kotlin.math.roundToInt

/**
 * Applications as home views (2026-12-29, owner; Sailfish's partner space): an Application card on the gesture deck
 * ([GestureDeck.Type.APP]) is one application with a view of its own ([AppPanePage]).
 *
 * - In the row it stands a little back, whole and with a border round it; swiping goes on to the next view.
 * - A tap brings it forward: its window grows to the whole screen, and from then on it is an open application.
 * - Swiped away from the left or right edge, it goes back into its view and the row moves on to the view on that side,
 *   whatever that edge's hook has (platform WindowDrag). From the bottom it goes back into its view and stays there.
 * - It is not in the task list, and opening it from the Applications view goes to its view first.
 *
 * ROM only: it needs the system's tasks and gestures. Which application a card is: "app_pane_<variant>", a launcher
 * activity as "package/class". The rules here are plain values (no Android: the unit tests use them as they are).
 */
object AppPanes {
    /** How big the application stands in its view, of the whole screen. */
    const val SCALE = 0.86f
    /** The corners of the standing application, in px: platform RestoreTransition's zoom starts with the same. */
    const val CORNER = 24f
    /** How far into a sideways swipe the application has gone all the way back, of the screen's width. */
    private const val BACK_BY = 0.3f

    private const val KEY = "app_pane_"
    fun key(variant: Int) = "$KEY$variant"

    /** The applications chosen, by variant, for the cards [d] has. */
    fun chosen(ctx: Context, d: GestureDeck = Prefs.gestureDeck(ctx)): Map<Int, String> {
        val variants = d.cards.filter { it.type == GestureDeck.Type.APP }.map { it.variant }
        if (variants.isEmpty()) return emptyMap()
        val p = Prefs.of(ctx)
        return variants.mapNotNull { v -> p.getString(key(v), null)?.let { v to it } }.toMap()
    }

    fun component(ctx: Context, variant: Int): String? = Prefs.of(ctx).getString(key(variant), null)
    fun choose(ctx: Context, variant: Int, component: String) = Prefs.of(ctx).edit().putString(key(variant), component).apply()

    /** The name under a card: the application's, or the card's own while there is none. */
    fun title(ctx: Context, variant: Int): String = component(ctx, variant)?.let { label(ctx, it) } ?: GestureDeck.Type.APP.title

    private fun label(ctx: Context, component: String): String? = runCatching {
        ctx.packageManager.getActivityInfo(ComponentName.unflattenFromString(component)!!, 0).loadLabel(ctx.packageManager).toString()
    }.getOrNull()

    /** Still installed and enabled: a card whose application is gone has no view (it stays stored). */
    fun here(ctx: Context, component: String): Boolean = label(ctx, component) != null

    /** A card's number: never one used before while the page is open, so Undo brings back the application it was. */
    fun next(d: GestureDeck, stored: Set<String>): Int {
        val used = d.cards.filter { it.type == GestureDeck.Type.APP }.map { it.variant } +
            stored.mapNotNull { if (it.startsWith(KEY)) it.removePrefix(KEY).toIntOrNull() else null }
        return (used.maxOrNull() ?: -1) + 1
    }

    /** Forgets the applications of cards that are not on the deck. */
    fun tidy(ctx: Context, d: GestureDeck) {
        val keep = d.cards.filter { it.type == GestureDeck.Type.APP }.map { key(it.variant) }.toSet()
        val p = Prefs.of(ctx)
        val old = p.all.keys.filter { it.startsWith(KEY) && it !in keep }
        if (old.isNotEmpty()) p.edit().apply { old.forEach(::remove) }.apply()
    }

    /** A task as the rules see it: what it was started with and its first activity, both "package/class". */
    class Open(val id: Int, val started: String?, val base: String?)

    /**
     * Which task stands in which view: variant to task id. [tasks] newest first; each task goes to one view at most.
     * First the task of the chosen launcher activity itself, else one of the same package (a notification may have
     * started it elsewhere), but not one of another launcher activity there ([launchers]: Phone and Contacts can share
     * a package).
     */
    fun claim(chosen: Map<Int, String>, tasks: List<Open>, launchers: (String) -> Set<String>): Map<Int, Int> {
        val out = LinkedHashMap<Int, Int>()
        val free = tasks.toMutableList()
        for ((v, c) in chosen) free.firstOrNull { it.started == c || it.base == c }?.let { out[v] = it.id; free.remove(it) }
        for ((v, c) in chosen) {
            if (v in out) continue
            val pkg = c.substringBefore('/')
            val others = launchers(pkg) - c
            free.firstOrNull { t ->
                (t.base ?: t.started)?.substringBefore('/') == pkg && t.started !in others && t.base !in others
            }?.let { out[v] = it.id; free.remove(it) }
        }
        return out
    }

    /** [claim] for the phone's tasks as they are now: [tasks] without those in split screen, which are in the task list. */
    fun claim(ctx: Context, tasks: List<SystemTasks.Task>): Map<Int, Int> {
        val chosen = chosen(ctx)
        if (chosen.isEmpty()) return emptyMap()
        val split = Platform.splitPair?.invoke()
        val me = android.os.Process.myUid() / 100000
        return claim(chosen, tasks.filter { it.user == me && it.id != split?.first && it.id != split?.second }
            .map { Open(it.id, it.started?.flattenToString(), it.component?.flattenToString()) }) { pkg -> launchers(ctx, pkg) }
    }

    private fun launchers(ctx: Context, pkg: String): Set<String> = ctx.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(pkg), 0)
        .map { ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString() }.toSet()

    /** The view the open application [taskId] belongs to, or null. */
    fun of(ctx: Context, taskId: Int): Int? {
        if (chosen(ctx).isEmpty()) return null
        return claim(ctx, SystemTasks.recent(ctx, 18)).entries.firstOrNull { it.value == taskId }?.key
    }

    /** Where the application stands in a view of [w] × [h]. */
    fun rect(w: Int, h: Int): Rect {
        val cw = (w * SCALE).roundToInt(); val ch = (h * SCALE).roundToInt()
        val l = (w - cw) / 2; val t = (h - ch) / 2
        return Rect(l, t, l + cw, t + ch)
    }

    /** The window's size at [p] (0..1) of a swipe: sideways it is back early, then only moves along with the row. */
    fun scaleAt(p: Float, sideways: Boolean): Float =
        1f - (1f - SCALE) * (if (sideways) p / BACK_BY else p).coerceIn(0f, 1f)
}
