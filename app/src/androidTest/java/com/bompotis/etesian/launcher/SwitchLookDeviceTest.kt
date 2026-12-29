package com.bompotis.etesian.launcher

import android.content.Intent
import android.view.View
import android.view.ViewGroup
import androidx.appcompat.widget.SwitchCompat
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.bompotis.etesian.controls.EtesianControls
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** Settings, Applications: a switch that scrolls into view has the N9's look at once, not when it is first used. */
@RunWith(AndroidJUnit4::class)
class SwitchLookDeviceTest : DeviceKit() {
    private fun all(v: View): Sequence<View> = sequence {
        yield(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) yieldAll(all(v.getChildAt(i)))
    }

    @Test fun switchesThatScrollIntoViewHaveTheLook() {
        val page = inst.startActivitySync(Intent(ctx, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra("section", "apps"))
        val root = page.window.decorView
        until("the page has its list") { page.hasWindowFocus() && all(root).any { it is RecyclerView && it.childCount > 0 } }
        val list = all(root).first { it is RecyclerView } as RecyclerView
        val seen = HashSet<View>()
        var more = true
        while (more) {
            main { list.scrollBy(0, list.height / 4); more = list.canScrollVertically(1) }
            Thread.sleep(80) // a few frames; nothing here asks for a layout
            main {
                seen += all(list).filter { it is SwitchCompat }
                assertEquals("switches with Android's look", emptyList<String>(), EtesianControls.stock(list))
            }
        }
        assertTrue("several switches were looked at", seen.size > 3)
        main { page.finish() }
    }
}
