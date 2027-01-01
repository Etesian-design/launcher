package com.bompotis.etesian.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.view.View
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Every switch a page with a preview has changes its picture: a switch added to a page must be drawn there too. */
@RunWith(AndroidJUnit4::class)
class SettingsPreviewDeviceTest {
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private lateinit var before: Map<String, *>

    @Before fun keep() { before = HashMap(prefs.all) }

    @After fun back() {
        prefs.edit().clear().also { e ->
            before.forEach { (k, v) ->
                when (v) {
                    is Boolean -> e.putBoolean(k, v); is Int -> e.putInt(k, v); is Long -> e.putLong(k, v); is Float -> e.putFloat(k, v)
                    is String -> e.putString(k, v); is Set<*> -> e.putStringSet(k, v.filterIsInstance<String>().toSet())
                }
            }
        }.commit()
    }

    private fun draw(kind: String, name: String): Bitmap {
        lateinit var b: Bitmap
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            val v = SettingsPreview(ctx, kind)
            v.measure(View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY), View.MeasureSpec.UNSPECIFIED)
            v.layout(0, 0, v.measuredWidth, v.measuredHeight)
            b = Bitmap.createBitmap(v.width, v.height, Bitmap.Config.ARGB_8888)
            Canvas(b).apply { drawColor(Color.BLACK); v.draw(this) }
        }
        File(ctx.filesDir, "shots").apply { mkdirs() }.resolve("preview-$kind-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
        return b
    }

    private fun changes(kind: String, vararg keys: String) {
        for (k in keys) {
            prefs.edit().putBoolean(k, false).commit(); val off = draw(kind, "$k-off")
            prefs.edit().putBoolean(k, true).commit(); val on = draw(kind, "$k-on")
            assertFalse("$kind: $k changes the preview", off.sameAs(on))
        }
    }

    @Test fun events() {
        prefs.edit().clear().commit()
        changes("events", Prefs.EVENTS_NOTE_PICTURES)
        // offered only where the Feeds app is
        if (!Offered.row(Capabilities.of(ctx), "feeds_app")) return
        prefs.edit().clear().commit()
        changes("events", Prefs.EVENTS_FEED_PICTURES)
    }

    @Test fun applications() {
        prefs.edit().clear().commit()
        changes("apps", Prefs.THEMED_ICONS, Prefs.APP_MENUS, Prefs.APP_NAMES, Prefs.SEARCH_ENABLED, Prefs.SEARCH_ALWAYS, Prefs.SEARCH_KEYBOARD)
    }

    @Test fun openApplications() {
        for (where in listOf("top", "bottom")) {
            prefs.edit().clear().putString(Prefs.TASKS_SEARCH_POSITION, where).commit()
            changes("open", Prefs.TASKS_SEARCH_ENABLED, Prefs.TASKS_SEARCH_ALWAYS, Prefs.TASKS_SEARCH_KEYBOARD)
            draw("open", "search-$where")
        }
    }
}
