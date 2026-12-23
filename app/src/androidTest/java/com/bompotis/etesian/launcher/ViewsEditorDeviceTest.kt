package com.bompotis.etesian.launcher

import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.view.View
import androidx.preference.Preference
import androidx.preference.PreferenceFragmentCompat
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The standalone app's Home screen and gestures page on a phone that is not Etesian's: the views of the deck are added,
 * taken out and put in order there, and show on the home screen; nothing of the ROM's swipes is offered, and the row
 * for the accessibility service says whether it is on.
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.ViewsEditorDeviceTest \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 */
@RunWith(AndroidJUnit4::class)
class ViewsEditorDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private var settings: SettingsActivity? = null
    private val service = ComponentName(ctx, GestureService::class.java).flattenToString()

    @After fun leave() {
        prefs.edit().clear().commit()
        shell("settings delete secure enabled_accessibility_services")
        settings?.let { s -> inst.runOnMainSync { s.finish() } }
        home?.let { h -> inst.runOnMainSync { h.finish() } }
    }

    private fun open(): SettingsActivity {
        settings?.let { s -> inst.runOnMainSync { s.finish() } }
        val s = inst.startActivitySync(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(SettingsActivity.EXTRA_SECTION, "gestures")) as SettingsActivity
        settings = s
        until("the page has the focus") { s.hasWindowFocus() }
        settle()
        return s
    }

    private fun deck() = prefs.getString(Prefs.GESTURE_DECK, null)
    private fun find(desc: String): View? = main { views(settings!!.window.decorView).firstOrNull { it.contentDescription?.toString() == desc && it.isShown } }
    private fun view(desc: String): View { until("$desc is on the page") { find(desc) != null }; return find(desc)!! }
    private fun row(key: String): Preference = main {
        (settings!!.supportFragmentManager.findFragmentById(R.id.settings_container) as PreferenceFragmentCompat).findPreference<Preference>(key)!!
    }
    /** A card tapped, and where it goes picked from its sheet. */
    private fun send(card: String, where: String) {
        val v = view(card)
        // the deck scrolls sideways once its cards are many
        main { v.requestRectangleOnScreen(android.graphics.Rect(0, 0, v.width, v.height), true) }
        settle()
        tap(middle(v)); choose(where); settle()
    }

    @Test fun viewsAreAddedOrderedAndTakenOut() {
        assertFalse("a phone that is not Etesian's", SystemTasks.available(ctx))
        prefs.edit().clear().commit()
        open()
        shot("views-01-page")

        // the views only: no hooks, no fingers, no actions or shortcuts, nothing about a swipe's distance
        for (edge in listOf("top", "left", "right", "bottom")) assertNull("no $edge hook", find("hook:$edge"))
        for (words in listOf("1 finger", "Actions", "Shortcuts", "Swipe distance to leave an app", "Swipes on the home screen"))
            assertFalse("\"$words\" is the ROM's", onScreen(words))
        val deckView = view("deck")
        assertEquals(listOf("card:events", "card:apps", "card:tasks"), main { views(deckView).mapNotNull { it.contentDescription?.toString() }.filter { it.startsWith("card:") } })

        // a Home view and a second Widgets view, each from its card in the tray
        tap(middle(view("card:home")))
        until("the sheet is open") { onScreen("Take out") }
        assertTrue(onScreen("Home screen"))
        assertFalse("no swipe to send a card to", onScreen("Swipe from top"))
        shot("views-02-move-to")
        choose("Home screen"); settle()
        assertEquals("events,apps,tasks,home#0;|close;|;|;|", deck())
        send("card:widgets", "Home screen")
        send("card:widgets", "Home screen")
        assertEquals("events,apps,tasks,home#0,widgets#0,widgets#1;|close;|;|;|", deck())
        shot("views-03-added")

        // held and carried to the front: the order changes
        val events = middle(view("card:events"))
        press(middle(view("card:home#0"))); SystemClock.sleep(800)
        move(events.first - 60f to events.second, steps = 40); SystemClock.sleep(500)
        // still held: the others have moved aside, and the gap is where it will land (the first place)
        val step = main { view("card:apps").left - view("card:events").left }.toFloat()
        for (other in listOf("card:events", "card:apps", "card:tasks"))
            assertEquals("$other has moved one place along", step, main { view(other).translationX }, 1f)
        assertEquals("its own place is the gap", -3 * step, main { view("card:home#0").translationX }, 1f)
        assertEquals("those after its old place stay", 0f, main { view("card:widgets#0").translationX }, 1f)
        assertEquals("nothing is stored until it is dropped", "events,apps,tasks,home#0,widgets#0,widgets#1;|close;|;|;|", deck())
        shot("views-04a-gap-while-held")
        // carried on to between Applications and the task list: the gap follows the finger
        move(events.first + 2 * step - 60f to events.second, steps = 30); SystemClock.sleep(500)
        assertEquals(0f, main { view("card:events").translationX }, 1f)
        assertEquals(0f, main { view("card:apps").translationX }, 1f)
        assertEquals(step, main { view("card:tasks").translationX }, 1f)
        assertEquals(-step, main { view("card:home#0").translationX }, 1f)
        shot("views-04b-gap-follows")
        move(events.first - 60f to events.second, steps = 30); SystemClock.sleep(200); lift(); settle()
        for (card in listOf("card:home#0", "card:events", "card:apps", "card:tasks")) assertEquals("$card rests in its place", 0f, main { view(card).translationX }, 0.5f)
        assertEquals("home#0,events,apps,tasks,widgets#0,widgets#1;|close;|;|;|", deck())
        shot("views-04-reordered")

        // taken out; Undo brings it back
        send("card:widgets#0", "Take out")
        assertEquals("home#0,events,apps,tasks,widgets#1;|close;|;|;|", deck())
        choose("Undo"); settle()
        assertEquals("home#0,events,apps,tasks,widgets#0,widgets#1;|close;|;|;|", deck())
        // Applications can't leave: the deck waits, and what is saved stays the last good one
        send("card:apps", "Take out")
        assertTrue(onScreen("Place Applications on the home screen."))
        assertEquals("home#0,events,apps,tasks,widgets#0,widgets#1;|close;|;|;|", deck())
        shot("views-05-applications-needed")
        choose("Undo"); settle()
        assertFalse(onScreen("Place Applications"))

        // and the home screen has them, in that order
        inst.runOnMainSync { settings!!.finish() }; settings = null
        start(HomeActivity.PAGE_HOME_BASE)
        assertEquals(listOf(HomeActivity.PAGE_HOME_BASE, HomeActivity.PAGE_EVENTS, HomeActivity.PAGE_APPS, HomeActivity.PAGE_SWITCHER,
            HomeActivity.PAGE_WIDGETS, HomeActivity.pageOf(GestureDeck.Card(GestureDeck.Type.WIDGETS, 1))), pageIds())
        shot("views-06-home-view")
        start(HomeActivity.pageOf(GestureDeck.Card(GestureDeck.Type.WIDGETS, 1)))
        shot("views-07-second-widgets-view")
    }

    @Test fun theServiceRowSaysWhetherTheSwipesWork() {
        prefs.edit().clear().commit()
        shell("settings delete secure enabled_accessibility_services")
        open()
        assertEquals("Swipes over applications", row(SettingsActivity.SWIPES_SERVICE_ROW).title.toString())
        assertEquals(DeckEditor.serviceSummary(false), row(SettingsActivity.SWIPES_SERVICE_ROW).summary.toString())
        shell("settings put secure enabled_accessibility_services $service")
        until("the service is on") { GestureService.isEnabled(ctx) }
        open()
        assertEquals(DeckEditor.serviceSummary(true), row(SettingsActivity.SWIPES_SERVICE_ROW).summary.toString())
        shell("settings delete secure enabled_accessibility_services")
        open()
        // the row opens Android's accessibility page
        main { views(settings!!.window.decorView).filterIsInstance<androidx.recyclerview.widget.RecyclerView>().first().scrollToPosition(2) }
        settle()
        assertTrue(onScreen("Swipes over applications"))
        shot("views-08-service-row")
        choose("Swipes over applications")
        until("Android's settings are in front") { "com.android.settings" in shell("dumpsys activity activities").lines().first { "ResumedActivity" in it || "mResumedActivity" in it } }
        shell("input keyevent KEYCODE_BACK")
    }
}
