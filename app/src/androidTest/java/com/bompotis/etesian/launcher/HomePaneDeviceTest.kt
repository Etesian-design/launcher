package com.bompotis.etesian.launcher

import android.appwidget.AppWidgetHostView
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import androidx.preference.PreferenceManager
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Home views on a phone ([HomePanePage]): real touches against the home screen itself. The tests are steps of one
 * story and are run one at a time, in order, each in a new process (so every step also checks that what the last one
 * left is still there after the launcher starts again); between the backup and the restores the launcher's data is
 * cleared from outside:
 *
 *     adb shell am instrument -w -e class com.bompotis.etesian.launcher.HomePaneDeviceTest#step1_addMoveResizeRemove \
 *         com.bompotis.etesian.launcher.test/androidx.test.runner.AndroidJUnitRunner
 *
 * Pictures of each stage go to the launcher's files/shots. Nothing is put back: for a phone that is for testing only.
 */
@RunWith(AndroidJUnit4::class)
class HomePaneDeviceTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val panes = ctx.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE)
    private var home: HomeActivity? = null
    private val backup get() = File(ctx.filesDir, "home-pane-test.etesianbackup")

    private val DECK = "home#0,events,apps,tasks,home#1;|close;;;"
    private val PANE0 = HomeActivity.PAGE_HOME_BASE
    private val PANE1 = HomeActivity.PAGE_HOME_BASE + 1

    @After fun leave() { home?.let { h -> inst.runOnMainSync { h.finish() } } }

    // ------------------------------------------------------------ the home screen

    private fun start(page: Int): HomeActivity {
        val intent = Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(HomeActivity.EXTRA_PAGE, page)
        val h = home?.also { ctx.startActivity(intent) } ?: inst.startActivitySync(intent) as HomeActivity
        home = h
        until("home has the focus") { h.hasWindowFocus() }
        until("the view asked for is shown") { paneId() == page }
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
    private fun paneName(): String? = main { home!!.field<View>("pager").contentDescription?.toString()?.removePrefix("pane:") }
    private fun paneId(): Int = main {
        val pages = home!!.field<List<Pair<Int, HomePage>>>("pages")
        pages.getOrNull(home!!.field<HomePager>("pager").currentPage)?.first ?: -1
    }
    private fun page(variant: Int): HomePanePage = main { home!!.field<Map<Int, HomePanePage>>("homes").getValue(variant) }
    private fun shown(p: HomePanePage): List<HomePane.Item> = main { p.field<List<HomePane.Item>>("shown") }
    private fun stored(variant: Int) = HomePane.parse(panes.getString(HomePane.key(variant), null))
    private fun editing(p: HomePanePage) = main { p.field<Boolean>("editMode") }
    private fun frame(p: HomePanePage, id: String): View = main { p.field<Map<String, View>>("frames").getValue(id) }
    private fun app(p: HomePanePage, name: String) = shown(p).first { it.kind == HomePane.Kind.APP && it.app!!.contains(name) }
    private fun folder(p: HomePanePage) = shown(p).first { it.kind == HomePane.Kind.FOLDER }
    private fun widget(p: HomePanePage) = shown(p).first { it.kind == HomePane.Kind.WIDGET }
    /** The ✕ at the top right of an item, shown in edit mode. */
    private fun badge(p: HomePanePage, id: String): View {
        val f = frame(p, id)
        var hit: View? = null
        fun walk(c: View) { if (c is CloseBadge && c.visibility == View.VISIBLE) hit = c; if (c is android.view.ViewGroup) for (i in 0 until c.childCount) walk(c.getChildAt(i)) }
        main { walk(f) }
        return hit!!
    }
    /** What the view's widget shows: the widget itself, or a card in its place. */
    private fun host(p: HomePanePage): View = (frame(p, widget(p).id) as WidgetFrame).hostView
    private fun place(i: HomePane.Item) = listOf(i.col, i.row, i.cols, i.rows)

    private fun until(what: String, ms: Long = 5000, ok: () -> Boolean) {
        val end = SystemClock.uptimeMillis() + ms
        while (SystemClock.uptimeMillis() < end) { if (runCatching(ok).getOrDefault(false)) return; SystemClock.sleep(30) }
        throw AssertionError("never: $what")
    }

    private fun settle() { inst.waitForIdleSync(); SystemClock.sleep(600); inst.waitForIdleSync() }

    private fun shot(name: String) {
        settle()
        val dir = File(ctx.filesDir, "shots").apply { mkdirs() }
        val bmp = inst.uiAutomation.takeScreenshot()
        File(dir, "$name.png").outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shell(cmd: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }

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

    private fun tap(at: Pair<Float, Float>) { press(at); SystemClock.sleep(40); lift(); inst.waitForIdleSync() }
    private fun swipe(from: Pair<Float, Float>, to: Pair<Float, Float>) { press(from); move(to); SystemClock.sleep(40); lift(); inst.waitForIdleSync() }
    /** Edit mode's drag: hold until the item is picked up, carry it, let go. */
    private fun carry(from: Pair<Float, Float>, to: Pair<Float, Float>) {
        press(from); SystemClock.sleep(500); move(to, steps = 30); SystemClock.sleep(120); lift(); settle()
    }

    private val w get() = ctx.resources.displayMetrics.widthPixels.toFloat()
    private val h get() = ctx.resources.displayMetrics.heightPixels.toFloat()

    private fun middle(v: View): Pair<Float, Float> = main { IntArray(2).also { v.getLocationOnScreen(it) }.let { it[0] + v.width / 2f to it[1] + v.height / 2f } }
    /** The middle of a cell of the view's grid, on the screen. */
    private fun cell(p: HomePanePage, col: Int, row: Int): Pair<Float, Float> = main {
        val grid = p.field<View>("grid")
        val g = grid as WidgetFrame.Grid
        val at = IntArray(2).also { grid.getLocationOnScreen(it) }
        at[0] + (col + 0.5f) * g.cellW to at[1] + (row + 0.5f) * g.cellH
    }

    // ------------------------------------------------------------ what is on the screen, by its words

    private fun nodes(n: AccessibilityNodeInfo?, out: MutableList<AccessibilityNodeInfo> = ArrayList()): List<AccessibilityNodeInfo> {
        if (n == null) return out
        out += n
        for (i in 0 until n.childCount) nodes(n.getChild(i), out)
        return out
    }

    /** Presses the thing that says [words] (a sheet's row, a button), in whichever window is in front. */
    private fun choose(words: String) {
        var hit: AccessibilityNodeInfo? = null
        until("\"$words\" is on the screen") {
            hit = nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == words || it.contentDescription?.toString() == words }
            hit != null
        }
        var n = hit
        while (n != null && !n.isClickable) n = n.parent
        assertTrue("\"$words\" can be pressed", n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK))
        inst.waitForIdleSync(); SystemClock.sleep(250); inst.waitForIdleSync()
    }

    private fun onScreen(words: String) = nodes(inst.uiAutomation.rootInActiveWindow).any { it.text?.toString()?.contains(words) == true }

    /** [frame], on the main thread already. */
    private fun frame0(p: HomePanePage, id: String): View = p.field<Map<String, View>>("frames").getValue(id)

    /** A widget of the launcher's own, put on [p] as the picker does once Android has let it be added. */
    private fun addWidget(p: HomePanePage, cls: String) = main {
        val hosting = p.field<WidgetHosting>("hosting")
        val id = hosting.host.allocateAppWidgetId()
        assertTrue("Android lets the launcher add widgets (appwidget grantbind)", hosting.awm.bindAppWidgetIdIfAllowed(id, ComponentName(ctx, "${ctx.packageName}.$cls")))
        hosting.commit(id)
    }

    private fun addApps(vararg names: String) {
        choose("Applications")
        names.forEach { choose(it) }
        choose("Add ${names.size}")
        settle()
    }

    // ------------------------------------------------------------ the story

    /** Two Home views filled by hand: applications, a folder made by a drop, widgets; moved, resized, removed. */
    @Test fun step1_addMoveResizeRemove() {
        shell("appwidget grantbind --package ${ctx.packageName} --user 0")
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, DECK).commit()
        panes.edit().clear().commit()
        start(PANE0)
        val p = page(0)
        assertEquals("home#0", paneName())
        assertTrue(shown(p).isEmpty())
        shot("01-empty")

        // an empty view offers Add
        choose("Add to this view")
        shot("02-add-sheet")
        addApps("Calendar", "Camera", "Chrome", "Clock", "Contacts")
        assertEquals(listOf(0 to 0, 1 to 0, 2 to 0, 3 to 0, 0 to 1), shown(p).map { it.col to it.row })
        assertFalse(editing(p))
        shot("03-applications")

        // a hold on empty space: edit mode
        press(cell(p, 2, 3)); SystemClock.sleep(800); lift(); settle()
        assertTrue("a hold is edit mode", editing(p))
        shot("04-edit-mode")

        // an icon carried to an empty cell
        carry(cell(p, 2, 0), cell(p, 3, 3))
        assertEquals(listOf(3, 3, 1, 1), place(app(p, "chrome")))
        // dropped on another application: a folder of the two, where that one was
        carry(cell(p, 1, 0), cell(p, 0, 0))
        val f = folder(p)
        assertEquals(listOf(0, 0, 1, 1), place(f))
        assertEquals(2, f.apps.size); assertTrue(f.apps[0].contains("calendar")); assertTrue(f.apps[1].contains("amera"))
        // and a third dropped on the folder goes in
        carry(cell(p, 3, 0), cell(p, 0, 0))
        assertEquals(3, folder(p).apps.size)
        assertEquals(3, shown(p).size)

        // a tap on a free cell adds there: an empty folder, two cells by two; its sheet makes it an icon
        tap(cell(p, 1, 0)); settle()
        choose("Applications"); choose("New folder"); settle()
        val empty = shown(p).last()
        assertEquals(HomePane.Kind.FOLDER, empty.kind); assertEquals(listOf(1, 0, 2, 2), place(empty))
        assertTrue("its applications are on it", main { (frame0(p, empty.id) as WidgetFrame).hostView is HomeFolderTray })
        repeat(2) { tap(middle(frame(p, empty.id))); settle() }
        shot("05a-folder-sheet")
        choose("Show as an icon"); settle()
        assertEquals(listOf(1, 0, 1, 1), place(shown(p).first { it.id == empty.id }))
        addWidget(p, "BelleClockWidget"); settle()
        val wid = widget(p)
        assertTrue("a widget spans cells", wid.cols > 1)
        for (a in shown(p)) for (b in shown(p)) if (a !== b) assertFalse("${a.id} on ${b.id}", a.overlaps(b))
        shot("05-folder-and-widget")

        // a tap picks the widget; its bottom right handle pulled down a row makes it a row taller
        tap(middle(frame(p, wid.id))); settle()
        val fr = frame(p, wid.id)
        val corner = main { IntArray(2).also { fr.getLocationOnScreen(it) }.let { it[0] + fr.width - 30f to it[1] + fr.height - 30f } }
        val cellH = main { (p.field<View>("grid") as WidgetFrame.Grid).cellH }
        press(corner); SystemClock.sleep(100); move(corner.first to corner.second + cellH, steps = 20); SystemClock.sleep(100); lift(); settle()
        assertEquals(listOf(wid.col, wid.row, wid.cols, wid.rows + 1), place(widget(p)))
        shot("06-widget-resized")
        // pulled back up, a row shorter again
        val low = main { IntArray(2).also { fr.getLocationOnScreen(it) }.let { it[0] + fr.width - 30f to it[1] + fr.height - 30f } }
        press(low); SystemClock.sleep(100); move(low.first to low.second - cellH, steps = 20); SystemClock.sleep(100); lift(); settle()
        assertEquals(place(wid), place(widget(p)))
        // carried down a row, the widget moves whole
        carry(middle(frame(p, wid.id)), middle(frame(p, wid.id)).let { it.first to it.second + cellH })
        assertEquals(listOf(wid.col, wid.row + 1, wid.cols, wid.rows), place(widget(p)))
        // carried up over the icon at the right: the two change places, the icon to where the widget began
        carry(middle(frame(p, wid.id)), middle(frame(p, wid.id)).let { it.first to it.second - 2 * cellH })
        assertEquals(listOf(0, 3, 4, 2), place(widget(p)))
        assertEquals(listOf(0, 5, 1, 1), place(app(p, "chrome")))
        carry(cell(p, 0, 5), cell(p, 3, 2))
        assertEquals(listOf(3, 2, 1, 1), place(app(p, "chrome")))
        // the icon carried on to the widget: the widget has no room where the icon was, so both stay
        carry(cell(p, 3, 2), cell(p, 1, 3))
        assertEquals(listOf(0, 3, 4, 2), place(widget(p)))
        assertEquals(listOf(3, 2, 1, 1), place(app(p, "chrome")))
        shot("07-widget-moved")

        // the ✕: the empty folder goes; an application goes from this view only
        assertEquals("Remove Folder from this view", badge(p, empty.id).contentDescription?.toString())
        tap(middle(badge(p, empty.id))); settle()
        assertNull(shown(p).firstOrNull { it.id == empty.id })
        assertEquals(3, folder(p).apps.size)
        val contacts = app(p, "contacts")
        val badge = badge(p, contacts.id)
        tap(middle(badge)); settle()
        assertNull("off the view", shown(p).firstOrNull { it.id == contacts.id })
        assertTrue("home is still in front: nothing asked to uninstall", home!!.hasWindowFocus())
        assertNotNull("and still installed", ctx.packageManager.getLaunchIntentForPackage(contacts.app!!.substringBefore('/')))
        shot("08-removed")

        choose("Done"); settle()
        assertFalse(editing(p))
        shot("09-done")
        // a tap opens the folder; a tap beside it closes it
        tap(cell(p, 0, 0)); settle()
        assertEquals(folder(p).id, main { p.field<String?>("openFolder") })
        shot("10-folder-open")
        tap(cell(p, 1, 6)); settle()
        assertNull(main { p.field<String?>("openFolder") })
        assertEquals(shown(p).map { it.copy(raw = "") }, stored(0).items.map { it.copy(raw = "") })

        // the second Home view has its own contents
        start(PANE1)
        val q = page(1)
        assertTrue(shown(q).isEmpty())
        choose("Add to this view")
        addApps("Maps", "Photos", "Settings")
        addWidget(q, "BelleAnalogWidget"); settle()
        press(cell(q, 2, 4)); SystemClock.sleep(800); lift(); settle()
        carry(cell(q, 1, 0), cell(q, 3, 4))
        choose("Done"); settle()
        assertEquals(listOf(3, 4, 1, 1), place(app(q, "photos")))
        assertEquals(4, shown(q).size); assertEquals(3, shown(p).size)
        shot("11-second-view")
    }

    /** One finger up and down: on empty space what the settings say, on an icon its own; everything else as before. */
    @Test fun step2_swipes() {
        start(PANE0)
        val p = page(0)
        assertEquals("the first step's view is back after the launcher started again", 3, shown(p).size)
        val empty = cell(p, 2, 0)
        fun up(at: Pair<Float, Float>) = swipe(at, at.first to at.second - h * 0.2f)
        fun down(at: Pair<Float, Float>) = swipe(at, at.first to at.second + h * 0.2f)

        // nothing set: nothing happens, on empty space or on an icon
        up(empty); down(empty); up(cell(p, 3, 2)); settle()
        assertEquals(PANE0, paneId()); assertFalse(editing(p))

        prefs.edit().putString(HomePaneSwipes.KEY, "up=view:tasks,down=view:events").commit()
        up(empty)
        until("a swipe up on empty space opens the task list") { paneName() == "switcher" }
        start(PANE0)
        down(empty)
        until("a swipe down on empty space opens Events") { paneName() == "events" }
        // an icon with no swipe of its own does not take empty space's
        start(PANE0)
        up(cell(p, 3, 2)); settle()
        assertEquals(PANE0, paneId())

        // an icon's own: hold the view, tap the icon, its page has Swipe up and Swipe down
        press(empty); SystemClock.sleep(800); lift(); settle()
        assertTrue(editing(p))
        tap(cell(p, 3, 2))
        until("the application's page opens") { onScreen("Swipes on this icon") }
        shot("12-application-page")
        choose("Swipe up"); choose("Open a view"); choose("Applications")
        until("the page shows what is set") { onScreen("Open Applications") }
        shot("13-application-page-set")
        choose("Swipe down"); choose("Open Etesian settings")
        inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
        until("home is back") { home!!.hasWindowFocus() }
        settle()
        val chrome = app(p, "chrome")
        assertEquals(HomeTarget.View(GestureDeck.Card(GestureDeck.Type.APPS)), chrome.up)
        assertEquals(HomeTarget.Settings, chrome.down)
        // a folder's: its sheet
        tap(cell(p, 0, 0))
        until("the folder's sheet opens") { onScreen("Rename it") }
        shot("14-folder-sheet")
        choose("Swipe down"); choose("Open a view"); choose("Events")
        settle()
        assertEquals(HomeTarget.View(GestureDeck.Card(GestureDeck.Type.EVENTS)), folder(p).down)
        choose("Done"); settle()

        up(cell(p, 3, 2))
        until("a swipe up on the icon opens Applications") { paneName() == "apps" }
        start(PANE0)
        down(cell(p, 0, 0))
        until("a swipe down on the folder opens Events") { paneName() == "events" }
        start(PANE0)
        // its other swipe is still nothing, and a tap still opens it
        up(cell(p, 0, 0)); settle()
        assertEquals(PANE0, paneId())
        tap(cell(p, 0, 0)); settle()
        assertEquals(folder(p).id, main { p.field<String?>("openFolder") })
        tap(cell(p, 1, 6)); settle()

        // the views' own swipe, a double tap and a pinch, with every swipe set
        prefs.edit().putString(HomeGestures.KEY, "doubletap=view:apps,pinchin=view:tasks").commit()
        swipe(w * 0.8f to h * 0.5f, w * 0.2f to h * 0.5f)
        until("a swipe sideways goes to the next view") { paneName() == "events" }
        start(PANE0)
        tap(empty); SystemClock.sleep(110); tap(empty)
        until("a double tap on empty space runs its own") { paneName() == "apps" }
        start(PANE0)
        val y = h * 0.25f
        press(w * 0.2f to y, w * 0.8f to y); move(w * 0.42f to y, w * 0.58f to y); SystemClock.sleep(40); lift()
        until("a pinch runs its own") { paneName() == "switcher" }
        // a tap on an application's icon starts it
        start(PANE0)
        tap(cell(p, 3, 2))
        until("the application comes up over home") { !home!!.hasWindowFocus() }
    }

    /** After the launcher's process was stopped: both views as they were left. */
    @Test fun step3_afterRestart() {
        start(PANE0)
        val p = page(0)
        assertEquals(listOf(HomePane.Kind.FOLDER, HomePane.Kind.APP, HomePane.Kind.WIDGET), shown(p).sortedBy { it.row * 10 + it.col }.map { it.kind })
        assertEquals(3, folder(p).apps.size)
        assertEquals(listOf(3, 2, 1, 1), place(app(p, "chrome")))
        assertNotNull(app(p, "chrome").up)
        assertTrue("the widget is the widget itself", host(p) is AppWidgetHostView)
        shot("15-restarted-first")
        start(PANE1)
        assertEquals(4, shown(page(1)).size)
        shot("16-restarted-second")
        // the deck is unchanged and the other views are where they were
        assertEquals(DECK, prefs.getString(Prefs.GESTURE_DECK, null))
    }

    private fun side(): Any = Class.forName("${BackupActivity::class.java.name}\$Side").getDeclaredConstructor(Context::class.java)
        .apply { isAccessible = true }.newInstance(ctx)

    /** Saves a backup, as Etesian settings → Backup and restore does, to a file the next steps read. */
    @Test fun step4_backup() {
        backup.outputStream().use { LauncherBackup.write(side() as LauncherBackup.Source, it) }
        val s = backup.inputStream().use { LauncherBackup.inspect(it) }
        assertEquals(2, s.widgets)
        File(ctx.filesDir, "expected.txt").writeText(listOf(0, 1).joinToString("\n") { v ->
            stored(v).items.joinToString(";") { "${it.kind}:${it.col},${it.row},${it.cols},${it.rows}:${it.app}:${it.name}:${it.apps}:${it.up?.id}:${it.down?.id}" }
        })
    }

    private fun restore(): LauncherBackup.Result {
        assertNull("the launcher's data was cleared", prefs.getString(Prefs.GESTURE_DECK, null))
        val r = backup.inputStream().use { LauncherBackup.restore(it, side() as LauncherBackup.Target) }
        assertEquals(DECK, prefs.getString(Prefs.GESTURE_DECK, null))
        val now = listOf(0, 1).joinToString("\n") { v ->
            stored(v).items.joinToString(";") { "${it.kind}:${it.col},${it.row},${it.cols},${it.rows}:${it.app}:${it.name}:${it.apps}:${it.up?.id}:${it.down?.id}" }
        }
        assertEquals(File(ctx.filesDir, "expected.txt").readText(), now)
        return r
    }

    /** Data cleared, the backup restored where Android lets the launcher add widgets: everything back, widgets live. */
    @Test fun step5_restore() {
        shell("appwidget grantbind --package ${ctx.packageName} --user 0")
        val r = restore()
        assertEquals(2, r.widgetsReady); assertEquals(0, r.widgetsWaiting)
        start(PANE0)
        val p = page(0)
        assertEquals(3, shown(p).size)
        assertNull(widget(p).pending)
        assertTrue(host(p) is AppWidgetHostView)
        assertEquals("up=view:tasks,down=view:events", prefs.getString(HomePaneSwipes.KEY, null))
        shot("17-restored-first")
        start(PANE1)
        assertEquals(4, shown(page(1)).size)
        shot("18-restored-second")
    }

    /** The same where Android does not: each widget keeps its place as a card to tap. */
    @Test fun step6_restoreAsCards() {
        shell("appwidget revokebind --package ${ctx.packageName} --user 0")
        val r = restore()
        assertEquals(0, r.widgetsReady); assertEquals(2, r.widgetsWaiting)
        start(PANE0)
        val p = page(0)
        assertEquals(3, shown(p).size)
        assertNotNull(widget(p).pending)
        assertFalse(host(p) is AppWidgetHostView)
        assertTrue(onScreen("Tap to allow"))
        shot("19-restored-cards-first")
        start(PANE1)
        assertEquals(4, shown(page(1)).size)
        shot("20-restored-cards-second")
    }

    /** The Widgets view shares its frames and its adding with the Home views: it still adds, moves, resizes, removes. */
    @Test fun widgetsViewStillEdits() {
        shell("appwidget grantbind --package ${ctx.packageName} --user 0")
        prefs.edit().clear().putString(Prefs.GESTURE_DECK, "events,apps,tasks,widgets#0;|close;;;").commit()
        ctx.getSharedPreferences("widgets", Context.MODE_PRIVATE).edit().clear().commit()
        start(HomeActivity.PAGE_WIDGETS)
        val page = main { home!!.field<Map<Int, WidgetsPage>>("widgets").getValue(0) }
        fun items() = main { page.field<List<Any>>("items").map { Triple(it.field<Int>("id"), it.field<Int>("cols"), it.field<Int>("rows")) } }
        fun frame(id: Int): View = main { page.field<Map<Int, View>>("frames").getValue(id) }
        for (cls in listOf("BelleClockWidget", "BelleAnalogWidget")) main {
            val hosting = page.field<WidgetHosting>("hosting")
            val id = hosting.host.allocateAppWidgetId()
            assertTrue(hosting.awm.bindAppWidgetIdIfAllowed(id, ComponentName(ctx, "${ctx.packageName}.$cls")))
            hosting.commit(id)
        }
        settle()
        val (first, second) = items().map { it.first }
        assertTrue(frame(first) is WidgetFrame && (frame(first) as WidgetFrame).hostView is AppWidgetHostView)
        shot("30-widgets-view")
        press(middle(frame(first))); SystemClock.sleep(1100); lift(); settle()
        assertTrue("a hold is edit mode", main { page.field<Boolean>("editMode") })
        // the second carried over the first: they change places
        carry(middle(frame(second)), middle(frame(first)))
        assertEquals(listOf(second, first), items().map { it.first })
        // a handle pulled down a row
        val was = items().first { it.first == first }
        tap(middle(frame(first))); settle()
        val fr = frame(first)
        val corner = main { IntArray(2).also { fr.getLocationOnScreen(it) }.let { it[0] + fr.width - 30f to it[1] + fr.height - 30f } }
        val cellH = main { (page.field<View>("grid") as WidgetFrame.Grid).cellH }
        press(corner); SystemClock.sleep(100); move(corner.first to corner.second + cellH, steps = 20); SystemClock.sleep(100); lift(); settle()
        assertEquals(was.third + 1, items().first { it.first == first }.third)
        shot("31-widgets-view-edited")
        // the ✕ takes it off
        var x: View? = null
        main { fun walk(c: View) { if (c is CloseBadge && c.visibility == View.VISIBLE) x = c; if (c is android.view.ViewGroup) for (i in 0 until c.childCount) walk(c.getChildAt(i)) }; walk(fr) }
        tap(middle(x!!)); settle()
        assertEquals(listOf(second), items().map { it.first })
        choose("Done"); settle()
        assertFalse(main { page.field<Boolean>("editMode") })
    }
}
