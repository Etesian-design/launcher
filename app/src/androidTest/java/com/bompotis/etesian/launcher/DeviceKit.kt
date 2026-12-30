package com.bompotis.etesian.launcher

import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertTrue
import java.io.File

/**
 * What the device tests share: the home screen started on a view, real touches through UiAutomation, the screen read
 * by its words, pictures to the launcher's files/shots.
 */
open class DeviceKit {
    protected val inst = InstrumentationRegistry.getInstrumentation()
    protected val ctx = inst.targetContext
    protected var home: HomeActivity? = null

    protected fun start(page: Int): HomeActivity {
        val intent = Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.EXTRA_PAGE, page)
        val h = home?.also { ctx.startActivity(intent) } ?: inst.startActivitySync(intent) as HomeActivity
        home = h
        until("home has the focus") { h.hasWindowFocus() }
        until("the view asked for is shown") { paneId() == page }
        inst.waitForIdleSync()
        return h
    }

    @Suppress("UNCHECKED_CAST")
    protected fun <T> Any.field(name: String): T {
        var c: Class<*>? = javaClass
        while (c != null) {
            runCatching { c!!.getDeclaredField(name) }.getOrNull()?.let { it.isAccessible = true; return it.get(this) as T }
            c = c.superclass
        }
        error("no field $name")
    }

    /** On the main thread (at once when already there). */
    protected fun <T> main(block: () -> T): T {
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) return block()
        var r: T? = null; inst.runOnMainSync { r = block() }; @Suppress("UNCHECKED_CAST") return r as T
    }
    protected fun paneId(): Int = main {
        val pages = home!!.field<List<Pair<Int, HomePage>>>("pages")
        pages.getOrNull(home!!.field<HomePager>("pager").currentPage)?.first ?: -1
    }
    protected fun pageIds(): List<Int> = main { home!!.field<List<Pair<Int, HomePage>>>("pages").map { it.first } }

    protected fun until(what: String, ms: Long = 5000, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (runCatching(ok).getOrDefault(false)) return; SystemClock.sleep(30) }
        throw AssertionError("never: $what")
    }

    protected fun settle() { inst.waitForIdleSync(); SystemClock.sleep(600); inst.waitForIdleSync() }

    protected fun shot(name: String) {
        settle()
        val dir = File(ctx.filesDir, "shots").apply { mkdirs() }
        val bmp = inst.uiAutomation.takeScreenshot()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    protected fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }

    // ------------------------------------------------------------ touches

    private var fx = 0f
    private var fy = 0f
    private var downTime = 0L
    private var down = false

    private fun send(action: Int) {
        val e = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, fx, fy, 0)
        e.source = InputDevice.SOURCE_TOUCHSCREEN
        assertTrue(inst.uiAutomation.injectInputEvent(e, true))
        down = action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE
        e.recycle()
    }

    protected fun press(at: Pair<Float, Float>) { fx = at.first; fy = at.second; downTime = SystemClock.uptimeMillis(); send(MotionEvent.ACTION_DOWN) }
    protected fun move(to: Pair<Float, Float>, steps: Int = 24) {
        val x0 = fx; val y0 = fy
        for (k in 1..steps) { fx = x0 + (to.first - x0) * k / steps; fy = y0 + (to.second - y0) * k / steps; send(MotionEvent.ACTION_MOVE); SystemClock.sleep(10) }
    }
    protected fun lift() = send(MotionEvent.ACTION_UP)
    /** After a check that failed with the finger down: a finger left there makes every later touch fail, in every test. */
    protected fun letGo() { if (down) send(MotionEvent.ACTION_CANCEL) }
    protected fun tap(at: Pair<Float, Float>) { press(at); SystemClock.sleep(40); lift(); inst.waitForIdleSync() }
    /** A hold, long enough for a long press, then let go. */
    protected fun hold(at: Pair<Float, Float>, ms: Long = 800) { press(at); SystemClock.sleep(ms); lift(); settle() }

    protected fun middle(v: View): Pair<Float, Float> = main { IntArray(2).also { v.getLocationOnScreen(it) }.let { it[0] + v.width / 2f to it[1] + v.height / 2f } }

    protected fun views(root: View, out: MutableList<View> = ArrayList()): List<View> {
        out += root
        if (root is ViewGroup) for (i in 0 until root.childCount) views(root.getChildAt(i), out)
        return out
    }

    // ------------------------------------------------------------ what is on the screen, by its words

    protected fun nodes(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo> = ArrayList()): List<AccessibilityNodeInfo> {
        if (n == null) return out
        out += n
        for (i in 0 until n.childCount) nodes(n.getChild(i), out)
        return out
    }

    protected fun node(words: String): AccessibilityNodeInfo? =
        nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == words || it.contentDescription?.toString() == words }

    /** Presses the thing that says [words] (a sheet's row, a button), in whichever window is in front. */
    protected fun choose(words: String) {
        var hit: AccessibilityNodeInfo? = null
        until("\"$words\" is on the screen") { hit = node(words); hit != null }
        var n = hit
        while (n != null && !n.isClickable) n = n.parent
        assertTrue("\"$words\" can be pressed", n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        inst.waitForIdleSync(); SystemClock.sleep(250); inst.waitForIdleSync()
    }

    protected fun onScreen(words: String) = nodes(inst.uiAutomation.rootInActiveWindow).any {
        it.text?.toString()?.contains(words) == true || it.contentDescription?.toString()?.contains(words) == true
    }
}
