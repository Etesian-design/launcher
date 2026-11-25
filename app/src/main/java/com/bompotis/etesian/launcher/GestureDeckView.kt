package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.DragEvent
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceManager
import androidx.preference.PreferenceViewHolder
import com.bompotis.etesian.launcher.GestureDeck.Action
import com.bompotis.etesian.launcher.GestureDeck.Card
import com.bompotis.etesian.launcher.GestureDeck.Edge
import com.bompotis.etesian.launcher.GestureDeck.Type

/**
 * Etesian settings → Gestures (2026-11-25, owner): the home screen as a deck of cards, the four edge swipes as hooks
 * around it, a tray of the cards not in use and a row of actions. Hold a card or an action (as on the N9) to drag it;
 * a plain swipe scrolls the row. Tap a card for Move to…. Each section has an N9 info button; its guide shows once as
 * a bubble. Rules: [GestureDeck]; the drop rules mirror canDrop / drop in etesian-design gestureDeck.ts.
 *
 * Every valid change is saved at once. While Applications or the task list is missing the deck stays here only, and
 * nothing but moving those two may change; leaving the page drops it (the saved deck is still the last valid one).
 */
class GestureDeckView(ctx: Context) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private fun px(v: Float) = (v * d).toInt()

    private var deck = Prefs.gestureDeck(ctx)
    private val history = ArrayList<GestureDeck>()
    private val glance = Glance.available(ctx)

    /** What is being dragged or moved: a card (from "deck" at [index], "tray" or "hook:<edge>") or an action. */
    private class Drag(val card: Card? = null, val action: Action? = null, val from: String = "tray", val index: Int = -1)

    // Zones: "deck", "tray", "hook:top" …; their views keep their drop listeners across refreshes.
    private val zones = LinkedHashMap<String, ViewGroup>()
    private val zoneBg = HashMap<String, GradientDrawable>()
    private val hookBody = HashMap<Edge, LinearLayout>()
    private val deckScroll = HorizontalScrollView(ctx)
    private val deckRow = LinearLayout(ctx)
    private val loopLabel = TextView(ctx)
    private val trayRow = LinearLayout(ctx)
    private val actionsRow = Flow(ctx, px(8f), px(8f))
    private val warn = TextView(ctx)
    private val undo = TextView(ctx)
    private val bubbles = HashMap<String, View>()

    init {
        orientation = VERTICAL
        setPadding(px(16f), 0, px(16f), px(20f))
        contentDescription = "Gesture deck"
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        // The guides show once, on the first visit; after that only from the info buttons.
        val first = !prefs.getBoolean(GUIDES_SEEN, false)
        if (first) prefs.edit().putBoolean(GUIDES_SEEN, true).apply()

        header("Home screen and swipes", "deck", "About home screen and swipes", first)
        addView(board(), LayoutParams(-1, -2))
        header("Cards", "cards", "About cards", first)
        trayRow.orientation = HORIZONTAL
        trayRow.gravity = Gravity.CENTER_VERTICAL
        trayRow.setPadding(px(4f), px(8f), px(4f), px(8f))
        val trayScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(trayRow) }
        val tray = FrameLayout(ctx).apply { addView(trayScroll, FrameLayout.LayoutParams(-1, -2)); minimumHeight = px(150f) }
        zone("tray", tray, dashed = true)
        addView(tray, LayoutParams(-1, -2))
        header("Actions", "actions", "About actions", first)
        addView(actionsRow, LayoutParams(-1, -2))

        warn.apply {
            textSize = 14f; setTextColor(0xFFFFB3AB.toInt()); typeface = N9.FONT
            setPadding(px(14f), px(10f), px(14f), px(10f))
            background = GradientDrawable().apply { setColor(0x18FF6B5E); cornerRadius = px(12f).toFloat(); setStroke(px(1f), 0x55FF6B5E) }
            contentDescription = "warning"
        }
        addView(warn, LayoutParams(-1, -2).apply { topMargin = px(14f) })
        val buttons = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        buttons.addView(button("Undo", undo) { undo() })
        buttons.addView(button("Back to N9 defaults", TextView(ctx)) { set(GestureDeck.N9) }, LayoutParams(-2, -2).apply { marginStart = px(8f) })
        addView(buttons, LayoutParams(-1, -2).apply { topMargin = px(12f) })
        refresh()
    }

    // ---- Layout ----

    private fun header(title: String, guide: String, label: String, open: Boolean) {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            addView(TextView(context).apply {
                text = title; setTextColor(N9.TEXT); textSize = 24f; typeface = N9.FONT_LIGHT
            }, LayoutParams(0, -2, 1f))
            addView(InfoButton(context, label).apply { setOnClickListener { bubbles[guide]?.let { b -> b.visibility = if (b.visibility == VISIBLE) GONE else VISIBLE } } })
        }
        addView(row, LayoutParams(-1, -2).apply { topMargin = px(16f) })
        addView(View(context).apply { setBackgroundColor(0xFF5A5A5A.toInt()) }, LayoutParams(-1, px(1f)).apply { topMargin = px(8f); bottomMargin = px(8f) })
        val bubble = LinearLayout(context).apply {
            orientation = HORIZONTAL
            setPadding(px(12f), px(10f), px(12f), px(10f))
            background = GradientDrawable().apply { setColor(0xFF1C2A33.toInt()); cornerRadius = px(12f).toFloat(); setStroke(px(1f), 0x5500A5E5) }
            contentDescription = "guide:$guide"
            addView(TextView(context).apply { text = GUIDES.getValue(guide); textSize = 13f; setTextColor(0xFFCFE9F5.toInt()); typeface = N9.FONT },
                LayoutParams(0, -2, 1f))
            addView(TextView(context).apply {
                text = "Got it"; textSize = 13f; setTextColor(OK); typeface = N9.FONT_BOLD
                setPadding(px(12f), 0, 0, 0)
                setOnClickListener { (parent as View).visibility = GONE }
            })
            visibility = if (open) VISIBLE else GONE
        }
        bubbles[guide] = bubble
        addView(bubble, LayoutParams(-1, -2).apply { bottomMargin = px(10f) })
    }

    /** Top hook above, left and right beside, bottom below the deck. */
    private fun board(): View {
        val board = LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(px(10f), px(10f), px(10f), px(10f))
            background = GradientDrawable().apply { setColor(0xFF111214.toInt()); cornerRadius = px(18f).toFloat() }
        }
        fun hook(e: Edge): ViewGroup {
            val body = LinearLayout(context).apply {
                orientation = VERTICAL; gravity = Gravity.CENTER
                setPadding(px(8f), px(4f), px(8f), px(4f))
            }
            hookBody[e] = body
            zone("hook:${e.id}", body, dashed = true)
            return body
        }
        board.addView(hook(Edge.TOP), LayoutParams(-1, -2))
        val mid = LinearLayout(context).apply { orientation = HORIZONTAL }
        mid.addView(hook(Edge.LEFT), LayoutParams(-2, -1))
        deckRow.orientation = HORIZONTAL
        deckRow.gravity = Gravity.CENTER
        deckRow.setPadding(px(4f), px(10f), px(4f), px(22f))
        // Fills the frame when the cards are few, so they sit centred; scrolls when they are many.
        deckScroll.isFillViewport = true
        deckScroll.isHorizontalScrollBarEnabled = false
        deckScroll.addView(deckRow, FrameLayout.LayoutParams(-2, -1))
        val deckFrame = FrameLayout(context).apply {
            minimumHeight = px(170f)
            addView(deckScroll, FrameLayout.LayoutParams(-1, -2))
            loopLabel.textSize = 10f; loopLabel.setTextColor(0xFF555555.toInt()); loopLabel.gravity = Gravity.CENTER
            addView(loopLabel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = px(4f) })
        }
        zone("deck", deckFrame, dashed = false)
        mid.addView(deckFrame, LayoutParams(0, -2, 1f).apply { marginStart = px(8f); marginEnd = px(8f) })
        mid.addView(hook(Edge.RIGHT), LayoutParams(-2, -1))
        board.addView(mid, LayoutParams(-1, -2).apply { topMargin = px(8f); bottomMargin = px(8f) })
        board.addView(hook(Edge.BOTTOM), LayoutParams(-1, -2))
        return board
    }

    private fun button(label: String, v: TextView, onClick: () -> Unit) = v.apply {
        text = label; contentDescription = label
        setTextColor(N9.TEXT); textSize = 15f; typeface = N9.FONT_BOLD; gravity = Gravity.CENTER
        setPadding(px(18f), px(8f), px(18f), px(8f))
        background = N9.button(context)
        setOnClickListener { if (isEnabled) onClick() }
    }

    /** Builds the deck, hooks, tray and actions from [deck]. */
    private fun refresh() {
        val miss = deck.missing
        val locked = miss.isNotEmpty()

        deckRow.removeAllViews()
        deck.cards.forEachIndexed { i, c ->
            deckRow.addView(cardView(c, mini = false, desc = "card:$c", drag = Drag(card = c, from = "deck", index = i)),
                LayoutParams(-2, -2).apply { if (i > 0) marginStart = px(2f) })
        }
        loopLabel.text = if (deck.loops) "↺ loops" else ""

        for (e in Edge.entries) {
            val body = hookBody.getValue(e)
            body.removeAllViews()
            val h = deck.hook(e)
            val side = e == Edge.LEFT || e == Edge.RIGHT
            if (h.empty) {
                body.minimumHeight = 0
                body.addView(if (side) VerticalLabel(context, ARROW.getValue(e), NAME.getValue(e).uppercase() + " · N9")
                    else TextView(context).apply { text = label(e, true); textSize = 11f; letterSpacing = 0.06f; typeface = N9.FONT })
                continue
            }
            body.minimumHeight = px(110f)
            body.addView(TextView(context).apply { text = label(e, false); textSize = 11f; letterSpacing = 0.06f; typeface = N9.FONT; gravity = Gravity.CENTER })
            val slots: ViewGroup = if (side) LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                else Flow(context, px(6f), px(6f), center = true)
            body.addView(slots, LayoutParams(if (side) -2 else -1, -2).apply { topMargin = px(6f) })
            fun add(v: View) = slots.addView(v, if (side) LayoutParams(-2, -2).apply { topMargin = px(6f) } else ViewGroup.LayoutParams(-2, -2))
            if (h.status) {
                // Status menu: a view and an action in one, shown as both.
                add(CardView(context, "status", 0, "Status menu", mini = true).apply { contentDescription = "hook:${e.id}:card:status" })
                add(chip(Action.STATUS, combo = true, desc = "hook:${e.id}:action:status") { if (deck.missing.isEmpty()) set(deck.removeAction(e, Action.STATUS)) })
            } else {
                h.card?.let { c ->
                    add(cardView(c, mini = true, desc = "hook:${e.id}:card:$c", drag = Drag(card = c, from = "hook:${e.id}"),
                        only = !deck.onDeck(c)))
                }
                h.actions.forEach { a -> add(chip(a, combo = false, desc = "hook:${e.id}:action:${a.id}") { if (deck.missing.isEmpty()) set(deck.removeAction(e, a)) }) }
            }
        }

        trayRow.removeAllViews()
        tray().forEachIndexed { i, t ->
            val v = cardView(Card(t), mini = false, desc = "card:${t.id}", drag = Drag(card = Card(t), from = "tray"), need = t in miss, tray = true)
            if (locked && t !in miss) v.alpha = 0.35f
            trayRow.addView(v, LayoutParams(-2, -2).apply { if (i > 0) marginStart = px(2f) })
        }

        actionsRow.removeAllViews()
        Action.entries.forEach { a ->
            actionsRow.addView(chip(a, combo = a == Action.STATUS, desc = "action:${a.id}", remove = null).apply {
                if (locked) alpha = 0.35f
                val g = Drag(action = a)
                setOnLongClickListener { startDrag(it, g) }
                setOnClickListener { moveTo(g, "Add ${a.title} to…") }
            })
        }

        warn.visibility = if (locked) VISIBLE else GONE
        warn.text = "Place ${miss.joinToString(" and ") { it.title }} on the home screen or a swipe."
        undo.isEnabled = history.isNotEmpty()
        undo.alpha = if (history.isEmpty()) 0.4f else 1f
    }

    private fun label(e: Edge, empty: Boolean): CharSequence = SpannableStringBuilder().apply {
        append(ARROW.getValue(e)); setSpan(ForegroundColorSpan(OK), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val at = length
        append(" " + NAME.getValue(e).uppercase() + if (empty) " · N9" else "")
        setSpan(ForegroundColorSpan(DIM), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Cards not in use: every type not placed, Widgets always (each one is a new screen); Glance news only with Glance. */
    private fun tray() = Type.entries.filter { (it.multi || !deck.placed(it)) && (it != Type.GLANCE || glance) }

    private fun name(c: Card) = c.type.title + if (c.type == Type.WIDGETS) " ${c.variant + 1}" else ""

    private fun cardView(c: Card, mini: Boolean, desc: String, drag: Drag, only: Boolean = false, need: Boolean = false, tray: Boolean = false) =
        CardView(context, c.type.id, c.variant, if (tray) c.type.title else name(c), mini, c.type.required, only, need).apply {
            contentDescription = desc
            setOnLongClickListener { startDrag(it, drag) }
            setOnClickListener { moveTo(drag, "Move ${c.type.title} to…") }
        }

    private fun chip(a: Action, combo: Boolean, desc: String, remove: (() -> Unit)?): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(px(9f), px(3f), px(9f), px(3f))
            background = GradientDrawable().apply {
                setColor(if (combo) 0xFF3A3B40.toInt() else 0xFF26272A.toInt()); cornerRadius = px(99f).toFloat(); setStroke(px(1f), 0xFF47484C.toInt())
            }
            contentDescription = desc
            addView(TextView(context).apply {
                text = a.title; textSize = 12f; typeface = N9.FONT; setSingleLine(true)
                setTextColor(if (combo) N9.TEXT else 0xFFFFD27A.toInt())
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }
        if (remove != null) row.addView(TextView(context).apply {
            text = "×"; textSize = 14f; setTextColor(DIM); setPadding(px(6f), 0, 0, 0)
            contentDescription = "Remove ${a.title}"
            setOnClickListener { remove() }
        })
        return row
    }

    // ---- Rules (mirror canDrop / drop in gestureDeck.ts) ----

    private fun edge(z: String) = if (z.startsWith("hook:")) Edge.entries.firstOrNull { it.id == z.removePrefix("hook:") } else null

    /** Whether [g] may go to [z]. While a required card is missing, only moving a required card is allowed. */
    private fun canDrop(x: GestureDeck, g: Drag, z: String): Boolean {
        if (x.missing.isNotEmpty() && !(g.card != null && g.card.type.required)) return false
        g.action?.let { a ->
            val e = edge(z) ?: return false
            if (a == Action.STATUS && e != Edge.TOP) return false
            return a !in x.hook(e).actions
        }
        val c = g.card ?: return false
        if (z == g.from && z != "deck") return false
        if (z == "tray") return g.from != "tray"
        if (z == "deck") return g.from == "deck" || c.type.multi || x.cards.none { it.type == c.type }
        return edge(z) != null
    }

    /** Applies a drop (check [canDrop] first); [at] is the deck index, counted without the card being moved. */
    private fun drop(x0: GestureDeck, g: Drag, z: String, at: Int? = null): GestureDeck {
        g.action?.let { return x0.addAction(edge(z)!!, it) }
        var x = x0
        val c: Card = when {
            g.from == "deck" -> x.cards[g.index].also { x = x.withCards(x.cards.toMutableList().apply { removeAt(g.index) }) }
            g.from.startsWith("hook:") -> edge(g.from)!!.let { e -> x.hook(e).card!!.also { x = x.setHookCard(e, null) } }
            else -> g.card!!.type.let { t -> if (t.multi) Card(t, x.nextWidgets()) else Card(t) }
        }
        if (z == "tray") return x
        if (z == "deck") return x.withCards(x.cards.toMutableList().apply { add((at ?: size).coerceIn(0, size), c) })
        // A home view on a hook stays on the deck too.
        if (g.from == "deck") x = x.withCards(x.cards.toMutableList().apply { add(g.index.coerceIn(0, size), c) })
        return x.setHookCard(edge(z)!!, c)
    }

    private fun set(x: GestureDeck) {
        if (x == deck) return
        history.add(deck)
        deck = x
        // Saved at once when valid; otherwise kept here until Applications and the task list are placed again.
        if (x.valid) Prefs.setGestureDeck(context, x)
        refresh()
    }

    private fun undo() {
        val prev = history.removeLastOrNull() ?: return
        deck = prev
        if (prev.valid) Prefs.setGestureDeck(context, prev)
        refresh()
    }

    // ---- Move to… ----

    private fun moveTo(g: Drag, title: String) {
        val targets = if (g.action != null) TARGETS.filter { it.first.startsWith("hook:") } else TARGETS
        val off = targets.filter { (z, _) -> !canDrop(deck, g, z) || (g.card != null && g.from == z) }.map { it.second }.toSet()
        val dialog = N9Sheet.show(context, targets.map { (z, l) -> N9Sheet.Item(l) { if (l !in off) set(drop(deck, g, z)) } },
            title = title, label = "Move to")
        // N9Sheet has no disabled rows: grey them here and make them do nothing.
        fun walk(v: View) {
            if (v is TextView && v.text?.toString() in off) (v.parent?.parent as? View)?.apply {
                alpha = 0.35f; setOnClickListener(null); isClickable = false; isEnabled = false
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        dialog.window?.decorView?.let(::walk)
    }

    // ---- Drag and drop ----

    private var lifted: View? = null

    private fun startDrag(v: View, g: Drag): Boolean {
        v.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
        // The system drag: a floating copy follows the finger; the zones get the events.
        if (!v.startDragAndDrop(null, View.DragShadowBuilder(v), g, 0)) return false
        lifted = v; v.alpha = 0.25f
        return true
    }

    private fun zone(id: String, v: ViewGroup, dashed: Boolean) {
        val bg = GradientDrawable().apply { cornerRadius = px(14f).toFloat() }
        zoneBg[id] = bg
        zones[id] = v
        v.background = bg
        v.contentDescription = id
        mark(id, null, dashed)
        v.setOnDragListener { _, e ->
            val g = e.localState as? Drag ?: return@setOnDragListener false
            when (e.action) {
                DragEvent.ACTION_DRAG_STARTED -> true
                DragEvent.ACTION_DRAG_ENTERED -> { mark(id, canDrop(deck, g, id), dashed); true }
                DragEvent.ACTION_DRAG_EXITED -> { mark(id, null, dashed); true }
                DragEvent.ACTION_DRAG_LOCATION -> true
                DragEvent.ACTION_DROP -> {
                    mark(id, null, dashed)
                    if (!canDrop(deck, g, id)) return@setOnDragListener false
                    val at = if (id == "deck") deckIndex(e.x, g) else null
                    // After the drag finishes dispatching: the drop rebuilds the views it is dispatched to.
                    post { set(drop(deck, g, id, at)) }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> { mark(id, null, dashed); lifted?.alpha = 1f; true }
                else -> false
            }
        }
    }

    /** Where on the deck a drop at [x] (in the deck frame) goes: before the first card whose middle is right of it. */
    private fun deckIndex(x: Float, g: Drag): Int {
        val cx = x - deckScroll.left + deckScroll.scrollX - deckRow.left
        var n = 0
        for (i in 0 until deckRow.childCount) {
            if (g.from == "deck" && i == g.index) continue
            val v = deckRow.getChildAt(i)
            if (cx < v.left + v.width / 2f) return n
            n++
        }
        return n
    }

    private fun mark(id: String, ok: Boolean?, dashed: Boolean) {
        val bg = zoneBg[id] ?: return
        val color = when (ok) { true -> OK; false -> DENY; null -> LINE }
        val w = (1.5f * d).toInt().coerceAtLeast(1)
        if (dashed) bg.setStroke(w, color, 6 * d, 4 * d) else bg.setStroke(w, color)
        bg.setColor(when (ok) { true -> 0x1200A5E5; false -> 0x14FF6B5E; null -> 0 })
    }

    companion object {
        const val GUIDES_SEEN = "gesture_deck_guides_seen"
        private const val OK = 0xFF00A5E5.toInt()
        private const val DENY = 0xFFFF6B5E.toInt()
        private const val LINE = 0xFF3A3B3E.toInt()
        private const val DIM = 0xFF8C8C8C.toInt()
        private val ARROW = mapOf(Edge.TOP to "↓", Edge.LEFT to "→", Edge.RIGHT to "←", Edge.BOTTOM to "↑")
        private val NAME = mapOf(Edge.TOP to "From top", Edge.LEFT to "Left", Edge.RIGHT to "Right", Edge.BOTTOM to "From bottom")
        private val TARGETS = listOf("deck" to "Home screen", "hook:top" to "Swipe from top", "hook:bottom" to "Swipe from bottom",
            "hook:left" to "Swipe from left", "hook:right" to "Swipe from right", "tray" to "Take out")
        // An empty hook keeps the N9 behaviour, which from an app is the task list (2026-11-25, owner).
        private val GUIDES = mapOf(
            "deck" to "Left to right is the order you swipe through on the home screen; it loops from two cards up. Each hook is a swipe from that edge; an empty one keeps the N9 behaviour: from an app, the task list.",
            "cards" to "Drop on the deck to add a home page; drop on a hook to make a page that swipe opens like an app, never in the task list. Widgets can be added as often as you like.",
            "actions" to "They run at the end of the swipe and don't change where you land. Status menu is a page and an action in one, top only.",
        )
    }

    /** The page as a settings row; the view is kept, so a rebind keeps the working deck and Undo. */
    class Row(ctx: Context) : Preference(ctx) {
        private var view: GestureDeckView? = null
        init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = "gesture_deck_page"; layoutResource = R.layout.pref_preview }
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val root = holder.itemView as ViewGroup
            root.removeAllViews()
            val v = view ?: GestureDeckView(context).also { view = it }
            (v.parent as? ViewGroup)?.removeView(v)
            root.addView(v, ViewGroup.LayoutParams(-1, -2))
        }
    }

    /** An empty side hook's label, written downwards. */
    private class VerticalLabel(ctx: Context, private val arrow: String, private val rest: String) : View(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 11 * resources.displayMetrics.scaledDensity; typeface = N9.FONT; letterSpacing = 0.06f }
        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        private val len get() = p.measureText("$arrow $rest")
        override fun onMeasure(w: Int, h: Int) {
            val fm = p.fontMetrics
            setMeasuredDimension((fm.descent - fm.ascent).toInt() + 2, len.toInt() + 2)
        }
        override fun onDraw(c: Canvas) {
            c.save()
            c.rotate(90f); c.translate(0f, -width.toFloat())
            val y = -p.fontMetrics.ascent
            // The canvas is turned a quarter clockwise: draw the arrow a quarter back, so it still points into the screen.
            p.color = OK; c.drawText(when (arrow) { "→" -> "↑"; "←" -> "↓"; else -> arrow }, 0f, y, p)
            val a = p.measureText("$arrow ")
            p.color = DIM; c.drawText(rest, a, y, p)
            c.restore()
        }
    }

    /** A row that wraps: children left to right, a new line when one does not fit. */
    private class Flow(ctx: Context, private val gapX: Int, private val gapY: Int, private val center: Boolean = false) : ViewGroup(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            val max = if (MeasureSpec.getMode(w) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(w) - paddingLeft - paddingRight
            var x = 0; var y = 0; var line = 0; var widest = 0
            for (i in 0 until childCount) {
                val v = getChildAt(i)
                v.measure(MeasureSpec.makeMeasureSpec(max.coerceAtMost(1 shl 20), MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
                if (x > 0 && x + v.measuredWidth > max) { y += line + gapY; x = 0; line = 0 }
                x += v.measuredWidth + gapX; line = maxOf(line, v.measuredHeight); widest = maxOf(widest, x - gapX)
            }
            val width = if (MeasureSpec.getMode(w) == MeasureSpec.EXACTLY) MeasureSpec.getSize(w) else widest + paddingLeft + paddingRight
            setMeasuredDimension(resolveSize(width, w), y + line + paddingTop + paddingBottom)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val max = r - l - paddingLeft - paddingRight
            var i = 0; var y = paddingTop
            while (i < childCount) {
                var j = i; var w = 0; var line = 0
                while (j < childCount) {
                    val v = getChildAt(j)
                    val add = v.measuredWidth + if (j > i) gapX else 0
                    if (j > i && w + add > max) break
                    w += add; line = maxOf(line, v.measuredHeight); j++
                }
                var x = paddingLeft + if (center) ((max - w) / 2).coerceAtLeast(0) else 0
                for (k in i until j) {
                    val v = getChildAt(k)
                    val top = y + (line - v.measuredHeight) / 2
                    v.layout(x, top, x + v.measuredWidth, top + v.measuredHeight)
                    x += v.measuredWidth + gapX
                }
                y += line + gapY; i = j
            }
        }
    }

    /**
     * A card: a drawing of its view (a 60 × 90 page, black, as the view looks; ported from XGestureDeck.vue) with its
     * name under it. [art] is a [Type] id or "status". Required cards get a red dot; a swipe-only one a dashed accent
     * frame; a missing one a red ring.
     */
    class CardView(ctx: Context, private val art: String, private val variant: Int, private val name: String, mini: Boolean,
                   private val required: Boolean = false, private val only: Boolean = false, private val need: Boolean = false) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val artW = (if (mini) 52 else 78) * d
        private val artH = (if (mini) 78 else 118) * d
        private val ring = 3 * d
        private val textSize = (if (mini) 9 else 11) * resources.displayMetrics.scaledDensity
        private val radius = (if (mini) 8 else 11) * d

        init { isClickable = true; isLongClickable = true }

        override fun onMeasure(w: Int, h: Int) {
            p.textSize = textSize
            val fm = p.fontMetrics
            setMeasuredDimension((artW + 2 * ring).toInt(), (ring * 2 + artH + 5 * d + fm.descent - fm.ascent).toInt() + 1)
        }

        override fun setPressed(pressed: Boolean) { super.setPressed(pressed); invalidate() }

        override fun onDraw(c: Canvas) {
            val box = RectF(ring, ring, ring + artW, ring + artH)
            if (need) {
                p.style = Paint.Style.STROKE; p.strokeWidth = ring; p.color = DENY; p.pathEffect = null
                val o = RectF(box).apply { inset(-ring / 2, -ring / 2) }
                c.drawRoundRect(o, radius + ring / 2, radius + ring / 2, p)
            }
            p.style = Paint.Style.FILL; p.color = 0xFF000000.toInt()
            c.drawRoundRect(box, radius, radius, p)
            c.save()
            c.clipPath(android.graphics.Path().apply { addRoundRect(box, radius, radius, android.graphics.Path.Direction.CW) })
            c.translate(box.left, box.top); c.scale(artW / 60f, artH / 90f)
            draw60(c)
            c.restore()
            // The frame: dashed accent for a view only a swipe opens.
            p.style = Paint.Style.STROKE; p.strokeWidth = d
            p.color = if (only) OK else 0xFF4A4B4F.toInt()
            p.pathEffect = if (only) android.graphics.DashPathEffect(floatArrayOf(4 * d, 3 * d), 0f) else null
            c.drawRoundRect(RectF(box).apply { inset(d / 2, d / 2) }, radius, radius, p)
            p.pathEffect = null
            if (isPressed) { p.style = Paint.Style.FILL; p.color = 0x33FFFFFF; c.drawRoundRect(box, radius, radius, p) }
            // The name under the card; a red dot before a required one. Shrinks to fit, never wraps.
            p.style = Paint.Style.FILL; p.typeface = N9.FONT; p.textSize = textSize
            val dot = if (required) "● " else ""
            val full = p.measureText(dot + name)
            if (full > width) p.textSize = textSize * width / full
            val y = box.bottom + 5 * d - p.fontMetrics.ascent
            var x = (width - p.measureText(dot + name)) / 2
            if (required) { p.color = DENY; c.drawText(dot, x, y, p); x += p.measureText(dot) }
            p.color = 0xFFDDDDDD.toInt(); c.drawText(name, x, y, p)
        }

        // ---- The drawings, in the 60 × 90 page's units ----

        private fun sq(c: Canvas, x: Float, y: Float, s: Float, color: Int) {
            p.style = Paint.Style.FILL; p.color = color
            c.drawPath(IconFactory.superellipse(s, 2.8).apply { offset(x, y) }, p)
        }
        private fun rr(c: Canvas, x: Float, y: Float, w: Float, h: Float, r: Float, color: Int) {
            p.style = Paint.Style.FILL; p.color = color
            c.drawRoundRect(x, y, x + w, y + h, r, r, p)
        }
        private fun l(c: Canvas, x: Float, y: Float, w: Float, color: Int = 0xFF8C8C8C.toInt(), h: Float = 2f) = rr(c, x, y, w, h, 1f, color)

        private fun draw60(c: Canvas) {
            when (art) {
                "apps" -> for (r in 0 until 5) for (k in 0 until 4) sq(c, 5 + k * 13.2f, 8 + r * 15.5f, 9.5f, ICON[(r * 4 + k * 3) % 8])
                "tasks" -> listOf(4f to 6f, 31f to 6f, 4f to 48f, 31f to 48f).forEachIndexed { i, (x, y) ->
                    rr(c, x, y, 25f, 38f, 3f, 0xFF1C1C1E.toInt())
                    p.style = Paint.Style.STROKE; p.strokeWidth = 0.6f; p.color = 0xFF5A5A5A.toInt()
                    c.drawRoundRect(x, y, x + 25f, y + 38f, 3f, 3f, p)
                    l(c, x + 3, y + 4, 12f, WHITE, 1.6f); l(c, x + 3, y + 9, 19f, 0xFF555555.toInt(), 1.2f); l(c, x + 3, y + 13, 15f, 0xFF555555.toInt(), 1.2f)
                    sq(c, x + 3, y + 28, 7f, ICON[i + 1])
                }
                "events" -> {
                    l(c, 5f, 6f, 26f, WHITE, 3f)
                    for (i in 0 until 6) { val y = 16 + i * 12.5f; sq(c, 5f, y, 8f, ICON[(i * 3) % 8]); l(c, 16f, y + 1, 30f, WHITE, 1.8f); l(c, 16f, y + 5, 22f) }
                }
                "widgets" -> WIDGETS[variant % 3].forEach { b ->
                    rr(c, b.x, b.y, b.w, b.h, 4f, b.color)
                    l(c, b.x + 4, b.y + 5, b.w * 0.4f, WHITE, 1.6f)
                }
                "glance" -> {
                    l(c, 5f, 6f, 30f, WHITE, 3f)
                    for (i in 0 until 3) {
                        val y = 16 + i * 24f
                        rr(c, 5f, y, 18f, 18f, 2f, ICON[i * 2 + 1])
                        l(c, 26f, y + 2, 28f, WHITE, 1.8f); l(c, 26f, y + 7, 24f); l(c, 26f, y + 11, 18f)
                    }
                }
                "status" -> {
                    rr(c, 0f, 0f, 60f, 52f, 0f, 0xFF1C1C1E.toInt())
                    l(c, 5f, 5f, 18f, WHITE, 2f); l(c, 42f, 5f, 13f, 0xFFAAAAAA.toInt(), 2f)
                    for (i in 0 until 4) { p.style = Paint.Style.FILL; p.color = if (i < 2) OK else 0xFF3A3A3C.toInt(); c.drawCircle(10 + i * 13.3f, 18f, 4.5f, p) }
                    l(c, 5f, 30f, 50f, 0xFF3A3A3C.toInt(), 3f); l(c, 5f, 30f, 32f, OK, 3f)
                    l(c, 5f, 40f, 50f, 0xFF3A3A3C.toInt(), 3f); l(c, 5f, 40f, 20f, OK, 3f)
                }
            }
        }

        private companion object {
            const val WHITE = 0xFFFFFFFF.toInt()
            val ICON = intArrayOf(0xFF0082C9.toInt(), 0xFFE36F1E.toInt(), 0xFF3B8C5A.toInt(), 0xFF8A5AD6.toInt(),
                0xFFC23B5A.toInt(), 0xFFD6A21E.toInt(), 0xFF2AA7A0.toInt(), 0xFF6C7A89.toInt())
            // The three widget screens: blocks x, y, w, h and their colour.
            class B(val x: Float, val y: Float, val w: Float, val h: Float, val color: Int)
            val WIDGETS = listOf(
                listOf(B(4f, 6f, 52f, 24f, 0xFF1C3A5C.toInt()), B(4f, 34f, 24f, 24f, 0xFF3A2A52.toInt()),
                    B(32f, 34f, 24f, 24f, 0xFF1E4A3A.toInt()), B(4f, 62f, 52f, 22f, 0xFF4A2E1C.toInt())),
                listOf(B(4f, 6f, 24f, 30f, 0xFF3A2A52.toInt()), B(32f, 6f, 24f, 30f, 0xFF1C3A5C.toInt()), B(4f, 40f, 52f, 44f, 0xFF1E4A3A.toInt())),
                listOf(B(4f, 6f, 52f, 40f, 0xFF4A2E1C.toInt()), B(4f, 50f, 52f, 34f, 0xFF1C3A5C.toInt())),
            )
        }
    }
}
