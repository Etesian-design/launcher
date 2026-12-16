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
    /** Auto-hide (etesian_dock_autohide): the dock waits off screen, reserves no room, and slides in from its screen edge. */
    private val hideSetting = android.provider.Settings.Secure.getInt(ctx.contentResolver, HIDE_KEY, 0) == 1
    /** Hidden until the pointer reaches its edge: the user's setting, or a full screen window on this monitor. */
    private val autoHide get() = hideSetting || fullScreen
    /** Which screen edge it keeps to (etesian_dock_position): 0 left, 1 bottom, 2 right. */
    private val side = android.provider.Settings.Secure.getInt(ctx.contentResolver, POS_KEY, LEFT).coerceIn(LEFT, RIGHT)
    private val horizontal get() = side == BOTTOM

    companion object {
        const val SIZE_KEY = "etesian_dock_icon"
        const val HIDE_KEY = "etesian_dock_autohide"
        const val POS_KEY = "etesian_dock_position"
        const val LEFT = 0
        const val BOTTOM = 1
        const val RIGHT = 2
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
        // A monitor's desktop types on the phone, as DeX does: the on-screen keyboard opens on the phone's screen,
        // so it never covers or pushes the monitor's windows (with a real keyboard plugged in it stays away).
        if (displayId != android.view.Display.DEFAULT_DISPLAY) runCatching {
            android.view.WindowManagerGlobal.getWindowManagerService()
                ?.setDisplayImePolicy(displayId, WindowManager.DISPLAY_IME_POLICY_FALLBACK_DISPLAY)
        }.onFailure { Log.w(TAG, "keyboard policy", it) }
        runCatching { wm.addView(view, layoutParams()) }.onFailure { Log.w(TAG, "add", it); shown = false; return }
        runCatching { ActivityTaskManager.getService().registerTaskStackListener(tasks) }.onFailure { Log.w(TAG, "tasks", it) }
        RunningApps.addListener(::refreshItems)
        if (AppRepository.apps.isEmpty()) AppRepository.loadAsync(ctx) { refresh() } else refresh()
    }

    /** Full screen: a window that has the whole monitor; the dock reserves nothing and waits at its edge, as auto-hide. */
    private var fullScreen = false
    fun setAway(on: Boolean) {
        if (on == fullScreen || !shown) return
        fullScreen = on
        // No reserved edge while full screen; the dock slides out of sight and comes back when the pointer reaches it.
        runCatching { wm.updateViewLayout(view, layoutParams()) }.onFailure { Log.w(TAG, "full screen", it) }
        view.followHide()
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

    private fun open(item: Item, from: android.graphics.Rect? = null) {
        // A monitor's dock brings the app's window to the monitor, even when it was last open on the phone.
        if (item.taskId >= 0 && displayId != android.view.Display.DEFAULT_DISPLAY) bringHere(item.taskId)
        val motion = if (from != null) com.bompotis.etesian.launcher.DeskMotion.from(ctx, from)
            else com.bompotis.etesian.launcher.DeskMotion.still(ctx)
        if (item.taskId >= 0 && SystemTasks.start(item.taskId, motion)) return
        launch(item, 0)
    }

    private fun bringHere(taskId: Int) = runCatching {
        val atm = android.app.ActivityTaskManager.getService()
        val elsewhere = atm.getAllRootTaskInfosOnDisplay(android.view.Display.DEFAULT_DISPLAY).any { it.taskId == taskId }
        if (elsewhere) atm.moveRootTaskToDisplay(taskId, displayId)
    }.onFailure { android.util.Log.w("EtesianDock", "move to display", it) }

    /** Starts the item's own launcher entry (Files and Trash are one app with two). */
    private fun launch(item: Item, extraFlags: Int) {
        val intent = (item.component?.let { Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(it) }
            ?: ctx.packageManager.getLaunchIntentForPackage(item.pkg))
            ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED or extraFlags) ?: return
        runCatching { ctx.startActivity(intent, com.bompotis.etesian.launcher.DeskMotion.open(ctx, displayId)) }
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

    /** "Edit dock…": the dock's settings card beside it. */
    private fun editDock(x: Float, y: Float) = ShellMenu.Item(ctx.getString(R.string.dock_edit), ctx.getDrawable(R.drawable.ic_hd_settings), divider = true) {
        DockSettings.show(ctx, x.toInt(), y.toInt(), anchor())
    }

    /** Right-click on a slot: its menu, beside the dock at [x], [y] (screen pixels). */
    private fun menu(slot: Int, items: List<Item>, x: Float, y: Float) {
        fun d(id: Int) = ctx.getDrawable(id)
        val list = when (slot) {
            -1 -> listOf(
                ShellMenu.Item(ctx.getString(R.string.desktop_overview), d(R.drawable.ic_hd_grid)) { overview() },
                ShellMenu.Item(ctx.getString(R.string.desktop_show_desktop), d(R.drawable.ic_hd_home)) { home() },
                editDock(x, y))
            items.size -> listOf(ShellMenu.Item(ctx.getString(R.string.dock_open_bin), d(R.drawable.ic_hd_delete)) { bin() }, editDock(x, y))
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
                    add(editDock(x, y))
                }
            }
        }
        ShellMenu.show(ctx, x, y, list, anchor())
    }

    /** Menus open away from the dock's edge. */
    private fun anchor() = when (side) {
        RIGHT -> ShellMenu.Anchor.TOP_END
        BOTTOM -> ShellMenu.Anchor.BOTTOM_START
        else -> ShellMenu.Anchor.TOP_START
    }

    private fun home() = runCatching {
        ctx.startActivity(HomeActivity.homeIntent(ctx, displayId), onThisDisplay())
    }

    /** The desktop and the Overview come and go without motion. */
    private fun onThisDisplay() = com.bompotis.etesian.launcher.DeskMotion.still(ctx, displayId)

    private fun overview() = runCatching {
        ctx.startActivity(HomeActivity.homeIntent(ctx, displayId, overview = true), onThisDisplay())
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
        gravity = when (side) {
            RIGHT -> Gravity.END or Gravity.CENTER_VERTICAL
            BOTTOM -> Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            else -> Gravity.START or Gravity.CENTER_VERTICAL
        }
        if (horizontal) y = (edge - shadow).toInt() else x = (edge - shadow).toInt()
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // The strip from the screen edge to the dock's far side, the full height: maximised windows stop there.
        val reserve = (edge * 2 + icon + pad * 2).toInt()
        val insets = when (side) {
            RIGHT -> Insets.of(0, 0, reserve, 0)
            BOTTOM -> Insets.of(0, 0, 0, reserve)
            else -> Insets.of(reserve, 0, 0, 0)
        }
        // Auto-hide (and a full-screen window) reserve nothing; still the same sources, at zero, since a window update
        // that drops them leaves the old inset standing on the display.
        val size = if (autoHide) Insets.NONE else insets
        providedInsets = arrayOf(
            InsetsFrameProvider(this@DesktopDock, 0, WindowInsets.Type.navigationBars())
                .setSource(InsetsFrameProvider.SOURCE_DISPLAY).setInsetsSize(size),
            InsetsFrameProvider(this@DesktopDock, 0, WindowInsets.Type.tappableElement())
                .setSource(InsetsFrameProvider.SOURCE_DISPLAY).setInsetsSize(size),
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
                val sliver = (shadow - edge + dp(4f)).toInt()
                val w = width; val h = height
                if (hidden) when (side) {
                    RIGHT -> info.touchableRegion.set(w - sliver, r.top.toInt(), w, r.bottom.toInt())
                    BOTTOM -> info.touchableRegion.set(r.left.toInt(), h - sliver, r.right.toInt(), h)
                    else -> info.touchableRegion.set(0, r.top.toInt(), sliver, r.bottom.toInt())
                } else when (side) {
                    // With auto-hide the gap to the screen's edge counts too, so the pointer never leaves on the way.
                    RIGHT -> info.touchableRegion.set(r.left.toInt(), r.top.toInt(), if (autoHide) w else r.right.toInt(), r.bottom.toInt())
                    BOTTOM -> info.touchableRegion.set(r.left.toInt(), r.top.toInt(), r.right.toInt(), if (autoHide) h else r.bottom.toInt())
                    else -> info.touchableRegion.set(if (autoHide) 0 else r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt())
                }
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

        override fun onMeasure(w: Int, h: Int) {
            val across = (icon + pad * 2 + shadow * 2).toInt(); val along = (stripHeight() + shadow * 2).toInt()
            if (horizontal) setMeasuredDimension(along, across) else setMeasuredDimension(across, along)
        }

        private val stripRect get() =
            if (horizontal) RectF(shadow, shadow, shadow + stripHeight(), shadow + icon + pad * 2)
            else RectF(shadow, shadow, shadow + icon + pad * 2, shadow + stripHeight())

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

            for ((slot, at) in slots()) {
                // [at] runs along the dock; the icons sit [pad] in from its sides.
                val x = if (horizontal) at else r.left + pad
                val y = if (horizontal) r.top + pad else at
                when {
                    slot == -1 -> c.drawBitmap(overviewTile, x, y, lit(slot))
                    slot == items.size -> {
                        drawDivider(c, r, at - pad - divider)
                        c.drawBitmap(binTile, x, y, lit(slot))
                    }
                    else -> {
                        if (slot == 0) drawDivider(c, r, at - pad - divider)
                        val it = items[slot]
                        val dst = RectF(x, y, x + icon, y + icon)
                        c.drawBitmap(it.icon, null, dst, lit(slot))
                        // The running dot, between the icon and the screen edge.
                        if (it.taskId >= 0) when (side) {
                            RIGHT -> c.drawCircle(x + icon + pad - dp(2f), y + icon / 2, dp(2f), dot)
                            BOTTOM -> c.drawCircle(x + icon / 2, y + icon + pad - dp(2f), dp(2f), dot)
                            else -> c.drawCircle(x - pad + dp(2f), y + icon / 2, dp(2f), dot)
                        }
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

        /** A 1 px line across the dock at [at] along it, fading out at both ends. */
        private fun drawDivider(c: Canvas, r: RectF, at: Float) {
            val colors = intArrayOf(Color.TRANSPARENT, Color.argb(56, 255, 255, 255), Color.TRANSPARENT)
            if (horizontal) {
                val h = (r.height() - pad * 2) * .6f
                val t = r.centerY() - h / 2
                fill.shader = LinearGradient(0f, t, 0f, t + h, colors, null, Shader.TileMode.CLAMP)
                c.drawRect(at + dp(1f), t, at + dp(2f), t + h, fill)
            } else {
                val w = (r.width() - pad * 2) * .6f
                val l = r.centerX() - w / 2
                fill.shader = LinearGradient(l, 0f, l + w, 0f, colors, null, Shader.TileMode.CLAMP)
                c.drawRect(l, at + dp(1f), l + w, at + dp(2f), fill)
            }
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

        private fun slotAt(e: android.view.MotionEvent): Int? {
            val v = if (horizontal) e.x else e.y
            return slots().firstOrNull { (_, top) -> v >= top && v < top + icon }?.first
        }

        /** A slot's icon on the screen, where a window it brings back grows from. */
        fun iconOnScreen(slot: Int): android.graphics.Rect {
            val loc = IntArray(2).also { getLocationOnScreen(it) }
            val at = slots().first { it.first == slot }.second
            val r = stripRect
            val x = loc[0] + (if (horizontal) at else r.left + pad).toInt()
            val y = loc[1] + (if (horizontal) r.top + pad else at).toInt()
            return android.graphics.Rect(x, y, x + icon.toInt(), y + icon.toInt())
        }

        /** Where a slot's menu or tooltip goes: just off the dock's inner side, level with the slot (screen pixels). */
        private fun besides(slot: Int, centred: Boolean): Pair<Float, Float> {
            val loc = IntArray(2).also { getLocationOnScreen(it) }
            val at = slots().first { it.first == slot }.second + if (centred) icon / 2 else 0f
            val r = stripRect
            return when (side) {
                RIGHT -> loc[0] + r.left - dp(8f) to loc[1] + at
                BOTTOM -> loc[0] + at to loc[1] + r.top - dp(8f)
                else -> loc[0] + r.right + dp(8f) to loc[1] + at
            }
        }

        var hidden = autoHide
        private val away = (edge + icon + pad * 2 + dp(4f)) * if (side == LEFT) -1 else 1
        // Slides away a moment after the pointer leaves, but not while one of its menus is open.
        private val hideLater: Runnable = object : Runnable {
            override fun run() { if (ShellMenu.isOpen) postDelayed(this, 500) else slide(true) }
        }
        init { if (autoHide) { if (horizontal) translationY = away else translationX = away } }

        /** Full screen came or went: hide or show to match. */
        fun followHide() { removeCallbacks(hideLater); slide(autoHide) }

        private fun slide(hide: Boolean) {
            if (hide == hidden) return
            hidden = hide
            val to = if (hide) away else 0f
            // Faded too: the part left at the edge for the pointer, and the bar's shadow, must not show over the window.
            (if (horizontal) animate().translationY(to) else animate().translationX(to)).alpha(if (hide) 0f else 1f).setDuration(160).start()
            // The touchable region follows.
            requestLayout(); invalidate()
        }

        override fun onHoverEvent(e: android.view.MotionEvent): Boolean {
            if (autoHide) {
                removeCallbacks(hideLater)
                if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) postDelayed(hideLater, 600)
                else if (hidden) { slide(false); return true }
            }
            val s = if (e.actionMasked == android.view.MotionEvent.ACTION_HOVER_EXIT) NONE else slotAt(e) ?: NONE
            if (s != pressed) {
                pressed = s; invalidate()
                // The item's name beside it, after a moment's rest (the shell's tooltips).
                if (s == NONE) tip.hide() else {
                    val (x, y) = besides(s, centred = true)
                    val label = when (s) { -1 -> ctx.getString(R.string.desktop_overview); items.size -> ctx.getString(R.string.dock_bin); else -> items[s].label }
                    tip.show(label, x, y, when (side) { RIGHT -> ShellTooltip.Side.LEFT; BOTTOM -> ShellTooltip.Side.ABOVE; else -> ShellTooltip.Side.RIGHT })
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
                val s = slotAt(e) ?: return true
                val (x, y) = besides(s, centred = false)
                menu(s, items, x, y)
                secondary = true
                return true
            }
            if (secondary) { if (e.actionMasked == android.view.MotionEvent.ACTION_UP) secondary = false; return true }
            if (e.actionMasked == android.view.MotionEvent.ACTION_UP) {
                when (val s = slotAt(e)) {
                    null -> {}
                    -1 -> overview()
                    items.size -> bin()
                    else -> open(items[s], iconOnScreen(s))
                }
            }
            return true
        }
    }
}
