package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.Activity
import android.appwidget.AppWidgetProviderInfo
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.transition.ChangeBounds
import android.transition.TransitionManager
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * A Home view (2026-12-22, owner): applications, folders and widgets wherever the user puts them, on a grid that does
 * not scroll. What it holds and the rules are [HomePane]; this is how it looks and is touched.
 *
 * - The grid: the Applications view's columns, and as many rows of its cell size as fill the screen, so an icon here
 *   is the icon there ([IconCell]: names, sizes, shapes, themed icons, the user's own names and icons).
 * - A hold anywhere is edit mode, as in the other views: icons dim and get a ✕, widgets their outline, ✕ and (the
 *   picked one) resize handles ([WidgetFrame]); a held item follows the finger and is dropped on a cell. The ✕ on an
 *   application or a folder is grey, not the Applications view's red: it only takes the icon off this view, and the
 *   application stays installed. A widget's is red, as in the Widgets views: the widget itself goes.
 * - A tap in edit mode: an application's page (its name and icon, and its swipes here), a widget's or a folder's
 *   handles, a second tap a folder's sheet. The free cells show, and a tap on one adds there ([HomeAddPage]). While an
 *   item is carried, where it would land shows. Done and Add are in the bar; for a picked widget that can be set up
 *   again, Set up is there instead of Add.
 * - A folder is a tray of dark glass ([HomeFolder]), not the Applications view's.
 * - One finger up or down, not in edit mode: on empty space what Etesian settings say ([HomePaneSwipes]), on an
 *   application or folder its own. Nothing set: the touch is never held back. A widget keeps every touch on it.
 */
@SuppressLint("ViewConstructor")
class HomePanePage(private val activity: Activity, val variant: Int) : FrameLayout(activity), HomePage {

    companion object {
        /** The grid each view has on this screen, for what is added from elsewhere ([HomeAdd]). */
        internal val grids = HashMap<Int, HomePane.Grid>()
        private val pages = HashMap<Int, java.lang.ref.WeakReference<HomePanePage>>()
        /** A view's contents were changed from elsewhere. */
        internal fun changed(variant: Int) { pages[variant]?.get()?.let { p -> p.post { p.refresh() } } }

        private const val REQ_SHORTCUT = 0x4E41
        /** Hold on a widget to enter edit mode: the Widgets views' time, so a slow scroll inside one never does. */
        private const val WIDGET_HOLD_MS = 800L
        private const val FOLDER_MS = 260L
        /** The edit bar's height: the grid always keeps clear of it, so its rows stay put when edit mode starts. */
        private const val BAR_DP = 64f
        /** [stored] before the first read. */
        private const val NEVER = "\u0000"
    }

    /** What a swipe does is the home screen's to run ([HomeActivity]). */
    var onTarget: ((HomeTarget) -> Unit)? = null

    private val prefs = context.getSharedPreferences(HomePane.PREFS, Context.MODE_PRIVATE)
    private val key = HomePane.key(variant)
    private var pane = HomePane.Pane()
    /** What [pane] was read from. */
    private var stored: String? = NEVER
    /** The items on the grid now, where they are shown ([HomePane.fit]). */
    private var shown: List<HomePane.Item> = emptyList()
    private val frames = LinkedHashMap<String, Frame>()
    private var apps: Map<String, AppInfo> = emptyMap()
    private var appsFrom: List<AppInfo>? = null
    private var hidden: Set<String> = emptySet()
    private var hiddenFrom = ""
    private var editMode = false
    /** The widget whose resize handles show. */
    private var picked: String? = null
    private var openFolder: String? = null

    // ---- the Applications view's grid settings ----
    private var cols = Prefs.gridColumns(context)
    private var baseRows = Prefs.gridRows(context)
    private var iconDp = Prefs.iconSizeDp(context)
    private var showNames = Prefs.appNames(context)
    private var nameSize = Prefs.appNameSize(context)
    private fun look() = "$cols/$baseRows/$iconDp/$showNames/$nameSize/${IconFactory.style}/${IconFactory.packName}"
    private var lookFrom = ""
    private val nameSp get() = AppTweaks.nameSizeSp(cols, nameSize)

    private val hosting = WidgetHosting(activity, object : WidgetHosting.Owner {
        override fun waiting(id: Int) = pane.items.firstOrNull { it.widget == id }?.pending?.let(ComponentName::unflattenFromString)
        override fun holds(id: Int) = pane.items.any { it.kind == HomePane.Kind.WIDGET && it.widget == id }
        override fun restore(id: Int) {
            val i = pane.items.firstOrNull { it.kind == HomePane.Kind.WIDGET && it.widget == id } ?: return
            frames.remove(i.id)?.let(grid::removeView)
            commit(pane.copy(items = pane.items.map { if (it.id == i.id) it.copy(pending = null) else it }))
        }
        override fun add(id: Int, info: AppWidgetProviderInfo): Boolean {
            val cell = grid.cellW.takeIf { it > 0 } ?: (resources.displayMetrics.widthPixels / cols)
            val next = live().addWidget(id, WidgetHosting.defaultCols(info, cell, grid.size.cols),
                WidgetHosting.defaultRows(info, grid.cellH.takeIf { it > 0 } ?: cell, grid.size.rows.coerceAtLeast(1)), board(), takeNear()) ?: return false
            commit(next)
            return true
        }
    })

    private val grid = PaneGrid(context)
    /** Behind an open folder's panel: a tap on anything else closes it. */
    private val scrim = View(context).apply { visibility = GONE; setOnClickListener { closeFolder() } }
    private val panel = FolderPanel(context, glass = true) { name ->
        val id = openFolder ?: return@FolderPanel
        if (pane.item(id)?.name != name) commit(live().rename(id, name))
    }
    /** On the view only while it is empty; otherwise Add lives in the edit bar. */
    private val addButton = N9.editButton(context, "Add") { add() }.apply { contentDescription = "Add to this view" }
    private val barAdd = N9.editButton(context, "Add") { add() }
    private val barSetUp = N9.editButton(context, "Set up") { pane.item(picked.orEmpty())?.let { hosting.setUp(it.widget) } }.apply { visibility = GONE }
    private val editBar = N9.editBar(context, N9.editButton(context, "Done") { exitModes() }, barAdd, barSetUp).apply { visibility = GONE }
    /** The free cell the user pointed at: what is added next goes there. */
    private var near: Pair<Int, Int>? = null
    private fun takeNear() = near.also { near = null }

    // ---- what it holds ----

    private val appsChanged = { refresh() }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); pages[variant] = java.lang.ref.WeakReference(this); AppRepository.watch(appsChanged); EventsStore.addListener(notesChanged); refresh() }
    override fun onDetachedFromWindow() {
        AppRepository.unwatch(appsChanged); EventsStore.removeListener(notesChanged); removeCallbacks(editHold)
        menuFrame = null; menuDialog?.dismiss(); menuDialog = null
        super.onDetachedFromWindow()
    }

    // ---- notification badges (Applications → Notification badges, [Badges]), as in the Applications view ----
    private var noteMode = Prefs.noteBadges(context)
    private var noteCounts = EventsStore.counts
    private val me = android.os.Process.myUserHandle()
    private fun noteCount(app: AppInfo) = if (editMode || app.user != me) 0 else noteCounts[app.component.packageName] ?: 0
    private val notesChanged: () -> Unit = {
        val now = EventsStore.counts
        if (now != noteCounts) { noteCounts = now; if (noteMode != Badges.OFF) notes() }
    }
    /** Every icon's badge, and the open folder's; a folder: its applications' together. Nothing in edit mode (the ✕'s corner). */
    private fun notes() {
        for (i in shown) {
            (frames[i.id]?.hostView as? HomeFolderTray)?.notes(if (editMode) Badges.OFF else noteMode, ::noteCount)
            val cell = frames[i.id]?.cell ?: continue
            cell.note(noteMode, when {
                editMode -> 0
                i.kind == HomePane.Kind.APP -> apps[i.app]?.let(::noteCount) ?: 0
                i.kind == HomePane.Kind.SHORTCUT -> 0
                else -> Badges.folder(noteCounts, folderApps(i).filter { it.user == me }.map { it.component.packageName })
            })
        }
        if (openFolder != null) panel.notes(noteMode, ::noteCount)
    }
    override fun onWindowVisibilityChanged(visibility: Int) {
        if (visibility != VISIBLE) removeCallbacks(editHold)
        super.onWindowVisibilityChanged(visibility)
    }

    override fun onShown() = refresh()

    /**
     * Reads again whatever changed since the view was last built: its contents (an application's page changes its
     * swipes), the applications (installed, hidden, their names and icons) and the grid's settings.
     */
    fun refresh() {
        if (frames.values.any { it.dragging }) return
        var icons = false
        val s = prefs.getString(key, null)
        if (s != stored) {
            stored = s
            pane = HomePane.parse(s)
            // A widget that is gone and does not wait for the user: nothing to show, ever (as in the Widgets views).
            val dead = pane.items.filter { it.kind == HomePane.Kind.WIDGET && it.pending == null && hosting.awm.getAppWidgetInfo(it.widget) == null }
            if (dead.isNotEmpty()) {
                dead.forEach { runCatching { hosting.host.deleteAppWidgetId(it.widget) } }
                pane = pane.copy(items = pane.items - dead.toSet())
                save()
            }
        }
        val all = AppRepository.apps
        if (all !== appsFrom) { appsFrom = all; apps = all.associateBy { it.component.flattenToString() }; icons = true }
        val h = AppRepository.hiddenStored(context)
        if (h != hiddenFrom) { hiddenFrom = h; hidden = AppTweaks.parseSet(h) }
        cols = Prefs.gridColumns(context); baseRows = Prefs.gridRows(context); iconDp = Prefs.iconSizeDp(context)
        showNames = Prefs.appNames(context); nameSize = Prefs.appNameSize(context)
        noteMode = Prefs.noteBadges(context); noteCounts = EventsStore.counts
        val l = look()
        if (l != lookFrom) { lookFrom = l; icons = true; naturalFor = -1; grid.requestLayout() }
        refit(icons)
    }

    private fun save() {
        val s = pane.serialise()
        stored = s
        prefs.edit().putString(key, s).apply()
    }

    /** An application shows while it is installed and not hidden; a widget while it is there or waits for the user. */
    private fun showable(i: HomePane.Item) = when (i.kind) {
        HomePane.Kind.APP -> i.app in apps && i.app !in hidden
        HomePane.Kind.FOLDER -> true
        HomePane.Kind.WIDGET -> i.pending != null || hosting.awm.getAppWidgetInfo(i.widget) != null
        HomePane.Kind.SHORTCUT -> apps.values.any { it.component.packageName == i.pkg && it.component.flattenToString() !in hidden }
        HomePane.Kind.OTHER -> false
    }
    /** A folder with its applications on it, not an icon. */
    private fun tray(i: HomePane.Item) = i.kind == HomePane.Kind.FOLDER && i.cols * i.rows > 1
    /** On its cells with a gap around it, as a widget is. */
    private fun wide(i: HomePane.Item) = i.kind == HomePane.Kind.WIDGET || tray(i)

    private fun folderApps(i: HomePane.Item) = i.apps.filter { it !in hidden }.mapNotNull { apps[it] }

    /** The contents with every shown item where it is shown: what an edit starts from. */
    private fun live() = pane.placed(shown)
    private fun board() = HomePane.Board(grid.size, shown.map { it.id }.toSet())

    private fun commit(next: HomePane.Pane) {
        pane = next
        save()
        refit(false)
    }

    /** Lays [pane] out on the grid and brings the frames in line with it; [icons]: the icons and names changed too. */
    private fun refit(icons: Boolean) {
        shown = if (grid.size.rows > 0) HomePane.fit(pane.items.filter(::showable), grid.size) else emptyList()
        val ids = shown.map { it.id }.toSet()
        frames.keys.filter { it !in ids }.forEach { frames.remove(it)?.let(grid::removeView) }
        for (i in shown) {
            val sig = signature(i)
            val old = frames[i.id]
            if (old != null && old.signature == sig && !(icons && i.kind != HomePane.Kind.WIDGET)) continue
            old?.let(grid::removeView)
            val f = frame(i, sig) ?: continue
            frames[i.id] = f
            grid.addView(f)
            f.setEditing(editMode)
            f.setPicked(picked == i.id)
            if (i.kind == HomePane.Kind.WIDGET) grid.post { f.reportSize() }
        }
        if (openFolder != null) { if (openFolder in ids) bindPanel() else closeFolder(animate = false) }
        dimForFolder()
        addButton.visibility = if (shown.isEmpty() && !editMode && grid.size.rows > 0) VISIBLE else GONE
        notes()
        grid.requestLayout()
    }

    private fun signature(i: HomePane.Item) = when (i.kind) {
        HomePane.Kind.FOLDER -> "f:${tray(i)}:${i.name}:${folderApps(i).joinToString(",") { it.component.flattenToString() }}"
        HomePane.Kind.WIDGET -> "w:${i.widget}:${i.pending}"
        HomePane.Kind.SHORTCUT -> "s:${i.pkg}/${i.shortcut}:${i.name}"
        else -> "a:${i.app}"
    }

    private fun frame(i: HomePane.Item, sig: String): Frame? {
        if (i.kind == HomePane.Kind.WIDGET) {
            val waiting = i.pending?.let(ComponentName::unflattenFromString)
            val info = hosting.awm.getAppWidgetInfo(i.widget)
            if (info == null && waiting == null) return null
            val view = if (waiting != null) hosting.placeholder(i.widget, waiting, bound = info != null) else hosting.view(i.widget, info)
            return Frame(i.id, sig, i.widget, info, view, null)
        }
        if (tray(i)) return Frame(i.id, sig, -1, null, HomeFolderTray(context, i.name ?: HomePane.FOLDER_NAME, folderApps(i), dp(iconDp.toFloat()),
            nameSp, showNames, launch = { app, v -> launchApp(context, app, v) }, open = { toggleFolder(i.id) }), null)
        val cell = IconCell(context, neutral = true)
        val name: String
        if (i.kind == HomePane.Kind.APP) {
            val app = apps[i.app] ?: return null
            name = app.label
            cell.icon.setImageBitmap(app.icon)
            cell.root.setOnClickListener { launchApp(context, app, cell.root) }
        } else if (i.kind == HomePane.Kind.SHORTCUT) {
            val pkg = i.pkg ?: return null; val id = i.shortcut ?: return null
            name = i.name.orEmpty()
            cell.icon.setImageBitmap(HomeShortcuts.icon(context, HomeShortcuts.find(context, pkg, id), pkg, dp(Prefs.ICON_SIZE_MAX.toFloat())))
            cell.root.setOnClickListener { HomeShortcuts.start(context, pkg, id, cell.root) }
        } else {
            name = i.name ?: HomePane.FOLDER_NAME
            cell.icon.setImageBitmap(HomeFolder.icon(context, folderApps(i).map { it.icon }, dp(Prefs.ICON_SIZE_MAX.toFloat())))
            cell.root.setOnClickListener { toggleFolder(i.id) }
        }
        cell.label.text = name
        cell.root.contentDescription = name
        cell.size(dp(iconDp.toFloat()), nameSp, showNames, fixed = true)
        cell.badge.visibility = GONE
        // Not the Applications view's ✕: the application stays installed.
        cell.badge.contentDescription = "Remove $name from this view"
        cell.badge.setOnClickListener { remove(i.id) }
        return Frame(i.id, sig, -1, null, cell.root, cell)
    }

    // ---- the grid ----

    /** The height of an Applications cell at [width] with the names as they are set: icon, name and the cell's own spacing. */
    private var naturalFor = -1
    private var natural = 0
    private fun naturalCell(width: Int): Int {
        if (width == naturalFor) return natural
        val probe = IconCell(context).apply { size(dp(iconDp.toFloat()), nameSp, showNames, fixed = false); label.text = "Ag" }
        probe.root.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        naturalFor = width; natural = probe.root.measuredHeight
        return natural
    }

    private inner class PaneGrid(ctx: Context) : ViewGroup(ctx), WidgetFrame.Grid {
        var size = HomePane.Grid(cols, 0)
            private set
        override var cellW = 0
            private set
        override var cellH = 0
            private set
        override val maxCols get() = size.cols
        override val maxRows get() = size.rows
        private val gap = dp(6f)
        private val tap = GestureDetector(ctx, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                // A free cell: what is added goes there.
                val at = cellAt(e.x, e.y)
                if (at in free()) { near = at; add() }
                return true
            }
        })

        fun cellAt(x: Float, y: Float): Pair<Int, Int> =
            (x / max(1, cellW)).toInt().coerceIn(0, max(0, size.cols - 1)) to (y / max(1, cellH)).toInt().coerceIn(0, max(0, size.rows - 1))
        private fun free() = (0 until size.rows).flatMap { r -> (0 until size.cols).map { it to r } }
            .filter { (c, r) -> shown.none { it.covers(c, r) } }.toSet()

        private val place = EmptyPlace(ctx, plus = true, color = 0x33FFFFFF)
        /** Where the carried item would land; null: nowhere, or nothing is carried. */
        var landing: HomePane.Item? = null
            set(v) { if (field?.copy(raw = "") != v?.copy(raw = "")) { field = v; invalidate() } }
        private val landFill = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply { color = 0x401885DE }

        /** Edit mode: the free cells as places to fill, and where a carried item goes. */
        override fun dispatchDraw(canvas: android.graphics.Canvas) {
            if (editMode && cellW > 0) {
                val icon = dp(iconDp.toFloat())
                // The icon's own place in a cell: over its name.
                val names = max(0, naturalCell(cellW) - icon - dp(28f))
                val top = (cellH - icon - names - dp(8f)) / 2 + dp(8f)
                free().forEach { (c, r) ->
                    val x = c * cellW + (cellW - icon) / 2; val y = r * cellH + top
                    place.setBounds(x, y, x + icon, y + icon); place.draw(canvas)
                }
                landing?.let { i ->
                    canvas.drawRoundRect(i.col * cellW + gap.toFloat(), i.row * cellH + gap.toFloat(), i.right * cellW - gap.toFloat(),
                        i.bottom * cellH - gap.toFloat(), dp(18f).toFloat(), dp(18f).toFloat(), landFill)
                }
            }
            super.dispatchDraw(canvas)
        }

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val w = MeasureSpec.getSize(widthMeasureSpec); val h = MeasureSpec.getSize(heightMeasureSpec)
            setMeasuredDimension(w, h)
            if (w <= 0 || h <= 0) return
            cellW = w / cols
            // Rows of the Applications view's cell: its set number of rows a screen (that view has the edit bar's room
            // too), else the cell's own height. Then stretched a little so they fill the view.
            val appsCell = if (baseRows > 0) max(1, (h + dp(BAR_DP)) / baseRows) else naturalCell(cellW)
            val rows = max(1, h / max(1, appsCell))
            cellH = h / rows
            val now = HomePane.Grid(cols, rows)
            if (now != size) { size = now; post { refit(false) } }
            grids[variant] = now
            for (i in shown) frames[i.id]?.let { f ->
                val pad = if (wide(i)) 2 * gap else 0
                f.measure(MeasureSpec.makeMeasureSpec(max(0, i.cols * cellW - pad), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(max(0, i.rows * cellH - pad), MeasureSpec.EXACTLY))
            }
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = place()

        private fun place() {
            for (i in shown) frames[i.id]?.let { f ->
                val g = if (wide(i)) gap else 0
                f.layout(i.col * cellW + g, i.row * cellH + g, i.right * cellW - g, i.bottom * cellH - g)
            }
        }

        /** Puts every frame where [shown] has it, now: a drop must not wait for the next layout. */
        fun arrange() {
            measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            place()
        }

        @SuppressLint("ClickableViewAccessibility")
        override fun onTouchEvent(event: MotionEvent): Boolean {
            // Tapping empty space leaves edit mode.
            if (!editMode) return false
            tap.onTouchEvent(event)
            return true
        }

        private fun item(frame: WidgetFrame) = shown.firstOrNull { it.id == (frame as Frame).item }
        override fun cols(frame: WidgetFrame) = item(frame)?.cols ?: 1
        override fun rows(frame: WidgetFrame) = item(frame)?.rows ?: 1

        override fun pick(frame: WidgetFrame, tap: Boolean) {
            val i = item(frame) ?: return
            when (i.kind) {
                HomePane.Kind.WIDGET -> pickItem(i.id)
                HomePane.Kind.APP -> if (tap) apps[i.app]?.let { editApp(it, i.id) }
                // A tray: its handles first, a second tap its sheet. An icon has no handles: the sheet, with its size there.
                HomePane.Kind.FOLDER -> if (tap && (!tray(i) || picked == i.id)) folderSheet(i) else if (tray(i)) pickItem(i.id)
                HomePane.Kind.SHORTCUT -> if (tap) swipeSheet(i, i.name.orEmpty(), emptyList())
                HomePane.Kind.OTHER -> Unit
            }
        }

        override fun remove(frame: WidgetFrame) { item(frame)?.let { this@HomePanePage.remove(it.id) } }

        /** The cell a dragged frame's top left corner is nearest, inside the grid. */
        private fun cellUnder(frame: WidgetFrame, i: HomePane.Item): Pair<Int, Int> {
            if (cellW <= 0 || cellH <= 0) return i.col to i.row
            val c = ((frame.left + frame.translationX) / cellW).roundToInt().coerceIn(0, max(0, size.cols - i.cols))
            val r = ((frame.top + frame.translationY) / cellH).roundToInt().coerceIn(0, max(0, size.rows - i.rows))
            return c to r
        }

        /** An application over an application or a folder: that one grows a little, as a folder does in Applications. */
        override fun dragOver(frame: WidgetFrame, x: Float, y: Float) {
            val i = item(frame) ?: return
            val (c, r) = cellUnder(frame, i)
            val over = if (i.kind == HomePane.Kind.APP) live().at(c, r, board(), except = i.id)
                ?.takeIf { it.kind == HomePane.Kind.APP || it.kind == HomePane.Kind.FOLDER } else null
            landing = if (over != null) null else live().move(i.id, c, r, board())?.pane?.item(i.id)
            frames.forEach { (id, f) ->
                if (f === frame) return@forEach
                val lit = id == over?.id
                if ((f.scaleX > 1f) != lit) f.animate().scaleX(if (lit) 1.12f else 1f).scaleY(if (lit) 1.12f else 1f).setDuration(100).start()
            }
        }

        override fun dropped(frame: WidgetFrame, dragged: Boolean) {
            landing = null
            frames.values.forEach { f -> if (f !== frame && f.scaleX != 1f) { f.animate().cancel(); f.scaleX = 1f; f.scaleY = 1f } }
            val i = item(frame) ?: return
            if (!dragged) return
            val (c, r) = cellUnder(frame, i)
            val moved = live().move(i.id, c, r, board()) ?: return   // refused: it slides back
            // Where things are on the glass now, so each slides from there to its new cell.
            val before = frames.mapValues { (_, f) -> (f.left + f.translationX) to (f.top + f.translationY) }
            commit(moved.pane)
            arrange()
            frames.forEach { (id, f) ->
                val (x, y) = before[id] ?: return@forEach
                if (x == f.left.toFloat() && y == f.top.toFloat()) return@forEach
                f.translationX = x - f.left; f.translationY = y - f.top
                if (f !== frame) f.animate().translationX(0f).translationY(0f).setDuration(180).start()
            }
        }

        override fun resize(frame: WidgetFrame, cols: Int, rows: Int, sx: Int, sy: Int) {
            val i = item(frame) ?: return
            val next = live().resize(i.id, cols, rows, sx, sy, board()) ?: return
            TransitionManager.beginDelayedTransition(this, ChangeBounds().setDuration(140))
            pane = next
            shown = shown.map { next.item(it.id) ?: it }
            requestLayout()
        }

        override fun resized(frame: WidgetFrame) { save(); refit(false) }
    }

    /** An item on the grid: a widget in its chrome, or an icon cell, which has its own ✕ and dims while editing. */
    @SuppressLint("ViewConstructor")
    private inner class Frame(val item: String, val signature: String, widgetId: Int, info: AppWidgetProviderInfo?, view: View,
                              val cell: IconCell?) : WidgetFrame(context, widgetId, info, view, grid, chrome = cell == null,
        neutral = view is HomeFolderTray, resizable = view is HomeFolderTray || (info != null && info.resizeMode != AppWidgetProviderInfo.RESIZE_NONE)) {
        private val at = Rect()

        override fun setEditing(on: Boolean) {
            super.setEditing(on)
            cell?.let { it.badge.visibility = if (on) VISIBLE else GONE; it.dim(on) }
            (hostView as? HomeFolderTray)?.dim(on)
        }

        override fun onChrome(x: Float, y: Float): Boolean {
            val badge = cell?.badge ?: return super.onChrome(x, y)
            if (badge.visibility != VISIBLE) return false
            badge.getDrawingRect(at)
            offsetDescendantRectToMyCoords(badge, at)
            return at.contains(x.toInt(), y.toInt())
        }
    }

    private fun frameAt(rawX: Float, rawY: Float): Frame? {
        val loc = IntArray(2)
        return frames.values.firstOrNull { f ->
            f.getLocationOnScreen(loc)
            rawX >= loc[0] && rawX < loc[0] + f.width && rawY >= loc[1] && rawY < loc[1] + f.height
        }
    }

    private fun inside(v: View, rawX: Float, rawY: Float): Boolean {
        if (v.visibility != VISIBLE) return false
        val at = IntArray(2).also { v.getLocationOnScreen(it) }
        return rawX >= at[0] && rawX < at[0] + v.width && rawY >= at[1] && rawY < at[1] + v.height
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        editBar.setPadding(dp(8f), dp(10f), dp(8f), dp(10f) + bottom)
        // The Applications view's margins; below, always the edit bar's room.
        (grid.layoutParams as LayoutParams).setMargins(left + dp(8f), top, right + dp(8f), bottom + dp(16f) + dp(BAR_DP))
        grid.requestLayout()
    }

    fun startListening() = runCatching { hosting.host.startListening() }
    fun stopListening() = runCatching { hosting.host.stopListening() }
    /** An answer to what this view asked for; true if it was a widget's. (Not onActivityResult: View has a hidden one, seen by the ROM's build.) */
    fun result(requestCode: Int, resultCode: Int, data: Intent?): Boolean {
        if (requestCode != REQ_SHORTCUT) return hosting.onActivityResult(requestCode, resultCode)
        if (!askedShortcut) return true
        askedShortcut = false
        val r = data?.takeIf { resultCode == Activity.RESULT_OK }?.let { d ->
            runCatching { context.getSystemService(android.content.pm.LauncherApps::class.java).getPinItemRequest(d) }.getOrNull()
        }
        val i = r?.shortcutInfo
        if (i != null) { if (addShortcut(i.`package`, i.id, HomeShortcuts.name(i))) runCatching { r.accept() } }
        else if (resultCode == Activity.RESULT_OK) Toast.makeText(context, "The application gave no shortcut", Toast.LENGTH_SHORT).show()
        return true
    }
    /** An application's own page for making a shortcut is open for this view. */
    private var askedShortcut = false

    // ---- touches: the hold that starts edit mode, and one finger's swipe up and down ----

    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var holdFrame: Frame? = null
    /** What the finger came down on (null: empty space), while a swipe from there would do something. */
    private var swipeItem: HomePane.Item? = null
    private var swipeArmed = false
    /** A swipe ran: the rest of this touch is nobody's. */
    private var swiped = false
    // ---- the hold menu (Applications → Shortcuts on long press, [AppMenu]) ----
    /** The icon held with its menu open while the finger is still down: moving on from there picks it up in edit mode. */
    private var menuFrame: Frame? = null
    private var menuDialog: android.app.Dialog? = null
    private var lastX = 0f
    private var lastY = 0f
    private var holdX = 0f
    private var holdY = 0f

    private fun appMenu(app: AppInfo, from: View, item: String?) {
        N9Sounds.longPress(this)
        menuDialog?.dismiss()
        menuDialog = showAppMenu(context, app, from, edit = if (app.user == me) ({ editApp(app, item) }) else null,
            editHome = { closeFolder(animate = false); enterEdit() })
    }

    private val editHold = Runnable {
        val held = holdFrame
        val item = held?.let { f -> shown.firstOrNull { it.id == f.item } }
        val app = item?.takeIf { it.kind == HomePane.Kind.APP }?.let { apps[it.app] }
        if (held != null && app != null && Prefs.appMenus(context)) {
            // A hold on an application: its menu. The finger is still down, and may carry the icon off yet.
            swipeArmed = false
            menuFrame = held; holdX = lastX; holdY = lastY
            held.holdForMenu()
            parent?.requestDisallowInterceptTouchEvent(true)
            appMenu(app, held, item.id)
            return@Runnable
        }
        N9Sounds.longPress(this)
        closeFolder(animate = false)
        enterEdit()
        // Held on a free place: what is added next goes there.
        if (held == null) near = IntArray(2).also { grid.getLocationOnScreen(it) }.let { grid.cellAt(downX - it[0], downY - it[1]) }
        // The same finger keeps the item it is on: drag straight on without lifting.
        holdFrame?.pickUp()
    }

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                removeCallbacks(editHold)
                swiped = false; swipeArmed = false; swipeItem = null
                menuFrame = null
                lastX = ev.rawX; lastY = ev.rawY
                downX = ev.rawX; downY = ev.rawY
                val idle = !editMode && openFolder == null
                holdFrame = if (idle) frameAt(ev.rawX, ev.rawY) else null
                val item = holdFrame?.let { f -> shown.firstOrNull { it.id == f.item } }
                if (idle && !inside(addButton, ev.rawX, ev.rawY)) {
                    val empty = HomePaneSwipes.all(context)
                    swipeItem = item
                    swipeArmed = HomePane.Dir.entries.any { HomePane.target(item, it, empty) != null }
                }
                if (!editMode && !inside(panel.root, ev.rawX, ev.rawY)) postDelayed(editHold,
                    if (item?.kind == HomePane.Kind.WIDGET) WIDGET_HOLD_MS else ViewConfiguration.getLongPressTimeout().toLong())
            }
            MotionEvent.ACTION_MOVE -> {
                if (swiped) return true
                lastX = ev.rawX; lastY = ev.rawY
                menuFrame?.let { f ->
                    if (abs(ev.rawX - holdX) <= slop && abs(ev.rawY - holdY) <= slop) return@let
                    // The finger that opened a menu moves on: the menu goes, and the icon is carried in edit mode.
                    menuFrame = null
                    menuDialog?.dismiss(); menuDialog = null
                    enterEdit()
                    f.pickUp()
                }
                val dx = ev.rawX - downX; val dy = ev.rawY - downY
                if (abs(dx) > slop || abs(dy) > slop) removeCallbacks(editHold)
                if (swipeArmed && ev.pointerCount == 1) HomePane.swipeOf(dx, dy, resources.displayMetrics.density)?.let { dir ->
                    swipeArmed = false
                    val t = HomePane.target(swipeItem, dir, HomePaneSwipes.all(context)) ?: return@let
                    swiped = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                    // The icon under the finger lets go: a swipe is not a tap.
                    MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }.let { super.dispatchTouchEvent(it); it.recycle() }
                    onTarget?.invoke(t)
                    return true
                }
            }
            MotionEvent.ACTION_POINTER_DOWN -> { removeCallbacks(editHold); swipeArmed = false }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                removeCallbacks(editHold)
                if (swiped) { swiped = false; return true }
                menuFrame?.let { f ->
                    menuFrame = null
                    return super.dispatchTouchEvent(ev).also { f.letGo() }
                }
            }
        }
        return super.dispatchTouchEvent(ev)
    }

    /** Takes the down so the rest of the gesture reaches the view (and its hold timer). */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent) = event.actionMasked == MotionEvent.ACTION_DOWN || super.onTouchEvent(event)

    /** Empty space: off every item and the Add button, with nothing being edited or open. */
    override fun emptyAt(rawX: Float, rawY: Float) =
        !editMode && openFolder == null && frameAt(rawX, rawY) == null && !inside(addButton, rawX, rawY)

    /** Nothing here has a pinch of its own. */
    override fun pinchFree() = !editMode

    // ---- edit mode ----

    private fun enterEdit() {
        if (editMode) return
        editMode = true
        frames.values.forEach { it.setEditing(true) }
        editBar.visibility = VISIBLE
        addButton.visibility = GONE
        grid.invalidate()
        notes()
    }

    override fun exitModes(): Boolean {
        if (openFolder != null && !editMode) { closeFolder(); return true }
        if (!editMode) return false
        closeFolder()
        editMode = false
        picked = null
        frames.values.forEach { it.setEditing(false); it.setPicked(false) }
        editBar.visibility = GONE
        near = null
        showSetUp()
        grid.invalidate()
        addButton.visibility = if (shown.isEmpty()) VISIBLE else GONE
        notes()
        return true
    }

    private fun pickItem(id: String) {
        picked = id
        frames.forEach { (i, f) -> f.setPicked(i == id) }
        showSetUp()
    }

    private fun showSetUp() {
        val on = pane.item(picked.orEmpty())?.let { it.kind == HomePane.Kind.WIDGET && it.pending == null && hosting.canSetUp(it.widget) } == true
        barSetUp.visibility = if (on) VISIBLE else GONE
        barAdd.visibility = if (on) GONE else VISIBLE
    }

    /** The ✕: off this view. An application stays installed, and where it is in Applications; a widget is deleted. */
    private fun remove(id: String) {
        val i = pane.item(id) ?: return
        val frame = frames[id]
        val done = {
            if (i.kind == HomePane.Kind.WIDGET) runCatching { hosting.host.deleteAppWidgetId(i.widget) }
            if (picked == id) { picked = null; showSetUp() }
            commit(live().remove(id))
            i.pkg?.let { HomeShortcuts.keep(context, it) }
        }
        if (frame == null) done() else frame.animate().scaleX(0.6f).scaleY(0.6f).alpha(0f).setDuration(150).withEndAction { done() }.start()
    }

    private fun noRoom() = Toast.makeText(context, "No room on this screen", Toast.LENGTH_SHORT).show()

    /** Add, in the edit bar, on a free cell and on an empty view: [HomeAddPage], each thing to [near] or the first free place. */
    private fun add() {
        HomeAddPage(context, object : HomeAddPage.Owner {
            override fun apps(list: List<String>) = addApps(list)
            override fun folder(list: List<String>) { live().addFolder(board(), apps = list, near = takeNear())?.let(::commit) ?: noRoom() }
            override fun shortcut(info: android.content.pm.ShortcutInfo) {
                if (addShortcut(info.`package`, info.id, HomeShortcuts.name(info))) HomeShortcuts.keep(context, info.`package`)
            }
            override fun setup(info: android.content.pm.LauncherActivityInfo) {
                val sender = context.getSystemService(android.content.pm.LauncherApps::class.java).getShortcutConfigActivityIntent(info) ?: return
                askedShortcut = true
                @Suppress("DEPRECATION")
                runCatching { activity.startIntentSenderForResult(sender, REQ_SHORTCUT, null, 0, 0, 0) }.onFailure { askedShortcut = false }
            }
            override fun widget(info: AppWidgetProviderInfo) = hosting.bind(info)
        }).show()
    }

    private fun addShortcut(pkg: String, id: String, name: String): Boolean {
        val next = live().addShortcut(pkg, id, name, board(), takeNear()) ?: run { noRoom(); return false }
        commit(next)
        return true
    }

    private fun addApps(list: List<String>) {
        var next = live()
        val held = board().live.toMutableSet()
        val from = takeNear()
        for (a in list) {
            val with = next.addApp(a, HomePane.Board(grid.size, held), from) ?: run { noRoom(); null } ?: break
            // each one added holds its cell for the next
            held += with.items.last().id
            next = with
        }
        commit(next)
    }

    /** An application's page: its name and icon everywhere and, for one on this view ([item]), its swipes here. */
    private fun editApp(app: AppInfo, item: String?) {
        if (app.user != android.os.Process.myUserHandle()) return
        context.startActivity(Intent(context, AppEditActivity::class.java)
            .putExtra(AppEditActivity.EXTRA_COMPONENT, app.component.flattenToString())
            .apply { if (item != null) putExtra(AppEditActivity.EXTRA_PANE, variant).putExtra(AppEditActivity.EXTRA_ITEM, item) }
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** A folder tapped in edit mode: open it (to rename it, add or take applications out), its size, and its swipes. */
    private fun folderSheet(i: HomePane.Item) {
        fun size(cells: Int) = live().sized(i.id, cells, board())?.let { commit(it); if (cells > 1) pickItem(i.id) } ?: noRoom()
        swipeSheet(i, i.name ?: HomePane.FOLDER_NAME, listOf(
            N9Sheet.Item("Open", "Rename it, add applications or take them out") { toggleFolder(i.id) },
            if (tray(i)) N9Sheet.Item("Show as an icon") { size(1) }
            else N9Sheet.Item("Make it larger", "Its applications open from the view") { size(HomePane.FOLDER_CELLS) }))
    }

    /** [rows], then the swipes of the icon [i] here. */
    private fun swipeSheet(i: HomePane.Item, name: String, rows: List<N9Sheet.Item>) {
        N9Sheet.show(context, rows + HomePane.Dir.entries.map { d ->
            N9Sheet.Item(d.title, HomeTargetPicker.title(context, pane.item(i.id)?.swipe(d))) {
                HomeTargetPicker.show(context, "$name: ${d.title.lowercase()}", "Swipe") { t -> commit(live().withSwipe(i.id, d, t)) }
            }
        }, title = name, label = if (i.kind == HomePane.Kind.FOLDER) "Folder" else "Shortcut")
    }

    // ---- an open folder: a glass panel in the middle of the view, which is dimmed behind it ----

    private var revealAnim: android.animation.ValueAnimator? = null

    private fun toggleFolder(id: String) {
        if (openFolder == id) { closeFolder(); return }
        closeFolder(animate = false)
        openFolder = id
        scrim.visibility = VISIBLE
        panel.root.visibility = VISIBLE
        bindPanel()
        dimForFolder()
        reveal(0f, 1f) {}
    }

    private fun bindPanel() {
        val f = shown.firstOrNull { it.id == openFolder } ?: return
        val margins = grid.layoutParams as LayoutParams
        val list = folderApps(f)
        val w = min(width - dp(40f), dp(440f))
        val across = if (list.size > 9) 4 else 3
        panel.bind(f.name ?: HomePane.FOLDER_NAME, list, across, max(1, (w - dp(24f)) / across), 0f, editMode,
            FolderPanel.Look(dp(iconDp.toFloat()), AppTweaks.nameSizeSp(4, nameSize), showNames, neutral = true),
            badge = { editMode }, onBadge = { app -> commit(live().dropFromFolder(f.id, app.component.flattenToString())) },
            onTap = { app, cell -> if (!editMode) launchApp(context, app, cell) else editApp(app, null) },
            // Held: out of the folder, on to the view (as in Applications).
            onHold = { app, cell ->
                if (Prefs.appMenus(context) && !editMode) { appMenu(app, cell, null); return@bind }
                N9Sounds.longPress(cell)
                live().takeOut(f.id, app.component.flattenToString(), board())?.let(::commit) ?: noRoom()
            },
            // While editing, and in a folder with nothing in it.
            onAdd = if (editMode || list.isEmpty()) ({
                val now = pane.item(f.id)?.apps.orEmpty()
                // One that is hidden or not installed now is not offered: it stays.
                AppsPickPage(context, f.name ?: HomePane.FOLDER_NAME, now) { commit(live().withApps(f.id, it)) }.show()
            }) else null)
        panel.notes(noteMode, ::noteCount)
        panel.root.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
        val h = panel.root.measuredHeight
        val top = max(margins.topMargin + dp(8f), (height - h) / 2 - dp(24f))
        panel.root.layoutParams = (panel.root.layoutParams as LayoutParams).apply { width = w; gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL; topMargin = top }
        // It grows out of the folder, and goes back into it.
        panel.root.pivotX = margins.leftMargin + (f.col + f.cols / 2f) * grid.cellW - (width - w) / 2f
        panel.root.pivotY = margins.topMargin + (f.row + f.rows / 2f) * grid.cellH - top
    }

    /** Behind an open folder everything steps back. */
    private fun dimForFolder() = frames.forEach { (_, f) -> f.alpha = if (openFolder != null) 0.25f else 1f }
    /** How far the panel is open, 0 to 1. */
    private var opened = 1f
        set(v) {
            field = v
            panel.root.alpha = v
            (0.6f + 0.4f * v).let { panel.root.scaleX = it; panel.root.scaleY = it }
        }

    private fun closeFolder(animate: Boolean = true) {
        if (openFolder == null) return
        val done = {
            openFolder = null
            scrim.visibility = GONE
            panel.root.visibility = GONE
            dimForFolder()
        }
        // The name being typed is kept.
        panel.name.clearFocus()
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java).hideSoftInputFromWindow(windowToken, 0)
        if (animate) reveal(opened, 0f, done) else { revealAnim?.cancel(); done() }
    }

    private fun reveal(from: Float, to: Float, end: () -> Unit) {
        revealAnim?.cancel()
        opened = from
        revealAnim = android.animation.ValueAnimator.ofFloat(from, to).apply {
            duration = FOLDER_MS
            interpolator = android.view.animation.DecelerateInterpolator()
            addUpdateListener { opened = it.animatedValue as Float }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                private var cancelled = false
                override fun onAnimationCancel(a: android.animation.Animator) { cancelled = true }
                override fun onAnimationEnd(a: android.animation.Animator) { if (!cancelled) end() }
            })
            start()
        }
    }

    init {
        addView(grid, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(addButton, LayoutParams(dp(N9.EDIT_BUTTON_W), dp(N9.EDIT_BUTTON_H), Gravity.CENTER))
        addView(scrim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(panel.root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP))
        panel.root.visibility = GONE
        addView(editBar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
        refresh()
    }
}
