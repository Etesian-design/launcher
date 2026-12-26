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
 * The AI workspace ([ai]) has a card of its own before the '+', which takes events and applications too ([AiCard]).
 */
class WorkspaceRow(context: Context, private val displayId: () -> Int) : HorizontalScrollView(context) {
    companion object {
        const val HEIGHT_DP = 99f + 8f + 16f + 22f
        private const val ACCENT = 0xFF0067BC.toInt()   // --hd-accent
        private const val DIVIDER = 0x29FFFFFF          // --hd-c-divider on dark
        /** The drag label Open windows gives a window card, followed by the task id. */
        const val DRAG_TASK = "etesian-task:"

        /** A workspace's windows as plain shapes on its card. */
        internal fun shapes(c: Canvas, v: View, windows: List<RectF>, paint: Paint) {
            val density = v.resources.displayMetrics.density
            val pad = v.dp(6f).toFloat()
            val w = v.width - 2 * pad; val h = v.height - 2 * pad
            windows.forEach { r ->
                val box = RectF(pad + r.left * w, pad + r.top * h, pad + r.right * w, pad + r.bottom * h)
                paint.color = 0xFF2A2A2A.toInt(); c.drawRoundRect(box, 4 * density, 4 * density, paint)
                paint.color = 0xFF555555.toInt(); c.drawRect(box.left, box.top, box.right, box.top + v.dp(4f), paint)
            }
        }
    }

    /** The AI workspace, as the row needs it ([AiDesktop]); [state] null: there is none, and the row knows nothing of it. */
    interface Ai {
        val state: AiState?
        /** Its page is open: its card is the lit one. */
        val open: Boolean
        fun open(yes: Boolean)
        fun face(a: AiAgent): android.graphics.Bitmap?
        fun icon(pkg: String): android.graphics.Bitmap?
        fun takes(e: DragEvent): Boolean
        fun drop(e: DragEvent)
    }
    var ai: Ai? = null
    /** Its workspace of the system, as of the last [refresh]; null when it has none. */
    var aiDesk: Platform.Desk? = null; private set
    /** Workspaces, or the windows in them, changed. */
    var onDesks: (() -> Unit)? = null
    val aiCard by lazy { AiCard(context) { ai } }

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
        val a = ai?.takeIf { it.state != null }
        val shown = if (state == null && a == null) GONE else VISIBLE
        if (shown != visibility) { visibility = shown; onShownChanged?.invoke() }
        val focused = aiCard.takeIf { a != null }?.isFocused == true
        (aiCard.parent as? android.view.ViewGroup)?.removeView(aiCard)
        row.removeAllViews()
        aiDesk = if (a == null || ws == null) null else AiDesk.get(context).of(ws.all())
        val lit = a?.open == true
        if (state != null) {
            val (desks, current) = state
            desks.filter { it.id != aiDesk?.id }.forEachIndexed { i, d ->
                val name = d.full?.let { appLabel(it) } ?: "Desktop ${i + 1}"
                val now = d.id == current
                row.addView(item(card(d, now && !lit, ws) { if (lit) a?.open(false); if (!now) ws.activate(d.id) }, name, now && !lit, full = d.full != null))
            }
        }
        if (a != null) {
            // Without the system's workspaces there is the one desktop to go back to.
            if (state == null) row.addView(item(card(Platform.Desk(0, emptyList()), !lit, null) { a.open(false) }, context.getString(R.string.desktop_name), !lit))
            aiCard.desk = aiDesk
            row.addView(item(aiCard, context.getString(R.string.ai_workspace), lit))
            if (focused) aiCard.requestFocus()
        }
        if (state != null) row.addView(item(addCard(ws), "", false))
        onDesks?.invoke()
    }

    /** A drag has begun: the AI workspace's card is brought into sight. */
    internal fun showAi() { (aiCard.parent as? View)?.let { v -> if (v.right > scrollX + width || v.left < scrollX) smoothScrollTo(v.right - width + dp(20f), 0) } }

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

    private fun card(d: Platform.Desk, current: Boolean, ws: Platform.Workspaces?, onClick: () -> Unit) = object : View(context) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val icon = d.full?.let { runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull() }
        override fun onDraw(c: Canvas) {
            icon?.let { ic ->
                val s = dp(40f)
                ic.setBounds((width - s) / 2, (height - s) / 2, (width + s) / 2, (height + s) / 2); ic.draw(c)
                return
            }
            shapes(c, this, d.windows, paint)
        }
    }.apply {
        background = bg(current, false, d.full != null)
        contentDescription = (d.full?.let { "${appLabel(it)}, full screen, " } ?: "") + if (current) "Current workspace" else "Workspace"
        layoutParams = LinearLayout.LayoutParams(dp(176f), dp(99f))
        setOnClickListener { if (!current) onClick() }
        if (ws == null) return@apply
        // A full-screen app's workspace goes when the app leaves full screen: nothing to remove, nothing to drop.
        if (d.full == null) {
            setOnLongClickListener { menu(this, d, ws); true }
            setOnContextClickListener { menu(this, d, ws); true }
        }
        setOnDragListener { v, e ->
            // Several windows picked together go together; what is no window stays out.
            val load = e.localState as? DeskLoad
            val task = if (load != null && load.windows == null) null else e.clipDescription?.label?.toString()?.removePrefix(DRAG_TASK)?.toIntOrNull()
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> task != null && d.full == null
                DragEvent.ACTION_DRAG_ENTERED -> { v.background = bg(current, true); true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { v.background = bg(current, false, d.full != null); true }
                DragEvent.ACTION_DROP -> { (load?.windows ?: listOfNotNull(task)).forEach { ws.moveTask(it, d.id) }; true }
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
