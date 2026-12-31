package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.Capabilities.Can

/**
 * What the launcher shows, given what this install can do ([Capabilities]): the settings pages and their rows, the
 * actions a gesture may run, the status menu's toggles, the widgets and other components. What an install cannot do
 * is not shown at all (2026-12-23, owner): never a dead row, never a greyed one. With every capability (the ROM) each
 * list here is the whole one.
 *
 * Something the user can allow in Android's own settings is not hidden: [grants] lists the rows that lead there.
 */
object Offered {

    // ----- Etesian settings -----

    /** The pages of the main settings page, in order (SettingsActivity.SECTIONS has their titles and icons). */
    val MAIN = listOf("gestures", "desktop", "apps", "events", "status", "open", "wallpapers", "singlehand", "sidesense",
        "lock", "emergency", "sharing", "toolbar", "system", "backup")

    /** Which page each category of settings is on. */
    val OWNER = mapOf(
        "Home screen views" to "gestures", "Swipes on the home screen" to "gestures",
        "Taps and pinches on the home screen" to "gestures", "Swipes on a Home view" to "gestures",
        "Appearance" to "apps", "App grid" to "apps", "Row of applications" to "apps", "Search" to "apps",
        "Backgrounds" to "wallpapers", "Home wallpaper" to "wallpapers", "Events view" to "events",
        "Gestures" to "gestures", "Single hand mode" to "singlehand", "Breeze" to "sidesense", "Breeze gestures" to "sidesense",
        "Breeze shortcuts" to "sidesense", "Breeze widgets" to "sidesense", "Notifications on the lock screen" to "lock",
        "Standby screen" to "lock",
        "Toolbar" to "toolbar", "System" to "system",
        "Notifications" to "events", "Today" to "events", "Over apps" to "events",
        "Status menu" to "status", "Cards" to "open", "Search in the task list" to "open", "Arranging" to "open", "Carousel" to "open", "Split screen" to "open",
        "Private space" to "apps", "Under the clock" to "lock", "Emergency information" to "emergency",
        "Medical details" to "emergency", "Emergency contacts" to "emergency", "Share sheet" to "sharing",
        "Networks" to "sharing", "Priority people" to "priority", "Dismissed notifications" to "dismissed",
        "Feeds" to "feeds", "Feeds shown in Events" to "feeds", "Notifications shown as feeds" to "feeds",
        "Connections" to "feeds", "Desktop menu" to "desktop", "Backup and restore" to "backup",
        "Hidden applications" to "hidden",
        "The applications search finds" to "finds", "The task list's search finds" to "finds_tasks",
        "Order and layout" to "sections", "Applications with their own layout" to "sections")

    /** What a category needs; one not listed needs nothing. */
    private val CATEGORY_NEEDS: Map<String, List<Can>> = mapOf(
        "Swipes on the home screen" to listOf(Can.SYSTEM_GESTURES),
        "Single hand mode" to listOf(Can.SYSTEM_GESTURES, Can.ETESIAN_SYSTEM),
        "Breeze" to listOf(Can.SYSTEM_GESTURES), "Breeze gestures" to listOf(Can.SYSTEM_GESTURES),
        "Breeze shortcuts" to listOf(Can.SYSTEM_GESTURES), "Breeze widgets" to listOf(Can.SYSTEM_GESTURES),
        "Notifications on the lock screen" to listOf(Can.ETESIAN_SYSTEM), "Standby screen" to listOf(Can.ETESIAN_SYSTEM, Can.SLEEP),
        "Under the clock" to listOf(Can.ETESIAN_SYSTEM),
        "Toolbar" to listOf(Can.ETESIAN_SYSTEM),
        "Over apps" to listOf(Can.ETESIAN_SYSTEM),
        // The status menu opens from the status bar, which is the system's.
        "Status menu" to listOf(Can.SYSTEM_GESTURES, Can.ETESIAN_SETTINGS),
        "Arranging" to listOf(Can.SYSTEM_GESTURES),
        "Carousel" to listOf(Can.SYSTEM_GESTURES, Can.ETESIAN_SETTINGS), "Split screen" to listOf(Can.SYSTEM_GESTURES, Can.ETESIAN_SETTINGS),
        "Private space" to listOf(Can.PRIVATE_SPACE, Can.ETESIAN_SETTINGS),
        "Emergency information" to listOf(Can.ETESIAN_SYSTEM), "Medical details" to listOf(Can.ETESIAN_SYSTEM),
        "Emergency contacts" to listOf(Can.ETESIAN_SYSTEM),
        "Share sheet" to listOf(Can.ETESIAN_SYSTEM),
        "Networks" to listOf(Can.WIFI_PASSWORD, Can.ETESIAN_SETTINGS),
        "Feeds" to listOf(Can.FEEDS_APP), "Feeds shown in Events" to listOf(Can.FEEDS_APP), "Connections" to listOf(Can.FEEDS_APP),
        "Desktop menu" to listOf(Can.SYSTEM_GESTURES),
    )

    fun category(c: Capabilities, title: String) = CATEGORY_NEEDS[title].orEmpty().all(c::can)

    /** A page's categories that show, in no particular order. */
    fun categories(c: Capabilities, section: String) = OWNER.filter { it.value == section && category(c, it.key) }.keys

    /** A page with nothing left to show is not listed, and no row leads to it. */
    fun section(c: Capabilities, key: String) = categories(c, key).isNotEmpty()

    /** The main page's pages. */
    fun sections(c: Capabilities) = MAIN.filter { section(c, it) }

    /**
     * The line under a page's title on the main page: [whole] (SettingsActivity.SECTIONS), without what the page does
     * not have on this install. [shield]: whether Etesian's ad blocker and firewall is installed (its row on System).
     */
    fun summary(c: Capabilities, key: String, whole: String, shield: Boolean = true) = when {
        key == "gestures" && !category(c, "Swipes on the home screen") -> "Views, taps and pinches"
        key == "apps" && !category(c, "Private space") -> "Grid, icons, search"
        key == "open" && !category(c, "Arranging") -> "Names under the cards, search"
        // Etesian Shield comes with the ROM.
        key == "system" && !shield && !c.can(Can.ETESIAN_SYSTEM) -> "Permissions, default home app"
        else -> whole
    }

    /**
     * The rows on top of the main page. Share network is there while its switch (Sharing) is on: [shareNetwork].
     * Brightness needs [Can.SYSTEM_SETTINGS], which the user can allow ([grants]): it stays, and leads there until then.
     */
    fun quickRows(c: Capabilities, shareNetwork: Boolean) = listOfNotNull(
        "quick_flight".takeIf { c.can(Can.FLIGHT_MODE) },
        "quick_internet",
        "quick_wifi_share".takeIf { shareNetwork && extra(c, Extras.WIFI_QR) },
        "quick_mobile",
        "quick_brightness")

    /** What each of the switches kept in the system's store needs ([Extras]); all but [Extras.OWN] need that store. */
    private val EXTRA_NEEDS: Map<String, List<Can>> = mapOf(
        Extras.STATUS_MENU to listOf(Can.SYSTEM_GESTURES), Extras.MUSIC to listOf(Can.SYSTEM_GESTURES),
        Extras.STATUS_NOTIFICATIONS to listOf(Can.SYSTEM_GESTURES), Extras.MODES to listOf(Can.SYSTEM_GESTURES, Can.MODES),
        Extras.PRIVACY to listOf(Can.ETESIAN_SYSTEM, Can.APP_USE, Can.STOP_APPS),
        Extras.SHARE to listOf(Can.ETESIAN_SYSTEM), Extras.SHARE_PEOPLE to listOf(Can.ETESIAN_SYSTEM),
        Extras.PINNING to listOf(Can.SYSTEM_GESTURES), Extras.CARD_ACTIONS to listOf(Can.SYSTEM_GESTURES),
        Extras.SPLIT_MERGE to listOf(Can.SYSTEM_GESTURES),
        Extras.GLANCE to listOf(Can.ETESIAN_SYSTEM), Extras.LOCK_WEATHER to listOf(Can.ETESIAN_SYSTEM),
        Extras.EMERGENCY to listOf(Can.ETESIAN_SYSTEM), Extras.COPIED to listOf(Can.ETESIAN_SYSTEM),
        Extras.WIFI_QR to listOf(Can.WIFI_PASSWORD), Extras.PRIVATE to listOf(Can.PRIVATE_SPACE),
    )

    /** Whether the switch [name] ([Extras]) can do anything here: its row shows, and it counts as on, only then. */
    fun extra(c: Capabilities, name: String) = (name in Extras.OWN || c.can(Can.ETESIAN_SETTINGS)) && EXTRA_NEEDS[name].orEmpty().all(c::can)

    /** The switches that show, as [Extras.ALL] orders them. */
    fun extras(c: Capabilities) = Extras.ALL.map { it.name }.filter { extra(c, it) }

    /** The single rows that need something their category does not. */
    private val ROW_NEEDS: Map<String, List<Can>> = mapOf(
        // Events and notifications → Feeds (opens the Feeds application).
        "feeds_app" to listOf(Can.FEEDS_APP),
    )

    fun row(c: Capabilities, id: String) = ROW_NEEDS[id].orEmpty().all(c::can)

    /** A row that leads to something the user allows in Android's settings: what it unlocks is under its title. */
    class Grant(val id: String, val title: String, val summary: String)

    const val GRANT_SWIPES = "grant_swipes"
    const val GRANT_NOTIFICATIONS = "grant_notifications"
    const val GRANT_SYSTEM_SETTINGS = "grant_system_settings"
    const val GRANT_SILENCE = "grant_silence"
    const val GRANT_USAGE = "grant_usage"
    const val GRANT_CALENDAR = "grant_calendar"
    const val GRANT_CONTACTS = "grant_contacts"

    /**
     * System → the rows that open Android's own pages. Notification access is always there. The others are for what an
     * ordinary install must be allowed by the user, and show until it is; the ROM has all of it from the start.
     * [usageAccess]: whether Android's usage access is allowed (AppRepository.usageAccess); [calendar] and [contacts]:
     * whether the launcher may read them.
     */
    fun grants(c: Capabilities, usageAccess: Boolean, calendar: Boolean = true, contacts: Boolean = true) = listOfNotNull(
        Grant(GRANT_SWIPES, "Swipe gestures and live previews", "Turn on “Etesian swipe gestures” in Accessibility")
            .takeIf { !c.can(Can.SYSTEM_GESTURES) },
        Grant(GRANT_NOTIFICATIONS, "Notification access", "Lets the Events view show your notifications"),
        Grant(GRANT_SYSTEM_SETTINGS, "Modify system settings", "Lets the brightness slider and Rotation lock work")
            .takeIf { !c.can(Can.SYSTEM_SETTINGS) },
        Grant(GRANT_SILENCE, "Do Not Disturb access", "Lets Silent, as a gesture and as a switch widget, silence the phone")
            .takeIf { !c.can(Can.SILENCE) },
        Grant(GRANT_USAGE, "Usage access", "Lets Last opened and Most used count every application, and the Data tracker widget count mobile data")
            .takeIf { !usageAccess },
        Grant(GRANT_CALENDAR, "Calendar access", "Under Permissions: lets the Events view show today's entries").takeIf { !calendar },
        Grant(GRANT_CONTACTS, "Contacts access", "Under Permissions: lets Priority people and birthdays work").takeIf { !contacts },
    )

    // ----- gestures -----

    /** What each of the deck's actions needs to run from the home screen. */
    private val ACTION_NEEDS: Map<GestureDeck.Action, List<Can>> = mapOf(
        GestureDeck.Action.CLOSE to listOf(Can.SYSTEM_GESTURES), GestureDeck.Action.BACK to listOf(Can.SYSTEM_GESTURES),
        GestureDeck.Action.STATUS to listOf(Can.SYSTEM_GESTURES), GestureDeck.Action.PREVIOUS to listOf(Can.SYSTEM_GESTURES),
        GestureDeck.Action.LOCK to listOf(Can.SLEEP), GestureDeck.Action.SCREENSHOT to listOf(Can.PRESS_KEYS),
        GestureDeck.Action.SILENT to listOf(Can.SILENCE),
        GestureDeck.Action.ONE_HAND to listOf(Can.ETESIAN_SYSTEM), GestureDeck.Action.ROTATION to listOf(Can.SYSTEM_SETTINGS),
    )

    fun action(c: Capabilities, a: GestureDeck.Action) = ACTION_NEEDS[a].orEmpty().all(c::can)

    /** The actions a gesture on the home screen may be given ([HomeSwipes.CHOICES], those that can run here). */
    fun homeActions(c: Capabilities) = HomeSwipes.CHOICES.filter { action(c, it) }

    /** A stored choice still runs, and still shows as chosen, only while this install can do it. */
    fun target(c: Capabilities, t: HomeTarget?) = t?.takeIf { it !is HomeTarget.Act || action(c, it.action) }

    /**
     * Whether the home screen must keep the task list ([GestureDeck.required]): where Etesian's gestures are the system's
     * own there is no other way to it. On another phone Android's own list of open applications is always there.
     */
    fun tasksRequired(c: Capabilities) = c.can(Can.SYSTEM_GESTURES)

    /** Applications as home views ([AppPanes]): they need the system's tasks and gestures. */
    fun appPanes(c: Capabilities) = c.can(Can.SYSTEM_GESTURES)

    // ----- status menu -----

    private val TOGGLE_NEEDS: Map<String, List<Can>> = mapOf(
        "wifi" to listOf(Can.WIFI_SWITCH), "data" to listOf(Can.MOBILE_DATA), "bt" to listOf(Can.BLUETOOTH_SWITCH),
        "flight" to listOf(Can.FLIGHT_MODE), "rotate" to listOf(Can.SYSTEM_SETTINGS), "location" to listOf(Can.LOCATION_SWITCH),
        "record" to listOf(Can.ETESIAN_SYSTEM),
    )

    /** The toggle strip's switches ([StatusLayout.TOGGLES]) that can switch here. The rows are shortcuts to Android's
     *  pages, and all stay. */
    fun statusToggles(c: Capabilities) = StatusLayout.TOGGLES.filter { TOGGLE_NEEDS[it].orEmpty().all(c::can) }

    // ----- task list -----

    /** How an application is swiped away and the task list kept: by the system's own gestures (the ROM), by the
     *  accessibility service where the user turned it on, or not at all yet. */
    enum class Swipes { SYSTEM, SERVICE, NONE }

    fun swipes(c: Capabilities) = when {
        c.can(Can.SYSTEM_GESTURES) -> Swipes.SYSTEM
        c.can(Can.SWIPE_SERVICE) -> Swipes.SERVICE
        else -> Swipes.NONE
    }

    /** The task list's line that leads to the accessibility service: only while nothing swipes applications away. */
    fun servicePrompt(c: Capabilities) = swipes(c) == Swipes.NONE

    /** The buttons under the carousel's card, by their labels. */
    fun cardActions(c: Capabilities) =
        (if (extra(c, Extras.CARD_ACTIONS)) listOf("Split view", "Pop-up", "Screenshot", "App info") else emptyList()) +
            (if (extra(c, Extras.PINNING)) listOf("Pin") else emptyList())

    // ----- widgets and other components -----

    private val SWITCH_NEEDS: Map<String, List<Can>> = mapOf(
        "wifi" to listOf(Can.WIFI_SWITCH), "bluetooth" to listOf(Can.BLUETOOTH_SWITCH), "data" to listOf(Can.MOBILE_DATA),
        "silent" to listOf(Can.SILENCE), "flight" to listOf(Can.FLIGHT_MODE),
        "5g" to listOf(Can.MOBILE_DATA), "4g" to listOf(Can.MOBILE_DATA), "volte" to listOf(Can.MOBILE_DATA), "wfc" to listOf(Can.MOBILE_DATA),
    )

    /** Whether the Switch widget may switch [what] (BelleSwitch1Widget.KINDS); VPN opens Android's page, anywhere. */
    fun switch(c: Capabilities, what: String) = SWITCH_NEEDS[what].orEmpty().all(c::can)

    private const val PKG = "com.bompotis.etesian.launcher"

    private val COMPONENT_NEEDS: Map<String, List<Can>> = linkedMapOf(
        // Widgets, as widget pickers list them.
        "$PKG.BelleWifiSwitchWidget" to listOf(Can.WIFI_SWITCH),
        "$PKG.BelleTogglesWidget" to listOf(Can.MOBILE_DATA, Can.WIFI_SWITCH, Can.BLUETOOTH_SWITCH),
        "$PKG.BelleFeedsWidget" to listOf(Can.FEEDS_APP),
        "$PKG.BelleRssWidget" to listOf(Can.FEEDS_APP),
        // The app shortcut's target, the lock screen's card, and the doze screen (listed among Android's screen savers).
        "$PKG.SingleHandActivity" to listOf(Can.ETESIAN_SYSTEM),
        "$PKG.EmergencyCardActivity" to listOf(Can.ETESIAN_SYSTEM),
        "$PKG.standby.StandbyDream" to listOf(Can.ETESIAN_SYSTEM, Can.SLEEP),
    )

    /** The launcher's components that depend on a capability, and whether each works here ([Capabilities.syncComponents]). */
    fun components(c: Capabilities) = COMPONENT_NEEDS.mapValues { it.value.all(c::can) }
}
