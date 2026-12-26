package com.bompotis.etesian.launcher

import android.content.ClipData
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Point
import android.graphics.Rect
import android.graphics.RectF
import android.os.Bundle
import android.text.TextPaint
import android.text.TextUtils
import android.text.format.DateUtils
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.RecyclerView

/** The colours and sizes of the desktop menu's AI workspace (etesian-design XAiWorkspace, on black). */
internal object AiLook {
    const val ACCENT = 0xFF4591FF.toInt()
    const val DROP = 0xFF132947.toInt()
    const val SECONDARY = 0xB3FFFFFF.toInt()
    const val SURFACE = 0xFF141414.toInt()
    const val EDGE = 0x29FFFFFF
    const val SMALL = 13f
    const val XSMALL = 12f
}

/** An event as a text for the agents. [note]: a line about it, "Event, today 14:00". */
class AiText(val title: String, val text: String, val from: String, val note: String)

/** Something in the desktop menu that can be dragged into the AI workspace; the same [key] is the same thing. */
sealed class DeskThing(val key: String, val label: String, val icon: Bitmap?) {
    /** An entry of the Events view; [text] is made when it is dropped, off the main thread. */
    class Event(key: String, label: String, icon: Bitmap?, val text: (Context) -> AiText) : DeskThing("event:$key", label, icon)
    /** An open window, or the two of a split pair. */
    class Window(val tasks: List<Int>, label: String, icon: Bitmap?) : DeskThing("window:${tasks.first()}", label, icon)
    class App(val app: AppInfo) : DeskThing("app:${app.component.flattenToShortString()}:${app.user.hashCode()}", app.label, app.icon)
}

/** What one drag carries (the drag's local state). */
class DeskLoad(val things: List<DeskThing>) {
    /** The windows' tasks when there is nothing else: what an ordinary workspace takes. */
    val windows: List<Int>? get() = things.map { (it as? DeskThing.Window)?.tasks ?: return null }.flatten()
}

/** What the user picked with Ctrl + click in the menu's panes, to drag together. Only while there is an AI workspace to drag to ([on]). */
class DeskPicks(val on: () -> Boolean) {
    private val picked = LinkedHashMap<String, DeskThing>()
    private val listeners = mutableListOf<() -> Unit>()
    fun listen(l: () -> Unit) { listeners += l }
    private fun changed() = listeners.forEach { it() }

    val size get() = picked.size
    fun has(things: List<DeskThing>) = things.isNotEmpty() && things.all { it.key in picked }
    fun toggle(things: List<DeskThing>) {
        if (has(things)) things.forEach { picked -= it.key } else things.forEach { picked[it.key] = it }
        changed()
    }
    fun clear() { if (picked.isNotEmpty()) { picked.clear(); changed() } }

    /** What goes with a drag of [things]: all that is picked when they are among it, and they alone otherwise. */
    fun with(things: List<DeskThing>): List<DeskThing> = if (has(things)) things + picked.values.filter { p -> things.none { it.key == p.key } } else things

    fun drag(v: View, things: List<DeskThing>): Boolean {
        val all = with(things)
        val first = all.firstOrNull() ?: return false
        val task = (first as? DeskThing.Window)?.tasks?.first()
        val label = if (task != null) WorkspaceRow.DRAG_TASK + task else "etesian-ai"
        // One window alone is dragged as ever, by its picture.
        val shadow = if (all.size == 1 && task != null) View.DragShadowBuilder(v) else StackShadow(v, all)
        return v.startDragAndDrop(ClipData(label, arrayOf("text/plain"), ClipData.Item("")), shadow, DeskLoad(all), if (shadow is StackShadow) View.DRAG_FLAG_OPAQUE else 0)
    }
}

/** Up to three of the things as small cards, one over the other, and how many there are (XAiWorkspace, x-aidrag). */
private class StackShadow(v: View, private val things: List<DeskThing>) : View.DragShadowBuilder(v) {
    private val d = v.resources.displayMetrics.density
    private val shown = things.take(3)
    private val rtl = v.layoutDirection == View.LAYOUT_DIRECTION_RTL
    private val words = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { color = N9.TEXT; typeface = N9.FONT; textSize = v.dp(1f) * AiLook.SMALL * v.resources.configuration.fontScale }
    private val row = maxOf(42 * d, words.textSize * 1.3f + 16 * d)
    private val top = 12 * d
    private val width = 226 * d
    private val height = top + shown.size * (row - 6 * d) + 8 * d

    override fun onProvideShadowMetrics(size: Point, touch: Point) {
        size.set(width.toInt(), height.toInt())
        touch.set(((if (rtl) width - 18 * d else 18 * d)).toInt(), (top + 4 * d).toInt())
    }

    override fun onDrawShadow(c: Canvas) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        shown.forEachIndexed { i, t ->
            val y = top + i * (row - 6 * d); val x = i * 8 * d
            val r = if (rtl) RectF(8 * d, y, width - x, y + row) else RectF(x, y, width - 8 * d, y + row)
            p.style = Paint.Style.FILL; p.color = AiLook.SURFACE; c.drawRoundRect(r, 8 * d, 8 * d, p)
            p.style = Paint.Style.STROKE; p.strokeWidth = d; p.color = AiLook.EDGE; c.drawRoundRect(r, 8 * d, 8 * d, p)
            p.style = Paint.Style.FILL; p.color = 0xFFFFFFFF.toInt()
            val s = 26 * d; val left = if (rtl) r.right - 10 * d - s else r.left + 10 * d
            t.icon?.let { c.drawBitmap(it, null, RectF(left, r.centerY() - s / 2, left + s, r.centerY() + s / 2), p) }
            val text = TextUtils.ellipsize(t.label, words, r.width() - s - 29 * d, TextUtils.TruncateAt.END).toString()
            c.drawText(text, if (rtl) left - 9 * d - words.measureText(text) else left + s + 9 * d, r.centerY() - (words.ascent() + words.descent()) / 2, words)
        }
        if (things.size < 2) return
        val n = things.size.toString()
        val bold = TextPaint(words).apply { typeface = N9.FONT_BOLD }
        val w = maxOf(20 * d, bold.measureText(n) + 12 * d); val h = 20 * d
        val b = if (rtl) RectF(0f, 2 * d, w, 2 * d + h) else RectF(width - w, 2 * d, width, 2 * d + h)
        p.color = 0xFF1860C0.toInt(); c.drawRoundRect(b, 6 * d, 6 * d, p)
        c.drawText(n, b.centerX() - bold.measureText(n) / 2, b.centerY() - (bold.ascent() + bold.descent()) / 2, bold)
    }
}

/**
 * Drags out of a pane's [list] with the mouse, and Ctrl + click, for the page to pass its touches to first. [things]: what is at a child of the list, at
 * that place of the screen. A finger scrolls and swipes as ever, and so does the mouse where it moves up or down; only a drag to the
 * side takes a thing along, unless [anyway]. [picture]: what of the child is dragged when it goes alone. While there is no AI workspace nothing at all is different.
 */
class DeskPull(private val list: RecyclerView, private val picks: DeskPicks, private val anyway: Boolean = false, private val picture: (View) -> View = { it },
    private val things: (View, Float, Float) -> List<DeskThing>) {
    enum class Touch { PASS, TAKE, CUT }

    companion object {
        /** Whether a movement is rather to the side than a scroll. */
        fun sideways(dx: Float, dy: Float) = Math.abs(dx) >= Math.abs(dy) * 0.36f
    }

    private var child: View? = null
    private var held: List<DeskThing> = emptyList()
    private var ctrl = false
    private var downX = 0f
    private var downY = 0f
    private val slop = ViewConfiguration.get(list.context).scaledTouchSlop * 0.75f

    init {
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = list.dp(2f).toFloat(); color = AiLook.ACCENT }
        list.addItemDecoration(object : RecyclerView.ItemDecoration() {
            override fun onDrawOver(c: Canvas, rv: RecyclerView, s: RecyclerView.State) {
                if (picks.size == 0) return
                for (i in 0 until rv.childCount) {
                    val v = rv.getChildAt(i)
                    if (!picks.has(at(v))) continue
                    val e = line.strokeWidth / 2 + 1
                    c.drawRoundRect(v.left + v.translationX + e, v.top + v.translationY + e, v.right + v.translationX - e, v.bottom + v.translationY - e, rv.dp(8f).toFloat(), rv.dp(8f).toFloat(), line)
                }
            }
        })
        picks.listen { list.invalidateItemDecorations(); list.invalidate() }
        // Without a mouse: a screen reader offers to add it.
        list.addOnChildAttachStateChangeListener(object : RecyclerView.OnChildAttachStateChangeListener {
            override fun onChildViewAttachedToWindow(v: View) {
                (v.getTag(R.id.ai_add_action) as? Int)?.let { ViewCompat.removeAccessibilityAction(v, it); v.setTag(R.id.ai_add_action, null) }
                if (!picks.on() || add == null) return
                v.setTag(R.id.ai_add_action, ViewCompat.addAccessibilityAction(v, v.context.getString(R.string.ai_add_here)) { _, _: Any? ->
                    at(v).let { t -> if (t.isEmpty()) false else { add?.invoke(t); true } }
                })
            }
            override fun onChildViewDetachedFromWindow(v: View) {}
        })
    }

    /** Puts things in without a drag. */
    var add: ((List<DeskThing>) -> Unit)? = null

    private fun at(v: View): List<DeskThing> = IntArray(2).also { v.getLocationOnScreen(it) }.let { things(v, it[0] + v.width / 2f, it[1] + v.height / 2f) }

    fun onTouch(e: MotionEvent): Touch {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                child = null; held = emptyList()
                if (!picks.on() || !e.isFromSource(InputDevice.SOURCE_MOUSE) || e.buttonState and MotionEvent.BUTTON_PRIMARY.inv() != 0) return Touch.PASS
                val at = IntArray(2).also { list.getLocationOnScreen(it) }
                val v = list.findChildViewUnder(e.rawX - at[0], e.rawY - at[1]) ?: return Touch.PASS
                held = things(v, e.rawX, e.rawY)
                if (held.isEmpty()) return Touch.PASS
                child = v; downX = e.rawX; downY = e.rawY
                ctrl = e.metaState and KeyEvent.META_CTRL_ON != 0
                return if (ctrl) Touch.TAKE else Touch.PASS
            }
            MotionEvent.ACTION_MOVE -> {
                val v = child ?: return Touch.PASS
                val dx = e.rawX - downX; val dy = e.rawY - downY
                if (Math.hypot(dx.toDouble(), dy.toDouble()) <= slop) return if (ctrl) Touch.TAKE else Touch.PASS
                child = null
                if (!ctrl && !anyway && !sideways(dx, dy)) return Touch.PASS
                if (ctrl && !picks.has(held)) picks.toggle(held)
                v.cancelLongPress()
                picks.drag(picture(v), held)
                return if (ctrl) Touch.TAKE else Touch.CUT
            }
            MotionEvent.ACTION_UP -> {
                val v = child
                child = null
                if (v != null && ctrl) { picks.toggle(held); return Touch.TAKE }
            }
            MotionEvent.ACTION_CANCEL -> child = null
        }
        return Touch.PASS
    }

    /** What a page's dispatchTouchEvent does first: true when the touch is not for its views any more. */
    inline fun first(e: MotionEvent, rest: (MotionEvent) -> Unit): Boolean = when (onTouch(e)) {
        Touch.PASS -> false
        Touch.TAKE -> true
        Touch.CUT -> { MotionEvent.obtain(e).also { it.action = MotionEvent.ACTION_CANCEL; rest(it); it.recycle() }; true }
    }
}

/** Times as the agents and the tray are told them: in full, as "5 min ago" would be wrong an hour later. */
internal object DeskTime {
    private const val DAY = DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_YEAR or DateUtils.FORMAT_SHOW_WEEKDAY

    fun full(ctx: Context, at: Long): String = DateUtils.formatDateTime(ctx, at, DAY or DateUtils.FORMAT_SHOW_TIME)
    /** Of an entry that lasts all day the times are in UTC. */
    fun range(ctx: Context, from: Long, to: Long, allDay: Boolean): String =
        if (allDay) DateUtils.formatDateRange(ctx, java.util.Formatter(), from, maxOf(from, to), DAY, "UTC").toString()
        else DateUtils.formatDateRange(ctx, from, maxOf(from, to), DAY or DateUtils.FORMAT_SHOW_TIME)

    /** "Event, today 14:00"; [at] null: today, with no time. */
    fun note(ctx: Context, at: Long?): String = ctx.getString(R.string.ai_note_event, when {
        at == null -> ctx.getString(R.string.ai_today)
        DateUtils.isToday(at) -> ctx.getString(R.string.ai_today_at, android.text.format.DateFormat.getTimeFormat(ctx).format(at))
        else -> DateUtils.formatDateTime(ctx, at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_ALL)
    })
}
