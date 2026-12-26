package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.view.DragEvent
import android.view.View
import android.widget.LinearLayout

/**
 * The AI workspace's card in the row of workspaces (etesian-design XWorkspaces): its windows as plain shapes with its agents over them, or, while there is
 * nothing in it, what to do. A click opens its page; events, windows, applications, and texts and files of other applications, can be dropped on it.
 */
@SuppressLint("ViewConstructor")
class AiCard(context: Context, private val ai: () -> WorkspaceRow.Ai?) : View(context) {
    var desk: Platform.Desk? = null
        set(v) { field = v; told() }
    private var over = false
    /** A question on what was dropped here is open. */
    var asking = false
        set(v) { field = v; invalidate() }

    private val d = resources.displayMetrics.density
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val picture = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = AiLook.SECONDARY; typeface = N9.FONT; textSize = AiLook.XSMALL * d * resources.configuration.fontScale }

    init {
        layoutParams = LinearLayout.LayoutParams(dp(176f), dp(99f))
        setOnClickListener { ai()?.let { if (!it.open) it.open(true) } }
        setOnDragListener { v, e ->
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> (ai()?.takes(e) == true).also { if (it) v.post { row()?.showAi() } }
                DragEvent.ACTION_DRAG_ENTERED -> { over(true); true }
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> { over(false); true }
                DragEvent.ACTION_DROP -> { ai()?.drop(e); true }
                else -> true
            }
        }
    }

    private fun row() = generateSequence(parent) { it.parent }.firstOrNull { it is WorkspaceRow } as? WorkspaceRow
    private fun over(yes: Boolean) { over = yes; invalidate() }

    /** What is in it, or in its page, changed. */
    fun told() {
        val a = ai(); val s = a?.state
        val names = s?.agents.orEmpty().map { it.name }
        contentDescription = (listOf(context.getString(R.string.ai_workspace)) + names.ifEmpty { if (nothing()) listOf(context.getString(if (Platform.workspaces != null) R.string.ai_empty else R.string.ai_empty_plain)) else emptyList() }).joinToString(", ")
        isSelected = a?.open == true
        invalidate()
    }

    private fun nothing() = ai()?.state?.empty != false && desk?.windows.isNullOrEmpty()

    /** The agents, or with none yet, what else is there, and how many that is. Null: a picture that is still to come; a thing of no application has none. */
    private fun faces(): Pair<List<Bitmap?>, Int> {
        val a = ai(); val s = a?.state ?: return emptyList<Bitmap?>() to 0
        if (s.agents.isNotEmpty()) return s.agents.map(a::face) to s.agents.size
        return (s.apps.map { a.icon(it.pkg) } + s.items.filter { it.from.isNotEmpty() }.map { a.icon(it.from) }) to s.apps.size + s.items.size
    }

    override fun onDraw(c: Canvas) {
        val r = 8 * d; val all = RectF(0f, 0f, width.toFloat(), height.toFloat())
        val drop = over || asking
        fill.color = if (drop) AiLook.DROP else 0xFF000000.toInt()
        c.drawRoundRect(all, r, r, fill)
        WorkspaceRow.shapes(c, this, desk?.windows.orEmpty(), fill)
        line.pathEffect = null
        when {
            drop -> { line.color = AiLook.ACCENT; line.strokeWidth = 2 * d; line.pathEffect = DashPathEffect(floatArrayOf(6 * d, 4 * d), 0f); all.inset(d, d) }
            ai()?.open == true -> { line.color = AiLook.ACCENT; line.strokeWidth = 3 * d; all.inset(1.5f * d, 1.5f * d) }
            else -> { line.color = AiLook.EDGE; line.strokeWidth = 1f; all.inset(0.5f, 0.5f) }
        }
        c.drawRoundRect(all, r, r, line)
        if (nothing()) {
            val w = width - dp(28f)
            val t = context.getString(if (Platform.workspaces != null) R.string.ai_empty else R.string.ai_empty_plain)
            val l = StaticLayout.Builder.obtain(t, 0, t.length, words, w).setAlignment(Layout.Alignment.ALIGN_CENTER).setMaxLines(5).setEllipsize(android.text.TextUtils.TruncateAt.END).build()
            c.save(); c.translate(dp(14f).toFloat(), (height - l.height) / 2f); l.draw(c); c.restore()
            return
        }
        val (faces, total) = faces(); val s = 26 * d; val step = 30 * d
        val fit = ((width - 12 * d) / step).toInt()
        val shown = faces.take(if (total > fit) fit - 1 else fit)
        val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        // From the end of the card inwards, in order.
        val count = shown.size + if (shown.size < total) 1 else 0
        fun x(i: Int) = (count - i) * step - 4 * d + 8 * d
        for (i in 0 until count) {
            val left = if (rtl) x(i) - s else width - x(i)
            val at = RectF(left, height - 8 * d - s, left + s, height - 8 * d)
            val b = shown.getOrNull(i)
            if (b != null) c.drawBitmap(b, null, at, picture)
            else {
                fill.color = N9.BUTTON; c.drawRoundRect(at, 8 * d, 8 * d, fill)
                if (i == shown.size) "+${total - shown.size}".let { n -> words.color = N9.TEXT; c.drawText(n, at.centerX() - words.measureText(n) / 2, at.centerY() - (words.ascent() + words.descent()) / 2, words); words.color = AiLook.SECONDARY }
            }
        }
    }
}
