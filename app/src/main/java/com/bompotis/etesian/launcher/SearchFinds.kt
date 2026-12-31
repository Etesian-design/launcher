package com.bompotis.etesian.launcher

import android.content.Context

/**
 * What a search in the launcher finds (Applications → Search → What it finds, and the same under Open applications):
 * the Applications view's search and the task list's each have their own choice. Applications, open applications and
 * hidden ones are the launcher's own; the rest comes from Glance, and is only listed with Glance installed.
 */
object SearchFinds {
    const val APPS = "apps"
    const val OPEN = "open"
    const val HIDDEN = "hidden"

    /** [kinds]: Glance's own names for what this is ([Glance.KINDS]); none for what the launcher finds itself. */
    class Find(val id: String, val title: String, val summary: String, val kinds: List<String> = emptyList())

    val ALL = listOf(
        Find(APPS, "Applications", "Everything installed"),
        Find(HIDDEN, "Hidden applications", "Also those you have hidden from the grid"),
        Find(OPEN, "Open applications", "What is open now, at the bottom of the results"),
        Find("contacts", "Contacts", "People, by name or number", listOf("CONTACT")),
        Find("messages", "Messages", "What texts and chats say", listOf("MESSAGE")),
        Find("notifications", "Notifications", "Those of the last 30 days", listOf("NOTIFICATION")),
        Find("shortcuts", "Shortcuts", "What applications offer to do", listOf("SHORTCUT")),
        Find("settings", "Settings", "The pages of Android's settings", listOf("SETTING")),
        Find("files", "Files", "By name", listOf("FILE")),
        Find("news", "News", "Headlines and posts", listOf("NEWS")),
        Find("stores", "Apps to install", "From the stores on the phone, as Glance is set", listOf("STORE")),
        Find("web", "Web", "A web search, and asking an agent", listOf("WEB")),
    )

    fun key(id: String, tasks: Boolean) = "search_finds_${if (tasks) "tasks" else "apps"}_$id"

    /**
     * Until the user chooses: what the search found before there was a choice, and open applications. [everything] and
     * [hidden] are the two switches there were, for both searches.
     */
    fun default(id: String, everything: Boolean, hidden: Boolean) = when (id) {
        APPS, OPEN -> true
        HIDDEN -> hidden
        else -> everything
    }

    /** The ids switched on, of those that can be found here. [stored]: a choice made, or null. [glance]: it is there to ask. */
    fun chosen(glance: Boolean, everything: Boolean, hidden: Boolean, stored: (String) -> Boolean?): Set<String> {
        val on = ALL.filter { it.kinds.isEmpty() || glance }.filter { stored(it.id) ?: default(it.id, everything, hidden) }.map { it.id }.toSet()
        // Hidden applications are applications: not without those. A search that finds nothing at all is none.
        val real = if (APPS in on) on else on - HIDDEN
        return real.ifEmpty { setOf(APPS) }
    }

    private fun everything(ctx: Context) = Prefs.of(ctx).getBoolean(Prefs.SEARCH_EVERYTHING, true)
    private fun hidden(ctx: Context) = Prefs.of(ctx).getBoolean(Prefs.SEARCH_HIDDEN, false)
    fun default(ctx: Context, id: String) = default(id, everything(ctx), hidden(ctx))

    fun chosen(ctx: Context, tasks: Boolean): Set<String> {
        val p = Prefs.of(ctx)
        return chosen(Glance.available(ctx), everything(ctx), hidden(ctx)) { id -> key(id, tasks).let { if (p.contains(it)) p.getBoolean(it, true) else null } }
    }

    /** Glance's names for the chosen ones, in the order their sections show. */
    fun kinds(chosen: Set<String>) = Glance.KINDS.filter { k -> ALL.any { it.id in chosen && k in it.kinds } }

    /** The words in the empty search bar. */
    fun hint(chosen: Set<String>) = when {
        chosen == setOf(OPEN) -> "Search open applications"
        kinds(chosen).isEmpty() -> "Search applications"
        else -> "Search"
    }

    /** The line under "What it finds": all of it, or what it is. */
    fun summary(chosen: Set<String>, offered: Int) =
        if (chosen.size >= offered) "Everything" else ALL.filter { it.id in chosen }.joinToString(", ") { it.title }.let { it.take(1) + it.drop(1).lowercase() }
}
