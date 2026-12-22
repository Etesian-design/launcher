package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Pictures of the home screen with every option at its default, to set beside the same pictures from another build:
 * an option that is off must change nothing (run it on both builds, pull files/shots/look-*.png, compare below the
 * status bar). A fresh launcher, then one with a folder and a Home view, with notifications waiting. It uses nothing
 * newer than the Home views, so the same test runs against an older build of the launcher.
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.DefaultLookDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class DefaultLookDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val appsPrefs = ctx.getSharedPreferences("apps", Context.MODE_PRIVATE)
    private val panes = ctx.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val own = "${ctx.packageName}/${SettingsActivity::class.java.name}"
    private val clock = "com.google.android.deskclock/com.android.deskclock.DeskClock"

    @After fun leave() {
        nm.cancelAll()
        prefs.edit().clear().commit(); appsPrefs.edit().clear().commit(); panes.edit().clear().commit()
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun page(field: String): View = main { home!!.field<View>(field) }
    private fun cell(root: View, name: String): View {
        until("$name is shown") { main { views(root).any { it.contentDescription?.toString() == name && it.isShown } } }
        return main { views(root).first { it.contentDescription?.toString() == name && it.isShown } }
    }
    private fun restart(page: Int) {
        home?.let { h -> inst.runOnMainSync { h.finish() } }
        home = null
        settle()
        start(page); settle()
    }

    @Test fun pictures() {
        shell("cmd notification allow_listener ${ctx.packageName}/${EventsService::class.java.name}")
        nm.cancelAll()
        nm.createNotificationChannel(NotificationChannel("look", "Look tests", NotificationManager.IMPORTANCE_MIN))
        for (id in 1..2) nm.notify(id, Notification.Builder(ctx, "look").setSmallIcon(android.R.drawable.stat_notify_chat)
            .setContentTitle("Message $id").setContentText("Text of message $id").build())
        until("the listener has them", 15000) { main { EventsStore.items.count { it.pkg == ctx.packageName } } == 2 }

        // a fresh launcher
        prefs.edit().clear().commit(); appsPrefs.edit().clear().commit(); panes.edit().clear().commit()
        restart(HomeActivity.PAGE_APPS)
        cell(page("apps"), "Etesian settings")
        shot("look-01-applications")
        hold(main { page("apps").width / 2f to page("apps").height - 300f })
        shot("look-02-applications-edit")
        main { (page("apps") as HomePage).exitModes() }; settle()
        start(HomeActivity.PAGE_SWITCHER); settle()
        shot("look-03-task-list")

        // a folder with the application that has notifications, and a Home view with it and such a folder
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").commit()
        appsPrefs.edit().clear().putString("order", "$own\nfolder:f1")
            .putString("folders", """{"f1":{"name":"Tools","apps":["$own","$clock"]}}""").commit()
        panes.edit().clear().putString(HomePane.key(0), """{"items":[
            {"id":"1","type":"app","col":0,"row":0,"app":"$own"},
            {"id":"2","type":"folder","col":1,"row":0,"name":"Both","apps":["$own","$clock"]},
            {"id":"3","type":"app","col":2,"row":0,"app":"$clock"}]}""").commit()
        restart(HomeActivity.PAGE_APPS)
        shot("look-04-folder")
        tap(middle(cell(page("apps"), "Tools"))); settle()
        cell(page("apps"), "Clock")
        shot("look-05-folder-open")
        main { (page("apps") as HomePage).exitModes() }; settle()
        start(HomeActivity.PAGE_HOME_BASE); settle()
        val pane = main { home!!.field<Map<Int, View>>("homes").getValue(0) }
        cell(pane, "Both")
        shot("look-06-home-view")
        tap(middle(cell(pane, "Both"))); settle()
        shot("look-07-home-view-folder-open")
        main { (pane as HomePage).exitModes() }; settle()
        hold(main { pane.width / 2f to pane.height / 2f })
        shot("look-08-home-view-edit")
    }
}
