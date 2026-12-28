package com.bompotis.etesian.launcher

import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.SystemClock
import android.view.View
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Shortcuts on long press, with real holds: off, a hold is edit mode as it always was; on, a hold on an application
 * opens its menu (its shortcuts while the launcher is the default home app, else the menu without them), each row
 * does what it says, a hold on empty space or on a folder is still edit mode, and the finger that opened a menu
 * drags the icon in edit mode when it moves on. In the Applications view, its folders and a Home view.
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.AppMenuDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class AppMenuDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val appsPrefs = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val panes = ctx.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE)
    private val settings = "com.android.settings/com.android.settings.Settings"
    private val clock = "com.google.android.deskclock/com.android.deskclock.DeskClock"
    private val calendar = "com.google.android.calendar/com.android.calendar.AllInOneActivity"
    private val launcher = "${ctx.packageName}/${HomeActivity::class.java.name}"
    private var homeBefore: String? = null
    private val fixed = listOf("Edit", "Its name and icon", "Add to Home view", "App info", "Edit home screen", "Move, remove, folders")

    @After fun leave() {
        // nothing of this test stays set for the tests after it
        prefs.edit().clear().commit(); appsPrefs.edit().clear().commit(); panes.edit().clear().commit()
        homeBefore?.let { shell("cmd package set-home-activity $it") }
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun appsPage(): AppsPage = main { home!!.field<AppsPage>("apps") }
    private fun pane(): HomePanePage = main { home!!.field<Map<Int, HomePanePage>>("homes").getValue(0) }
    private fun cell(root: View, name: String): View = main { views(root).first { it.contentDescription?.toString() == name && it.isShown } }
    private fun editing(p: Any) = main { p.field<Boolean>("editMode") }
    private fun order() = main { appsPage().field<List<GridEntry>>("items").map { it.label } }
    private fun resumed() = shell("dumpsys activity activities").lines().firstOrNull { "ResumedActivity" in it }.orEmpty()

    /** The home screen in front again, on [page], from wherever the last step went. */
    private fun front(page: Int) {
        shell("am start -n $launcher --ei ${HomeActivity.EXTRA_PAGE} $page")
        until("home has the focus") { home!!.hasWindowFocus() }
        until("the view asked for is shown") { paneId() == page }
        settle()
    }

    /** What the sheet in front says, top to bottom: its title, then each row's title and line. */
    private fun sheet(): List<String> {
        until("the menu is open") { nodes(inst.uiAutomation.rootInActiveWindow).any { it.contentDescription?.toString() == "Application menu" } }
        return nodes(inst.uiAutomation.rootInActiveWindow).mapNotNull { it.text?.toString() }.filter { it.isNotEmpty() }
    }
    private fun noSheet() = !home!!.hasWindowFocus().not() && nodes(inst.uiAutomation.rootInActiveWindow).none { it.contentDescription?.toString() == "Application menu" }
    private fun closeSheet() { shell("input keyevent KEYCODE_BACK"); until("the menu is closed") { home!!.hasWindowFocus() }; settle() }

    /** Etesian settings → Applications → Shortcuts on long press, switched as a user does. */
    private fun switchOn() {
        val s = inst.startActivitySync(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(SettingsActivity.EXTRA_SECTION, "apps")) as SettingsActivity
        until("the page has the focus") { s.hasWindowFocus() }
        settle()
        main {
            val f = s.supportFragmentManager.findFragmentById(R.id.settings_container) as PreferenceFragmentCompat
            f.listView.scrollToPosition((f.listView.adapter as androidx.preference.PreferenceGroup.PreferencePositionCallback).getPreferenceAdapterPosition(Prefs.APP_MENUS))
        }
        settle()
        shot("menu-00-setting")
        choose("Shortcuts on long press"); settle()
        assertTrue("the switch is on", prefs.getBoolean(Prefs.APP_MENUS, false))
        inst.runOnMainSync { s.finish() }
        until("home is back") { home!!.hasWindowFocus() }
        settle()
    }

    @Test fun aHoldOpensTheMenuAndEachRowDoesWhatItSays() {
        homeBefore = shell("cmd package resolve-activity --brief -c android.intent.category.HOME -a android.intent.action.MAIN").trim().lines().last().trim()
        // Six across: however many applications the phone has, there is empty space under them.
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").putString(Prefs.GRID_COLUMNS, "6").commit()
        appsPrefs.edit().clear().putString("order", "$settings\n$calendar\nfolder:f1")
            .putString("folders", """{"f1":{"name":"Tools","apps":["$clock"]}}""").commit()
        panes.edit().clear().putString(HomePane.key(0), """{"items":[
            {"id":"1","type":"app","col":0,"row":0,"app":"$settings"},
            {"id":"2","type":"folder","col":1,"row":0,"name":"Both","apps":["$calendar","$clock"]}]}""").commit()
        start(HomeActivity.PAGE_APPS); settle()
        val apps = appsPage()
        assertEquals(listOf("Settings", "Calendar", "Tools"), order().take(3))

        // off, as a fresh phone is: a hold on an application is edit mode, and nothing else
        assertFalse(Prefs.appMenus(ctx))
        hold(middle(cell(apps, "Settings")))
        assertTrue("a hold is edit mode", editing(apps))
        assertTrue("and no menu", home!!.hasWindowFocus())
        main { apps.exitModes() }; settle()

        switchOn()

        // on, but not the default home app: Android gives no shortcuts, and the menu is there without them
        if (launcher.substringBefore('/') !in homeBefore!!) {
            assertFalse(ctx.getSystemService(LauncherApps::class.java).hasShortcutHostPermission())
            hold(middle(cell(apps, "Settings")))
            assertEquals(listOf("Settings") + fixed, sheet())
            assertFalse("not edit mode", editing(apps))
            shot("menu-01-no-shortcuts")
            closeSheet()
        }

        // the default home app: the application's shortcuts lead
        shell("cmd package set-home-activity $launcher")
        until("the launcher may read shortcuts") { ctx.getSystemService(LauncherApps::class.java).hasShortcutHostPermission() }
        hold(middle(cell(apps, "Settings")))
        val rows = sheet()
        assertEquals("Settings", rows.first())
        assertEquals(fixed, rows.takeLast(fixed.size))
        assertTrue("Settings' own shortcuts: $rows", "Battery" in rows && rows.size > fixed.size + 1)
        assertFalse(editing(apps))
        shot("menu-02-shortcuts")

        // a shortcut opens that part of the application
        choose("Battery")
        until("Android's settings are in front") { "com.android.settings" in resumed() }
        shot("menu-03-shortcut-opened")
        front(HomeActivity.PAGE_APPS)

        // Edit: the application's page
        hold(middle(cell(apps, "Settings"))); sheet(); choose("Edit")
        until("the application's page is in front") { AppEditActivity::class.java.simpleName in resumed() }
        shot("menu-04-edit")
        front(HomeActivity.PAGE_APPS)

        // App info: Android's page for it
        hold(middle(cell(apps, "Settings"))); sheet(); choose("App info")
        until("Android's page for it is in front") { "com.android.settings" in resumed() }
        shot("menu-05-app-info")
        front(HomeActivity.PAGE_APPS)

        // Edit home screen: edit mode, as the hold was
        hold(middle(cell(apps, "Settings"))); sheet(); choose("Edit home screen"); settle()
        assertTrue(editing(apps))
        shot("menu-06-edit-home-screen")
        main { apps.exitModes() }; settle()

        // a hold on empty space: edit mode at once, no menu
        hold(main { apps.width / 2f to apps.height - 300f })
        assertTrue("empty space is still edit mode", editing(apps))
        assertTrue(noSheet())
        main { apps.exitModes() }; settle()

        // a hold on a folder: edit mode too
        hold(middle(cell(apps, "Tools")))
        assertTrue("a folder is still edit mode", editing(apps))
        assertTrue(noSheet())
        main { apps.exitModes() }; settle()

        // the finger that opened the menu moves on: the menu goes and edit mode starts, as a hold and a move always
        // did here (in this view the hold that starts edit mode does not carry the icon yet; the next one does)
        val from = middle(cell(apps, "Settings")); val to = middle(cell(apps, "Calendar"))
        press(from); SystemClock.sleep(800)
        sheet()
        assertFalse(editing(apps))
        move(to.first + 30f to to.second, steps = 30); SystemClock.sleep(300)
        assertTrue("moving on is edit mode", editing(apps))
        lift(); settle()
        assertTrue("the menu went", noSheet())
        shot("menu-07-moved-on")
        // in edit mode a hold carries the icon, as before: past its neighbour
        assertEquals(listOf("Settings", "Calendar", "Tools"), order().take(3))
        press(middle(cell(apps, "Settings"))); SystemClock.sleep(800)
        assertTrue("no menu in edit mode", noSheet())
        move(middle(cell(apps, "Calendar")).let { it.first + 30f to it.second }, steps = 30); SystemClock.sleep(300); lift(); settle()
        assertEquals("the icon was carried past its neighbour", listOf("Calendar", "Settings", "Tools"), order().take(3))
        assertEquals("$calendar\n$settings", appsPrefs.getString("order", "")!!.lines().take(2).joinToString("\n"))
        main { apps.exitModes() }; settle()

        // in an open folder: the application's menu, not out of the folder
        tap(middle(cell(apps, "Tools"))); settle()
        hold(middle(cell(apps, "Clock")))
        assertEquals("Clock", sheet().first())
        shot("menu-08-in-folder")
        closeSheet()
        assertFalse(editing(apps))
        assertEquals("still in its folder", listOf(clock), Folders.load(ctx).getValue("f1").second)
        main { apps.exitModes() }; settle()

        // a Home view: the same menu; Edit home screen is its edit mode
        front(HomeActivity.PAGE_HOME_BASE)
        val p = pane()
        val grid = main { p.field<View>("grid") }
        hold(middle(cell(grid, "Settings")))
        val onHome = sheet()
        assertTrue("$onHome", onHome.first() == "Settings" && "Battery" in onHome && onHome.takeLast(fixed.size - 1) == fixed - "Add to Home view")
        assertFalse(editing(p))
        shot("menu-09-home-view")
        // the finger lifted on the icon with the menu open: the application was not started
        closeSheet()
        assertTrue(ctx.packageName in resumed())
        hold(middle(cell(grid, "Settings"))); sheet(); choose("Edit home screen"); settle()
        assertTrue(editing(p))
        main { p.exitModes() }; settle()
        // a hold on empty space, and on a folder: edit mode
        hold(main { p.width / 2f to p.height / 2f })
        assertTrue("empty space is still edit mode", editing(p)); assertTrue(noSheet())
        main { p.exitModes() }; settle()
        hold(middle(cell(grid, "Both")))
        assertTrue("a folder is still edit mode", editing(p)); assertTrue(noSheet())
        main { p.exitModes() }; settle()
        // moving on from the menu carries the icon to another cell
        fun place() = HomePane.parse(panes.getString(HomePane.key(0), null)).item("1")!!.let { it.col to it.row }
        assertEquals(0 to 0, place())
        val at = middle(cell(grid, "Settings"))
        val cellH = main { (grid as WidgetFrame.Grid).cellH }; val cellW = main { (grid as WidgetFrame.Grid).cellW }
        press(at); SystemClock.sleep(800); sheet()
        move(at.first + 2 * cellW to at.second + 2 * cellH, steps = 30); SystemClock.sleep(300)
        assertTrue(editing(p))
        lift(); settle()
        assertTrue(noSheet())
        assertEquals(2 to 2, place())
        shot("menu-10-home-dragged")
        main { p.exitModes() }; settle()
        // and in the view's open folder
        tap(middle(cell(grid, "Both"))); settle()
        val panel = main { p.field<FolderPanel>("panel").root }
        hold(middle(cell(panel, "Clock")))
        assertEquals("Clock", sheet().first())
        closeSheet()
        assertEquals("still in its folder", listOf(calendar, clock), HomePane.parse(panes.getString(HomePane.key(0), null)).item("2")!!.apps)
    }
}
