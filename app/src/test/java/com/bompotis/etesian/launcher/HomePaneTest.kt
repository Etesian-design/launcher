package com.bompotis.etesian.launcher

import com.bompotis.etesian.launcher.HomePane.Board
import com.bompotis.etesian.launcher.HomePane.Dir
import com.bompotis.etesian.launcher.HomePane.Grid
import com.bompotis.etesian.launcher.HomePane.How
import com.bompotis.etesian.launcher.HomePane.Item
import com.bompotis.etesian.launcher.HomePane.Kind
import com.bompotis.etesian.launcher.HomePane.Pane
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A Home view's contents and rules ([HomePane]) with made-up applications and widgets: no Android. */
class HomePaneTest {
    private val grid = Grid(4, 5)
    private fun board(p: Pane, g: Grid = grid) = Board(g, p.items.map { it.id }.toSet())
    private fun app(id: String, col: Int, row: Int, c: String = "com.$id/com.$id.Main") = Item(id, Kind.APP, col, row, app = c)
    private fun widget(id: String, col: Int, row: Int, cols: Int, rows: Int, w: Int = 7) = Item(id, Kind.WIDGET, col, row, cols, rows, widget = w)
    private fun cells(p: Pane) = p.items.associate { it.id to listOf(it.col, it.row, it.cols, it.rows) }

    // ------------------------------------------------------------ cells, placing

    @Test fun aNewItemTakesTheFirstFreePlaceReadingAsAPage() {
        var p = Pane()
        p = p.addApp("com.a/com.a.Main", board(p))!!
        p = p.addApp("com.b/com.b.Main", board(p))!!
        assertEquals(listOf(0 to 0, 1 to 0), p.items.map { it.col to it.row })
        // a widget three wide does not fit beside them on the first row: the next row
        p = p.addWidget(9, 3, 2, board(p))!!
        assertEquals(listOf(0, 1, 3, 2), cells(p).getValue(p.items.last().id))
        // and an application still fills the gap left on the first row
        p = p.addApp("com.c/com.c.Main", board(p))!!
        assertEquals(2 to 0, p.items.last().let { it.col to it.row })
        assertEquals(p.items.size, p.items.map { it.id }.toSet().size)
    }

    @Test fun aFullGridTakesNoMoreAndAWidgetIsCutToTheGrid() {
        val small = Grid(2, 2)
        var p = Pane()
        p = p.addWidget(1, 5, 1, board(p, small))!!
        assertEquals(listOf(0, 0, 2, 1), cells(p).values.single())
        p = p.addApp("com.a/com.a.Main", board(p, small))!!
        p = p.addApp("com.b/com.b.Main", board(p, small))!!
        assertNull(p.addApp("com.c/com.c.Main", board(p, small)))
        assertNull(p.addFolder(board(p, small)))
        assertNull(p.addWidget(2, 1, 1, board(p, small)))
    }

    @Test fun itemsNeverOverlap() {
        val p = Pane(listOf(app("a", 0, 0), widget("w", 1, 0, 2, 2), app("b", 3, 4)))
        val b = board(p)
        assertEquals("w", p.at(2, 1, b)?.id)
        assertNull(p.at(3, 0, b))
        assertFalse(p.free(app("x", 1, 1), b))
        assertTrue(p.free(app("x", 3, 0), b))
        assertFalse("outside the grid", p.free(app("x", 4, 0), b))
        assertFalse(p.free(widget("x", 3, 3, 2, 1), b))
    }

    // ------------------------------------------------------------ moving

    @Test fun aDropOnAnEmptyCellMoves() {
        val p = Pane(listOf(app("a", 0, 0), widget("w", 0, 1, 2, 2)))
        val m = p.move("a", 3, 4, board(p))!!
        assertEquals(How.MOVED, m.how)
        assertEquals(listOf(3, 4, 1, 1), cells(m.pane).getValue("a"))
        // a widget moves whole, and may land on cells it held itself
        val w = p.move("w", 1, 1, board(p))!!
        assertEquals(How.MOVED, w.how)
        assertEquals(listOf(1, 1, 2, 2), cells(w.pane).getValue("w"))
        assertNull("off the grid", p.move("w", 3, 1, board(p)))
        assertNull(p.move("a", -1, 0, board(p)))
        assertNull(p.move("nobody", 0, 0, board(p)))
    }

    @Test fun anApplicationOnAnApplicationMakesAFolderThere() {
        val p = Pane(listOf(app("a", 0, 0), app("b", 2, 3).copy(up = HomeTarget.Search)))
        val m = p.move("a", 2, 3, board(p))!!
        assertEquals(How.FOLDER_MADE, m.how)
        val f = m.pane.items.single()
        assertEquals(Kind.FOLDER, f.kind)
        assertEquals(listOf(2, 3, 1, 1), listOf(f.col, f.row, f.cols, f.rows))
        assertEquals(listOf("com.b/com.b.Main", "com.a/com.a.Main"), f.apps)   // the one that was there first
        assertEquals("Folder", f.name)
        assertNull("the folder has no swipe of the icon it grew from", f.up)
        assertFalse(f.id == "a" || f.id == "b")
    }

    @Test fun anApplicationOnAFolderGoesIn() {
        val folder = Item("f", Kind.FOLDER, 1, 1, name = "Games", apps = listOf("com.x/com.x.Main"), down = HomeTarget.Settings)
        val p = Pane(listOf(app("a", 0, 0), folder))
        val m = p.move("a", 1, 1, board(p))!!
        assertEquals(How.FOLDER_ADDED, m.how)
        assertEquals(listOf(folder.copy(apps = listOf("com.x/com.x.Main", "com.a/com.a.Main"))), m.pane.items)
    }

    @Test fun anythingElseInTheWaySwapsWhenBothFitElseIsRefused() {
        val folder = Item("f", Kind.FOLDER, 0, 0, name = "F")
        val p = Pane(listOf(folder, app("a", 1, 0), widget("w", 0, 1, 2, 2), widget("v", 2, 1, 2, 2, 8), app("b", 3, 4)))
        val b = board(p)
        // a folder on an application: they change places (a folder is never put in a folder)
        val s = p.move("f", 1, 0, b)!!
        assertEquals(How.SWAPPED, s.how)
        assertEquals(listOf(1, 0, 1, 1), cells(s.pane).getValue("f")); assertEquals(listOf(0, 0, 1, 1), cells(s.pane).getValue("a"))
        // two widgets of one size change places
        val ww = p.move("w", 2, 1, b)!!
        assertEquals(How.SWAPPED, ww.how)
        assertEquals(listOf(2, 1, 2, 2), cells(ww.pane).getValue("w")); assertEquals(listOf(0, 1, 2, 2), cells(ww.pane).getValue("v"))
        // an application on a widget: the widget does not fit in the application's cell
        assertNull(p.move("b", 0, 1, b))
        // a widget over two things at once
        assertNull(p.move("w", 0, 0, b))
        // a widget half over another: where the other would go is still partly the first one's new place
        assertNull(p.move("w", 1, 1, b))
        // an application on a widget whose place it could take... never: one cell holds no 2 × 2
        assertNull(p.move("a", 2, 2, b))
        // nothing changed by a refusal
        assertEquals(5, p.items.size)
    }

    // ------------------------------------------------------------ resizing

    @Test fun aWidgetGrowsAndShrinksFromTheCornerPulled() {
        val p = Pane(listOf(widget("w", 1, 1, 2, 2), app("a", 3, 1), app("b", 0, 0)))
        val b = board(p)
        // the bottom right corner: the top left stays
        assertEquals(listOf(1, 1, 2, 3), cells(p.resize("w", 2, 3, 1, 1, b)!!).getValue("w"))
        // the top left corner: the bottom right stays, so the widget's cell moves
        assertEquals(listOf(1, 0, 2, 3), cells(p.resize("w", 2, 3, -1, -1, b)!!).getValue("w"))
        assertEquals(listOf(2, 2, 1, 1), cells(p.resize("w", 1, 1, -1, -1, b)!!).getValue("w"))
        // the bottom left corner: wider to the left, taller downwards
        assertEquals(listOf(0, 1, 3, 4), cells(p.resize("w", 3, 4, -1, 1, b)!!).getValue("w"))
        assertNull("over the application beside it", p.resize("w", 3, 2, 1, 1, b))
        assertNull("over the application at the top left", p.resize("w", 3, 3, -1, -1, b))
        assertNull("past the grid's edge", p.resize("w", 2, 5, 1, 1, b))
        assertNull(p.resize("w", 0, 2, 1, 1, b))
    }

    // ------------------------------------------------------------ what is not shown

    @Test fun whatIsNotShownHoldsNoCellAndComesBackToAFreeOne() {
        // "gone" is not installed: it is kept, and its cell can be used
        val p = Pane(listOf(app("gone", 0, 0), app("a", 1, 0)))
        val shown = Board(grid, setOf("a"))
        val m = p.move("a", 0, 0, shown)!!
        assertEquals(How.MOVED, m.how)
        assertEquals(2, m.pane.items.size)
        assertEquals(listOf(0, 0, 1, 1), cells(m.pane).getValue("gone"))
        // installed again: both are shown, the one that was moved there keeps the cell... stored order decides
        val fit = HomePane.fit(m.pane.items, grid)
        assertEquals(setOf("gone", "a"), fit.map { it.id }.toSet())
        assertEquals(2, fit.map { it.col to it.row }.toSet().size)
        assertEquals(listOf(0 to 0, 1 to 0), fit.map { it.col to it.row }.sortedBy { it.first })
    }

    @Test fun aSmallerGridMovesWhatNoLongerFitsAndLeavesOutWhatHasNoRoom() {
        val items = listOf(app("a", 0, 0), app("b", 3, 0), widget("w", 0, 1, 4, 2), app("c", 3, 4))
        assertEquals(items, HomePane.fit(items, grid))                       // as stored when it all fits
        val fit = HomePane.fit(items, Grid(3, 3))
        assertEquals(listOf(0, 0, 1, 1), fit.first { it.id == "a" }.let { listOf(it.col, it.row, it.cols, it.rows) })
        assertEquals(listOf(0, 1, 3, 2), fit.first { it.id == "w" }.let { listOf(it.col, it.row, it.cols, it.rows) })   // cut to three wide
        assertEquals(setOf(1 to 0, 2 to 0), fit.filter { it.id == "b" || it.id == "c" }.map { it.col to it.row }.toSet())
        for (x in fit) for (y in fit) if (x !== y) assertFalse(x.overlaps(y))
        // one more than there is room for
        val over = HomePane.fit(items + app("d", 2, 4), Grid(3, 3))
        assertEquals(setOf("a", "b", "c", "w"), over.map { it.id }.toSet())
        // and the stored contents are untouched until the user changes something
        val p = Pane(items).placed(fit)
        assertEquals(4, p.items.size)
        assertEquals(listOf(0, 1, 3, 2), cells(p).getValue("w"))
    }

    // ------------------------------------------------------------ folders

    @Test fun aFoldersApplicationsComeOutOrAreDropped() {
        var p = Pane()
        p = p.addFolder(board(p))!!.let { q -> q.sized(q.items.single().id, 1, board(q))!! }
        val f = p.items.single()
        assertEquals("Folder", f.name); assertTrue(f.apps.isEmpty())
        p = p.addApp("com.a/com.a.Main", board(p))!!
        p = p.move(p.items.last().id, 0, 0, board(p))!!.pane
        p = p.addApp("com.b/com.b.Main", board(p))!!
        p = p.move(p.items.last().id, 0, 0, board(p))!!.pane
        assertEquals(listOf("com.a/com.a.Main", "com.b/com.b.Main"), p.item(f.id)!!.apps)
        val out = p.takeOut(f.id, "com.a/com.a.Main", board(p))!!
        assertEquals(listOf("com.b/com.b.Main"), out.item(f.id)!!.apps)
        assertEquals("com.a/com.a.Main", out.items.last().app); assertEquals(1 to 0, out.items.last().let { it.col to it.row })
        assertNull("not in the folder", p.takeOut(f.id, "com.z/com.z.Main", board(p)))
        assertNull("no room to come out to", p.takeOut(f.id, "com.a/com.a.Main", board(p, Grid(1, 1))))
        assertEquals(listOf("com.a/com.a.Main"), p.dropFromFolder(f.id, "com.b/com.b.Main").item(f.id)!!.apps)
        assertEquals("Work", p.rename(f.id, "  Work ").item(f.id)!!.name)
        assertEquals("Folder", p.rename(f.id, "  ").item(f.id)!!.name)
        // removing the folder takes its applications off the view with it
        assertTrue(p.remove(f.id).items.isEmpty())
    }

    // ------------------------------------------------------------ swipes

    @Test fun eachIconHasItsOwnSwipesAndEmptySpaceItsOwn() {
        val torch = HomeTarget.Act(GestureDeck.Action.TORCH)
        val p = Pane(listOf(app("a", 0, 0), Item("f", Kind.FOLDER, 1, 0, name = "F"), widget("w", 0, 1, 2, 2)))
            .withSwipe("a", Dir.UP, torch).withSwipe("f", Dir.DOWN, HomeTarget.Search).withSwipe("w", Dir.UP, torch)
        val empty = mapOf(Dir.UP to HomeTarget.Settings)
        assertEquals(torch, HomePane.target(p.item("a"), Dir.UP, empty))
        assertNull("an icon's missing swipe is not empty space's", HomePane.target(p.item("a"), Dir.DOWN, mapOf(Dir.DOWN to HomeTarget.Settings)))
        assertEquals(HomeTarget.Search, HomePane.target(p.item("f"), Dir.DOWN, empty))
        assertNull(HomePane.target(p.item("f"), Dir.UP, empty))
        assertNull("a widget keeps its touches", HomePane.target(p.item("w"), Dir.UP, empty))
        assertNull(p.item("w")!!.up)
        assertEquals(HomeTarget.Settings, HomePane.target(null, Dir.UP, empty))
        assertNull(HomePane.target(null, Dir.DOWN, empty))
        assertNull(p.withSwipe("a", Dir.UP, null).item("a")!!.up)
        // moving an icon keeps its swipes
        assertEquals(torch, p.move("a", 3, 3, board(p))!!.pane.item("a")!!.up)
    }

    @Test fun aSwipeIsFarEnoughAndMostlyUpOrDown() {
        val d = 2f                                             // 40 dp is 80 px
        assertNull(HomePane.swipeOf(0f, -79f, d))
        assertEquals(Dir.UP, HomePane.swipeOf(0f, -80f, d))
        assertEquals(Dir.DOWN, HomePane.swipeOf(30f, 90f, d))
        assertNull("sideways is the views' own swipe", HomePane.swipeOf(200f, 90f, d))
        assertNull(HomePane.swipeOf(-80f, -90f, d))
    }

    @Test fun emptySpacesSwipesAreStoredAsTheOtherHomeGestures() {
        val m = HomePaneSwipes.parse("up=torch,down=view:home#1,left=torch,up2=search,bad")
        assertEquals(mapOf(Dir.UP to HomeTarget.Act(GestureDeck.Action.TORCH), Dir.DOWN to HomeTarget.View(GestureDeck.Card(GestureDeck.Type.HOME, 1))), m)
        assertEquals(m, HomePaneSwipes.parse(HomePaneSwipes.serialise(m)))
        assertTrue(HomePaneSwipes.parse(null).isEmpty())
    }

    // ------------------------------------------------------------ stored

    @Test fun whatIsStoredComesBackAsItWas() {
        val p = Pane(listOf(
            app("1", 0, 0).copy(up = HomeTarget.Act(GestureDeck.Action.TORCH), down = HomeTarget.App("com.x/com.x.Main")),
            Item("2", Kind.FOLDER, 1, 0, name = "Games, \"mine\"", apps = listOf("com.b/com.b.Main", "com.gone/com.gone.Main"), up = HomeTarget.Search),
            widget("3", 0, 1, 4, 2, 12), Item("4", Kind.WIDGET, 0, 3, 2, 2, widget = 13, pending = "com.w/com.w.Provider"),
        ))
        val back = HomePane.parse(p.serialise())
        assertEquals(p.items.map { it.copy(raw = "") }, back.items.map { it.copy(raw = "") })
        assertEquals(back, HomePane.parse(back.serialise()))
        assertEquals("5", back.newId())
        assertTrue(HomePane.parse(null).items.isEmpty())
        assertTrue(HomePane.parse("not json").items.isEmpty())
        assertTrue(HomePane.parse("{\"items\":7}").items.isEmpty())
    }

    @Test fun keysAndItemsOfALaterVersionAreKept() {
        val later = """{"v":3,"label":"Work","items":[
            {"id":"1","type":"app","col":2,"row":1,"app":"com.a/com.a.Main","tint":"#ff0000","up":"something new"},
            {"id":"2","type":"shortcut","col":0,"row":0,"uri":"x:y"},
            {"id":"3","type":"widget","col":0,"row":2,"cols":2,"rows":2,"widget":5,"corner":8}]}"""
        val p = HomePane.parse(later)
        assertEquals(listOf(Kind.APP, Kind.OTHER, Kind.WIDGET), p.items.map { it.kind })
        assertNull("a target this version does not know does nothing", p.item("1")!!.up)
        // what it does not know is never shown, and holds no cell
        assertEquals(listOf("1", "3"), HomePane.fit(p.items, grid).map { it.id })
        // an edit, then stored again: everything it did not know is still there
        val moved = p.move("1", 0, 0, Board(grid, setOf("1", "3")))!!.pane.withSwipe("1", Dir.DOWN, HomeTarget.Search)
        val o = JSONObject(moved.serialise())
        assertEquals(3, o.getInt("v")); assertEquals("Work", o.getString("label"))
        val items = o.getJSONArray("items")
        assertEquals(3, items.length())
        val a = items.getJSONObject(0)
        assertEquals("#ff0000", a.getString("tint")); assertEquals(0, a.getInt("col")); assertEquals(0, a.getInt("row"))
        assertEquals("search", a.getString("down"))
        val s = items.getJSONObject(1)
        assertEquals("shortcut", s.getString("type")); assertEquals("x:y", s.getString("uri")); assertEquals("2", s.getString("id"))
        assertEquals(8, items.getJSONObject(2).getInt("corner"))
        // the swipe it could not read is still there; one set here over it replaces it, and one of its own can be cleared
        assertEquals("something new", a.getString("up"))
        val set = JSONObject(moved.withSwipe("1", Dir.UP, HomeTarget.Settings).serialise()).getJSONArray("items").getJSONObject(0)
        assertEquals("settings", set.getString("up"))
        assertFalse(JSONObject(moved.withSwipe("1", Dir.DOWN, null).serialise()).getJSONArray("items").getJSONObject(0).has("down"))
    }

    @Test fun itemsWithoutWhatTheyNeedAreKeptButNeverShown() {
        val p = HomePane.parse("""{"items":[{"type":"app","col":0,"row":0},{"type":"widget","col":1,"row":0},
            {"id":"7","type":"app","col":0,"row":0,"app":"com.a/com.a.Main"},{"id":"7","type":"folder","col":-3,"row":0,"cols":0}]}""")
        assertEquals(listOf(Kind.OTHER, Kind.OTHER, Kind.APP, Kind.FOLDER), p.items.map { it.kind })
        assertEquals(4, p.items.map { it.id }.toSet().size)                 // every item has an id of its own
        val f = p.items.last()
        assertEquals(listOf(0, 0, 1, 1), listOf(f.col, f.row, f.cols, f.rows)); assertEquals("Folder", f.name)
        assertEquals(4, JSONObject(p.serialise()).getJSONArray("items").length())
        assertNotNull(p.item("7"))
        assertTrue(HomePane.isKey("pane_0")); assertTrue(HomePane.isKey("pane_12")); assertFalse(HomePane.isKey("pane_x")); assertFalse(HomePane.isKey("xpane_1"))
    }

    // ------------------------------------------------------------ 2026-12-28: a pointed-at cell, shortcuts, larger folders

    @Test fun whatIsAddedGoesToTheCellPointedAtElseTheNextFreeOne() {
        val p = Pane(listOf(app("a", 0, 0), app("b", 2, 2)))
        assertEquals(3 to 1, p.addApp("com.x/com.x.M", board(p), 3 to 1)!!.items.last().let { it.col to it.row })
        assertEquals("taken: the next one", 3 to 2, p.addApp("com.x/com.x.M", board(p), 2 to 2)!!.items.last().let { it.col to it.row })
        // two by two at the right edge: over the cell, so it starts a column earlier
        assertEquals(listOf(2, 0, 2, 2), p.addWidget(5, 2, 2, board(p), 3 to 0)!!.items.last().let { listOf(it.col, it.row, it.cols, it.rows) })
        // nothing after it: from the start again
        val full = Pane((0..3).map { app("r$it", it, 4) })
        assertEquals(0 to 0, full.addApp("com.x/com.x.M", board(full), 0 to 4)!!.items.last().let { it.col to it.row })
    }

    @Test fun aNewFolderIsLargeWhereThereIsRoomAndCanChangeSize() {
        val p = Pane().let { it.addFolder(board(it), apps = listOf("com.a/com.a.M"))!! }
        val f = p.items.single()
        assertEquals(listOf(0, 0, 2, 2), cells(p).values.single()); assertEquals(listOf("com.a/com.a.M"), f.apps)
        assertEquals(listOf(0, 0, 1, 1), cells(p.sized(f.id, 1, board(p))!!).values.single())
        val tight = Pane(listOf(app("a", 0, 0), app("b", 1, 1)))
        assertEquals("only one cell free in a row", listOf(1, 0, 1, 1), tight.addFolder(board(tight, Grid(2, 2)))!!.items.last().let { listOf(it.col, it.row, it.cols, it.rows) })
        // an icon in a corner with neighbours: it moves to where two by two fits
        val icon = Pane(listOf(Item("f", Kind.FOLDER, 0, 0, name = "F"), app("a", 1, 0), app("b", 0, 1)))
        val big = icon.sized("f", 2, board(icon))!!
        assertEquals(2 to 2, big.item("f")!!.let { it.cols to it.rows })
        assertTrue(big.items.none { x -> big.items.any { it !== x && it.overlaps(x) } })
        assertNull(icon.sized("f", 2, board(icon, Grid(2, 2))))
        // an application dropped anywhere on it goes in, once
        val twice = p.addApp("com.a/com.a.M", board(p))!!.let { q -> q.move(q.items.last().id, 1, 1, board(q))!! }
        assertEquals(How.FOLDER_ADDED, twice.how); assertEquals(listOf("com.a/com.a.M"), twice.pane.items.single().apps)
        assertEquals(listOf("x/y", "z/w"), p.withApps(f.id, listOf("x/y", "z/w", "x/y")).item(f.id)!!.apps)
    }

    @Test fun aShortcutIsAnIconWithItsOwnSwipesAndNeverGoesInAFolder() {
        val p = Pane().let { it.addShortcut("com.a", "tab", "New tab", board(it), 1 to 1)!! }
        val s = p.items.single()
        assertEquals(listOf("com.a", "tab", "New tab"), listOf(s.pkg, s.shortcut, s.name))
        assertEquals(p.items.map { it.copy(raw = "") }, HomePane.parse(p.serialise()).items.map { it.copy(raw = "") })
        val with = p.withSwipe(s.id, Dir.UP, HomeTarget.Search)
        assertEquals(HomeTarget.Search, HomePane.target(with.item(s.id), Dir.UP, emptyMap()))
        val q = p.addApp("com.b/com.b.M", board(p), 0 to 0)!!
        assertEquals("they change places", How.SWAPPED, q.move(s.id, 0, 0, board(q))!!.how)
    }

    @Test fun aTrayShowsAllItCanAndKeepsAPlaceForTheRest() {
        assertEquals(3 to 2, HomeFolder.places(170, 120, 54))
        assertEquals(1 to 1, HomeFolder.places(10, 10, 54))
        assertEquals(6, HomeFolder.direct(6, 6)); assertEquals(5, HomeFolder.direct(7, 6)); assertEquals(0, HomeFolder.direct(2, 1))
    }
}
