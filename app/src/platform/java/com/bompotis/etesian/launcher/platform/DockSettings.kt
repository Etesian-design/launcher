package com.bompotis.etesian.launcher.platform

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.R

/**
 * "Edit dock…" (etesian-design XDockSettings): a card beside the dock with the icon size (32 to 72 px) and whether the
 * dock stays shown or hides itself. Changes are saved as the Secure settings the docks watch, so every dock follows.
 * The design's position, style and widget rows wait for a dock that can do them.
 */
class DockSettings private constructor(private val ctx: Context, private val atX: Int, private val atY: Int, private val anchor: ShellMenu.Anchor) {
    companion object {
        private var open: DockSettings? = null
        private const val ACCENT = 0xFF3B82F6.toInt()

        /** Opens the card with its [anchor] corner at ([x], [y]), the side away from the dock. */
        fun show(ctx: Context, x: Int, y: Int, anchor: ShellMenu.Anchor = ShellMenu.Anchor.TOP_START) {
            ShellMenu.dismiss(); ShellTooltip.hideAll()
            open?.close()
            open = DockSettings(ctx, x, y, anchor).also { it.add() }
        }
    }

    private val wm = ctx.getSystemService(WindowManager::class.java)
    private val cr = ctx.contentResolver
    private fun dp(v: Float) = (v * ctx.resources.displayMetrics.density).toInt()
    private val divider = 0x29FFFFFF
    private val secondary = 0x99FFFFFF.toInt()

    private val root = object : FrameLayout(ctx) {
        override fun dispatchKeyEvent(e: KeyEvent): Boolean {
            if (e.keyCode == KeyEvent.KEYCODE_ESCAPE) { if (e.action == KeyEvent.ACTION_UP) close(); return true }
            return super.dispatchKeyEvent(e)
        }
        override fun onTouchEvent(e: MotionEvent): Boolean { if (e.actionMasked == MotionEvent.ACTION_DOWN) close(); return true }
    }

    private fun text(s: String, sizeSp: Float, color: Int = Color.WHITE, light: Boolean = false, bold: Boolean = false) = TextView(ctx).apply {
        text = s; setTextColor(color); setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        typeface = if (light) N9.FONT_LIGHT else if (bold) android.graphics.Typeface.create(N9.FONT, android.graphics.Typeface.BOLD) else N9.FONT
    }

    private fun header(s: String) = text(s.uppercase(), 11f, secondary, bold = true).apply {
        letterSpacing = 0.04f
        layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14f); bottomMargin = dp(8f) }
    }

    /** A segmented control: one button per label, the chosen one filled with the accent. */
    private fun segmented(labels: List<String>, chosen: Int, onPick: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(ctx).apply {
            background = GradientDrawable().apply { cornerRadius = dp(6f).toFloat(); setStroke(1, divider) }
            clipToOutline = true
        }
        fun paint(sel: Int) = labels.indices.forEach { i ->
            (row.getChildAt(i) as TextView).apply {
                background = if (i == sel) GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF6FA2F8.toInt(), ACCENT)) else null
                typeface = android.graphics.Typeface.create(N9.FONT, if (i == sel) android.graphics.Typeface.BOLD else android.graphics.Typeface.NORMAL)
            }
        }
        labels.forEachIndexed { i, l ->
            row.addView(text(l, 12f).apply {
                gravity = Gravity.CENTER
                setOnClickListener { paint(i); onPick(i) }
            }, LinearLayout.LayoutParams(0, dp(34f), 1f))
        }
        paint(chosen)
        return row
    }

    private fun add() {
        val size = Settings.Secure.getInt(cr, DesktopDock.SIZE_KEY, 44)
        val hide = Settings.Secure.getInt(cr, DesktopDock.HIDE_KEY, 0) == 1
        val pos = Settings.Secure.getInt(cr, DesktopDock.POS_KEY, DesktopDock.LEFT)
        val card = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20f), dp(18f), dp(20f), dp(14f))
            background = GradientDrawable().apply { setColor(0xF7141414.toInt()); cornerRadius = dp(8f).toFloat(); setStroke(1, divider) }
            elevation = dp(16f).toFloat()
            isClickable = true
        }
        card.addView(text(ctx.getString(R.string.dock_settings_title), 26f, light = true))
        val sizeHead = header(ctx.getString(R.string.dock_settings_size, size))
        card.addView(sizeHead)
        card.addView(SeekBar(ctx).apply {
            max = (72 - 32) / 4; progress = (size.coerceIn(32, 72) - 32) / 4
            progressTintList = android.content.res.ColorStateList.valueOf(ACCENT)
            thumbTintList = android.content.res.ColorStateList.valueOf(Color.WHITE)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar, p: Int, user: Boolean) { sizeHead.text = ctx.getString(R.string.dock_settings_size, 32 + p * 4).uppercase() }
                override fun onStartTrackingTouch(s: SeekBar) {}
                // The docks are built again at the new size once the thumb is let go.
                override fun onStopTrackingTouch(s: SeekBar) { Settings.Secure.putInt(cr, DesktopDock.SIZE_KEY, 32 + s.progress * 4) }
            })
        }, LinearLayout.LayoutParams(-1, -2))
        // The order the edges sit on screen; the values are DesktopDock's.
        card.addView(header(ctx.getString(R.string.dock_settings_position)))
        card.addView(segmented(listOf(ctx.getString(R.string.dock_settings_left), ctx.getString(R.string.dock_settings_bottom), ctx.getString(R.string.dock_settings_right)), pos) {
            Settings.Secure.putInt(cr, DesktopDock.POS_KEY, it)
        }, LinearLayout.LayoutParams(-1, -2))
        card.addView(header(ctx.getString(R.string.dock_settings_visibility)))
        card.addView(segmented(listOf(ctx.getString(R.string.dock_settings_always), ctx.getString(R.string.dock_settings_autohide)), if (hide) 1 else 0) {
            Settings.Secure.putInt(cr, DesktopDock.HIDE_KEY, it)
        }, LinearLayout.LayoutParams(-1, -2))
        // Done, at the end of a footer under a divider.
        card.addView(View(ctx).apply { setBackgroundColor(divider) }, LinearLayout.LayoutParams(-1, 1).apply { topMargin = dp(16f) })
        card.addView(text(ctx.getString(R.string.dock_settings_done), 13f, bold = true).apply {
            gravity = Gravity.CENTER
            setPadding(dp(18f), 0, dp(18f), 0)
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(0xFF6FA2F8.toInt(), ACCENT)).apply { cornerRadius = dp(6f).toFloat() }
            setOnClickListener { close() }
        }, LinearLayout.LayoutParams(-2, dp(32f)).apply { gravity = Gravity.END; topMargin = dp(12f) })
        root.addView(card, FrameLayout.LayoutParams(dp(380f), -2).apply {
            leftMargin = if (anchor == ShellMenu.Anchor.TOP_END) atX - dp(380f) else atX; topMargin = atY
        })
        root.isFocusableInTouchMode = true
        runCatching {
            wm.addView(root, WindowManager.LayoutParams(-1, -1, WindowManager.LayoutParams.TYPE_NAVIGATION_BAR_PANEL,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT).apply {
                gravity = Gravity.TOP or Gravity.START; title = "EtesianDockSettings"; setFitInsetsTypes(0)
            })
            root.requestFocus()
        }.onFailure { open = null }
        // Keep it on screen once its height is known.
        // Placed once its size is known: away from the dock and on screen.
        card.visibility = View.INVISIBLE
        card.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                if (root.height == 0) return
                card.removeOnLayoutChangeListener(this)
                // Its full height: laid out at its anchor it only got the room below that.
                card.measure(View.MeasureSpec.makeMeasureSpec(dp(380f), View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
                val h = card.measuredHeight
                val lp = card.layoutParams as FrameLayout.LayoutParams
                if (anchor == ShellMenu.Anchor.BOTTOM_START) lp.topMargin = atY - h
                lp.leftMargin = lp.leftMargin.coerceIn(dp(8f), maxOf(dp(8f), root.width - dp(380f) - dp(8f)))
                lp.topMargin = lp.topMargin.coerceIn(0, maxOf(0, root.height - h - dp(8f)))
                // A new layout asked for during this one would be dropped.
                card.post { card.layoutParams = lp; card.visibility = View.VISIBLE }
            }
        })
    }

    private fun close() {
        if (open === this) open = null
        runCatching { wm.removeView(root) }
    }
}
