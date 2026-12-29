package com.bompotis.etesian.launcher

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceGroup
import androidx.preference.TwoStatePreference
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bompotis.etesian.launcher.Capabilities.Can
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The launcher as an ordinary app, on a phone without the Etesian system ([Capabilities], [Offered]): nothing it
 * cannot do is shown, every row that is shown does something, and nothing crashes. Skipped where the launcher is the
 * system's own (the ROM, or a build signed with the system's key).
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.OrdinaryPhoneDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Pictures of every settings page go to files/shots/phone-*.png.
 */
@RunWith(AndroidJUnit4::class)
class OrdinaryPhoneDeviceTest : DeviceKit() {
    private val caps = Capabilities.of(ctx)
    private val pm = ctx.packageManager
    private var page: Activity? = null

    @Before fun onlyOnAnOrdinaryPhone() {
        assumeFalse("the launcher is the system's own here", caps.can(Can.SYSTEM_GESTURES))
        shell("input keyevent KEYCODE_WAKEUP"); shell("wm dismiss-keyguard")
    }

    @After fun leave() {
        listOf(page, home).forEach { a -> a?.let { inst.runOnMainSync { if (!it.isFinishing) it.finish() } } }
        shell("input keyevent KEYCODE_HOME")
    }

    @Test fun nothingTheSystemKeepsForItselfIsHeld() {
        Capabilities.PERMISSIONS.keys.forEach { assertFalse("$it", caps.can(it)) }
        assertFalse(caps.can(Can.WIFI_SWITCH))
        assertEquals(listOf("gestures", "apps", "events", "open", "wallpapers", "system", "backup"), Offered.sections(caps))
    }

    // ------------------------------------------------------------ Etesian settings

    private fun open(section: String?): SettingsActivity {
        page?.let { a -> inst.runOnMainSync { if (!a.isFinishing) a.finish() } }
        val i = Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
        if (section != null) i.putExtra(SettingsActivity.EXTRA_SECTION, section)
        val a = inst.startActivitySync(i) as SettingsActivity
        page = a
        until("settings ${section ?: "main"} has the focus") { a.hasWindowFocus() }
        settle()
        return a
    }

    private fun fragment(a: SettingsActivity) = main { a.supportFragmentManager.findFragmentById(R.id.settings_container) as PreferenceFragmentCompat }

    /** The rows as shown, top to bottom: every visible preference that is not a heading. */
    private fun rows(g: PreferenceGroup, out: MutableList<Preference> = ArrayList()): List<Preference> {
        for (i in 0 until g.preferenceCount) {
            val p = g.getPreference(i)
            if (!p.isVisible) continue
            if (p is PreferenceGroup) rows(p, out) else out += p
        }
        return out
    }

    private fun headings(g: PreferenceGroup): List<String> = (0 until g.preferenceCount).map { g.getPreference(it) }
        .filter { it is PreferenceCategory && it.isVisible && (it as PreferenceCategory).preferenceCount > 0 }.mapNotNull { it.title?.toString() }

    private fun name(p: Preference) = p.title?.toString() ?: p.key ?: p.javaClass.simpleName

    /** Everything that tells a row did something: the screen it is on, its own state, the list around it, what is stored. */
    private fun state(a: SettingsActivity, p: Preference) = main {
        listOf(a.hasWindowFocus(), a.isFinishing, (p as? TwoStatePreference)?.isChecked, p.summary?.toString(),
            rows(fragment(a).preferenceScreen).size, androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx).all.toString())
    }

    /** The row's view, scrolled to. */
    private fun viewOf(a: SettingsActivity, p: Preference): View {
        val f = fragment(a)
        main { f.scrollToPreference(p) }
        settle()
        var v: View? = null
        until("the row ${name(p)} is on the screen") {
            v = main {
                val list = f.listView
                val adapter = list.adapter as androidx.preference.PreferenceGroupAdapter
                val at = (0 until adapter.itemCount).firstOrNull { adapter.getItem(it) === p } ?: return@main null
                list.findViewHolderForAdapterPosition(at)?.itemView?.takeIf { it.isShown && it.height > 0 }
            }
            v != null
        }
        return v!!
    }

    /** Back to the page, from whatever a row opened over it (a sheet, a dialog, another application's page). */
    private fun comeBack(a: SettingsActivity): Boolean {
        repeat(4) {
            if (main { a.hasWindowFocus() && !a.isFinishing }) return true
            shell("input keyevent KEYCODE_BACK"); settle()
        }
        return main { a.hasWindowFocus() && !a.isFinishing }
    }

    /**
     * Opens [section], takes its picture, and taps every row a finger can tap (at most [most] of them): each must do
     * something. Returns the rows' titles.
     */
    private fun tapEveryRow(section: String?, most: Int = Int.MAX_VALUE): List<String> {
        var a = open(section)
        shot("phone-settings-${section ?: "main"}")
        val titles = main { rows(fragment(a).preferenceScreen).map(::name) }
        val n = titles.size
        var tapped = 0
        for (i in 0 until n) {
            val p = main { rows(fragment(a).preferenceScreen).getOrNull(i) } ?: break
            // Not for tapping: a line of text, the deck and the gesture rows (they have their own tests), the slider.
            if (!main { p.isSelectable && p.isEnabled } || p.javaClass.name.endsWith("Row") && p !is SettingsActivity.QuickRow) continue
            if (tapped++ >= most) break
            val before = state(a, p)
            tap(middle(viewOf(a, p)))
            settle()
            assertTrue("\"${name(p)}\" on ${section ?: "the main page"} does nothing", state(a, p) != before)
            // A switch goes back to where it was.
            if (p is TwoStatePreference && main { a.hasWindowFocus() }) { tap(middle(viewOf(a, p))); settle() }
            if (!comeBack(a)) a = open(section)
        }
        return titles
    }

    @Test fun theMainPageHasOnlyWhatWorksAndEveryRowOpensSomething() {
        val titles = tapEveryRow(null)
        assertEquals(listOf("Internet connection", "Mobile network", "quick_brightness", "Home screen and gestures", "Applications",
            "Events and notifications", "Open applications", "Wallpapers and backgrounds", "System", "Backup and restore"), titles)
    }

    @Test fun theBrightnessSliderLeadsToAndroidsPageUntilItIsAllowed() {
        assumeFalse(caps.can(Can.SYSTEM_SETTINGS))
        val a = open(null)
        val bar = main { views(a.window.decorView).first { it is SeekBar && it.isShown } }
        tap(middle(bar)); settle()
        until("Android's page for changing system settings is in front") { !main { a.hasWindowFocus() } }
        shot("phone-settings-brightness-grant")
        assertTrue(comeBack(a))
    }

    @Test fun everyRowOfEveryPageDoesSomething() {
        val shown = HashMap<String, List<String>>()
        for (s in Offered.sections(caps)) shown[s] = tapEveryRow(s)
        // Sub pages: Feeds (notifications shown as feeds) and Hidden applications (a switch per application: two will do).
        shown["feeds"] = tapEveryRow("feeds")
        // What only the launcher obeys is kept by the launcher itself, and works here too.
        for (s in listOf("priority", "dismissed", "sections")) shown[s] = tapEveryRow(s)
        shown["hidden"] = tapEveryRow("hidden", most = 2)
        val all = shown.values.flatten()
        // What needs the Etesian system is on no page.
        for (gone in listOf("Flight mode", "Share network", "Private space",
            "Notifications over apps", "“Copied” bubble", "Your own layout", "N9 toolbar", "Standby screen", "Glance line",
            "N9 share sheet", "Auto-arrange", "Actions under the card", "App pinning", "Swipe distance to leave an app"))
            assertFalse("$gone is shown", gone in all)
        // Without the Feeds application only the page of that name is left (notifications shown as feeds), not the link.
        if (!caps.can(Can.FEEDS_APP)) assertEquals(1, shown.getValue("events").count { it == "Feeds" })
        for (row in listOf("Actions and snooze", "Inline reply", "Ongoing notifications", "Priority people", "Dismissed notifications", "Order and layout"))
            assertTrue(row, row in shown.getValue("events"))
        // What the user can allow is on the System page, with the rows that were always there.
        val system = shown.getValue("system")
        for (row in Offered.grants(caps, AppRepository.usageAccess(ctx)).map { it.title } + "Default home app") assertTrue(row, row in system)
        assertTrue("Swipes over applications" in shown.getValue("gestures"))
    }

    @Test fun aPageThatIsNotOfferedShowsNothingEvenWhenOpenedByName() {
        for (s in Offered.MAIN - Offered.sections(caps).toSet()) {
            val a = open(s)
            assertEquals(s, emptyList<String>(), main { headings(fragment(a).preferenceScreen) })
            assertEquals(s, emptyList<String>(), main { rows(fragment(a).preferenceScreen).map(::name) })
        }
    }

    // ------------------------------------------------------------ status menu

    private fun statusMenu(): StatusMenuActivity {
        page?.let { a -> inst.runOnMainSync { if (!a.isFinishing) a.finish() } }
        val a = inst.startActivitySync(Intent(ctx, StatusMenuActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as StatusMenuActivity
        page = a
        until("the status menu has the focus") { a.hasWindowFocus() }
        settle()
        return a
    }

    private fun leftFor(a: Activity, what: String) {
        until("$what: another page is in front") { main { !a.hasWindowFocus() || a.isFinishing } }
        repeat(3) { shell("input keyevent KEYCODE_BACK"); settle() }
    }

    /**
     * No gesture offered here opens the status menu, but a setup restored from the ROM may still hold one: opened, it
     * has no dead row. Its rows open Android's pages; the bars set what they may, and lead to Android's page otherwise.
     */
    @Test fun theStatusMenuHasNoDeadRow() {
        assertFalse(Extras.on(ctx, Extras.STATUS_MENU))
        assertEquals(listOf("torch") + (if (caps.can(Can.SYSTEM_SETTINGS)) listOf("rotate") else emptyList()), StatusLayout.toggles(ctx))
        var a = statusMenu()
        shot("phone-status-menu")
        fun words(v: View) = views(v).filterIsInstance<TextView>().map { it.text.toString() }
        fun rowViews(act: Activity) = main { views(act.window.decorView).filter { it.hasOnClickListeners() && it.isShown && words(it).size == 2 } }
        val names = main { rowViews(a).map { words(it).first() } }
        assertTrue("$names", names.containsAll(listOf("Internet connection", "Flight mode")))
        for (name in names) {
            val row = main { rowViews(a).first { words(it).first() == name } }
            tap(middle(row))
            leftFor(a, name)
            a = statusMenu()
        }
        // Volume: sets the media volume. Brightness and Silent: Android's page, until the user allows them.
        fun bar(label: String): View = main {
            val all = views(a.window.decorView)
            all[all.indexOfFirst { it is TextView && it.text.toString() == label } + 1]
        }
        tap(middle(bar("Volume"))); settle()
        assertTrue(main { a.hasWindowFocus() })
        if (!caps.can(Can.SYSTEM_SETTINGS)) { tap(middle(bar("Brightness"))); leftFor(a, "Brightness"); a = statusMenu() }
        if (!caps.can(Can.SILENCE)) {
            val strip = bar("Profile")
            val at = main { IntArray(2).also { strip.getLocationOnScreen(it) } }
            tap(at[0] + 12f to at[1] + strip.height / 2f)
            leftFor(a, "Silent")
        }
    }

    // ------------------------------------------------------------ gestures

    @Test fun onlyTheActionsThatRunAreOfferedAndNoneCrashes() {
        val allowed = listOfNotNull(GestureDeck.Action.SILENT.takeIf { caps.can(Can.SILENCE) }, GestureDeck.Action.ROTATION.takeIf { caps.can(Can.SYSTEM_SETTINGS) })
        assertEquals((listOf(GestureDeck.Action.TORCH, GestureDeck.Action.MEDIA) + allowed).toSet(), Offered.homeActions(caps).toSet())
        // Each offered one, then every action there is (a restored setup may hold any): none may crash.
        main { GestureActions.run(ctx, Offered.homeActions(caps), false) }
        SystemClock.sleep(1500)
        main { GestureActions.run(ctx, Offered.homeActions(caps), false) }   // the torch off again, the music as it was
        main { GestureActions.run(ctx, GestureDeck.Action.entries - Offered.homeActions(caps).toSet(), false) }
        main { GestureActions.run(ctx, GestureDeck.Action.entries - Offered.homeActions(caps).toSet(), true) }
        SystemClock.sleep(1500)
        // A stored action that cannot run reads as nothing.
        val prefs = androidx.preference.PreferenceManager.getDefaultSharedPreferences(ctx)
        val kept = prefs.getString(HomeGestures.KEY, null)
        try {
            prefs.edit().putString(HomeGestures.KEY, "doubletap=lock,pinchin=torch,pinchout=status").commit()
            assertEquals(null, HomeGestures.get(ctx, HomeGestures.Gesture.DOUBLE_TAP))
            assertEquals(null, HomeGestures.get(ctx, HomeGestures.Gesture.PINCH_OUT))
            assertEquals(HomeTarget.Act(GestureDeck.Action.TORCH), HomeGestures.get(ctx, HomeGestures.Gesture.PINCH_IN))
        } finally { prefs.edit().apply { if (kept == null) remove(HomeGestures.KEY) else putString(HomeGestures.KEY, kept) }.commit() }
        // Single hand mode's shortcut target does nothing, and says nothing.
        main { SingleHand.toggle(ctx) }
        assertFalse(SingleHand.isOn(ctx))
    }

    // ------------------------------------------------------------ task list

    @Test fun theTaskListClosesACardAndOffersNoSystemAction() {
        assertEquals(emptyList<String>(), Offered.cardActions(caps))
        val h = start(HomeActivity.PAGE_SWITCHER)
        settle()
        if (Offered.servicePrompt(caps)) {
            assertTrue(onScreen("Enable Etesian swipe gestures"))
            choose("Enable Etesian swipe gestures for edge swipes and live previews")
            until("Android's accessibility page is in front") { !main { h.hasWindowFocus() } }
            shell("input keyevent KEYCODE_BACK"); settle()
            start(HomeActivity.PAGE_SWITCHER)
        }
        val pkg = "com.android.settings"
        main { RunningApps.touch(ctx, pkg) }
        settle()
        shot("phone-task-list")
        until("the card is listed") { main { RunningApps.entries.any { it.pkg == pkg } } }
        for (gone in listOf("Split view", "Pop-up", "Pin", "App info")) assertFalse(gone, onScreen(gone))
        // Hold a card: the close marks; one closes it.
        val list = h.field<View>("switcher")
        val card = main { views(list).first { it.isShown && it.parent is RecyclerView && it.contentDescription != null } }
        hold(middle(card))
        choose("Close")
        until("the card is gone") { main { RunningApps.entries.none { it.pkg == pkg } } }
    }

    // ------------------------------------------------------------ private space, sharing

    @Test fun thePrivateSpaceIsNotOfferedAndItsCodeScreenClosesAtOnce() {
        assertFalse(PrivateSpace.on(ctx))
        val a = inst.startActivitySync(Intent(ctx, PrivateCodeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        until("the code screen closed itself") { main { a.isFinishing || a.isDestroyed } }
        // The user the code is asked of is worked out without the hidden call.
        assertEquals(android.os.Process.myUserHandle().hashCode(), PrivateSpace.codeUser(ctx, android.os.Process.myUserHandle()))
        start(HomeActivity.PAGE_APPS)
        settle()
        assertFalse(onScreen("Private"))
    }

    @Test fun theShareSheetStaysAndroidsEvenWithOursSwitchedOn() {
        val alias = ComponentName(ctx.packageName, ShareActivity.ALIAS)
        val send = Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "x"), null)
        try {
            pm.setComponentEnabledSetting(alias, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            SystemClock.sleep(500)
            val who = pm.resolveActivity(send, PackageManager.MATCH_DEFAULT_ONLY)
            assertTrue("the chooser is ${who?.activityInfo?.packageName}", who != null && who.activityInfo.packageName != ctx.packageName)
        } finally {
            ShareActivity.sync(ctx)
        }
        assertEquals(PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(alias))
    }

    // ------------------------------------------------------------ widgets and other components

    @Test fun theWidgetsThatCannotWorkAreNotOffered() {
        start(HomeActivity.PAGE_APPS)   // the launcher starts: what it cannot back is switched off
        val off = Offered.components(caps).filterValues { !it }.keys
        assertTrue(off.containsAll(listOf("BelleWifiSwitchWidget", "BelleTogglesWidget", "SingleHandActivity", "EmergencyCardActivity",
            "standby.StandbyDream").map { "${ctx.packageName}.$it" }))
        off.forEach { assertEquals(it, PackageManager.COMPONENT_ENABLED_STATE_DISABLED, pm.getComponentEnabledSetting(ComponentName(ctx.packageName, it))) }
        Offered.components(caps).filterValues { it }.keys.forEach {
            assertTrue(it, pm.getComponentEnabledSetting(ComponentName(ctx.packageName, it)) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED)
        }
        var offered = emptyList<String>()
        until("the widget list follows") {
            offered = AppWidgetManager.getInstance(ctx).getInstalledProvidersForPackage(ctx.packageName, null).map { it.provider.className }
            offered.none { it in off }
        }
        // The ones that work anywhere, or once the user allows them, stay.
        for (kept in listOf("BelleSwitch1Widget", "BelleDataUsageWidget", "BelleFlipClockWidget", "BelleNotesWidget", "BelleMusicWidget"))
            assertTrue(kept, "${ctx.packageName}.$kept" in offered)
        // The Switch widget offers only what it may switch here: VPN, and Silent once Do Not Disturb access is allowed.
        val config = inst.startActivitySync(Intent(ctx, BelleSwitchConfigActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 987654))
        page = config
        settle()
        shot("phone-switch-widget")
        val labels = main { views(config.window.decorView).filterIsInstance<TextView>().filter { it.hasOnClickListeners() }.map { it.text.toString() } }
        assertEquals(listOfNotNull("Silent".takeIf { caps.can(Can.SILENCE) }, "VPN"), labels)
        // Its broadcast for a switch it may not flip, and for the widgets no longer offered: nothing, and no crash.
        for (what in listOf("wifi", "bluetooth", "data", "silent", "flight", "5g", "volte"))
            main { BelleSwitch1Widget().onReceive(ctx, Intent(BelleClassic.ACTION_TOGGLE).putExtra(BelleClassic.EXTRA_WHAT, what)) }
        main { BelleClassic.flip(ctx, "bluetooth"); BelleClassic.flip(ctx, "silent"); BelleClassic.flip(ctx, "wifi") }
    }
}
