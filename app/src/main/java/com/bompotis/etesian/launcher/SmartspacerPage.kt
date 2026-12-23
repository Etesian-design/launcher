package com.bompotis.etesian.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.UserHandle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * Smartspacer (com.kieronquinn.app.smartspacer, Kieron Quinn's own app, GPL-3.0): its Expanded Smartspace as a home
 * view. Smartspacer draws it, in a window of its own over home ([SmartspacerOverlay]); nothing of Smartspacer's is
 * built into the launcher.
 */
object Smartspacer {
    const val PACKAGE = "com.kieronquinn.app.smartspacer"

    fun installed(ctx: Context) = runCatching { ctx.packageManager.getApplicationInfo(PACKAGE, 0).enabled }.getOrDefault(false)

    /** [d] without its Smartspacer card, on the deck and on the hooks, while Smartspacer is not there ([here] false). */
    fun only(d: GestureDeck, here: Boolean): GestureDeck = if (here) d else GestureDeck.without(d, GestureDeck.Type.SMARTSPACER)

    /** What stands between Smartspacer and its view, each with the line the view shows; [READY]: nothing. */
    enum class Need(val line: String) {
        READY(""),
        SETUP("Finish Smartspacer’s setup to see it here"),
        PERMISSION("Allow Smartspacer to display over other apps"),
        STOPPED("Smartspacer is not showing its page"),
        /** On an edge swipe alone (not among the home views), where its panel cannot come: the button opens its page. */
        EDGE("Smartspacer shows its page among the home views; from here it opens on its own"),
    }

    /**
     * [never]: Smartspacer has never been opened (its setup was not done: its page would be empty). [overlay]: it may
     * display over other apps, which its page asks for before it shows anything.
     */
    fun need(never: Boolean, overlay: Boolean) = when {
        never -> Need.SETUP
        !overlay -> Need.PERMISSION
        else -> Need.READY
    }

    fun need(ctx: Context): Need {
        val info = runCatching { ctx.packageManager.getApplicationInfo(PACKAGE, 0) }.getOrNull() ?: return Need.STOPPED
        val never = info.flags and android.content.pm.ApplicationInfo.FLAG_STOPPED != 0
        // Android's own switch first (app-op), the permission itself where the switch was never touched. Where the
        // launcher may not ask, Smartspacer's page says so itself.
        val overlay = runCatching {
            val ops = ctx.getSystemService(android.app.AppOpsManager::class.java)
            when (ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW, info.uid, PACKAGE)) {
                android.app.AppOpsManager.MODE_ALLOWED -> true
                android.app.AppOpsManager.MODE_DEFAULT ->
                    ctx.packageManager.checkPermission(android.Manifest.permission.SYSTEM_ALERT_WINDOW, PACKAGE) == android.content.pm.PackageManager.PERMISSION_GRANTED
                else -> false
            }
        }.getOrDefault(true)
        return need(never, overlay)
    }

    /** Smartspacer's Expanded Smartspace as its own screen. */
    fun expanded(ctx: Context) = runCatching {
        ctx.startActivity(Intent("$PACKAGE.SMARTSPACE").setPackage(PACKAGE).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess

    /** Smartspacer itself (its setup, and where it asks for its permissions). */
    fun launch(ctx: Context) = runCatching {
        ctx.startActivity(ctx.packageManager.getLaunchIntentForPackage(PACKAGE)!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }.isSuccess
}

/**
 * The Smartspacer view's own face, under Smartspacer's panel: black, as the panel has no background of its own. When
 * the panel is not there (Smartspacer not set up, a permission it needs, or stopped): Smartspacer's icon and name, one
 * line and a button to Smartspacer. [SmartspacerHost] keeps the panel over it.
 */
class SmartspacerPage(context: Context) : FrameLayout(context), HomePage {
    private val line = TextView(context).apply {
        setTextColor(N9.TEXT_SECONDARY); textSize = N9.SUMMARY_SP; typeface = N9.FONT; gravity = Gravity.CENTER
        contentDescription = "smartspacer:line"
    }
    private var need = Smartspacer.Need.STOPPED
    private val button = N9.editButton(context, "Open Smartspacer") {
        if (need == Smartspacer.Need.EDGE) Smartspacer.expanded(context) else Smartspacer.launch(context)
    }.apply {
        contentDescription = "smartspacer:open"
    }
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
        // Smartspacer's own icon, as the applications grid shows it.
        runCatching { context.packageManager.getApplicationIcon(Smartspacer.PACKAGE) }.getOrNull()?.let { icon ->
            addView(ImageView(context).apply { setImageDrawable(icon) }, LinearLayout.LayoutParams(dp(80f), dp(80f)))
        }
        addView(TextView(context).apply {
            setTextColor(N9.TEXT); textSize = N9.TITLE_SP; typeface = N9.FONT_BOLD; gravity = Gravity.CENTER
            text = runCatching { context.packageManager.getApplicationLabel(context.packageManager.getApplicationInfo(Smartspacer.PACKAGE, 0)) }.getOrDefault("Smartspacer")
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(16f) })
        addView(line, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8f); marginStart = dp(32f); marginEnd = dp(32f) })
        addView(button, LinearLayout.LayoutParams(dp(220f), dp(48f)).apply { topMargin = dp(24f) })
    }

    init {
        contentDescription = "smartspacer:page"
        addView(column, LayoutParams(-1, -2, Gravity.CENTER))
        show(Smartspacer.Need.STOPPED)
    }

    /** What the face says: nothing under the panel ([Smartspacer.Need.READY]), otherwise why there is no panel. */
    fun show(need: Smartspacer.Need) {
        this.need = need
        column.visibility = if (need == Smartspacer.Need.READY) View.INVISIBLE else View.VISIBLE
        line.text = need.line
    }

    /** Asked again whenever the view comes up: Smartspacer may have been set up meanwhile. */
    var onCheck: (() -> Unit)? = null
    override fun onShown() { onCheck?.invoke() }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) = setPadding(left, top, right, bottom)
    override fun exitModes() = false
}

/**
 * Smartspacer's panel for one home screen: bound while the Smartspacer view is in the row, kept with the row by
 * [SmartspacerPaging].
 */
class SmartspacerHost(private val activity: Activity, private val pager: HomePager, val page: SmartspacerPage) {
    private val overlay = SmartspacerOverlay(activity, Smartspacer.PACKAGE)
    private val paging = SmartspacerPaging(object : SmartspacerPaging.Panel {
        override val side get() = overlay.fromRight?.let { if (it) SmartspacerPaging.RIGHT else SmartspacerPaging.LEFT }
        override fun attach(side: Int) {
            wantRight = side == SmartspacerPaging.RIGHT
            main.removeCallbacks(attach)
            main.postDelayed(attach, (quietAt - SystemClock.uptimeMillis()).coerceAtLeast(0))
        }
        override fun startScroll() = overlay.startScroll()
        override fun scroll(progress: Float) = overlay.scroll(progress)
        override fun endScroll() { overlay.endScroll(); quiet() }
        override fun open() = overlay.open()
        override fun close() = overlay.close()
    }, object : SmartspacerPaging.Row {
        override fun follow(position: Float, settled: Boolean) = pager.follow(position, settled)
    })
    private val main = Handler(Looper.getMainLooper())
    private var wantRight = false
    private val attach = Runnable { overlay.attach(wantRight) }
    /**
     * When Smartspacer has finished settling its panel (it takes 750 ms after a scroll ends or a finger leaves the
     * panel): a panel taken away for the other side before that crashes Smartspacer (1.11.6), so that waits.
     */
    private var quietAt = 0L
    private fun quiet() { quietAt = SystemClock.uptimeMillis() + SETTLE_MS }

    /** Smartspacer's panel covers home: its window has the focus, not home's. */
    val open get() = paging.open
    /** Smartspacer's service went away (it stopped), or Smartspacer was removed. */
    var onGone: (() -> Unit)? = null

    init {
        overlay.onProgress = { if (paging.panelMoved(it)) quiet() }
        overlay.onAttached = { there ->
            if (there) {
                page.show(Smartspacer.Need.READY)
                paging.panelAttached()
                if (pager.currentPage == paging.index) paging.rowSettled(paging.index)
            } else {
                page.show(Smartspacer.Need.STOPPED)
                paging.panelGone(); onGone?.invoke()
            }
        }
        page.onCheck = ::check
    }

    private val launcherApps get() = activity.getSystemService(LauncherApps::class.java)
    /** Smartspacer removed while home shows: its view goes at once ([onGone]); changed or back: asked again. */
    private val packages = object : LauncherApps.Callback() {
        override fun onPackageRemoved(packageName: String, user: UserHandle) { if (packageName == Smartspacer.PACKAGE) onGone?.invoke() }
        override fun onPackageAdded(packageName: String, user: UserHandle) { if (packageName == Smartspacer.PACKAGE) check() }
        override fun onPackageChanged(packageName: String, user: UserHandle) { if (packageName == Smartspacer.PACKAGE) check() }
        override fun onPackagesAvailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {}
        override fun onPackagesUnavailable(packageNames: Array<out String>, user: UserHandle, replacing: Boolean) {}
    }

    init { launcherApps.registerCallback(packages, main) }

    /** The Smartspacer view is at [index] of the row's [count] views (-1: not in the row); [loops]: the row goes round. */
    fun place(index: Int, count: Int, loops: Boolean) {
        paging.index = index; paging.count = count; paging.loops = loops
        if (index < 0) overlay.unbind() else check()
    }

    /**
     * Binds the panel once Smartspacer can show its page; until then the face says what is missing, and the panel is
     * left alone (never set up, its page would be empty, and a first bind would hide that it was never opened).
     */
    fun check() {
        if (paging.index < 0 || overlay.attached) return
        val need = Smartspacer.need(activity)
        if (need != Smartspacer.Need.READY) { overlay.unbind(); page.show(need); return }
        if (!overlay.bind()) page.show(Smartspacer.Need.STOPPED)
    }

    fun windowAttached() = overlay.attach(wantRight)
    fun state(started: Boolean, resumed: Boolean) = overlay.state(started, resumed)
    fun rowMoved(position: Float) = paging.rowMoved(position)
    fun rowSettled(index: Int) = paging.rowSettled(index)
    fun release() { main.removeCallbacks(attach); launcherApps.unregisterCallback(packages); overlay.unbind() }

    private companion object { const val SETTLE_MS = 900L }
}
