package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationManager
import android.content.Context

/**
 * Sorts notifications into the N9's Events sections. In the N9 days only messages, mail and
 * calls were notifications; everything else was the feed. Here the user decides, per app or
 * per Android notification channel, with defaults from the category the app sets; notifications with no
 * category are Notifications unless Settings → Events → Other notifications says Feed.
 */
object EventsClassifier {
    enum class Section(val key: String, val title: String) {
        NOTIFICATIONS("notifications", "Notifications"),
        CALENDAR("calendar", "Calendar"),
        FEED("feed", "Feed"),
        LOW("low", "Low priority"),
        /** Not shown in Events at all (Feeds settings: hide an app's feed notifications). */
        HIDDEN("hidden", "Hidden"),
        ;
        companion object {
            /** The sections a notification can be shown under. */
            val shown get() = entries.filter { it != HIDDEN }
        }
    }

    private const val PREFS = "events_sections"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun channelKey(e: EventItem) = "${e.pkg}|${e.channelId}"

    fun classify(ctx: Context, e: EventItem): Section {
        val p = prefs(ctx)
        (p.getString(channelKey(e), null) ?: p.getString(e.pkg, null))?.let { key ->
            Section.entries.firstOrNull { it.key == key }?.let { return it }
        }
        return defaultSection(e.category, e.importance, EventsOptions.otherToFeed(ctx))
    }

    /** The section [e] is in, by its key: a group of the user's ([EventsSections]), or what [classify] says. */
    fun place(ctx: Context, e: EventItem, groups: List<EventsSections.Group> = EventsSections.groups(ctx)): String {
        val p = prefs(ctx)
        val key = p.getString(channelKey(e), null) ?: p.getString(e.pkg, null)
        return groups.firstOrNull { it.id == key }?.id ?: classify(ctx, e).key
    }

    /**
     * Where an ongoing notification goes by the user's choice: Low priority, or nowhere at all (Hidden). Null: with the
     * other ongoing ones, where Settings → Events puts them; what kind of notification it is does not matter there.
     */
    fun ongoing(ctx: Context, e: EventItem): Section? {
        val p = prefs(ctx)
        val key = p.getString(channelKey(e), null) ?: p.getString(e.pkg, null)
        return Section.entries.firstOrNull { it.key == key && (it == Section.LOW || it == Section.HIDDEN) }
    }

    /**
     * The section for a notification no choice covers. Messages, mail and calls are Notifications; low importance is
     * Low priority; social posts are the Feed. The rest (download complete, app updated, backup done) are
     * Notifications, or the Feed when [otherToFeed] (the N9's rule, Settings → Events → Other notifications).
     */
    fun defaultSection(category: String?, importance: Int, otherToFeed: Boolean): Section = when {
        category == Notification.CATEGORY_EVENT || category == Notification.CATEGORY_REMINDER -> Section.CALENDAR
        category in setOf(Notification.CATEGORY_MESSAGE, Notification.CATEGORY_EMAIL, Notification.CATEGORY_CALL,
            Notification.CATEGORY_MISSED_CALL, Notification.CATEGORY_ALARM) -> Section.NOTIFICATIONS
        importance in 1..NotificationManager.IMPORTANCE_LOW -> Section.LOW
        category in setOf(Notification.CATEGORY_PROMO, Notification.CATEGORY_RECOMMENDATION,
            Notification.CATEGORY_STATUS, Notification.CATEGORY_SYSTEM, Notification.CATEGORY_SERVICE) -> Section.LOW
        category == Notification.CATEGORY_SOCIAL -> Section.FEED
        importance >= NotificationManager.IMPORTANCE_HIGH -> Section.NOTIFICATIONS
        otherToFeed -> Section.FEED
        else -> Section.NOTIFICATIONS
    }

    /** Files every notification from [e]'s app, or only its channel, under [section]. */
    fun assign(ctx: Context, e: EventItem, section: Section, wholeApp: Boolean) = assign(ctx, e, section.key, wholeApp)

    /** The same, for a section or a group of the user's by its key. */
    fun assign(ctx: Context, e: EventItem, place: String, wholeApp: Boolean) {
        prefs(ctx).edit().apply {
            if (wholeApp) {
                // A whole-app choice replaces earlier per-channel choices for that app.
                prefs(ctx).all.keys.filter { it.startsWith("${e.pkg}|") }.forEach { remove(it) }
                putString(e.pkg, place)
            } else {
                putString(channelKey(e), place)
            }
        }.apply()
    }

    /** A filing choice: an app ("pkg") or one of its channels ("pkg|channel"), and the section it goes under. */
    class Filed(val key: String, val section: Section) {
        val pkg get() = key.substringBefore('|')
        val channel get() = key.substringAfter('|', "")
    }

    /** Every app and channel the user filed under [sections]. */
    fun filed(ctx: Context, sections: Set<Section>): List<Filed> = prefs(ctx).all.mapNotNull { (k, v) ->
        Section.entries.firstOrNull { it.key == v && it in sections }?.let { Filed(k, it) }
    }

    /** Everything filed under the section or group [place] goes back to where Etesian would put it. */
    fun forget(ctx: Context, place: String) = prefs(ctx).edit().apply {
        prefs(ctx).all.filterValues { it == place }.keys.forEach { remove(it) }
    }.apply()

    /** Files the app or channel [key] under [section]; null: back to where Etesian would put it. */
    fun set(ctx: Context, key: String, section: Section?) = prefs(ctx).edit().apply {
        if (section == null) remove(key) else putString(key, section.key)
    }.apply()

    /** The filing key of [e]: its channel's choice if it has one, else its app's. */
    fun keyOf(ctx: Context, e: EventItem): String =
        if (prefs(ctx).contains(channelKey(e))) channelKey(e) else e.pkg

    /** How a section lays out its notifications (see Prefs.eventsStyle). */
    enum class Style(val key: String, val title: String) {
        GROUPED("grouped", "Grouped per app"),
        LINES("lines", "Grouped per app, one line each"),
        INDIVIDUAL("individual", "Timeline, each one separately"),
        LINE("line", "Timeline, one line each"),
        CARD("card", "One card per app (Android)"),
        STACK("stack", "Stacked cards (iPhone)"),
    }
}
