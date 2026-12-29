package com.bompotis.etesian.launcher

import android.content.Context
import android.provider.Settings

/**
 * Where Events puts ongoing notifications and notifications with no section of their own, and the order of
 * Notifications and the Feed (Settings → Events and notifications). Stored in Settings.Secure, as the other
 * Events options are; an ordinary install cannot write there and keeps them in its own settings, under the same keys.
 */
object EventsOptions {
    /** Ongoing notifications (downloads, music, navigation, Android's notices such as No service). */
    const val ONGOING = "etesian_events_ongoing"
    /** Notifications with default importance or higher and no category the classifier knows. */
    const val OTHER = "etesian_events_other"
    /** "1": the Feed first, as chosen before the sections had an order of their own ([EventsSections.order]). */
    const val FEED_FIRST = "etesian_events_feed_first"

    /** A one-line section of its own under the date, above Notifications. */
    const val ONGOING_SECTION = "section"
    /** Folded behind an "Ongoing (n)" row at the end of Notifications, as Low priority is. */
    const val ONGOING_FOLDED = "folded"
    /** Full rows pinned first under Notifications. */
    const val ONGOING_TOP = "top"
    /** Not shown in Events: the status bar only. */
    const val ONGOING_OFF = "off"

    val ONGOING_VALUES = arrayOf(ONGOING_SECTION, ONGOING_FOLDED, ONGOING_TOP, ONGOING_OFF)
    val ONGOING_NAMES = arrayOf("Own section, one line each", "Folded, tap to show", "Top of Notifications", "Not shown")
    val OTHER_VALUES = arrayOf("notifications", "feed")
    val OTHER_NAMES = arrayOf("Notifications", "Feed")

    /**
     * The ongoing choice from the stored [value]. Before this option there was only the Live updates switch:
     * someone who switched it off keeps ongoing notifications out of Events ([liveSwitch] "0").
     */
    fun ongoingMode(value: String?, liveSwitch: String?): String = when {
        value in ONGOING_VALUES -> value!!
        liveSwitch == "0" -> ONGOING_OFF
        else -> ONGOING_SECTION
    }

    /** The stored value of [key]: the system's store, else the launcher's own. */
    fun get(ctx: Context, key: String): String? =
        Settings.Secure.getString(ctx.contentResolver, key) ?: Prefs.of(ctx).getString(key, null)

    fun set(ctx: Context, key: String, value: String): Boolean {
        if (Capabilities.of(ctx).can(Capabilities.Can.ETESIAN_SETTINGS))
            return runCatching { Settings.Secure.putString(ctx.contentResolver, key, value) }.getOrDefault(false)
        Prefs.of(ctx).edit().putString(key, value).apply()
        return true
    }

    fun ongoing(ctx: Context): String = ongoingMode(
        get(ctx, ONGOING),
        Settings.Secure.getString(ctx.contentResolver, Extras.key(Extras.LIVE_UPDATES)),
    )

    /** True: notifications with no section of their own go to the Feed (the N9's rule) instead of Notifications. */
    fun otherToFeed(ctx: Context) = get(ctx, OTHER) == "feed"

    fun feedFirst(ctx: Context) = get(ctx, FEED_FIRST) == "1"

    /** The keys Events redraws on. */
    val KEYS = listOf(ONGOING, OTHER, FEED_FIRST)
    /** Every key kept through [get] and [set]: the launcher's own settings hold them where Android's store is closed. */
    val KEPT = KEYS + listOf(Ghosts.KEY_SIZE, Ghosts.KEY_ROWS, Ghosts.KEY_KEEP, Today.KEY_ITEMS)
}
