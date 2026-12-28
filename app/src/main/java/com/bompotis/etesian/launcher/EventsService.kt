package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

class EventItem(
    val key: String,
    val pkg: String,
    val title: String,
    val text: String,
    val time: Long,
    val intent: PendingIntent?,
    val autoCancel: Boolean,
    val smallIcon: android.graphics.drawable.Icon?,
    /** Android notification channel, so the user can sort e.g. a chat app's messages apart from its promotions. */
    val channelId: String = "",
    val channelName: String = "",
    /** Notification.CATEGORY_*, set by the app. */
    val category: String? = null,
    /** NotificationManager.IMPORTANCE_*, as the user/system ranks this channel. */
    val importance: Int = 3,
    /** The notification's own actions (Reply, Mark as read...), for the Android extras sheet. */
    val actions: List<Notification.Action> = emptyList(),
    /** Live updates (ongoing with progress): max 0 = none; [progress] of [progressMax]. */
    val progressMax: Int = 0,
    val progress: Int = 0,
    val indeterminate: Boolean = false,
    val color: Int = 0,
    /** The people it is about (Person uris: tel:, mailto:, contact lookup), for priority people. */
    val people: List<String> = emptyList(),
    /** Its own picture: who wrote, who posted ([EventPicture]). */
    val picture: EventPicture? = null,
) {
    val replyAction get() = actions.firstOrNull { a -> a.remoteInputs?.any { it.allowFreeFormInput } == true }
    val markReadAction get() = actions.firstOrNull { it.semanticAction == Notification.Action.SEMANTIC_ACTION_MARK_AS_READ }
        ?: actions.firstOrNull { it.title?.toString()?.contains("read", ignoreCase = true) == true && it.remoteInputs.isNullOrEmpty() }
}

/** Shared notification state for the Events view. */
object EventsStore {
    var items: List<EventItem> = emptyList()
        private set
    /** Ongoing notifications: downloads, music, navigation, Android's own notices (Settings → Events → Ongoing). */
    var live: List<EventItem> = emptyList()
        private set
    /** Package → its notifications that count for a badge on its icon ([Badges]): the events, by the same rules. */
    var counts: Map<String, Int> = emptyMap()
        private set
    var service: EventsService? = null
    private val listeners = mutableSetOf<() -> Unit>()

    /** Something else shown in Events changed (kept dismissed notifications). */
    fun changed() = listeners.toList().forEach { it() }

    /** Opens a notification as a tap on it would (Events, the status menu), and clears it if it asks to be. */
    fun open(ctx: android.content.Context, item: EventItem) {
        val pi = item.intent ?: return
        val opts = android.app.ActivityOptions.makeBasic()
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            opts.setPendingIntentBackgroundActivityStartMode(
                if (android.os.Build.VERSION.SDK_INT >= 36) android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOW_ALWAYS
                else @Suppress("DEPRECATION") android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            )
        }
        runCatching { pi.send(ctx, 0, null, null, null, null, opts.toBundle()) }
        if (item.autoCancel) service?.cancelNotification(item.key)
    }

    /** The listener is gone: what the icons' badges counted is not known any more, so none stays on. */
    fun disconnected() {
        if (counts.isEmpty()) return
        counts = emptyMap()
        changed()
    }

    fun addListener(l: () -> Unit) { listeners += l }
    fun removeListener(l: () -> Unit) { listeners -= l }

    fun update(sbns: Array<StatusBarNotification>?, ranking: NotificationListenerService.RankingMap? = null) {
        val all = sbns.orEmpty()
        // Every ongoing notification is its own kind (Settings → Events: a section, folded, top or not shown);
        // the rest are events.
        live = all.filter { it.isOngoing }.mapNotNull { toItem(it, ranking, live = true) }
            .filter { it.importance > NotificationManager.IMPORTANCE_MIN }.sortedByDescending { it.time }
        items = all.filter { !it.isOngoing }.mapNotNull { toItem(it, ranking) }
            .distinctBy { it.key }.sortedByDescending { it.time }
        counts = Badges.counts(all.distinctBy { it.key }.map { sbn ->
            val e = sbn.notification.extras
            Badges.Note(sbn.packageName, ongoing = sbn.isOngoing,
                groupSummary = sbn.notification.flags and Notification.FLAG_GROUP_SUMMARY != 0,
                blank = e.getCharSequence(Notification.EXTRA_TITLE).isNullOrEmpty() &&
                    (e.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: e.getCharSequence(Notification.EXTRA_TEXT)).isNullOrEmpty())
        })
        listeners.toList().forEach { it() }
    }

    private fun appName(pkg: String): String? = service?.packageManager?.let { pm ->
        runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrNull()
    }

    /**
     * Posted by Android itself (system, phone, System UI: uids below the first app uid). Its notices, such as No service
     * or USB debugging, are ongoing but are events to the user, so Events lists them; apps' ongoing ones stay out.
     */
    private fun isSystem(sbn: StatusBarNotification) = sbn.uid < android.os.Process.FIRST_APPLICATION_UID

    private fun toItem(sbn: StatusBarNotification, ranking: NotificationListenerService.RankingMap?, live: Boolean = false): EventItem? {
        val n = sbn.notification
        if ((sbn.isOngoing && !live && !isSystem(sbn)) || n.flags and Notification.FLAG_GROUP_SUMMARY != 0) return null
        val extras = n.extras
        var title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: extras.getCharSequence(Notification.EXTRA_TEXT))
            ?.toString().orEmpty()
        // A timer or a stopwatch (Android's metric style) says it all in its numbers: its application's name stands in.
        if (title.isEmpty() && text.isEmpty()) title = appName(sbn.packageName).takeIf { live && n.contentIntent != null } ?: return null
        val rank = NotificationListenerService.Ranking()
        val ranked = ranking?.getRanking(sbn.key, rank) == true
        val channel = if (ranked) rank.channel else null
        return EventItem(sbn.key, sbn.packageName, title, text, sbn.postTime, n.contentIntent,
            n.flags and Notification.FLAG_AUTO_CANCEL != 0, n.smallIcon,
            channelId = n.channelId.orEmpty(),
            channelName = channel?.name?.toString().orEmpty(),
            category = n.category,
            importance = if (ranked) rank.importance else 3,
            actions = n.actions?.toList().orEmpty(),
            progressMax = extras.getInt(Notification.EXTRA_PROGRESS_MAX, 0),
            progress = extras.getInt(Notification.EXTRA_PROGRESS, 0),
            indeterminate = extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE),
            color = n.color,
            people = peopleOf(n),
            picture = EventPicture.of(n, if (ranked) rank.conversationShortcutInfo else null))
    }

    /** Person uris from EXTRA_PEOPLE_LIST and the MessagingStyle senders. */
    private fun peopleOf(n: Notification): List<String> {
        val e = n.extras
        val out = mutableListOf<String>()
        runCatching {
            @Suppress("DEPRECATION")
            e.getParcelableArrayList<android.app.Person>(Notification.EXTRA_PEOPLE_LIST)?.forEach { p -> p.uri?.let { out += it } }
        }
        runCatching {
            e.getParcelableArray(Notification.EXTRA_MESSAGES)?.forEach { b ->
                ((b as? android.os.Bundle)?.get("sender_person") as? android.app.Person)?.uri?.let { out += it }
            }
        }
        return out.distinct()
    }

    fun isEnabled(ctx: Context): Boolean {
        val flat = Settings.Secure.getString(ctx.contentResolver, "enabled_notification_listeners") ?: return false
        return flat.split(':').any { ComponentName.unflattenFromString(it)?.packageName == ctx.packageName }
    }
}

class EventsService : NotificationListenerService() {
    override fun onListenerConnected() {
        EventsStore.service = this
        BelleMusicWidget.watch(applicationContext)
        refresh()
    }

    override fun onListenerDisconnected() {
        EventsStore.service = null
        EventsStore.disconnected()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) = refresh()
    override fun onNotificationRemoved(sbn: StatusBarNotification?, rankingMap: RankingMap?, reason: Int) {
        // Android extras → Keep dismissed notifications: the ones the user dismissed (or tapped) linger.
        if (sbn != null && (reason == REASON_CANCEL || reason == REASON_CLICK || reason == REASON_LISTENER_CANCEL)) {
            EventsStore.items.firstOrNull { it.key == sbn.key }?.let { Ghosts.add(applicationContext, it) }
        }
        refresh()
    }

    private fun refresh() = EventsStore.update(runCatching { activeNotifications }.getOrNull(),
        runCatching { currentRanking }.getOrNull())
}
