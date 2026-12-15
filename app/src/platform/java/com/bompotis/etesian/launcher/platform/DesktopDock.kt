package com.bompotis.etesian.launcher.platform

import android.app.ActivityManager
import android.app.ActivityTaskManager
import android.app.TaskStackListener
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Insets
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.os.SystemProperties
import android.util.Log
import android.view.Gravity
import android.view.InsetsFrameProvider
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import com.bompotis.etesian.launcher.AppInfo
import com.bompotis.etesian.launcher.AppRepository
import com.bompotis.etesian.launcher.HomeActivity
import com.bompotis.etesian.launcher.IconFactory
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.RunningApps
import com.bompotis.etesian.launcher.SystemTasks

/**
 * The desktop's dock (PC builds): the light floating strip of the Etesian desktop (etesian-design, docs/21-desktop.md,
 * XShellDock), on the left edge, centred and only as long as its icons. Order: Overview | pinned and running apps |
 * recycle bin. A system panel window, so it stays over the app windows; it reserves its strip of the screen, so a
 * maximised window stops at its edge.
 */
class DesktopDock(base: Context, private val displayId: Int) {
    /** The dock draws on, and opens apps on, its own display: the PC's screen, or a phone's external monitor. */
    private val ctx: Context = base.createWindowContext(
        base.getSystemService(android.hardware.display.DisplayManager::class.java).getDisplay(displayId),
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL, null,
    )

    /** The icons' size, chosen from the dock's menu (etesian_dock_icon, in dp): small 36, medium 44, large 56. */
    private val iconDp = android.provider.Settings.Secure.getInt(ctx.contentResolver, SIZE_KEY, 44).coerceIn(28, 72)
    /** Auto-hide (etesian_dock_autohide): the dock waits off screen, reserves no room, and slides in at the left edge. */
    private val autoHide = android.provider.Settings.Secure.getInt(ctx.contentResolver, HIDE_KEY, 0) == 1

    companion object {
        const val SIZE_KEY = "etesian_dock_icon"
        const val HIDE_KEY = "etesian_dock_autohide"
        private const val TAG = "EtesianDock"
        private const val PREFS = "dock"
        private const val KEY_PINS = "pinned"
        /** First start: these apps are pinned, by label, in this order, when installed. */
        private val DEFAULT_PINS = listOf("Browser", "Files", "Mail", "Feeds", "Music", "Gallery", "Settings")

        /** LineageOS for PCs says so in ro.build.characteristics: its own screen is a desktop. */
        fun isDesktopBuild(): Boolean = SystemProperties.get("ro.build.characteristics").split(',').contains("desktop")

        /**
         * One launcher for phones and PCs: a display is a desktop when it is the PC's screen, or a monitor a phone is
         * connected to that the system gives its own desktop (system decorations; DeX-style). The phone's screen stays
         * the phone home.
         */
        fun isDesktopDisplay(displayId: Int): Boolean =
            if (displayId == android.view.Display.DEFAULT_DISPLAY) isDesktopBuild()
            else runCatching { android.view.WindowManagerGlobal.getWindowManagerService()?.shouldShowSystemDecors(displayId) == true }
                .getOrDefault(false)
    }

    private val main = Handler(Looper.getMainLooper())
    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val density = ctx.resources.displayMetrics.density
    private fun dp(v: Float) = v * density
    private val view = DockView()
    private var shown = false

    /** One item of the strip. [taskId] is the newest task of a running app, or -1. */
    private class Item(val pkg: String, val label: String, val icon: Bitmap, val taskId: Int,
        val component: android.content.ComponentName?, val pinned: Boolean)

    private val tasks = object : TaskStackListener() {
        override fun onTaskStackChanged() {
            // Again a moment later: a task is listed before its app's process counts as running.
            main.post { refresh() }
            main.removeCallbacks(again); main.postDelayed(again, 800)
        }
    }
    private val again = Runnable { refresh() }

    fun start() {
        if (shown) return
        shown = true
        runCatching { wm.addView(view, layoutParams()) }.onFailure { Log.w(TAG, "add", it); shown = false; return }
        runCatching { ActivityTaskManager.getService().registerTaskStackListener(tasks) }.onFailure { Log.w(TAG, "tasks", it) }
        RunningApps.addListener(::refreshItems)
        if (AppRepository.apps.isEmpty()) AppRepository.loadAsync(ctx) { refresh() } else refresh()
    }

    fun stop() {
        if (!shown) return
        shown = false
        runCatching { ActivityTaskManager.getService().unregisterTaskStackListener(tasks) }
        RunningApps.removeListener(::refreshItems)
        main.removeCallbacks(again)
        view.dispose()
        runCatching { wm.removeView(view) }
    }

    private fun refresh() {
        RunningApps.sync(ctx)
        refreshItems()
    }

    private fun refreshItems() {
        val apps = AppRepository.apps
        if (apps.isEmpty()) return
        // Pins name a launcher entry (an app can have several, as Files and Trash); running apps go by package.
        val byComponent = apps.associateBy { it.component.flattenToString() }
        val byPkg = apps.groupBy { it.component.packageName }.mapValues { it.value.first() }
        val running = RunningApps.entries.filter { it.pkg != ctx.packageName }
        val newest = running.groupBy { it.pkg }.mapValues { (_, e) -> e.first().taskId }
        val pinned = pins(apps).mapNotNull { byComponent[it] }
        val pinnedPkgs = pinned.map { it.component.packageName }.toSet()
        val items = pinned.map { Item(it.component.packageName, it.label, it.icon, newest[it.component.packageName] ?: -1, it.component, true) } +
            running.map { it.pkg }.distinct().filter { it !in pinnedPkgs }.mapNotNull { pkg ->
                val icon = byPkg[pkg]?.icon ?: AppRepository.iconFor(ctx, pkg) ?: return@mapNotNull null
                Item(pkg, byPkg[pkg]?.label ?: pkg, icon, newest[pkg] ?: -1, byPkg[pkg]?.component, false)
            }
        val top = runCatching { ActivityTaskManager.getService().getTasks(1, false, false, displayId) }
            .getOrNull()?.firstOrNull()?.topActivity?.packageName
        view.set(items, top)
    }

    private fun pins(apps: List<AppInfo>): List<String> {
        val prefs = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.getString(KEY_PINS, null)?.let { s -> return s.split('\n').filter { it.isNotEmpty() } }
        val first = DEFAULT_PINS.mapNotNull { l -> apps.firstOrNull { it.label == l }?.component?.flattenToString() }.distinct()
        prefs.edit().putString(KEY_PINS, first.joinToString("\n")).apply()
        return first
    }

    private fun open(item: Item) {
        if (item.taskId >= 0 && SystemTasks.start(item.taskId, null)) return
        launch(item, 0)
    }

    /** Starts the item's own launcher entry (Files and Trash are one app with two). */
    private fun launch(item: Item, extraFlags: Int) {
        val intent = (item.component?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it) }
            ?: ctx.packageManager.getLaunchIntentForPackage(item.pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or extraFlags) ?: return
        runCatching { ctx.startActivity(intent, onThisDisplay()) }
    }

    private fun setPinned(item: Item, pin: Boolean) {
        val c = item.component?.flattenToString() ?: return
        val now = pins(AppRepository.apps).toMutableList()
        if (pin && c !in now) now += c
        if (!pin) now.remove(c)
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_PINS, now.joinToString("\n")).apply()
        refreshItems()
    }

    /** Closes every window of the app on this display. */
    private fun closeAll(item: Item) =
        RunningApps.entries.filter { it.pkg == item.pkg }.forEach { SystemTasks.remove(it.taskId) }

    /** A size row: the one in use is shown greyed. The service rebuilds the docks when it changes. */
    private fun sizeItem(label: Int, size: Int, divider: Boolean = false) =
        ShellMenu.Item(ctx.getString(label), null, divider = divider, enabled = size != iconDp) {
            android.provider.Settings.Secure.putInt(ctx.contentResolver, SIZE_KEY, size)
        }

    /** Right-click on a slot: its menu, beside the dock at [x], [y] (screen pixels). */
    private fun menu(slot: Int, items: List<Item>, x: Float, y: Float) {
        fun d(id: Int) = ctx.getDrawable(id)
        val list = when (slot) {
            -1 -> listOf(
                ShellMenu.Item(ctx.getString(R.string.desktop_overview), d(R.drawable.ic_hd_grid)) { overview() },
                ShellMenu.Item(ctx.getString(R.string.desktop_show_desktop), d(R.drawable.ic_hd_home)) { home() },
                sizeItem(R.string.dock_small, 36, divider = true), sizeItem(R.string.dock_medium, 44), sizeItem(R.string.dock_large, 56),
                ShellMenu.Item(ctx.getString(if (autoHide) R.string.dock_keep_shown else R.string.dock_auto_hide), null, divider = true) {
                    android.provider.Settings.Secure.putInt(ctx.contentResolver, HIDE_KEY, if (autoHide) 0 else 1)
                })
            items.size -> listOf(ShellMenu.Item(ctx.getString(R.string.dock_open_bin), d(R.drawable.ic_hd_delete)) { bin() })
            else -> {
                val it = items[slot]
                val running = it.taskId >= 0
                buildList {
                    add(ShellMenu.Item(it.label, null, enabled = false) {})
                    add(ShellMenu.Item(ctx.getString(if (running) R.string.dock_new_window else R.string.dock_open), d(R.drawable.ic_hd_window), divider = true) {
                        launch(it, if (running) Intent.FLAG_ACTIVITY_MULTIPLE_TASK or Intent.FLAG_ACTIVITY_NEW_DOCUMENT else 0)
                    })
                    if (it.component != null) add(ShellMenu.Item(ctx.getString(if (it.pinned) R.string.dock_unpin else R.string.dock_pin), d(R.drawable.ic_hd_pin)) {
                        setPinned(it, !it.pinned)
                    })
                    if (running) add(ShellMenu.Item(ctx.getString(R.string.dock_close), d(R.drawable.ic_hd_close), destructive = true, divider = true) { closeAll(it) })
                }
            }
        }
        ShellMenu.show(ctx, x, y, list)
    }

    private fun home() = runCatching {
        ctx.startActivity(Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), onThisDisplay())
    }

    private fun onThisDisplay() = android.app.ActivityOptions.makeBasic().setLaunchDisplayId(displayId).toBundle()

    private fun overview() = runCatching {
        ctx.startActivity(Intent(ctx, HomeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            .putExtra(HomeActivity.EXTRA_OVERVIEW, true), onThisDisplay())
    }

    private fun bin() = runCatching {
        // Files keeps the recycle bin: its Trash entry opens the window on it.
        ctx.startActivity(Intent(Intent.ACTION_MAIN).setClassName("org.lineageos.pcfiles", "org.lineageos.pcfiles.TrashActivity")
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), onThisDisplay())
    }

    /* ---------- the window ---------- */

    private val icon get() = dp(iconDp.toFloat())
    private val pad get() = dp(6f)
    private val edge get() = dp(8f)          // from the screen edge
    private val shadow get() = dp(32f)        // room for the drop shadow around the strip

    private fun layoutParams() = WindowManager.LayoutParams(
        WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
            // Its shadow margin hangs off the screen's edge, so the strip sits [edge] from it.
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        PixelFormat.TRANSLUCENT,
    ).apply {
        title = "EtesianDock"
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        x = (edge - shadow).toInt()
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // The strip from the screen edge to the dock's far side, the full height: maximised windows stop there.
        val reserve = (edge * 2 + icon + pad * 2).toInt()
        if (!autoHide) providedInsets = arrayOf(
            InsetsFrameProvider(this@DesktopDock, 0, WindowInsets.Type.navigationBars())
                .setSource(InsetsFrameProvider.SOURCE_DISPLAY).setInsetsSize(Insets.of(reserve, 0, 0, 0)),
            InsetsFrameProvider(this@DesktopDock, 0, WindowInsets.Type.tappableElement())
                .setSource(InsetsFrameProvider.SOURCE_DISPLAY).setInsetsSize(Insets.of(reserve, 0, 0, 0)),
        )
    }

    /**
     * The strip, drawn as XShellDock's glass: a dark tinted pane lit from above, a bright top edge, a soft reflection
     * across its upper half, a dark lower edge and a drop shadow; dividers fade out at both ends.
     */
    private inner class DockView : View(ctx) {
        private var items: List<Item> = emptyList()
        private var active: String? = null
        private val NONE = Int.MIN_VALUE
        private var pressed = NONE
        private val overviewIcon: Drawable = ctx.getDrawable(R.drawable.ic_hd_grid)!!.mutate()
        private val binIcon: Drawable = ctx.getDrawable(R.drawable.ic_hd_delete)!!.mutate()
        private val overviewTile by lazy { tile(Color.rgb(0xE9, 0xEA, 0xEC), overviewIcon, Color.rgb(0x2B, 0x2F, 0x36)) }
        private val binTile by lazy { tile(Color.rgb(0x5E, 0x63, 0x6B), binIcon, Color.WHITE) }

        private val pane = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(158, 14, 16, 20)
            setShadowLayer(dp(16f), 0f, dp(10f), Color.argb(128, 0, 0, 0))
        }
        private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = dp(1f) }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dot = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(191, 255, 255, 255) }
        private val bmp = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        private val divider get() = dp(3f)   // a 1 px line with 1 px above and below, as the CSS

        init {
            setLayerType(LAYER_TYPE_HARDWARE, null)
            contentDescription = "Dock"
            // Only the strip takes clicks: the shadow round it lets them through to the windows.
            viewTreeObserver.addOnComputeInternalInsetsListener { info ->
                info.setTouchableInsets(android.view.ViewTreeObserver.InternalInsetsInfo.TOUCHABLE_INSETS_REGION)
                val r = stripRect
                // Hidden: only a sliver at the screen's edge, to bring it back.
                if (hidden) info.touchableRegion.set(0, r.top.toInt(), (shadow - edge + dp(4f)).toInt(), r.bottom.toInt())
                else info.touchableRegion.set(if (autoHide) 0 else r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
            }
        }

        fun set(items: List<Item>, active: String?) {
            val resize = items.size != this.items.size
            this.items = items; this.active = active
            if (resize) requestLayout()
            invalidate()
        }

        /** Slots from the top: -1 Overview, 0..n-1 items, n the bin; with their top edges. */
        private fun slots(): List<Pair<Int, Float>> {
            val out = mutableListOf<Pair<Int, Float>>()
            var y = shadow + pad
            out += -1 to y; y += icon + pad
            if (items.isNotEmpty()) y += divider + pad
            items.indices.forEach { out += it to y; y += icon + pad }
            y += divider + pad
            out += items.size to y
            return out
        }

        private fun stripHeight() = pad + icon + pad + (if (items.isNotEmpty()) divider + pad else 0f) +
            items.size * (icon + pad) + divider + pad + icon + pad

        override fun onMeasure(w: Int, h: Int) =
            setMeasuredDimension((icon + pad * 2 + shadow * 2).toInt(), (stripHeight() + shadow * 2).toInt())

        private val stripRect get() = RectF(shadow, shadow, shadow + icon + pad * 2, shadow + stripHeight())

        override fun onDraw(c: Canvas) {
            val r = stripRect
            val radius = icon * .36f + pad
            c.drawRoundRect(r, radius, radius, pane)
            // lit from above: a light wash over the upper half
            fill.shader = LinearGradient(0f, r.top, 0f, r.bottom,
                intArrayOf(Color.argb(41, 255, 255, 255), Color.argb(13, 255, 255, 255), Color.TRANSPARENT, Color.TRANSPARENT, Color.argb(10, 255, 255, 255)),
                floatArrayOf(0f, .48f, .52f, .99f, 1f), Shader.TileMode.CLAMP)
            c.drawRoundRect(r, radius, radius, fill)
            // the reflection across the upper half
            fill.shader = LinearGradient(0f, r.top, 0f, r.centerY(), Color.argb(36, 255, 255, 255), Color.argb(8, 255, 255, 255), Shader.TileMode.CLAMP)
            c.save(); c.clipRect(r.left, r.top, r.right, r.centerY())
            c.drawRoundRect(RectF(r.left + 1, r.top + 1, r.right - 1, r.bottom - 1), radius, radius, fill); c.restore()
            fill.shader = null
            // rims: a hairline all round, a bright top edge, a dark lower edge
            stroke.color = Color.argb(26, 255, 255, 255); c.drawRoundRect(insetBy(r, .5f), radius, radius, stroke)
            stroke.color = Color.argb(82, 255, 255, 255)
            c.save(); c.clipRect(r.left, r.top, r.right, r.top + radius); c.drawRoundRect(insetBy(r, 1f), radius, radius, stroke); c.restore()
            stroke.color = Color.argb(115, 0, 0, 0)
            c.save(); c.clipRect(r.left, r.bottom - radius, r.right, r.bottom); c.drawRoundRect(insetBy(r, 1f), radius, radius, stroke); c.restore()

            val x = r.left + pad
            for ((slot, y) in slots()) {
                when {
                    slot == -1 -> c.drawBitmap(overviewTile, x, y, lit(slot))
                    slot == items.size -> {
                        drawDivider(c, r, y - pad - divider)
                        c.drawBitmap(binTile, x, y, lit(slot))
                    }
                    else -> {
                        if (slot == 0) drawDivider(c, r, y - pad - divider)
                        val it = items[slot]
                        val dst = RectF(x, y, x + icon, y + icon)
                        c.drawBitmap(it.icon, null, dst, lit(slot))
                        if (it.taskId >= 0) c.drawCircle(x - pad + dp(2f), y + icon / 2, dp(2f), dot)
                    }
                }
            }
        }

        private fun insetBy(r: RectF, d: Float) = RectF(r.left + d, r.top + d, r.right - d, r.bottom - d)

        /** Hover and the focused app brighten their icon (filter: brightness(1.12)). */
        private fun lit(slot: Int): Paint {
            val on = slot == pressed || (slot in items.indices && items[slot].pkg == active)
            bmp.colorFilter = if (on) android.graphics.LightingColorFilter(Color.rgb(255, 255, 255), Color.rgb(20, 20, 20)) else null
            return bmp
        }

        private fun drawDivider(c: Canvas, r: RectF, top: Float) {
            val w = (r.width() - pad * 2) * .6f
            val l = r.centerX() - w / 2
            fill.shader = LinearGradient(l, 0f, l + w, 0f, intArrayOf(Color.TRANSPARENT, Color.argb(56, 255, 255, 255), Color.TRANSPARENT), null, Shader.TileMode.CLAMP)
            c.drawRect(l, top + dp(1f), l + w, top + dp(2f), fill)
            fill.shader = null
        }

        /** A lit squircle of [color] with [glyph] at half its size, as HdSquircle + HdIcon. */
        private fun tile(color: Int, glyph: Drawable, tint: Int): Bitmap {
            val px = icon.toInt()
            val b = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.drawColor(color)
            val g = px / 2; val o = (px - g) / 2
            glyph.setTint(tint); glyph.setBounds(o, o, o + g, o + g); glyph.draw(c)
            return IconFactory.render(android.graphics.drawable.BitmapDrawable(resources, b), px)
        }

        private fun slotAt(y: Float): Int? = slots().firstOrNull { (_, top) -> y >= top && y < top + icon }?.first

        var hidden = autoHide
        private val away = -(edge + icon + pad * 2 + dp(4f))
        // Slides away a moment after the pointer leaves, but not while one of its menus is open.
        private val hideLater: Runnable = object : Runnable {
            override fun run() { if (ShellMenu.isOpen) postDelayed(this, 500) else slide(true) }
        }
        init { if (autoHide) translationX = away }

        private fun slide(hide: Boolean) {
            if (hide == hidden) return
            hidden = hide
            animate().translationX(if (hide) away else 0f).setDuration(160).start()
            // The touchable region follows.
            requestLayout(); invalidate()
        }

        override fun onHoverEvent(e: android.view.MotionEvent): Boolean {
            if (autoHide) {
                removeCallbacks(hideLater)
                if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) postDelayed(hideLater, 600)
                else if (hidden) { slide(false); return true }
            }
            val s = if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) NONE else slotAt(e.y) ?: NONE
            if (s != pressed) {
                pressed = s; invalidate()
                // The item's name beside it, after a moment's rest (the shell's tooltips).
                if (s == NONE) tip.hide() else {
                    val loc = IntArray(2).also { getLocationOnScreen(it) }
                    val top = slots().first { it.first == s }.second
                    val label = when (s) { -1 -> ctx.getString(R.string.desktop_overview); items.size -> ctx.getString(R.string.dock_bin); else -> items[s].label }
                    tip.show(label, loc[0] + stripRect.right + dp(8f), loc[1] + top + icon / 2)
                }
            }
            return true
        }

        fun dispose() { tip.hide(); ShellMenu.dismiss() }

        private var secondary = false
        private val tip = ShellTooltip(ctx)

        override fun onTouchEvent(e: android.view.MotionEvent): Boolean {
            if (!stripRect.contains(e.x, e.y)) return false
            tip.hide()
            if (e.actionMasked == android.view.MotionEvent.ACTION_DOWN && e.isButtonPressed(android.view.MotionEvent.BUTTON_SECONDARY)) {
                val s = slotAt(e.y) ?: return true
                val loc = IntArray(2).also { getLocationOnScreen(it) }
                val top = slots().first { it.first == s }.second
                menu(s, items, loc[0] + stripRect.right + dp(8f), loc[1] + top)
                secondary = true
                return true
            }
            if (secondary) { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) secondary = false; return true }
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                when (val s = slotAt(e.y)) {
                    null -> {}
                    -1 -> overview()
                    items.size -> bin()
                    else -> open(items[s])
                }
            }
            return true
        }
    }
}
