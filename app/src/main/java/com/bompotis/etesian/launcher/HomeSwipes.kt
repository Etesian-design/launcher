package com.bompotis.etesian.launcher

import android.content.Context

/**
 * Two and three finger swipes on the home screen, inside the application list or the task list, not from an edge
 * (Etesian settings → Home screen and gestures, 2026-11-27, owner; as other launchers have them). Each view, finger
 * count and direction does one of the gesture deck's actions or shortcuts, or nothing (the default).
 * Stored as one string: `view.fingers.dir=id` entries, comma separated.
 */
object HomeSwipes {
    const val KEY = "home_swipes"

    enum class View(val id: String, val title: String) { APPS("apps", "Applications"), TASKS("tasks", "Task list") }
    enum class Dir(val id: String, val title: String) { UP("up", "Up"), DOWN("down", "Down"), LEFT("left", "Left"), RIGHT("right", "Right") }
    val FINGERS = listOf(2, 3)

    /** What a home swipe can do: every action and shortcut but those that need an app open or the top edge. */
    val CHOICES = GestureDeck.Action.entries.filter { it != GestureDeck.Action.CLOSE && it != GestureDeck.Action.BACK }

    fun parse(s: String?): Map<String, GestureDeck.Action> = s.orEmpty().split(',').mapNotNull { e ->
        val (k, v) = e.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
        val a = GestureDeck.Action.of(v)?.takeIf { it in CHOICES } ?: return@mapNotNull null
        k to a
    }.toMap()

    fun key(v: View, fingers: Int, d: Dir) = "${v.id}.$fingers.${d.id}"

    fun get(ctx: Context, v: View, fingers: Int, d: Dir): GestureDeck.Action? =
        parse(Prefs.of(ctx).getString(KEY, null))[key(v, fingers, d)]

    fun set(ctx: Context, v: View, fingers: Int, d: Dir, a: GestureDeck.Action?) {
        val m = parse(Prefs.of(ctx).getString(KEY, null)).toMutableMap()
        if (a == null) m.remove(key(v, fingers, d)) else m[key(v, fingers, d)] = a
        Prefs.of(ctx).edit().putString(KEY, m.entries.joinToString(",") { "${it.key}=${it.value.id}" }).apply()
    }
}
