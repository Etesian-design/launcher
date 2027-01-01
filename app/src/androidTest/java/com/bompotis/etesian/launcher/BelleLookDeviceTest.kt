package com.bompotis.etesian.launcher

import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The Belle classic widgets, bound in a host of the test's own and laid out at their default sizes (n × 90 − 12 dp), pictured
 * to files/shots/belle-*.png for a look beside the screenshots of real Belle phones; and what can be checked by itself.
 */
@RunWith(AndroidJUnit4::class)
class BelleLookDeviceTest : DeviceKit() {
    private lateinit var host: AppWidgetHost
    private val enabled = mutableListOf<Pair<ComponentName, Int>>()
    private var sheet: FrameLayout? = null
    private val awm get() = AppWidgetManager.getInstance(ctx)

    @Before fun setUp() {
        shell("appwidget grantbind --package ${ctx.packageName} --user 0")
        host = AppWidgetHost(ctx, 4711)
        start(HomeActivity.PAGE_APPS)
        main { host.startListening() }
    }

    @After fun tearDown() {
        main { sheet?.let { (it.parent as ViewGroup).removeView(it) }; host.stopListening(); host.deleteHost() }
        enabled.forEach { (p, was) -> ctx.packageManager.setComponentEnabledSetting(p, was, PackageManager.DONT_KILL_APP) }
        shell("appwidget revokebind --package ${ctx.packageName} --user 0")
    }

    private class W(val cls: String, val cols: Int, val rows: Int, val x: Int, val y: Int, val kind: String? = null)

    private fun lay(vararg ws: W): Map<String, View> = main {
        val d = ctx.resources.displayMetrics.density
        val root = FrameLayout(home!!).apply { setBackgroundColor(Color.rgb(70, 88, 98)) }
        sheet = root
        // a switch this install does not offer is off in the package: on for the picture only, before any view is made, as
        // Android sets its own padding on every widget again when one is turned on
        for (p in ws.map { ComponentName(ctx, "${ctx.packageName}.${it.cls}") }.toSet()) {
            val was = ctx.packageManager.getComponentEnabledSetting(p)
            if (awm.installedProviders.any { it.provider == p }) continue
            ctx.packageManager.setComponentEnabledSetting(p, PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP)
            enabled += p to was
            until("$p is offered") { awm.installedProviders.any { it.provider == p } }
        }
        home!!.addContentView(root, FrameLayout.LayoutParams(-1, -1))
        ws.associate { w ->
            val p = ComponentName(ctx, "${ctx.packageName}.${w.cls}")
            val id = host.allocateAppWidgetId()
            val wd = w.cols * 90 - 12; val hd = w.rows * 90 - 12
            val o = Bundle().apply {
                for (k in listOf(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, AppWidgetManager.OPTION_APPWIDGET_MAX_WIDTH)) putInt(k, wd)
                for (k in listOf(AppWidgetManager.OPTION_APPWIDGET_MIN_HEIGHT, AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT)) putInt(k, hd)
            }
            w.kind?.let { BelleClassic2.prefs(ctx).edit().putString("sw$id", it).commit() }
            until("${w.cls} is bound") { awm.bindAppWidgetIdIfAllowed(id, p, o) }
            val v = host.createView(ctx, id, awm.getAppWidgetInfo(id)).apply { setPadding(0, 0, 0, 0) }
            root.addView(v, FrameLayout.LayoutParams((wd * d).toInt(), (hd * d).toInt()).apply {
                leftMargin = (w.x * d).toInt(); topMargin = ((w.y + 30) * d).toInt()
            })
            awm.updateAppWidgetOptions(id, o)
            (w.cls + (w.kind ?: "")) to (v as View)
        }
    }

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.isShown) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }
        else -> emptyList()
    }

    @Test fun clocks() {
        val m = lay(W("BelleSquareClockWidget", 2, 2, 10, 0), W("BelleWordClockWidget", 2, 2, 195, 0), W("BelleFlipClockWidget", 4, 2, 10, 170),
            W("BelleLcdClockWidget", 4, 2, 10, 335), W("BelleBigClockWidget", 4, 3, 10, 490))
        until("the clocks are filled") { main { texts(m.getValue("BelleBigClockWidget")).size == 2 } }
        shot("belle-clocks")
        // the flip and digital clocks keep the original's shape
        for ((cls, ratio) in listOf("BelleFlipClockWidget" to 303f / 126f, "BelleLcdClockWidget" to 308f / 122f)) {
            val f = main { m.getValue(cls).findViewById<View>(R.id.bc_face) }
            assertEquals(cls, ratio, f.width.toFloat() / f.height, 0.05f)
        }
    }

    @Test fun gearAndMusic() {
        val m = lay(W("BelleGearClockWidget", 4, 3, 10, 0), W("BelleMusicClassicWidget", 4, 2, 10, 270), W("BelleNotesWidget", 4, 2, 10, 450),
            W("BelleTodayWidget", 4, 1, 10, 630), W("BelleDataUsageWidget", 1, 1, 10, 715))
        until("the data meter is filled") { main { texts(m.getValue("BelleDataUsageWidget")).any { it.endsWith("USED") } } }
        shot("belle-gear-music-notes")
    }

    @Test fun lists() {
        val m = lay(W("BelleAgendaWidget", 4, 3, 10, 0), W("BelleRssWidget", 4, 3, 10, 270), W("BelleWeatherClassicWidget", 4, 2, 10, 540))
        until("the agenda ends with its button") { main { texts(m.getValue("BelleAgendaWidget")).contains("Create new event") } }
        shot("belle-lists")
    }

    @Test fun switches() {
        val m = lay(W("BelleSwitch1Widget", 1, 1, 10, 0, "bluetooth"), W("BelleSwitch1Widget", 1, 1, 100, 0, "silent"), W("BelleSwitch1Widget", 1, 1, 190, 0, "wifi"),
            W("BelleSwitch1Widget", 1, 1, 280, 0, "vpn"), W("BelleWifiSwitchWidget", 2, 1, 10, 100), W("BelleFmSwitchWidget", 2, 1, 200, 100),
            W("BelleTogglesWidget", 4, 1, 10, 200), W("BelleWifiSwitchWidget", 1, 1, 10, 300))
        settle()
        main { (0 until sheet!!.childCount).forEach { sheet!!.getChildAt(it).setPadding(0, 0, 0, 0) } }
        shot("belle-switches")
        // the row's labels are not cut off under its caps
        val row = m.getValue("BelleTogglesWidget")
        for (id in listOf(R.id.bc_t0_label, R.id.bc_t3_label)) main {
            val l = row.findViewById<View>(id); val r = android.graphics.Rect()
            assertTrue("a label is seen", l.getGlobalVisibleRect(r)); assertEquals("and whole", l.height, r.height())
        }
    }

    /** With sample contents, as belle-ref6, ref7 and ref8 show them; and small sizes. */
    @Test fun filled() {
        lay(W("BelleMusicClassicWidget", 3, 2, 10, 560), W("BelleFlipClockWidget", 2, 1, 290, 560), W("BelleLcdClockWidget", 2, 1, 290, 650))
        main {
            val root = sheet!!; val d = ctx.resources.displayMetrics.density; val inf = android.view.LayoutInflater.from(home!!)
            fun put(layout: Int, y: Int, h: Int, fill: (View) -> Unit) {
                val v = inf.inflate(layout, root, false); fill(v)
                root.addView(v, FrameLayout.LayoutParams((348 * d).toInt(), (h * d).toInt()).apply { leftMargin = (10 * d).toInt(); topMargin = ((y + 30) * d).toInt() })
            }
            fun View.text(id: Int, t: String) { findViewById<TextView>(id).text = t }
            fun View.pic(id: Int, code: Int, dp: Float) = findViewById<android.widget.ImageView>(id).setImageBitmap(BelleWeatherClassicWidget.icon(ctx, code, true, dp))
            put(R.layout.bc_weather, 0, 168) { v ->
                v.text(R.id.bc_temp, "18°"); v.text(R.id.bc_hilo, "21°/12°"); v.text(R.id.bc_place, "Tampere")
                v.text(R.id.bc_d1_hilo, "19°/11°"); v.text(R.id.bc_d1_day, "SAT"); v.text(R.id.bc_d2_hilo, "17°/9°"); v.text(R.id.bc_d2_day, "SUN")
                v.pic(R.id.bc_icon, 2, 90f); v.pic(R.id.bc_d1_icon, 0, 44f); v.pic(R.id.bc_d2_icon, 61, 44f)
            }
            put(R.layout.bc_agenda_item, 180, 62) { v -> v.text(R.id.bc_title, "Meeting with Anna"); v.text(R.id.bc_sub, "10:00 - 11:00") }
            put(R.layout.bc_contact, 360, 165) { v -> v.text(R.id.bc_name, "Anna Virtanen"); v.findViewById<android.widget.ImageView>(R.id.bc_photo).setImageResource(R.drawable.bc_art_empty) }
            put(R.layout.bc_rss_item, 250, 90) { v -> v.text(R.id.bc_title, "A longer headline that needs more than one line to be read, as Belle's feeds have") }
        }
        shot("belle-filled")
    }
}
