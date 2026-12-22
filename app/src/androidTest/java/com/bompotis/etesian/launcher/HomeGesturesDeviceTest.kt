package com.bompotis.etesian.launcher

import android.content.Intent
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The home screen's own gestures on a phone ([HomeGestures], [HomeSwipes]): real touches, one and two fingers, put in
 * through the system as a finger's would be, against the home screen itself. What each test sets is put back after.
 *
 *     ./gradlew :app:connectedDebugAndroidTest -Pandroid.testInstrumentationRunnerArguments.class=com.bompotis.etesian.launcher.HomeGesturesDeviceTest
 */
@RunWith(AndroidJUnit4::class)
class HomeGesturesDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val keys = listOf(HomeGestures.KEY, HomeSwipes.KEY, Prefs.GESTURE_DECK, Prefs.GRID_COLUMNS, Prefs.SEARCH_ENABLED, Prefs.SEARCH_KEYBOARD)
    private lateinit var before: Map<String, Any?>
    private var home: HomeActivity? = null

    @Before fun keep() {
        before = keys.associateWith { prefs.all[it] }
        prefs.edit().apply { keys.forEach { remove(it) } }.putBoolean(Prefs.SEARCH_KEYBOARD, false).commit()
    }

    @After fun putBack() {
        home?.let { h -> inst.runOnMainSync { h.finish() } }
        prefs.edit().apply {
            for ((k, v) in before) when (v) {
                null -> remove(k); is String -> putString(k, v); is Boolean -> putBoolean(k, v)
                else -> error("unexpected $k")
            }
        }.commit()
    }

    // ------------------------------------------------------------ the home screen

    private fun set(vararg kv: Pair<String, Any>) = prefs.edit().apply {
        for ((k, v) in kv) if (v is Boolean) putBoolean(k, v) else putString(k, v as String)
    }.commit()

    /** Home, on [page], as the settings are now; started once in a test, then asked for the page (which leaves any mode). */
    private fun start(page: Int = HomeActivity.PAGE_APPS): HomeActivity {
        val intent = Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.EXTRA_PAGE, page)
        val h = home?.also { ctx.startActivity(intent) } ?: inst.startActivitySync(intent) as HomeActivity
        home = h
        until("home has the focus") { h.hasWindowFocus() }
        until("the view asked for is shown") { pane() == NAMES.getValue(page) }
        // nothing of the start left to do: a touch's times are a finger's, not the start's
        inst.waitForIdleSync()
        return h
    }

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T {
        var c: Class<*>? = javaClass
        while (c != null) {
            runCatching { c!!.getDeclaredField(name) }.getOrNull()?.let { it.isAccessible = true; return it.get(this) as T }
            c = c.superclass
        }
        error("no field $name")
    }

    private fun <T> main(block: () -> T): T { var r: T? = null; inst.runOnMainSync { r = block() }; @Suppress("UNCHECKED_CAST") return r as T }
    private fun pane(): String? = main { home!!.field<View>("pager").contentDescription?.toString()?.removePrefix("pane:") }
    private fun apps(): AppsPage = home!!.field("apps")
    private fun searching() = main { apps().field<Boolean>("searching") }
    private fun editing() = main { apps().field<Boolean>("editMode") }
    private fun scrolled() = main { apps().field<RecyclerView>("list").computeVerticalScrollOffset() }

    private fun until(what: String, ms: Long = 4000, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (ok()) return; SystemClock.sleep(30) }
        throw AssertionError("never: $what")
    }

    /** Long enough for anything a touch started to have happened: for checking that nothing did. */
    private fun settle() { inst.waitForIdleSync(); SystemClock.sleep(700); inst.waitForIdleSync() }

    // ------------------------------------------------------------ touches

    private class Finger(val id: Int, var x: Float, var y: Float)
    private val down = ArrayList<Finger>()
    private var downTime = 0L

    private fun send(action: Int, index: Int = 0) {
        val props = down.map { f -> MotionEvent.PointerProperties().apply { id = f.id; toolType = MotionEvent.TOOL_TYPE_FINGER } }.toTypedArray()
        val coords = down.map { f -> MotionEvent.PointerCoords().apply { x = f.x; y = f.y; pressure = 1f; size = 1f } }.toTypedArray()
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action or (index shl MotionEvent.ACTION_POINTER_INDEX_SHIFT),
            down.size, props, coords, 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
        assertTrue(inst.uiAutomation.injectInputEvent(e, true))
        e.recycle()
    }

    private fun press(vararg at: Pair<Float, Float>) {
        at.forEachIndexed { i, (x, y) ->
            down += Finger(i, x, y)
            if (i == 0) { downTime = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN) } else send(MotionEvent.ACTION_POINTER_DOWN, i)
            SystemClock.sleep(12)
        }
    }

    /** Every finger to its place in [to], in [steps] moves 10 ms apart. */
    private fun move(vararg to: Pair<Float, Float>, steps: Int = 24) {
        val from = down.map { it.x to it.y }
        for (k in 1..steps) {
            down.forEachIndexed { i, f -> f.x = from[i].first + (to[i].first - from[i].first) * k / steps; f.y = from[i].second + (to[i].second - from[i].second) * k / steps }
            send(MotionEvent.ACTION_MOVE)
            SystemClock.sleep(10)
        }
    }

    private fun lift() {
        while (down.size > 1) { send(MotionEvent.ACTION_POINTER_UP, down.size - 1); down.removeAt(down.size - 1); SystemClock.sleep(12) }
        send(MotionEvent.ACTION_UP); down.clear()
    }

    private fun tap(x: Float, y: Float) { press(x to y); SystemClock.sleep(40); lift() }
    private fun doubleTap(x: Float, y: Float) { tap(x, y); SystemClock.sleep(110); tap(x, y) }
    private fun drag(x0: Float, y0: Float, x1: Float, y1: Float) { press(x0 to y0); move(x1 to y1); SystemClock.sleep(60); lift() }
    private fun twoFingers(a0: Pair<Float, Float>, b0: Pair<Float, Float>, a1: Pair<Float, Float>, b1: Pair<Float, Float>) {
        press(a0, b0); move(a1, b1); SystemClock.sleep(40); lift()
    }

    private val w get() = ctx.resources.displayMetrics.widthPixels.toFloat()
    private val h get() = ctx.resources.displayMetrics.heightPixels.toFloat()
    /** Under the last row of the grid's icons (a fresh phone's two dozen applications leave the bottom empty). */
    private val emptyY get() = h * 0.87f
    private fun pinchIn(y: Float = emptyY) = twoFingers(w * 0.2f to y, w * 0.8f to y, w * 0.42f to y, w * 0.58f to y)
    private fun pinchOut(y: Float = emptyY) = twoFingers(w * 0.42f to y, w * 0.58f to y, w * 0.2f to y, w * 0.8f to y)
    private fun twoFingerSwipeUp() = twoFingers(w * 0.35f to h * 0.7f, w * 0.6f to h * 0.7f, w * 0.35f to h * 0.45f, w * 0.6f to h * 0.45f)

    // ------------------------------------------------------------ the tests

    /** Nothing set: no gesture does anything, and no touch is held back. */
    @Test fun withNothingSetNothingHappens() {
        start()
        doubleTap(w / 2, emptyY); settle()
        pinchIn(); settle()
        pinchOut(); settle()
        twoFingerSwipeUp(); settle()
        assertEquals("apps", pane()); assertFalse(searching()); assertFalse(editing())
    }

    @Test fun aDoubleTapOnEmptySpaceRunsWhatIsSet() {
        set(HomeGestures.KEY to "doubletap=search")
        start()
        tap(w / 2, emptyY); settle()
        assertFalse("a single tap is not one", searching())
        doubleTap(w / 2, emptyY)
        until("the search opens") { searching() }
        assertEquals("apps", pane())
    }

    @Test fun aPinchInAndAPinchOutEachRunTheirOwn() {
        set(HomeGestures.KEY to "pinchin=view:tasks,pinchout=view:events")
        start()
        pinchIn()
        until("pinch in opens the task list") { pane() == "switcher" }
        start()
        pinchOut(h * 0.4f)   // over the icons: a pinch needs no empty space
        until("pinch out opens Events") { pane() == "events" }
    }

    /** With one pinch set, the other is nothing; and with a pinch set a swipe with two fingers is still the view's own. */
    @Test fun aPinchNotSetAndASwipeWithAPinchSetAreNothing() {
        set(HomeGestures.KEY to "pinchin=view:tasks")
        start()
        pinchOut(); settle()
        twoFingerSwipeUp(); settle()
        assertEquals("apps", pane()); assertFalse(searching()); assertFalse(editing())
    }

    /** A swipe with two fingers and a pinch, both set on the same view: each is read as itself. */
    @Test fun aSwipeWithTwoFingersAndAPinchAreToldApart() {
        set(HomeGestures.KEY to "pinchin=view:tasks,pinchout=search", HomeSwipes.KEY to "apps.2.up=view:events,apps.2.down=settings")
        start()
        twoFingerSwipeUp()
        until("the swipe opens Events") { pane() == "events" }
        start()
        pinchIn()
        until("the pinch opens the task list") { pane() == "switcher" }
        start()
        pinchOut()
        until("the pinch out opens the search") { searching() }
        assertEquals("apps", pane())
    }

    /** The task list's pinch is its own, whatever is set; its empty space takes the double tap. */
    @Test fun theTaskListKeepsItsPinchAndTakesTheDoubleTap() {
        set(HomeGestures.KEY to "pinchin=view:events,pinchout=view:events,doubletap=view:apps")
        start(HomeActivity.PAGE_SWITCHER)
        pinchIn(); settle()
        pinchOut(); settle()
        assertEquals("switcher", pane())
        doubleTap(w / 2, emptyY)
        until("the double tap opens Applications") { pane() == "apps" }
    }

    @Test fun aWidgetsViewTakesTheDoubleTapAndThePinches() {
        set(Prefs.GESTURE_DECK to "events,apps,tasks,widgets#0;|close;;;", HomeGestures.KEY to "doubletap=view:tasks,pinchin=view:apps,pinchout=view:events")
        start(HomeActivity.PAGE_WIDGETS)
        doubleTap(w / 2, h * 0.75f)
        until("the double tap opens the task list") { pane() == "switcher" }
        start(HomeActivity.PAGE_WIDGETS)
        pinchIn()
        until("pinch in opens Applications") { pane() == "apps" }
        start(HomeActivity.PAGE_WIDGETS)
        pinchOut()
        until("pinch out opens Events") { pane() == "events" }
    }

    /** The settings, and an application by its launcher entry (here the settings' own, which this test can see open). */
    @Test fun theSettingsAndAnApplicationOpen() {
        val settings = SettingsActivity::class.java.name
        set(HomeGestures.KEY to "pinchout=settings,doubletap=app:${ctx.packageName}/$settings")
        for (gesture in listOf<() -> Unit>({ pinchOut() }, { doubleTap(w / 2, emptyY) })) {
            start()
            val seen = inst.addMonitor(settings, null, false)
            gesture()
            val opened = seen.waitForActivityWithTimeout(5000)
            inst.removeMonitor(seen)
            assertTrue("Etesian settings open", opened != null)
            inst.runOnMainSync { opened.finish() }
            until("home is back") { home!!.hasWindowFocus() }
            settle()
        }
    }

    /** With every gesture set, one finger does what it always did. */
    @Test fun withEverythingSetOneFingerIsAsBefore() {
        set(HomeGestures.KEY to "doubletap=view:tasks,pinchin=view:tasks,pinchout=view:tasks", HomeSwipes.KEY to "apps.2.up=view:tasks",
            Prefs.GRID_COLUMNS to "3", Prefs.SEARCH_ENABLED to true)
        start()
        assertTrue("three columns of a fresh phone's applications scroll", main { apps().field<RecyclerView>("list").canScrollVertically(1) })
        // pull down to search
        press(w / 2 to h * 0.3f); move(w / 2 to h * 0.85f, steps = 40); SystemClock.sleep(80); lift()
        until("pulling down opens the search") { searching() }
        // scrolling
        start()
        until("the search is left") { !searching() }
        drag(w / 2, h * 0.7f, w / 2, h * 0.4f)
        until("the grid scrolls") { scrolled() > 0 }
        settle()
        assertEquals("apps", pane()); assertFalse(searching()); assertFalse(editing())
        // a hold: edit mode
        start()
        press(w * 0.5f to h * 0.06f); SystemClock.sleep(900); lift()
        until("a hold is edit mode") { editing() }
        // the views' own swipe
        start()
        drag(w * 0.8f, h * 0.5f, w * 0.2f, h * 0.5f)
        until("a swipe goes to the next view") { pane() == "switcher" }
        // a tap on an icon opens its application
        val h0 = start()
        val at = IntArray(2)
        main { apps().field<RecyclerView>("list").getChildAt(0).let { c -> c.getLocationOnScreen(at); at[0] += c.width / 2; at[1] += c.height / 2 } }
        tap(at[0].toFloat(), at[1].toFloat())
        until("a tap opens the application") { !h0.hasWindowFocus() }
        assertEquals("apps", pane())
    }

    private companion object {
        val NAMES = mapOf(HomeActivity.PAGE_APPS to "apps", HomeActivity.PAGE_SWITCHER to "switcher", HomeActivity.PAGE_WIDGETS to "widgets",
            HomeActivity.PAGE_EVENTS to "events")
    }
}
