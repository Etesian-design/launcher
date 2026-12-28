package com.bompotis.etesian.launcher

import android.content.Context
import android.os.SystemClock
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Applications in edit mode, with real touches: a folder stays where it is while an icon comes to it and takes it in
 * after half a second, with the finger still down; an icon dragged on to the row of pinned applications is pinned
 * where it was dropped, and a tap on one offers the same.
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.AppsDragDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class AppsDragDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val appsPrefs = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val settings = "com.android.settings/com.android.settings.Settings"
    private val clock = "com.google.android.deskclock/com.android.deskclock.DeskClock"
    private val chrome = "com.android.chrome/com.google.android.apps.chrome.Main"
    private val maps = "com.google.android.apps.maps/com.google.android.maps.MapsActivity"
    private val photos = "com.google.android.apps.photos/com.google.android.apps.photos.home.HomeActivity"
    private val start = listOf("Settings", "Chrome", "Tools", "Maps", "Photos", "More")
    private lateinit var apps: AppsPage

    @Before fun arrange() = open(AppsRow.TOP)

    private fun open(row: String) {
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").putString(Prefs.APPS_ROW, row).commit()
        appsPrefs.edit().clear().putString("order", "$settings\n$chrome\nfolder:f1\n$maps\n$photos\nfolder:f2")
            .putString("folders", """{"f1":{"name":"Tools","apps":["$clock"]},"f2":{"name":"More","apps":[]}}""").commit()
        start(HomeActivity.PAGE_APPS); settle()
        apps = main { home!!.field<AppsPage>("apps") }
        until("the grid is there") { order() == start }
    }

    @After fun leave() {
        // A failure in the middle of a drag must not leave the finger down for the next test.
        runCatching { lift() }
        prefs.edit().clear().commit(); appsPrefs.edit().clear().commit()
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun grid(): View = main { apps.field<View>("list") }
    private fun row(): View = main { apps.field<View>("row") }
    private fun cell(root: View, name: String): View = main { views(root).first { it.contentDescription?.toString() == name && it.isShown } }
    private fun at(name: String) = middle(cell(grid(), name))
    private fun editing() = main { apps.field<Boolean>("editMode") }
    private fun order() = main { apps.field<List<GridEntry>>("items").map { it.label }.take(6) }
    private fun folder(id: String) = Folders.load(ctx).getValue(id).second
    private fun edit() { hold(at("Tools")); assertTrue(editing()) }
    private fun carry(name: String) { press(at(name)); SystemClock.sleep(700) }

    @Test fun heldOverAFolderItGoesInAndTheFolderNeverMoves() {
        edit()
        val tools = at("Tools")
        carry("Settings")
        // Past Chrome, which makes way, to the folder, which does not.
        move(tools, steps = 40)
        assertEquals("the folder is where it was", 2, order().indexOf("Tools"))
        assertEquals("not in at once", listOf(clock), folder("f1"))
        until("half a second later it is in, the finger still down", 1500) { folder("f1") == listOf(clock, settings) }
        shot("drag-01-in-the-folder")
        // The rest of the touch does nothing: no scroll, no other icon carried away.
        val now = order()
        move(tools.first to tools.second + 500f, steps = 20); lift(); settle()
        assertEquals(now, order())
        assertFalse("Settings" in order())
        assertTrue("still editing", editing())
    }

    @Test fun anIconCarriedPastFoldersLeavesThemInPlace() {
        edit()
        val tools = at("Tools"); val more = at("More"); val to = at("Photos")
        carry("Settings")
        // Straight down past the end of its row: Chrome and Maps step back around the folder between them.
        move(to.first to to.second + 30f, steps = 30); SystemClock.sleep(250)
        lift(); settle()
        assertEquals("Tools has kept its place", tools, at("Tools"))
        assertEquals("More has kept its place", more, at("More"))
        assertEquals(listOf("Chrome", "Maps", "Tools", "Photos", "Settings", "More"), order())
        assertEquals("saved", listOf(chrome, maps, "folder:f1", photos, settings, "folder:f2"), appsPrefs.getString("order", "")!!.lines().take(6))
    }

    @Test fun droppedOnTheRowAtTheTopItIsPinned() = pins()

    @Test fun droppedOnTheRowAtTheBottomItIsPinned() { open(AppsRow.BOTTOM); pins() }

    private fun pins() {
        edit()
        carry("Maps"); move(middle(row()), steps = 40); SystemClock.sleep(200)
        shot("drag-02-over-the-row")
        lift(); settle()
        assertEquals(listOf(maps), AppsRow.pinned(ctx))
        assertEquals("and still where it was in the grid", start, order())
        // The next one is dropped before it.
        val first = middle(cell(row(), "Maps"))
        carry("Chrome"); move(first, steps = 40); SystemClock.sleep(200); lift(); settle()
        assertEquals(listOf(chrome, maps), AppsRow.pinned(ctx))
        assertEquals(start, order())
        shot("drag-03-pinned")
        // Brought near the row and back: nothing is pinned.
        val home = at("Settings")
        carry("Settings"); move(middle(row()), steps = 30); move(home, steps = 30); lift(); settle()
        assertEquals(listOf(chrome, maps), AppsRow.pinned(ctx))
        assertTrue(main { views(grid()).filter { it.tag == "icon" }.all { it.visibility == View.VISIBLE } })
    }

    @Test fun aTapInEditModeOffersToPin() {
        edit()
        tap(at("Photos")); settle()
        shot("drag-04-menu")
        choose("Pin"); settle()
        assertEquals(listOf(photos), AppsRow.pinned(ctx))
        tap(middle(cell(row(), "Photos"))); settle()
        choose("Unpin"); settle()
        assertTrue(AppsRow.pinned(ctx).isEmpty())
        assertTrue("still editing", editing())
        // Full: nothing is pinned, and nothing is lost.
        val four = listOf(settings, chrome, maps, clock)
        AppsRow.setPinned(ctx, four)
        main { apps.reloadSettings() }; settle()
        tap(at("Photos")); settle(); choose("Pin"); settle()
        assertEquals(four, AppsRow.pinned(ctx))
        carry("Photos"); move(middle(row()), steps = 40); SystemClock.sleep(200); lift(); settle()
        assertEquals(four, AppsRow.pinned(ctx)); assertEquals(start, order())
    }

    @Test fun outsideEditModeATapStillOpens() {
        AppsRow.setPinned(ctx, listOf(settings)); main { apps.reloadSettings() }; settle()
        assertFalse(editing())
        shot("drag-05-row")
        tap(middle(cell(row(), "Settings")))
        until("Settings is in front") { "com.android.settings" in shell("dumpsys activity activities").lines().first { "ResumedActivity" in it } }
    }
}
