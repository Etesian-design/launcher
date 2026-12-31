package com.bompotis.etesian.launcher

import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat

open class HomeActivity : ComponentActivity() {

    companion object {
        const val PAGE_EVENTS = 0
        const val PAGE_APPS = 1
        const val PAGE_SWITCHER = 2
        const val PAGE_WIDGETS = 3
        /** Glance's news (Settings → Views → News), furthest left. */
        const val PAGE_NEWS = 4
        /** Smartspacer's Expanded Smartspace ([SmartspacerPage]). */
        const val PAGE_SMARTSPACER = 5
        const val EXTRA_PAGE = "etesian.page"
        /** Desktop: open (or, when open, close) the Overview. */
        const val EXTRA_OVERVIEW = "etesian.overview"
        /** Read by SystemUI (EtesianBubble): 1 while the Events view is on screen. */
        const val EVENTS_SHOWING = "etesian_events_showing"

        /**
         * Home on [displayId]: the phone's or PC's own screen has HomeActivity, one task for good; every other display
         * (a monitor a phone is plugged into) gets its own desktop, a DesktopHomeActivity. [overview] opens the
         * Overview, or closes it when open.
         */
        fun homeIntent(ctx: android.content.Context, displayId: Int, overview: Boolean = false): Intent =
            Intent(ctx, if (displayId == android.view.Display.DEFAULT_DISPLAY) HomeActivity::class.java else DesktopHomeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .apply { if (overview) putExtra(EXTRA_OVERVIEW, true) }

        /** Home, showing Open applications; where minimised applications go. */
        fun switcherIntent(ctx: android.content.Context): Intent =
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                .setClass(ctx, HomeActivity::class.java)
                .putExtra(EXTRA_PAGE, PAGE_SWITCHER)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        /** The live home screen, so a minimise can switch its pane without starting it again. */
        private var live: java.lang.ref.WeakReference<HomeActivity>? = null

        /**
         * Shows Open applications after a minimise. The swipe has already slid the app away and
         * home is in front, so switch the pane in place: starting HomeActivity again would play
         * the system's default window animation, a second slide (regression 2026-10-28).
         */
        fun showSwitcherStill(ctx: android.content.Context) = showStill(ctx, PAGE_SWITCHER)

        /** A deck card's page id: one per card, a Widgets card by its variant (variant 0 keeps [PAGE_WIDGETS]). */
        fun pageOf(c: GestureDeck.Card): Int = when (c.type) {
            GestureDeck.Type.EVENTS -> PAGE_EVENTS; GestureDeck.Type.APPS -> PAGE_APPS; GestureDeck.Type.TASKS -> PAGE_SWITCHER
            GestureDeck.Type.GLANCE -> PAGE_NEWS
            GestureDeck.Type.SMARTSPACER -> PAGE_SMARTSPACER
            GestureDeck.Type.WIDGETS -> if (c.variant == 0) PAGE_WIDGETS else PAGE_WIDGETS_BASE + c.variant
            GestureDeck.Type.HOME -> PAGE_HOME_BASE + c.variant
            GestureDeck.Type.APP -> PAGE_APP_BASE + c.variant
        }
        private const val PAGE_WIDGETS_BASE = 100
        /** The Home views ([HomePanePage]): one page id per card, from here up. */
        const val PAGE_HOME_BASE = 200
        /** The applications' own views ([AppPanePage]): one page id per card, from here up. */
        const val PAGE_APP_BASE = 300

        /**
         * The home view an application swiped away from [edge] lands on (Etesian settings → Gestures, [GestureDeck]):
         * the hook's deck card, its swipe-only view, or the N9's task list.
         */
        fun pageAfterLeaving(ctx: android.content.Context, edge: String): Int {
            val d = Prefs.gestureDeck(ctx)
            val e = GestureDeck.Edge.entries.first { it.id == edge }
            return when (val r = d.swipe(e, onHome = false)) {
                is GestureDeck.Result.DeckView -> pageOf(r.card)
                is GestureDeck.Result.SwipeView -> pageOf(r.card)
                else -> PAGE_SWITCHER
            }
        }

        /** How home looks behind a window on top of it: platform WindowDrag.HOME_SCALE and HOME_LIGHT, the same. */
        private const val BEHIND_SCALE = 0.9f
        private const val BEHIND_LIGHT = 0.25f

        /** The view home showed when it was last left (for "Where you were"). */
        @Volatile var lastPage = PAGE_APPS


        /**
         * The edge view under the finger (2026-11-24, user: it must move with the finger as an application does, never
         * jump in or drop away on its own). [edgeDragBegin] at the swipe's start, [edgeDragMove] with how far in it is
         * (0..1 of the screen), [edgeDragEnd] with the inward speed (dp/s) when it lets go. False: nothing to drag.
         */
        fun edgeDragBegin(edge: String): Boolean = live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.takeOver(edge) == true
        fun edgeDragMove(progress: Float) { live?.get()?.dragMove(progress) }
        fun edgeDragEnd(velocityDp: Float) { live?.get()?.dragEnd(velocityDp) }

        /**
         * An application is being swiped away from [edge], which has a view of its own: that view is put in, settled,
         * before home's window comes over the application (WindowDrag), so it arrives with the finger (2026-11-24).
         */
        fun prepareEdgeView(edge: String) {
            live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.let { h ->
                h.edgeIds[edge]?.let { h.openSheet(it, animate = false, edge = edge) }
            }
        }

        /** A view of an edge's own is in front: every other edge must still lead somewhere (EdgeGestures asks). */
        fun sheetShowing(): Boolean = live?.get()?.let { it.sheetPage >= 0 } == true

        /** Goes to the view of the application [component] and brings it forward there; false when it has none. */
        fun openPane(component: String): Boolean = live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.toPane(component) == true

        /**
         * The application of the view [variant] is being swiped away (platform WindowDrag): the row is put on its view,
         * with nothing in it, as its window is there. [side]: -1 the view before it follows, 1 the one after, 0 it stays.
         * Returns the page it ends on, or -1 when home has no such view (then it leaves as any application).
         */
        fun paneDragBegin(variant: Int, taskId: Int, side: Int, closing: Boolean): Int =
            live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }?.beginPaneDrag(variant, taskId, side, closing) ?: -1
        /** The row, [shift] views (-1..1) along from the application's. */
        fun paneDragMove(shift: Float) { live?.get()?.movePaneDrag(shift) }
        /** The window is where it ends: the view holds the application again. [left]: it went, else it came back. */
        fun paneDragEnd(left: Boolean) { live?.get()?.endPaneDrag(left) }

        /** [showSwitcherStill] for any view: home already in front, switch its pane in place. */
        fun showStill(ctx: android.content.Context, page: Int) {
            val home = live?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            if (home != null) home.showMinimised(page)
            else ctx.startActivity(switcherIntent(ctx).putExtra(EXTRA_PAGE, page))
        }
    }

    private lateinit var pager: HomePager
    private lateinit var apps: AppsPage
    private lateinit var switcher: SwitcherPage
    private var events: EventsPage? = null
    /** On a desktop display: the desktop, with the Overview's three columns instead of the swipe row. */
    private var desktop: DesktopHome? = null
    private var aiDesktop: AiDesktop? = null
    private var deskWidgets: DesktopWidgets? = null
    private var news: NewsPage? = null
    /** Smartspacer's view, and its panel over home while the view is in the row ([SmartspacerHost]). */
    private var smartspacer: SmartspacerPage? = null
    private var smartspacerHost: SmartspacerHost? = null
    /** One view per Widgets card, by its variant (2026-11-25: several Widgets cards, each with its own widgets). */
    private var widgets: Map<Int, WidgetsPage> = emptyMap()
    private var widgetsKey = ""
    /** One view per Home card, by its variant (2026-12-22: [HomePanePage], each with its own contents). */
    private var homes: Map<Int, HomePanePage> = emptyMap()

    /** One view per Application card, by its variant ([AppPanes]). */
    private var appPanes: Map<Int, AppPanePage> = emptyMap()

    /** Visible views in swipe order, as (page id, view). */
    private var pages: List<Pair<Int, HomePage>> = emptyList()
    /** Views only a swipe opens (cards on a hook, not on the deck): page id → view; and edge → its page id. */
    private var edgeViews: Map<Int, HomePage> = emptyMap()
    private var edgeIds: Map<String, Int> = emptyMap()
    /** The edge the shown swipe-only view came in from. */
    private var sheetEdge = "bottom"
    /** Holds an edge view while it is shown, over the row. */
    private lateinit var sheet: android.widget.FrameLayout
    private var sheetPage = -1
    private var layoutKey = ""
    private var bars = Insets.NONE
    private var resumed = false

    override fun onCreate(savedInstanceState: Bundle?) {
        // The phone's own home; a monitor's desktop (DesktopHomeActivity) never takes its gestures.
        if (this !is DesktopHomeActivity) live = java.lang.ref.WeakReference(this)
        super.onCreate(savedInstanceState)
        N9Sheet.watch(this)
        // What this install cannot back is not offered to anything else either (widgets, the standby screen).
        Capabilities.syncComponents(this)
        ShareActivity.sync(this)
        // Follow the switch even when it is set from outside the settings page.
        Extras.observe(applicationContext, Extras.SHARE) { ShareActivity.sync(applicationContext) }
        WindowCompat.setDecorFitsSystemWindows(window, false)
        RunningApps.ensureLoaded(this)
        BelleWidgets.init(this)
        // The feeds moved to the Feeds app: hand it the old subscriptions once.
        Feeds.migrate(this)

        pager = HomePager(this)
        apps = AppsPage(this)
        switcher = SwitcherPage(this)
        pager.onMoved = { smartspacerHost?.rowMoved(it) }
        pager.onPageSettled = { index ->
            smartspacerHost?.rowSettled(index)
            describePane(index)
            pages.forEachIndexed { i, p -> if (i != index) p.second.exitModes() }
            pages.getOrNull(index)?.second?.onShown()
            eventsShowing(resumed)
            val open = paneToOpen; paneToOpen = -1
            if (open >= 0) pages.getOrNull(index)?.takeIf { it.first == open }?.let { (it.second as AppPanePage).open() }
        }
        sheet = android.widget.FrameLayout(this).apply { visibility = View.GONE; setBackgroundColor(android.graphics.Color.BLACK) }
        setContentView(android.widget.FrameLayout(this).apply {
            addView(pager); addView(sheet)
        })
        Platform.homeContent = pager

        ViewCompat.setOnApplyWindowInsetsListener(pager) { _, insets ->
            bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            pager.topInset = bars.top
            applyInsets()
            insets.getInsets(WindowInsetsCompat.Type.ime()).bottom.let { apps.setImeInset(it); switcher.setImeInset(it) }
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            // A launcher never finishes on back; it only leaves edit/close/search modes.
            override fun handleOnBackPressed() {
                // An edge view leaves its own modes first, then goes back the way it came.
                val shown = edgeViews[sheetPage]
                if (shown != null) { if (!shown.exitModes()) closeSheet(); return }
                pages.forEach { it.second.exitModes() }
            }
        })

        if (DesktopHome.isDesktop(this)) {
            // A desktop: no swipe row; home's views become the Overview's columns, over the desktop.
            val ev = EventsPage(this).also { events = it }
            val dw = DesktopWidgets(this).also { deskWidgets = it }
            dw.onWidgetMenu = { x, y, remove ->
                Platform.shellMenu?.invoke(this, x, y, listOf(Platform.MenuRow(getString(R.string.desktop_remove_widget), R.drawable.ic_hd_delete, true, remove)))
            }
            desktop = DesktopHome(this, emptyList(), dw).also { d ->
                d.onShownChanged = { on -> if (on) { RunningApps.sync(this); deskPanes().forEach { it.onShown() }; (switcher.header as? WorkspaceRow)?.refresh() }; aiDesktop?.menu(on) }
                d.onEscape = { aiDesktop?.escape() == true }
                d.onContextMenu = { x, y -> Platform.desktopMenu?.invoke(this, x, y) { dw.add(x, y) } }
                // Back to the window that was in front, over the desktop.
                d.onDismissed = { SystemTasks.recent(this, 1).firstOrNull()?.let { SystemTasks.start(it.id, DeskMotion.still(this)) } }
            }
            // Workspaces along the top of Open windows (21-desktop.md), where the shell has them.
            val row = WorkspaceRow(this) { display?.displayId ?: android.view.Display.DEFAULT_DISPLAY }
            switcher.header = row
            aiDesktop = AiDesktop(this, desktop!!, row, switcher).also { it.panes(ev, apps) }
            syncDeskPanes()
            setContentView(desktop)
            ViewCompat.setOnApplyWindowInsetsListener(desktop!!) { _, insets ->
                bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                deskInsets()
                insets.getInsets(WindowInsetsCompat.Type.ime()).bottom.let { apps.setImeInset(it); aiDesktop?.insets(maxOf(it, bars.bottom)) }
                insets
            }
            desktop!!.show(intent.getBooleanExtra(EXTRA_OVERVIEW, false))
            return
        }
        buildPages()
        // Started straight into a view (e.g. a minimise while home wasn't running yet).
        showPage(intent.getIntExtra(EXTRA_PAGE, PAGE_APPS), animate = false)
    }

    private fun applyInsets() {
        val top = bars.top + dp(28f)
        pages.forEach { it.second.applyInsets(bars.left, top, bars.right, bars.bottom) }
        edgeViews.values.forEach { it.applyInsets(bars.left, top, bars.right, bars.bottom) }
    }

    /** (Re)creates the views from the gesture deck: the deck's cards in order, and the hooks' swipe-only views. */
    /** The desktop menu's panes as last set up, by id (Settings → Desktop). */
    private var deskOrder: List<String> = emptyList()

    private fun deskPane(id: String): HomePage? = when (id) {
        DesktopPanes.EVENTS -> events; DesktopPanes.WINDOWS -> switcher; DesktopPanes.APPS -> apps
        DesktopPanes.GLANCE -> news ?: NewsPage(this).also { news = it }
        else -> null
    }

    private fun deskPanes() = deskOrder.mapNotNull { deskPane(it) }

    /** Lays the desktop menu out in the user's order; again whenever it changes. */
    private fun syncDeskPanes() {
        val d = desktop ?: return
        val order = DesktopPanes.order(this)
        if (order == deskOrder) return
        deskOrder = order
        d.setPanes(deskPanes().map { it as View }, switcher)
        deskInsets()
    }

    private fun deskInsets() {
        val d = desktop ?: return
        val top = bars.top + dp(16f)
        d.setBars(bars.left, bars.right)
        deskPanes().forEach { it.applyInsets(0, top, 0, bars.bottom) }
    }

    private fun buildPages() {
        if (desktop != null) return
        val deck = Prefs.gestureDeck(this)
        val fixed = Prefs.widgetsFixed(this)
        val chosen = AppPanes.chosen(this, deck).filterValues { AppPanes.here(this, it) }
        val key = "${deck.serialise()}/$fixed/$chosen"
        if (key == layoutKey) return
        layoutKey = key
        val current = pages.getOrNull(pager.currentPage)?.first ?: PAGE_APPS
        val all = deck.cards + deck.swipeOnly.values

        // Widgets: one view per card, its widgets stored by its variant.
        val variants = all.filter { it.type == GestureDeck.Type.WIDGETS }.map { it.variant }.distinct().sorted()
        val wKey = "$fixed/$variants"
        if (wKey != widgetsKey) {
            widgetsKey = wKey
            widgets.values.forEach { it.stopListening() }
            widgets = variants.associateWith { WidgetsPage(this, it, fixed) }
            if (resumed) widgets.values.forEach { it.startListening() }
        }
        // Home: one view per card too; a card's view is kept while the card is there.
        val homeVariants = all.filter { it.type == GestureDeck.Type.HOME }.map { it.variant }.distinct().sorted()
        if (homeVariants != homes.keys.sorted()) {
            homes = homeVariants.associateWith { v -> homes[v] ?: HomePanePage(this, v).also { it.onTarget = ::runHomeTarget } }
            if (resumed) homes.values.forEach { it.startListening() }
        }
        // Applications with a view of their own: kept while the card is the same application's.
        appPanes = chosen.mapValues { (v, c) -> appPanes[v]?.takeIf { it.component == c } ?: AppPanePage(this, v, c) }
        val wantEvents = all.any { it.type == GestureDeck.Type.EVENTS }
        val wantNews = all.any { it.type == GestureDeck.Type.GLANCE }
        if (wantEvents && events == null) events = EventsPage(this)
        if (!wantEvents) events = null
        if (wantNews && news == null) news = NewsPage(this)
        if (!wantNews) news = null
        val wantSmartspacer = all.any { it.type == GestureDeck.Type.SMARTSPACER }
        if (wantSmartspacer && smartspacer == null) smartspacer = SmartspacerPage(this)
        if (!wantSmartspacer) smartspacer = null

        fun view(c: GestureDeck.Card): HomePage? = when (c.type) {
            GestureDeck.Type.EVENTS -> events; GestureDeck.Type.APPS -> apps; GestureDeck.Type.TASKS -> switcher
            GestureDeck.Type.GLANCE -> news; GestureDeck.Type.WIDGETS -> widgets[c.variant]
            GestureDeck.Type.HOME -> homes[c.variant]; GestureDeck.Type.SMARTSPACER -> smartspacer
            GestureDeck.Type.APP -> appPanes[c.variant]
        }
        if (sheetPage >= 0) closeSheet(animate = false)
        edgeViews = deck.swipeOnly.values.distinct().mapNotNull { c -> view(c)?.let { pageOf(c) to it } }.toMap()
        edgeIds = deck.swipeOnly.map { (e, c) -> e.id to pageOf(c) }.toMap()
        pages = deck.cards.mapNotNull { c -> view(c)?.let { pageOf(c) to it } }
        pager.loops = deck.loops
        pager.removeAllViews()
        pages.forEach { pager.addView(it.second as View) }
        placeSmartspacer()
        applyInsets()
        showPage(if (pages.any { it.first == current }) current else pages.firstOrNull { it.first == PAGE_APPS }?.first
            ?: pages.firstOrNull()?.first ?: PAGE_SWITCHER, animate = false)
    }

    /** Smartspacer's panel goes with its view in the row: bound while the view is there, let go when it is not. */
    private fun placeSmartspacer() {
        val page = smartspacer
        val index = pages.indexOfFirst { it.second === page }
        if (page == null || index < 0) {
            smartspacerHost?.release(); smartspacerHost = null
            page?.show(Smartspacer.Need.EDGE)   // on an edge swipe alone
            return
        }
        val host = smartspacerHost?.takeIf { it.page === page } ?: SmartspacerHost(this, pager, page).also { h ->
            smartspacerHost?.release()
            smartspacerHost = h
            // Smartspacer removed while home shows: its view leaves the row (the card stays stored).
            h.onGone = { if (!Smartspacer.installed(this)) buildPages() }
            h.state(started, resumed)
        }
        host.place(index, pages.size, pager.loops)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        smartspacerHost?.windowAttached()
    }

    /** Brings an edge view in from its edge, over the row (it stays until Back, Home or leaving home). */
    private fun openSheet(id: Int, animate: Boolean, edge: String = edgeIds.entries.firstOrNull { it.value == id }?.key ?: "bottom") {
        val page = edgeViews[id] ?: return
        if (sheetPage == id) return
        if (sheetPage >= 0) closeSheet(animate = false)
        pages.forEach { it.second.exitModes() }
        val v = page as View
        (v.parent as? android.view.ViewGroup)?.removeView(v)
        // The pager hides the pages it is not showing; out of it, the view must be shown again or the sheet is black.
        v.visibility = View.VISIBLE
        // It also keeps the pager's sideways offset (a screen width for a view that was beside the shown one): reset,
        // or it is drawn off the sheet and the sheet is black (2026-11-24, user: apps on the bottom swipe).
        v.translationX = 0f; v.translationY = 0f
        sheet.addView(v, android.widget.FrameLayout.LayoutParams(-1, -1))
        sheetPage = id
        sheetEdge = edge
        sheet.visibility = View.VISIBLE
        sheet.animate().cancel()
        val (dx, dy) = offscreen(edge)
        if (animate) {
            sheet.translationX = dx; sheet.translationY = dy
            sheet.animate().translationX(0f).translationY(0f).setDuration(250)
                .setInterpolator(android.view.animation.DecelerateInterpolator()).start()
        } else { sheet.translationX = 0f; sheet.translationY = 0f }
        sheet.contentDescription = "pane:" + paneName(id)
        page.onShown()
    }

    private fun closeSheet(animate: Boolean = true) {
        val id = sheetPage.takeIf { it >= 0 } ?: return
        sheetPage = -1
        val done = { sheet.removeAllViews(); sheet.visibility = View.GONE }
        // Never left open with no view in it (a view no longer on an edge): that would toggle the next swipe shut.
        val page = edgeViews[id] ?: run { sheet.animate().cancel(); done(); return }
        val edge = sheetEdge
        page.exitModes()
        if (!animate) { sheet.animate().cancel(); done(); return }
        val (dx, dy) = offscreen(edge)
        sheet.animate().translationX(dx).translationY(dy).setDuration(200).withEndAction(done).start()
    }

    /** Where a view coming in from [edge] starts (and goes back to). */
    private fun offscreen(edge: String): Pair<Float, Float> {
        val w = window.decorView.width.toFloat(); val h = window.decorView.height.toFloat()
        return when (edge) { "left" -> -w to 0f; "right" -> w to 0f; else -> 0f to h }
    }

    private fun showPage(id: Int, animate: Boolean = true) {
        if (id in edgeViews) { openSheet(id, animate); return }
        if (sheetPage >= 0) closeSheet(animate)
        val index = pages.indexOfFirst { it.first == id }
        if (index >= 0) pager.showPage(index, animate)
        if (index >= 0 && !animate) describePane(index)
    }

    /** Names the pane showing ("pane:events"...), for accessibility and the device tests. */
    private fun describePane(index: Int) {
        val name = paneName(pages.getOrNull(index)?.first ?: return) ?: return
        pager.contentDescription = "pane:$name"
    }

    private fun paneName(id: Int) = when (id) {
        PAGE_EVENTS -> "events"; PAGE_APPS -> "apps"; PAGE_SWITCHER -> "switcher"; PAGE_WIDGETS -> "widgets"
        PAGE_NEWS -> "news"; PAGE_SMARTSPACER -> "smartspacer"
        in PAGE_WIDGETS_BASE + 1..PAGE_WIDGETS_BASE + 99 -> "widgets#${id - PAGE_WIDGETS_BASE}"
        in PAGE_HOME_BASE..PAGE_HOME_BASE + 99 -> "home#${id - PAGE_HOME_BASE}"
        in PAGE_APP_BASE..PAGE_APP_BASE + 99 -> "app#${id - PAGE_APP_BASE}"
        else -> null
    }

    private fun showMinimised(page: Int = PAGE_SWITCHER) {
        pages.forEach { it.second.exitModes() }
        if (page == PAGE_SWITCHER) switcher.fitView()
        RunningApps.sync(this)
        showPage(page, animate = false)
    }

    /** The view to bring its application forward in once the row has come to rest on it. */
    private var paneToOpen = -1

    private fun toPane(component: String): Boolean {
        val id = appPanes.entries.firstOrNull { it.value.component == component }?.key?.let { PAGE_APP_BASE + it } ?: return false
        if (pages.none { it.first == id }) return false
        paneToOpen = id
        showPage(id)
        return true
    }

    /** Where the row stood when an application's window started to leave its view; -1 when none is. */
    private var paneRow = -1

    private fun beginPaneDrag(variant: Int, taskId: Int, side: Int, closing: Boolean): Int {
        buildPages()   // the card may have been put on the deck while the application was in front
        val at = pages.indexOfFirst { it.first == PAGE_APP_BASE + variant }.takeIf { it >= 0 } ?: return -1
        if (sheetPage >= 0) closeSheet(animate = false)
        pages.forEach { it.second.exitModes() }
        pager.showPage(at, animate = false)
        paneRow = at
        val page = appPanes.getValue(variant)
        if (closing) page.closing = true else { page.away = true; page.leaving(taskId) }
        val n = pages.size
        val to = if (pager.loops && n > 1) Math.floorMod(at + side, n) else at + side
        return if (to in 0 until n) pages[to].first else pages[at].first
    }

    private fun movePaneDrag(shift: Float) { if (paneRow >= 0 && shift != 0f) pager.follow(paneRow + shift, settled = false) }

    private fun endPaneDrag(left: Boolean) {
        val at = paneRow.takeIf { it >= 0 } ?: return
        paneRow = -1
        if (!left) pager.showPage(at, animate = false)
        appPanes.values.forEach { it.away = false; it.closing = false }
    }

    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        desktop?.handleKey(event) == true || super.dispatchKeyEvent(event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        desktop?.let { d ->
            // The dock's Overview button and Super toggle the Overview; Home shows the desktop.
            if (intent.getBooleanExtra(EXTRA_OVERVIEW, false) && d.shown) d.dismiss()
            else d.show(intent.getBooleanExtra(EXTRA_OVERVIEW, false))
            return
        }
        val wasEditing = pages.map { it.second.exitModes() }.any { it }
        RunningApps.sync(this)
        val requested = intent.getIntExtra(EXTRA_PAGE, -1)
        when {
            // An application's window is being swiped back into its view: the row is the finger's.
            paneRow >= 0 -> Unit
            requested >= 0 -> showPage(requested, animate = resumed)
            wasEditing -> Unit
            // Home pressed while already home: back to Applications, scrolled to the top. Android
            // pauses us before delivering the intent, so "already home" is the window's focus, not
            // [resumed] (2026-11-04: Home on Open applications or Events did nothing).
            // (Smartspacer's panel over home has the focus in home's place.)
            resumed || focused || smartspacerHost?.open == true -> if (sheetPage >= 0) closeSheet() else { showPage(PAGE_APPS); apps.scrollToTop() }
            RunningApps.frontPane?.let { v -> pages.any { it.first == PAGE_APP_BASE + v } } == true ->
                showPage(PAGE_APP_BASE + RunningApps.frontPane!!, animate = false)
            // Leaving an application minimises it into Open applications, as on the N9.
            RunningApps.entries.isNotEmpty() -> showPage(PAGE_SWITCHER, animate = false)
        }
    }

    /** A swipe in from an edge that has an edge view, on the home screen itself: (edge, down x, down y). */
    private var edgeSwipe: Triple<String, Float, Float>? = null
    private var swipeVelocity: android.view.VelocityTracker? = null
    private var swipeDragging = false

    /**
     * An edge view moved by the finger. [opening]: it comes in from its edge over the row, which goes back into the dark
     * (as home does behind an application coming up). Otherwise it leaves as an application does: it slides along with
     * the finger, out the opposite side, while the view it leaves to (Settings → Gestures) comes out of the dark behind
     * it, zooming in from [WindowDrag]'s scale. [toPage]: the row's view to end on; [backTo]: the row's view before.
     */
    private class SheetDrag(val edge: String, val opening: Boolean, val backTo: Int) {
        var progress = 0f
        /** The system's edge gestures took the touch over from home's own (they cancel it here): theirs from then on. */
        var bySystem = false
        var animator: android.animation.ValueAnimator? = null
    }
    private var sheetDrag: SheetDrag? = null

    /**
     * The system's edge gestures (platform EdgeGestures) start a swipe. Home may already be moving the view for the same
     * touch, before they took it over: they carry on with that drag, never a second one from the start.
     */
    private fun takeOver(edge: String): Boolean {
        val running = sheetDrag?.takeIf { it.edge == edge && it.animator == null }
        if (running != null) {
            running.bySystem = true
            edgeSwipe = null; swipeDragging = false; swipeVelocity?.recycle(); swipeVelocity = null
            return true
        }
        return dragBegin(edge)?.also { it.bySystem = true } != null
    }

    private fun dragBegin(edge: String): SheetDrag? {
        sheetDrag?.animator?.end()
        val own = edgeIds[edge]
        val before = pager.currentPage
        val drag = when {
            sheetPage >= 0 -> {
                // Leaving: the same edge back to the row as it was; any other edge to its view (Settings → Gestures).
                if (own != sheetPage) {
                    val page = pageAfterLeaving(this, edge).let { if (it in edgeViews) PAGE_SWITCHER else it }
                    pages.indexOfFirst { it.first == page }.takeIf { it >= 0 }?.let { pager.showPage(it, animate = false) }
                }
                SheetDrag(edge, opening = false, backTo = before)
            }
            own != null -> {
                openSheet(own, animate = false, edge = edge)
                SheetDrag(edge, opening = true, backTo = before)
            }
            else -> return null
        }
        sheetDrag = drag
        placeSheet(drag, 0f)
        return drag
    }

    private fun dragMove(progress: Float) {
        val drag = sheetDrag ?: return
        if (drag.animator != null) return
        drag.progress = progress.coerceIn(0f, 1f)
        placeSheet(drag, drag.progress)
    }

    /** Lets go: on past [Prefs.closeDistance] or with a flick in, as an application does; back otherwise. */
    private fun dragEnd(velocityDp: Float) {
        val drag = sheetDrag ?: return
        val p = drag.progress
        val commit = when {
            velocityDp < -900f / 3 -> false
            velocityDp > 900f -> p > 0.08f
            else -> p > Prefs.closeDistance(this)
        }
        val to = if (commit) 1f else 0f
        drag.animator = android.animation.ValueAnimator.ofFloat(p, to).apply {
            duration = (220 + 180 * kotlin.math.abs(to - p)).toLong()
            interpolator = android.view.animation.DecelerateInterpolator(1.6f)
            addUpdateListener { placeSheet(drag, it.animatedValue as Float) }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(a: android.animation.Animator) = settleDrag(drag, commit)
            })
            start()
        }
    }

    private fun settleDrag(drag: SheetDrag, commit: Boolean) {
        if (sheetDrag !== drag) return
        sheetDrag = null
        pager.scaleX = 1f; pager.scaleY = 1f; pager.alpha = 1f
        // Gone: an opening let go early, or a leaving carried through. Otherwise the view stays and the row is put back.
        if (drag.opening != commit) closeSheet(animate = false)
        sheet.animate().cancel(); sheet.translationX = 0f; sheet.translationY = 0f
        if (drag.opening || !commit) pager.showPage(drag.backTo, animate = false)
        if (sheetPage < 0) describePane(pager.currentPage)
    }

    /** Everything for [p] (0..1). */
    private fun placeSheet(drag: SheetDrag, p: Float) {
        val w = window.decorView.width.toFloat(); val h = window.decorView.height.toFloat()
        // The edge view is the window on top: how far it is out of place, and where it goes.
        val out = if (drag.opening) 1 - p else p
        val (dx, dy) = if (drag.opening) offscreen(drag.edge).let { it.first * out to it.second * out }
            else when (drag.edge) { "left" -> w * out to 0f; "right" -> -w * out to 0f; else -> 0f to -h * out }
        sheet.translationX = dx; sheet.translationY = dy
        // The row behind it: in the dark and a little small while the view covers it, as home behind an application.
        val light = if (drag.opening) 1 - p else p
        val scale = BEHIND_SCALE + (1 - BEHIND_SCALE) * light
        pager.scaleX = scale; pager.scaleY = scale
        pager.alpha = BEHIND_LIGHT + (1 - BEHIND_LIGHT) * light
    }

    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (Platform.edgeGestureActive) return true
        if (edgeViews.isNotEmpty() && edgeSwipeOnHome(ev)) return true
        watchDoubleTap(ev)
        if (homeSwipes.onTouch(ev)) return true
        return super.dispatchTouchEvent(ev)
    }

    /** The home view the finger is on: an edge's own view while it is in, else the row's. */
    private fun shownPage(): HomePage? = edgeViews[sheetPage] ?: pages.getOrNull(pager.currentPage)?.second

    private val doubleTap by lazy {
        val c = android.view.ViewConfiguration.get(this)
        HomeTouch.DoubleTap(c.scaledTouchSlop.toFloat(), c.scaledDoubleTapSlop.toFloat())
    }
    /** This touch is watched for a double tap: one is assigned ([HomeGestures]). Otherwise nothing looks at it. */
    private var tapWatched = false

    /**
     * A double tap on a view's empty space ([HomePage.emptyAt]). Only watches: every touch goes on to the view as
     * always. Runs once the second tap's touch is over.
     */
    private fun watchDoubleTap(ev: android.view.MotionEvent) {
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                tapWatched = HomeGestures.get(this, HomeGestures.Gesture.DOUBLE_TAP) != null
                if (tapWatched) doubleTap.down(ev.eventTime, ev.rawX, ev.rawY, shownPage()?.emptyAt(ev.rawX, ev.rawY) == true)
                else doubleTap.cancel()
            }
            android.view.MotionEvent.ACTION_MOVE -> if (tapWatched) doubleTap.move(ev.rawX, ev.rawY)
            android.view.MotionEvent.ACTION_POINTER_DOWN, android.view.MotionEvent.ACTION_CANCEL -> doubleTap.cancel()
            android.view.MotionEvent.ACTION_UP -> if (tapWatched && doubleTap.up(ev.eventTime)) {
                val t = HomeGestures.get(this, HomeGestures.Gesture.DOUBLE_TAP) ?: return
                window.decorView.post { runHomeTarget(t) }
            }
        }
    }

    /** What a gesture on the home screen does ([HomeTarget]): [HomeSwipes]' swipes and [HomeGestures]. */
    private fun runHomeTarget(t: HomeTarget) {
        window.decorView.performHapticFeedback(android.view.HapticFeedbackConstants.GESTURE_END)
        when (t) {
            is HomeTarget.Act ->
                if (t.action == GestureDeck.Action.STATUS) startActivity(Intent(this, StatusMenuActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION))
                else GestureActions.run(this, listOf(t.action), false)
            // a view no longer on the deck or an edge: nothing
            is HomeTarget.View -> pageOf(t.card).let { id -> if (id in edgeViews || pages.any { it.first == id }) showPage(id) }
            HomeTarget.Search -> { showPage(PAGE_APPS); apps.search() }
            HomeTarget.Settings -> startActivity(RemotePrefs.settingsIntent(this))
            is HomeTarget.App -> if (!toPane(t.component)) GestureActions.openApp(this, t.component)
        }
    }

    /** Two and three finger swipes in the Applications view and the task list (2026-11-27, owner): [HomeSwipes]. */
    private val homeSwipes by lazy {
        HomeSwipeDetector(resources.displayMetrics.density,
            view = { when (shownPage()) { is AppsPage -> HomeSwipes.View.APPS; is SwitcherPage -> HomeSwipes.View.TASKS; else -> null } },
            assigned = { v, n, d -> HomeSwipes.get(this, v, n, d) },
            pinch = {
                shownPage()?.pinchFree() == true && (HomeGestures.get(this, HomeGestures.Gesture.PINCH_IN) != null ||
                    HomeGestures.get(this, HomeGestures.Gesture.PINCH_OUT) != null)
            },
            forward = { super.dispatchTouchEvent(it) },
            run = ::runHomeTarget,
            runPinch = { out ->
                val t = HomeGestures.get(this, if (out) HomeGestures.Gesture.PINCH_OUT else HomeGestures.Gesture.PINCH_IN)
                if (t != null) runHomeTarget(t)
                t != null
            })
    }

    /**
     * On the home screen an edge with a view of its own brings that view in, with the finger ([dragBegin]); the same edge
     * sends it back, and any other edge, while it is in, leaves it for that edge's view (2026-11-24, user: the other sides
     * did nothing and the user was stuck in it). True once the swipe is taken.
     */
    private fun edgeSwipeOnHome(ev: android.view.MotionEvent): Boolean {
        val d = resources.displayMetrics.density
        val w = window.decorView.width; val h = window.decorView.height
        when (ev.actionMasked) {
            android.view.MotionEvent.ACTION_DOWN -> {
                val zone = 18 * d
                val edge = when {
                    ev.rawX < zone -> "left"; ev.rawX > w - zone -> "right"; ev.rawY > h - zone -> "bottom"; else -> null
                }
                edgeSwipe = edge?.takeIf { e -> sheetPage >= 0 || e in edgeIds }?.let { Triple(it, ev.rawX, ev.rawY) }
                swipeVelocity?.recycle(); swipeVelocity = android.view.VelocityTracker.obtain().also { it.addMovement(ev) }
            }
            android.view.MotionEvent.ACTION_MOVE -> {
                val (edge, x0, y0) = edgeSwipe ?: return false
                swipeVelocity?.addMovement(ev)
                val inward = when (edge) { "left" -> ev.rawX - x0; "right" -> x0 - ev.rawX; else -> y0 - ev.rawY }
                val across = if (edge == "bottom") ev.rawX - x0 else ev.rawY - y0
                if (!swipeDragging) {
                    val slop = android.view.ViewConfiguration.get(this).scaledTouchSlop
                    if (inward > slop && inward > kotlin.math.abs(across)) {
                        super.dispatchTouchEvent(android.view.MotionEvent.obtain(ev).apply { action = android.view.MotionEvent.ACTION_CANCEL })
                        swipeDragging = dragBegin(edge) != null
                        if (!swipeDragging) { edgeSwipe = null; return true }
                    } else if (kotlin.math.abs(across) > slop * 2) { edgeSwipe = null; return false }
                    else return false
                }
                dragMove(inward / (if (edge == "bottom") h else w).toFloat())
                return true
            }
            android.view.MotionEvent.ACTION_UP, android.view.MotionEvent.ACTION_CANCEL -> {
                val (edge, _, _) = edgeSwipe ?: return false
                edgeSwipe = null
                if (!swipeDragging) return false
                swipeDragging = false
                val vt = swipeVelocity ?: return true
                swipeVelocity = null
                vt.addMovement(ev); vt.computeCurrentVelocity(1000)
                val v = when (edge) { "left" -> vt.xVelocity; "right" -> -vt.xVelocity; else -> -vt.yVelocity }
                vt.recycle()
                if (ev.actionMasked != android.view.MotionEvent.ACTION_CANCEL) { dragEnd(v / d); return true }
                // A cancel is mostly the system's edge gestures taking the touch over (they carry the drag on, takeOver);
                // only if they don't, shortly, does it go back.
                val drag = sheetDrag
                window.decorView.postDelayed({ if (drag != null && sheetDrag === drag && !drag.bySystem) dragEnd(-Float.MAX_VALUE) }, 200)
                return true
            }
        }
        return false
    }

    override fun onDestroy() {
        if (Platform.homeContent === pager) {
            Platform.homeContent = null
        }
        smartspacerHost?.release()
        aiDesktop?.destroy()
        super.onDestroy()
    }

    private var started = false

    override fun onStart() {
        super.onStart()
        started = true
        smartspacerHost?.state(started, resumed)
        widgets.values.forEach { it.startListening() }
        homes.values.forEach { it.startListening() }
        deskWidgets?.startListening()
    }

    override fun onStop() {
        // An edge view is a moment's visit: home comes back to the row (an application left from that edge brings it
        // back in, through pageAfterLeaving).
        closeSheet(animate = false)
        widgets.values.forEach { it.stopListening() }
        homes.values.forEach { it.stopListening() }
        deskWidgets?.stopListening()
        started = false
        smartspacerHost?.state(started, resumed)
        super.onStop()
    }

    /** The black-screen background last applied (setting and image version). */
    private var backgroundKey = ""

    /** Home is a black screen: black on the N9, or the user's black-screen wallpaper. */
    private fun applyBackground() {
        if (desktop != null) {
            // A desktop shows the wallpaper behind its windows (the Overview draws its own black).
            window.addFlags(android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            // The dock's strip is the navigation bar's place: the wallpaper runs under it too.
            @Suppress("DEPRECATION") window.navigationBarColor = android.graphics.Color.TRANSPARENT
            @Suppress("DEPRECATION") window.statusBarColor = android.graphics.Color.TRANSPARENT
            window.isNavigationBarContrastEnforced = false
            return
        }
        val cr = contentResolver
        val wall = Backgrounds.choice(this, Backgrounds.SETTING_DARK, 0) == 1
        val mode = Backgrounds.homeMode(this)
        val key = "$wall:$mode:$layoutKey:" + EventsOptions.get(this, Backgrounds.SETTING_VERSION) +
            Backgrounds.PAGES.joinToString("") { if (Backgrounds.enabled(this, it.first)) "1" else "0" } +
            Backgrounds.enabled(this, Backgrounds.HOME_SCROLL_KIND) + Backgrounds.homeDim(this)
        if (key == backgroundKey) return
        backgroundKey = key
        fun load(kind: String) = if (Backgrounds.enabled(this, kind))
            Backgrounds.picture(this, kind) else null
        // The home wallpapers are drawn by the pager, over black, moving with the views.
        pager.panorama = if (mode == Backgrounds.HOME_SCROLL) load(Backgrounds.HOME_SCROLL_KIND) else null
        pager.perPage = if (mode == Backgrounds.HOME_PER_PAGE) pages.map { (id, _) ->
            when (id) {
                PAGE_WIDGETS, in PAGE_WIDGETS_BASE + 1..PAGE_WIDGETS_BASE + 99 -> "page_widgets"; PAGE_EVENTS, PAGE_NEWS -> "page_events"
                // a Home view is mostly applications: their picture
                PAGE_APPS, in PAGE_HOME_BASE..PAGE_HOME_BASE + 99 -> "page_apps"; else -> "page_switcher"
            }.let(::load)
        } else emptyList()
        // The phone's own wallpaper, which may be a live one: Android draws it under this window.
        val phones = mode == Backgrounds.HOME_PHONE
        pager.phoneWallpaper = phones
        val flag = android.view.WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER
        if (phones) {
            window.addFlags(flag)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            pager.setBackgroundColor(android.graphics.Color.argb(Backgrounds.homeDim(this) * 255 / 100, 0, 0, 0))
            return
        }
        window.clearFlags(flag)
        if (mode != Backgrounds.HOME_SAME) {
            pager.setBackgroundColor(N9.BACKGROUND)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
            return
        }
        val bmp = if (wall) Backgrounds.picture(this, Backgrounds.DARK) else null
        pager.setBackgroundColor(if (bmp != null) android.graphics.Color.TRANSPARENT else N9.BACKGROUND)
        window.setBackgroundDrawable(if (bmp != null) CroppedBitmap(bmp)
            else android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        smartspacerHost?.state(started, resumed)
        if (Extras.on(this, Extras.GLANCE)) Thread { Agenda.publishGlance(applicationContext) }.start()
        buildPages()
        syncDeskPanes()
        applyBackground()
        apps.reloadSettings()
        switcher.reloadSettings()
        homes.values.forEach { it.refresh() }
        RunningApps.prune(this)
        N9Defaults.applyOnce(this)
        smartspacerHost?.check()
        pages.getOrNull(pager.currentPage)?.second?.onShown()
        eventsShowing(true)
    }

    /** Home has the input focus: it is what's on screen, with no application or dialog over it. */
    private var focused = false

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        focused = hasFocus
    }

    override fun onPause() {
        super.onPause()
        pages.getOrNull(pager.currentPage)?.first?.let { lastPage = it }
        resumed = false
        smartspacerHost?.state(started, resumed)
        eventsShowing(false)
        // An app came up over the Overview: it was opened from it, so it goes. Not at once: Android also pauses home
        // for a moment to hand it a new intent (Super again, which closes it there).
        desktop?.let { d -> d.postDelayed({ if (!resumed) d.show(false) }, 400) }
    }

    private var topResumed = true

    /**
     * A monitor's desktop is never paused for an app on its display (every display keeps an activity resumed), so an app
     * coming up from its Overview is seen here instead: the Overview goes, as in [onPause].
     */
    override fun onTopResumedActivityChanged(isTopResumedActivity: Boolean) {
        super.onTopResumedActivityChanged(isTopResumedActivity)
        topResumed = isTopResumedActivity
        if (!isTopResumedActivity) desktop?.let { d -> d.postDelayed({ if (!topResumed) d.show(false) }, 400) }
    }

    /**
     * Tells SystemUI the Events view is on screen (Settings.Secure etesian_events_showing): a new
     * notification then slides into its section here instead of popping up as a bubble.
     */
    private fun eventsShowing(resumed: Boolean) {
        val on = resumed && pages.getOrNull(pager.currentPage)?.second is EventsPage
        runCatching { android.provider.Settings.Secure.putInt(contentResolver, EVENTS_SHOWING, if (on) 1 else 0) }
    }

    @Deprecated("Widget bind/configure results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        widgets.values.forEach { it.onActivityResult(requestCode, resultCode) }
        homes.values.forEach { it.result(requestCode, resultCode, data) }
        deskWidgets?.onActivityResult(requestCode, resultCode)
    }
}
