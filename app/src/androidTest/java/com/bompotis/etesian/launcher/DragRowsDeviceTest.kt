package com.bompotis.etesian.launcher

import android.content.Intent
import android.view.View
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Order and layout: the sections of Events are put in order by dragging them; a tap still opens a section's options. */
@RunWith(AndroidJUnit4::class)
class DragRowsDeviceTest : DeviceKit() {
    private var page: SettingsActivity? = null
    private val prefs = ctx.getSharedPreferences("events_sections", 0)
    private val before = prefs.all.toMap()

    @After fun putBack() {
        letGo()
        page?.let { a -> inst.runOnMainSync { a.finish() } }
        prefs.edit().apply { clear(); for ((k, v) in before) when (v) { is String -> putString(k, v); is Boolean -> putBoolean(k, v); is Int -> putInt(k, v) } }.commit()
    }

    private fun open(): DragRows {
        val a = inst.startActivitySync(Intent(ctx, SettingsActivity::class.java).putExtra("section", "sections")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as SettingsActivity
        page = a; settle()
        return main { views(a.window.decorView).filterIsInstance<DragRows>().first() }
    }
    private fun rows(): DragRows = main { views(page!!.window.decorView).filterIsInstance<DragRows>().first() }
    private fun titles(): List<String> = main { rows().let { r -> (0 until r.childCount).map { r.getChildAt(it).findViewById<android.widget.TextView>(android.R.id.title).text.toString() } } }
    private fun row(i: Int): View = main { rows().getChildAt(i) }
    private fun handle(i: Int): View = main { (row(i).findViewById<android.view.ViewGroup>(android.R.id.widget_frame)).getChildAt(0) }

    @Test fun byTheHandleAtOnce() {
        open(); shot("drag_rest")
        val was = titles()
        assertTrue("$was", was.size > 2)
        val (x, y) = middle(handle(0)); val h = main { row(0).height }
        press(x to y); move(x to y + h * 1.8f); shot("drag_held")
        assertTrue("it follows the finger", main { row(0).translationY } > h)
        assertEquals("nothing is set before it is let go", was, titles())
        lift(); settle(); shot("drag_done")
        assertEquals(listOf(was[1], was[2], was[0]) + was.drop(3), titles())
        // still so when the page is opened again
        inst.runOnMainSync { page!!.finish() }; settle(); open()
        assertEquals(listOf(was[1], was[2], was[0]) + was.drop(3), titles())
    }

    @Test fun anywhereAfterAHoldAndAPlainSwipeScrolls() {
        open()
        val was = titles()
        val m = middle(row(1)); val x = m.first / 2; val h = main { row(1).height }
        press(x to m.second); move(x to m.second - h * 1.5f); lift(); settle()
        assertEquals("a swipe moves nothing", was, titles())
        val at = middle(row(1)).second
        press(x to at); android.os.SystemClock.sleep(800); move(x to at - h * 1.2f); lift(); settle()
        assertEquals(listOf(was[1], was[0]) + was.drop(2), titles())
    }

    @Test fun aTapOpensItsOptions() {
        open()
        val m = middle(row(0)); tap(m.first / 2 to m.second); settle(); shot("drag_tap")
        assertTrue(onScreen("Move down"))
    }
}
