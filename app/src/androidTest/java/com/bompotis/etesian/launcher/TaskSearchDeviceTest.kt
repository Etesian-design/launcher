package com.bompotis.etesian.launcher

import android.graphics.Bitmap
import android.view.View
import android.widget.EditText
import androidx.preference.PreferenceManager
import androidx.recyclerview.widget.RecyclerView
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** The applications search on the task list: off until asked for, its own place and trigger, the cards left alone. */
@RunWith(AndroidJUnit4::class)
class TaskSearchDeviceTest : DeviceKit() {
    private val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
    private val keys = listOf(Prefs.TASKS_SEARCH_ENABLED, Prefs.TASKS_SEARCH_POSITION, Prefs.TASKS_SEARCH_ALWAYS, Prefs.TASKS_SEARCH_KEYBOARD,
        Prefs.SEARCH_ENABLED, Prefs.SEARCH_POSITION, Prefs.SEARCH_ALWAYS, Prefs.SEARCH_KEYBOARD) +
        SearchFinds.ALL.flatMap { f -> listOf(SearchFinds.key(f.id, true), SearchFinds.key(f.id, false)) } +
        listOf(true, false).flatMap { listOf(SearchFinds.orderKey(it), SearchFinds.upKey(it), SearchFinds.smallKey(it), SearchFinds.iconKey(it)) }
    private lateinit var before: Map<String, Any?>

    @Before fun keep() {
        before = keys.associateWith { prefs.all[it] }
        prefs.edit().apply { keys.forEach { remove(it) } }.commit()
    }

    @After fun putBack() {
        letGo()
        home?.let { h -> inst.runOnMainSync { h.finish() } }
        prefs.edit().apply { for ((k, v) in before) when (v) { null -> remove(k); is String -> putString(k, v); is Boolean -> putBoolean(k, v); is Int -> putInt(k, v) } }.commit()
    }

    private fun set(vararg kv: Pair<String, Any>) {
        prefs.edit().apply { for ((k, v) in kv) when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); else -> putString(k, v as String) } }.commit()
        home?.let { h -> main { h.field<SwitcherPage>("switcher").reloadSettings(); h.field<AppsPage>("apps").reloadSettings() }; settle() }
    }
    private fun tasks() = home!!.field<SwitcherPage>("switcher")
    private fun search(): AppsPage? = tasks().field("search")
    private fun bar(): EditText = search()!!.field("searchBar")
    private fun cards(): RecyclerView = tasks().field("list")
    private fun results(): RecyclerView = search()!!.field("list")
    private fun type(s: String) { main { bar().setText(s) }; settle() }
    private fun top(v: View) = middle(v).second - v.height / 2f
    private fun bottom(v: View) = middle(v).second + v.height / 2f
    private fun pull(two: Float = 0.5f) {
        val w = tasks().width; val h = tasks().height
        press(w / 2f to h * 0.35f); move(w / 2f to h * two); settle()
    }
    private fun open() = start(HomeActivity.PAGE_SWITCHER).also {
        // Two open applications to look at, with a picture each.
        main {
            val made = listOf("com.android.settings" to "Settings", "com.android.chrome" to "Chrome").mapIndexed { i, (pkg, name) ->
                RunningApps.Entry(pkg, name, thumb = Bitmap.createBitmap(270, 600, Bitmap.Config.ARGB_8888).apply { eraseColor(if (i == 0) 0xFF335577.toInt() else 0xFF557733.toInt()) })
            }
            RunningApps.entries.let { e -> @Suppress("UNCHECKED_CAST") (e as MutableList<RunningApps.Entry>).apply { clear(); addAll(made) } }
            tasks().onShown()
        }
        settle()
    }

    @Test fun offUntilAskedFor() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true)   // the Applications view's says nothing about this one
        open()
        assertNull(search())
        pull(); lift(); settle()
        assertNull(search())
    }

    @Test fun pulledDownItOpensAndTheCardsFollowTheFinger() {
        set(Prefs.TASKS_SEARCH_ENABLED to true, Prefs.TASKS_SEARCH_KEYBOARD to false)
        open()
        assertEquals(View.GONE, bar().visibility)
        val rest = top(cards())
        pull(0.40f)
        assertTrue("the cards follow", main { cards().translationY } > 0f)
        lift(); settle()
        assertEquals("a short pull opens nothing", View.GONE, bar().visibility)
        assertEquals(0f, main { cards().translationY }, 0f)
        pull(0.75f); shot("tasks_pull"); lift(); settle()
        assertEquals(View.VISIBLE, bar().visibility)
        assertTrue("the cards make room", top(cards()) >= bottom(bar()) && top(cards()) > rest)
        shot("tasks_open")
        type("sett"); shot("tasks_typed")
        assertEquals("the results take the cards' place", 0f, main { cards().alpha }, 0f)
        assertTrue(onScreen("Settings"))
        assertTrue(main { results().childCount } > 0)
        main { assertTrue(tasks().exitModes()) }; settle()
        assertEquals(View.GONE, bar().visibility)
        assertEquals(1f, main { cards().alpha }, 0f)
        assertEquals(rest, top(cards()), 1f)
        shot("tasks_closed")
    }

    @Test fun alwaysThereAtTheBottomAboveTheKeyboard() {
        set(Prefs.TASKS_SEARCH_ENABLED to true, Prefs.TASKS_SEARCH_ALWAYS to true, Prefs.TASKS_SEARCH_POSITION to "bottom")
        open()
        shot("tasks_bottom")
        assertTrue(bottom(cards()) <= top(bar()))
        val rest = top(bar())
        tap(middle(bar()))
        until("the bar rises with the keyboard") { top(bar()) < rest - 200 }
        type("chro"); shot("tasks_bottom_typed")
        assertTrue(bottom(results()) <= top(bar()))
        main { tasks().exitModes() }
        until("back down") { top(bar()) == rest }
        assertEquals("still there", View.VISIBLE, bar().visibility)
        // A hold on a card is still the N9's edit mode; the edit bar has the bottom to itself.
        hold(middle(main { cards().getChildAt(0) }))
        assertTrue(tasks().field("closeMode"))
        assertFalse(bar().isEnabled); assertEquals(0f, main { bar().alpha }, 0f)
        shot("tasks_edit")
        main { tasks().exitModes() }; settle()
        assertTrue(bar().isEnabled); assertEquals(1f, main { bar().alpha }, 0f)
    }

    @Test fun alwaysThereAtTheTopAndTakenAwayAgain() {
        set(Prefs.TASKS_SEARCH_ENABLED to true, Prefs.TASKS_SEARCH_ALWAYS to true)
        open()
        shot("tasks_top")
        assertTrue(top(cards()) >= bottom(bar()))
        set(Prefs.TASKS_SEARCH_ENABLED to false)
        assertNull(search())
        assertEquals(0, main { (cards().layoutParams as android.view.ViewGroup.MarginLayoutParams).topMargin })
    }

    /** The pull is shared: the Applications view's own is as it was, and is not the task list's. */
    @Test fun theApplicationsViewKeepsItsOwn() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_KEYBOARD to false, Prefs.TASKS_SEARCH_POSITION to "bottom")
        val apps = start(HomeActivity.PAGE_APPS).field<AppsPage>("apps")
        val field: EditText = apps.field("searchBar")
        settle(); pull(0.75f); lift(); settle()
        assertTrue(apps.field("searching"))
        assertTrue("at the top", bottom(field) < apps.height / 4f)
        main { field.setText("sett") }; settle()
        assertTrue(onScreen("Settings"))
        main { assertTrue(apps.exitModes()) }; settle()
        assertEquals(View.GONE, field.visibility)
        assertTrue("the grid is back", main { apps.field<RecyclerView>("list").childCount } > 4)
    }

    private fun only(tasks: Boolean, vararg ids: String) =
        set(*SearchFinds.ALL.map { SearchFinds.key(it.id, tasks) to (it.id in ids) }.toTypedArray())

    /** Only the open applications: the cards themselves are what is searched. */
    @Test fun aSearchOfOpenApplicationsOnlyFiltersTheCards() {
        set(Prefs.TASKS_SEARCH_ENABLED to true, Prefs.TASKS_SEARCH_ALWAYS to true, Prefs.TASKS_SEARCH_KEYBOARD to false)
        only(true, SearchFinds.OPEN)
        open()
        assertEquals(2, main { cards().childCount })
        type("chro"); shot("tasks_filter")
        assertEquals(1, main { cards().childCount })
        assertEquals(1f, main { cards().alpha }, 0f)
        type("zzz"); shot("tasks_filter_none")
        assertEquals(0, main { cards().childCount })
        assertTrue(onScreen("Nothing open by that name"))
        type("")
        assertEquals(2, main { cards().childCount })
        type("chro"); hold(middle(main { cards().getChildAt(0) })); shot("tasks_filter_menu")
        assertTrue(onScreen("App info") && onScreen("Close"))
    }

    /** With the rest: open applications lie under the results, and a hold on one is its menu. */
    @Test fun openApplicationsAreAtTheBottomOfTheApplicationsSearch() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true, Prefs.SEARCH_KEYBOARD to false)
        open()
        val apps = start(HomeActivity.PAGE_APPS).field<AppsPage>("apps")
        val field: EditText = apps.field("searchBar")
        tap(middle(field)); main { field.setText("chro") }; settle(); shot("apps_open_matches")
        val strip: OpenMatches = apps.field("openRow")
        assertEquals(View.VISIBLE, strip.visibility)
        assertTrue("under the results", top(strip) >= bottom(apps.field<RecyclerView>("list")) - 1)
        assertTrue(bottom(strip) <= apps.height)
        hold(middle(main { views(strip).first { it.isLongClickable } })); shot("apps_open_menu")
        assertTrue(onScreen("Close"))
        inst.uiAutomation.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK); settle()
        only(false, SearchFinds.APPS)
        main { field.setText("") }; main { field.setText("chro") }; settle()
        assertEquals(View.GONE, strip.visibility)
    }

    /** A hold on an application found opens what can be done with it. */
    @Test fun aHoldOnAFoundApplicationIsItsMenu() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true, Prefs.SEARCH_KEYBOARD to false)
        only(false, SearchFinds.APPS)
        val apps = start(HomeActivity.PAGE_APPS).field<AppsPage>("apps")
        tap(middle(apps.field<EditText>("searchBar"))); main { apps.field<EditText>("searchBar").setText("sett") }; settle()
        hold(middle(main { apps.field<RecyclerView>("list").getChildAt(0) })); shot("apps_found_menu")
        for (row in listOf("Edit", "App info", "Hide")) assertTrue(row, onScreen(row))
    }

    private fun apps(typed: String): AppsPage {
        val apps = start(HomeActivity.PAGE_APPS).field<AppsPage>("apps")
        tap(middle(apps.field<EditText>("searchBar"))); main { apps.field<EditText>("searchBar").setText(typed) }; settle()
        return apps
    }

    /** From the bottom up: the first application is the lowest, right above the bar at the bottom; what is open is at the far end. */
    @Test fun fromTheBottomUp() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true, Prefs.SEARCH_KEYBOARD to false, Prefs.SEARCH_POSITION to "bottom", SearchFinds.upKey(false) to true)
        only(false, SearchFinds.APPS, SearchFinds.OPEN)
        open()
        val apps = apps("chro"); shot("apps_up")
        val results: RecyclerView = apps.field("list"); val strip: OpenMatches = apps.field("openRow")
        val first = main { results.findViewHolderForAdapterPosition(0)!!.itemView }
        assertTrue("by the bar", top(apps.field<EditText>("searchBar")) - bottom(first) < apps.height * 0.06f)
        assertEquals(View.VISIBLE, strip.visibility)
        assertTrue("over the results", bottom(strip) <= top(results) + 1)
        // all of it back to the grid as it was
        main { assertTrue(apps.exitModes()) }; settle()
        assertTrue("the grid starts at the top", top(main { results.findViewHolderForAdapterPosition(0)!!.itemView }) < apps.height / 4f)
    }

    /** With the bar at the top the results still start at the bottom, above the keyboard. */
    @Test fun fromTheBottomUpAboveTheKeyboard() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true, SearchFinds.upKey(false) to true)
        only(false, SearchFinds.APPS)
        val apps = start(HomeActivity.PAGE_APPS).field<AppsPage>("apps")
        tap(middle(apps.field<EditText>("searchBar")))
        until("the keyboard is up") { apps.field<Int>("imeInset") > 200 }
        main { apps.field<EditText>("searchBar").setText("sett") }; settle(); shot("apps_up_keyboard")
        assertTrue(bottom(main { apps.field<RecyclerView>("list").findViewHolderForAdapterPosition(0)!!.itemView }) <= apps.height - apps.field<Int>("imeInset") + 1)
    }

    /** A small size: more applications on a line, and they open and have their menu as before. What is open can come first. */
    @Test fun smallIconsInTheUsersOrder() {
        set(Prefs.SEARCH_ENABLED to true, Prefs.SEARCH_ALWAYS to true, Prefs.SEARCH_KEYBOARD to false, SearchFinds.iconKey(false) to 24, SearchFinds.orderKey(false) to "open,apps")
        only(false, SearchFinds.APPS, SearchFinds.OPEN)
        open()
        val apps = apps("c"); shot("apps_small")
        val list: RecyclerView = apps.field("list")
        assertEquals("what is open is among the results, first", View.GONE, apps.field<OpenMatches>("openRow").visibility)
        assertTrue(main { list.getChildAt(0) } is OpenMatches)
        val line = main { (0 until list.childCount).map { list.getChildAt(it) }.filterIsInstance<FoundTilesView>().first() }
        assertTrue("twice the grid's four", main { line.childCount } >= 8)
        hold(middle(main { line.getChildAt(0) })); shot("apps_small_menu")
        assertTrue(onScreen("App info"))
    }

    /** What search finds: a tap switches a section, a drag moves it, and both hold. */
    @Test fun theSectionsAreSwitchedAndDragged() {
        val page = inst.startActivitySync(android.content.Intent(ctx, SettingsActivity::class.java).putExtra("section", "finds").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
        try {
            settle(); shot("finds_page")
            // the picture of it follows the slider
            val preview = main { views(page.window.decorView).filterIsInstance<SearchPreview>().first() }
            val perLine = { main { views(preview).filterIsInstance<FoundTilesView>().maxOf { it.childCount } } }
            set(SearchFinds.iconKey(false) to 64); settle(); val large = perLine()
            set(SearchFinds.iconKey(false) to 20, SearchFinds.upKey(false) to true); settle(); shot("finds_small")
            assertTrue(perLine() > large)
            fun rows() = main { views(page.window.decorView).filterIsInstance<DragRows>().first() }
            main { views(page.window.decorView).filterIsInstance<RecyclerView>().first().let { it.scrollBy(0, rows().let { r -> val a = IntArray(2); val b = IntArray(2); r.getLocationOnScreen(a); it.getLocationOnScreen(b); a[1] - b[1] } - 200) } }; settle()
            val h = main { rows().getChildAt(0).height }
            val grip = main { rows().getChildAt(1).findViewById<android.view.ViewGroup>(android.R.id.widget_frame).let { it.getChildAt(it.childCount - 1) } }
            val (x, y) = middle(grip)
            press(x to y); move(x to y - h * 1.2f); lift(); settle()
            val now = SearchFinds.order(ctx, false)
            assertEquals(SearchFinds.APPS, now[1]); assertEquals(SearchFinds.SECTIONS.toSet(), now.toSet())
            val was = SearchFinds.chosen(ctx, false)
            val m = middle(main { rows().getChildAt(0) }); tap(m.first / 2 to m.second); settle(); shot("finds_switched")
            assertEquals(was - now[0], SearchFinds.chosen(ctx, false))
        } finally { inst.runOnMainSync { page.finish() } }
    }
}
