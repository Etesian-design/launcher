package com.bompotis.etesian.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * The parts of Events in the user's order (Settings → Events → Sections), and the groups the user adds to them: a group
 * is a section of its own for the applications, or kinds of notifications, filed under it ([EventsClassifier]). Kept in
 * the launcher's own settings. Low priority is not here: it always comes last, folded.
 */
object EventsSections {
    const val KEY_ORDER = "events_order"
    const val KEY_GROUPS = "events_groups"

    class Group(val id: String, val name: String)

    private val CALENDAR = EventsClassifier.Section.CALENDAR.key
    private val NOTIFICATIONS = EventsClassifier.Section.NOTIFICATIONS.key
    private val FEED = EventsClassifier.Section.FEED.key

    /**
     * The sections' keys, first to last. [stored] is the user's order, or null for one who has not chosen: today's
     * calendar, the notifications, the user's [groups], the feed; the feed above all with the earlier "Feed position"
     * ([feedFirst]). What the stored order does not know yet (a new group) comes after the notifications.
     */
    fun order(stored: String?, feedFirst: Boolean, groups: List<String>): List<String> {
        val base = listOf(CALENDAR, NOTIFICATIONS) + groups
        if (stored == null) return if (feedFirst) listOf(FEED) + base else base + FEED
        val out = stored.split(',').filter { it == FEED || it in base }.distinct().toMutableList()
        listOf(CALENDAR, NOTIFICATIONS, FEED).filter { it !in out }.forEach { if (it == CALENDAR) out.add(0, it) else out += it }
        val at = out.indexOf(NOTIFICATIONS) + 1
        out.addAll(at, groups.filter { it !in out })
        return out
    }

    fun order(ctx: Context) = order(Prefs.of(ctx).getString(KEY_ORDER, null), EventsOptions.feedFirst(ctx), groups(ctx).map { it.id })
    fun setOrder(ctx: Context, keys: List<String>) = Prefs.of(ctx).edit().putString(KEY_ORDER, keys.joinToString(",")).apply()

    fun decode(s: String?): List<Group> = runCatching {
        val a = JSONArray(s ?: "[]")
        (0 until a.length()).map { a.getJSONObject(it) }.map { Group(it.getString("id"), it.getString("name")) }.distinctBy { it.id }
    }.getOrDefault(emptyList())
    fun encode(l: List<Group>): String = JSONArray().apply { l.forEach { put(JSONObject().put("id", it.id).put("name", it.name)) } }.toString()

    fun groups(ctx: Context): List<Group> = decode(Prefs.of(ctx).getString(KEY_GROUPS, null))
    private fun save(ctx: Context, l: List<Group>) = Prefs.of(ctx).edit().putString(KEY_GROUPS, encode(l)).apply()

    /** A number no group has or had: what was filed under a removed one never turns up in a new one. */
    fun add(ctx: Context, name: String): Group {
        val next = Prefs.of(ctx).getInt("events_group_last", 0) + 1
        Prefs.of(ctx).edit().putInt("events_group_last", next).apply()
        return Group("g$next", name).also { save(ctx, groups(ctx) + it) }
    }
    fun rename(ctx: Context, id: String, name: String) = save(ctx, groups(ctx).map { if (it.id == id) Group(id, name) else it })

    /** Removes a group: what was filed under it goes back to where Etesian would put it. */
    fun remove(ctx: Context, id: String) {
        EventsClassifier.forget(ctx, id)
        save(ctx, groups(ctx).filter { it.id != id })
    }

    /** What a section is called: one of Etesian's, or the user's name for a group. */
    fun title(ctx: Context, key: String) = EventsClassifier.Section.entries.firstOrNull { it.key == key }?.title
        ?: groups(ctx).firstOrNull { it.id == key }?.name.orEmpty()
}
