package com.bompotis.etesian.launcher

import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs

/**
 * A Home view (2026-12-22, owner): a grid that does not scroll, holding applications, folders and widgets wherever the
 * user puts them. One per Home card on the gesture deck ([GestureDeck.Type.HOME]), each with its own contents. This is
 * what it holds and the rules for changing it, as plain values (no Android: the unit tests use it as it is);
 * [HomePanePage] is the view.
 *
 * - Every item has a cell (column, row) and a size in cells; applications and shortcuts are one cell, widgets and folders any size.
 *   Two items never share a cell.
 * - Dropping an application on an application makes a folder of the two, on a folder puts it in. A Home view's
 *   folders are its own: nothing to do with the Applications view's.
 * - A drop on anything else that is in the way swaps the two when each fits where the other was; otherwise it is
 *   refused.
 * - An application that is not installed, or is hidden (Applications → Hidden applications), is kept and not shown;
 *   what is not shown holds no cell ([Board.live]). When it comes back and its cell was taken, it goes to the first
 *   free one ([fit]).
 * - An application or folder may have a swipe up and a swipe down of its own ([Item.up], [Item.down]); empty space
 *   has the two set in Etesian settings ([HomePaneSwipes]).
 *
 * Stored in the "home_panes" preferences, one JSON text per view ("pane_<variant>"):
 * `{"items":[{"id":"1","type":"app","col":0,"row":0,"app":"package/class","up":"torch"},
 * {"id":"2","type":"folder","col":1,"row":0,"name":"Games","apps":["package/class"]},
 * {"id":"3","type":"widget","col":0,"row":1,"cols":4,"rows":2,"widget":12},
 * {"id":"4","type":"shortcut","col":2,"row":0,"package":"package","shortcut":"id","name":"New tab"}]}`. Keys and item types this version
 * does not know are kept as they are.
 */
object HomePane {
    const val PREFS = "home_panes"
    private val KEY = Regex("pane_\\d+")
    fun key(variant: Int) = "pane_$variant"
    fun isKey(key: String) = KEY.matches(key)

    const val FOLDER_NAME = "Folder"
    /** A new folder's width and height in cells. */
    const val FOLDER_CELLS = 2

    fun load(ctx: android.content.Context, variant: Int): Pane =
        parse(ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).getString(key(variant), null))
    fun save(ctx: android.content.Context, variant: Int, pane: Pane) =
        ctx.getSharedPreferences(PREFS, android.content.Context.MODE_PRIVATE).edit().putString(key(variant), pane.serialise()).apply()

    enum class Kind(val id: String) { APP("app"), FOLDER("folder"), WIDGET("widget"), SHORTCUT("shortcut"), OTHER("");
        /** An icon: it may have swipes of its own. */
        val icon get() = this == APP || this == FOLDER || this == SHORTCUT
    }
    enum class Dir(val id: String, val title: String) { UP("up", "Swipe up"), DOWN("down", "Swipe down") }

    /** The grid a view has on this screen. */
    data class Grid(val cols: Int, val rows: Int)

    /**
     * One thing on a view. [app]: an application's component; [name] and [apps]: a folder's; [widget]: a widget's id,
     * with [pending] its provider while it waits for the user after a restore (as the Widgets views' cards do).
     * [pkg] and [shortcut]: a shortcut's application and its id there, [name] what it is called ([HomeShortcuts]).
     * [raw]: the item as it was read, with whatever else it holds.
     */
    data class Item(
        val id: String, val kind: Kind, val col: Int, val row: Int, val cols: Int = 1, val rows: Int = 1,
        val app: String? = null, val name: String? = null, val apps: List<String> = emptyList(),
        val widget: Int = -1, val pending: String? = null,
        val up: HomeTarget? = null, val down: HomeTarget? = null,
        val pkg: String? = null, val shortcut: String? = null,
        val raw: String = "{}",
    ) {
        val right get() = col + cols
        val bottom get() = row + rows
        fun overlaps(o: Item) = col < o.right && o.col < right && row < o.bottom && o.row < bottom
        fun covers(c: Int, r: Int) = c in col until right && r in row until bottom
        fun within(g: Grid) = col >= 0 && row >= 0 && right <= g.cols && bottom <= g.rows
        fun swipe(d: Dir) = if (d == Dir.UP) up else down

        internal fun json(): JSONObject = JSONObject(raw).also { o ->
            if (kind == Kind.OTHER) return@also
            fun set(k: String, v: Any?) { if (v == null) o.remove(k) else o.put(k, v) }
            o.put("id", id).put("type", kind.id).put("col", col).put("row", row)
            set("cols", cols.takeIf { it != 1 }); set("rows", rows.takeIf { it != 1 })
            set("app", app.takeIf { kind == Kind.APP })
            set("name", name.takeIf { kind == Kind.FOLDER || kind == Kind.SHORTCUT })
            set("package", pkg.takeIf { kind == Kind.SHORTCUT })
            set("shortcut", shortcut.takeIf { kind == Kind.SHORTCUT })
            set("apps", JSONArray(apps).takeIf { kind == Kind.FOLDER })
            set("widget", widget.takeIf { kind == Kind.WIDGET })
            set("pending", pending.takeIf { kind == Kind.WIDGET })
            // a swipe this version can't read (a later one's) is left as it is
            for ((k, t) in listOf("up" to up, "down" to down)) if (t != null || HomeTarget.of(o.optString(k)) != null) set(k, t?.id)
        }
    }

    /** What an edit looks at: the grid, and the items that hold cells (those shown). */
    class Board(val grid: Grid, val live: Set<String>)

    enum class How { MOVED, SWAPPED, FOLDER_MADE, FOLDER_ADDED }
    class Moved(val pane: Pane, val how: How)

    /** A view's contents. Every change gives a new one; one that breaks a rule gives null (refused). */
    data class Pane(val items: List<Item> = emptyList(), val raw: String = "{}") {
        fun item(id: String) = items.firstOrNull { it.id == id }
        fun serialise(): String = JSONObject(raw).put("items", JSONArray(items.map { it.json() })).toString()

        /** An id no item has. */
        fun newId(): String = ((items.mapNotNull { it.id.toLongOrNull() }.maxOrNull() ?: 0L) + 1).toString()

        private fun live(b: Board) = items.filter { it.id in b.live }
        private fun replace(i: Item) = copy(items = items.map { if (it.id == i.id) i else it })

        /** What holds the cell, of the items shown. */
        fun at(col: Int, row: Int, b: Board, except: String? = null) = live(b).firstOrNull { it.id != except && it.covers(col, row) }

        /** Whether [i] is inside the grid and on nothing ([except]: items that do not count). */
        fun free(i: Item, b: Board, except: Set<String> = emptySet()) =
            i.within(b.grid) && live(b).none { it.id != i.id && it.id !in except && it.overlaps(i) }

        /** The first place [cols] × [rows] fits, reading the grid as a page: left to right, top to bottom. */
        fun firstFree(cols: Int, rows: Int, b: Board): Pair<Int, Int>? {
            val probe = Item("", Kind.OTHER, 0, 0, cols, rows)
            for (r in 0..b.grid.rows - rows) for (c in 0..b.grid.cols - cols)
                if (free(probe.copy(col = c, row = r), b)) return c to r
            return null
        }

        /** Where [cols] × [rows] goes when the user asked for the cell [near]: over it, else the next free place after it. */
        private fun place(cols: Int, rows: Int, b: Board, near: Pair<Int, Int>?): Pair<Int, Int>? {
            if (near == null) return firstFree(cols, rows, b)
            val probe = Item("", Kind.OTHER, 0, 0, cols, rows)
            for (r in 0 until rows) for (c in 0 until cols) {
                val at = probe.copy(col = near.first - c, row = near.second - r)
                if (free(at, b)) return at.col to at.row
            }
            for (n in near.second * b.grid.cols + near.first until b.grid.rows * b.grid.cols) {
                val at = probe.copy(col = n % b.grid.cols, row = n / b.grid.cols)
                if (free(at, b)) return at.col to at.row
            }
            return firstFree(cols, rows, b)
        }

        /**
         * [i] added at the first place it fits, or at the cell [near] (its own cell is ignored; a widget wider or
         * taller than the grid is cut to it). Null: no room.
         */
        fun add(i: Item, b: Board, near: Pair<Int, Int>? = null): Pane? {
            val cols = i.cols.coerceIn(1, b.grid.cols); val rows = i.rows.coerceIn(1, b.grid.rows)
            val (c, r) = place(cols, rows, b, near) ?: return null
            return copy(items = items + i.copy(col = c, row = r, cols = cols, rows = rows))
        }

        fun addApp(component: String, b: Board, near: Pair<Int, Int>? = null) = add(Item(newId(), Kind.APP, 0, 0, app = component), b, near)
        /** A new folder is [FOLDER_CELLS] cells wide and tall, its applications in reach; where that has no room, an icon. */
        fun addFolder(b: Board, name: String = FOLDER_NAME, apps: List<String> = emptyList(), near: Pair<Int, Int>? = null): Pane? {
            val f = Item(newId(), Kind.FOLDER, 0, 0, FOLDER_CELLS, FOLDER_CELLS, name = name, apps = apps)
            return add(f, b, near) ?: add(f.copy(cols = 1, rows = 1), b, near)
        }
        fun addWidget(widget: Int, cols: Int, rows: Int, b: Board, near: Pair<Int, Int>? = null) =
            add(Item(newId(), Kind.WIDGET, 0, 0, cols, rows, widget = widget), b, near)
        fun addShortcut(pkg: String, shortcut: String, name: String, b: Board, near: Pair<Int, Int>? = null) =
            add(Item(newId(), Kind.SHORTCUT, 0, 0, name = name, pkg = pkg, shortcut = shortcut), b, near)

        /** [folder] at [cells] × [cells], where it is or as near as it can be. Null: no room. */
        fun sized(folder: String, cells: Int, b: Board): Pane? {
            val f = item(folder) ?: return null
            for (sy in listOf(1, -1)) for (sx in listOf(1, -1)) resize(folder, cells, cells, sx, sy, b)?.let { return it }
            val rest = Board(b.grid, b.live - folder)
            val (c, r) = place(cells, cells, rest, f.col to f.row) ?: return null
            return replace(f.copy(col = c, row = r, cols = cells, rows = cells))
        }

        /** What [folder] holds. */
        fun withApps(folder: String, apps: List<String>): Pane =
            item(folder)?.takeIf { it.kind == Kind.FOLDER }?.let { replace(it.copy(apps = apps.distinct())) } ?: this

        fun remove(id: String) = copy(items = items.filter { it.id != id })

        /**
         * [id] dropped with its top left cell at ([col], [row]). An empty place: it moves. An application on an
         * application: the two become a folder there; on a folder: it goes in. On one other item: they swap when each
         * fits where the other was. Anything else is refused (null).
         */
        fun move(id: String, col: Int, row: Int, b: Board): Moved? {
            val it = item(id) ?: return null
            val to = it.copy(col = col, row = row)
            if (!to.within(b.grid)) return null
            val hit = live(b).filter { o -> o.id != id && o.overlaps(to) }
            if (hit.isEmpty()) return Moved(replace(to), How.MOVED)
            val t = hit.singleOrNull() ?: return null
            if (it.kind == Kind.APP && t.kind == Kind.FOLDER)
                return Moved(remove(id).replace(t.copy(apps = (t.apps + it.app!!).distinct())), How.FOLDER_ADDED)
            if (it.kind == Kind.APP && t.kind == Kind.APP) {
                val folder = Item(newId(), Kind.FOLDER, t.col, t.row, name = FOLDER_NAME, apps = listOf(t.app!!, it.app!!))
                return Moved(copy(items = items.mapNotNull { o -> if (o.id == id) null else if (o.id == t.id) folder else o }), How.FOLDER_MADE)
            }
            val back = t.copy(col = it.col, row = it.row)
            if (back.overlaps(to) || !free(back, b, setOf(id))) return null
            return Moved(replace(to).replace(back), How.SWAPPED)
        }

        /**
         * [id] at [cols] × [rows]. [sx], [sy]: the corner pulled (-1: the left, the top), so the opposite one stays
         * where it is. Null when it would leave the grid or cover something.
         */
        fun resize(id: String, cols: Int, rows: Int, sx: Int, sy: Int, b: Board): Pane? {
            val it = item(id) ?: return null
            if (cols < 1 || rows < 1) return null
            val to = it.copy(col = if (sx < 0) it.right - cols else it.col, row = if (sy < 0) it.bottom - rows else it.row, cols = cols, rows = rows)
            return if (free(to, b)) replace(to) else null
        }

        fun rename(folder: String, name: String): Pane {
            val f = item(folder)?.takeIf { it.kind == Kind.FOLDER } ?: return this
            return replace(f.copy(name = name.trim().ifEmpty { FOLDER_NAME }))
        }

        /** [component] out of [folder] and off the view. */
        fun dropFromFolder(folder: String, component: String): Pane {
            val f = item(folder)?.takeIf { it.kind == Kind.FOLDER } ?: return this
            return replace(f.copy(apps = f.apps - component))
        }

        /** [component] out of [folder], on to the first free cell. Null: no room. */
        fun takeOut(folder: String, component: String, b: Board): Pane? {
            val f = item(folder)?.takeIf { it.kind == Kind.FOLDER && component in it.apps } ?: return null
            return dropFromFolder(f.id, component).addApp(component, b)
        }

        fun withSwipe(id: String, d: Dir, t: HomeTarget?): Pane {
            val it = item(id)?.takeIf { it.kind.icon } ?: return this
            return replace(if (d == Dir.UP) it.copy(up = t) else it.copy(down = t))
        }

        /** The items as the view shows them ([fit]) become the stored ones: what the user sees is what an edit starts from. */
        fun placed(shown: List<Item>): Pane = shown.associateBy { it.id }.let { m -> copy(items = items.map { m[it.id] ?: it }) }
    }

    fun parse(s: String?): Pane = runCatching {
        val o = JSONObject(s.orEmpty().ifEmpty { "{}" })
        val a = o.optJSONArray("items") ?: JSONArray()
        o.remove("items")
        val seen = HashSet<String>()
        val items = List(a.length()) { a.optJSONObject(it) }.filterNotNull().mapIndexed { n, i ->
            val kind = Kind.entries.firstOrNull { it != Kind.OTHER && it.id == i.optString("type") } ?: Kind.OTHER
            // an id is the item's own: one without, or with another's, gets one here
            val id = i.optString("id").takeIf { it.isNotEmpty() && seen.add(it) } ?: "x$n".also { seen += it }
            Item(
                id, kind, i.optInt("col", 0).coerceAtLeast(0), i.optInt("row", 0).coerceAtLeast(0),
                i.optInt("cols", 1).coerceAtLeast(1), i.optInt("rows", 1).coerceAtLeast(1),
                app = i.optString("app").takeIf { it.isNotEmpty() },
                name = i.optString("name").takeIf { it.isNotEmpty() } ?: FOLDER_NAME.takeIf { kind == Kind.FOLDER },
                apps = i.optJSONArray("apps")?.let { l -> List(l.length()) { l.optString(it) }.filter { it.isNotEmpty() } }.orEmpty(),
                widget = i.optInt("widget", -1), pending = i.optString("pending").takeIf { it.isNotEmpty() },
                up = HomeTarget.of(i.optString("up")), down = HomeTarget.of(i.optString("down")),
                pkg = i.optString("package").takeIf { it.isNotEmpty() }, shortcut = i.optString("shortcut").takeIf { it.isNotEmpty() },
                raw = i.toString(),
            )
        }
        // an application with no component, a widget with no id: nothing this version can show or move
        Pane(items.map { if ((it.kind == Kind.APP && it.app == null) || (it.kind == Kind.WIDGET && it.widget < 0) ||
            (it.kind == Kind.SHORTCUT && (it.pkg == null || it.shortcut == null))) it.copy(kind = Kind.OTHER) else it }, o.toString())
    }.getOrDefault(Pane())

    /**
     * Where [items] (those to show, in their stored order) go on [grid]: each in its own place when that is inside the
     * grid and free; then the others (the grid got smaller, or an application came back to a cell since taken) in the
     * first place they fit. What has no room is left out, and stays as stored.
     */
    fun fit(items: List<Item>, grid: Grid): List<Item> {
        val cut = items.filter { it.kind != Kind.OTHER }.map { it.copy(cols = it.cols.coerceAtMost(grid.cols), rows = it.rows.coerceAtMost(grid.rows)) }
        val kept = ArrayList<Item>()
        val late = ArrayList<Item>()
        for (i in cut) if (i.within(grid) && kept.none { it.overlaps(i) }) kept += i else late += i
        for (i in late) {
            val b = Board(grid, kept.map { it.id }.toSet())
            Pane(kept).firstFree(i.cols, i.rows, b)?.let { (c, r) -> kept += i.copy(col = c, row = r) }
        }
        val order = items.withIndex().associate { it.value.id to it.index }
        return kept.sortedBy { order[it.id] }
    }

    /**
     * The swipe one finger has made since it came down, [dx] and [dy] away: up or down once it has gone far enough
     * and mostly that way. Null: not one (yet); sideways is the views' own swipe.
     */
    fun swipeOf(dx: Float, dy: Float, density: Float): Dir? {
        if (abs(dy) < HomeTouch.SWIPE_DP * density || abs(dy) < abs(dx) * 1.3f) return null
        return if (dy < 0) Dir.UP else Dir.DOWN
    }

    /**
     * What a swipe that began on [item] (null: on empty space) does: an application's or folder's own, empty space's
     * [empty]. A widget keeps its touches; an icon with nothing set does nothing (never empty space's).
     */
    fun target(item: Item?, d: Dir, empty: Map<Dir, HomeTarget>): HomeTarget? = when {
        item == null -> empty[d]
        item.kind.icon -> item.swipe(d)
        else -> null
    }
}

/**
 * One finger's swipe up and swipe down on a Home view's empty space (Etesian settings → Home screen and gestures):
 * each does one [HomeTarget] or nothing (the default), on every Home view. Stored as [HomeGestures] is: "up=…,down=…".
 */
object HomePaneSwipes {
    const val KEY = "home_pane_swipes"

    fun parse(s: String?): Map<HomePane.Dir, HomeTarget> = HomeTarget.parseMap(s).mapNotNull { (k, v) ->
        (HomePane.Dir.entries.firstOrNull { it.id == k } ?: return@mapNotNull null) to v
    }.toMap()

    fun serialise(m: Map<HomePane.Dir, HomeTarget>) = HomeTarget.serialiseMap(m.mapKeys { it.key.id })

    /** What is set, without the actions this install cannot do ([Offered.target]). */
    fun all(ctx: android.content.Context) = Capabilities.of(ctx).let { c -> parse(Prefs.of(ctx).getString(KEY, null)).filterValues { Offered.target(c, it) != null } }
    fun get(ctx: android.content.Context, d: HomePane.Dir): HomeTarget? = all(ctx)[d]

    fun set(ctx: android.content.Context, d: HomePane.Dir, t: HomeTarget?) {
        val m = all(ctx).toMutableMap()
        if (t == null) m.remove(d) else m[d] = t
        Prefs.of(ctx).edit().putString(KEY, serialise(m)).apply()
    }
}
