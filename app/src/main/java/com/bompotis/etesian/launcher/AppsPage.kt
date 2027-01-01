package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.text.Editable
import android.text.TextWatcher
import android.view.KeyEvent
import android.view.ViewConfiguration
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.UserHandle
import android.text.TextUtils
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import android.widget.GridLayout

/**
 * The Applications view: a 4-column grid of N9-shaped icons on black, with N9 folders.
 * Long-press (an icon or empty space) is edit mode: icons dim, uninstallable apps get the red ✕,
 * icons can be dragged (held over a folder they go in, onto the row of pinned applications they are pinned), a tap on an
 * application shows what can be done with it,
 * and the Done / New folder bar shows.
 */
@SuppressLint("ViewConstructor")
class AppsPage(context: Context, private val over: Over? = null) : FrameLayout(context), HomePage {

    /**
     * The view this one is only the search of ([SwitcherPage]): the bar and the results lie over it, and there is no
     * grid, row or edit mode of its own. It passes its touches on for the pull ([pullIntercept], [pullTouch]).
     */
    interface Over {
        /** Room the bar takes from the view: above it from the top of the screen, below it from the bottom. */
        fun room(top: Int, bottom: Int)
        /** The results are over the view, or gone again. */
        fun covered(on: Boolean)
        /** The view shows only what [query] finds in it, null for all of it: a search for open applications and nothing else. */
        fun filtered(query: String?)
        /** Opens the first of those. */
        fun openFirst()
        /** How far the pull has moved the view down. */
        fun pulled(y: Float, back: Boolean)
        /** Whether a pull may start: at the top of the view, with nothing being edited. */
        val pullable: Boolean
        val editing: Boolean
        /** What stands at the bottom, that the bar has to stay above. */
        val foot: Int
    }

    private val list = RecyclerView(context)
    private val adapter = Adapter()
    private var items = mutableListOf<GridEntry>()
    private var editMode = false
    /** Applications → Hidden applications: out of the grid and its folders; a search finds them only when asked to. */
    private var hiddenApps: List<AppInfo> = emptyList()
    /** The per-application choices the grid was last built from ([gridState]). */
    private var builtFrom = ""
    private fun gridState() = AppRepository.hiddenStored(context) + "\u0001" + AppRepository.customStored(context) +
        "\u0001" + Prefs.themedIcons(context) + "\u0001" + Prefs.appOrder(context)
    /** Applications → Order: the user's own (dragging moves things and is saved), or one the launcher keeps. */
    private var order = Prefs.appOrder(context)
    private val ownOrder get() = AppTweaks.ownOrder(order)

    /** [entries] (in the user's own order) in the chosen order; the private space stays last. */
    private fun inOrder(entries: List<GridEntry>): MutableList<GridEntry> {
        if (ownOrder) return entries.toMutableList()
        val usage = AppRepository.usage
        fun used(a: AppInfo) = usage.used(a.component.flattenToString())
        fun opened(a: AppInfo) = usage.opened(a.component.flattenToString())
        val (private, rest) = entries.partition { (it as? GridEntry.Folder)?.private == true }
        return (AppTweaks.ordered(rest.map { e ->
            when (e) {
                is GridEntry.App -> AppTweaks.Ranked<GridEntry>(e, e.label, used(e.app), e.app.installed, opened(e.app))
                is GridEntry.Folder -> AppTweaks.Ranked<GridEntry>(e, e.label, e.apps.maxOfOrNull { used(it) } ?: 0L, e.apps.maxOfOrNull { it.installed } ?: 0L,
                    e.apps.maxOfOrNull { opened(it) } ?: 0L)
            }
        }, order) + private).toMutableList()
    }

    // ---- notification badges (Applications → Notification badges, [Badges]) ----
    private var noteMode = Prefs.noteBadges(context)
    private var noteCounts = EventsStore.counts
    private val me = android.os.Process.myUserHandle()
    private fun noteCount(app: AppInfo) = if (app.user == me) noteCounts[app.component.packageName] ?: 0 else 0
    /** What the badge on [e] counts; nothing in edit mode, where the corner is the ✕'s. A folder: its applications' together. */
    private fun noteCount(e: GridEntry) = when {
        editMode -> 0
        e is GridEntry.App -> noteCount(e.app)
        e is GridEntry.Folder && !e.private -> Badges.folder(noteCounts, e.apps.filter { it.user == me }.map { it.component.packageName })
        else -> 0
    }
    private val notesChanged: () -> Unit = {
        val now = EventsStore.counts
        if (now != noteCounts) { noteCounts = now; if (noteMode != Badges.OFF) showNotes() }
    }
    private fun showNotes() { adapter.notifyItemRangeChanged(0, rows.size, "note"); row?.notes() }

    // ---- the row that stays in view (Applications → Row of applications, [AppsRow]) ----
    private var row: AppsRow? = null
    private var rowAt = AppsRow.OFF
    private val rowOwner = object : AppsRow.Owner {
        override fun launch(app: AppInfo, from: View) = this@AppsPage.launch(app, from)
        override fun hold(app: AppInfo, cell: View) {
            if (searching) return
            if (appMenus) appMenu(app, cell, null) else { N9Sounds.longPress(cell); setEditMode(true) }
        }
        override fun note(app: AppInfo) = noteCount(app)
        override fun changed() { bindRow(); layoutSearch() }
        override fun edit() { if (!searching) setEditMode(true) }
        override fun menu(app: AppInfo) = editMenu(app)
    }

    /** The row as the settings have it now, with its applications; not on a desktop, whose dock is that already. */
    private fun bindRow() {
        val at = if (over != null || DeskMotion.isDesk(context)) AppsRow.OFF else Prefs.appsRow(context)
        if (at != rowAt) {
            rowAt = at
            row?.let(::removeView)
            row = if (at == AppsRow.OFF) null else AppsRow(context, at == AppsRow.TOP, rowOwner).also { r ->
                addView(r, indexOfChild(searchBar), LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
            }
        }
        val r = row ?: return
        val shows = Prefs.appsRowShows(context)
        val room = grid.spanCount * if (landscape) 1 else Prefs.appsRowLines(context)
        val usage = AppRepository.usage
        val all = AppRepository.apps.filterNot { a -> hiddenApps.any { it.component == a.component } }
        val apps = AppsRow.pick(all, shows, AppsRow.pinned(context), room, { it.component.flattenToString() },
            { usage.used(it.component.flattenToString()) }, { usage.opened(it.component.flattenToString()) })
        r.bind(apps, shows == AppsRow.PINNED, room, AppsRow.Look(grid.spanCount, dp(iconDp.toFloat()),
            AppTweaks.nameSizeSp(grid.spanCount, nameSize), showNames, noteMode), editMode)
    }

    // ---- the hold menu (Applications → Shortcuts on long press, [AppMenu]) ----
    private var appMenus = Prefs.appMenus(context)
    /** The cell held with its menu open while the finger is still down: moving on from there is edit mode's drag. */
    private var menuHold: RecyclerView.ViewHolder? = null
    private var menuDialog: android.app.Dialog? = null
    private var touchX = 0f
    private var touchY = 0f
    private var touchDownY = 0f
    private var holdX = 0f
    private var holdY = 0f

    /** A hold on [app]'s [cell]: its menu. [held]: its cell in the grid, which the same finger may still drag. */
    private fun appMenu(app: AppInfo, cell: View, held: RecyclerView.ViewHolder?) {
        N9Sounds.longPress(cell)
        menuHold = held; holdX = touchX; holdY = touchY
        // The finger is still down: the views beside this one, and the pull to search, leave it alone.
        if (held != null) requestDisallowInterceptTouchEvent(true)
        menuDialog?.dismiss()
        menuDialog = showAppMenu(context, app, cell, edit = if (app.user == me) ({ edit(app) }) else null,
            home = if (app.user == me && HomeAdd.views(context).isNotEmpty()) ({ HomeAdd.app(context, app.component.flattenToString()) }) else null, editHome = { setEditMode(true) })
    }

    /** The finger that opened a menu moves on: the menu goes, and the icon is dragged in edit mode as a hold always did. */
    private fun menuTouch(e: MotionEvent) {
        touchX = e.x; touchY = e.y
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { touchDownY = e.y; menuHold = null }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> menuHold = null
            MotionEvent.ACTION_MOVE -> {
                val h = menuHold ?: return
                // Also before the list would take the same movement for a scroll (its own slop, from where the finger came down).
                if (abs(e.x - holdX) <= slop && abs(e.y - holdY) <= slop && abs(e.y - touchDownY) <= slop) return
                menuHold = null
                menuDialog?.dismiss(); menuDialog = null
                setEditMode(true)
                if (openFolder == null) touchHelper.startDrag(h)
            }
        }
    }

    /** Whether an application's icon (in the grid, or in the open folder) is at this place of the list. */
    private fun appAt(e: MotionEvent): Boolean {
        val child = list.findChildViewUnder(e.x, e.y) ?: return false
        return when (val h = list.getChildViewHolder(child)) {
            is Holder -> rows.getOrNull(h.bindingAdapterPosition) is GridEntry.App
            is PanelHolder -> h.panel.appAt(e.rawX, e.rawY)
            else -> false
        }
    }

    /** Edit mode: a tap on [app] shows what can be done with it. [folder]: the open folder it is in. */
    private fun editMenu(app: AppInfo, folder: GridEntry.Folder? = null) {
        val own = app.user == me
        val r = row?.takeIf { it.takes && own }
        val key = app.component.flattenToString()
        N9Sheet.show(context, listOfNotNull(
            r?.let {
                if (key in AppsRow.pinned(context)) N9Sheet.Item("Unpin", "Out of the row that stays in view") {
                    AppsRow.setPinned(context, AppsRow.pinned(context) - key); rowOwner.changed()
                } else N9Sheet.Item("Pin", "In the row that stays in view") { if (!it.pin(app)) rowFull() }
            },
            folder?.let { f -> N9Sheet.Item("Take out of the folder") { takeOut(f, app) } },
            if (own) N9Sheet.Item("Edit", "Its name and icon") { edit(app) } else null,
            if (own && HomeAdd.views(context).isNotEmpty()) N9Sheet.Item("Add to Home view") { HomeAdd.app(context, key) } else null,
            N9Sheet.Item("App info") { runCatching { launcherApps.startAppDetailsActivity(app.component, app.user, null, null) } },
            if (app.removable) N9Sheet.Item("Uninstall") { uninstall(app) } else null,
        ), title = app.label, label = "Application menu")
    }

    private fun rowFull() = android.widget.Toast.makeText(context, "The row is full: take one out first", android.widget.Toast.LENGTH_SHORT).show()

    // ---- an icon being dragged: over a folder, over the row ----
    /** The dragged application, drawn above everything once it leaves the list on its way to the row. */
    private val ghost = ImageView(context).apply { visibility = GONE }
    /** The dragged icon is over the row of pinned applications; dropped there, it is pinned. */
    private var overRow = false
    /** The middle of the dragged icon, in the list. */
    private var dropX = 0f
    private var dropY = 0f
    /** The grid as it was before the drag: pinning an application does not move it in the grid. */
    private var beforeDrag: List<GridEntry>? = null
    /** The drag ended under the finger (it went into a folder): the rest of the touch does nothing. */
    private var spent = false
    private val intoFolder = Runnable {
        if (hoverFolder == null) return@Runnable
        performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        val now = android.os.SystemClock.uptimeMillis()
        val end = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, touchX, touchY, 0)
        super.dispatchTouchEvent(end)
        end.recycle()
        spent = true
    }

    /** The folder under the middle of the dragged [cell]. */
    private fun folderUnder(cell: View): Pair<View, GridEntry.Folder>? {
        val cx = cell.x + cell.width / 2f; val cy = cell.y + cell.height / 2f
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child === cell || cx < child.left || cx > child.right || cy < child.top || cy > child.bottom) continue
            val e = items.getOrNull(list.getChildAdapterPosition(child)) as? GridEntry.Folder ?: continue
            if (!e.private) return child to e
        }
        return null
    }

    /** Whether the middle of the dragged [cell] has left the list on the side of the row that takes it. */
    private fun rowUnder(cell: View): Boolean {
        // The row knows an application by its name only: another profile's copy cannot be pinned.
        if ((items.getOrNull(list.getChildAdapterPosition(cell)) as? GridEntry.App)?.app?.user != me) return false
        val r = row?.takeIf { it.takes && it.visibility == VISIBLE } ?: return false
        val cy = list.top + cell.y + cell.height / 2f
        return if (rowAt == AppsRow.TOP) cy < r.bottom else cy > r.top
    }

    private fun showGhost(h: Holder, app: AppInfo) {
        val cell = h.root
        val out = row?.takes == true && (cell.y < 0 || cell.y + cell.height > list.height)
        if (out) {
            if (ghost.visibility != VISIBLE) {
                ghost.setImageBitmap(app.icon)
                val s = (h.icon.width * DRAG_SCALE).toInt()
                ghost.layoutParams = LayoutParams(s, s)
                ghost.visibility = VISIBLE
            }
            val at = IntArray(2); val me = IntArray(2)
            h.icon.getLocationOnScreen(at); getLocationOnScreen(me)
            ghost.translationX = (at[0] - me[0]).toFloat(); ghost.translationY = (at[1] - me[1]).toFloat()
        } else ghost.visibility = GONE
        h.icon.visibility = if (out) INVISIBLE else VISIBLE
        h.label.alpha = if (out) 0f else 1f
    }

    /** The folder shown open under its row, if any. */
    private var openFolder: GridEntry.Folder? = null
    /** The folder an application being dragged is over (it goes in when dropped). */
    private var hoverFolder: GridEntry.Folder? = null
    private val launcherApps = context.getSystemService(LauncherApps::class.java)

    // ---- grid settings ----
    private val grid = GridLayoutManager(context, Prefs.gridColumns(context))
    private var rowsPerScreen = Prefs.gridRows(context)
    private var iconDp = Prefs.iconSizeDp(context)
    /** Applications → Application names, Name size. A search always shows the names: they are what it finds. */
    private var showNames = Prefs.appNames(context)
    private var nameSize = Prefs.appNameSize(context)
    private val namesShown get() = showNames || (searching && query.isNotEmpty())
    private var lastListHeight = 0
    /** The grid the settings ask for, in portrait; landscape fits more columns and fewer rows to the same cells. */
    private var baseCols = Prefs.gridColumns(context)
    private var baseRows = Prefs.gridRows(context)
    private var landscape = false

    /** Landscape (2026-11-22): the same cell size turned sideways, so icons keep their size and nothing stretches. */
    @SuppressLint("NotifyDataSetChanged")
    private fun fitGrid() {
        val w = width; val h = height
        landscape = w > h && h > 0
        val cols = if (landscape) (baseCols * w.toFloat() / h).toInt().coerceIn(baseCols, 12) else baseCols
        val rows = if (landscape && baseRows > 0) (baseRows * h.toFloat() / w).toInt().coerceAtLeast(2) else baseRows
        if (cols != grid.spanCount || rows != rowsPerScreen) {
            grid.spanCount = cols; rowsPerScreen = rows; lastListHeight = 0
            adapter.notifyDataSetChanged()
            bindRow()
        }
        layoutSearch()
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        if ((w > h) != (ow > oh) || ow == 0) post { fitGrid() }
    }

    /** Fixed row height when a rows-per-screen count is set, else wrap content. */
    private fun rowHeight(): Int {
        if (rowsPerScreen <= 0) return ViewGroup.LayoutParams.WRAP_CONTENT
        val h = list.height - list.paddingTop - list.paddingBottom
        return if (h > 0) h / rowsPerScreen else ViewGroup.LayoutParams.WRAP_CONTENT
    }

    // ---- search state ----
    private var searchEnabled = false
    private var searchAtTop = true
    /** The bar is there also when nothing is searched. */
    private var searchAlways = false
    private var searching = false
    private var query = ""
    private var filtered: List<GridEntry> = emptyList()
    /** What the grid shows: everything, or the search results (folders' apps included). */
    private val shown: List<GridEntry> get() = if (searching && query.isNotEmpty()) filtered else if (over != null) emptyList() else items

    /** What this search finds ([SearchFinds]). */
    private var finds: Set<String> = emptySet()
    /** Over the task list, and nothing but open applications to find: the list's own cards are the results. */
    private val cardsAlone get() = over != null && finds == setOf(SearchFinds.OPEN)
    /** The open applications found, and where they show: at the bottom, under the other results. */
    private var openFound: List<RunningApps.Entry> = emptyList()
    private val openRow = OpenMatches(context) { closeSearch() }
    private val tasksChanged: () -> Unit = { if (searching && query.isNotEmpty()) { findOpen(); showFound(); layoutSearch() } }

    /** The results' sections in the user's order, those this search finds; from the bottom up ([up]); shortcuts as icons ([small]), and the icons' size. */
    private var sections: List<String> = emptyList()
    private var up = false
    private var small = false
    private var iconSize: Int? = null
    private val tileSize get() = iconSize ?: FoundTilesView.DEFAULT
    /** Last in the order, the open applications stay in view at the results' far end; elsewhere they are a row among them. */
    private val openPinned get() = sections.lastOrNull() == SearchFinds.OPEN
    private fun findOpen() {
        openFound = if (!searching || query.isEmpty() || cardsAlone || SearchFinds.OPEN !in finds) emptyList() else {
            val own = RunningApps.panes.values
            OpenMatches.matching(RunningApps.entries.filter { it.taskId !in own || it.taskId < 0 }, query) { it.title }
        }
        openRow.show(if (openPinned) openFound else emptyList())
    }
    /** A menu's choice changed what there is to find: search again once it is done and this view is back in front. */
    private var again = false
    override fun onWindowFocusChanged(has: Boolean) {
        super.onWindowFocusChanged(has)
        if (has && again) { again = false; if (searching) filter(query) }
    }

    /** Glance's results for the query, by the source that found them, when it is installed. */
    private val got = HashMap<String, List<Glance.Result>>()
    /** Glance's sources that have not answered this query yet. */
    private val awaited = HashSet<String>()
    /** Everything found, as the list shows it: applications, headings, rows, lines of icons. */
    private var found: List<Any> = emptyList()
    private var everythingSeq = 0
    // Several at once: a search still waiting on the web never queues the next letter's.
    private val glanceIo = java.util.concurrent.Executors.newCachedThreadPool()
    private class GlanceHeading(val title: String)

    /** The adapter's rows: [shown], with the open folder's panel after the folder's row. */
    private val rows: List<Any> get() {
        val s = shown
        if (searching && query.isNotEmpty()) return found
        val f = openFolder ?: return s
        val i = s.indexOf(f)
        if (i < 0) return s
        val cols = grid.spanCount
        val end = min(s.size, (i / cols + 1) * cols)
        return s.subList(0, end) + listOf(PANEL) + s.subList(end, s.size)
    }
    private var insetTop = 0
    private var insetSide = 0 to 0
    private var insetBottom = 0
    private var imeInset = 0
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private val pullThreshold = dp(110f)
    private var pullDownX = 0f
    private var pullDownY = 0f
    private var pulling = false
    private var fingers = 1
    private var pull = 0f

    private val pullHint = TextView(context).apply {
        setTextColor(N9.TEXT_SECONDARY)
        textSize = 14f
        typeface = N9.FONT
        gravity = Gravity.CENTER
        alpha = 0f
    }

    private val searchBar = EditText(context).apply {
        hint = "Search applications"
        setHintTextColor(N9.TEXT_SECONDARY)
        setTextColor(N9.TEXT)
        textSize = 17f
        typeface = N9.FONT
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_GO or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density)  // N9 field: squircle-half ends
        visibility = GONE
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) { filter(e?.toString().orEmpty()) }
        })
        // Always there: touching it starts the search.
        setOnFocusChangeListener { _, has -> if (has && searchAlways && !searching) openSearch() }
        setOnEditorActionListener { _, action, event ->
            val go = action == EditorInfo.IME_ACTION_GO || event?.keyCode == KeyEvent.KEYCODE_ENTER
            if (go && (event == null || event.action == KeyEvent.ACTION_DOWN) && query.isNotEmpty()) enter()
            go
        }
    }

    /** Enter was pressed and waits for the results of what was just typed. */
    private var entered = false
    private var typedAt = 0L
    private val openTop = Runnable { openTop() }

    /**
     * Enter opens the top result, whatever it is, in the order the user has the sections in. Typed faster than Glance answers, it waits a moment, so that what is on the phone
     * comes before the web, and a slow source holds nothing up.
     */
    private fun enter() {
        entered = true
        openTop()
    }

    private fun openTop() {
        if (!entered || !searching) return
        removeCallbacks(openTop)
        if (cardsAlone) { entered = false; over?.openFirst(); return }
        val wait = ENTER_WAIT_MS - (android.os.SystemClock.uptimeMillis() - typedAt)
        val app = (shown.firstOrNull() as? GridEntry.App)?.app
        // not a row that asks the user to allow more
        fun result(id: String) = kindOf(id)?.let { got[it] }?.firstOrNull { !it.all.getBoolean("asks") }
        val top = SearchFinds.top(sections, { id -> when (id) {
            SearchFinds.APPS -> app != null
            SearchFinds.OPEN -> openFound.isNotEmpty()
            else -> result(id) != null
        } }, { kindOf(it) in awaited }, wait > 0)
        when (top) {
            SearchFinds.WAIT -> { postDelayed(openTop, wait); return }
            null -> if (awaited.isNotEmpty()) return   // the next answer comes back here
            SearchFinds.APPS -> { entered = false; launch(app!!, list.findViewHolderForAdapterPosition(found.indexOf(shown.first()))?.itemView ?: list); return }
            SearchFinds.OPEN -> { openTask(context, openFound.first()); closeSearch() }
            else -> if (Glance.open(context, result(top)!!.open)) closeSearch()
        }
        entered = false
    }

    private fun kindOf(id: String) = SearchFinds.ALL.first { it.id == id }.kinds.firstOrNull()

    /** Puts what was found in the order the user has the sections in. From the bottom up a heading comes after what stands under it. */
    private fun findings(): List<Any> {
        if (!searching || query.isEmpty() || cardsAlone) return emptyList()
        val columns = tileColumns
        fun lines(tiles: List<FoundTile>) = tiles.chunked(columns).map { FoundLine(it) }
        val out = mutableListOf<Any>()
        fun part(title: String, rows: List<Any>) {
            if (rows.isEmpty()) return
            if (up) { out.addAll(rows); out.add(GlanceHeading(title)) } else { out.add(GlanceHeading(title)); out.addAll(rows) }
        }
        for (id in sections) when (id) {
            SearchFinds.APPS -> {
                // on a desktop an application is dragged out of the grid: it keeps its cells
                val rows = if (iconSize == null || dragOut != null) shown else lines(shown.filterIsInstance<GridEntry.App>().map { e ->
                    FoundTile(e.label, e.label, { e.app.icon }, { v -> launch(e.app, v) }, { v -> foundMenu(e.app, v) }) })
                if (out.isEmpty()) out.addAll(rows) else part("Applications", rows)
            }
            SearchFinds.OPEN -> if (!openPinned && openFound.isNotEmpty()) out.add(OPEN_ROW)
            else -> got[kindOf(id)].orEmpty().groupBy { it.section }.forEach { (title, rs) ->
                val icons = id == "inapps" || (small && id == "shortcuts")
                part(title, if (!icons) rs else lines(rs.map { r ->
                    FoundTile(r.title, "glance:${r.kind.lowercase()}:${r.title}", { AppRepository.iconFor(context, r.pkg) },
                        { if (Glance.open(context, r.open)) closeSearch() }, { v -> N9Sounds.longPress(v); resultMenu(r) }) }))
            }
        }
        return out
    }

    private val tileColumns get() = FoundTilesView.columns(context, (list.width.takeIf { it > 0 } ?: resources.displayMetrics.widthPixels) - list.paddingLeft - list.paddingRight, tileSize)

    @SuppressLint("NotifyDataSetChanged")
    private fun showFound() {
        found = findings()
        grid.reverseLayout = up && searching && query.isNotEmpty()
        adapter.notifyDataSetChanged()
    }

    private val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT, 0
    ) {
        override fun isLongPressDragEnabled() = false
        override fun onMove(rv: RecyclerView, from: RecyclerView.ViewHolder, to: RecyclerView.ViewHolder): Boolean {
            val f = from.bindingAdapterPosition
            val t = to.bindingAdapterPosition
            if (f !in items.indices || t !in items.indices) return false
            if (rowUnder(from.itemView)) return false
            // An order the launcher keeps: nothing moves aside (an application can still be dropped on a folder).
            if (!ownOrder) return false
            // A folder never makes way for an application: held over it, that goes in (intoFolder, clearView).
            val app = items[f] is GridEntry.App
            if (app && (items[t] is GridEntry.Folder || folderUnder(from.itemView) != null)) return false
            // The private space stays last.
            if ((items[t] as? GridEntry.Folder)?.private == true || (items[f] as? GridEntry.Folder)?.private == true) return false
            val moves = AppTweaks.carry(f, t) { app && items[it] is GridEntry.Folder }
            moves.forEach { (a, b) -> items.add(b, items.removeAt(a)); adapter.notifyItemMoved(a, b) }
            return true
        }
        override fun onSwiped(vh: RecyclerView.ViewHolder, direction: Int) {}
        override fun onSelectedChanged(vh: RecyclerView.ViewHolder?, state: Int) {
            super.onSelectedChanged(vh, state)
            if (vh != null) beforeDrag = items.toList() else removeCallbacks(intoFolder)
            vh?.itemView?.animate()?.scaleX(DRAG_SCALE)?.scaleY(DRAG_SCALE)?.alpha(0.85f)?.setDuration(120)?.start()
        }
        /** Into a folder or the row there is no way back to fly. */
        override fun getAnimationDuration(rv: RecyclerView, type: Int, dx: Float, dy: Float) =
            if (hoverFolder != null || overRow) 0L else super.getAnimationDuration(rv, type, dx, dy)
        /** Held over the row, the grid beside it does not scroll away. */
        override fun interpolateOutOfBoundsScroll(rv: RecyclerView, size: Int, out: Int, total: Int, ms: Long): Int {
            val towards = if (rowAt == AppsRow.TOP) out < 0 else out > 0
            return if (row?.takes == true && towards && overRow) 0 else super.interpolateOutOfBoundsScroll(rv, size, out, total, ms)
        }
        override fun onChildDraw(c: android.graphics.Canvas, rv: RecyclerView, vh: RecyclerView.ViewHolder,
                                 dX: Float, dY: Float, state: Int, active: Boolean) {
            super.onChildDraw(c, rv, vh, dX, dY, state, active)
            if (state != ItemTouchHelper.ACTION_STATE_DRAG || !active) return
            val app = (items.getOrNull(vh.bindingAdapterPosition) as? GridEntry.App)?.app ?: return
            showGhost(vh as Holder, app)
            dropX = vh.itemView.x + vh.itemView.width / 2f; dropY = vh.itemView.y + vh.itemView.height / 2f
            overRow = rowUnder(vh.itemView)
            row?.takeIf { it.takes }?.let { r ->
                if (!overRow) r.away() else {
                    val at = IntArray(2).also { rv.getLocationOnScreen(it) }
                    r.over(at[0] + vh.itemView.x + vh.itemView.width / 2f, at[1] + vh.itemView.y + vh.itemView.height / 2f)
                }
            }
            // The folder under the middle of the dragged icon: it lights up, and half a second later the icon is in it (N9).
            val under = if (overRow) null else folderUnder(vh.itemView)
            if (under?.second === hoverFolder) return
            hoverFolder = under?.second
            for (i in 0 until rv.childCount) rv.getChildAt(i).takeIf { it !== vh.itemView }?.let {
                val lit = if (it === under?.first) 1.12f else 1f
                it.animate().scaleX(lit).scaleY(lit).setDuration(100).start()
            }
            removeCallbacks(intoFolder)
            if (under != null) postDelayed(intoFolder, INTO_FOLDER_MS)
        }
        override fun clearView(rv: RecyclerView, vh: RecyclerView.ViewHolder) {
            super.clearView(rv, vh)
            vh.itemView.animate().scaleX(1f).scaleY(1f).alpha(1f).setDuration(120).start()
            for (i in 0 until rv.childCount) rv.getChildAt(i).let { if (it !== vh.itemView) { it.animate().cancel(); it.scaleX = 1f; it.scaleY = 1f } }
            ghost.visibility = GONE
            (vh as? Holder)?.let { it.icon.visibility = VISIBLE; it.label.alpha = 1f }
            val folder = hoverFolder
            hoverFolder = null
            val dragged = items.getOrNull(vh.bindingAdapterPosition) as? GridEntry.App
            val before = beforeDrag
            beforeDrag = null
            if (overRow && dragged != null) {
                overRow = false
                val at = IntArray(2).also { rv.getLocationOnScreen(it) }
                val x = at[0] + dropX; val y = at[1] + dropY
                row?.let { r -> r.away(); if (!r.pin(dragged.app, x, y)) rowFull() }
                // Pinned, and still where it was in the grid.
                if (before != null) { items = before.toMutableList(); @SuppressLint("NotifyDataSetChanged") adapter.notifyDataSetChanged() }
                return
            }
            if (folder != null && dragged != null) {
                items.remove(dragged)
                folder.apps.add(dragged.app)
                @SuppressLint("NotifyDataSetChanged")
                adapter.notifyDataSetChanged()
            }
            saveLayout()
        }
    })

    private val callback = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) { IconPacks.invalidate(packageName); reload() }
        override fun onPackageAdded(packageName: String, user: UserHandle) { IconPacks.invalidate(packageName); reload() }
        override fun onPackageChanged(packageName: String, user: UserHandle) { IconPacks.invalidate(packageName); reload() }
        override fun onPackagesAvailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
        override fun onPackagesUnavailable(p: Array<out String>, user: UserHandle, replacing: Boolean) = reload()
    }

    /** Edit mode's toolbar, as on the N9: Done and New folder. */
    private val editBar = N9.editBar(context,
        N9.editButton(context, "Done") { exitModes() },
        N9.editButton(context, "New folder") { newFolder() }).apply { visibility = GONE }

    init {
        grid.spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
            override fun getSpanSize(position: Int) = rows.getOrNull(position).let {
                if (it === PANEL || it === OPEN_ROW || it is GlanceHeading || it is Glance.Result || it is FoundLine) grid.spanCount else 1
            }
        }
        list.layoutManager = grid
        // Rows-per-screen depends on the visible height (insets, search bar).
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            val h = list.height - list.paddingTop - list.paddingBottom
            if (rowsPerScreen > 0 && h != lastListHeight) {
                lastListHeight = h
                list.post { adapter.notifyItemRangeChanged(0, rows.size, "size") }
            }
        }
        list.adapter = adapter
        list.clipToPadding = false
        list.overScrollMode = OVER_SCROLL_NEVER
        list.isVerticalScrollBarEnabled = false
        touchHelper.attachToRecyclerView(list)
        // Tapping empty space leaves edit mode.
        val tap = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                if ((editMode || openFolder != null) && list.findChildViewUnder(e.x, e.y) == null) exitModes()
                return false
            }
            // N9: a long-press anywhere (icon, label, gap, empty space, an open folder) puts the
            // grid in edit mode; icons also start dragging from their own long-click.
            override fun onLongPress(e: MotionEvent) {
                // Shortcuts on long press: a hold on an application is its menu's (the cell's own hold shows it).
                if (appMenus && !editMode && appAt(e)) return
                if (!editMode && !searching) {
                    N9Sounds.longPress(list)
                    setEditMode(true)
                }
            }
        })
        list.addOnItemTouchListener(object : RecyclerView.SimpleOnItemTouchListener() {
            override fun onInterceptTouchEvent(rv: RecyclerView, e: MotionEvent): Boolean { tap.onTouchEvent(e); menuTouch(e); return false }
        })
        if (over == null) {
            setOnClickListener { exitModes() }
            setOnLongClickListener { if (!editMode && !searching) setEditMode(true); true }
        } else list.visibility = GONE
        addView(list, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(pullHint, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        addView(openRow, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        addView(searchBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        addView(ghost, LayoutParams(0, 0))
        addView(editBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        reloadSettings()
        reload()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow(); launcherApps.registerCallback(callback)
        EventsStore.addListener(notesChanged); notesChanged(); RunningApps.addListener(tasksChanged)
        context.registerReceiver(privateReceiver, android.content.IntentFilter().apply {
            addAction(PrivateCodeActivity.ACTION_OPEN)
            addAction(android.content.Intent.ACTION_PROFILE_AVAILABLE); addAction(android.content.Intent.ACTION_PROFILE_UNAVAILABLE)
        }, Context.RECEIVER_NOT_EXPORTED)
    }
    override fun onDetachedFromWindow() {
        EventsStore.removeListener(notesChanged); RunningApps.removeListener(tasksChanged)
        menuHold = null; menuDialog?.dismiss(); menuDialog = null
        launcherApps.unregisterCallback(callback); runCatching { context.unregisterReceiver(privateReceiver) }; super.onDetachedFromWindow()
    }

    /** Android extras → Private space: locked → the security code screen; open → the folder. */
    private fun privateTap(f: GridEntry.Folder) {
        if (editMode) return
        val u = PrivateSpace.profile(context) ?: return
        if (openFolder === f) { toggleFolder(f); return }
        if (PrivateSpace.locked(context, u)) PrivateSpace.open(context) else { openPrivate = true; reload() }
    }
    private var openPrivate = false
    private val privateReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: android.content.Intent) {
            if (i.action == PrivateCodeActivity.ACTION_OPEN) openPrivate = over == null
            // The profile takes a moment to come up: reload now and once it is available.
            reload(); postDelayed({ reload() }, 1200)
        }
    }

    private fun reload() = AppRepository.loadAsync(context) { apps ->
        builtFrom = gridState()
        order = Prefs.appOrder(context)
        items = arrange(apps)
        openFolder = openFolder?.let { f -> items.firstOrNull { it.key == f.key } as? GridEntry.Folder }
        if (openPrivate) (items.lastOrNull() as? GridEntry.Folder)?.takeIf { it.private && it.apps.isNotEmpty() }?.let {
            openPrivate = false
            if (openFolder !== it) { openFolder = null; openNow(it) }
        }
        if (searching) filter(query)
        @SuppressLint("NotifyDataSetChanged")
        adapter.notifyDataSetChanged()
        bindRow()
        layoutSearch()
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        insetTop = top
        insetBottom = bottom
        editBar.setPadding(dp(8f), dp(10f), dp(8f), dp(10f) + bottom)
        insetSide = left to right
        list.setPadding(left + dp(8f), top, right + dp(8f), bottom + dp(16f))
        (pullHint.layoutParams as LayoutParams).topMargin = top - dp(8f)
        pullHint.requestLayout()
        layoutSearch()
    }

    fun setImeInset(px: Int) {
        if (px == imeInset) return
        imeInset = px
        layoutSearch()
    }

    @SuppressLint("NotifyDataSetChanged")
    fun reloadSettings() {
        if (Prefs.iconShape(context) != IconFactory.style || Prefs.iconPack(context) != IconFactory.packName ||
            gridState() != builtFrom) reload()
        val cols = Prefs.gridColumns(context)
        val rows = Prefs.gridRows(context)
        val icon = Prefs.iconSizeDp(context)
        val names = Prefs.appNames(context)
        val size = Prefs.appNameSize(context)
        if (cols != baseCols || rows != baseRows || icon != iconDp || names != showNames || size != nameSize) {
            baseCols = cols; baseRows = rows
            iconDp = icon
            showNames = names; nameSize = size
            lastListHeight = 0
            adapter.notifyDataSetChanged()
            fitGrid()
        }
        // Most used, last opened: what was opened since the grid was last shown, unless the user is in the middle of something.
        if (AppRepository.counted(context)) AppRepository.refreshUsage(context) { changed ->
            if (changed && !editMode && openFolder == null && !searching) {
                if (!ownOrder) {
                    val now = inOrder(items)
                    if (now != items) { items = now; adapter.notifyDataSetChanged() }
                }
                bindRow(); layoutSearch()
            }
        }
        appMenus = Prefs.appMenus(context)
        val notes = Prefs.noteBadges(context)
        if (notes != noteMode) { noteMode = notes; noteCounts = EventsStore.counts; showNotes() }
        searchEnabled = Prefs.searchEnabled(context, over != null)
        val top = Prefs.searchAtTop(context, over != null)
        val always = Prefs.searchAlways(context, over != null)
        if (top != searchAtTop || !searchEnabled || always != searchAlways) closeSearch()
        searchAtTop = top
        if (always != searchAlways || !searching) {
            searchAlways = always
            searchBar.visibility = if (always || searching) VISIBLE else GONE
        }
        val now = if (searchEnabled) SearchFinds.chosen(context, over != null) else emptySet()
        val ordered = SearchFinds.order(context, over != null).filter { it in now }
        val upNow = SearchFinds.up(context, over != null); val smallNow = SearchFinds.small(context, over != null); val sizeNow = SearchFinds.iconSize(context, over != null)
        if (ordered != sections || upNow != up || smallNow != small || sizeNow != iconSize) {
            sections = ordered; up = upNow; small = smallNow; iconSize = sizeNow
            if (now == finds && searching) filter(query)
        }
        if (now != finds) { finds = now; searchBar.hint = SearchFinds.hint(now); if (searching) filter(query) }
        bindRow()
        layoutSearch()
    }

    override fun exitModes(): Boolean {
        if (searching) { closeSearch(); return true }
        if (openFolder != null && !editMode) { closeFolder(); return true }
        if (!editMode) return false
        closeFolder()
        setEditMode(false)
        return true
    }

    /** Empty space: outside every icon's cell, with nothing being edited, searched or open. */
    override fun emptyAt(rawX: Float, rawY: Float): Boolean {
        if (editMode || searching || openFolder != null) return false
        val at = IntArray(2)
        if (over != null) {
            if (searchBar.visibility != VISIBLE) return true
            searchBar.getLocationOnScreen(at)
            return rawY < at[1] || rawY >= at[1] + searchBar.height
        }
        // The row and the bar that are always there are not empty space.
        for (v in listOfNotNull(row, searchBar.takeIf { it.visibility == VISIBLE })) {
            v.getLocationOnScreen(at)
            if (rawY >= at[1] && rawY < at[1] + v.height) return false
        }
        list.getLocationOnScreen(at)
        return list.findChildViewUnder(rawX - at[0], rawY - at[1]) == null
    }

    /** The grid has no pinch of its own. */
    override fun pinchFree() = !editMode && !searching

    /** Opens the search, as pulling the view down does ([HomeTarget.Search]). */
    fun search() {
        if (searching) return
        exitModes()
        openSearch()
    }

    /** The desktop: applications dragged out of here with the mouse, or picked with Ctrl + click ([DeskPull]). */
    private var dragOut: DeskPull? = null
    fun pullable(picks: DeskPicks, add: (List<DeskThing>) -> Unit) {
        dragOut = DeskPull(list, picks) { v, x, y ->
            when (val h = list.getChildViewHolder(v)) {
                is Holder -> (rows.getOrNull(h.bindingAdapterPosition) as? GridEntry.App)?.app
                is PanelHolder -> h.panel.app(x, y)
                else -> null
            }?.let { listOf(DeskThing.App(it)) }.orEmpty()
        }.also { it.add = add }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) spent = false
        return spent || touch(e)
    }

    private fun touch(e: MotionEvent): Boolean =
        !editMode && dragOut?.first(e) { super.dispatchTouchEvent(it) } == true || super.dispatchTouchEvent(e)

    // ---- pull down to search ----

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean = over == null && pullIntercept(ev)

    /** Whether the finger has started to pull the search down: the rest of the touch is [pullTouch]'s. */
    fun pullIntercept(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) { pullDownX = ev.x; pullDownY = ev.y; pulling = false; fingers = 1 }
        if (!searchEnabled || searchAlways || searching || editMode) return false
        when (ev.actionMasked) {
            // Two fingers pinch the task list: not a pull, also not once one of them is up.
            MotionEvent.ACTION_POINTER_DOWN -> fingers = ev.pointerCount
            MotionEvent.ACTION_MOVE -> {
                val dy = ev.y - pullDownY
                if (over != null && (fingers > 1 || !over.pullable)) return false
                if ((over != null || !list.canScrollVertically(-1)) && dy > slop && dy > abs(ev.x - pullDownX) * 1.5f) {
                    pulling = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
            }
        }
        return pulling
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(ev: MotionEvent): Boolean = (over == null && pullTouch(ev)) || super.onTouchEvent(ev)

    fun pullTouch(ev: MotionEvent): Boolean {
        if (!pulling) return false
        when (ev.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                // Heavy resistance so an ordinary scroll never opens search by accident.
                pull = max(0f, ev.y - pullDownY - slop) * 0.45f
                if (over != null) over.pulled(pull, false) else list.translationY = pull
                pullHint.alpha = min(1f, pull / pullThreshold)
                pullHint.text = if (pull >= pullThreshold) "Release to search" else "Pull down to search"
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val open = ev.actionMasked == MotionEvent.ACTION_UP && pull >= pullThreshold
                pulling = false
                pull = 0f
                if (over != null) over.pulled(0f, true) else list.animate().translationY(0f).setDuration(180).start()
                pullHint.animate().alpha(0f).setDuration(120).start()
                if (open) openSearch()
            }
        }
        return true
    }

    private fun layoutSearch() {
        val lp = searchBar.layoutParams as LayoutParams
        lp.gravity = if (searchAtTop) Gravity.TOP else Gravity.BOTTOM
        val bar = if (searching || searchAlways) dp(56f) else 0
        // The row steps aside for the results, and for the keyboard where that comes up over it.
        val r = row
        r?.visibility = if (searching && (query.isNotEmpty() || (rowAt == AppsRow.BOTTOM && imeInset > 0))) GONE else VISIBLE
        val rowSpace = if (r == null || r.visibility == GONE || width == 0) 0 else {
            r.measure(MeasureSpec.makeMeasureSpec(max(0, width - insetSide.first - insetSide.second - dp(16f)), MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            r.measuredHeight
        }
        // From the bottom up: the phone's own bar or the keyboard, edit mode's bar, the row, the search bar, the grid.
        val foot = maxOf(insetBottom, imeInset, over?.foot ?: 0) + if (editMode) dp(56f) else 0
        val rowTop = if (rowAt == AppsRow.TOP) rowSpace else 0
        val rowBottom = if (rowAt == AppsRow.BOTTOM) rowSpace else 0
        lp.setMargins(dp(14f), if (searchAtTop) insetTop - dp(4f) else 0, dp(14f), if (searchAtTop) 0 else foot + rowBottom + dp(10f))
        searchBar.layoutParams = lp
        val editing = over?.editing ?: editMode
        searchBar.isEnabled = !editing
        // Over the task list the edit bar takes the place of a search bar at the bottom.
        searchBar.alpha = if (!editing) 1f else if (over != null && !searchAtTop) 0f else 0.5f
        val topBar = if (searchAtTop) bar else 0
        r?.let {
            it.layoutParams = (it.layoutParams as LayoutParams).apply {
                gravity = if (rowAt == AppsRow.TOP) Gravity.TOP else Gravity.BOTTOM
                setMargins(insetSide.first + dp(8f), if (rowAt == AppsRow.TOP) insetTop + topBar else 0,
                    insetSide.second + dp(8f), if (rowAt == AppsRow.BOTTOM) foot else 0)
            }
        }
        // The open applications found, when they are last, stand right above what is at the bottom.
        val found = if (openRow.visibility != VISIBLE || width == 0) 0 else {
            openRow.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            openRow.measuredHeight
        }
        // From the bottom up, last is at the top.
        val atTop = if (up) found else 0
        val atBottom = if (up) 0 else found
        (openRow.layoutParams as LayoutParams).let {
            val m = if (up) 0 else foot + rowBottom + if (searchAtTop) 0 else bar
            val t = if (up) insetTop + topBar + rowTop else 0
            val g = if (up) Gravity.TOP else Gravity.BOTTOM
            if (it.bottomMargin != m || it.topMargin != t || it.gravity != g) { it.bottomMargin = m; it.topMargin = t; it.gravity = g; openRow.layoutParams = it }
        }
        // What stays in place takes its room from the grid itself, so nothing scrolls behind it.
        val above = topBar + rowTop + atTop
        val below = rowBottom + atBottom + if (searchAtTop) 0 else bar
        val ll = list.layoutParams as LayoutParams
        val marginTop = if (above > 0) insetTop + above else 0
        // Results that start at the bottom start above the keyboard.
        val risen = up && searching && query.isNotEmpty()
        val marginBottom = if (below > 0 || risen) foot + below else 0
        if (ll.topMargin != marginTop || ll.bottomMargin != marginBottom) {
            ll.topMargin = marginTop; ll.bottomMargin = marginBottom
            list.layoutParams = ll
        }
        list.setPadding(list.paddingLeft, if (above > 0) dp(6f) else insetTop, list.paddingRight,
            if (risen) dp(6f) else if (below > 0) dp(16f) else insetBottom + dp(16f) + if (editMode) dp(68f) + dp(28f) else 0)
        if (over != null) {
            val results = searching && query.isNotEmpty() && !cardsAlone
            list.visibility = if (results) VISIBLE else GONE
            isClickable = results   // nothing under the results is touched through them
            over.covered(results)
            // The view itself makes room for the bar alone: the results that lie over it are not its business.
            over.room(if (above > atTop) marginTop - atTop else 0, if (below > atBottom) foot + below - atBottom else 0)
        }
    }

    /** What stands under the bar changed ([Over.foot], [Over.editing]). */
    fun relayout() = layoutSearch()

    private fun openSearch() {
        if (searching) return
        searching = true
        if (SearchFinds.OPEN in finds) RunningApps.prune(context)
        searchBar.setText("")
        layoutSearch()
        if (!searchAlways) {
            searchBar.visibility = VISIBLE
            searchBar.alpha = 0f
            searchBar.translationY = (if (searchAtTop) -1 else 1) * dp(24f).toFloat()
            searchBar.animate().alpha(1f).translationY(0f).setDuration(180).start()
        }
        list.scrollToPosition(0)
        if (Prefs.searchKeyboard(context, over != null)) {
            searchBar.requestFocus()
            searchBar.post {
                context.getSystemService(InputMethodManager::class.java).showSoftInput(searchBar, InputMethodManager.SHOW_IMPLICIT)
            }
        }
    }

    private fun closeSearch() {
        if (!searching) return
        searching = false
        query = ""
        got.clear(); awaited.clear(); found = emptyList()
        grid.reverseLayout = false
        everythingSeq++
        findOpen()
        over?.filtered(null)
        context.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(searchBar.windowToken, 0)
        searchBar.setText("")
        searchBar.clearFocus()
        searchBar.visibility = if (searchAlways) VISIBLE else GONE
        layoutSearch()
        @SuppressLint("NotifyDataSetChanged")
        adapter.notifyDataSetChanged()
    }

    private fun normalize(s: String) = AppTweaks.plain(s)

    private fun filter(q: String) {
        val typed = q.trim() != query
        query = q.trim()
        entered = false; typedAt = android.os.SystemClock.uptimeMillis(); removeCallbacks(openTop)
        val n = normalize(query)
        val hidden = if (SearchFinds.HIDDEN in finds) hiddenApps.map { GridEntry.App(it) } else emptyList()
        filtered = if (SearchFinds.APPS !in finds) emptyList() else (items.flatMap { e -> if (e is GridEntry.Folder) e.apps.map { GridEntry.App(it) } else listOf(e) } + hidden)
            .filter { normalize(it.label).contains(n) }
            .sortedBy { if (normalize(it.label).startsWith(n)) 0 else 1 }
        got.clear()
        findOpen()
        showFound()
        if (typed) list.scrollToPosition(0)
        if (cardsAlone) over?.filtered(query.ifEmpty { null })
        layoutSearch()
        searchEverything(query)
    }

    /**
     * Like Sesame: contacts, messages, notifications, shortcuts, files, Settings pages, the news and the web, from
     * Glance, each in its place among the sections. They arrive when Glance answers; the applications never wait for them.
     */
    private fun searchEverything(q: String) {
        val seq = ++everythingSeq
        val kinds = SearchFinds.kinds(finds)
        awaited.clear()
        if (q.isEmpty() || kinds.isEmpty()) return
        awaited += kinds
        val ctx = context.applicationContext
        val shortcuts = if (small) tileColumns * 2 else 3
        postDelayed({
            if (seq != everythingSeq) return@postDelayed
            // Each of Glance's sources on its own, all at once, each section showing as it answers: a busy phone's
            // messages or a slow connection never hold up the rest. Sections keep a fixed order, so nothing jumps.
            val t0 = android.os.SystemClock.uptimeMillis()
            kinds.forEach { kind ->
                glanceIo.execute {
                    if (seq != everythingSeq) return@execute
                    val answer = Glance.search(ctx, q, if (kind == "SHORTCUT") shortcuts else 3, listOf(kind))
                    post {
                        if (seq != everythingSeq || !searching) return@post
                        // An older Glance answers every source each time: that one answer is the whole list.
                        if (answer.all) { if (got.isNotEmpty()) return@post; got += answer.results.groupBy { Glance.source(it.kind) }.filterKeys { it in kinds }; got.putIfAbsent(kind, emptyList()) }
                        else got[kind] = answer.results
                        if (answer.all) awaited.clear() else awaited -= kind
                        showFound()
                        openTop()
                        // Read by the device test glance_search_fast.
                        android.util.Log.d("EtesianSearch", "$kind ${answer.results.size} after ${android.os.SystemClock.uptimeMillis() - t0}ms")
                    }
                }
            }
        }, 150)
    }

    private inner class GlanceHolder(val root: LinearLayout, val icon: ImageView, val title: TextView, val subtitle: TextView) :
        RecyclerView.ViewHolder(root)

    private fun glanceRow(ctx: Context): GlanceHolder {
        val icon = ImageView(ctx)
        val title = TextView(ctx).apply {
            setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT; maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val subtitle = TextView(ctx).apply {
            setTextColor(N9.TEXT_SECONDARY); textSize = 13.5f; typeface = N9.FONT; maxLines = 2
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val texts = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            addView(title); addView(subtitle)
        }
        val root = LinearLayout(ctx).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
            addView(icon, LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(14f) })
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        }
        val h = GlanceHolder(root, icon, title, subtitle)
        root.setOnClickListener {
            (rows.getOrNull(h.bindingAdapterPosition) as? Glance.Result)?.let { r ->
                if (Glance.open(context, r.open)) closeSearch()
            }
        }
        root.setOnLongClickListener { v ->
            val r = rows.getOrNull(h.bindingAdapterPosition) as? Glance.Result ?: return@setOnLongClickListener false
            N9Sounds.longPress(v)
            resultMenu(r)
            true
        }
        return h
    }

    /** A hold on one of Glance's results: what can be done with it, which Glance knows ([Glance.actions]). */
    private fun resultMenu(r: Glance.Result) {
        val seq = everythingSeq
        glanceIo.execute {
            val acts = Glance.actions(context.applicationContext, r)
            post {
                if (seq != everythingSeq || !searching || acts.isEmpty() || !isAttachedToWindow) return@post
                menuDialog?.dismiss()
                menuDialog = N9Sheet.show(context, acts.map { a ->
                    N9Sheet.Item(a.title, a.subtitle.ifEmpty { null }) {
                        if (a.copy.isNotEmpty()) context.getSystemService(android.content.ClipboardManager::class.java)
                            .setPrimaryClip(android.content.ClipData.newPlainText(a.title, a.copy))
                        else if (Glance.open(context, a.open) && a.changes) again = true
                    }
                }, title = r.title, label = "Result menu")
            }
        }
    }

    /** A hold on an application a search found: its menu, and what edit mode has for it. */
    private fun foundMenu(app: AppInfo, cell: View) {
        N9Sounds.longPress(cell)
        val own = app.user == me
        val key = app.component.flattenToString()
        val hidden = key in AppRepository.hidden(context)
        val r = row?.takeIf { it.takes && own && !hidden }
        menuDialog?.dismiss()
        menuDialog = showAppMenu(context, app, cell, edit = if (own) ({ edit(app) }) else null,
            home = if (own && HomeAdd.views(context).isNotEmpty()) ({ HomeAdd.app(context, key) }) else null,
            more = listOfNotNull(
                r?.let {
                    if (key in AppsRow.pinned(context)) N9Sheet.Item("Unpin", "Out of the row that stays in view") {
                        AppsRow.setPinned(context, AppsRow.pinned(context) - key); rowOwner.changed()
                    } else N9Sheet.Item("Pin", "In the row that stays in view") { if (!it.pin(app)) rowFull() }
                },
                N9Sheet.Item(if (hidden) "Show in Applications" else "Hide", if (hidden) null else "Out of Applications; it stays installed") {
                    AppRepository.setHidden(context, key, !hidden); reload()
                }.takeIf { own },
                N9Sheet.Item("Uninstall") { uninstall(app) }.takeIf { app.removable },
            ), editHome = null)
    }

    private fun bindGlance(h: GlanceHolder, row: Any) {
        when (row) {
            is GlanceHeading -> {
                h.icon.visibility = GONE
                h.subtitle.visibility = GONE
                h.title.text = row.title.uppercase()
                h.title.setTextColor(N9.ACCENT)
                h.title.textSize = 13f
                h.root.setPadding(dp(18f), dp(18f), dp(18f), dp(4f))
                h.root.isClickable = false
                h.root.isLongClickable = false
                h.root.background = null
                h.root.contentDescription = "glance:section:${row.title}"
            }
            is Glance.Result -> {
                h.icon.visibility = VISIBLE
                h.icon.setImageDrawable(row.pkg.takeIf { it.isNotEmpty() }
                    ?.let { AppRepository.iconFor(context, it) }?.let { android.graphics.drawable.BitmapDrawable(resources, it) }
                    ?: context.getDrawable(android.R.drawable.ic_menu_search))
                h.title.text = row.title
                h.title.setTextColor(N9.TEXT)
                h.title.textSize = 16f
                h.subtitle.text = row.subtitle
                h.subtitle.visibility = if (row.subtitle.isEmpty()) GONE else VISIBLE
                h.root.setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
                h.root.isClickable = true
                h.root.isLongClickable = true
                h.root.contentDescription = "glance:${row.kind.lowercase()}:${row.title}"
            }
        }
    }

    fun scrollToTop() = list.smoothScrollToPosition(0)

    @SuppressLint("NotifyDataSetChanged")
    private fun setEditMode(on: Boolean) {
        if (editMode == on) return
        editMode = on
        if (on) N9Sounds.play(context, N9Sounds.EDIT)
        editBar.visibility = if (on) VISIBLE else GONE
        bindRow()
        layoutSearch()
        adapter.notifyDataSetChanged()
    }

    /** Places folders and applications in the stored order; new installs go at the end. */
    private fun arrange(all: List<AppInfo>): MutableList<GridEntry> {
        val hidden = AppRepository.hidden(context)
        val apps = AppTweaks.shown(all, hidden) { it.component.flattenToString() }
        hiddenApps = all - apps.toSet()
        val byKey = apps.associateBy { it.component.flattenToString() }
        val stored = Folders.load(context)
        val inFolder = stored.values.flatMap { it.second }.toSet()
        val folders = stored.mapValues { (id, v) ->
            GridEntry.Folder(id, v.first, v.second.mapNotNull { byKey[it] }.toMutableList())
        }
        val out = mutableListOf<GridEntry>()
        val placed = HashSet<String>()
        for (k in AppRepository.order(context)) {
            if (k.startsWith(GridEntry.KEY_PREFIX)) {
                folders[k.removePrefix(GridEntry.KEY_PREFIX)]?.let { out += it; placed += k }
            } else if (k !in inFolder) {
                byKey[k]?.let { out += GridEntry.App(it); placed += k }
            }
        }
        folders.values.filter { it.key !in placed }.forEach { out += it; placed += it.key }
        apps.forEach { a ->
            val k = a.component.flattenToString()
            if (k !in placed && k !in inFolder) out += GridEntry.App(a)
        }
        // Android extras → Private space: the locked folder, always at the end.
        if (PrivateSpace.on(context) && PrivateSpace.profile(context) != null)
            out += GridEntry.Folder(PrivateSpace.FOLDER_ID, "Private", AppRepository.privateApps.toMutableList(), private = true)
        return inOrder(out)
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun saveLayout() {
        if (!ownOrder) {
            // An order the launcher keeps: the user's own stays as it was saved, for when they return to it. Folders
            // are theirs in any order; what changed (a folder gained or lost an application) takes its place.
            Folders.save(context, items.filterIsInstance<GridEntry.Folder>())
            items = inOrder(items)
            adapter.notifyDataSetChanged()
            return
        }
        // Hidden applications are not in the grid: they keep the places they had.
        AppRepository.saveLayout(context, AppTweaks.keepPlaces(AppRepository.order(context),
            items.filterNot { (it as? GridEntry.Folder)?.private == true }.map { it.key }, AppRepository.hidden(context)))
        Folders.save(context, items.filterIsInstance<GridEntry.Folder>())
    }

    /** N9: a new, empty folder at the end of the grid. */
    @SuppressLint("NotifyDataSetChanged")
    private fun newFolder() {
        items += GridEntry.Folder(Folders.newId(), "Folder", mutableListOf())
        saveLayout()
        adapter.notifyDataSetChanged()
        list.post { list.smoothScrollToPosition(rows.size - 1) }
    }

    @SuppressLint("NotifyDataSetChanged")
    private fun toggleFolder(f: GridEntry.Folder) {
        val opening = openFolder !== f
        // Another folder open: fold it away first, then open this one.
        closeFolder { if (opening) openNow(f) }
    }

    /** The next panel bind grows out of the folder's row (N9 expand animation). */
    private var revealNext = false
    private var revealAnim: android.animation.ValueAnimator? = null

    @SuppressLint("NotifyDataSetChanged")
    private fun openNow(f: GridEntry.Folder) {
        openFolder = f
        revealNext = true
        adapter.notifyDataSetChanged()
        list.postDelayed({
            val panel = rows.indexOf(PANEL)
            if (panel >= 0) list.smoothScrollToPosition(panel)
        }, FOLDER_MS)
    }

    /** Folds the open panel back into its row, then drops it; [then] runs when it has gone. */
    @SuppressLint("NotifyDataSetChanged")
    private fun closeFolder(then: () -> Unit = {}) {
        if (openFolder == null) { then(); return }
        val holder = rows.indexOf(PANEL).takeIf { it >= 0 }?.let { list.findViewHolderForAdapterPosition(it) } as? PanelHolder
        val closing = openFolder
        val drop = {
            openFolder = null
            // Closing the private space locks it again.
            if (closing?.private == true) PrivateSpace.profile(context)?.let { PrivateSpace.lock(context, it) }
            adapter.notifyDataSetChanged()
            then()
        }
        if (holder == null) { drop(); return }
        reveal(holder.root, 0f, drop)
    }

    private fun reveal(root: RevealLayout, to: Float, end: () -> Unit = {}) {
        revealAnim?.cancel()
        revealAnim = android.animation.ValueAnimator.ofFloat(root.reveal, to).apply {
            duration = FOLDER_MS
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { root.reveal = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) end() }
            })
            start()
        }
    }

    /** Edit mode's ✕ on a folder: the folder goes, its applications take its place. */
    @SuppressLint("NotifyDataSetChanged")
    private fun removeFolder(f: GridEntry.Folder) {
        val i = items.indexOf(f)
        if (i < 0) return
        items.removeAt(i)
        items.addAll(i, f.apps.map { GridEntry.App(it) })
        if (openFolder === f) openFolder = null
        saveLayout()
        adapter.notifyDataSetChanged()
    }

    /** Long-press on an application in an open folder takes it out, next to the folder. */
    @SuppressLint("NotifyDataSetChanged")
    private fun takeOut(f: GridEntry.Folder, app: AppInfo) {
        f.apps.remove(app)
        items.add(items.indexOf(f) + 1, GridEntry.App(app))
        saveLayout()
        adapter.notifyDataSetChanged()
    }

    private fun launch(app: AppInfo, from: View) {
        if (!editMode) launchApp(context, app, from)
    }

    /** Edit mode: an application's name and icon ([AppEditActivity]); the grid shows them on coming back. */
    private fun edit(app: AppInfo) {
        if (app.user != android.os.Process.myUserHandle()) return
        context.startActivity(Intent(context, AppEditActivity::class.java)
            .putExtra(AppEditActivity.EXTRA_COMPONENT, app.component.flattenToString()).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun uninstall(app: AppInfo) {
        context.startActivity(Intent(Intent.ACTION_DELETE, Uri.parse("package:${app.component.packageName}"))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private inner class Holder(val cell: IconCell) : RecyclerView.ViewHolder(cell.root) {
        val root get() = cell.root
        val icon get() = cell.icon
        val badge get() = cell.badge
        val label get() = cell.label
    }

    private class LineHolder(v: View) : RecyclerView.ViewHolder(v)

    private inner class PanelHolder(val panel: FolderPanel) : RecyclerView.ViewHolder(panel.root) {
        val root get() = panel.root
    }

    /** An application or folder cell ([IconCell]), as a row of the grid. */
    private fun cell(ctx: Context) = Holder(IconCell(ctx).apply {
        root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    })

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = when (rows.getOrNull(position)) {
            PANEL -> 1
            is GlanceHeading, is Glance.Result -> 2
            is FoundLine -> 3
            OPEN_ROW -> 4
            else -> 0
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == 1) return panel(parent.context)
            if (viewType == 2) return glanceRow(parent.context)
            if (viewType == 3 || viewType == 4) return LineHolder((if (viewType == 3) FoundTilesView(parent.context) else OpenMatches(parent.context) { closeSearch() }).apply {
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            })
            val h = cell(parent.context)
            h.root.setOnClickListener {
                when (val e = rows.getOrNull(h.bindingAdapterPosition)) {
                    is GridEntry.Folder -> if (e.private) privateTap(e) else toggleFolder(e)
                    is GridEntry.App -> if (!editMode) launch(e.app, h.root) else editMenu(e.app)
                }
            }
            h.root.setOnLongClickListener {
                val held = rows.getOrNull(h.bindingAdapterPosition)
                if (searching) { (held as? GridEntry.App)?.let { foundMenu(it.app, h.root) }; return@setOnLongClickListener held is GridEntry.App }
                if (appMenus && !editMode && held is GridEntry.App) { appMenu(held.app, h.root, h); return@setOnLongClickListener true }
                if (!editMode) {
                    N9Sounds.longPress(h.root)
                    setEditMode(true)
                }
                // Dragging with a folder open would move the panel too: close it first.
                if (openFolder == null && (rows.getOrNull(h.bindingAdapterPosition) as? GridEntry.Folder)?.private != true) touchHelper.startDrag(h)
                true
            }
            h.badge.setOnClickListener {
                when (val e = rows.getOrNull(h.bindingAdapterPosition)) {
                    is GridEntry.Folder -> removeFolder(e)
                    is GridEntry.App -> uninstall(e.app)
                }
            }
            return h
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) {
            if ("note" in payloads && h is PanelHolder) h.panel.notes(noteMode) { if (editMode) 0 else noteCount(it) }
            else if (payloads.isEmpty() || h !is Holder) onBindViewHolder(h, position)
            else if ("size" in payloads) bindSize(h)
            else (rows[position] as? GridEntry)?.let { bindMode(h, it) }
        }

        override fun onBindViewHolder(h: RecyclerView.ViewHolder, position: Int) {
            if (h is LineHolder) {
                when (val v = h.itemView) { is FoundTilesView -> v.show(rows[position] as FoundLine, tileColumns, tileSize); is OpenMatches -> v.show(openFound) }
                return
            }
            if (h is GlanceHolder) { bindGlance(h, rows[position]); return }
            if (h is PanelHolder) {
                bindPanel(h)
                if (revealNext) { revealNext = false; h.root.reveal = 0f; reveal(h.root, 1f) }
                else if (revealAnim?.isRunning != true) h.root.reveal = 1f
                return
            }
            h as Holder
            val e = rows[position] as GridEntry
            when (e) {
                is GridEntry.App -> h.icon.setImageBitmap(e.app.icon)
                is GridEntry.Folder -> h.icon.setImageBitmap(Folders.icon(context, e, dp(Prefs.ICON_SIZE_MAX.toFloat())))
            }
            h.label.text = e.label
            h.root.contentDescription = e.label
            bindSize(h)
            bindMode(h, e)
        }

        private fun bindSize(h: Holder) {
            h.cell.size(dp(iconDp.toFloat()), AppTweaks.nameSizeSp(grid.spanCount, nameSize), namesShown, rowsPerScreen > 0)
            h.root.layoutParams = h.root.layoutParams.apply { height = rowHeight() }
        }

        private fun bindMode(h: Holder, e: GridEntry) {
            // ✕ on uninstallable applications and on folders, in edit mode only.
            val removable = (e is GridEntry.Folder && !e.private) || (e is GridEntry.App && e.app.removable)
            h.badge.visibility = if (editMode && removable) View.VISIBLE else View.GONE
            // N9: edit mode dims the grid to half; an open folder dims everything but itself.
            val open = openFolder
            val dim = (open != null && e !== open) || (open == null && editMode)
            h.cell.dim(dim)
            h.cell.note(noteMode, noteCount(e))
        }
    }

    // ---- open folder panel ----

    private fun panel(ctx: Context) = PanelHolder(FolderPanel(ctx) { n ->
        val f = openFolder ?: return@FolderPanel
        if (n != f.name) {
            f.name = n
            saveLayout()
            val i = rows.indexOf(f)
            if (i >= 0) list.post { adapter.notifyItemChanged(i) }
        }
    }.apply {
        root.layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    })

    private fun bindPanel(h: PanelHolder) {
        val f = openFolder ?: return
        val cols = grid.spanCount
        val inner = list.width - list.paddingLeft - list.paddingRight
        h.panel.bind(f.name, f.apps, cols, inner / cols, list.paddingLeft + (shown.indexOf(f) % cols + 0.5f) * inner / cols, editMode,
            FolderPanel.Look(dp(iconDp.toFloat()), AppTweaks.nameSizeSp(4, nameSize), showNames),
            badge = { editMode && it.removable }, onBadge = ::uninstall,
            onTap = { app, cell -> if (!editMode) launch(app, cell) else if (!f.private) editMenu(app, f) },
            onHold = { app, cell ->
                if (appMenus && !editMode) appMenu(app, cell, null)
                else if (!f.private) { N9Sounds.longPress(cell); takeOut(f, app) }
            })
        h.panel.notes(noteMode) { if (editMode) 0 else noteCount(it) }
    }

    private companion object {
        /** Marks the open folder's panel among the adapter's rows. */
        val PANEL = Any()
        /** The open applications found, as a row among the other results. */
        val OPEN_ROW = Any()
        /** Folder expand / collapse time. */
        const val FOLDER_MS = 260L
        /** How long an application is held over a folder before it goes in, as on the N9. */
        const val INTO_FOLDER_MS = 500L
        /** How long after the last letter Enter waits for Glance's results from the phone, which come before the web's. */
        const val ENTER_WAIT_MS = 400L
        const val DRAG_SCALE = 1.15f
    }
}
