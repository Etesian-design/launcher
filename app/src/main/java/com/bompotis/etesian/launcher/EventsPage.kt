package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.provider.Settings
import android.text.TextUtils
import android.text.format.DateFormat
import android.text.format.DateUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** RSS items shown under Feed (the newest, across all feeds). */
private const val FEED_ROWS = 20

/**
 * The Events view, laid out like the N9's: date and weather on top, then Notifications
 * (with Calendar alongside), then the Feed, and a collapsed Low priority list at the bottom.
 * Long-press anything to file that app, or just that kind of its notifications, elsewhere.
 */
@SuppressLint("ViewConstructor")
/**
 * The Events view. [notificationsFrom] set: only its Notifications section, from those apps (empty: all), for the status
 * menu (2026-11-24, user: the same styling and behaviour as Events), sized to its rows inside the menu's scroll;
 * [onOpened] runs after a notification is opened.
 */
class EventsPage(context: Context, private val notificationsFrom: Set<String>? = null,
                 private val onOpened: (() -> Unit)? = null) : FrameLayout(context), HomePage {
    private val embedded get() = notificationsFrom != null

    /** Apps (per section) whose grouped notifications are expanded. */
    private val expanded = mutableSetOf<String>()
    private var lowOpen = false
    private var ongoingOpen = false
    /** Long-press: swipe any entry away; tap the date or weather to finish. */
    private var dismissMode = false
    // Declared before the adapter, which reads them while being created.
    private var agenda: List<Agenda.Entry> = emptyList()
    /** Feed posts swiped away in edit mode (marked read; kept out until the feed reloads). */
    private val swipedFeeds = mutableSetOf<String>()
    private val list = RecyclerView(context)
    private val adapter = Adapter()
    private val listener: () -> Unit = { refresh() }

    /** Edit mode, choosing several: what is ticked, by a notification's key or "feed:" and a post's id. */
    private var selecting = false
    private val picked = linkedSetOf<String>()
    /** Edit mode's toolbar, as on the other views: Done and Select, or what is done to the ticked ones. */
    private val editBar = N9.editBar(context).apply { visibility = GONE }
    private var insets = android.graphics.Rect()
    // The launcher's own settings: Events' options, and where it is an ordinary app those Android's store refuses.
    private val prefsChanged = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == null || k.startsWith("events_") || k.startsWith("etesian_")) refresh()
    }

    init {
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = adapter
        // After construction: [swipe] is declared further down.
        post { androidx.recyclerview.widget.ItemTouchHelper(swipe).attachToRecyclerView(list) }
        list.clipToPadding = false
        list.overScrollMode = OVER_SCROLL_NEVER
        list.itemAnimator = FoldAnimator()
        // Ghost rows: a cut half row slips ~10dp under the next header (no empty band before it).
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun getItemOffsets(out: android.graphics.Rect, v: View, rv: RecyclerView, st: RecyclerView.State) {
                val g = v as? GhostView ?: return
                out.bottom = if (g.half && rv.getChildAdapterPosition(v) < adapter.itemCount - 1) -dp(10f) else 0
            }
        })
        if (notificationsFrom != null) {
            list.isNestedScrollingEnabled = false
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        } else {
            addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            addView(editBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        }
    }

    /**
     * Long-press anywhere (an entry, a header, a feed post, the empty space) enters edit mode. The press is then
     * taken from the row under it, so letting go doesn't also tap it.
     */
    private var heldDown = false
    private val longPress = android.view.GestureDetector(context, object : android.view.GestureDetector.SimpleOnGestureListener() {
        override fun onLongPress(e: MotionEvent) {
            if (dismissMode) return
            heldDown = true
            onLongPress()
        }
    }).apply { setIsLongpressEnabled(true) }

    /** The desktop: what is dragged out of here with the mouse, or picked with Ctrl + click ([DeskPull]). */
    private var dragOut: DeskPull? = null
    fun pullable(picks: DeskPicks, add: (List<DeskThing>) -> Unit) {
        dragOut = DeskPull(list, picks) { v, _, _ -> list.getChildAdapterPosition(v).let(adapter::rowAt)?.let(::thingsOf).orEmpty() }.also { it.add = add }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (!dismissMode && dragOut?.first(e) { longPress.onTouchEvent(it); super.dispatchTouchEvent(it) } == true) return true
        if (e.actionMasked == MotionEvent.ACTION_DOWN) heldDown = false
        longPress.onTouchEvent(e)
        if (heldDown) {
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) heldDown = false
            MotionEvent.obtain(e).also { it.action = MotionEvent.ACTION_CANCEL; super.dispatchTouchEvent(it); it.recycle() }
            return true
        }
        return super.dispatchTouchEvent(e)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        EventsStore.addListener(listener)
        Feeds.addListener(listener)
        Prefs.of(context).registerOnSharedPreferenceChangeListener(prefsChanged)
        liveObserver = Extras.observe(context, Extras.LIVE_UPDATES) { refresh() }
        ghostObserver = object : android.database.ContentObserver(android.os.Handler(android.os.Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) = refresh()
        }.also { o ->
            listOf(Extras.key(Extras.GHOST_ROWS), Ghosts.KEY_SIZE, Ghosts.KEY_ROWS, Ghosts.KEY_KEEP, Extras.key(Extras.TODAY), Today.KEY_ITEMS, *EventsOptions.KEYS.toTypedArray()).forEach {
                context.contentResolver.registerContentObserver(Settings.Secure.getUriFor(it), false, o)
            }
        }
    }
    private var ghostObserver: android.database.ContentObserver? = null
    private var liveObserver: android.database.ContentObserver? = null
    override fun onDetachedFromWindow() {
        liveObserver?.let { context.contentResolver.unregisterContentObserver(it) }
        ghostObserver?.let { context.contentResolver.unregisterContentObserver(it) }
        EventsStore.removeListener(listener)
        Feeds.removeListener(listener)
        Prefs.of(context).unregisterOnSharedPreferenceChangeListener(prefsChanged)
        super.onDetachedFromWindow()
    }
    override fun onShown() {
        if (embedded) { refresh(); return }
        agenda = Agenda.today(context)
        if (Extras.on(context, Extras.GLANCE)) Agenda.publishGlance(context, agenda)
        Weather.refresh(context) { refresh() }
        FeedPicture.retry()
        Feeds.refresh(context, force = false)
        refresh()
    }
    override fun exitModes(): Boolean {
        if (!dismissMode) return false
        // Back leaves choosing first, then edit mode.
        if (selecting) setSelecting(false) else setDismissMode(false)
        return true
    }

    override fun holdsPaging() = dismissMode


    private fun setDismissMode(on: Boolean) {
        if (dismissMode == on) return
        dismissMode = on
        if (on) {
            N9Sounds.longPress(this)
        } else { selecting = false; picked.clear() }
        fillBar()
        refresh()
    }

    private fun setSelecting(on: Boolean) {
        selecting = on; picked.clear()
        fillBar(); refresh()
    }

    /** The toolbar's buttons for what edit mode is doing now. In the status menu there is no room for one. */
    private fun fillBar() {
        editBar.visibility = if (dismissMode && !embedded) VISIBLE else GONE
        placeList()
        if (!dismissMode || embedded) return
        val buttons = if (!selecting) listOf("Done" to { setDismissMode(false) }, "Select" to { setSelecting(true) })
        else listOf("Back" to { setSelecting(false) },
            "All" to { adapter.all().flatMap(::keysOf).let { all -> if (picked.containsAll(all)) picked.clear() else picked += all }; fillBar(); refresh() },
            (if (picked.isEmpty()) "Dismiss" else "Dismiss ${picked.size}") to { dismissPicked() },
            "More" to { pickedMenu() })
        editBar.removeAllViews()
        buttons.forEachIndexed { i, (label, act) ->
            val works = !selecting || i < 2 || picked.isNotEmpty()
            editBar.addView(N9.editButton(context, label) { if (works) act() }.apply {
                if (selecting) textSize = 14f
                maxLines = 1; alpha = if (works) 1f else 0.4f; isEnabled = works
            }, LinearLayout.LayoutParams(if (selecting) 0 else dp(N9.EDIT_BUTTON_W), dp(N9.EDIT_BUTTON_H), if (selecting) (if (i == 2) 1.4f else 1f) else 0f)
                .apply { marginStart = dp(3.5f); marginEnd = dp(3.5f) })
        }
    }

    /** What of [row] can be ticked: its notifications, or its feed post. */
    private fun keysOf(row: Row): List<String> = if (row is Row.FeedEntry) listOf("feed:" + row.item.id) else itemsOf(row).map { it.key }

    /** Ticks or unticks the whole row that shows [key]. */
    private fun pick(key: String) {
        val keys = adapter.all().map(::keysOf).firstOrNull { key in it } ?: return
        if (picked.containsAll(keys)) picked -= keys.toSet() else picked += keys
        fillBar(); refresh()
    }

    private fun pickedItems() = EventsStore.items.filter { it.key in picked }

    private fun dismissPicked() {
        val posts = picked.filter { it.startsWith("feed:") }.map { it.removePrefix("feed:") }
        val items = pickedItems()
        posts.forEach { swipedFeeds += it; Feeds.setRead(context, it) }
        picked.clear()
        items.forEach { EventsStore.service?.cancelNotification(it.key) }
        fillBar(); refresh()
    }

    /** More, with some ticked: the same as one notification's menu, for all of them. */
    private fun pickedMenu() {
        val items = pickedItems()
        if (items.isEmpty()) {
            N9Sheet.show(context, listOf(N9Sheet.Item("Mark as read") { dismissPicked() }), title = "${picked.size} chosen", label = "Events actions")
            return
        }
        val apps = items.distinctBy { it.pkg }
        val out = mutableListOf(N9Sheet.Item("Show under\u2026", if (apps.size == 1) "All of ${appLabel(apps[0].pkg)}" else "All of these ${apps.size} applications") {
            choosePlace(if (apps.size == 1) "Show ${appLabel(apps[0].pkg)} under" else "Show ${apps.size} applications under", null) { place ->
                apps.forEach { EventsClassifier.assign(context, it, place, wholeApp = true) }
                setSelecting(false)
            }
        })
        if (Extras.on(context, Extras.ACTIONS)) {
            val readable = items.filter { it.markReadAction != null }
            if (readable.isNotEmpty()) out += N9Sheet.Item("Mark as read", if (readable.size < items.size) "${readable.size} of ${items.size} can be" else null) {
                readable.forEach { e -> e.markReadAction?.actionIntent?.run(context) }; setSelecting(false)
            }
            out += N9Sheet.Item("Snooze", "15 minutes, 1 hour or tomorrow") { snooze(items) { setSelecting(false) } }
        }
        N9Sheet.show(context, out, title = "${picked.size} chosen", label = "Events actions")
    }

    /** Long-press anywhere on an entry locks the view into dismiss mode. */
    private fun onLongPress() = setDismissMode(true)

    /**
     * Long-press on one notification: always the N9 edit mode, whatever the extras (swipe away, tap for the entry's
     * menu). The extras only add rows to that menu; they never take dismissing or filing away.
     */
    private fun onLongPress(e: EventItem) = onLongPress()

    /**
     * Tap on a notification in edit mode: one N9 sheet with all that can be done to it. Show under… (file it in
     * another section) and Dismiss always; Reply, Mark as read and Snooze with their Android extras; Priority person.
     */
    private fun entryMenu(e: EventItem) {
        if (EventsStore.live.any { it.key == e.key }) { ongoingMenu(e); return }
        val actions = Extras.on(context, Extras.ACTIONS)
        val reply = Extras.on(context, Extras.INLINE_REPLY) && e.replyAction != null
        val contact = if (Priority.on(context)) Priority.contactOf(context, e) else -1L
        val items = mutableListOf<N9Sheet.Item>()
        items += N9Sheet.Item("Show under\u2026", EventsSections.title(context, EventsClassifier.place(context, e))) { reclassify(e) }
        items += layoutItem(e.pkg)
        if (reply) items += N9Sheet.Item("Reply") {
            val app = iconFor(e)
            EventsReply.show(context, e, EventPicture.bitmap(context, e, app, dp(56f)) {} ?: app)
        }
        if (actions) {
            e.markReadAction?.let { a -> items += N9Sheet.Item("Mark as read") { a.actionIntent.run(context) } }
            items += N9Sheet.Item("Snooze", "15 minutes, 1 hour or tomorrow") { snooze(listOf(e)) }
            // The notification's own other buttons (Archive, Call back...).
            e.actions.filter { it !== e.markReadAction && it.actionIntent != null && it.remoteInputs.isNullOrEmpty() && !it.title.isNullOrBlank() }
                .take(3).forEach { a -> items += N9Sheet.Item(a.title.toString()) { a.actionIntent.run(context) } }
        }
        if (contact >= 0) {
            val name = Priority.person(context, contact)?.name.orEmpty()
            items += if (Priority.isPriority(context, contact))
                N9Sheet.Item("Not a priority person", name) { Priority.set(context, contact, false); refresh() }
            else N9Sheet.Item("Priority person", name) { Priority.set(context, contact, true); refresh() }
        }
        items += N9Sheet.Item("Dismiss") { EventsStore.service?.cancelNotification(e.key) }
        N9Sheet.show(context, items, title = appLabel(e.pkg), label = "Events actions")
    }

    /**
     * Tap on an ongoing notification in edit mode: where this application's (or only this kind of them) go. The user's
     * choice is the one all its notifications have ([EventsClassifier.assign]); Android itself keeps showing them.
     */
    private fun ongoingMenu(e: EventItem) {
        val now = EventsClassifier.ongoing(context, e)
        fun file(s: EventsClassifier.Section) {
            fun set(wholeApp: Boolean) { EventsClassifier.assign(context, e, s, wholeApp); refresh() }
            if (e.channelName.isEmpty()) { set(true); return }
            N9Sheet.show(context, listOf(
                N9Sheet.Item("Only \u201c${e.channelName}\u201d") { set(false) },
                N9Sheet.Item("All notifications from this app") { set(true) },
            ), title = appLabel(e.pkg), label = "Ongoing actions")
        }
        N9Sheet.show(context, listOfNotNull(
            N9Sheet.Item("Show with the ongoing ones") { file(EventsClassifier.Section.NOTIFICATIONS) }.takeIf { now != null },
            N9Sheet.Item("Low priority", "Folded away at the end of Events") { file(EventsClassifier.Section.LOW) }
                .takeIf { now != EventsClassifier.Section.LOW },
            N9Sheet.Item("Hide", "Not in Events. Bring it back in Etesian settings, Feeds") { file(EventsClassifier.Section.HIDDEN) },
        ), title = appLabel(e.pkg), label = "Ongoing actions")
    }

    /** Snooze choices as an N9 selection sheet; tomorrow = 08:00 next morning. */
    private fun snooze(items: List<EventItem>, done: () -> Unit = {}) {
        val tomorrow = java.util.Calendar.getInstance().apply {
            add(java.util.Calendar.DAY_OF_YEAR, 1)
            set(java.util.Calendar.HOUR_OF_DAY, 8); set(java.util.Calendar.MINUTE, 0); set(java.util.Calendar.SECOND, 0)
        }.timeInMillis - System.currentTimeMillis()
        fun go(ms: Long) { items.forEach { e -> runCatching { EventsStore.service?.snoozeNotification(e.key, ms) } }; done() }
        N9Sheet.show(context, listOf(
            N9Sheet.Item("15 minutes") { go(15 * 60_000L) },
            N9Sheet.Item("1 hour") { go(60 * 60_000L) },
            N9Sheet.Item("Tomorrow morning") { go(tomorrow) },
        ), title = "Snooze", label = "Snooze")
    }

    /** In edit mode a tap opens the entry's menu (file it elsewhere, actions, dismiss) instead of opening it. */
    private fun onTap(e: EventItem, open: () -> Unit) = if (selecting) pick(e.key) else if (dismissMode) entryMenu(e) else open()

    /** The notifications a row stands for, for dismissing it. */
    private fun itemsOf(row: Row): List<EventItem> = when (row) {
        is Row.Event -> listOf(row.item)
        is Row.Group -> row.items
        is Row.Lines -> row.items
        is Row.Line -> listOf(row.item)
        is Row.Card -> row.items
        is Row.Stack -> row.items
        is Row.PriorityGroup -> row.items
        else -> emptyList()
    }

    /** Feed posts swiped away: hidden at once, before the Feeds app has saved them as read. */

    private val swipe = object : androidx.recyclerview.widget.ItemTouchHelper.SimpleCallback(0,
        androidx.recyclerview.widget.ItemTouchHelper.LEFT or androidx.recyclerview.widget.ItemTouchHelper.RIGHT) {
        override fun getSwipeDirs(rv: RecyclerView, h: RecyclerView.ViewHolder): Int {
            val row = adapter.rowAt(h.bindingAdapterPosition) ?: return 0
            // The ghost rows are one item: swiping it in dismiss mode expires them all, like any notification.
            if (row is Row.Ghosts) return if (dismissMode) super.getSwipeDirs(rv, h) else 0
            // A feed post swipes away too, in edit mode: it's marked read (Mark all as read is for its whole site).
            if (row is Row.FeedEntry) return if (dismissMode) super.getSwipeDirs(rv, h) else 0
            return if (dismissMode && itemsOf(row).isNotEmpty()) super.getSwipeDirs(rv, h) else 0
        }
        override fun onMove(rv: RecyclerView, a: RecyclerView.ViewHolder, b: RecyclerView.ViewHolder) = false
        override fun onSwiped(h: RecyclerView.ViewHolder, direction: Int) {
            adapter.rowAt(h.bindingAdapterPosition)?.let { row ->
                if (row is Row.Ghosts) Ghosts.expireAll(context)
                if (row is Row.FeedEntry) { swipedFeeds += row.item.id; Feeds.setRead(context, row.item.id) }
                itemsOf(row).forEach { EventsStore.service?.cancelNotification(it.key) }
            }
            refresh()
        }
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insets = android.graphics.Rect(left, top, right, bottom)
        editBar.setPadding(dp(8f) + left, dp(14f), dp(8f) + right, dp(14f) + bottom)
        placeList()
    }

    /** The last row ends above the toolbar in edit mode. */
    private fun placeList() = list.setPadding(insets.left, insets.top, insets.right,
        insets.bottom + dp(16f) + if (dismissMode && !embedded) dp(N9.EDIT_BUTTON_H + 28f) else 0)

    @SuppressLint("NotifyDataSetChanged")
    private fun refresh() = adapter.notifyDataSetChanged()

    private fun open(item: EventItem) { EventsStore.open(context, item); onOpened?.invoke() }

    /** The sections and the user's groups to put something under, the one it is in now marked; and a new group. */
    private fun choosePlace(title: String, now: String?, done: (String) -> Unit) {
        val places = EventsClassifier.Section.shown.map { it.key to it.title } + EventsSections.groups(context).map { it.id to it.name }
        N9Sheet.show(context, places.map { (key, name) -> N9Sheet.Item(name, if (key == now) "Now" else null) { done(key) } } +
            N9Sheet.Item("New group\u2026", "A section of your own") {
                NameSheet.ask(context, "New group") { done(EventsSections.add(context, it).id) }
            }, title = title, label = "Show under")
    }

    /** File this app, or only this kind of its notifications, under another section (N9 menus, as Snooze). */
    private fun reclassify(e: EventItem) {
        fun pick(wholeApp: Boolean) = choosePlace(if (wholeApp) "Show ${appLabel(e.pkg)} under" else "Show \u201c${e.channelName}\u201d under",
            EventsClassifier.place(context, e)) { EventsClassifier.assign(context, e, it, wholeApp); refresh() }
        if (e.channelName.isEmpty()) { pick(true); return }
        N9Sheet.show(context, listOf(
            N9Sheet.Item("All notifications from this app") { pick(true) },
            N9Sheet.Item("Only \u201c${e.channelName}\u201d") { pick(false) },
        ), title = appLabel(e.pkg), label = "Show under")
    }

    /** An application's own layout, apart from its section's. */
    private fun layoutItem(pkg: String) = N9Sheet.Item("Layout\u2026", Prefs.eventsAppStyle(context, pkg)?.title ?: "As the rest of its section") {
        appLayout(context, pkg, appLabel(pkg)) { refresh() }
    }

    /** Tap on an app's group in edit mode: the same menu as one notification, for all of them. */
    private fun groupMenu(items: List<EventItem>, key: String? = null) {
        val e = items.firstOrNull() ?: return
        if (selecting) { pick(e.key); return }
        N9Sheet.show(context, listOfNotNull(
            // A tap on the group may be set to open something: from here it opens out all the same.
            key?.let { k -> N9Sheet.Item(if (k in expanded) "Fold" else "Show them all") { toggle(k) } },
            N9Sheet.Item("Show under\u2026", EventsSections.title(context, EventsClassifier.place(context, e))) { reclassify(e) },
            layoutItem(e.pkg),
            N9Sheet.Item("Dismiss all", "${items.size}") { items.forEach { EventsStore.service?.cancelNotification(it.key) } },
        ), title = appLabel(e.pkg), label = "Events actions")
    }

    /** Tap on an app's group: what Settings → Events → Tapping a group says. One that is open folds. */
    private fun onGroupTap(key: String, items: List<EventItem>) {
        if (dismissMode) { groupMenu(items, key); return }
        val e = items.firstOrNull()
        if (e == null || key in expanded) { toggle(key); return }
        when (Prefs.eventsGroupTap(context)) {
            Prefs.TAP_NEWEST -> open(e)
            Prefs.TAP_APP -> context.packageManager.getLaunchIntentForPackage(e.pkg)?.let {
                runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }; onOpened?.invoke()
            } ?: open(e)
            else -> toggle(key)
        }
    }

    /** Tap on a feed post in edit mode: everything from its site read, or the feeds' settings. */
    private fun feedMenu(item: Feeds.Item) {
        if (selecting) { pick("feed:" + item.id); return }
        N9Sheet.show(context, listOf(
            N9Sheet.Item("Mark all as read", item.feedTitle) { Feeds.markAllRead(context, item.feedUrl) },
            N9Sheet.Item("Feed settings", "Feeds shown here, how often they update, apps shown as feeds") {
                context.startActivity(RemotePrefs.settingsIntent(context)
                    .putExtra(SettingsActivity.EXTRA_SECTION, "feeds")
                    // A fresh task: an Etesian settings task left in Recents would be brought back as it was,
                    // without this page (Android doesn't deliver the new intent to it).
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
            },
        ), title = item.feedTitle, label = "Feed actions")
    }

    private sealed class Row {
        object Top : Row()
        object DismissHint : Row()
        object Permission : Row()
        class Message(val text: String) : Row()
        /** [key]: one of Etesian's sections, or a group of the user's. */
        class Section(val key: String, val title: String, val count: Int) : Row()
        class Event(val item: EventItem, val nested: Boolean = false, val card: Boolean = false, val live: Boolean = false) : Row()
        class Group(val key: String, val items: List<EventItem>, val open: Boolean) : Row()
        /** An app's notifications under its name, one line each. */
        class Lines(val key: String, val items: List<EventItem>, val open: Boolean) : Row()
        class Line(val item: EventItem) : Row()
        class Card(val items: List<EventItem>) : Row()
        class Stack(val key: String, val items: List<EventItem>) : Row()
        class AgendaRow(val entry: Agenda.Entry, val line: Boolean) : Row()
        class LowToggle(val count: Int, val open: Boolean) : Row()
        class FeedEntry(val item: Feeds.Item) : Row()
        class PriorityGroup(val person: Priority.Person, val items: List<EventItem>) : Row()
        class TodayHeader : Row()
        class TodayRow(val item: Today.Item) : Row()
        class OngoingHeader : Row()
        class OngoingRow(val item: EventItem) : Row()
        class OngoingToggle(val count: Int, val open: Boolean) : Row()
        class Ghosts(val ghosts: List<com.bompotis.etesian.launcher.Ghosts.Ghost>) : Row()
    }

    /** A stable id per row, so dismissing animates (fold out, the rest closes up). */
    private val ids = mutableMapOf<String, Long>()
    private fun idOf(row: Row, seen: MutableSet<String>): Long {
        var k = when (row) {
            Row.Top -> "top"; Row.DismissHint -> "hint"; Row.Permission -> "perm"
            is Row.Message -> "m:" + row.text
            is Row.Section -> "s:" + row.key
            is Row.Lines -> "l:" + row.key; is Row.Line -> "i:" + row.item.key
            is Row.Event -> "e:${row.item.key}:${row.nested}:${row.card}:${row.live}"
            is Row.Group -> "g:" + row.key
            is Row.Card -> "c:" + row.items.first().key
            is Row.Stack -> "st:" + row.key + row.items.size
            is Row.AgendaRow -> "a:${row.entry.title}:${row.entry.begin}"
            is Row.LowToggle -> "low"
            is Row.FeedEntry -> "f:" + row.item.id
            is Row.Ghosts -> "ghosts"
            is Row.TodayHeader -> "today"
            is Row.PriorityGroup -> "p:" + row.person.id
            is Row.TodayRow -> "t:" + row.item.text
            is Row.OngoingHeader -> "ongoing"
            is Row.OngoingRow -> "o:" + row.item.key
            is Row.OngoingToggle -> "ongoing-toggle"
        }
        while (!seen.add(k)) k += "+"
        return ids.getOrPut(k) { ids.size.toLong() + 1 }
    }

    private fun rows(): List<Row> {
        notificationsFrom?.let { apps ->
            val out = mutableListOf<Row>()
            if (dismissMode) out += Row.DismissHint
            val items = EventsStore.items.filter { (apps.isEmpty() || it.pkg in apps) &&
                EventsClassifier.classify(context, it) == EventsClassifier.Section.NOTIFICATIONS }
            if (items.isNotEmpty()) layout(EventsClassifier.Section.NOTIFICATIONS.key, items, out)
            return out
        }
        val out = mutableListOf<Row>(Row.Top)
        if (dismissMode) out += Row.DismissHint
        if (!EventsStore.isEnabled(context)) { out += Row.Permission; return out }
        val groups = EventsSections.groups(context)
        val bySection = EventsStore.items.groupBy { EventsClassifier.place(context, it, groups) }
        fun section(key: String, title: String, extra: List<Row> = emptyList()) {
            val items = bySection[key].orEmpty()
            if (items.isEmpty() && extra.isEmpty()) return
            out += Row.Section(key, title, items.size)
            out += extra
            layout(key, items, out)
        }
        // Android extras → Today: one-line items above Notifications.
        val today = if (Today.on(context)) Today.items(context, agenda) else emptyList()
        if (today.isNotEmpty()) { out += Row.TodayHeader(); today.forEach { out += Row.TodayRow(it) } }
        var notifications = bySection[EventsClassifier.Section.NOTIFICATIONS.key].orEmpty()
        // Android extras → Priority people: their notifications (any app) first, grouped under them.
        val priority = mutableListOf<Row.PriorityGroup>()
        Priority.clearCache()  // contacts change: match afresh on each refresh
        if (Priority.on(context) && Priority.ids(context).isNotEmpty()) {
            val ids = Priority.ids(context)
            val byPerson = notifications.groupBy { Priority.contactOf(context, it) }.filterKeys { it in ids }
            byPerson.entries.sortedByDescending { en -> en.value.maxOf { it.time } }.forEach { (id, list) ->
                Priority.person(context, id)?.let { priority += Row.PriorityGroup(it, list.sortedByDescending { e -> e.time }) }
            }
            val taken = priority.flatMap { it.items }.toSet()
            notifications = notifications.filter { it !in taken }
        }
        // Ongoing notifications (Settings → Events → Ongoing): their own one-line section here, folded at the end of
        // Notifications, full rows first under Notifications, or not shown.
        val ongoingMode = EventsOptions.ongoing(context)
        val byChoice = if (ongoingMode == EventsOptions.ONGOING_OFF) emptyMap() else EventsStore.live.groupBy { EventsClassifier.ongoing(context, it) }
        val ongoing = byChoice[null].orEmpty()
        val lowOngoing = byChoice[EventsClassifier.Section.LOW].orEmpty()
        if (ongoingMode == EventsOptions.ONGOING_SECTION && ongoing.isNotEmpty()) {
            out += Row.OngoingHeader(); ongoing.forEach { out += Row.OngoingRow(it) }
        }
        val pinned = if (ongoingMode == EventsOptions.ONGOING_TOP) ongoing else emptyList()
        fun notificationsSection() {
            // As on the N9, no notifications means no Notifications section at all (no header, no message).
            if (notifications.isNotEmpty() || pinned.isNotEmpty() || priority.isNotEmpty()) {
                out += Row.Section(EventsClassifier.Section.NOTIFICATIONS.key, EventsClassifier.Section.NOTIFICATIONS.title, notifications.size + priority.sumOf { it.items.size })
                pinned.forEach { out += Row.Event(it, live = true) }
                out += priority
                if (notifications.isNotEmpty()) layout(EventsClassifier.Section.NOTIFICATIONS.key, notifications, out)
            }
            if (ongoingMode == EventsOptions.ONGOING_FOLDED && ongoing.isNotEmpty()) {
                out += Row.OngoingToggle(ongoing.size, ongoingOpen)
                if (ongoingOpen) ongoing.forEach { out += Row.OngoingRow(it) }
            }
            // Android extras → Keep dismissed notifications: faded rows at the end of Notifications (alone,
            // with no header above, when there are no current ones).
            if (Ghosts.on(context)) Ghosts.list(context).takeIf { it.isNotEmpty() }?.let { out += Row.Ghosts(it) }
        }
        fun feedSection() {
            // Feed: the user's RSS feeds alongside apps filed under Feed.
            // Nothing to read means no Feed section at all, as with Notifications (2026-11-22, user).
            val feedRows = if (Feeds.feeds(context).isEmpty()) emptyList()
                else Feeds.forEvents(Feeds.items(context), Feeds.hiddenInEvents(context)).filter { it.id !in swipedFeeds }.take(FEED_ROWS).map { Row.FeedEntry(it) }
            section(EventsClassifier.Section.FEED.key, EventsClassifier.Section.FEED.title, feedRows)
        }
        // No entries left today: no heading either.
        fun calendarSection() {
            // Today's upcoming events already list today's agenda: no second Calendar section then.
            val line = Prefs.eventsStyle(context, EventsClassifier.Section.CALENDAR.key) == EventsClassifier.Style.LINE
            val entries: List<Row> = if (Today.on(context) && "upcoming" in Today.shown(context)) emptyList()
                else agenda.map { Row.AgendaRow(it, line) }
            section(EventsClassifier.Section.CALENDAR.key, EventsClassifier.Section.CALENDAR.title, entries)
        }
        // Settings → Events → Order and layout: what comes first, and the user's own groups among it.
        EventsSections.order(context).forEach { key ->
            when (key) {
                EventsClassifier.Section.CALENDAR.key -> calendarSection()
                EventsClassifier.Section.NOTIFICATIONS.key -> notificationsSection()
                EventsClassifier.Section.FEED.key -> feedSection()
                else -> groups.firstOrNull { it.id == key }?.let { section(it.id, it.name) }
            }
        }
        val low = bySection[EventsClassifier.Section.LOW.key].orEmpty()
        if (low.isNotEmpty() || lowOngoing.isNotEmpty()) {
            out += Row.LowToggle(low.size + lowOngoing.size, lowOpen)
            if (lowOpen) {
                lowOngoing.forEach { out += Row.OngoingRow(it) }
                if (low.isNotEmpty()) layout(EventsClassifier.Section.LOW.key, low, out)
            }
        }
        return out
    }

    /**
     * Lays [items] out in the layout of the section [place], each application in its own where the user gave it one.
     * Newest first throughout: a group stands where its newest is.
     */
    private fun layout(place: String, items: List<EventItem>, out: MutableList<Row>) {
        val base = Prefs.eventsStyle(context, place)
        class Block(val time: Long, val rows: List<Row>)
        val blocks = mutableListOf<Block>()
        items.groupBy { it.pkg }.forEach { (pkg, g) ->
            val key = "$place/$pkg"
            val open = key in expanded
            fun block(vararg r: Row) = blocks.add(Block(g[0].time, r.toList()))
            when (Prefs.eventsAppStyle(context, pkg) ?: base) {
                EventsClassifier.Style.INDIVIDUAL -> g.forEach { blocks += Block(it.time, listOf(Row.Event(it))) }
                EventsClassifier.Style.LINE -> g.forEach { blocks += Block(it.time, listOf(Row.Line(it))) }
                EventsClassifier.Style.LINES -> if (g.size == 1) block(Row.Event(g[0])) else block(Row.Lines(key, g, open))
                EventsClassifier.Style.CARD -> block(Row.Card(g))
                EventsClassifier.Style.STACK -> if (g.size == 1) block(Row.Event(g[0], card = true))
                    else if (open) block(Row.Stack(key, g.take(0)), *g.map { Row.Event(it, card = true) }.toTypedArray())
                    else block(Row.Stack(key, g))
                EventsClassifier.Style.GROUPED -> if (g.size == 1) block(Row.Event(g[0]))
                    else if (open) block(Row.Group(key, g, true), *g.map { Row.Event(it, nested = true) }.toTypedArray())
                    else block(Row.Group(key, g, false))
            }
        }
        blocks.sortedByDescending { it.time }.forEach { out += it.rows }
    }

    private fun toggle(key: String) {
        if (!expanded.remove(key)) expanded += key
        refresh()
    }

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var rows = rows()
        private var rowIds = LongArray(0)
        init { setHasStableIds(true) }
        fun rowAt(position: Int) = rows.getOrNull(position)
        fun all(): List<Row> = rows

        override fun getItemCount(): Int {
            rows = rows()
            val seen = mutableSetOf<String>()
            rowIds = LongArray(rows.size) { idOf(rows[it], seen) }
            return rows.size
        }
        override fun getItemId(position: Int) = rowIds.getOrElse(position) { RecyclerView.NO_ID }
        override fun getItemViewType(position: Int) = when (rows[position]) {
            Row.Top -> 0; Row.Permission -> 1; is Row.Message -> 2; is Row.Event -> 3; is Row.Group -> 4
            is Row.Section -> 5; is Row.Card -> 6; is Row.Stack -> 7; is Row.AgendaRow -> if ((rows[position] as Row.AgendaRow).line) 14 else 8; is Row.LowToggle -> 9
            Row.DismissHint -> 10; is Row.FeedEntry -> 11; is Row.Ghosts -> 12; is Row.TodayHeader -> 13; is Row.TodayRow -> 14; is Row.PriorityGroup -> 15
            is Row.OngoingHeader -> 16; is Row.OngoingRow -> 17; is Row.OngoingToggle -> 18
            is Row.Lines -> 19; is Row.Line -> 20
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val ctx = parent.context
            val v: View = when (viewType) {
                0 -> TopRow(ctx)
                1 -> message(ctx, "Allow notification access to see your events here").apply {
                    setBackgroundColor(N9.CARD)
                    setTextColor(N9.TEXT)
                    setOnClickListener {
                        ctx.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                }
                2 -> message(ctx, "")
                4 -> GroupRow(ctx)
                5 -> SectionRow(ctx)
                6 -> CardRow(ctx)
                7 -> StackRow(ctx)
                8 -> AgendaView(ctx)
                9 -> LowRow(ctx)
                11 -> FeedRow(ctx)
                12 -> GhostView(ctx)
                13 -> SectionRow(ctx).apply { bindToday() }
                14 -> TodayView(ctx)
                15 -> PriorityView(ctx)
                16 -> SectionRow(ctx).apply { bindOngoing() }
                17 -> OngoingView(ctx)
                18 -> LowRow(ctx)
                19 -> LinesView(ctx)
                20 -> OngoingView(ctx)
                10 -> TextView(ctx).apply {
                    text = "Swipe entries away to dismiss them \u00b7 tap one for more" + if (embedded) " \u00b7 tap here to finish" else ""
                    setTextColor(if (embedded) N9.TEXT else N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT
                    gravity = Gravity.CENTER
                    setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
                    // The other views' toolbar ends edit mode; in the status menu there is none, and this does.
                    if (embedded) background = GradientDrawable().apply { cornerRadius = dp(10f).toFloat(); setColor(N9.ACCENT) }
                    if (embedded) setOnClickListener { setDismissMode(false) }
                }
                else -> EventRow(ctx)
            }
            v.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                if (viewType == 1 || viewType == 10) setMargins(dp(16f), dp(8f), dp(16f), dp(4f))
            }
            return object : RecyclerView.ViewHolder(v) {}
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            // A recycled row never keeps a slide's clip or offset from its last item.
            if (h.itemView.getTag(R.id.events_slide) == null) { h.itemView.clipBounds = null; h.itemView.translationY = 0f }
            val keys = if (selecting) keysOf(rows[position]) else emptyList()
            val ticked = keys.isNotEmpty() && picked.containsAll(keys)
            h.itemView.foreground = if (ticked) PickedMark(context) else null
            h.itemView.isSelected = ticked
            when (val row = rows[position]) {
                Row.Top -> (h.itemView as TopRow).bind()
                is Row.Message -> (h.itemView as TextView).text = row.text
                is Row.Event -> (h.itemView as EventRow).bind(row.item, row.nested, row.card, row.live)
                is Row.Group -> (h.itemView as GroupRow).bind(row)
                is Row.Section -> (h.itemView as SectionRow).bind(row)
                is Row.Card -> (h.itemView as CardRow).bind(row.items)
                is Row.Stack -> (h.itemView as StackRow).bind(row)
                is Row.AgendaRow -> (h.itemView as? TodayView)?.bind(Agenda.line(context, row.entry)) ?: (h.itemView as AgendaView).bind(row.entry)
                is Row.Lines -> (h.itemView as LinesView).bind(row)
                is Row.Line -> (h.itemView as OngoingView).bind(row.item, dated = true)
                is Row.LowToggle -> (h.itemView as LowRow).bind(row)
                is Row.FeedEntry -> (h.itemView as FeedRow).bind(row.item)
                is Row.Ghosts -> (h.itemView as GhostView).bind(row.ghosts)
                is Row.TodayHeader -> (h.itemView as SectionRow).bindToday()
                is Row.TodayRow -> (h.itemView as TodayView).bind(row.item)
                is Row.PriorityGroup -> (h.itemView as PriorityView).bind(row)
                is Row.OngoingHeader -> (h.itemView as SectionRow).bindOngoing()
                is Row.OngoingRow -> (h.itemView as OngoingView).bind(row.item)
                is Row.OngoingToggle -> (h.itemView as LowRow).bind(row)
                else -> Unit
            }
        }
    }

    /** Date, and the weather when enabled. */
    private inner class TopRow(ctx: Context) : LinearLayout(ctx) {
        private val day = TextView(ctx).apply { setTextColor(N9.TEXT); textSize = 30f; typeface = N9.FONT_LIGHT }
        private val date = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT }
        private val temp = TextView(ctx).apply { setTextColor(N9.TEXT); textSize = 30f; typeface = N9.FONT_LIGHT; gravity = Gravity.END; contentDescription = "weather temperature"; includeFontPadding = false }
        private val icon = android.widget.ImageView(ctx).apply { contentDescription = "weather symbol" }
        private val skyRule = View(ctx).apply { setBackgroundColor(N9.DIVIDER) }
        private val sky = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT; gravity = Gravity.CENTER_HORIZONTAL; contentDescription = "weather place" }

        init {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(6f), dp(16f), dp(14f))
            addView(LinearLayout(ctx).apply { orientation = VERTICAL; addView(day); addView(date) },
                LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            // N9: the place in small bold type over a thin line, then the temperature with the
            // weather symbol beside it, all centred on the line.
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(sky)
                // A fixed-width line: a full-width one would claim the whole row from the date.
                addView(skyRule, LayoutParams(dp(150f), dp(1f)).apply { topMargin = dp(4f); bottomMargin = dp(2f) })
                // Wrapped, so the temperature and symbol sit centred under the place (a full-width
                // row left-aligned them).
                addView(LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(temp, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.CENTER_VERTICAL })
                    addView(icon, LayoutParams(dp(48f), dp(48f)).apply { marginStart = dp(10f); gravity = Gravity.CENTER_VERTICAL })
                }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
            })
            setOnClickListener { setDismissMode(false) }
        }

        fun bind() {
            val now = System.currentTimeMillis()
            day.text = DateFormat.format("EEEE", now)
            date.text = DateUtils.formatDateTime(context, now, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_NO_YEAR)
            val w = Weather.current
            temp.text = w?.let { "${it.temperature}${it.unit}" }.orEmpty()
            icon.setImageDrawable(w?.takeIf { it.code >= 0 }?.let { WeatherIcon(it.code, it.day) })
            icon.visibility = if (icon.drawable == null) GONE else VISIBLE
            // The place; the description only when there's no symbol to show it.
            sky.text = w?.let { it.place ?: it.description }
                ?: if (Prefs.weatherEnabled(context) && Weather.place(context) == null) Weather.NO_DATA else ""
            sky.typeface = N9.FONT_BOLD
            sky.setTextColor(N9.TEXT)
            skyRule.visibility = if (sky.text.isEmpty()) GONE else VISIBLE
        }
    }

    /** Section title; Notifications also carries Clear. */
    private inner class SectionRow(ctx: Context) : LinearLayout(ctx) {
        private val title = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT_BOLD }
        private val rule = View(ctx).apply { setBackgroundColor(N9.DIVIDER) }
        private val clear = TextView(ctx).apply {
            text = "Clear"
            setTextColor(N9.TEXT)
            textSize = 14f
            typeface = N9.FONT_BOLD
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            background = N9.sectionButton(context)
        }
        private var section = EventsClassifier.Section.NOTIFICATIONS.key
        private val refreshButton = TextView(ctx).apply {
            text = "Refresh"
            setTextColor(N9.TEXT)
            textSize = 14f
            typeface = N9.FONT_BOLD
            setPadding(dp(18f), dp(5f), dp(18f), dp(5f))
            background = N9.sectionButton(context)
            setOnClickListener { Feeds.refresh(context, force = true) }
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(12f), dp(16f), dp(8f))
            // N9 group header: label, then a thin line running to the right edge.
            addView(title)
            addView(rule, LayoutParams(0, dp(1f), 1f).apply { marginStart = dp(12f); marginEnd = dp(12f) })
            addView(clear)
            addView(refreshButton, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
            clear.setOnClickListener {
                // Clears that section only.
                // Clear also clears the kept dismissed ones, and the cleared ones are not kept.
                if (section == EventsClassifier.Section.NOTIFICATIONS.key) { Ghosts.suppress(); Ghosts.expireAll(context); refresh() }
                EventsStore.items.filter { EventsClassifier.place(context, it) == section }
                    .forEach { EventsStore.service?.cancelNotification(it.key) }
            }
        }

        /** The Today header: title and rule only. */
        fun bindToday() {
            title.text = "Today"; clear.visibility = GONE; refreshButton.visibility = GONE
        }

        fun bindOngoing() {
            title.text = "Ongoing"; clear.visibility = GONE; refreshButton.visibility = GONE
        }

        fun bind(r: Row.Section) {
            section = r.key
            title.text = r.title
            clear.visibility = if (r.count > 0 || (r.key == EventsClassifier.Section.NOTIFICATIONS.key &&
                Ghosts.on(context) && Ghosts.list(context).isNotEmpty())) VISIBLE else GONE
            // N9: the Feed carries Refresh.
            val feed = r.key == EventsClassifier.Section.FEED.key && Feeds.feeds(context).isNotEmpty()
            refreshButton.visibility = if (feed) VISIBLE else GONE
            refreshButton.text = if (Feeds.refreshing) "Refreshing\u2026" else "Refresh"
        }
    }

    private fun message(ctx: Context, s: String) = TextView(ctx).apply {
        text = s
        setTextColor(N9.TEXT_SECONDARY)
        textSize = 16f
        typeface = N9.FONT_LIGHT
        gravity = Gravity.CENTER
        setPadding(dp(16f), dp(24f), dp(16f), dp(24f))
    }

    private inner class EventRow(ctx: Context) : LinearLayout(ctx) {
        private val icon = ImageView(ctx)
        private val title = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private val time = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 12f; typeface = N9.FONT }
        private val body = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        }
        private var item: EventItem? = null
        private val status = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 13f; typeface = N9.FONT; text = "Ongoing"; visibility = GONE
        }
        /** Live update progress: a flat bar, app colour on dark grey. */
        private val bar = object : View(ctx) {
            var fraction = 0f; var color = N9.ACCENT
            private val p = android.graphics.Paint()
            override fun onDraw(c: android.graphics.Canvas) {
                p.color = 0xFF3A3A3A.toInt(); c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), p)
                p.color = color; c.drawRect(0f, 0f, width * fraction, height.toFloat(), p)
            }
        }.apply { visibility = GONE; contentDescription = "Live update progress" }

        init {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            addView(icon, LayoutParams(dp(56f), dp(56f)).apply { marginEnd = dp(14f) })
            val titleRow = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(time)
            }
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(titleRow)
                addView(body)
                addView(status)
                addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(5f)).apply { topMargin = dp(6f) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { item?.let { e -> onTap(e) { open(e) } } }
            setOnLongClickListener { item?.let { onLongPress(it) } ?: onLongPress(); true }
        }

        fun bind(e: EventItem, nested: Boolean, card: Boolean = false, live: Boolean = false) {
            item = e
            status.visibility = if (live) VISIBLE else GONE
            bar.visibility = if (live) VISIBLE else GONE
            if (live) {
                bar.fraction = if (e.indeterminate || e.progressMax <= 0) 1f else e.progress.toFloat() / e.progressMax
                bar.color = if (e.color != 0 && android.graphics.Color.alpha(e.color) == 255) e.color else N9.ACCENT
                bar.invalidate()
            }
            val app = iconFor(e)
            val picture = EventPicture.bitmap(context, e, app, dp(56f)) { refresh() }
            // One of an open group: under the group's text, or with its own picture beside it.
            val small = nested && picture != null
            setPadding(dp(if (small) 36f else if (nested) 86f else 16f), dp(10f), dp(16f), dp(10f))
            (icon.layoutParams as LayoutParams).apply {
                val side = dp(if (small) 40f else 56f)
                width = side; height = side; marginEnd = dp(if (small) 10f else 14f)
            }
            background = if (card) cardBackground() else null
            (layoutParams as? MarginLayoutParams)?.setMargins(if (card) dp(10f) else 0, if (card) dp(3f) else 0,
                if (card) dp(10f) else 0, if (card) dp(3f) else 0)
            icon.visibility = if (nested && !small) GONE else VISIBLE
            icon.setImageBitmap(picture ?: app)
            title.text = e.title.ifEmpty { e.text }
            body.text = if (e.title.isEmpty()) "" else e.text
            body.visibility = if (body.text.isEmpty()) GONE else VISIBLE
            time.text = if (DateUtils.isToday(e.time)) DateFormat.getTimeFormat(context).format(e.time)
            else DateFormat.getDateFormat(context).format(e.time)
        }
    }

    private val fallbackIcons = mutableMapOf<String, android.graphics.Bitmap>()

    /** App icon, or the notification's own small icon on a dark tile when the app is not visible to us. */
    private fun iconFor(e: EventItem): android.graphics.Bitmap? =
        AppRepository.iconFor(context, e.pkg) ?: fallbackIcons.getOrPut(e.pkg) {
            val px = dp(58f)
            val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
            val c = android.graphics.Canvas(bmp)
            c.drawPath(IconFactory.shape(px.toFloat()), android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = N9.TILE })
            e.smallIcon?.loadDrawable(context)?.mutate()?.apply {
                setTint(N9.TEXT)
                val inset = px / 4
                setBounds(inset, inset, px - inset, px - inset)
                draw(c)
            }
            bmp
        }

    private fun appLabel(pkg: String): String {
        val pm = context.packageManager
        return runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
    }

    /** Collapsed: app name, newest event and a count. Tap toggles the list of that app's events. */
    /** An RSS item, N9 Feed style: site icon, bold title, the text, then source and time. */
    private inner class FeedRow(ctx: Context) : LinearLayout(ctx) {
        private val icon = ImageView(ctx)
        private val title = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private val text = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 14f; typeface = N9.FONT
            maxLines = 4; ellipsize = TextUtils.TruncateAt.END
        }
        private val meta = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 12f; typeface = N9.FONT
        }
        private var item: Feeds.Item? = null
        private fun picture() = ImageView(context).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP; visibility = GONE; contentDescription = "Picture"
        }
        /** The post's picture (Settings → Events → Pictures in feeds): a squircle beside the text, or wide under it. */
        private val small = picture().apply { IconFactory.clipView(this) }
        private val large = picture().apply {
            outlineProvider = object : android.view.ViewOutlineProvider() {
                override fun getOutline(v: View, o: android.graphics.Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(8f).toFloat())
            }
            clipToOutline = true
        }

        init {
            id = R.id.feed_post
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(12f))
            addView(icon, LayoutParams(dp(56f), dp(56f)).apply { marginEnd = dp(14f) })
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(title)
                addView(text)
                addView(large, LayoutParams(LayoutParams.MATCH_PARENT, dp(170f)).apply { topMargin = dp(8f) })
                addView(meta, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(4f) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(small, LayoutParams(dp(76f), dp(76f)).apply { marginStart = dp(12f); topMargin = dp(4f) })
            setOnClickListener {
                val i = item ?: return@setOnClickListener
                if (dismissMode) feedMenu(i) else runCatching { context.startActivity(Feeds.openItem(i.id, i.link, feedUrl = null)) }
            }
        }

        fun bind(item: Feeds.Item) {
            this.item = item
            // As on the N9: the feed's name, then "title: summary", then the time.
            title.text = item.feedTitle
            text.text = if (item.summary.isEmpty()) item.title else "${item.title}: ${item.summary}"
            meta.text = if (DateUtils.isToday(item.time)) DateFormat.getTimeFormat(context).format(java.util.Date(item.time))
                else DateUtils.formatDateTime(context, item.time, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH)
            icon.setImageDrawable(Feeds.feedIcon(context))
            small.visibility = GONE; large.visibility = GONE; small.setImageDrawable(null); large.setImageDrawable(null)
            val (view, px) = when (Prefs.eventsFeedPictures(context)) {
                Prefs.PICTURES_SMALL -> small to dp(76f)
                Prefs.PICTURES_LARGE -> large to dp(170f)
                else -> return
            }
            fun show(b: android.graphics.Bitmap) { view.setImageBitmap(b); view.visibility = VISIBLE }
            FeedPicture.get(context, item, px) { b -> if (this.item === item) show(b) }?.let(::show)
        }
    }

    private inner class GroupRow(ctx: Context) : LinearLayout(ctx) {
        private val icon = ImageView(ctx)
        private val title = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private val count = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 12f; typeface = N9.FONT_BOLD
            gravity = Gravity.CENTER
            minWidth = dp(24f)
            setPadding(dp(7f), dp(1f), dp(7f), dp(1f))
            background = SquircleBox(N9.ACCENT)
        }
        private val body = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private val latest = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 12f; typeface = N9.FONT
        }
        private var pkg = ""

        init {
            orientation = HORIZONTAL
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            addView(icon, LayoutParams(dp(56f), dp(56f)).apply { marginEnd = dp(14f) })
            val titleRow = LinearLayout(ctx).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                addView(count)
            }
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(titleRow)
                addView(body)
                addView(latest)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { onGroupTap(key, items) }
            setOnLongClickListener { onLongPress(); true }
        }

        private var key = ""
        private var items: List<EventItem> = emptyList()

        fun bind(g: Row.Group) {
            key = g.key
            items = g.items
            pkg = g.items.first().pkg
            icon.setImageBitmap(iconFor(g.items.first()))
            // N9: "3 new messages", then who they're from, then when the latest arrived.
            val n = g.items.size
            title.text = groupTitle(g.items)
            count.visibility = GONE
            body.text = if (g.open) "Tap to collapse"
                else g.items.map { it.title }.filter { it.isNotEmpty() }.distinct().joinToString(", ")
            latest.text = "Latest " + DateFormat.getTimeFormat(context).format(java.util.Date(g.items.first().time))
        }
    }

    /**
     * What a group is, never "from <app>" (an app name there reads like a sender): "2 missed calls",
     * "3 new messages", "2 new emails", else "2 <App> notifications". Who it's from goes underneath.
     */
    internal fun groupTitle(items: List<EventItem>): String {
        val n = items.size
        fun all(p: (EventItem) -> Boolean) = items.all(p)
        return when {
            all { it.category == android.app.Notification.CATEGORY_MISSED_CALL || it.channelId.contains("missed", true) } ->
                if (n == 1) "1 missed call" else "$n missed calls"
            all { it.category == android.app.Notification.CATEGORY_EMAIL } -> "$n new emails"
            all { it.category == android.app.Notification.CATEGORY_MESSAGE || it.category == android.app.Notification.CATEGORY_EMAIL } -> "$n new messages"
            else -> "$n ${appLabel(items.first().pkg)} notifications"
        }
    }

    /** Flat N9 surface (no rounded cards on home views); used only by the Android/iPhone-style layouts. */
    private fun cardBackground() = GradientDrawable().apply { setColor(N9.CARD) }

    /** Android style: one card per app, its notifications listed inside. */
    private inner class CardRow(ctx: Context) : LinearLayout(ctx) {
        init {
            orientation = VERTICAL
            setPadding(dp(14f), dp(10f), dp(14f), dp(10f))
            background = cardBackground()
        }

        fun bind(items: List<EventItem>) {
            (layoutParams as? MarginLayoutParams)?.setMargins(dp(10f), dp(4f), dp(10f), dp(4f))
            removeAllViews()
            val first = items.first()
            setOnClickListener { if (dismissMode) groupMenu(items) }
            isClickable = dismissMode
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(ImageView(context).apply { setImageBitmap(iconFor(first)) }, LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(8f) })
                addView(TextView(context).apply {
                    text = appLabel(first.pkg); setTextColor(N9.TEXT_SECONDARY); textSize = 13f; typeface = N9.FONT
                })
            })
            items.take(5).forEach { e ->
                addView(TextView(context).apply {
                    text = listOf(e.title, e.text).filter { it.isNotEmpty() }.joinToString(": ")
                    setTextColor(N9.TEXT); textSize = 14f; typeface = N9.FONT
                    maxLines = 2; ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(6f), 0, 0)
                    setOnClickListener { onTap(e) { open(e) } }
                    setOnLongClickListener { onLongPress(e); true }
                })
            }
            if (items.size > 5) addView(TextView(context).apply {
                text = "+${items.size - 5} more"; setTextColor(N9.TEXT_SECONDARY); textSize = 13f; setPadding(0, dp(6f), 0, 0)
            })
        }
    }

    /** iPhone style: the newest notification on top of a stack; tap to fan it out. */
    private inner class StackRow(ctx: Context) : FrameLayout(ctx) {
        private val layers = List(2) { View(ctx) }
        private val top = EventRow(ctx)
        private val collapse = TextView(ctx).apply {
            text = "Show less"; setTextColor(N9.ACCENT); textSize = 13f; typeface = N9.FONT_BOLD
            setPadding(dp(16f), dp(8f), dp(16f), dp(4f))
        }
        private var key = ""

        init {
            layers.forEachIndexed { i, v ->
                v.background = GradientDrawable().apply { setColor(if (i == 0) 0xFF141414.toInt() else 0xFF181818.toInt()) }
                addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT).apply {
                    val inset = dp(10f + 8f * (2 - i))
                    setMargins(inset, dp(3f) + dp(6f) * (2 - i), inset, 0)
                })
            }
            addView(top, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { setMargins(0, 0, 0, dp(12f)) })
            addView(collapse, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.END))
            collapse.setOnClickListener { toggle(key) }
        }

        fun bind(r: Row.Stack) {
            key = r.key
            val open = r.items.isEmpty()
            layers.forEach { it.visibility = if (open) GONE else VISIBLE }
            top.visibility = if (open) GONE else VISIBLE
            collapse.visibility = if (open) VISIBLE else GONE
            if (!open) {
                top.bind(r.items.first(), nested = false, card = true)
                top.setOnClickListener { onGroupTap(key, r.items) }
            }
        }
    }

    /** A calendar entry for today. */
    private inner class AgendaView(ctx: Context) : LinearLayout(ctx) {
        private val time = TextView(ctx).apply { setTextColor(N9.ACCENT); textSize = 14f; typeface = N9.FONT_BOLD; minWidth = dp(64f) }
        private val title = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private var entry: Agenda.Entry? = null

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            addView(time)
            addView(title, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { entry?.let { e -> runCatching { context.startActivity(e.intent()) } } }
        }

        fun bind(e: Agenda.Entry) {
            entry = e
            time.text = if (e.allDay) "All day" else DateFormat.getTimeFormat(context).format(e.begin)
            title.text = e.title
        }
    }

    /** "Low priority (12)" or "Ongoing (2)"; tap to show or hide them. */
    private inner class LowRow(ctx: Context) : LinearLayout(ctx) {
        private val label = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT_BOLD }
        private val state = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT }

        init {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16f), dp(16f), dp(16f), dp(8f))
            addView(label)
            addView(View(ctx).apply { setBackgroundColor(N9.DIVIDER) },
                LayoutParams(0, dp(1f), 1f).apply { marginStart = dp(12f); marginEnd = dp(12f) })
            addView(state)
            setOnClickListener { if (ongoingRow) ongoingOpen = !ongoingOpen else lowOpen = !lowOpen; refresh() }
        }
        private var ongoingRow = false

        fun bind(r: Row.LowToggle) {
            ongoingRow = false
            label.text = "${EventsClassifier.Section.LOW.title} (${r.count})"
            state.text = if (r.open) "Hide" else "Show"
        }

        /** Settings → Events → Ongoing: Folded. */
        fun bind(r: Row.OngoingToggle) {
            ongoingRow = true
            label.text = "Ongoing (${r.count})"
            state.text = if (r.open) "Hide" else "Show"
        }
    }

    /**
     * Ghost rows (story Phone v2 → Try it: ghost rows): the kept dismissed notifications as ONE item.
     * Whole rows fade gently (0.5, then -0.05 a row); a half row is cut and masked so it fades only
     * where it slips under the next header. Tap: the Earlier page. Swipe in dismiss mode: they all expire.
     */
    private inner class GhostView(ctx: Context) : LinearLayout(ctx) {
        var half = false; private set
        private var shownTop: String? = null
        private var shown = emptyList<String>()

        init {
            orientation = VERTICAL
            setOnClickListener { context.startActivity(Intent(context, EarlierActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            // N9: long-press is dismiss mode, as on every Events item; then a swipe expires them all.
            setOnLongClickListener { onLongPress(); true }
        }

        fun bind(all: List<Ghosts.Ghost>) {
            val big = Ghosts.big(context)
            val amount = Ghosts.rows(context)
            val whole = amount.toInt()
            half = amount % 1f != 0f
            val vis = all.take(whole + if (half) 1 else 0)
            half = half && vis.size == whole + 1
            contentDescription = "Earlier notifications (${all.size})"
            removeAllViews()
            vis.forEachIndexed { i, g ->
                val row = if (big) EventRow(context).apply {
                    layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                    bind(EventItem(g.key, g.pkg, g.title, g.text, g.time, null, false, null), nested = false)
                    setOnClickListener(null); setOnLongClickListener(null); isClickable = false; isLongClickable = false
                    importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                } else smallRow(g)
                val cut = half && i == whole
                val v = if (cut) FadeClip(context, dp(if (big) 40f else 16f)).apply { addView(row) } else row
                v.alpha = 0.5f - i * 0.05f
                v.tag = "ghost:" + g.id
                addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
            // Dismissing: the new one drops in as the top ghost row and settles to ghost opacity.
            val top = vis.firstOrNull()?.id
            if (top != null && shownTop != null && top != shownTop && top !in shown) getChildAt(0)?.let { v ->
                val target = v.alpha
                v.alpha = 0.9f; v.translationY = -dp(28f).toFloat(); v.scaleX = 1.03f; v.scaleY = 1.03f
                v.animate().alpha(target).translationY(0f).scaleX(1f).scaleY(1f).setStartDelay(200).setDuration(400)
                    .setInterpolator(android.view.animation.OvershootInterpolator(1.3f)).start()
            }
            shownTop = top; shown = vis.map { it.id }
        }

        private fun smallRow(g: Ghosts.Ghost) = LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(30f)
            setPadding(dp(16f), 0, dp(16f), 0)
            addView(ImageView(context).apply {
                setImageBitmap(iconFor(EventItem(g.key, g.pkg, g.title, g.text, g.time, null, false, null)))
                scaleType = ImageView.ScaleType.FIT_CENTER
            }, LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(10f) })
            addView(TextView(context).apply {
                text = listOf(g.title, g.text).filter { it.isNotEmpty() }.joinToString(": ")
                setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(TextView(context).apply {
                text = if (DateUtils.isToday(g.time)) DateFormat.getTimeFormat(context).format(g.time)
                    else DateFormat.getDateFormat(context).format(g.time)
                setTextColor(N9.TEXT); textSize = 13f; typeface = N9.FONT
            }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10f) })
        }
    }

    /** A row cut to [h] px, faded out towards its bottom (mask: opaque to 20%, then to transparent). */
    private class FadeClip(ctx: Context, private val h: Int) : FrameLayout(ctx) {
        private val paint = android.graphics.Paint().apply {
            xfermode = android.graphics.PorterDuffXfermode(android.graphics.PorterDuff.Mode.DST_IN)
        }
        init { setWillNotDraw(false) }
        override fun onMeasure(w: Int, hs: Int) {
            val c = getChildAt(0)
            c?.measure(w, MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            setMeasuredDimension(MeasureSpec.getSize(w), h)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            getChildAt(0)?.let { it.layout(0, 0, it.measuredWidth, it.measuredHeight) }
        }
        override fun dispatchDraw(c: android.graphics.Canvas) {
            val save = c.saveLayer(0f, 0f, width.toFloat(), height.toFloat(), null)
            super.dispatchDraw(c)
            paint.shader = android.graphics.LinearGradient(0f, 0f, 0f, height.toFloat(),
                intArrayOf(0xFF000000.toInt(), 0xFF000000.toInt(), 0x00000000), floatArrayOf(0f, 0.2f, 1f),
                android.graphics.Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
            c.restoreToCount(save)
        }
    }

    /** Dismissing folds a notification out of the list: fade, a slight drop, then the rest closes up. */
    private inner class FoldAnimator : androidx.recyclerview.widget.DefaultItemAnimator() {
        private val folding = mutableSetOf<RecyclerView.ViewHolder>()
        private val sliding = mutableSetOf<RecyclerView.ViewHolder>()
        init { removeDuration = 250; moveDuration = 300 }

        /**
         * A new notification slides down from under the header of its section (or the row above
         * it): it is clipped to its own place, so it never draws over the label and separator.
         * Other rows (date, headers, feeds, faded rows) appear as before.
         */
        override fun animateAdd(holder: RecyclerView.ViewHolder): Boolean {
            val v = holder.itemView
            if (v !is EventRow && v !is CardRow && v !is GroupRow && v !is StackRow && v !is PriorityView) return super.animateAdd(holder)
            sliding += holder
            dispatchAddStarting(holder)
            // Hidden in its place until the rows under it have moved down to make room.
            v.clipBounds = android.graphics.Rect(0, 0, 0, 0)
            v.post {
                // Not on screen any more (the page rebuilt, the row recycled): show it where it is. Left clipped, it
                // stayed an empty gap under its header until the launcher restarted (2026-11-22).
                if (!v.isAttachedToWindow || v.height == 0 || holder !in sliding) { slid(holder); v.clipBounds = null; return@post }
                val h = v.height
                android.animation.ValueAnimator.ofFloat(-h.toFloat(), 0f).apply {
                    startDelay = moveDuration
                    duration = 420
                    interpolator = android.view.animation.DecelerateInterpolator(1.8f)
                    addUpdateListener {
                        val t = it.animatedValue as Float
                        v.translationY = t
                        v.clipBounds = android.graphics.Rect(0, (-t).toInt(), v.width, v.height)
                    }
                    addListener(object : android.animation.AnimatorListenerAdapter() {
                        override fun onAnimationEnd(a: android.animation.Animator) = slid(holder)
                    })
                    v.setTag(R.id.events_slide, this)
                    start()
                }
            }
            return false
        }
        private fun slid(holder: RecyclerView.ViewHolder) {
            if (!sliding.remove(holder)) return
            val v = holder.itemView
            v.translationY = 0f; v.clipBounds = null; v.setTag(R.id.events_slide, null)
            dispatchAddFinished(holder); if (!isRunning) dispatchAnimationsFinished()
        }
        private fun stopSlide(holder: RecyclerView.ViewHolder) {
            (holder.itemView.getTag(R.id.events_slide) as? android.animation.Animator)?.cancel()
            slid(holder)
        }
        override fun animateRemove(holder: RecyclerView.ViewHolder): Boolean {
            val v = holder.itemView
            if (v is GhostView || v is TopRow) return super.animateRemove(holder)
            folding += holder
            dispatchRemoveStarting(holder)
            v.animate().alpha(0f).translationY(dp(24f).toFloat()).scaleX(0.96f).scaleY(0.96f).setDuration(250)
                .setInterpolator(android.view.animation.AccelerateInterpolator())
                .withEndAction { done(holder) }.start()
            return false
        }
        private fun done(holder: RecyclerView.ViewHolder) {
            if (!folding.remove(holder)) return
            val v = holder.itemView
            v.animate().setListener(null); v.alpha = 1f; v.translationY = 0f; v.scaleX = 1f; v.scaleY = 1f
            dispatchRemoveFinished(holder); if (!isRunning) dispatchAnimationsFinished()
        }
        override fun isRunning() = folding.isNotEmpty() || sliding.isNotEmpty() || super.isRunning()
        override fun endAnimation(item: RecyclerView.ViewHolder) {
            if (item in folding) { item.itemView.animate().cancel(); done(item) }
            if (item in sliding) stopSlide(item)
            super.endAnimation(item)
        }
        override fun endAnimations() {
            folding.toList().forEach { it.itemView.animate().cancel(); done(it) }
            sliding.toList().forEach { stopSlide(it) }
            super.endAnimations()
        }
    }

    /** A Today item: a lit squircle sized to the line, then one line of text (story state screen-time). */
    private inner class TodayView(ctx: Context) : LinearLayout(ctx) {
        private val tile = LitSquircle(ctx, N9.TILE)
        private val text = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT_LIGHT
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private var item: Today.Item? = null
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(30f)
            setPadding(dp(16f), 0, dp(16f), 0)
            addView(tile, LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(10f) })
            addView(text, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            setOnClickListener { item?.intent?.let { runCatching { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
        }
        fun bind(t: Today.Item) {
            item = t; tile.set(t.color, t.glyph); text.text = t.text; contentDescription = t.text
        }
    }

    /**
     * An ongoing notification on one line, like Today's items: the app's icon, title and text,
     * and a thin progress line under them when it has progress. Tap: open it.
     */
    private inner class OngoingView(ctx: Context) : LinearLayout(ctx) {
        private val icon = ImageView(ctx)
        private val text = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT_LIGHT
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        }
        private val bar = android.widget.ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal).apply {
            progressTintList = android.content.res.ColorStateList.valueOf(N9.ACCENT)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(N9.DIVIDER)
            indeterminateTintList = android.content.res.ColorStateList.valueOf(N9.ACCENT)
            visibility = GONE; contentDescription = "Live update progress"
        }
        private val time = TextView(ctx).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 12f; typeface = N9.FONT; visibility = GONE }
        private var item: EventItem? = null
        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(30f)
            setPadding(dp(16f), dp(2f), dp(16f), dp(2f))
            addView(icon, LayoutParams(dp(22f), dp(22f)).apply { marginEnd = dp(10f) })
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(text)
                addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, dp(3f)).apply { topMargin = dp(2f) })
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            addView(time, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
            setOnClickListener { item?.let { e -> onTap(e) { open(e) } } }
            setOnLongClickListener { onLongPress(); true }
        }
        /** [dated]: an ordinary notification on one line (Timeline, one line each), with how long ago it came. */
        fun bind(e: EventItem, dated: Boolean = false) {
            item = e
            time.visibility = if (dated) VISIBLE else GONE
            time.text = age(e.time)
            icon.setImageBitmap(iconFor(e))
            val line = listOf(e.title, e.text).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
            text.text = line; contentDescription = if (dated) line else "Ongoing: $line"
            val has = e.progressMax > 0 || e.indeterminate
            bar.visibility = if (has) VISIBLE else GONE
            bar.isIndeterminate = e.indeterminate
            if (e.progressMax > 0) { bar.max = e.progressMax; bar.progress = e.progress }
        }
    }

    /**
     * An app's notifications, one line each under what they are ("3 new messages"): as a priority person's are. Five at
     * most until it is opened out. A line opens its own notification; the rest answers as any group does.
     */
    private inner class LinesView(ctx: Context) : LinearLayout(ctx) {
        private val icon = ImageView(ctx)
        private val title = TextView(ctx).apply { setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val lines = LinearLayout(ctx).apply { orientation = VERTICAL }
        init {
            setPadding(dp(16f), dp(8f), dp(16f), dp(8f))
            addView(icon, LayoutParams(dp(56f), dp(56f)).apply { marginEnd = dp(14f) })
            addView(LinearLayout(ctx).apply { orientation = VERTICAL; addView(title); addView(lines) }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        fun bind(g: Row.Lines) {
            icon.setImageBitmap(iconFor(g.items.first()))
            title.text = groupTitle(g.items)
            contentDescription = title.text
            // Its lines already show: with nothing more to open out, a tap opens the newest.
            setOnClickListener {
                if (!dismissMode && g.items.size <= LINES && Prefs.eventsGroupTap(context) == Prefs.TAP_EXPAND) open(g.items.first())
                else onGroupTap(g.key, g.items)
            }
            setOnLongClickListener { onLongPress(); true }
            lines.removeAllViews()
            (if (g.open) g.items else g.items.take(LINES)).forEach { e ->
                lines.addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(26f)
                    val line = listOf(e.title, e.text.replace('\n', ' ')).filter { it.isNotEmpty() }.joinToString(" \u00b7 ")
                    addView(TextView(context).apply {
                        text = line; setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT_LIGHT; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(context).apply { text = age(e.time); setTextColor(N9.TEXT_SECONDARY); textSize = 12f; typeface = N9.FONT },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
                    contentDescription = line
                    setOnClickListener { onTap(e) { open(e) } }
                    setOnLongClickListener { onLongPress(e); true }
                })
            }
            if (g.items.size > LINES) lines.addView(TextView(context).apply {
                text = if (g.open) "Show less" else "${g.items.size - LINES} more"
                setTextColor(N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT; gravity = Gravity.CENTER_VERTICAL; minHeight = dp(26f)
                setOnClickListener { if (dismissMode) groupMenu(g.items, g.key) else toggle(g.key) }
            })
        }
    }

    /** A ticked row: a wash of the accent, and the tick on a squircle at its end. */
    private class PickedMark(ctx: Context) : android.graphics.drawable.Drawable() {
        private val side = ctx.dp(26f); private val gap = ctx.dp(8f)
        private val box = SquircleBox(N9.ACCENT, N9.TEXT, ctx.dp(1.5f).toFloat())
        private val tick = Glyphs.drawable("check", N9.TEXT)
        override fun draw(c: android.graphics.Canvas) {
            c.save(); c.clipRect(bounds); c.drawColor((N9.ACCENT and 0xFFFFFF) or 0x38000000); c.restore()
            val x = bounds.right - gap - side; val y = bounds.centerY() - side / 2
            box.setBounds(x, y, x + side, y + side); box.draw(c)
            val m = side / 6; tick.setBounds(x + m, y + m, x + side - m, y + side - m); tick.draw(c)
        }
        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(f: android.graphics.ColorFilter?) {}
        @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.TRANSLUCENT
    }

    /**
     * A priority person (story state priority): their photo (or initials) as a squircle, the name
     * with a gold star, then one line per notification from any app: app icon, text, age.
     */
    private inner class PriorityView(ctx: Context) : LinearLayout(ctx) {
        private val avatar = ImageView(ctx)
        private val name = TextView(ctx).apply { setTextColor(N9.TEXT); textSize = 18f; typeface = N9.FONT_BOLD; maxLines = 1; ellipsize = TextUtils.TruncateAt.END }
        private val star = ImageView(ctx).apply { setImageDrawable(Glyphs.drawable("star", 0xFFF2B111.toInt())); contentDescription = "Priority person" }
        private val lines = LinearLayout(ctx).apply { orientation = VERTICAL }
        init {
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
            addView(avatar, LayoutParams(dp(56f), dp(56f)).apply { marginEnd = dp(14f) })
            addView(LinearLayout(ctx).apply {
                orientation = VERTICAL
                addView(LinearLayout(ctx).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    addView(name, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, 0f))
                    addView(star, LayoutParams(dp(16f), dp(16f)).apply { marginStart = dp(6f) })
                })
                addView(lines)
            }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
        fun bind(g: Row.PriorityGroup) {
            name.text = g.person.name
            contentDescription = "Priority: ${g.person.name}"
            // The name and photo answer too, not only the lines under them: the newest message, or in edit mode its
            // menu (all of them when there are several).
            setOnClickListener {
                val es = g.items
                if (dismissMode && es.size > 1) groupMenu(es) else es.firstOrNull()?.let { e -> onTap(e) { open(e) } }
            }
            setOnLongClickListener { onLongPress(); true }
            avatar.setImageBitmap(avatarFor(g.person))
            lines.removeAllViews()
            g.items.take(5).forEach { e ->
                lines.addView(LinearLayout(context).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(26f)
                    addView(ImageView(context).apply { setImageBitmap(iconFor(e)) }, LayoutParams(dp(20f), dp(20f)).apply { marginEnd = dp(8f) })
                    addView(TextView(context).apply {
                        text = if (e.title.equals(g.person.name, true) || e.title.isBlank()) e.text.ifBlank { e.title } else e.title
                        setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                    addView(TextView(context).apply { text = age(e.time); setTextColor(N9.TEXT_SECONDARY); textSize = 14f; typeface = N9.FONT },
                        LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(8f) })
                    contentDescription = "${g.person.name}: ${e.title} ${e.text}"
                    setOnClickListener { onTap(e) { open(e) } }
                    setOnLongClickListener { onLongPress(e); true }
                })
            }
        }
    }

    /** What of [row] can go into the AI workspace, as texts. */
    private fun thingsOf(row: Row): List<DeskThing> = when (row) {
        is Row.AgendaRow -> row.entry.let { e ->
            val app = Agenda.app(context)
            listOf(DeskThing.Event("agenda:${e.id}:${e.begin}", e.title, AppRepository.iconFor(context, app)) { Agenda.text(it, e, app) })
        }
        is Row.FeedEntry -> row.item.let { i ->
            val app = Feeds.PACKAGE
            listOf(DeskThing.Event("feed:${i.id}", i.title, AppRepository.iconFor(context, app)) { c ->
                AiText(i.title, listOf(i.feedTitle, i.summary, i.link, DeskTime.full(c, i.time)).filter { it.isNotBlank() }.joinToString("\n"), app, DeskTime.note(c, i.time))
            })
        }
        is Row.TodayRow -> listOf(DeskThing.Event("today:${row.item.text}", row.item.text, null) { AiText(row.item.text, row.item.text, "", DeskTime.note(it, null)) })
        is Row.OngoingRow -> listOf(thingOf(row.item))
        else -> itemsOf(row).map(::thingOf)
    }

    private fun thingOf(e: EventItem) = e.title.ifEmpty { e.text }.let { title ->
        DeskThing.Event(e.key, title, iconFor(e)) { c ->
            AiText(title, listOf(if (e.title.isEmpty()) "" else e.text, DeskTime.full(c, e.time)).filter { it.isNotBlank() }.joinToString("\n"), e.pkg, DeskTime.note(c, e.time))
        }
    }

    /** "2 min", "1 h", or the date. */
    private fun age(t: Long): String {
        val m = ((System.currentTimeMillis() - t) / 60_000).coerceAtLeast(0)
        return when { m < 1 -> "now"; m < 60 -> "$m min"; m < 24 * 60 -> "${m / 60} h"; else -> DateFormat.getDateFormat(context).format(t) }
    }

    companion object {
        /** Lines an app's group shows until it is opened out. */
        private const val LINES = 5

        /** Asks for [pkg]'s own layout: as its section, or one of its own. */
        fun appLayout(ctx: Context, pkg: String, label: String, done: () -> Unit) {
            val styles = EventsClassifier.Style.entries
            val now = Prefs.eventsAppStyle(ctx, pkg)
            N9Sheet.choose(ctx, "$label: layout", listOf("As the rest of its section") + styles.map { it.title }, if (now == null) 0 else styles.indexOf(now) + 1) {
                Prefs.setEventsAppStyle(ctx, pkg, if (it == 0) null else styles[it - 1]); done()
            }
        }
    }

    private val avatars = mutableMapOf<Long, android.graphics.Bitmap>()
    /** The contact photo as a squircle, or their initials on a lit blue squircle. */
    private fun avatarFor(p: Priority.Person): android.graphics.Bitmap = avatars.getOrPut(p.id) {
        val px = dp(56f)
        p.photo?.let { u -> runCatching { context.contentResolver.openInputStream(u)?.use { android.graphics.BitmapFactory.decodeStream(it) } }.getOrNull() }
            ?.let { return@getOrPut IconFactory.squircled(it, px) }
        val bmp = android.graphics.Bitmap.createBitmap(px, px, android.graphics.Bitmap.Config.ARGB_8888)
        val c = android.graphics.Canvas(bmp)
        c.drawPath(IconFactory.shape(px.toFloat()), android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.LinearGradient(0f, 0f, 0f, px.toFloat(), 0xFF7FB0D8.toInt(), 0xFF2A5B8A.toInt(), android.graphics.Shader.TileMode.CLAMP)
        })
        val initials = p.name.split(' ').filter { it.isNotEmpty() }.take(2).joinToString("") { it.take(1).uppercase() }
        val tp = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = N9.TEXT; textSize = px * 0.36f; typeface = N9.FONT_BOLD; textAlign = android.graphics.Paint.Align.CENTER
        }
        c.drawText(initials, px / 2f, px / 2f - (tp.descent() + tp.ascent()) / 2, tp)
        bmp
    }
}
