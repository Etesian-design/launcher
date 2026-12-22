package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.TextView
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Notification badges on application icons, with real notifications through the launcher's own listener: off until
 * chosen in Etesian settings, then a dot or the number on the icon in Applications, on its folder and in it, and on a
 * Home view; what is ongoing or a group's summary is not counted; they follow the notifications as they come and go.
 * The notifications are the launcher's own (its icon in the grid is Etesian settings).
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.BadgesDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class BadgesDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val appsPrefs = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val panes = ctx.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val own = ComponentName(ctx, SettingsActivity::class.java).flattenToString()
    private val ownName = "Etesian settings"
    private val clock = "com.google.android.deskclock/com.android.deskclock.DeskClock"
    private val channel = "badge_tests"

    @After fun leave() {
        nm.cancelAll()
        // nothing of this test stays set for the tests after it
        prefs.edit().clear().commit(); appsPrefs.edit().clear().commit(); panes.edit().clear().commit()
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun post(id: Int, ongoing: Boolean = false, group: String? = null, summary: Boolean = false) {
        nm.createNotificationChannel(NotificationChannel(channel, "Badge tests", NotificationManager.IMPORTANCE_LOW))
        nm.notify(id, Notification.Builder(ctx, channel).setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Message $id").setContentText("Text of message $id").setOngoing(ongoing)
            .apply { if (group != null) setGroup(group).setGroupSummary(summary) }.build())
    }

    private fun counted() = main { EventsStore.counts[ctx.packageName] ?: 0 }

    /** The badge on the cell named [name] under [root]: null for none, "" for a dot, else its number. */
    private fun note(root: View, name: String): String? = main {
        val cell = views(root).first { it.contentDescription?.toString() == name && it.isShown }
        (views(cell).firstOrNull { it.tag == "note" && it.visibility == View.VISIBLE } as? TextView)?.text?.toString()
    }
    private fun cell(root: View, name: String): View = main { views(root).first { it.contentDescription?.toString() == name && it.isShown } }
    private fun anyNote(root: View) = main { views(root).any { it.tag == "note" && it.isShown } }

    private fun appsPage(): AppsPage = main { home!!.field<AppsPage>("apps") }
    private fun pane(): HomePanePage = main { home!!.field<Map<Int, HomePanePage>>("homes").getValue(0) }

    /** Etesian settings → Applications → Notification badges, picked as a user does; back on the home screen after. */
    private fun pick(choice: String) {
        val s = inst.startActivitySync(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(SettingsActivity.EXTRA_SECTION, "apps")) as SettingsActivity
        until("the page has the focus") { s.hasWindowFocus() }
        settle()
        main {
            val f = s.supportFragmentManager.findFragmentById(R.id.settings_container) as PreferenceFragmentCompat
            val at = (f.listView.adapter as androidx.preference.PreferenceGroup.PreferencePositionCallback).getPreferenceAdapterPosition(Prefs.NOTE_BADGES)
            f.listView.scrollToPosition(at)
        }
        settle()
        choose("Notification badges")
        until("the choices are shown") { onScreen("Number") && onScreen("Dot") }
        if (choice == "Number") shot("badges-00-setting")
        choose(choice); settle()
        inst.runOnMainSync { s.finish() }
        until("home is back") { home!!.hasWindowFocus() }
        settle()
    }

    private fun restart(page: Int) {
        home?.let { h -> inst.runOnMainSync { h.finish() } }
        home = null
        settle()
        start(page)
        settle()
    }

    @Test fun badgesFollowTheNotifications() {
        shell("cmd notification allow_listener ${ctx.packageName}/${EventsService::class.java.name}")
        nm.cancelAll()
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").commit()
        appsPrefs.edit().clear().putString("order", "$own\nfolder:f1")
            .putString("folders", """{"f1":{"name":"Tools","apps":["$clock"]}}""").commit()
        panes.edit().clear().putString(HomePane.key(0), """{"items":[
            {"id":"1","type":"app","col":0,"row":0,"app":"$own"},
            {"id":"2","type":"folder","col":1,"row":0,"name":"Both","apps":["$own","$clock"]},
            {"id":"3","type":"app","col":2,"row":0,"app":"$clock"}]}""").commit()
        until("the listener is connected", 15000) { EventsStore.service != null }
        post(1); post(2)
        until("the two are counted") { counted() == 2 }

        // off, as a fresh phone is: nothing on any icon
        start(HomeActivity.PAGE_APPS); settle()
        assertEquals(Badges.OFF, Prefs.noteBadges(ctx))
        assertTrue("the grid is shown", main { views(appsPage()).any { it.contentDescription?.toString() == ownName } })
        assertTrue("no badge with the option off", !anyNote(appsPage()))
        shot("badges-01-off")

        // Number: the application's two; the folder without it has none
        pick("Number")
        assertEquals(Badges.NUMBER, prefs.getString(Prefs.NOTE_BADGES, null))
        assertEquals("2", note(appsPage(), ownName))
        assertNull(note(appsPage(), "Tools"))
        shot("badges-02-number")

        // an ongoing one and a group's summary are not counted; the group's message is
        post(3, ongoing = true)
        post(4, group = "g", summary = true)
        post(5, group = "g")
        until("the message is counted") { counted() == 3 }
        until("the badge says three") { note(appsPage(), ownName) == "3" }
        shot("badges-03-three")
        // one read: one less, at once
        nm.cancel(2)
        until("the badge says two") { note(appsPage(), ownName) == "2" }

        // Dot: no number
        pick("Dot")
        assertEquals("", note(appsPage(), ownName))
        shot("badges-04-dot")

        // edit mode: the corner is the ✕'s; back out of it the badge returns
        val gap = main { appsPage().width / 2f to appsPage().height - 300f }
        hold(gap)
        assertTrue("a hold on empty space is edit mode", main { appsPage().field<Boolean>("editMode") })
        assertTrue(!anyNote(appsPage()))
        main { appsPage().exitModes() }; settle()
        assertEquals("", note(appsPage(), ownName))

        // in a folder: the folder shows it, and the application inside it when open
        appsPrefs.edit().putString("order", "folder:f1").putString("folders", """{"f1":{"name":"Tools","apps":["$own","$clock"]}}""").commit()
        prefs.edit().putString(Prefs.NOTE_BADGES, Badges.NUMBER).commit()
        restart(HomeActivity.PAGE_APPS)
        until("the folder has the badge") { note(appsPage(), "Tools") == "2" }
        tap(middle(cell(appsPage(), "Tools"))); settle()
        assertEquals("2", note(appsPage(), ownName))
        assertNull(note(appsPage(), "Clock"))
        shot("badges-05-folder-open")
        post(6)
        until("the folder and the application in it count the new one") { note(appsPage(), "Tools") == "3" && note(appsPage(), ownName) == "3" }
        nm.cancel(6)
        until("and lose it again") { note(appsPage(), "Tools") == "2" && note(appsPage(), ownName) == "2" }
        main { appsPage().exitModes() }; settle()

        // a Home view: the application, the folder with it; the application without notifications has none
        start(HomeActivity.PAGE_HOME_BASE); settle()
        val grid = main { pane().field<View>("grid") }
        assertEquals("2", note(grid, ownName))
        assertEquals("2", note(grid, "Both"))
        assertNull(note(grid, "Clock"))
        shot("badges-06-home-view")
        tap(middle(cell(grid, "Both"))); settle()
        val panel = main { pane().field<FolderPanel>("panel").root }
        assertEquals("2", note(panel, ownName))
        shot("badges-07-home-folder-open")
        main { pane().exitModes() }; settle()

        // all read: every badge goes, at once
        nm.cancelAll()
        until("no badge is left on the Home view") { !anyNote(pane()) }
        shot("badges-08-cleared")
        start(HomeActivity.PAGE_APPS); settle()
        until("nor in Applications") { !anyNote(appsPage()) }

        // Off again: nothing, whatever arrives
        post(7)
        until("it is counted") { counted() == 1 }
        until("Number shows it") { note(appsPage(), "Tools") == "1" }
        pick("Off")
        assertTrue(!anyNote(appsPage()))
    }
}
