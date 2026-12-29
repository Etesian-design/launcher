package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Person
import android.graphics.Bitmap
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Pictures in notifications, with real ones: two in a message side by side, one big one; none with the switch off. */
@RunWith(AndroidJUnit4::class)
class EventsPicturesDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    // Android lends the listener a content address only from a provider that may share: two of Android's own pictures instead.
    private val sent = listOf(android.R.drawable.star_big_on, android.R.drawable.star_big_off).map { android.net.Uri.parse("android.resource://android/$it") }

    @After fun leave() {
        nm.cancelAll(); prefs.edit().clear().commit()
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun picture(color: Int) = Bitmap.createBitmap(300, 400, Bitmap.Config.ARGB_8888).apply { eraseColor(color) }

    private fun shown(): List<View> = main {
        views(home!!.field<EventsPage>("events")).filterIsInstance<PictureStrip>().filter { it.isShown }
            .flatMap { s -> (0 until s.childCount).map(s::getChildAt) }.filter { it.isShown }
    }

    @Test fun picturesStandSideBySideUnderTheText() {
        shell("cmd notification allow_listener ${ctx.packageName}/${EventsService::class.java.name}")
        shell("pm grant ${ctx.packageName} android.permission.POST_NOTIFICATIONS")
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").commit()
        until("the listener is connected", 15000) { EventsStore.service != null }
        nm.createNotificationChannel(NotificationChannel("pictures_shown", "Pictures", NotificationManager.IMPORTANCE_DEFAULT))
        val anna = Person.Builder().setName("Anna").build()
        val style = Notification.MessagingStyle(Person.Builder().setName("Me").build())
            .addMessage(Notification.MessagingStyle.Message("My photos from the gallery", 1, anna))
        sent.forEachIndexed { i, u -> style.addMessage(Notification.MessagingStyle.Message("Photo", 2L + i, anna).setData("image/png", u)) }
        nm.notify(1, Notification.Builder(ctx, "pictures_shown").setSmallIcon(android.R.drawable.stat_notify_chat).setStyle(style).build())
        until("it is in Events") { EventsStore.items.any { it.pictures.size == 2 } }

        start(HomeActivity.PAGE_EVENTS); settle()
        assertEquals("off until chosen", 0, shown().size)

        prefs.edit().putBoolean(Prefs.EVENTS_NOTE_PICTURES, true).commit()
        until("both pictures are shown") { shown().size == 2 }
        settle(); shot("events-pictures-two")
        val (a, b) = shown()
        assertEquals("side by side", main { a.top }, main { b.top })
        assertEquals("square", main { a.width }, main { a.height })
        assertEquals("as wide", main { a.width }, main { b.width })

        nm.cancel(1)
        nm.notify(2, Notification.Builder(ctx, "pictures_shown").setSmallIcon(android.R.drawable.stat_notify_chat).setContentTitle("Screenshot saved")
            .setStyle(Notification.BigPictureStyle().bigPicture(picture(0xFF35B34A.toInt()))).build())
        until("the one picture is shown") { shown().size == 1 && EventsStore.items.any { it.title == "Screenshot saved" } }
        settle(); shot("events-pictures-one")
        val one = shown().single()
        assertEquals("16:9", main { one.width * 9 / 16 }, main { one.height })

        prefs.edit().putBoolean(Prefs.EVENTS_NOTE_PICTURES, false).commit()
        until("none with the switch off") { shown().isEmpty() }
    }

    @Test fun openApplicationsWithoutTheirNames() {
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "home#0,events,apps,tasks;|close;|;|;|").commit()
        start(HomeActivity.PAGE_SWITCHER)
        fun names() = main { val p = home!!.field<SwitcherPage>("switcher"); val list = p.field<androidx.recyclerview.widget.RecyclerView>("list")
            (0 until list.childCount).flatMap { views(list.getChildAt(it)) }.count { it is android.widget.TextView && it.isShown && it.text.isNotEmpty() } }
        main { listOf("com.android.settings", "com.bompotis.etesian.feeds").forEach { RunningApps.touch(ctx, it) } }
        until("cards with names") { names() > 0 }
        settle(); shot("tasks-names")
        prefs.edit().putBoolean(Prefs.TASK_NAMES, false).commit()
        main { home!!.field<SwitcherPage>("switcher").onShown() }
        until("cards without names") { names() == 0 }
        settle(); shot("tasks-bare")
    }
}
