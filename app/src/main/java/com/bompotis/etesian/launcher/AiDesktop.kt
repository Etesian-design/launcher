package com.bompotis.etesian.launcher

import android.app.Activity
import android.app.ActivityOptions
import android.content.Intent
import android.content.pm.LauncherApps
import android.net.Uri
import android.os.Process
import android.os.UserHandle
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.Toast

/**
 * The AI workspace in the desktop menu: its card in the row of workspaces, its page under Open windows, what is dropped into it and the question that
 * may ask. Messaging keeps what is in it ([AiClient]) and turns it on; the windows are in a workspace of the system ([AiDesk]). While it is off, or
 * there is no Messaging that has it, nothing here is seen and no drag is another than before.
 */
class AiDesktop(private val activity: Activity, private val home: DesktopHome, private val row: WorkspaceRow, private val pane: SwitcherPage) : WorkspaceRow.Ai, AiPanel.Does {
    private val client = AiClient.get(activity)
    private val picks = DeskPicks { client.state != null && home.shown }
    private val texts = AiLane("ai-texts", PhoneMain())
    private val panel by lazy { AiPanel(activity, this).also { p -> p.onSpace = ::space } }
    private var question: AiAsk? = null
    private var below = 0

    override val state get() = client.state
    override var open = false; private set
    /** The menu was opened just now: the page opens with it when the AI workspace is the one the user comes from. */
    private var fresh = false

    init {
        row.ai = this
        row.onDesks = { if (open) { pane.only = row.aiDesk?.tasks.orEmpty().toSet(); space() } }
        pane.pullable(picks) { drop(it) }
        pane.setOnDragListener { _, e -> page(e) }
        picks.listen(::hint)
        client.listen(::changed)
    }

    /** What picking is for, at the bottom of the windows as long as something is picked. */
    private val hint by lazy {
        LinearLayout(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14f), dp(9f), dp(14f), dp(9f))
            background = AiParts.surface(activity, AiLook.SURFACE); elevation = dp(6f).toFloat()
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
            addView(AiParts.text(activity, 11f, face = N9.FONT_BOLD).apply {
                setText(R.string.ai_hint_key); setPadding(dp(6f), dp(2f), dp(6f), dp(2f)); includeFontPadding = false
                background = AiParts.surface(activity, 0xFF1C1C1C.toInt()).apply { cornerRadius = dp(4f).toFloat(); setStroke(maxOf(1, dp(1f)), 0xFF3D3D3D.toInt()) }
            })
            addView(AiParts.text(activity, AiLook.SMALL).apply { setText(R.string.ai_hint) }, LinearLayout.LayoutParams(-2, -2).apply { marginStart = dp(9f) })
        }
    }
    private fun hint() {
        val yes = picks.size > 0 && !open
        if (yes == (hint.parent != null)) return
        if (!yes) { pane.removeView(hint); return }
        pane.addView(hint, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.START).apply { val m = activity.dp(20f); setMargins(m, m, m, below + activity.dp(79f)) })
    }

    /** The other panes things can be dragged from. */
    fun panes(events: EventsPage?, apps: AppsPage?) { events?.pullable(picks) { drop(it) }; apps?.pullable(picks) { drop(it) } }

    private val installs = object : LauncherApps.Callback() {
        private fun told(pkg: String) { if (pkg in PhoneWay.MESSAGING) client.installed() }
        override fun onPackageRemoved(pkg: String, user: UserHandle) = told(pkg)
        override fun onPackageAdded(pkg: String, user: UserHandle) = told(pkg)
        override fun onPackageChanged(pkg: String, user: UserHandle) = told(pkg)
        override fun onPackagesAvailable(pkgs: Array<out String>, user: UserHandle, replacing: Boolean) {}
        override fun onPackagesUnavailable(pkgs: Array<out String>, user: UserHandle, replacing: Boolean) {}
    }
    private var watching = false

    /** The menu opened or closed. */
    fun menu(shown: Boolean) {
        val la = activity.getSystemService(LauncherApps::class.java)
        if (shown != watching) { watching = shown; runCatching { if (shown) la.registerCallback(installs) else la.unregisterCallback(installs) } }
        fresh = shown
        if (!shown) { close(); picks.clear(); set(false); jobs.clear() }
        client.menu(shown)
        if (shown) changed()
    }

    fun destroy() { menu(false); client.unlisten(::changed) }

    private var was: AiState? = null
    private fun changed() {
        val s = client.state
        if (client.off) AiDesk.get(activity).forget()
        if (s == null) {
            if (was != null) { was = null; fresh = false; close(); picks.clear(); set(false); row.refresh() }
            return
        }
        if (was == null) row.refresh()
        was = s
        if (fresh) {
            fresh = false
            val d = row.aiDesk
            if (d != null && Platform.workspaces?.desks(activity.display?.displayId ?: 0)?.second == d.id) set(true)
        }
        row.aiCard.told()
        if (open) panel.show(s, client.answer, client.silent)
        question?.look()
    }

    override fun open(yes: Boolean) {
        if (state == null) return
        set(yes)
        if (yes) { client.refresh(); if (state?.agents?.isNotEmpty() == true) panel.field.requestFocus() }
    }

    private fun set(yes: Boolean) {
        if (yes == open) return
        open = yes
        panel.say(null)
        pane.footer = if (yes) panel else null
        row.refresh()
        pane.only = if (yes) row.aiDesk?.tasks.orEmpty().toSet() else null
        pane.foreground = null
        if (yes) { client.state?.let { panel.show(it, client.answer, client.silent) }; space() }
        row.aiCard.told()
        hint()
    }

    /** What the bars, or the keyboard on the screen, cover of the panes. */
    fun insets(bottom: Int) { below = bottom; space() }
    private fun space() { if (open) panel.space(pane.height - pane.headerBottom, below, row.aiDesk?.tasks?.isNotEmpty() == true) }

    // ---- the page and the card ----

    override fun face(a: AiAgent) = client.face(a.face)
    override fun icon(pkg: String) = if (pkg.isEmpty()) null else AppRepository.iconFor(activity, pkg)
    override val messages: String get() = client.found?.let { label(it.pkg) } ?: activity.getString(R.string.ai_messaging)
    override val readsWindows: Boolean get() = Platform.workspaces != null
    private fun label(pkg: String) = runCatching { activity.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

    /** Something did not work, in words: on the page, or over the menu while that is not open. */
    private fun say(words: String) { if (open) panel.say(words) else if (!activity.isDestroyed) Toast.makeText(activity, words, Toast.LENGTH_LONG).show() }
    private fun why(e: Throwable?, else_: Int, vararg a: Any): String = when ((e as? AiNo)?.why) {
        AiNo.Why.SILENT, AiNo.Why.GONE -> activity.getString(R.string.ai_silent, messages)
        AiNo.Why.NOT_ALLOWED, AiNo.Why.REFUSED -> activity.getString(R.string.ai_not_allowed, messages)
        AiNo.Why.OFF -> activity.getString(R.string.ai_off)
        else -> activity.getString(else_, *a)
    }

    override fun send(text: String, sent: (Boolean) -> Unit) = client.ask(text) { r -> r.exceptionOrNull()?.let { say(why(it, R.string.ai_not_sent)) }; sent(r.isSuccess) }
    override fun stop() = client.stop { r -> r.exceptionOrNull()?.let { say(why(it, R.string.ai_did_not_work)) } }
    override fun remove(a: AiAgent) = client.removeAgent(a.id) { out(it, a.name) }
    override fun remove(a: AiApp) = client.removeApp(a.pkg) { out(it, a.title) }
    override fun remove(i: AiItem) = client.removeItem(i.id) { out(it, i.name) }
    private fun out(r: Result<Unit>, name: String) { r.exceptionOrNull()?.let { say(why(it, R.string.ai_still_in, name)); client.state?.let { s -> panel.show(s.copy(items = s.items.toList()), client.answer, client.silent) } } }
    override fun seen(yes: Boolean) = client.show(yes && open)

    /** The user's tap on what an agent prepared: it opens there, and they decide. */
    override fun press(b: AiButton) = client.open(b.id) { r ->
        val sent = r.mapCatching {
            val o = ActivityOptions.makeBasic().setLaunchDisplayId(activity.display?.displayId ?: 0)
            if (android.os.Build.VERSION.SDK_INT >= 34) o.setPendingIntentBackgroundActivityStartMode(ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED)
            it.send(activity, 0, null, null, null, null, o.toBundle())
        }
        sent.exceptionOrNull()?.let { say(why(it, R.string.ai_button_gone, b.app)) }
    }

    override fun conversation() {
        val pkg = client.found?.pkg ?: return
        runCatching { activity.startActivity(Intent(AiClient.ACTION_OPEN).setPackage(pkg).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), DeskMotion.open(activity)) }.onFailure { say(activity.getString(R.string.ai_did_not_work)) }
    }

    // ---- what is dropped ----

    override fun takes(e: DragEvent): Boolean {
        if (state == null || !home.shown) return false
        val load = e.localState ?: return e.clipDescription != null && e.clipDescription.mimeTypeCount > 0
        return (load as? DeskLoad)?.things?.any(::fits) == true
    }

    /** Without the system's workspaces there are no windows here: only what an application offers can be added then. */
    private fun fits(t: DeskThing) = when (t) {
        is DeskThing.Event -> true
        is DeskThing.Window -> Platform.workspaces != null
        is DeskThing.App -> Platform.workspaces != null || offers(t.app)
    }

    /** Whether [a] says that it has a smart feature; which one, Messaging knows. */
    private fun offers(a: AppInfo): Boolean = a.component.packageName.let { pkg ->
        a.user == Process.myUserHandle() && (pkg == client.found?.pkg ||
            runCatching { activity.packageManager.queryIntentContentProviders(Intent(ACTION_FEATURE).setPackage(pkg), 0).isNotEmpty() }.getOrDefault(false))
    }

    /** A drag over the open page, beside the cards. */
    private fun page(e: DragEvent): Boolean = when (e.action) {
        DragEvent.ACTION_DRAG_STARTED -> open && takes(e) && !inside(e)
        DragEvent.ACTION_DRAG_ENTERED -> { pane.foreground = edge; true }
        DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { pane.foreground = null; true }
        DragEvent.ACTION_DROP -> { drop(e); true }
        else -> true
    }
    /** A window that is in it already: dropping it here changes nothing. */
    private fun inside(e: DragEvent) = (e.localState as? DeskLoad)?.windows?.let { t -> row.aiDesk?.tasks.orEmpty().containsAll(t) } == true
    private val edge by lazy {
        android.graphics.drawable.InsetDrawable(android.graphics.drawable.GradientDrawable().apply {
            cornerRadius = activity.dp(8f).toFloat(); setStroke(activity.dp(2f), AiLook.ACCENT, activity.dp(6f).toFloat(), activity.dp(4f).toFloat())
        }, activity.dp(6f))
    }

    override fun drop(e: DragEvent) {
        (e.localState as? DeskLoad)?.let { drop(it.things); return }
        val clip = e.clipData ?: return
        val leave = runCatching { activity.requestDragAndDropPermissions(e) }.getOrNull()
        var left = clip.itemCount
        fun done(name: String, r: Result<Unit>) { r.exceptionOrNull()?.let { say(why(it, R.string.ai_not_added, name)) }; if (--left == 0) leave?.release() }
        for (i in 0 until clip.itemCount) clip.getItemAt(i).let { item ->
            val uri: Uri? = item.uri; val text = item.text?.toString().orEmpty()
            when {
                uri != null && uri.scheme == "content" -> client.addFile(uri.toString()) { done(activity.getString(R.string.ai_the_file), it) }
                uri != null || text.isNotBlank() -> client.addText((uri?.toString() ?: text).take(MOST_TEXT), "", "", "") { done(activity.getString(R.string.ai_the_text), it) }
                else -> done("", Result.success(Unit))
            }
        }
    }

    /** What is still to be asked or done, one after the other. */
    private val jobs = ArrayDeque<() -> Unit>()
    private fun next() { if (question == null) jobs.removeFirstOrNull()?.invoke() }

    /**
     * Everything is added to what is there. First what needs no word, then a question for each application that offers something, and at the end what the
     * system brings to the front when it goes to another workspace: windows, and the applications that open there.
     */
    fun drop(things: List<DeskThing>) {
        picks.clear()
        things.filterIsInstance<DeskThing.Event>().forEach { t ->
            texts.run(AiClient.READ_MS, { t.text(activity.applicationContext) }) { r ->
                val x = r.getOrNull() ?: return@run say(activity.getString(R.string.ai_not_added, t.label))
                client.addText(x.text.ifBlank { x.title }.take(MOST_TEXT), x.title, x.from, x.note) { a -> a.exceptionOrNull()?.let { say(why(it, R.string.ai_not_added, t.label)) } }
            }
        }
        // among others that can be added
        things.filterNot(::fits).forEach { say(activity.getString(R.string.ai_offers_nothing, it.label)) }
        val opens = mutableListOf<AppInfo>()
        things.filterIsInstance<DeskThing.App>().filter(::fits).forEach { t -> if (offers(t.app)) jobs += { ask(t.app) { opens += t.app } } else opens += t.app }
        val tasks = things.filterIsInstance<DeskThing.Window>().flatMap { it.tasks }.filter { it !in row.aiDesk?.tasks.orEmpty() }
        jobs += { if (opens.isNotEmpty() || tasks.isNotEmpty()) there(tasks, opens); next() }
        next()
    }

    /** Moves [tasks] to the AI workspace and opens [apps] there; it gets a workspace of the system when it has none (any more). */
    private fun there(tasks: List<Int>, apps: List<AppInfo>) {
        val ws = Platform.workspaces ?: return
        fun go(desk: Int) {
            tasks.forEach { ws.moveTask(it, desk) }
            if (apps.isNotEmpty()) ws.inside(desk) { apps.forEach { launchApp(activity, it, row.aiCard) } }
        }
        val ties = AiDesk.get(activity)
        ties.of(ws.all())?.let { return go(it.id) }
        ws.create(activity.display?.displayId ?: 0) { id ->
            if (id == null) say(activity.getString(R.string.ai_no_workspace)) else { ties.take(id); row.refresh(); go(id) }
        }
    }

    // ---- the question ----

    /** Asks what of [app] the user wants there; [opens]: the application itself. */
    private fun ask(app: AppInfo, opens: () -> Unit) {
        val pkg = app.component.packageName
        val q = AiAsk(activity, app.label, if (Platform.workspaces == null) null else ({ opens(); answered() }), ::answered)
        question = q; row.aiCard.asking = true
        home.over(q)
        val at = IntArray(2).also { row.aiCard.getLocationInWindow(it) }; val from = IntArray(2).also { home.getLocationInWindow(it) }
        q.at(at[0] - from[0] + home.dp(52f), at[1] - from[1] + row.aiCard.height + home.dp(44f))
        fun added(name: String, r: Result<Unit>) { r.exceptionOrNull()?.let { say(why(it, R.string.ai_not_added, name)) } }
        if (pkg == client.found?.pkg) client.agents { r ->
            r.onSuccess { l -> q.agents(l, ::face) { ids -> client.addAgents(ids) { added(app.label, it) }; answered() } }.onFailure { q.nothing(why(it, R.string.ai_did_not_work)) }
        } else client.offering { r ->
            r.onSuccess { l ->
                val f = l.firstOrNull { it.pkg == pkg }
                if (f == null) q.nothing(activity.getString(R.string.ai_offers_nothing, app.label)) else if (state?.apps?.any { it.pkg == pkg && it.there } == true) q.nothing(activity.getString(R.string.ai_feature_here, app.label))
                else q.feature(f) { client.addApp(pkg) { added(app.label, it) }; answered() }
            }.onFailure { q.nothing(why(it, R.string.ai_did_not_work)) }
        }
    }

    private fun close() { if (question != null) row.aiCard.asking = false; question = null; home.over(null) }
    private fun answered() { close(); (if (open && panel.field.isShown) panel.field else row.aiCard).requestFocus(); next() }

    /** Esc: the question goes first. True when there was one. */
    fun escape(): Boolean { if (question == null) return false; answered(); return true }

    companion object {
        const val ACTION_FEATURE = "com.bompotis.etesian.SMART_FEATURE"
        private const val MOST_TEXT = 200_000
    }
}
