package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.DragEvent
import android.view.Gravity
import android.view.View
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The Overview's workspace row, along the top of Open windows (etesian-design XWorkspaces): a card per workspace with
 * its windows as plain shapes, the current one lit, '+' adding an empty one. A click switches; a right-click or long
 * press offers Remove; a window dragged from Open windows onto a card moves there. Hidden while there is no shell.
 */
class WorkspaceRow(context: Context, private val displayId: () -> Int) : HorizontalScrollView(context) {
    companion object {
        const val HEIGHT_DP = 99f + 8f + 16f + 22f
        private const val ACCENT = 0xFF0067BC.toInt()   // --hd-accent
        private const val DIVIDER = 0x29FFFFFF          // --hd-c-divider on dark
        /** The drag label Open windows gives a window card, followed by the task id. */
        const val DRAG_TASK = "etesian-task:"
    }

    private val density = resources.displayMetrics.density
    private fun dp(v: Float) = (v * density).toInt()
    private val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(4f), 0, 0) }

    init {
        isHorizontalScrollBarEnabled = false
        isFillViewport = false
        addView(row)
        setPadding(dp(10f), 0, dp(10f), 0)
        clipToPadding = false
    }

    /** Called when the row appears or goes, so Open windows makes room for it. */
    var onShownChanged: (() -> Unit)? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        refresh()
    }

    fun refresh() {
        val ws = Platform.workspaces
        ws?.onChanged = { if (isAttachedToWindow) refresh() }
        val state = ws?.desks(displayId())
        val shown = if (state == null) GONE else VISIBLE
        if (shown != visibility) { visibility = shown; onShownChanged?.invoke() }
        row.removeAllViews()
        state ?: return
        val (desks, current) = state
        desks.forEachIndexed { i, d ->
            val name = d.full?.let { appLabel(it) } ?: "Desktop ${i + 1}"
            row.addView(item(card(d, d.id == current, ws), name, d.id == current, full = d.full != null))
        }
        row.addView(item(addCard(ws), "", false))
    }

    private fun appLabel(pkg: String) = runCatching {
        context.packageManager.let { pm -> pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)).toString() }
    }.getOrDefault(pkg)

    private fun item(card: View, name: String, current: Boolean, full: Boolean = false) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        addView(card)
        addView(TextView(context).apply {
            text = name
            textSize = 13f
            setTextColor(if (current) 0xFFFFFFFF.toInt() else 0x99FFFFFF.toInt())
            typeface = if (current) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            gravity = Gravity.CENTER
            // A full-screen app's workspace: its name and the full-screen mark.
            if (full) {
                val mark = context.getDrawable(R.drawable.ic_hd_fullscreen)?.mutate()
                mark?.setTint(currentTextColor); mark?.setBounds(0, 0, dp(12f), dp(12f))
                setCompoundDrawablesRelative(null, null, mark, null); compoundDrawablePadding = dp(4f)
            }
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(8f) })
        layoutParams = LinearLayout.LayoutParams(-2, -2).apply { rightMargin = dp(18f) }
    }

    private fun bg(current: Boolean, drop: Boolean, full: Boolean = false) = GradientDrawable().apply {
        cornerRadius = 8 * density
        setColor(if (drop) 0xFF0A2A44.toInt() else if (full) 0xFF1E1E1E.toInt() else 0xFF000000.toInt())
        when {
            drop -> setStroke(dp(2f), ACCENT, 6 * density, 4 * density)
            current -> setStroke(dp(3f), ACCENT)
            else -> setStroke(1, DIVIDER)
        }
    }

    private fun card(d: Platform.Desk, current: Boolean, ws: Platform.Workspaces) = object : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val icon = d.full?.let { runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull() }
        override fun onDraw(c: Canvas) {
            icon?.let { ic ->
                val s = dp(40f)
                ic.setBounds((width - s) / 2, (height - s) / 2, (width + s) / 2, (height + s) / 2); ic.draw(c)
                return
            }
            val pad = dp(6f).toFloat()
            val w = width - 2 * pad; val h = height - 2 * pad
            d.windows.forEach { r ->
                val box = RectF(pad + r.left * w, pad + r.top * h, pad + r.right * w, pad + r.bottom * h)
                paint.color = 0xFF2A2A2A.toInt(); c.drawRoundRect(box, 4 * density, 4 * density, paint)
                paint.color = 0xFF555555.toInt(); c.drawRect(box.left, box.top, box.right, box.top + dp(4f), paint)
            }
        }
    }.apply {
        background = bg(current, false, d.full != null)
        contentDescription = (d.full?.let { "${appLabel(it)}, full screen, " } ?: "") + if (current) "Current workspace" else "Workspace"
        layoutParams = LinearLayout.LayoutParams(dp(176f), dp(99f))
        setOnClickListener { if (!current) ws.activate(d.id) }
        // A full-screen app's workspace goes when the app leaves full screen: nothing to remove, nothing to drop.
        if (d.full == null) {
            setOnLongClickListener { menu(this, d, ws); true }
            setOnContextClickListener { menu(this, d, ws); true }
        }
        setOnDragListener { v, e ->
            val task = e.clipDescription?.label?.toString()?.removePrefix(DRAG_TASK)?.toIntOrNull()
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> task != null && d.full == null
                DragEvent.ACTION_DRAG_ENTERED -> { v.background = bg(current, true); true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { v.background = bg(current, false, d.full != null); true }
                DragEvent.ACTION_DROP -> { task?.let { ws.moveTask(it, d.id) }; true }
                else -> true
            }
        }
    }

    private fun menu(anchor: View, d: Platform.Desk, ws: Platform.Workspaces) {
        val activity = context as? android.app.Activity ?: return
        val at = IntArray(2).also { anchor.getLocationOnScreen(it) }
        Platform.shellMenu?.invoke(activity, at[0] + anchor.width / 2f, at[1] + anchor.height.toFloat(),
            listOf(Platform.MenuRow("Remove workspace", R.drawable.ic_hd_delete, true) { ws.remove(d.id) }))
    }

    private fun addCard(ws: Platform.Workspaces) = TextView(context).apply {
        text = "+"
        textSize = 28f
        gravity = Gravity.CENTER
        setTextColor(0x99FFFFFF.toInt())
        contentDescription = "Add a workspace"
        background = GradientDrawable().apply { cornerRadius = 8 * density; setStroke(dp(2f), 0x40FFFFFF) }
        layoutParams = LinearLayout.LayoutParams(dp(99f), dp(99f))
        setOnClickListener { ws.create(displayId()) }
    }
}
