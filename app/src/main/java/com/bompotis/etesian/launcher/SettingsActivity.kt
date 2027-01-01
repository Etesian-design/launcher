package com.bompotis.etesian.launcher

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.SwitchPreferenceCompat
import com.bompotis.etesian.launcher.platform.Hidden

class SettingsActivity : AppCompatActivity() {
    // Etesian settings is its own app in the ROM; its preferences are the launcher's (RemotePrefs).
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(RemotePrefs.wrap(base))


    /** A sub page of Etesian settings: its key, title, one-line summary and icon. */
    class Section(val key: String, val title: String, val summary: String, val icon: Int, val main: Boolean = true)

    companion object {
        const val EXTRA_SECTION = "section"
        /** The Weather location row (Events and notifications), opening the place page. */
        const val WEATHER_LOCATION_ROW = "weather_location_row"
        /** Title of a pinned setting to scroll to on its sub page. */
        const val EXTRA_FOCUS = "focus"
        /** Home screen and gestures, in the standalone app: the accessibility service that swipes applications away. */
        const val SWIPES_SERVICE_ROW = "swipes_service_row"
        private const val PINS = "settings_pins"
        /** Etesian Shield, the ROM's ad blocker and firewall, and its settings page. */
        private const val SHIELD = "com.bompotis.etesian.shield"
        private const val SHIELD_SETTINGS = "com.bompotis.etesian.shield.SETTINGS"

        /** Settings pinned to the main page, as "section\u0001title", oldest first. */
        fun pins(ctx: android.content.Context): List<Pair<String, String>> =
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).getString(PINS, "").orEmpty()
                .split('\n').filter { it.isNotEmpty() }.map { it.substringBefore('\u0001') to it.substringAfter('\u0001') }

        fun setPins(ctx: android.content.Context, list: List<Pair<String, String>>) =
            androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).edit()
                .putString(PINS, list.distinct().joinToString("\n") { "${it.first}\u0001${it.second}" }).apply()
        val SECTIONS = listOf(
            // Home screen and gestures are one page (2026-11-27, owner): the home views' options sit with the deck.
            Section("gestures", "Home screen and gestures", "Views, edge swipes, swipes with two and three fingers, taps and pinches", R.drawable.ic_set_home),
            Section("desktop", "Desktop", "The desktop menu's panes: order, add, remove", R.drawable.ic_set_open),
            Section("apps", "Applications", "Grid, icons, search, private space", R.drawable.ic_set_apps),
            Section("events", "Events and notifications", "Feeds, weather, notifications", R.drawable.ic_set_events),
            Section("status", "Status menu", "Toggles, sliders, music, modes", R.drawable.ic_set_status),
            Section("open", "Open applications", "Arranging, carousel, split screen", R.drawable.ic_set_open),
            Section("wallpapers", "Wallpapers and backgrounds", "Home wallpapers, app and menu backgrounds", R.drawable.ic_set_wallpaper),
            Section("singlehand", "Single hand mode", "Size and height of the small screen", R.drawable.ic_set_gestures),
            Section("sidesense", "Breeze", "The edge bar or floating button: taps, flicks, its menu", R.drawable.ic_set_gestures),
            Section("lock", "Lock screen", "Notifications, glance line, weather", R.drawable.ic_set_lock),
            Section("emergency", "Emergency information", "Medical details for first responders", R.drawable.ic_set_emergency),
            Section("sharing", "Sharing", "Share sheet, sharing a network", R.drawable.ic_set_share),
            Section("toolbar", "Toolbar", "The N9 toolbar under every app", R.drawable.ic_set_toolbar),
            Section("system", "System", "Ad blocking, firewall, permissions", R.drawable.ic_set_system),
            Section("backup", "Backup and restore", "The launcher's setup in one file: save it, bring it back", R.drawable.ic_set_system),
            // Sub pages of a page: not listed on the main page.
            Section("priority", "Priority people", "", 0, main = false),
            Section("dismissed", "Dismissed notifications", "", 0, main = false),
            Section("feeds", "Feeds", "", 0, main = false),
            Section("hidden", "Hidden applications", "", 0, main = false),
            Section("sections", "Order and layout", "", 0, main = false),
            Section("finds", "What search finds", "", 0, main = false),
            Section("finds_tasks", "What search finds", "", 0, main = false),
        )
        /** Pages that start with a live preview of what their settings change. */
        val PREVIEWS = setOf("apps", "events", "status", "open", "lock", "emergency", "sharing", "priority", "dismissed")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SharedFiles.moveToLauncher(this)
        N9Sheet.watch(this)
        // The Home screen page is now Home screen and gestures: old pins and links to it land there.
        if (intent.getStringExtra(EXTRA_SECTION) == "home") intent.putExtra(EXTRA_SECTION, "gestures")
        // What this install cannot back is not offered to anything else either (widgets, the standby screen).
        Capabilities.syncComponents(this)
        // Opened from the launcher's own grid, Android treats this as an in-app screen and uses
        // its default slide from the right; like any other N9 application, it comes from the left.
        // A section is a sub page: as on the N9, it pushes in from the right and goes back to the right.
        if (android.os.Build.VERSION.SDK_INT >= 34) {
            if (intent.getStringExtra(EXTRA_SECTION) == null) {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.n9_task_enter, R.anim.n9_hold)
            } else {
                overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, R.anim.n9_page_in, R.anim.n9_page_out)
                overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, R.anim.n9_page_back_in, R.anim.n9_page_back_out)
            }
        }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val container = FrameLayout(this).apply { id = R.id.settings_container }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(N9.BACKGROUND)
            addView(TextView(context).apply {
                text = SECTIONS.firstOrNull { it.key == intent.getStringExtra(EXTRA_SECTION) }?.title ?: "Etesian settings"
                setTextColor(N9.TEXT)
                // N9 page header (mocks 09b / 20): 30 px light title over a hairline (x1.36).
                textSize = 35f
                typeface = N9.FONT_LIGHT
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(16f), dp(16f), dp(16f), dp(10f))
            })
            addView(android.view.View(context).apply { setBackgroundColor(0xFF5A5A5A.toInt()) },
                LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f)).apply {
                    marginStart = dp(16f); marginEnd = dp(16f)
                })
            // The page's live miniature stays put under the title while the options scroll under it, so every change
            // shows as it is made (2026-11-24, owner).
            intent.getStringExtra(EXTRA_SECTION)?.takeIf { it in PREVIEWS }?.let { sec ->
                addView(SettingsPreview(context, sec),
                    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                        .apply { topMargin = dp(8f) })
            }
            intent.getStringExtra(EXTRA_SECTION)?.takeIf { it == "finds" || it == "finds_tasks" }?.let { sec ->
                addView(SearchPreview(context, sec == "finds_tasks"), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f) })
            }
            addView(container, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        }
        setContentView(root)
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val b = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom)
            insets
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.settings_container, Screen().apply {
                arguments = Bundle().apply { putString(EXTRA_SECTION, intent.getStringExtra(EXTRA_SECTION)) }
            }).commit()
        }
    }

    /** As on the N9: the main settings page has no bottom bar, every page under it the dark one. */
    override fun onResume() {
        super.onResume()
        if (SystemToolbar.available(this)) {
            val main = intent.getStringExtra(EXTRA_SECTION) == null
            SystemToolbar(this).set(back = !main, items = emptyList(), style = "dark", hidden = main) {}
        }
    }

    /** A plain main-page row: bold title, chevron (or a small star for a pinned setting); [onLong] on long-press. */
    class QuickRow(ctx: android.content.Context, private val star: Boolean = false) : Preference(ctx) {
        var onLong: (() -> Unit)? = null
        init { layoutResource = R.layout.pref_quick_row; isPersistent = false }
        override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            holder.findViewById(R.id.quick_star)?.visibility = if (star) android.view.View.VISIBLE else android.view.View.GONE
            holder.itemView.setOnLongClickListener { onLong?.invoke(); onLong != null }
        }
    }

    class Screen : PreferenceFragmentCompat() {
        /** Priority people → Add a person: the contact picker, then the page again with them listed. */
        private val pickContact = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.PickContact()) { uri ->
            val id = uri?.lastPathSegment?.toLongOrNull() ?: return@registerForActivityResult
            Priority.set(requireContext(), id, true)
            activity?.recreate()
        }


        override fun onViewCreated(view: android.view.View, savedInstanceState: Bundle?) {
            super.onViewCreated(view, savedInstanceState)
            val section = arguments?.getString(EXTRA_SECTION) ?: return
            val focus = arguments?.getString(EXTRA_FOCUS)
            focus?.let { t -> find(preferenceScreen, t)?.let { scrollToPreference(it) } }
            // Otherwise open at the top (the N9 switches must not pull the list down to themselves).
            if (focus == null) {
                // The list itself takes focus first, so no row pulls the page down to itself.
                listView.descendantFocusability = android.view.ViewGroup.FOCUS_BEFORE_DESCENDANTS
                listView.isFocusableInTouchMode = true
                listView.requestFocus()
                listView.post { listView.scrollToPosition(0) }
                listView.postDelayed({ listView.scrollToPosition(0) }, 400)
            }
            // Long-press any setting on a sub page to pin it to the main page.
            listView.addOnChildAttachStateChangeListener(object : androidx.recyclerview.widget.RecyclerView.OnChildAttachStateChangeListener {
                override fun onChildViewAttachedToWindow(v: android.view.View) {
                    v.setOnLongClickListener {
                        val pos = listView.getChildAdapterPosition(v)
                        val p = (listView.adapter as? androidx.preference.PreferenceGroupAdapter)?.getItem(pos)
                        val title = p?.title?.toString()
                        if (p == null || p is PreferenceCategory || title.isNullOrEmpty()) return@setOnLongClickListener false
                        val ctx = v.context
                        val pinned = (section to title) in pins(ctx)
                        N9Sheet.show(ctx, listOf(N9Sheet.Item(if (pinned) "Unpin" else "Pin to Settings") {
                            setPins(ctx, if (pinned) pins(ctx) - (section to title) else pins(ctx) + (section to title))
                            android.widget.Toast.makeText(ctx, if (pinned) "Unpinned" else "Pinned to Settings", android.widget.Toast.LENGTH_SHORT).show()
                        }), title = title)
                        true
                    }
                }
                override fun onChildViewDetachedFromWindow(v: android.view.View) {}
            })
        }

        private var shownPins: List<Pair<String, String>>? = null

        /** Applications → Order: its summary and the Usage access row, again on coming back from Android's page. */
        private var onOrderShown: (() -> Unit)? = null

        /** Android's usage access, at the launcher's own entry where Android has one. */
        private fun openUsageAccess() {
            val own = Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, android.net.Uri.parse("package:${SharedPrefsProvider.LAUNCHER}"))
            runCatching { startActivity(own) }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
        }

        /** A row that opens a page: one this phone does not have (a tablet's mobile network) is no crash. */
        override fun onPreferenceTreeClick(preference: Preference): Boolean {
            val i = preference.intent ?: return super.onPreferenceTreeClick(preference)
            // Android's page for this application alone, or the list where this Android has no such page.
            runCatching { startActivity(i) }.onFailure { if (i.data != null) runCatching { startActivity(Intent(i.action).addFlags(i.flags)) } }
            return true
        }

        /** Android's page where the user allows the launcher to change system settings (brightness, auto-rotate). */
        private fun openWriteSettings() {
            val own = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, android.net.Uri.parse("package:${SharedPrefsProvider.LAUNCHER}"))
            runCatching { startActivity(own) }.onFailure { runCatching { startActivity(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS)) } }
        }

        /** Every choice in Etesian settings opens the N9 selection sheet, not Android's radio-button dialog. */
        override fun onDisplayPreferenceDialog(preference: Preference) {
            val ctx = requireContext()
            when (preference) {
                is ListPreference -> {
                    val values = preference.entryValues?.map { it.toString() } ?: return
                    N9Sheet.choose(ctx, preference.title?.toString(), preference.entries.toList(),
                        values.indexOf(preference.value)) { i ->
                        if (preference.callChangeListener(values[i])) preference.value = values[i]
                    }
                }
                is androidx.preference.MultiSelectListPreference -> {
                    val values = preference.entryValues.map { it.toString() }
                    N9Sheet.chooseMany(ctx, preference.title?.toString(), preference.entries.toList(),
                        values.indices.filter { values[it] in preference.values }.toSet()) { picked ->
                        val set = picked.map { values[it] }.toSet()
                        if (preference.callChangeListener(set)) preference.values = set
                    }
                }
                else -> super.onDisplayPreferenceDialog(preference)
            }
        }

        /** Pins made on a sub page show up when coming back to the main page. */
        /** Breeze's page follows the launcher: a widget added on the launcher's page is in the list on the way back. */
        private val breezeWatch = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == Prefs.BREEZE_WIDGETS && isResumed) fillBreeze()
        }

        override fun onStart() {
            super.onStart()
            if (arguments?.getString(EXTRA_SECTION) == "sidesense") preferenceManager.sharedPreferences?.registerOnSharedPreferenceChangeListener(breezeWatch)
        }

        override fun onStop() {
            preferenceManager.sharedPreferences?.unregisterOnSharedPreferenceChangeListener(breezeWatch)
            super.onStop()
        }

        override fun onResume() {
            super.onResume()
            if (arguments?.getString(EXTRA_SECTION) == "sidesense") fillBreeze()
            onOrderShown?.invoke()
            // Back from Android's accessibility page: whether the swipe service is on now.
            findPreference<Preference>(SWIPES_SERVICE_ROW)?.summary = DeckEditor.serviceSummary(GestureService.isEnabled(requireContext()))
            // Back from the place page: the place picked.
            findPreference<Preference>(WEATHER_LOCATION_ROW)?.summary = Prefs.weatherCity(requireContext()).ifBlank { if (Weather.place(requireContext()) == null) "Not chosen: the weather shows NO DATA" else "Your location (found once)" }
            // Back from a Feeds connection dialog (or its sign-in, still going): what is connected now.
            if (arguments?.getString(EXTRA_SECTION) == "feeds") { describeFeedConnections(); view?.postDelayed({ describeFeedConnections() }, 2500) }
            if (arguments?.getString(EXTRA_SECTION) != null) return
            val now = pins(requireContext())
            if (shownPins != null && shownPins != now) requireActivity().recreate()
            shownPins = now
        }

        /** The Connections rows of Feeds: who and where, never passwords or tokens. */
        private fun describeFeedConnections() {
            val ctx = context ?: return
            val c = Feeds.connections(ctx) ?: return
            findPreference<Preference>("feeds_account")?.summary =
                c.account?.let { a -> listOfNotNull(a, c.user?.takeIf { it.isNotBlank() }, c.server?.let { android.net.Uri.parse(it).host ?: it }).joinToString(" · ") }
                    ?: "Not syncing: sync with FreshRSS, Nextcloud News, Tiny Tiny RSS or Cloud Companion"
            findPreference<Preference>("feeds_linkwarden")?.summary =
                c.linkwarden?.let { "Connected · " + (android.net.Uri.parse(it).host ?: it) } ?: "Not connected: save articles and read their preserved copies"
            findPreference<Preference>("feeds_ignored")?.apply {
                isVisible = c.account != null
                summary = if (c.ignored == 0) "None: feeds removed here but kept on the server are listed here"
                    else "${c.ignored} skipped when syncing"
            }
        }

        private var breezeShortcuts: PreferenceCategory? = null
        private var breezeWidgets: PreferenceCategory? = null

        /** Breeze's menu buttons and widgets, each a row: tap one to move it or remove it; the last row adds one. */
        private fun fillBreeze() {
            val ctx = context ?: return
            breezeShortcuts?.let { cat ->
                cat.removeAll()
                val buttons = ToolbarConfig.buttons(ctx, ToolbarConfig.BREEZE).toMutableList()
                buttons.forEachIndexed { i, b ->
                    cat.addPreference(Preference(ctx).apply {
                        key = "breeze_button_$i"; title = b.label; summary = ToolbarActions.describe(ctx, b.action)
                        isPersistent = false
                        icon = ToolbarConfig.decode(b.icon)?.let { android.graphics.drawable.BitmapDrawable(ctx.resources, it) }
                            ?.apply { if (b.tint) setTint(N9.TEXT) }
                        if (i >= platformMenuMax) summary = "Not shown: the menu holds $platformMenuMax"
                        setOnPreferenceClickListener {
                            reorderSheet(ctx, b.label, i, buttons.size) { to ->
                                val list = ToolbarConfig.buttons(ctx, ToolbarConfig.BREEZE).toMutableList()
                                if (to == null) list.removeAt(i) else list.add(to, list.removeAt(i))
                                ToolbarConfig.save(ctx, ToolbarConfig.BREEZE, list)
                                fillBreeze()
                            }
                            true
                        }
                    })
                }
                cat.addPreference(Preference(ctx).apply {
                    key = "breeze_add_button"; title = "Add and arrange buttons"; isPersistent = false
                    summary = if (buttons.isEmpty()) "No buttons yet: drag some onto Breeze"
                        else "Drag buttons onto Breeze, along it, or off it"
                    isIconSpaceReserved = buttons.isNotEmpty()
                    intent = Intent(ctx, BreezeButtonsActivity::class.java)
                })
            }
            breezeWidgets?.let { cat ->
                cat.removeAll()
                val ids = Prefs.breezeWidgets(ctx)
                ids.forEachIndexed { i, id ->
                    val info = RemotePrefs.breezeWidget(ctx, id)
                    val name = info?.getString(SharedPrefsProvider.KEY_LABEL) ?: "Widget no longer available"
                    cat.addPreference(Preference(ctx).apply {
                        key = "breeze_widget_$i"; title = name; isPersistent = false; isIconSpaceReserved = false
                        summary = info?.getString(SharedPrefsProvider.KEY_APP)
                        setOnPreferenceClickListener {
                            reorderSheet(ctx, name, i, ids.size) { to ->
                                val list = Prefs.breezeWidgets(ctx).toMutableList()
                                if (to == null) {
                                    list.removeAt(i)
                                    RemotePrefs.deleteBreezeWidget(ctx, id)
                                } else list.add(to, list.removeAt(i))
                                Prefs.setBreezeWidgets(ctx, list)
                                fillBreeze()
                            }
                            true
                        }
                    })
                }
                cat.addPreference(Preference(ctx).apply {
                    key = "breeze_add_widget"; title = "Add a widget"; isPersistent = false; isIconSpaceReserved = false
                    summary = if (ids.isEmpty()) "Widgets show under the buttons, and scroll when there are many" else null
                    intent = RemotePrefs.launcherIntent(ctx, BreezeWidgetActivity::class.java)
                })
            }
        }

        /** The N9 sheet for a row in a list: move it up or down, or remove it ([done] gets null). */
        private fun reorderSheet(ctx: android.content.Context, title: String, i: Int, n: Int, done: (Int?) -> Unit) {
            val items = mutableListOf<N9Sheet.Item>()
            if (i > 0) items += N9Sheet.Item("Move up") { done(i - 1) }
            if (i < n - 1) items += N9Sheet.Item("Move down") { done(i + 1) }
            items += N9Sheet.Item("Remove") { done(null) }
            N9Sheet.show(ctx, items, title = title, label = "Breeze item")
        }

        /** What a search finds: its direction and size, then the sections, each with a switch, dragged into order. */
        private fun fillFinds(cat: PreferenceCategory, tasks: Boolean) {
            val ctx = cat.context
            cat.removeAll()
            fun switch(key: String, title: String, summary: String, default: Boolean) = InfoSwitch(ctx).apply {
                this.key = key; this.title = title; this.summary = summary; setDefaultValue(default); cat.addPreference(this)
            }
            fun row(title: String, summary: String) = cat.addPreference(Preference(ctx).apply {
                this.title = title; this.summary = summary; isIconSpaceReserved = false; isPersistent = false; isSelectable = false
            })
            switch(SearchFinds.upKey(tasks), "Bottom to top", "The first result is the lowest, by the keyboard or the search bar", false)
            switch(SearchFinds.smallKey(tasks), "Shortcuts as icons", "Side by side, as many on a line as fit, instead of a row each", false)
            cat.addPreference(androidx.preference.SeekBarPreference(ctx).apply {
                key = SearchFinds.iconKey(tasks); title = "Icon size"; isIconSpaceReserved = false
                summary = "Of the applications, shortcuts and Search in apps"
                min = FoundTilesView.MIN; max = FoundTilesView.MAX
                showSeekBarValue = false; updatesContinuously = true
                // kept only once it is moved: until then the applications found are as in the grid
                isPersistent = false; value = SearchFinds.iconSize(ctx, tasks) ?: Prefs.iconSizeDp(ctx)
                setOnPreferenceChangeListener { _, v -> Prefs.of(ctx).edit().putInt(SearchFinds.iconKey(tasks), v as Int).apply(); true }
            })
            val chosen = SearchFinds.chosen(ctx, tasks)
            if (SearchFinds.APPS in chosen) SearchFinds.ALL.first { it.id == SearchFinds.HIDDEN }.let {
                switch(SearchFinds.key(it.id, tasks), it.title, it.summary, SearchFinds.default(ctx, it.id))
            }
            row("Order", "Drag to put the results in order; tap to switch one on or off. Enter opens the first result")
            val offered = SearchFinds.ALL.filter { it.kinds.isEmpty() || Glance.available(ctx) }.associateBy { it.id }
            val order = SearchFinds.order(ctx, tasks)
            fun turn(id: String) {
                val on = id !in chosen
                if (!on && (chosen - SearchFinds.HIDDEN) == setOf(id))
                    return android.widget.Toast.makeText(ctx, "A search has to find something", android.widget.Toast.LENGTH_SHORT).show()
                Prefs.of(ctx).edit().putBoolean(SearchFinds.key(id, tasks), on).apply()
                fillFinds(cat, tasks)
            }
            cat.addPreference(DragRows.Row(ctx, DragRows(ctx, tap = ::turn) { now ->
                // those not offered here keep their places among the rest
                Prefs.of(ctx).edit().putString(SearchFinds.orderKey(tasks), AppTweaks.keepPlaces(order, now, order.toSet() - offered.keys).joinToString(",")).apply()
            }.apply {
                show(order.mapNotNull { offered[it] }.map { DragRows.Item(it.id, it.title, it.summary, it.id in chosen) })
            }).apply { key = "finds_order" })
        }

        /** Order and layout: the sections in order, each with its layout; the user's groups; applications apart from them. */
        private fun fillSections(cat: PreferenceCategory, apps: PreferenceCategory, shown: Boolean) {
            if (!shown) return
            val ctx = cat.context
            cat.removeAll(); apps.removeAll()
            fun again() = fillSections(cat, apps, true)
            fun row(into: PreferenceCategory, title: String, summary: String?, click: () -> Unit) = Preference(ctx).apply {
                this.title = title; this.summary = summary; isIconSpaceReserved = false; isPersistent = false
                setOnPreferenceClickListener { click(); true }
                into.addPreference(this)
            }
            val groups = EventsSections.groups(ctx).associateBy { it.id }
            val calendar = EventsClassifier.Section.CALENDAR.key; val low = EventsClassifier.Section.LOW.key
            fun layoutOf(key: String): Pair<List<String>, List<EventsClassifier.Style>> =
                if (key == calendar) listOf("Time and title", "One line each, small") to listOf(EventsClassifier.Style.GROUPED, EventsClassifier.Style.LINE)
                else EventsClassifier.Style.entries.let { s -> s.map { it.title } to s }
            fun layoutName(key: String) = layoutOf(key).let { (names, styles) -> names[styles.indexOf(Prefs.eventsStyle(ctx, key)).coerceAtLeast(0)] }
            fun chooseLayout(key: String, title: String) {
                val (names, styles) = layoutOf(key)
                N9Sheet.choose(ctx, "$title: layout", names, styles.indexOf(Prefs.eventsStyle(ctx, key)).coerceAtLeast(0)) {
                    Prefs.of(ctx).edit().putString(Prefs.eventsStyleKey(key), styles[it].key).apply(); again()
                }
            }
            fun menu(key: String) {
                val title = EventsSections.title(ctx, key)
                val now = EventsSections.order(ctx); val i = now.indexOf(key)
                fun move(to: Int) { EventsSections.setOrder(ctx, now.toMutableList().apply { add(to, removeAt(i)) }); again() }
                N9Sheet.show(ctx, listOfNotNull(
                    N9Sheet.Item("Layout\u2026", layoutName(key)) { chooseLayout(key, title) },
                    groups[key]?.let { g -> N9Sheet.Item("Rename") { NameSheet.ask(ctx, "Name of the group", g.name) { EventsSections.rename(ctx, g.id, it); again() } } },
                    N9Sheet.Item("Move up") { move(i - 1) }.takeIf { i > 0 },
                    N9Sheet.Item("Move down") { move(i + 1) }.takeIf { i < now.size - 1 },
                    groups[key]?.let { g -> N9Sheet.Item("Remove", "What is in it goes back to where it was") { EventsSections.remove(ctx, g.id); again() } },
                ), title = title, label = "Section")
            }
            // Dragged into order; a tap has the rest.
            cat.addPreference(DragRows.Row(ctx, DragRows(ctx, tap = ::menu) { EventsSections.setOrder(ctx, it) }.apply {
                show(EventsSections.order(ctx).map { DragRows.Item(it, EventsSections.title(ctx, it), layoutName(it)) })
            }).apply { key = "sections_order" })
            row(cat, EventsClassifier.Section.LOW.title, "Always last, folded \u00b7 ${layoutName(low)}") { chooseLayout(low, EventsClassifier.Section.LOW.title) }
            row(cat, "Add a group", "A section of your own. Put applications in it from Events: long-press, tap a notification, Show under") {
                NameSheet.ask(ctx, "New group") { EventsSections.add(ctx, it); again() }
            }
            val pm = ctx.packageManager
            fun label(pkg: String) = runCatching { pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
            val own = Prefs.eventsAppStyles(ctx)
            own.entries.sortedBy { label(it.key).lowercase() }.forEach { (pkg, style) ->
                row(apps, label(pkg), style.title) { EventsPage.appLayout(ctx, pkg, label(pkg)) { again() } }
            }
            row(apps, "Add an application", if (own.isEmpty()) "Its notifications in a layout of their own, whatever the section has" else null) {
                val all = pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                    .map { it.activityInfo.packageName }.distinct().filter { it !in own }.map { it to label(it) }.sortedBy { it.second.lowercase() }
                N9Sheet.choose(ctx, "Application", all.map { it.second }, -1) { i -> EventsPage.appLayout(ctx, all[i].first, all[i].second) { again() } }
            }
        }

        /** Breeze's menu shows this many buttons (BreezeMenu.MAX_BUTTONS, in the platform sources). */
        private val platformMenuMax = 5

        private fun find(g: androidx.preference.PreferenceGroup, title: String): Preference? {
            for (i in 0 until g.preferenceCount) {
                val p = g.getPreference(i)
                if (p.isVisible && p !is PreferenceCategory && p.title?.toString() == title) return p
                if (p is androidx.preference.PreferenceGroup) find(p, title)?.let { return it }
            }
            return null
        }

        /** The answer to "Show today's calendar": allowed, its row goes; refused for good, Android's page has the switch. */
        private val askCalendar = registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { ok ->
            if (ok) findPreference<Preference>("calendar_access")?.isVisible = false
            else if (!shouldShowRequestPermissionRationale(android.Manifest.permission.READ_CALENDAR))
                runCatching { startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.parse("package:${SharedPrefsProvider.LAUNCHER}"))) }
        }

        /** Which background ("light"/"dark") the picture being picked is for. */
        private var pickingFor = Backgrounds.LIGHT
        private val pickImage = registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()) { uri ->
            if (uri == null) return@registerForActivityResult
            val ctx = requireContext().applicationContext
            val kind = pickingFor
            android.widget.Toast.makeText(ctx, "Preparing the wallpaper\u2026", android.widget.Toast.LENGTH_SHORT).show()
            Thread {
                val ok = Backgrounds.setImage(ctx, kind, uri)
                // A home wallpaper picked straight from the mode choice is also switched on.
                val home = kind == Backgrounds.HOME_SCROLL_KIND || Backgrounds.PAGES.any { it.first == kind }
                if (ok && home) EventsOptions.set(ctx, Backgrounds.setting(kind), 1.toString())
                activity?.runOnUiThread {
                    if (ok && home) findPreference<ListPreference>("bg_$kind")?.value = "1"
                    android.widget.Toast.makeText(ctx, if (ok) "Wallpaper set" else "Couldn't use that picture",
                        android.widget.Toast.LENGTH_SHORT).show()
                }
            }.start()
        }

        /** Background choice (stored in Settings.Secure), its wallpaper and effect. */
        private fun backgroundPrefs(cat: PreferenceCategory, kind: String, title: String, setting: String,
                                    labels: Array<String>, wallpaperValue: Int) {
            val ctx = cat.context
            val cr = ctx.contentResolver
            val wallpaper = Preference(ctx)
            val effect = ListPreference(ctx)
            fun refresh(v: Int) {
                val on = v == wallpaperValue
                wallpaper.isVisible = on
                effect.isVisible = on
            }
            ListPreference(ctx).apply {
                key = "bg_$kind"
                this.title = title
                isPersistent = false
                isIconSpaceReserved = false
                entries = labels
                entryValues = Array(labels.size) { it.toString() }
                value = Backgrounds.choice(ctx, setting, 0).toString()
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v ->
                    val n = (v as String).toInt()
                    EventsOptions.set(ctx, setting, n.toString())
                    refresh(n)
                    if (n == wallpaperValue && !Backgrounds.hasImage(ctx, kind)) {
                        pickingFor = kind; pickImage.launch(arrayOf("image/*"))
                    }
                    true
                }
                cat.addPreference(this)
            }
            wallpaper.apply {
                key = "bg_wallpaper_$kind"
                this.title = "Wallpaper"
                summary = "Choose a picture (separate from the home and lock screen wallpaper)"
                isIconSpaceReserved = false
                setOnPreferenceClickListener { pickingFor = kind; pickImage.launch(arrayOf("image/*")); true }
                cat.addPreference(this)
            }
            effect.apply {
                key = "bg_effect_$kind"
                this.title = "Wallpaper effect"
                isPersistent = false
                isIconSpaceReserved = false
                entries = arrayOf("None", "Blur", "Dim", "Ambience (blurred and darkened, like Silica)")
                entryValues = arrayOf("0", "1", "2", "3")
                value = Backgrounds.effect(ctx, kind).toString()
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v ->
                    val n = (v as String).toInt()
                    Thread { runCatching { EventsOptions.set(ctx, "etesian_${kind}_bg_effect", n.toString()); Backgrounds.process(ctx, kind) } }.start()
                    true
                }
                cat.addPreference(this)
            }
            refresh(Backgrounds.choice(ctx, setting, 0))
        }

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            val ctx = preferenceManager.context
            val screen = preferenceManager.createPreferenceScreen(ctx)
            preferenceScreen = screen
            val section = arguments?.getString(EXTRA_SECTION)
            // What this install can do decides what is listed ([Offered]): the rest is not shown at all.
            val caps = Capabilities.of(ctx)
            if (section == null) {
                val quick = Offered.quickRows(caps, Extras.on(ctx, Extras.WIFI_QR))
                // N9 quick rows without icons on top: pinned settings, Flight mode, Internet, Mobile network, Brightness.
                // A pin to a page that is not offered here (a setup restored from another phone) is left out.
                pins(ctx).filter { Offered.section(caps, it.first) }.forEach { (sec, title) ->
                    screen.addPreference(QuickRow(ctx, star = true).apply {
                        this.title = title
                        intent = Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_SECTION, sec).putExtra(EXTRA_FOCUS, title)
                        onLong = {
                            N9Sheet.show(ctx, listOf(N9Sheet.Item("Unpin") {
                                setPins(ctx, pins(ctx) - (sec to title)); screen.removePreference(this)
                            }), title = title)
                        }
                    })
                }
                if ("quick_flight" in quick) screen.addPreference(object : SwitchPreferenceCompat(ctx) {
                    override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                        super.onBindViewHolder(holder)
                        holder.findViewById(R.id.quick_chevron)?.visibility = android.view.View.GONE
                    }
                    override fun onClick() {
                        val on = !BelleSwitch1Widget.flightOn(ctx)
                        runCatching { Hidden.setAirplaneMode(ctx.getSystemService(android.net.ConnectivityManager::class.java), on) }
                        isChecked = on
                    }
                }.apply {
                    key = "quick_flight"; title = "Flight mode"; isPersistent = false
                    layoutResource = R.layout.pref_quick_row
                    widgetLayoutResource = R.layout.pref_n9_switch_widget
                    isChecked = BelleSwitch1Widget.flightOn(ctx)
                })
                screen.addPreference(QuickRow(ctx).apply {
                    key = "quick_internet"; title = "Internet connection"
                    intent = Intent(Settings.ACTION_WIRELESS_SETTINGS)
                })
                // Sharing → Share network (mock: Share network on the connected network; scanning is the camera's).
                if ("quick_wifi_share" in quick) {
                    screen.addPreference(QuickRow(ctx).apply {
                        key = "quick_wifi_share"; title = "Share network"
                        setOnPreferenceClickListener { WifiQr.share(ctx); true }
                    })
                }
                screen.addPreference(QuickRow(ctx).apply {
                    key = "quick_mobile"; title = "Mobile network"
                    intent = Intent(Settings.ACTION_NETWORK_OPERATOR_SETTINGS)
                })
                screen.addPreference(object : Preference(ctx) {
                    override fun onBindViewHolder(holder: androidx.preference.PreferenceViewHolder) {
                        super.onBindViewHolder(holder)
                        holder.itemView.isClickable = false
                        val cr = ctx.contentResolver
                        (holder.findViewById(R.id.quick_seek) as android.widget.SeekBar).apply {
                            progress = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
                            setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
                                override fun onProgressChanged(b: android.widget.SeekBar, v: Int, user: Boolean) {
                                    if (user) runCatching { Settings.System.putInt(cr, Settings.System.SCREEN_BRIGHTNESS, v.coerceAtLeast(1)) }
                                }
                                override fun onStartTrackingTouch(b: android.widget.SeekBar) {}
                                // Not allowed to change system settings yet: Android's page for it, and the slider back
                                // where the brightness is.
                                override fun onStopTrackingTouch(b: android.widget.SeekBar) {
                                    if (Capabilities.of(ctx).can(Capabilities.Can.SYSTEM_SETTINGS)) return
                                    b.progress = Settings.System.getInt(cr, Settings.System.SCREEN_BRIGHTNESS, 128)
                                    openWriteSettings()
                                }
                            })
                        }
                    }
                }.apply { key = "quick_brightness"; layoutResource = R.layout.pref_quick_brightness; isSelectable = false })
                // Then one row per sub page, N9 style (icon, title, what's inside).
                val offered = Offered.sections(caps)
                val shield = ctx.packageManager.resolveActivity(Intent(SHIELD_SETTINGS).setPackage(SHIELD), 0) != null
                SECTIONS.filter { it.main && it.key in offered }.forEach { sec ->
                    screen.addPreference(Preference(ctx).apply {
                        key = "section_${sec.key}"
                        title = sec.title; summary = Offered.summary(caps, sec.key, sec.summary, shield)
                        setIcon(sec.icon)
                        intent = Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_SECTION, sec.key)
                    })
                }
                return
            }

            /** Which sub page each category belongs to; the others are built but not shown. */
            val owner = Offered.OWNER
            val hidden = preferenceManager.createPreferenceScreen(ctx)
            // A category this install can do nothing with is built, as those of other pages are, and not shown.
            fun category(title: String) = PreferenceCategory(ctx).apply {
                this.title = title
                isIconSpaceReserved = false
                (if (owner[title] == section && Offered.category(caps, title)) screen else hidden).addPreference(this)
            }
            /** Where a single row goes that is not offered here: nowhere on the page. */
            val nowhere = PreferenceCategory(ctx).also { hidden.addPreference(it) }
            fun switch(cat: PreferenceCategory, key: String, title: String, summary: String, default: Boolean) =
                InfoSwitch(ctx).apply {
                    this.key = key; this.title = title; this.summary = summary
                    setDefaultValue(default)
                    cat.addPreference(this)
                }
            fun link(cat: PreferenceCategory, title: String, summary: String, intent: Intent) =
                Preference(ctx).apply {
                    this.title = title; this.summary = summary
                    this.intent = intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    isIconSpaceReserved = false
                    cat.addPreference(this)
                }

            /** The row that leads to what a search finds, and says it. */
            fun findsRow(cat: PreferenceCategory, tasks: Boolean) = Preference(ctx).apply {
                key = if (tasks) "page_finds_tasks" else "page_finds"; title = "What search finds"
                isIconSpaceReserved = false; isPersistent = false
                intent = Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_SECTION, if (tasks) "finds_tasks" else "finds")
                summaryProvider = Preference.SummaryProvider<Preference> {
                    SearchFinds.summary(SearchFinds.chosen(ctx, tasks), SearchFinds.ALL.count { it.kinds.isEmpty() || Glance.available(ctx) })
                }
                cat.addPreference(this)
            }

            // Both rows open the launcher's own page (BackupActivity): the files and the widgets are the launcher's.
            category("Backup and restore").let { cat ->
                link(cat, "Save a backup", "One file with the whole setup: settings, views and gestures, the applications' order and folders, " +
                    "icons, widgets, wallpapers. Not included: the private space and its code, the emergency information, " +
                    "accounts and passwords, what widgets of other apps were set to show",
                    RemotePrefs.launcherIntent(ctx, BackupActivity::class.java))
                link(cat, "Restore a backup", "Choose a backup file: its setup replaces the current one",
                    RemotePrefs.launcherIntent(ctx, BackupActivity::class.java).putExtra(BackupActivity.EXTRA_RESTORE, true))
            }

            // The views themselves are cards on Gestures' deck (2026-11-25, owner); here only how they look.
            val home = category("Home screen views")
            // N9: Open applications can keep your order (drag cards in edit mode) or arrange themselves.

            val look = category("Appearance")
            ListPreference(ctx).apply {
                key = Prefs.ICON_SHAPE
                title = "Icon shape"
                entries = arrayOf("N9 (squircle)", "System shape (Settings → Styles)", "Superellipse", "Rounded square")
                entryValues = arrayOf(IconFactory.SHAPE_N9, IconFactory.SHAPE_SYSTEM, IconFactory.SHAPE_SUPERELLIPSE, IconFactory.SHAPE_ROUNDED)
                setDefaultValue(IconFactory.SHAPE_N9)
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                isIconSpaceReserved = false
                look.addPreference(this)
            }
            val packs = IconPacks.installed(ctx)
            ListPreference(ctx).apply {
                key = Prefs.ICON_PACK
                title = "Icon pack"
                entries = arrayOf("None (default)") + packs.map { it.second }
                entryValues = arrayOf("") + packs.map { it.first }
                setDefaultValue(Prefs.defaultIconPack(ctx))
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                isIconSpaceReserved = false
                look.addPreference(this)
            }

            InfoSwitch(ctx).apply {
                key = Prefs.ICON_LIGHTING
                title = "N9 lighting"
                summary = "Light every icon from above, as on the N9: a bright top rim, raised glyphs and their shadow"
                setDefaultValue(false)
                isIconSpaceReserved = false
                look.addPreference(this)
            }
            switch(look, Prefs.THEMED_ICONS, "Themed icons",
                "Applications that have a themed icon are drawn in the system's colours; the others keep their own icon", false)
            Preference(ctx).apply {
                title = "Meeye icons by YeyeBBC"
                summary = "The preinstalled Harmattan-style icon pack, CC BY-NC 4.0; tap to see their work"
                isIconSpaceReserved = false
                setOnPreferenceClickListener {
                    runCatching { startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse(IconPacks.MEEYE_URL))) }
                    true
                }
                look.addPreference(this)
            }

            fun list(cat: PreferenceCategory, key: String, title: String, labels: Array<String>,
                     values: Array<String>, default: String) =
                ListPreference(ctx).apply {
                    this.key = key; this.title = title
                    entries = labels; entryValues = values
                    setDefaultValue(default)
                    summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                    isIconSpaceReserved = false
                    cat.addPreference(this)
                }
            // A fixed screen never scrolls, so lists inside widgets (mail, feeds) get the vertical drags.
            // Each Widgets card on the deck is one screen, so there is no count of screens any more.
            list(home, Prefs.WIDGETS_LAYOUT, "Widgets layout",
                arrayOf("One scrolling list", "Fixed screens (no scrolling)"),
                arrayOf(Prefs.WIDGETS_LIST, Prefs.WIDGETS_FIXED), Prefs.WIDGETS_LIST)
            list(home, Prefs.PAGE_DOTS, "View indicator dots", arrayOf("Hidden", "Top", "Bottom"),
                arrayOf(Prefs.DOTS_HIDDEN, Prefs.DOTS_TOP, Prefs.DOTS_BOTTOM), Prefs.DOTS_HIDDEN)
            val gridCat = category("App grid")
            list(gridCat, Prefs.GRID_COLUMNS, "Columns", arrayOf("3", "4", "5", "6"), arrayOf("3", "4", "5", "6"), "4")
            list(gridCat, Prefs.GRID_ROWS, "Rows per screen",
                arrayOf("Auto", "5", "6", "7", "8", "9", "10"), arrayOf("0", "5", "6", "7", "8", "9", "10"), "0")
            list(gridCat, Prefs.ICON_SIZE, "Icon size", arrayOf("Small", "Medium", "Large"), arrayOf("48", "58", "70"), "58")

            val backgrounds = category("Backgrounds")
            // The light pages are the other Etesian applications', which follow the system's store.
            if (caps.can(Capabilities.Can.ETESIAN_SETTINGS)) backgroundPrefs(backgrounds, Backgrounds.LIGHT, "Apps (light on the N9)", Backgrounds.SETTING_LIGHT,
                arrayOf("N9 light", "True black", "Dark grey (Google dark theme)", "Wallpaper"), 3)
            backgroundPrefs(backgrounds, Backgrounds.DARK, "Black screens (home, menus)", Backgrounds.SETTING_DARK,
                arrayOf("Black", "Wallpaper"), 1)

            val homeWall = category("Home wallpaper")
            val scrollCat = PreferenceCategory(ctx).apply { title = "Scrolling wallpaper"; isIconSpaceReserved = false }
            val pageCat = PreferenceCategory(ctx).apply { title = "Wallpaper per view"; isIconSpaceReserved = false }
            val phoneCat = PreferenceCategory(ctx).apply { title = "The phone's wallpaper"; isIconSpaceReserved = false }
            fun showMode(m: Int) { scrollCat.isVisible = m == Backgrounds.HOME_SCROLL; pageCat.isVisible = m == Backgrounds.HOME_PER_PAGE; phoneCat.isVisible = m == Backgrounds.HOME_PHONE }
            ListPreference(ctx).apply {
                key = "home_wallpaper_mode"
                title = "Home screen"
                isPersistent = false
                isIconSpaceReserved = false
                entries = arrayOf("Same as black screens", "One wallpaper, scrolling with the views", "A wallpaper per view", "The phone's wallpaper, live ones too")
                entryValues = arrayOf("0", "1", "2", "3")
                value = Backgrounds.homeMode(ctx).toString()
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v ->
                    val m = (v as String).toInt()
                    EventsOptions.set(ctx, Backgrounds.SETTING_HOME_MODE, m.toString())
                    showMode(m)
                    if (m == Backgrounds.HOME_SCROLL && !Backgrounds.hasImage(ctx, Backgrounds.HOME_SCROLL_KIND)) {
                        pickingFor = Backgrounds.HOME_SCROLL_KIND; pickImage.launch(arrayOf("image/*"))
                    } else if (m == Backgrounds.HOME_SCROLL) {
                        // The picture is there already: show it (the switch below may have been left off).
                        EventsOptions.set(ctx, Backgrounds.setting(Backgrounds.HOME_SCROLL_KIND), 1.toString())
                        findPreference<ListPreference>("bg_${Backgrounds.HOME_SCROLL_KIND}")?.value = "1"
                    }
                    true
                }
                homeWall.addPreference(this)
            }
            (if (section == "wallpapers" && Offered.category(caps, "Home wallpaper")) screen else hidden).apply { addPreference(scrollCat); addPreference(pageCat); addPreference(phoneCat) }
            // Android's own pickers set it; the home screen shows it as it is, darkened as much as the user wants.
            link(phoneCat, "Choose a wallpaper", "With the phone's wallpaper picker", Intent.createChooser(Intent(Intent.ACTION_SET_WALLPAPER), null))
            if (ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_LIVE_WALLPAPER))
                link(phoneCat, "Live wallpapers", "Those of the applications that bring one", Intent(android.app.WallpaperManager.ACTION_LIVE_WALLPAPER_CHOOSER))
            ListPreference(ctx).apply {
                key = "home_phone_dim"; title = "Darken"; isPersistent = false; isIconSpaceReserved = false
                entries = arrayOf("Not at all", "A little", "Half", "Strongly"); entryValues = arrayOf("0", "30", "50", "70")
                value = Backgrounds.homeDim(ctx).toString()
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v -> EventsOptions.set(ctx, Backgrounds.SETTING_HOME_DIM, v as String); true }
                phoneCat.addPreference(this)
            }
            backgroundPrefs(scrollCat, Backgrounds.HOME_SCROLL_KIND, "Wallpaper", Backgrounds.setting(Backgrounds.HOME_SCROLL_KIND),
                arrayOf("Black", "Wallpaper"), 1)
            Backgrounds.PAGES.forEach { (kind, label) ->
                backgroundPrefs(pageCat, kind, label, Backgrounds.setting(kind), arrayOf("No wallpaper", "Wallpaper"), 1)
            }
            showMode(Backgrounds.homeMode(ctx))

            val events = category("Events view")
            link(if (Offered.row(caps, "feeds_app")) events else nowhere, "Feeds", "RSS and Atom feeds shown under Feed (the Feeds app)",
                Feeds.openApp())
            switch(events, Prefs.WEATHER, "Weather", "Current weather next to the date (Open-Meteo), for the place chosen below", true)
            // Owner 2026-12-04: the place page Glance's weather uses (search, pick, or the phone's own location), not
            // Android's text dialog. Glance built into the ROM can follow this place.
            Preference(ctx).apply {
                key = WEATHER_LOCATION_ROW
                title = "Weather location"
                summary = Prefs.weatherCity(ctx).ifBlank { if (Weather.place(ctx) == null) "Not chosen: the weather shows NO DATA" else "Your location (found once)" }
                intent = RemotePrefs.launcherIntent(ctx, WeatherPlaceActivity::class.java)
                isIconSpaceReserved = false
                events.addPreference(this)
                if (section == "events") dependency = Prefs.WEATHER
            }
            list(events, Prefs.WEATHER_UNITS, "Temperature", arrayOf("Celsius", "Fahrenheit"), arrayOf("c", "f"), "c")
                .also { if (section == "events") it.dependency = Prefs.WEATHER }
            val styles = EventsClassifier.Style.entries
            list(events, Prefs.eventsStyleKey(EventsClassifier.Section.NOTIFICATIONS.key), "Notifications layout", styles.map { it.title }.toTypedArray(),
                styles.map { it.key }.toTypedArray(), EventsClassifier.Style.GROUPED.key)
            list(events, Prefs.EVENTS_GROUP_TAP, "Tapping a group", arrayOf("Shows its notifications", "Opens the newest one", "Opens the application"),
                arrayOf(Prefs.TAP_EXPAND, Prefs.TAP_NEWEST, Prefs.TAP_APP), Prefs.TAP_EXPAND)
            list(events, Prefs.eventsStyleKey(EventsClassifier.Section.CALENDAR.key), "Calendar entries", arrayOf("Time and title", "One line each, small"),
                arrayOf(EventsClassifier.Style.GROUPED.key, EventsClassifier.Style.LINE.key), EventsClassifier.Style.GROUPED.key)
            // An ordinary install must be allowed to read the calendar; Events itself keeps no space for asking.
            if (ctx.packageManager.checkPermission(android.Manifest.permission.READ_CALENDAR, SharedPrefsProvider.LAUNCHER) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                Preference(ctx).apply {
                    key = "calendar_access"; title = "Show today\u2019s calendar"; isIconSpaceReserved = false; isPersistent = false
                    summary = "Allow Etesian to read your calendar"
                    setOnPreferenceClickListener {
                        askCalendar.launch(android.Manifest.permission.READ_CALENDAR); true
                    }
                    events.addPreference(this)
                }
            switch(events, Prefs.EVENTS_NOTE_PICTURES, "Pictures in notifications", "Pictures sent in messages, and others notifications bring, show under their text", false)
            if (Offered.row(caps, "feeds_app")) switch(events, Prefs.EVENTS_FEED_PICTURES, "Pictures in feeds", "Posts that have a picture show it under their text", false)
            Preference(ctx).apply {
                key = "page_sections"; title = "Order and layout"; isIconSpaceReserved = false; isPersistent = false
                summary = "What comes first, groups of your own, and the layout of each section or application"
                intent = Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_SECTION, "sections")
                events.addPreference(this)
            }
            Preference(ctx).apply {
                title = "Sorting notifications"
                summary = "Long-press in the Events view to start tidying: swipe entries away to dismiss them, tap one to show that app (or only that kind of its notifications) under another section, or Select several at once"
                isSelectable = false
                isIconSpaceReserved = false
                events.addPreference(this)
            }

            val search = category("Search")
            switch(search, Prefs.SEARCH_ENABLED, "Pull down to search",
                "Pull the Applications view down from the top to show a search bar", false)
            ListPreference(ctx).apply {
                key = Prefs.SEARCH_POSITION
                title = "Search bar position"
                entries = arrayOf("Top", "Bottom")
                entryValues = arrayOf("top", "bottom")
                setDefaultValue("top")
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                isIconSpaceReserved = false
                search.addPreference(this)
                if (section == "apps") dependency = Prefs.SEARCH_ENABLED
            }
            switch(search, Prefs.SEARCH_ALWAYS, "Always show the search bar",
                "The bar stays on the Applications view: no pulling down", false).also { if (section == "apps") it.dependency = Prefs.SEARCH_ENABLED }
            switch(search, Prefs.SEARCH_KEYBOARD, "Open keyboard automatically",
                "Otherwise tap the search bar to start typing", true).also { if (section == "apps") it.dependency = Prefs.SEARCH_ENABLED }
            findsRow(search, tasks = false).also { if (section == "apps") it.dependency = Prefs.SEARCH_ENABLED }

            // Desktop: the desktop menu's panes, as the home screen's deck (owner 2026-12-15).
            category("Desktop menu").also { if (section == "desktop") it.title = null }.addPreference(DesktopPanesView.Row(ctx))

            // A double tap on empty space, pinch in and pinch out ([HomeGestures]): nothing until one is chosen. In the
            // ROM under the swipes with two and three fingers; in the standalone app, which has none of those, here.
            // Under them, one finger's swipe up and down on a Home view's empty space ([HomePaneSwipes]), the same way.
            fun taps() {
                category("Taps and pinches on the home screen").addPreference(HomeGesturesRow(ctx))
                category("Swipes on a Home view").addPreference(HomeGesturesRow(ctx, HomeGesturesRow.paneSwipes(ctx)))
            }
            // The standalone app, on another system: the views of the deck only ([DeckEditor]), then how they look, then
            // the taps and pinches. A swipe over an application is the accessibility service's there, with nothing to
            // set: its row says whether it is on, and opens Android's page for it.
            if (DeckEditor.parts(SystemTasks.available(ctx)).serviceRow) {
                val views = category("Gestures")
                views.title = null
                views.addPreference(GestureDeckView.Row(ctx, swipes = false))
                views.addPreference(Preference(ctx).apply {
                    key = SWIPES_SERVICE_ROW; title = "Swipes over applications"; isIconSpaceReserved = false; isPersistent = false
                    summary = DeckEditor.serviceSummary(GestureService.isEnabled(ctx))
                    intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                })
                if (owner[home.title.toString()] == section) {
                    screen.removePreference(home); home.order = Preference.DEFAULT_ORDER; screen.addPreference(home)
                }
                taps()
            }

            // Built into the ROM, Etesian owns the system gestures.
            if (SystemTasks.available(ctx)) {
                val gestures = category("Gestures")
                // The home screen's views and the edge swipes as one deck (2026-11-25, owner); replaces Back by
                // swiping in, After swiping an app away and its Only from … switches. The deck has its own title.
                gestures.title = null
                gestures.addPreference(GestureDeckView.Row(ctx))
                // The task list keeps the view last pinched to; no setting for it (2026-11-27, owner).
                list(gestures, Prefs.CLOSE_DISTANCE, "Swipe distance to leave an app",
                    arrayOf("50% of the screen (N9)", "40%", "30%", "20%"),
                    arrayOf("50", "40", "30", "20"), "50")
                // How the home views look, under the deck that holds them (2026-11-27, owner: one page).
                if (owner[home.title.toString()] == section) {
                    // re-added with no order of its own, so it takes the next place (an order once given is kept)
                    screen.removePreference(home); home.order = Preference.DEFAULT_ORDER; screen.addPreference(home)
                }
                // Two and three finger swipes inside the application list or the task list, not from an edge
                // (2026-11-27, owner, as other launchers have them): one of the deck's actions or shortcuts, or nothing.
                val swipes = category("Swipes on the home screen")
                swipes.addPreference(HomeSwipesRow(ctx))
                taps()
                // Single hand mode, its own page (2026-11-27, owner). Size and height, live: the small screen changes
                // as a slider moves (also while on), and the two combine.
                val single = category("Single hand mode")
                if (section == "singlehand") single.title = null
                single.addPreference(SettingsPreview.Row(ctx, "singlehand"))
                androidx.preference.SeekBarPreference(ctx).apply {
                    key = "single_hand_size"; title = "Size"; isIconSpaceReserved = false; isPersistent = false
                    min = 50; max = 90; seekBarIncrement = 5; showSeekBarValue = false; updatesContinuously = true
                    value = Settings.Secure.getInt(ctx.contentResolver, "etesian_single_hand_size", 70).coerceIn(50, 90)
                    summary = "The small screen's width; it always sits in a corner, and a tap moves it to the nearest one"
                    setOnPreferenceChangeListener { _, v ->
                        runCatching { Settings.Secure.putInt(ctx.contentResolver, "etesian_single_hand_size", v as Int) }; true
                    }
                    single.addPreference(this)
                }
                androidx.preference.SeekBarPreference(ctx).apply {
                    key = "single_hand_height"; title = "Height"; isIconSpaceReserved = false; isPersistent = false
                    min = 50; max = 100; seekBarIncrement = 5; showSeekBarValue = false; updatesContinuously = true
                    value = Settings.Secure.getInt(ctx.contentResolver, "etesian_single_hand_height", 100).coerceIn(50, 100)
                    summary = "Makes the screen shorter without shrinking it: the top comes within reach of your thumb; " +
                        "with Size, both together"
                    setOnPreferenceChangeListener { _, v ->
                        runCatching { Settings.Secure.putInt(ctx.contentResolver, "etesian_single_hand_height", v as Int) }; true
                    }
                    single.addPreference(this)
                }
                val barActions = arrayOf("Back", "Minimise", "Close", "Open applications", "Breeze menu",
                    "Single hand mode", "Nothing")
                val barValues = arrayOf(Prefs.ACTION_BACK, Prefs.ACTION_MINIMISE, Prefs.ACTION_CLOSE,
                    Prefs.ACTION_SWITCHER, Prefs.ACTION_MENU, Prefs.ACTION_SINGLE_HAND, Prefs.ACTION_NONE)
                val bar = category("Breeze")
                if (section == "sidesense") bar.title = null
                switch(bar, Prefs.SIDE_SENSE, "Breeze",
                    "A handle on the screen edge, or a floating button; long-press it and drag it to move it",
                    Prefs.breeze(ctx))
                list(bar, Prefs.SIDEBAR_SIDE, "Place", arrayOf("Right edge", "Left edge", "Floating button"),
                    arrayOf("right", "left", Prefs.SIDE_FREE), "right")
                list(bar, Prefs.BREEZE_THEME, "Theme", arrayOf("Same as the toolbar", "Light", "Dark"),
                    arrayOf("toolbar", "light", "dark"), "toolbar")
                // Sizes: from a bottom-bar button up to three app icons, never past a quarter of the screen.
                fun size(key: String, title: String, min: Int, max: Int, def: Int, unit: String = "dp") =
                    androidx.preference.SeekBarPreference(ctx).apply {
                        this.key = key; this.title = title; isIconSpaceReserved = false
                        this.min = min; this.max = max; setDefaultValue(def.coerceIn(min, max))
                        showSeekBarValue = false; updatesContinuously = true
                        fun sum(v: Int) { summary = "$v" }
                        sum(androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).getInt(key, def).coerceIn(min, max))
                        setOnPreferenceChangeListener { _, v -> sum(v as Int); true }
                        bar.addPreference(this)
                    }
                size(Prefs.BREEZE_THICKNESS, "Handle thickness", 6, 28, 12)
                size(Prefs.BREEZE_OFFSET, "Distance from the edge", 0, 32, 4)
                size(Prefs.BREEZE_HEIGHT, "Handle height", Prefs.BREEZE_MIN_DP, Prefs.breezeMaxDp(ctx, true), 140)
                size(Prefs.BREEZE_BUTTON, "Floating button size", Prefs.BREEZE_MIN_DP, Prefs.breezeMaxDp(ctx, false), 56)
                val barGestures = category("Breeze gestures")
                barGestures.title = "Gestures"
                list(barGestures, Prefs.SIDEBAR_TAP, "Tap", barActions, barValues, Prefs.ACTION_MENU)
                list(barGestures, Prefs.SIDEBAR_DOUBLE_TAP, "Double tap", barActions, barValues, Prefs.ACTION_BACK)
                list(barGestures, Prefs.SIDEBAR_FLICK_IN, "Flick inwards", barActions, barValues, Prefs.ACTION_BACK)
                list(barGestures, Prefs.SIDEBAR_FLICK_UP, "Flick up", barActions, barValues, Prefs.ACTION_SWITCHER)
                list(barGestures, Prefs.SIDEBAR_FLICK_DOWN, "Flick down", barActions, barValues, Prefs.ACTION_NONE)
                breezeShortcuts = category("Breeze shortcuts").apply { title = "Menu buttons" }
                breezeWidgets = category("Breeze widgets").apply { title = "Menu widgets" }
                if (section == "sidesense") fillBreeze()

                val standby = category("Standby screen")
                link(standby, "Standby screen", "The clock, notifications and your own lines while locked, moving every minute",
                    Intent(ctx, com.bompotis.etesian.launcher.standby.StandbySettingsActivity::class.java))
                val lock = category("Notifications on the lock screen")
                fun secureList(key: String, title: String, labels: Array<String>, values: Array<String>,
                               current: String) = ListPreference(ctx).apply {
                    // Without a key the choice dialog can't open (IllegalArgumentException).
                    this.key = key
                    this.title = title
                    isPersistent = false
                    entries = labels; entryValues = values
                    value = current
                    summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                    isIconSpaceReserved = false
                    setOnPreferenceChangeListener { _, v ->
                        runCatching { android.provider.Settings.Secure.putString(ctx.contentResolver, key, v as String) }
                        true
                    }
                    lock.addPreference(this)
                }
                val cr = ctx.contentResolver
                secureList(Prefs.SECURE_LOCK_STYLE, "More notifications",
                    arrayOf("Stacked cards, slide up to see all", "“More” label (N9)"),
                    arrayOf("stack", "more"),
                    android.provider.Settings.Secure.getString(cr, Prefs.SECURE_LOCK_STYLE) ?: "stack")
                secureList(Prefs.SECURE_LOCK_MAX, "Notifications shown in full",
                    arrayOf("1", "2", "3 (N9)", "4", "5"), arrayOf("1", "2", "3", "4", "5"),
                    android.provider.Settings.Secure.getInt(cr, Prefs.SECURE_LOCK_MAX, 3).toString())

                val toolbar = category("Toolbar")
                InfoSwitch(ctx).apply {
                    title = "N9 toolbar"
                    summary = "The N9 toolbar under every app: Back, your shortcuts, or the app's own buttons"
                    isPersistent = false
                    isChecked = Prefs.bottomBar(ctx)
                    isIconSpaceReserved = false
                    setOnPreferenceChangeListener { _, value ->
                        Prefs.setBottomBar(ctx, value as Boolean)
                        true
                    }
                    toolbar.addPreference(this)
                }
                ListPreference(ctx).apply {
                    key = "toolbar_back_side"
                    title = "Back button"
                    isPersistent = false
                    isIconSpaceReserved = false
                    entries = arrayOf("Left", "Right")
                    entryValues = arrayOf("0", "1")
                    value = Prefs.toolbarBackSide(ctx).toString()
                    summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                    setOnPreferenceChangeListener { _, v ->
                        Prefs.setToolbarBackSide(ctx, (v as String).toInt())
                        true
                    }
                    toolbar.addPreference(this)
                }
                ListPreference(ctx).apply {
                    key = "toolbar_style"
                    title = "Toolbar theme"
                    isPersistent = false
                    isIconSpaceReserved = false
                    entries = arrayOf("N9 light", "Symbian Belle dark")
                    entryValues = arrayOf("0", "1")
                    value = Prefs.toolbarStyle(ctx).toString()
                    summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                    setOnPreferenceChangeListener { _, v ->
                        Prefs.setToolbarStyle(ctx, (v as String).toInt())
                        true
                    }
                    toolbar.addPreference(this)
                }
                link(toolbar, "Toolbar buttons", "Your shortcuts and macros, for all apps or per app",
                    Intent(ctx, ToolbarSettingsActivity::class.java))
            }

            // Additions the N9 did not have: ordinary settings on the page of what they change, each off
            // by default (Settings.Secure etesian_extra_*, see Extras), so a fresh phone is the pure N9.
            fun extra(cat: PreferenceCategory, name: String, title: String, summary: String) = InfoSwitch(ctx).apply {
                key = "secure_" + Extras.key(name)
                this.title = title; this.summary = summary
                isPersistent = false
                layoutResource = R.layout.pref_n9_switch_row
                widgetLayoutResource = R.layout.pref_n9_switch_widget
                isChecked = Extras.on(ctx, name)
                setOnPreferenceChangeListener { _, v ->
                    Extras.set(ctx, name, v as Boolean)
                    if (v && name == Extras.LOCK_WEATHER) Weather.refresh(ctx) {}
                    // Where the launcher is an ordinary app the user has to let it see the people and days these are about.
                    if (v && !RemotePrefs.isSettingsApp(ctx)) when (name) {
                        Extras.PRIORITY -> arrayOf(android.Manifest.permission.READ_CONTACTS)
                        Extras.TODAY -> arrayOf(android.Manifest.permission.READ_CALENDAR, android.Manifest.permission.READ_CONTACTS)
                        else -> emptyArray()
                    }.filter { ctx.checkSelfPermission(it) != android.content.pm.PackageManager.PERMISSION_GRANTED }
                        .takeIf { it.isNotEmpty() }?.let { activity?.requestPermissions(it.toTypedArray(), 9) }
                    if (v && name == Extras.EMERGENCY &&
                        ctx.checkSelfPermission(android.Manifest.permission.CALL_PHONE) != android.content.pm.PackageManager.PERMISSION_GRANTED)
                        activity?.requestPermissions(arrayOf(android.Manifest.permission.CALL_PHONE), 7)
                    true
                }
                // A switch that can do nothing on this install is not on the page.
                (if (Offered.extra(caps, name)) cat else nowhere).addPreference(this)
            }
            // A page with nothing to show on this install has no row leading to it.
            fun page(cat: PreferenceCategory, key: String, summary: String) = Preference(ctx).apply {
                this.key = "page_$key"; title = SECTIONS.first { it.key == key }.title; this.summary = summary
                isIconSpaceReserved = false; isPersistent = false
                intent = Intent(ctx, SettingsActivity::class.java).putExtra(EXTRA_SECTION, key)
                (if (Offered.section(caps, key)) cat else nowhere).addPreference(this)
            }
            fun secureList(cat: PreferenceCategory, k: String, t: String, names: Array<String>, values: Array<String>, def: String) = ListPreference(ctx).apply {
                key = "secure_$k"; title = t; isIconSpaceReserved = false; isPersistent = false
                entries = names; entryValues = values
                value = (if (k in EventsOptions.KEPT) EventsOptions.get(ctx, k) else Settings.Secure.getString(ctx.contentResolver, k))
                    ?.takeIf { it in values } ?: def
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v ->
                    if (k in EventsOptions.KEPT) EventsOptions.set(ctx, k, v as String)
                    else runCatching { Settings.Secure.putString(ctx.contentResolver, k, v as String) }.isSuccess
                }
                cat.addPreference(this)
            }

            // Events and notifications
            val notes = category("Notifications")
            extra(notes, Extras.ACTIONS, "Actions and snooze", "Long-press a notification: Mark as read, Snooze, Dismiss")
            extra(notes, Extras.INLINE_REPLY, "Inline reply", "Reply to a message from Events")
            secureList(notes, EventsOptions.ONGOING, "Ongoing notifications", EventsOptions.ONGOING_NAMES, EventsOptions.ONGOING_VALUES,
                EventsOptions.ongoing(ctx))
            secureList(notes, EventsOptions.OTHER, "Other notifications go to", EventsOptions.OTHER_NAMES, EventsOptions.OTHER_VALUES,
                "notifications")
            page(notes, "priority", "A person's messages, mail and calls first, grouped under them")
            page(notes, "dismissed", "Keep dismissed notifications as faded rows")
            page(notes, "feeds", "How often feeds update; notifications shown as feeds or hidden")
            val today = category("Today")
            extra(today, Extras.TODAY, "Today in Events", "One-line items above Notifications")
            androidx.preference.MultiSelectListPreference(ctx).apply {
                key = "secure_" + Today.KEY_ITEMS; title = "Items"
                isIconSpaceReserved = false; isPersistent = false
                entries = Today.ALL.map { it.second }.toTypedArray(); entryValues = Today.ALL.map { it.first }.toTypedArray()
                values = Today.shown(ctx)
                fun sum(v: Set<String>) = Today.ALL.filter { it.first in v }.joinToString(", ") { it.second }.ifEmpty { "None" }
                summary = sum(values)
                setOnPreferenceChangeListener { p, v ->
                    @Suppress("UNCHECKED_CAST") val set = v as Set<String>
                    EventsOptions.set(ctx, Today.KEY_ITEMS, Today.ALL.map { it.first }.filter { it in set }.joinToString(","))
                    p.summary = sum(set); true
                }
                today.addPreference(this)
            }
            // Over apps: how a notification shows while an app is open (SystemUI EtesianOverStyles); the
            // lock screen keeps its cards whatever is chosen. Discreet, the N9's one line, is the default.
            val over = category("Over apps")
            val style = secureList(over, NotifOver.STYLE, "Notifications over apps", NotifOver.STYLE_NAMES, NotifOver.STYLES, "n9")
            val shade = secureList(over, NotifOver.SHADE, "Strip transparency", NotifOver.SHADE_NAMES, NotifOver.SHADES, "medium")
            val colour = secureList(over, NotifOver.COLOUR, "Bubble colour", NotifOver.COLOUR_NAMES, NotifOver.COLOURS, "app")
            fun overOptions(v: String) { shade.isVisible = v == "belle"; colour.isVisible = v == "colour" }
            overOptions(NotifOver.style(ctx))
            style.setOnPreferenceChangeListener { _, v ->
                runCatching { Settings.Secure.putString(ctx.contentResolver, NotifOver.STYLE, v as String) }; overOptions(v as String); true
            }
            extra(over, Extras.COPIED, "“Copied” bubble", "A short bubble when something is copied, instead of the clipboard overlay")

            // Events and notifications → Order and layout
            fillSections(category("Order and layout").apply { title = null }, category("Applications with their own layout"), section == "sections")

            // Events and notifications → Priority people
            val prio = category("Priority people")
            if (section == "priority") prio.title = null
            extra(prio, Extras.PRIORITY, "Priority people", "Their notifications from any app come first, grouped under them")
            Priority.ids(ctx).forEach { id ->
                val name = Priority.nameOf(ctx, id) ?: "Contact $id"
                prio.addPreference(Preference(ctx).apply {
                    key = "priority_$id"; title = "★ $name"; summary = "Tap to remove"
                    isIconSpaceReserved = false; isPersistent = false
                    setOnPreferenceClickListener { Priority.set(ctx, id, false); prio.removePreference(this); true }
                })
            }
            prio.addPreference(Preference(ctx).apply {
                key = "priority_add"; title = "Add a person"; summary = "Or long-press their notification in Events"
                isIconSpaceReserved = false; isPersistent = false
                setOnPreferenceClickListener {
                    pickContact.launch(null); true
                }
            })

            // Events and notifications → Dismissed notifications (ghost rows)
            val ghosts = category("Dismissed notifications")
            if (section == "dismissed") ghosts.title = null
            extra(ghosts, Extras.GHOST_ROWS, "Keep dismissed notifications", "Faded rows at the end of Notifications; tap them for Earlier")
            secureList(ghosts, Ghosts.KEY_SIZE, "Size", arrayOf("Small", "Big"), arrayOf("small", "big"), "small")
            secureList(ghosts, Ghosts.KEY_ROWS, "Rows shown",
                arrayOf("0.5 (Big only)", "1", "1.5", "2", "2.5", "3"), arrayOf("0.5", "1", "1.5", "2", "2.5", "3"), "2.5")
            secureList(ghosts, Ghosts.KEY_KEEP, "Keep for",
                arrayOf("1 hour", "4 hours", "12 hours", "24 hours", "Forever"), arrayOf("1", "4", "12", "24", "0"), "24")

            // Events and notifications → Feeds: the Feeds app's update interval, and the apps filed under Feed.
            val feeds = category("Feeds")
            if (section == "feeds") feeds.title = null
            val every = if (section == "feeds") Feeds.interval(ctx) else -1
            if (every >= 0) ListPreference(ctx).apply {
                key = "feeds_interval"; title = "Update feeds"; isIconSpaceReserved = false; isPersistent = false
                entries = arrayOf("Every 15 minutes", "Every 30 minutes", "Every hour", "Every 3 hours", "Every 6 hours",
                    "Every 12 hours", "Once a day", "Only when opened")
                entryValues = arrayOf("15", "30", "60", "180", "360", "720", "1440", "0")
                value = every.toString().takeIf { it in entryValues } ?: "60"
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                setOnPreferenceChangeListener { _, v -> Feeds.setInterval(ctx, (v as String).toInt()); true }
                feeds.addPreference(this)
            }
            // The Feeds app's connections, managed here rather than from a menu in the app (2026-11-24, user): the sync
            // account, Linkwarden, and the feeds a sync skips. Each opens the app's own dialog or page over this one.
            if (section == "feeds" && every >= 0) {
                val conn = category("Connections")
                fun row(key: String, title: String, open: () -> Intent) = Preference(ctx).apply {
                    this.key = key; this.title = title; isIconSpaceReserved = false; isPersistent = false
                    setOnPreferenceClickListener { runCatching { startActivity(open()) }; true }
                    conn.addPreference(this)
                }
                row("feeds_account", "Sync") { Feeds.connectionsIntent("account") }
                row("feeds_linkwarden", "Linkwarden") { Feeds.connectionsIntent("linkwarden") }
                row("feeds_ignored", "Ignored feeds") { Feeds.ignoredIntent() }
                describeFeedConnections()
            }
            // Which of the followed sites Events shows; the rest stay in the Feeds app.
            val shownFeeds = category("Feeds shown in Events")
            if (section == "feeds") {
                val all = Feeds.feeds(ctx)
                val off = Feeds.hiddenInEvents(ctx)
                if (all.isEmpty()) shownFeeds.addPreference(Preference(ctx).apply {
                    title = "None"; summary = "Feeds you follow in the Feeds app are listed here"; isSelectable = false; isIconSpaceReserved = false
                })
                all.forEach { f ->
                    shownFeeds.addPreference(InfoSwitch(ctx).apply {
                        title = f.title.ifBlank { f.url }; summary = android.net.Uri.parse(f.url).host ?: f.url
                        isIconSpaceReserved = false; isPersistent = false; isChecked = f.url !in off
                        setOnPreferenceChangeListener { _, v -> Feeds.setShownInEvents(ctx, f.url, v as Boolean); true }
                    })
                }
            }
            val asFeeds = category("Notifications shown as feeds")
            if (section == "feeds") {
                val sections = setOf(EventsClassifier.Section.FEED, EventsClassifier.Section.HIDDEN)
                // The user's choices, and apps Etesian files under Feed by itself (from the notifications there now).
                val keys = LinkedHashMap<String, EventsClassifier.Section>()
                EventsClassifier.filed(ctx, sections).forEach { keys[it.key] = it.section }
                EventsStore.items.forEach { e ->
                    val sec = EventsClassifier.classify(ctx, e)
                    if (sec in sections) keys.putIfAbsent(EventsClassifier.keyOf(ctx, e), sec)
                }
                fun label(key: String): String {
                    val pkg = key.substringBefore('|')
                    val app = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }
                        .getOrDefault(pkg)
                    val channel = key.substringAfter('|', "")
                    val name = (EventsStore.items + EventsStore.live).firstOrNull { it.pkg == pkg && it.channelId == channel }?.channelName ?: channel
                    return if (channel.isEmpty()) app else "$app: $name"
                }
                fun summaryOf(sec: EventsClassifier.Section?) = when (sec) {
                    EventsClassifier.Section.FEED -> "Shown as feeds"
                    EventsClassifier.Section.HIDDEN -> "Hidden from Events"
                    else -> "Shown as notifications"
                }
                if (keys.isEmpty()) asFeeds.addPreference(Preference(ctx).apply {
                    title = "None"; summary = "Apps you show under Feed are listed here"; isSelectable = false; isIconSpaceReserved = false
                })
                keys.forEach { (k, sec) ->
                    asFeeds.addPreference(Preference(ctx).apply {
                        title = label(k); summary = summaryOf(sec); isIconSpaceReserved = false; isPersistent = false
                        setOnPreferenceClickListener { p ->
                            fun to(s: EventsClassifier.Section) = N9Sheet.Item(summaryOf(s)) {
                                EventsClassifier.set(ctx, k, s); p.summary = summaryOf(s)
                            }
                            N9Sheet.show(ctx, listOf(to(EventsClassifier.Section.NOTIFICATIONS),
                                to(EventsClassifier.Section.FEED), to(EventsClassifier.Section.HIDDEN)), title = p.title.toString(),
                                label = "Feed notifications")
                            true
                        }
                    })
                }
            }

            // Status menu (the options apply while your own layout is on; pure N9: all rows).
            val status = category("Status menu")
            if (section == "status") status.title = null
            extra(status, Extras.STATUS_MENU, "Your own layout", "A toggle strip, sliders and fewer rows; edit with the pencil")
            ListPreference(ctx).apply {
                key = StatusLayout.MAX_ROWS; title = "Visible rows"; isIconSpaceReserved = false
                entries = arrayOf("3", "4", "5", "All"); entryValues = arrayOf("3", "4", "5", "0"); setDefaultValue("0")
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                status.addPreference(this)
            }
            ListPreference(ctx).apply {
                key = StatusLayout.REVEAL; title = "Reveal hidden rows"; isIconSpaceReserved = false
                entries = arrayOf("Button", "Swipe down", "Both"); entryValues = arrayOf("button", "swipe", "both"); setDefaultValue("both")
                summaryProvider = ListPreference.SimpleSummaryProvider.getInstance()
                status.addPreference(this)
            }
            extra(status, Extras.MUSIC, "Music", "The small music player at the top")
            extra(status, Extras.STATUS_NOTIFICATIONS, "Notifications", "A Notifications block to add in edit mode; tap it there to pick its apps, apart from Events")
            extra(status, Extras.MODES, "Do Not Disturb and Modes", "A Mode strip under Profile")
            extra(status, Extras.PRIVACY, "Privacy indicators", "Camera and microphone in use, in the status bar")

            // Open applications
            switch(category("Cards"), Prefs.TASK_NAMES, "Application names", "Under each open application; off as on the N9", true)
            // The applications search, on the task list too: the same rows as under Applications, each its own choice.
            val tasksSearch = category("Search in the task list")
            fun needsIt(p: Preference) { if (section == "open") p.dependency = Prefs.TASKS_SEARCH_ENABLED }
            switch(tasksSearch, Prefs.TASKS_SEARCH_ENABLED, "Pull down to search",
                "Pull the task list down from the top to show a search bar", false)
            needsIt(list(tasksSearch, Prefs.TASKS_SEARCH_POSITION, "Search bar position", arrayOf("Top", "Bottom"), arrayOf("top", "bottom"), "top"))
            needsIt(switch(tasksSearch, Prefs.TASKS_SEARCH_ALWAYS, "Always show the search bar", "The bar stays on the task list: no pulling down", false))
            needsIt(switch(tasksSearch, Prefs.TASKS_SEARCH_KEYBOARD, "Open keyboard automatically", "Otherwise tap the search bar to start typing", true))
            needsIt(findsRow(tasksSearch, tasks = true))
            // What each of the two searches finds and how it shows it; the last one stays on.
            for ((page, tasks) in listOf("finds" to false, "finds_tasks" to true)) {
                val cat = category(if (tasks) "The task list's search finds" else "The applications search finds").apply { title = null }
                if (section != page) continue
                fillFinds(cat, tasks)
            }
            val arranging = category("Arranging")
            switch(arranging, RunningApps.AUTO_ARRANGE, "Auto-arrange", "The last opened app moves to the top", true)
            val carousel = category("Carousel")
            extra(carousel, Extras.CARD_ACTIONS, "Actions under the card", "Split view, Pop-up, Screenshot and App info")
            extra(carousel, Extras.PINNING, "App pinning", "Pin under the card keeps one app on screen")
            val split = category("Split screen")
            extra(split, Extras.SPLIT_MERGE, "Two-finger merge", "In edit mode, pull two cards together with two fingers; pull a pair apart to separate")

            // Applications
            // Order: the user's own (dragging in edit mode), or one the launcher keeps. Last opened and Most used see
            // everything with Android's usage access; without it only what is opened from the launcher, and the row
            // under it says so and opens Android's page for it.
            val usageRow = Preference(ctx).apply {
                key = "usage_access"; title = "Usage access"; isIconSpaceReserved = false; isPersistent = false
                summary = "Not allowed: only applications you open from here are counted. Tap to open Android's usage access"
                setOnPreferenceClickListener { openUsageAccess(); true }
            }
            val orderPref = list(gridCat, Prefs.APP_ORDER, "Arrange by", arrayOf("My own order", "Name", "Last opened", "Most used", "Last installed"),
                arrayOf(AppTweaks.ORDER_MINE, AppTweaks.ORDER_AZ, AppTweaks.ORDER_OPENED, AppTweaks.ORDER_USED, AppTweaks.ORDER_NEWEST), AppTweaks.ORDER_MINE)
            fun showOrder(value: String?) {
                val counts = value == AppTweaks.ORDER_USED || value == AppTweaks.ORDER_OPENED ||
                    (Prefs.appsRow(ctx) != AppsRow.OFF && Prefs.appsRowShows(ctx) != AppsRow.PINNED)
                usageRow.isVisible = counts && !AppRepository.usageAccess(ctx)
            }
            orderPref.setOnPreferenceChangeListener { _, v -> showOrder(v as String); true }
            gridCat.addPreference(usageRow)
            showOrder(Prefs.appOrder(ctx))
            // A row or two of applications that stay in place while the grid scrolls ([AppsRow]).
            val rowCat = category("Row of applications")
            val rowPref = list(rowCat, Prefs.APPS_ROW, "Row that stays in view", arrayOf("Off", "At the top", "At the bottom"),
                arrayOf(AppsRow.OFF, AppsRow.TOP, AppsRow.BOTTOM), AppsRow.OFF)
            val rowShows = list(rowCat, Prefs.APPS_ROW_SHOWS, "Shows", arrayOf("Pinned applications", "Most used", "Last opened"),
                arrayOf(AppsRow.PINNED, AppsRow.USED, AppsRow.OPENED), AppsRow.PINNED)
            val rowLines = list(rowCat, Prefs.APPS_ROW_LINES, "Rows", arrayOf("One", "Two"), arrayOf("1", "2"), "1")
            val rowPinned = Preference(ctx).apply {
                key = "apps_row_pinned"; title = "Pinned applications"; isIconSpaceReserved = false; isPersistent = false
                fun sum() = AppsRow.pinned(ctx).size.let { n -> if (n == 0) "None yet" else if (n == 1) "1 application" else "$n applications" }
                summary = sum()
                setOnPreferenceClickListener { AppsRow.choose(ctx) { summary = sum() }; true }
                rowCat.addPreference(this)
            }
            fun showRow(where: String, shows: String) {
                val on = where != AppsRow.OFF
                rowShows.isVisible = on; rowLines.isVisible = on
                rowPinned.isVisible = on && shows == AppsRow.PINNED
            }
            showRow(Prefs.appsRow(ctx), Prefs.appsRowShows(ctx))
            rowPref.setOnPreferenceChangeListener { _, v -> showRow(v as String, rowShows.value); view?.post { showOrder(orderPref.value) }; true }
            rowShows.setOnPreferenceChangeListener { _, v -> showRow(rowPref.value, v as String); view?.post { showOrder(orderPref.value) }; true }
            if (section == "apps") onOrderShown = { showOrder(Prefs.appOrder(ctx)) }
            switch(gridCat, Prefs.APP_NAMES, "Application names", "The name under each icon and folder", true)
            list(gridCat, Prefs.APP_NAME_SIZE, "Name size", arrayOf("Small", "Medium", "Large"),
                arrayOf(AppTweaks.NAMES_SMALL, AppTweaks.NAMES_MEDIUM, AppTweaks.NAMES_LARGE), AppTweaks.NAMES_MEDIUM)
                .also { if (section == "apps") it.dependency = Prefs.APP_NAMES }
            page(gridCat, "hidden", "Applications kept out of the grid and its folders")
            // From the notifications the Events view already has; nothing new to allow.
            list(gridCat, Prefs.NOTE_BADGES, "Notification badges", arrayOf("Off", "Dot", "Number"),
                arrayOf(Badges.OFF, Badges.DOT, Badges.NUMBER), Badges.OFF)
            switch(gridCat, Prefs.APP_MENUS, "Shortcuts on long press",
                "A hold on an application opens a menu: its shortcuts, Edit, App info and Edit home screen. " +
                "A hold on empty space still starts edit mode", false)
            // Applications → Hidden applications: every application with a switch; on is hidden.
            val hiddenApps = category("Hidden applications")
            if (section == "hidden") {
                hiddenApps.title = null
                val off = AppRepository.hidden(ctx)
                AppRepository.activities(ctx).map { it.componentName.flattenToString() to it.label.toString() }
                    .sortedBy { it.second.lowercase() }.forEach { (component, label) ->
                        hiddenApps.addPreference(InfoSwitch(ctx).apply {
                            title = label; isPersistent = false; isChecked = component in off
                            setOnPreferenceChangeListener { _, v -> AppRepository.setHidden(ctx, component, v as Boolean); true }
                        })
                    }
            }
            val priv = category("Private space")
            extra(priv, Extras.PRIVATE, "Private space", "Android's private space as a locked folder at the end of the grid")

            // Lock screen
            val under = category("Under the clock")
            extra(under, Extras.GLANCE, "Glance line", "Next alarm and event under the date")
            extra(under, Extras.LOCK_WEATHER, "Weather", "Current weather under the date (from the Events weather)")
            page(under, "emergency", "Owner and medical essentials beside the clock")

            // Emergency information: our own fields (Android's Emergency Information app keeps its data private).
            val emergency = category("Emergency information")
            if (section == "emergency") emergency.title = null
            extra(emergency, Extras.EMERGENCY, "Show on the lock screen", "Owner and essentials beside the clock; tap for the full card")
            androidx.preference.MultiSelectListPreference(ctx).apply {
                key = "secure_etesian_emergency_show"; title = "Shown beside the clock"
                isIconSpaceReserved = false; isPersistent = false
                entries = arrayOf("Name", "Blood type", "Allergies", "Medication", "Medical notes", "Organ donor")
                entryValues = arrayOf("name", "blood", "allergies", "medication", "notes", "donor")
                values = (Settings.Secure.getString(ctx.contentResolver, "etesian_emergency_show") ?: "name,blood,allergies").split(',').toSet()
                fun sum(v: Set<String>) = entryValues.indices.filter { entryValues[it].toString() in v }.joinToString(", ") { entries[it] }
                summary = sum(values)
                setOnPreferenceChangeListener { p, v ->
                    @Suppress("UNCHECKED_CAST") val set = v as Set<String>
                    val ordered = entryValues.map { it.toString() }.filter { it in set }
                    runCatching { Settings.Secure.putString(ctx.contentResolver, "etesian_emergency_show", ordered.joinToString(",")) }
                    p.summary = sum(set); true
                }
                emergency.addPreference(this)
            }
            val medical = category("Medical details")
            fun secureText(cat: PreferenceCategory, k: String, t: String, hint: String) = androidx.preference.EditTextPreference(ctx).apply {
                key = "secure_etesian_emergency_$k"; title = t; isIconSpaceReserved = false; isPersistent = false
                text = Emergency.get(ctx, k); dialogMessage = hint
                summaryProvider = androidx.preference.Preference.SummaryProvider<androidx.preference.EditTextPreference> { p ->
                    p.text?.takeIf { it.isNotBlank() }?.lines()?.joinToString(", ") ?: "Not set" }
                setOnPreferenceChangeListener { _, v -> Emergency.put(ctx, k, (v as String).trim()); true }
                cat.addPreference(this)
            }
            secureText(medical, "name", "Name", "Your name, shown beside the clock")
            secureText(medical, "blood", "Blood type", "For example A+")
            secureText(medical, "allergies", "Allergies", "")
            secureText(medical, "medication", "Medication", "")
            secureText(medical, "notes", "Medical notes", "")
            secureText(medical, "donor", "Organ donor", "Yes or No")
            val econtacts = category("Emergency contacts")
            secureText(econtacts, "contacts", "Contacts", "One per line: Name | relation | number")

            // Sharing
            val sheet = category("Share sheet")
            extra(sheet, Extras.SHARE, "N9 share sheet", "With a filter and pinned apps, instead of Android's")
            extra(sheet, Extras.SHARE_PEOPLE, "Suggested people", "A row of people at the top of the sheet")
            val nets = category("Networks")
            extra(nets, Extras.WIFI_QR, "Share network", "On the main settings page: a QR code and the password of your Wi-Fi")

            val system = category("System")
            // Etesian Shield (ROM only): ad and tracker blocking in the phone's DNS, off until turned on.
            Intent(SHIELD_SETTINGS).setPackage(SHIELD).takeIf {
                ctx.packageManager.resolveActivity(it, 0) != null
            }?.let { link(system, "Ad blocking and firewall", "Blocks ads and trackers; which apps may use the internet", it) }
            // What the user allows in Android's own settings ([Offered.grants]): the swipe service and the special
            // accesses where the launcher is an ordinary app, notification access everywhere.
            val launcher = android.net.Uri.parse("package:${SharedPrefsProvider.LAUNCHER}")
            fun allowed(p: String) = ctx.packageManager.checkPermission(p, SharedPrefsProvider.LAUNCHER) == android.content.pm.PackageManager.PERMISSION_GRANTED
            Offered.grants(caps, AppRepository.usageAccess(ctx), allowed(android.Manifest.permission.READ_CALENDAR), allowed(android.Manifest.permission.READ_CONTACTS)).forEach { g ->
                link(system, g.title, g.summary, when (g.id) {
                    Offered.GRANT_SWIPES -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                    Offered.GRANT_SYSTEM_SETTINGS -> Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, launcher)
                    Offered.GRANT_SILENCE -> Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)
                    Offered.GRANT_USAGE -> Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, launcher)
                    // Android asks only so many times itself: its page for the launcher always has the switch.
                    Offered.GRANT_CALENDAR, Offered.GRANT_CONTACTS -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, launcher)
                    else -> Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                }).key = g.id
            }
            link(system, "Default home app", "Choose Etesian as your home screen",
                Intent(Settings.ACTION_HOME_SETTINGS))
        }
    }
}
