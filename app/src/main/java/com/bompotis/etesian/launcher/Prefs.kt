package com.bompotis.etesian.launcher

import android.content.Context
import android.content.SharedPreferences
import androidx.preference.PreferenceManager

/** User settings, edited in [SettingsActivity]. */
object Prefs {
    /** Widgets as one scrolling list, or as fixed screens that never scroll. */
    const val WIDGETS_LAYOUT = "widgets_layout"
    const val WIDGETS_LIST = "list"
    const val WIDGETS_FIXED = "screens"
    const val SEARCH_ENABLED = "search_enabled"
    const val SEARCH_POSITION = "search_position"
    /** The search bar is always on the Applications view (with [SEARCH_ENABLED]). */
    const val SEARCH_ALWAYS = "search_always"
    const val SEARCH_KEYBOARD = "search_keyboard"
    /** The applications search also shows Glance's results (contacts, messages...), when Glance is installed. */
    const val SEARCH_EVERYTHING = "search_everything"
    /** The applications search also finds the hidden applications (Applications → Hidden applications). */
    const val SEARCH_HIDDEN = "search_hidden"
    /**
     * The same search on the task list, off until asked for, with its own place and its own way to open it. What it
     * finds is the applications search's to say ([SEARCH_EVERYTHING], [SEARCH_HIDDEN]).
     */
    const val TASKS_SEARCH_ENABLED = "tasks_search_enabled"
    const val TASKS_SEARCH_POSITION = "tasks_search_position"
    const val TASKS_SEARCH_ALWAYS = "tasks_search_always"
    const val TASKS_SEARCH_KEYBOARD = "tasks_search_keyboard"
    /** Glance's news as a screen, left of the others. */
    const val ICON_SHAPE = "icon_shape"
    /** Package name of the chosen ADW/Nova-format icon pack; "" for none. */
    const val ICON_PACK = "icon_pack"
    /** The N9 top light on every icon (IconLighting), off unless chosen. */
    const val ICON_LIGHTING = "icon_lighting"
    /** Applications with a themed (monochrome) icon are drawn in the system's Material You colours. */
    const val THEMED_ICONS = "themed_icons"
    const val PAGE_DOTS = "page_dots"
    const val DOTS_HIDDEN = "hidden"
    const val DOTS_TOP = "top"
    const val DOTS_BOTTOM = "bottom"
    const val GRID_COLUMNS = "grid_columns"
    const val GRID_ROWS = "grid_rows"
    const val ICON_SIZE = "icon_size"
    const val ICON_SIZE_MAX = 70
    const val CLOSE_DISTANCE = "close_distance"
    /** The grid's order: the user's own, or one the launcher keeps ([AppTweaks.ordered]). */
    const val APP_ORDER = "app_order"
    /** The applications that stay in view beside the grid ([AppsRow]): where, how many rows, and which. */
    const val APPS_ROW = "apps_row"
    const val APPS_ROW_LINES = "apps_row_lines"
    const val APPS_ROW_SHOWS = "apps_row_shows"
    fun appsRow(ctx: Context) = of(ctx).getString(APPS_ROW, AppsRow.OFF) ?: AppsRow.OFF
    fun appsRowLines(ctx: Context) = of(ctx).getString(APPS_ROW_LINES, "1")?.toIntOrNull()?.coerceIn(1, 2) ?: 1
    fun appsRowShows(ctx: Context) = of(ctx).getString(APPS_ROW_SHOWS, AppsRow.PINNED) ?: AppsRow.PINNED
    /** The names under the grid's icons: shown or not, and their size ([AppTweaks.nameSizeSp]). */
    const val APP_NAMES = "app_names"
    const val APP_NAME_SIZE = "app_name_size"

    /** How the task list opens: 3 or 2 thumbnails a row, or (only when a swipe opens it on its own) a carousel. */

    // Edge bar actions (ROM only).
    const val ACTION_MINIMISE = "minimise"
    const val ACTION_BACK = "back"
    const val ACTION_CLOSE = "close"
    const val ACTION_NONE = "none"
    const val ACTION_SWITCHER = "switcher"
    /** Breeze only: its small menu of shortcuts and widgets, under the button. */
    const val ACTION_MENU = "menu"
    /** Single hand mode on/off (the whole screen at half size). */
    const val ACTION_SINGLE_HAND = "single_hand"

    // Breeze: the edge bar, or a floating button when dragged away from the edges. Its place is set by
    // long-pressing it and dragging it.
    const val SIDE_SENSE = "side_sense"
    const val SIDEBAR_SIDE = "sidebar_side"
    const val SIDEBAR_POSITION = "sidebar_position"
    /** Horizontal centre of the floating button, as a percentage of the screen width (side "free"). */
    const val SIDEBAR_X = "sidebar_x"
    const val SIDEBAR_TAP = "sidebar_tap"
    const val SIDEBAR_DOUBLE_TAP = "sidebar_double_tap"
    /** Widgets in Breeze's menu: app widget ids, comma separated. */
    const val BREEZE_WIDGETS = "breeze_widgets"
    const val SIDE_FREE = "free"
    /** Breeze's look: "toolbar" (the bottom bar's theme), "light" or "dark". */
    const val BREEZE_THEME = "breeze_theme"
    /** Breeze's sizes, in dp: the handle's thickness and height, the floating button's side. */
    const val BREEZE_THICKNESS = "breeze_thickness"
    const val BREEZE_HEIGHT = "breeze_height"
    const val BREEZE_OFFSET = "breeze_offset"
    const val BREEZE_BUTTON = "breeze_button_size"
    const val SIDEBAR_FLICK_IN = "sidebar_flick_in"
    const val SIDEBAR_FLICK_UP = "sidebar_flick_up"
    const val SIDEBAR_FLICK_DOWN = "sidebar_flick_down"

    // Lock screen notifications (ROM only), read by SystemUI: "stack" shows the rest as stacked
    // cards (iPhone style), "more" as the N9's "More" label; max is how many show in full.
    const val SECURE_LOCK_STYLE = "etesian_lock_style"
    const val SECURE_LOCK_MAX = "etesian_lock_max"

    // N9 bottom toolbar (ROM only): stored directly in Settings.Secure, read by SystemUI.
    const val SECURE_BOTTOM_BAR = "etesian_bottom_bar"
    const val SECURE_BOTTOM_BAR_BUTTONS = "etesian_bottom_bar_buttons"
    fun bottomBar(ctx: Context) =
        android.provider.Settings.Secure.getInt(ctx.contentResolver, SECURE_BOTTOM_BAR, 1) == 1
    fun setBottomBar(ctx: Context, on: Boolean) =
        runCatching { android.provider.Settings.Secure.putInt(ctx.contentResolver, SECURE_BOTTOM_BAR, if (on) 1 else 0) }.getOrDefault(false)
    /** Entries are "pkg/cls" components or "settings:<intent action>". */
    // Which side of the toolbar Back sits on: 0 left, 1 right.
    const val SECURE_TOOLBAR_BACK_SIDE = "etesian_toolbar_back_side"
    fun toolbarBackSide(ctx: Context) =
        android.provider.Settings.Secure.getInt(ctx.contentResolver, SECURE_TOOLBAR_BACK_SIDE, 0)
    fun setToolbarBackSide(ctx: Context, side: Int) =
        runCatching { android.provider.Settings.Secure.putInt(ctx.contentResolver, SECURE_TOOLBAR_BACK_SIDE, side) }.getOrDefault(false)

    // N9 toolbar colours, shared by the system toolbar and the apps' own bars: 0 light, 1 black.
    const val SECURE_TOOLBAR_STYLE = "etesian_toolbar_style"
    fun toolbarStyle(ctx: Context) =
        android.provider.Settings.Secure.getInt(ctx.contentResolver, SECURE_TOOLBAR_STYLE, 0)
    fun setToolbarStyle(ctx: Context, style: Int) =
        runCatching { android.provider.Settings.Secure.putInt(ctx.contentResolver, SECURE_TOOLBAR_STYLE, style) }.getOrDefault(false)

    fun bottomBarButtons(ctx: Context): List<String> =
        android.provider.Settings.Secure.getString(ctx.contentResolver, SECURE_BOTTOM_BAR_BUTTONS)
            ?.split(',')?.map { it.trim() }?.filter { it.isNotEmpty() } ?: emptyList()
    fun setBottomBarButtons(ctx: Context, list: List<String>) =
        runCatching { android.provider.Settings.Secure.putString(ctx.contentResolver, SECURE_BOTTOM_BAR_BUTTONS,
            list.joinToString(",")) }.getOrDefault(false)

    fun of(ctx: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(ctx)

    /** The home views and the edge swipes (Etesian settings → Gestures): [GestureDeck]. A fresh phone is the N9. */
    const val GESTURE_DECK = "gesture_deck"
    fun gestureDeck(ctx: Context): GestureDeck = GestureDeck.parse(of(ctx).getString(GESTURE_DECK, null), Offered.tasksRequired(Capabilities.of(ctx))).let { d ->
        // Glance news only while Glance is there: its card leaves the deck and the hooks.
        if (Glance.available(ctx)) d else d.withCards(d.cards.filter { it.type != GestureDeck.Type.GLANCE }).let { x ->
            GestureDeck.Edge.entries.fold(x) { acc, e -> if (acc.hook(e).card?.type == GestureDeck.Type.GLANCE) acc.setHookCard(e, null) else acc }
        }
    }.let { Smartspacer.only(it, Smartspacer.installed(ctx)) }   // and Smartspacer's only while Smartspacer is there
        .let { if (Offered.appPanes(Capabilities.of(ctx))) it else GestureDeck.without(it, GestureDeck.Type.APP) }
    /** The deck for a swipe with [fingers] fingers: one finger's cards, that count's own hooks (one finger's until set). */
    fun gestureDeck(ctx: Context, fingers: Int): GestureDeck = gestureDeck(ctx).let { base ->
        if (fingers <= 1) base else GestureDeck.withHooks(base, of(ctx).getString("${GESTURE_DECK}_$fingers", null))
    }
    /** Saves [d]'s hooks as [fingers] fingers' (one finger: the whole deck, [setGestureDeck]). */
    fun setGestureDeck(ctx: Context, d: GestureDeck, fingers: Int): Boolean {
        if (fingers <= 1) return setGestureDeck(ctx, d)
        if (!d.valid) return false
        of(ctx).edit().putString("${GESTURE_DECK}_$fingers", d.serialiseHooks()).apply(); return true
    }
    /** Saves [d] if it keeps the rules (Applications placed, and the task list where it must be); returns whether it did. */
    fun setGestureDeck(ctx: Context, d: GestureDeck): Boolean {
        if (!d.valid) return false
        of(ctx).edit().putString(GESTURE_DECK, d.serialise()).apply(); return true
    }

    fun pageDots(ctx: Context) = of(ctx).getString(PAGE_DOTS, DOTS_HIDDEN) ?: DOTS_HIDDEN
    fun widgetsFixed(ctx: Context) = of(ctx).getString(WIDGETS_LAYOUT, WIDGETS_LIST) == WIDGETS_FIXED
    /** [tasks]: the task list's search, else the Applications view's. */
    fun searchEnabled(ctx: Context, tasks: Boolean = false) = of(ctx).getBoolean(if (tasks) TASKS_SEARCH_ENABLED else SEARCH_ENABLED, false)
    fun searchAlways(ctx: Context, tasks: Boolean = false) =
        searchEnabled(ctx, tasks) && of(ctx).getBoolean(if (tasks) TASKS_SEARCH_ALWAYS else SEARCH_ALWAYS, false)
    fun searchAtTop(ctx: Context, tasks: Boolean = false) = of(ctx).getString(if (tasks) TASKS_SEARCH_POSITION else SEARCH_POSITION, "top") == "top"
    fun searchKeyboard(ctx: Context, tasks: Boolean = false) = of(ctx).getBoolean(if (tasks) TASKS_SEARCH_KEYBOARD else SEARCH_KEYBOARD, true)
    fun searchEverything(ctx: Context) = of(ctx).getBoolean(SEARCH_EVERYTHING, true) && Glance.available(ctx)
    fun searchHidden(ctx: Context) = of(ctx).getBoolean(SEARCH_HIDDEN, false)
    fun appNames(ctx: Context) = of(ctx).getBoolean(APP_NAMES, true)
    fun appNameSize(ctx: Context) = of(ctx).getString(APP_NAME_SIZE, AppTweaks.NAMES_MEDIUM) ?: AppTweaks.NAMES_MEDIUM
    /** Applications → Notification badges: [Badges.OFF] (a fresh phone), [Badges.DOT] or [Badges.NUMBER]. */
    const val NOTE_BADGES = "note_badges"
    fun noteBadges(ctx: Context) = of(ctx).getString(NOTE_BADGES, Badges.OFF) ?: Badges.OFF
    /** Applications → Shortcuts on long press: a hold on an application opens its menu ([AppMenu]), not edit mode. */
    const val APP_MENUS = "app_menus"
    fun appMenus(ctx: Context) = of(ctx).getBoolean(APP_MENUS, false)
    fun appOrder(ctx: Context) = of(ctx).getString(APP_ORDER, AppTweaks.ORDER_MINE) ?: AppTweaks.ORDER_MINE
    fun gridColumns(ctx: Context) = of(ctx).getString(GRID_COLUMNS, "4")!!.toInt()
    /** 0 = automatic spacing. */
    fun gridRows(ctx: Context) = of(ctx).getString(GRID_ROWS, "0")!!.toInt()
    fun iconSizeDp(ctx: Context) = of(ctx).getString(ICON_SIZE, "58")!!.toInt()
    /** Whether the task list is a view only a swipe opens (on a hook, not among the home screen's views). */
    fun tasksSwipeOnly(ctx: Context) = gestureDeck(ctx).swipeOnly.values.any { it.type == GestureDeck.Type.TASKS }
    /** How far an application must be swiped to send it to the background (N9: half the screen). */
    fun closeDistance(ctx: Context) =
        (of(ctx).getString(CLOSE_DISTANCE, "50") ?: "50").toFloatOrNull()?.div(100f) ?: 0.5f
    /** Breeze: the one edge bar, its own setting (on with "sidebar" as Back before). */
    fun breeze(ctx: Context): Boolean {
        // The toolbar's side strip is gone (Breeze is the one edge bar): an old choice of it turns Breeze on.
        runCatching {
            if (android.provider.Settings.Secure.getInt(ctx.contentResolver, "etesian_toolbar_mode", 0) == 1) {
                android.provider.Settings.Secure.putInt(ctx.contentResolver, "etesian_toolbar_mode", 0)
                of(ctx).edit().putBoolean(SIDE_SENSE, true).apply()
            }
        }
        return of(ctx).getBoolean(SIDE_SENSE, false)
    }
    fun setSideBarPlace(ctx: Context, side: String, percent: Int, xPercent: Int = 50) =
        of(ctx).edit().putString(SIDEBAR_SIDE, side).putString(SIDEBAR_POSITION, percent.coerceIn(5, 95).toString())
            .putString(SIDEBAR_X, xPercent.coerceIn(5, 95).toString()).apply()
    fun sideBarX(ctx: Context) = of(ctx).getString(SIDEBAR_X, "50")!!.toInt()
    fun breezeWidgets(ctx: Context): List<Int> =
        of(ctx).getString(BREEZE_WIDGETS, "")!!.split(',').mapNotNull { it.toIntOrNull() }
    fun setBreezeWidgets(ctx: Context, ids: List<Int>) = of(ctx).edit().putString(BREEZE_WIDGETS, ids.joinToString(",")).apply()
    /** The bottom bar's button: the smallest Breeze (or its button) gets. */
    const val BREEZE_MIN_DP = 48
    /** The largest: three app icons, and never more than a quarter of the screen. */
    fun breezeMaxDp(ctx: Context, alongHeight: Boolean): Int {
        val m = ctx.resources.displayMetrics
        val quarter = ((if (alongHeight) m.heightPixels else minOf(m.widthPixels, m.heightPixels)) / m.density / 4).toInt()
        return minOf(iconSizeDp(ctx) * 3, quarter).coerceAtLeast(BREEZE_MIN_DP)
    }
    fun breezeThicknessDp(ctx: Context) = of(ctx).getInt(BREEZE_THICKNESS, 12).coerceIn(6, 28)
    fun breezeOffsetDp(ctx: Context) = of(ctx).getInt(BREEZE_OFFSET, 4).coerceIn(0, 32)
    fun breezeHeightDp(ctx: Context) = of(ctx).getInt(BREEZE_HEIGHT, 140).coerceIn(BREEZE_MIN_DP, breezeMaxDp(ctx, true))
    fun breezeButtonDp(ctx: Context) = of(ctx).getInt(BREEZE_BUTTON, 56).coerceIn(BREEZE_MIN_DP, breezeMaxDp(ctx, false))

    fun breezeDark(ctx: Context) = when (of(ctx).getString(BREEZE_THEME, "toolbar")) {
        "dark" -> true
        "light" -> false
        else -> com.bompotis.etesian.toolbar.EtesianToolbar.userDark(ctx)
    }
    fun sideBarSide(ctx: Context) = of(ctx).getString(SIDEBAR_SIDE, "right")!!
    /** Bar centre as a percentage of the screen height. */
    fun sideBarPosition(ctx: Context) = of(ctx).getString(SIDEBAR_POSITION, "45")!!.toInt()
    fun sideBarAction(ctx: Context, gesture: String) = of(ctx).getString(gesture, when (gesture) {
        SIDEBAR_FLICK_IN, SIDEBAR_DOUBLE_TAP -> ACTION_BACK
        SIDEBAR_FLICK_UP -> ACTION_SWITCHER
        SIDEBAR_TAP -> ACTION_MENU
        else -> ACTION_NONE
    })!!
    const val WEATHER = "weather"
    const val WEATHER_UNITS = "weather_units"
    fun weatherEnabled(ctx: Context) = of(ctx).getBoolean(WEATHER, true)
    const val WEATHER_CITY = "weather_city"
    fun weatherCity(ctx: Context) = of(ctx).getString(WEATHER_CITY, "")!!
    /** "lat,lon" of the place picked in the place picker, kept with its name (two towns can share one). */
    const val WEATHER_PLACE = "weather_place"
    fun weatherFahrenheit(ctx: Context) = of(ctx).getString(WEATHER_UNITS, "c") == "f"
    fun eventsStyleKey(section: String) = "events_style_$section"
    private fun style(key: String?) = EventsClassifier.Style.entries.firstOrNull { it.key == key }
    /** The layout of a section, or of a group of the user's, by its key ([EventsSections]): a group's is Notifications' until it has one. */
    fun eventsStyle(ctx: Context, section: String): EventsClassifier.Style = style(of(ctx).getString(eventsStyleKey(section), null))
        ?: if (EventsClassifier.Section.entries.none { it.key == section }) eventsStyle(ctx, EventsClassifier.Section.NOTIFICATIONS.key) else EventsClassifier.Style.GROUPED

    private const val EVENTS_APP_STYLE = "events_style_app_"
    /** One application's own layout, whatever section its notifications are in; null: as the section. */
    fun eventsAppStyle(ctx: Context, pkg: String) = style(of(ctx).getString(EVENTS_APP_STYLE + pkg, null))
    fun setEventsAppStyle(ctx: Context, pkg: String, s: EventsClassifier.Style?) = of(ctx).edit()
        .apply { if (s == null) remove(EVENTS_APP_STYLE + pkg) else putString(EVENTS_APP_STYLE + pkg, s.key) }.apply()
    fun eventsAppStyles(ctx: Context): Map<String, EventsClassifier.Style> = of(ctx).all.entries
        .filter { it.key.startsWith(EVENTS_APP_STYLE) }.mapNotNull { (k, v) -> style(v as? String)?.let { k.removePrefix(EVENTS_APP_STYLE) to it } }.toMap()

    /** What a tap on an application's group does: opens it out, or opens the newest one, or the application. */
    const val EVENTS_GROUP_TAP = "events_group_tap"
    const val TAP_EXPAND = "expand"
    const val TAP_NEWEST = "newest"
    const val TAP_APP = "app"
    fun eventsGroupTap(ctx: Context) = of(ctx).getString(EVENTS_GROUP_TAP, TAP_EXPAND) ?: TAP_EXPAND

    /** The names under the cards of Open applications; without them it is the N9's bare grid. */
    const val TASK_NAMES = "open_app_names"
    fun taskNames(ctx: Context) = of(ctx).getBoolean(TASK_NAMES, true)

    /** Feed posts show their pictures under the text, as wide as it (N9); off until chosen. */
    const val EVENTS_FEED_PICTURES = "events_feed_pictures_shown"
    fun eventsFeedPictures(ctx: Context) = of(ctx).getBoolean(EVENTS_FEED_PICTURES, false)
    /** The same for notifications: pictures sent in a message, a screenshot. */
    const val EVENTS_NOTE_PICTURES = "events_note_pictures_shown"
    fun eventsNotePictures(ctx: Context) = of(ctx).getBoolean(EVENTS_NOTE_PICTURES, false)
    fun iconPack(ctx: Context) = of(ctx).getString(ICON_PACK, defaultIconPack(ctx))!!
    /** Meeye when the ROM has it (it is preinstalled), else none. */
    fun defaultIconPack(ctx: Context) =
        if (runCatching { ctx.packageManager.getPackageInfo(IconPacks.MEEYE, 0) }.isSuccess) IconPacks.MEEYE else ""
    fun themedIcons(ctx: Context) = of(ctx).getBoolean(THEMED_ICONS, false)
    fun iconLighting(ctx: Context) = of(ctx).getBoolean(ICON_LIGHTING, false)
    fun iconShape(ctx: Context) = of(ctx).getString(ICON_SHAPE, IconFactory.SHAPE_N9)!!
}
