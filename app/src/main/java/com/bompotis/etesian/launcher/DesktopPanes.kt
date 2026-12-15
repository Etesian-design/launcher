package com.bompotis.etesian.launcher

import android.content.Context

/**
 * The desktop menu's panes (the Overview's columns), in the user's order: like the phone's home views, they can be
 * moved, added and removed. Open windows is always there; it takes the room the side panes leave.
 */
object DesktopPanes {
    const val KEY = "desktop_panes"
    const val EVENTS = "events"; const val WINDOWS = "windows"; const val APPS = "apps"; const val GLANCE = "glance"
    private val DEFAULT = listOf(EVENTS, WINDOWS, APPS)

    class Pane(val id: String, val title: String, val icon: Int)

    fun all(ctx: Context): List<Pane> = listOfNotNull(
        Pane(EVENTS, "Events", R.drawable.ic_set_events),
        Pane(WINDOWS, "Open windows", R.drawable.ic_hd_window),
        Pane(APPS, "Applications", R.drawable.ic_set_apps),
        if (Glance.installed(ctx)) Pane(GLANCE, "Glance", R.drawable.ic_hd_globe) else null,
    )

    fun pane(ctx: Context, id: String) = all(ctx).firstOrNull { it.id == id }

    fun order(ctx: Context): List<String> {
        val known = all(ctx).map { it.id }.toSet()
        val saved = Prefs.of(ctx).getString(KEY, null)?.split(',')?.filter { it in known }?.distinct() ?: DEFAULT
        return if (WINDOWS in saved) saved else saved + WINDOWS
    }

    fun set(ctx: Context, ids: List<String>) {
        val list = ids.distinct().let { if (WINDOWS in it) it else it + WINDOWS }
        Prefs.of(ctx).edit().putString(KEY, list.joinToString(",")).apply()
    }
}
