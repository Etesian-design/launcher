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
 * Etesian settings → Home screen and gestures (2026-11-25, owner): the home screen as a deck of cards, the four edge
 * swipes as hooks around it, and under it the palette: grouped buttons (Pages | Actions | Shortcuts, 2026-11-27) show
 * one group at a time, so nothing needs scrolling to. Hold a card, action or shortcut (as on the N9) to drag it; a plain
 * swipe scrolls the row. Tap one for Move to…. A shortcut fills its hook (it is alone there). Grouped buttons above the
 * deck pick 1, 2 or 3 fingers: each count has its own hooks; the cards are one finger's, so with 2 or 3 only the hooks
 * change. The deck shows the home views' own options (indicator dots, scrolling widgets). The guide shows once as a
 * bubble. Rules: [GestureDeck]; the drop rules mirror canDrop / drop in etesian-design gestureDeck.ts.
 *
 * Every valid change is saved at once. While Applications or the task list is missing the deck stays here only, and
 * nothing but moving those two may change; leaving the page drops it (the saved deck is still the last valid one).
 *
 * [swipes] false (the standalone app, [DeckEditor]): the deck and the pages to add only; no hooks, fingers, actions or
 * shortcuts. The hooks a deck came with are kept as they are.
 */
class GestureDeckView(ctx: Context, private val swipes: Boolean = true) : LinearLayout(ctx) {
    private val d = resources.displayMetrics.density
    private fun px(v: Float) = (v * d).toInt()

    /** Whose hooks are edited: one, two or three fingers' ([Prefs.gestureDeck]). */
    private var fingers = 1
    private var deck = Prefs.gestureDeck(ctx, fingers)
    /** The palette's group: 0 pages, 1 actions, 2 shortcuts. */
    private var tab = 0
    private val history = ArrayList<GestureDeck>()
    private val glance = Glance.available(ctx)
    private val smartspacer = Smartspacer.installed(ctx)
    private val appPanes = Offered.appPanes(Capabilities.of(ctx))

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
    private val fingerBox = FrameLayout(ctx)
    private val fingerNote = TextView(ctx)
    private val tabBox = FrameLayout(ctx)
    private val tabNote = TextView(ctx)
    private val tray = FrameLayout(ctx)
    private val dotsTop = Dots(ctx)
    private val dotsBottom = Dots(ctx)
    private val defaults = TextView(ctx)
    private val warn = TextView(ctx)
    private val firstNote = TextView(ctx)
    private val undo = TextView(ctx)
    private val bubbles = HashMap<String, View>()

    init {
        if (appPanes) AppPanes.tidy(ctx, deck)
        orientation = VERTICAL
        setPadding(px(16f), 0, px(16f), px(20f))
        contentDescription = "Gesture deck"
        val prefs = PreferenceManager.getDefaultSharedPreferences(ctx)
        // The guides show once, on the first visit; after that only from the info buttons.
        val first = !prefs.getBoolean(GUIDES_SEEN, false)
        if (first) prefs.edit().putBoolean(GUIDES_SEEN, true).apply()

        // No title of its own: the page is "Home screen and gestures". The finger buttons, then its info button.
        header(null, if (swipes) "deck" else "views", if (swipes) "About home screen and swipes" else "About the home screen's pages", first,
            beside = if (swipes) fingerBox else fingerNote)   // no fingers to pick: the note takes their place
        fingerNote.apply { textSize = 12f; setTextColor(DIM); typeface = N9.FONT; contentDescription = "finger note" }
        if (swipes) addView(fingerNote, LayoutParams(-1, -2).apply { bottomMargin = px(6f) })
        addView(board(), LayoutParams(-1, -2))
        // Why Smartspacer is first and stays: there while it is on the deck or in the hand ([DeckEditor.firstNote]).
        firstNote.apply { textSize = 12f; setTextColor(DIM); typeface = N9.FONT; contentDescription = "first view note"; visibility = GONE }
        addView(firstNote, LayoutParams(-1, -2).apply { topMargin = px(6f) })
        // The palette: one group at a time behind grouped buttons, so nothing is below the fold.
        if (swipes) addView(tabBox, LayoutParams(-1, -2).apply { topMargin = px(14f) })
        tabNote.apply { textSize = 12f; setTextColor(DIM); typeface = N9.FONT; contentDescription = "palette note" }
        addView(tabNote, LayoutParams(-1, -2).apply { topMargin = px(if (swipes) 6f else 14f); bottomMargin = px(6f) })
        trayRow.orientation = HORIZONTAL
        trayRow.gravity = Gravity.CENTER_VERTICAL
        trayRow.setPadding(px(4f), px(8f), px(4f), px(8f))
        val trayScroll = HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(trayRow) }
        tray.apply { addView(trayScroll, FrameLayout.LayoutParams(-1, -2)); minimumHeight = px(150f) }
        zone("tray", tray, dashed = true)
        val palette = FrameLayout(ctx).apply { minimumHeight = px(150f) }
        palette.addView(tray, FrameLayout.LayoutParams(-1, -2))
        palette.addView(actionsRow, FrameLayout.LayoutParams(-1, -2))
        addView(palette, LayoutParams(-1, -2))

        warn.apply {
            textSize = 14f; setTextColor(0xFFFFB3AB.toInt()); typeface = N9.FONT
            setPadding(px(14f), px(10f), px(14f), px(10f))
            background = GradientDrawable().apply { setColor(0x18FF6B5E); cornerRadius = px(12f).toFloat(); setStroke(px(1f), 0x55FF6B5E) }
            contentDescription = "warning"
        }
        addView(warn, LayoutParams(-1, -2).apply { topMargin = px(14f) })
        val buttons = LinearLayout(ctx).apply { orientation = HORIZONTAL }
        buttons.addView(button("Undo", undo) { undo() })
        // One finger: back to the N9's deck; two or three: back to one finger's swipes (they follow it again).
        buttons.addView(button("Back to N9 defaults", defaults) {
            if (fingers == 1) set(GestureDeck.parse(null, deck.needTasks)) else set(Prefs.gestureDeck(context, 1))
        }, LayoutParams(-2, -2).apply { marginStart = px(8f) })
        addView(buttons, LayoutParams(-1, -2).apply { topMargin = px(12f) })
        refresh()
    }

    // The home views' options are on the same page: the deck shows them as they change.
    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, k ->
        if (k == Prefs.PAGE_DOTS || k == Prefs.WIDGETS_LAYOUT) refresh()
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); Prefs.of(context).registerOnSharedPreferenceChangeListener(prefsListener) }
    override fun onDetachedFromWindow() { Prefs.of(context).unregisterOnSharedPreferenceChangeListener(prefsListener); super.onDetachedFromWindow() }

    private fun pickFingers(n: Int) {
        if (n == fingers) return
        fingers = n
        history.clear()
        deck = Prefs.gestureDeck(context, n)
        refresh()
    }

    // ---- Layout ----

    /**
     * A titled header with its info button, or with no [title] the info button only, at the end of [beside] (the page's
     * own title already names it: 2026-11-27, owner).
     */
    private fun header(title: String?, guide: String, label: String, open: Boolean, beside: View? = null) {
        val info = InfoButton(context, label).apply { setOnClickListener { bubbles[guide]?.let { b -> b.visibility = if (b.visibility == VISIBLE) GONE else VISIBLE } } }
        if (title == null) {
            addView(LinearLayout(context).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                beside?.let { addView(it, LayoutParams(0, -2, 1f).apply { marginEnd = px(10f) }) }
                addView(info)
            }, LayoutParams(-1, -2).apply { topMargin = px(12f); bottomMargin = px(6f) })
        } else {
            val row = LinearLayout(context).apply {
                orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                addView(TextView(context).apply {
                    text = title; setTextColor(N9.TEXT); textSize = 24f; typeface = N9.FONT_LIGHT
                }, LayoutParams(0, -2, 1f))
                addView(info)
            }
            addView(row, LayoutParams(-1, -2).apply { topMargin = px(16f) })
            addView(View(context).apply { setBackgroundColor(0xFF5A5A5A.toInt()) }, LayoutParams(-1, px(1f)).apply { topMargin = px(8f); bottomMargin = px(8f) })
        }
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
                // Top and bottom: just room for their row; the sides are tall anyway (2026-11-27, owner: less empty space).
                if (e == Edge.LEFT || e == Edge.RIGHT) setPadding(px(8f), px(4f), px(8f), px(4f)) else setPadding(px(6f), px(2f), px(6f), px(3f))
            }
            hookBody[e] = body
            zone("hook:${e.id}", body, dashed = true)
            return body
        }
        if (swipes) board.addView(hook(Edge.TOP), LayoutParams(-1, -2))
        val mid = LinearLayout(context).apply { orientation = HORIZONTAL }
        if (swipes) mid.addView(hook(Edge.LEFT), LayoutParams(-2, -1))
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
            // The view indicator dots, where the home screen shows them (Home screen views → View indicator dots).
            addView(dotsTop, FrameLayout.LayoutParams(-1, px(8f), Gravity.TOP).apply { topMargin = px(2f) })
            addView(dotsBottom, FrameLayout.LayoutParams(-1, px(8f), Gravity.BOTTOM).apply { bottomMargin = px(16f) })
            loopLabel.textSize = 10f; loopLabel.setTextColor(0xFF555555.toInt()); loopLabel.gravity = Gravity.CENTER
            addView(loopLabel, FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM).apply { bottomMargin = px(4f) })
        }
        zone("deck", deckFrame, dashed = false)
        if (!swipes) {
            // The views only: the deck fills the board.
            board.addView(deckFrame, LayoutParams(-1, -2))
            return board
        }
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
        val one = fingers == 1

        fingerBox.removeAllViews()
        if (swipes) fingerBox.addView(N9.segmented(context, listOf("1 finger", "2 fingers", "3 fingers"), fingers - 1) { pickFingers(it + 1) },
            FrameLayout.LayoutParams(-1, -2))
        fingerNote.text = if (!swipes) "The home screen's pages, in the order you swipe through them"
            else if (one) "Swipes with one finger, and the home screen's pages"
            else "Swipes with $fingers fingers. The home screen's pages are one finger's: here only the swipes change"
        defaults.text = if (one) "Back to N9 defaults" else "Same as one finger"
        defaults.contentDescription = defaults.text
        tabBox.removeAllViews()
        if (swipes) tabBox.addView(N9.segmented(context, listOf("Pages", "Actions", "Shortcuts"), tab) { tab = it; refresh() },
            FrameLayout.LayoutParams(-1, -2))
        tabNote.text = if (swipes) TABS[tab] else PAGES_ONLY
        tray.visibility = if (tab == 0) VISIBLE else GONE
        actionsRow.visibility = if (tab == 0) GONE else VISIBLE
        val dots = Prefs.pageDots(context)
        for ((v, where) in listOf(dotsTop to Prefs.DOTS_TOP, dotsBottom to Prefs.DOTS_BOTTOM)) {
            v.count = deck.cards.size
            v.visibility = if (dots == where && deck.cards.size > 1) VISIBLE else GONE
        }
        val scrolls = !Prefs.widgetsFixed(context)

        deckRow.removeAllViews()
        gapAt = null
        deck.cards.forEachIndexed { i, c ->
            deckRow.addView(cardView(c, mini = false, desc = "card:$c", drag = Drag(card = c, from = "deck", index = i), scrolls = scrolls).apply {
                if (!one) alpha = 0.6f   // shown, but the pages are one finger's
            }, LayoutParams(-2, -2).apply { if (i > 0) marginStart = px(2f) })
        }
        loopLabel.text = if (deck.loops) "↺ loops" else ""

        for (e in Edge.entries) {
            val body = hookBody[e] ?: continue   // no hooks on the page ([swipes] false)
            body.removeAllViews()
            val h = deck.hook(e)
            val side = e == Edge.LEFT || e == Edge.RIGHT
            if (h.empty) {
                body.minimumHeight = 0
                body.addView(if (side) VerticalLabel(context, ARROW.getValue(e), NAME.getValue(e).uppercase() + " · N9")
                    else TextView(context).apply { text = label(e, true); textSize = 11f; letterSpacing = 0.06f; typeface = N9.FONT })
                continue
            }
            body.minimumHeight = if (side) px(110f) else 0
            body.addView(TextView(context).apply { text = label(e, false); textSize = 11f; letterSpacing = 0.06f; typeface = N9.FONT; gravity = Gravity.CENTER })
            h.shortcut?.let { a ->
                // A shortcut is alone on its hook: it takes the whole block.
                body.addView(shortcutTile(e, a, side), LayoutParams(-1, if (side) 0 else -2, if (side) 1f else 0f).apply { topMargin = px(3f) })
                continue
            }
            val slots: ViewGroup = if (side) LinearLayout(context).apply { orientation = VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
                else Flow(context, px(6f), px(6f), center = true)
            body.addView(slots, LayoutParams(if (side) -2 else -1, -2).apply { topMargin = px(if (side) 6f else 3f) })
            fun add(v: View) = slots.addView(v, if (side) LayoutParams(-2, -2).apply { topMargin = px(6f) } else ViewGroup.LayoutParams(-2, -2))
            h.card?.let { c ->
                add(cardView(c, mini = true, desc = "hook:${e.id}:card:$c", drag = Drag(card = c, from = "hook:${e.id}"),
                    only = !deck.onDeck(c), scrolls = scrolls))
            }
            h.actions.forEach { a -> add(chip(a, combo = false, desc = "hook:${e.id}:action:${a.id}") { if (deck.missing.isEmpty()) set(deck.removeAction(e, a)) }) }
        }

        trayRow.removeAllViews()
        tray().forEachIndexed { i, t ->
            val v = cardView(Card(t), mini = false, desc = "card:${t.id}", drag = Drag(card = Card(t), from = "tray"), need = t in miss, tray = true, scrolls = scrolls)
            if (locked && t !in miss) v.alpha = 0.35f
            trayRow.addView(v, LayoutParams(-2, -2).apply { if (i > 0) marginStart = px(2f) })
        }

        actionsRow.removeAllViews()
        Action.entries.filter { it.shortcut == (tab == 2) }.forEach { a ->
            actionsRow.addView(chip(a, combo = a.shortcut, desc = "action:${a.id}", remove = null).apply {
                if (locked) alpha = 0.35f
                val g = Drag(action = a)
                setOnLongClickListener { startDrag(it, g) }
                setOnClickListener { moveTo(g, "Add ${a.title} to…") }
            })
        }

        showFirstNote(null)
        warn.visibility = if (locked) VISIBLE else GONE
        warn.text = "Place ${miss.joinToString(" and ") { it.title }} on the home screen" + if (swipes) " or a swipe." else "."
        undo.isEnabled = history.isNotEmpty()
        undo.alpha = if (history.isEmpty()) 0.4f else 1f
    }

    private fun showFirstNote(dragged: Card?) {
        val note = DeckEditor.firstNote(deck.cards, dragged)
        firstNote.text = note ?: ""
        firstNote.visibility = if (note != null) VISIBLE else GONE
    }

    private fun label(e: Edge, empty: Boolean): CharSequence = SpannableStringBuilder().apply {
        append(ARROW.getValue(e)); setSpan(ForegroundColorSpan(OK), 0, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        val at = length
        append(" " + NAME.getValue(e).uppercase() + if (empty) " · N9" else "")
        setSpan(ForegroundColorSpan(DIM), at, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
    }

    /** Cards not in use ([DeckEditor.tray]): every type not placed, Widgets and Home always (each one is a new screen); Glance news only with Glance, Smartspacer only with Smartspacer. */
    private fun tray() = DeckEditor.tray(deck, glance, swipes, smartspacer, appPanes)

    private fun name(c: Card) = if (c.type == Type.APP) AppPanes.title(context, c.variant) else c.type.title + if (c.type.multi) " ${c.variant + 1}" else ""

    /** A hook's shortcut: the whole block, its name (the status menu with its drawing), × to take it off. */
    private fun shortcutTile(e: Edge, a: Action, side: Boolean): View = LinearLayout(context).apply {
        orientation = if (side) VERTICAL else HORIZONTAL; gravity = Gravity.CENTER
        setPadding(px(10f), px(8f), px(10f), px(8f))
        background = GradientDrawable().apply { setColor(0xFF2A2B30.toInt()); cornerRadius = px(12f).toFloat(); setStroke(px(1f), 0xFF55565B.toInt()) }
        contentDescription = "hook:${e.id}:action:${a.id}"
        if (a == Action.STATUS) addView(CardView(context, "status", 0, "", mini = true).apply {
            contentDescription = "hook:${e.id}:card:status"; isClickable = false; isLongClickable = false
        }, LayoutParams(-2, -2).apply { if (side) bottomMargin = px(4f) else marginEnd = px(8f) })
        addView(TextView(context).apply {
            text = a.title; textSize = 13f; typeface = N9.FONT_BOLD; setTextColor(N9.TEXT); gravity = Gravity.CENTER
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        })
        addView(TextView(context).apply {
            text = "×"; textSize = 16f; setTextColor(DIM); gravity = Gravity.CENTER
            setPadding(if (side) 0 else px(10f), if (side) px(4f) else 0, 0, 0)
            contentDescription = "Remove ${a.title}"
            setOnClickListener { if (deck.missing.isEmpty()) set(deck.removeAction(e, a)) }
        })
    }

    private fun cardView(c: Card, mini: Boolean, desc: String, drag: Drag, only: Boolean = false, need: Boolean = false, tray: Boolean = false,
                         scrolls: Boolean = false) =
        CardView(context, c.type.id, if (tray && c.type == Type.APP) -1 else c.variant, if (tray) c.type.title else name(c), mini, deck.required(c.type), only, need, scrolls,
            fixed = DeckEditor.first(c) && drag.from == "deck").apply {
            contentDescription = desc
            setOnLongClickListener { startDrag(it, drag) }
            setOnClickListener { moveTo(drag, "Move ${if (tray) c.type.title else name(c)} to…") }
        }

    private fun chip(a: Action, combo: Boolean, desc: String, remove: (() -> Unit)?): View {
        val row = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
            setPadding(px(9f), px(3f), px(9f), px(3f))
            background = SquircleBox(if (combo) 0xFF3A3B40.toInt() else 0xFF26272A.toInt(), 0xFF47484C.toInt(), px(1f).toFloat())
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
        if (x.missing.isNotEmpty() && !(g.card != null && x.required(g.card.type))) return false
        g.action?.let { a ->
            val e = edge(z) ?: return false
            if (a == Action.STATUS && e != Edge.TOP) return false
            return a !in x.hook(e).actions
        }
        val c = g.card ?: return false
        // Two or three fingers: the pages are one finger's; a card may go onto a hook, or off one, but the deck stays.
        if (fingers > 1 && (z == "deck" || (z == "tray" && g.from == "deck"))) return false
        if (z == g.from && z != "deck") return false
        if (z == "tray") return g.from != "tray"
        // The card that is always first has one place on the deck: there it only goes out ([DeckEditor.movable]).
        if (z == "deck" && g.from == "deck" && !DeckEditor.movable(c)) return false
        if (z == "deck") return g.from == "deck" || c.type.multi || x.cards.none { it.type == c.type }
        return edge(z) != null && !c.type.deckOnly
    }

    /** Applies a drop (check [canDrop] first); [at] is the deck index, counted without the card being moved. */
    private fun drop(x0: GestureDeck, g: Drag, z: String, at: Int? = null): GestureDeck {
        g.action?.let { return x0.addAction(edge(z)!!, it) }
        var x = x0
        val c: Card = when {
            g.from == "deck" -> x.cards[g.index].also { x = x.withCards(x.cards.toMutableList().apply { removeAt(g.index) }) }
            g.from.startsWith("hook:") -> edge(g.from)!!.let { e -> x.hook(e).card!!.also { x = x.setHookCard(e, null) } }
            else -> g.card!!.type.let { t -> if (t == Type.APP) Card(t, AppPanes.next(x, Prefs.of(context).all.keys)) else if (t.multi) Card(t, x.next(t)) else Card(t) }
        }
        if (z == "tray") return x
        if (z == "deck") return x.withCards(DeckEditor.place(x.cards, c, at))
        // A home view on a hook stays on the deck too.
        if (g.from == "deck") x = x.withCards(x.cards.toMutableList().apply { add(g.index.coerceIn(0, size), c) })
        return x.setHookCard(edge(z)!!, c)
    }

    /** [drop], and for a new Application card first which application it is. */
    private fun dropped(g: Drag, z: String, at: Int? = null) {
        val x = drop(deck, g, z, at)
        val new = x.cards.firstOrNull { it.type == Type.APP && it !in deck.cards }
        if (new == null) { if (x == deck) gap(g, null); set(x); return }
        gap(g, null)
        pickApp { AppPanes.choose(context, new.variant, it); set(x) }
    }

    /** The applications without a view of their own yet, by name. */
    private fun pickApp(done: (String) -> Unit) {
        val taken = AppPanes.chosen(context, deck).values
        val pm = context.packageManager
        val apps = pm.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN)
            .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0)
            .map { android.content.ComponentName(it.activityInfo.packageName, it.activityInfo.name).flattenToString() to it.loadLabel(pm).toString() }
            .filter { it.first !in taken }.sortedBy { it.second.lowercase() }
        N9Sheet.show(context, apps.map { (cn, label) -> N9Sheet.Item(label) { done(cn) } },
            title = "Application for this page", label = "Applications")
    }

    private fun set(x: GestureDeck) {
        if (x == deck) return
        history.add(deck)
        deck = x
        // Saved at once when valid; otherwise kept here until what must be there is placed again.
        if (x.valid) Prefs.setGestureDeck(context, x, fingers)
        refresh()
    }

    private fun undo() {
        val prev = history.removeLastOrNull() ?: return
        deck = prev
        if (prev.valid) Prefs.setGestureDeck(context, prev, fingers)
        refresh()
    }

    // ---- Move to… ----

    private fun moveTo(g: Drag, title: String) {
        val offered = DeckEditor.zones(swipes)
        val targets = (if (g.action != null) TARGETS.filter { it.first.startsWith("hook:") } else TARGETS).filter { it.first in offered }
        val off = targets.filter { (z, _) -> !canDrop(deck, g, z) || (g.card != null && g.from == z) }.map { it.second }.toSet()
        val dialog = N9Sheet.show(context, targets.map { (z, l) -> N9Sheet.Item(l) { if (l !in off) dropped(g, z) } },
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
        showFirstNote(g.card)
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
                DragEvent.ACTION_DRAG_EXITED -> { mark(id, null, dashed); if (id == "deck") gap(g, null); true }
                // Over the home views the others move aside: the gap is where the card will land.
                DragEvent.ACTION_DRAG_LOCATION -> { if (id == "deck") gap(g, if (canDrop(deck, g, id)) deckIndex(e.x, g) else null); true }
                DragEvent.ACTION_DROP -> {
                    mark(id, null, dashed)
                    if (!canDrop(deck, g, id)) return@setOnDragListener false
                    val at = if (id == "deck") deckIndex(e.x, g) else null
                    // After the drag finishes dispatching: the drop rebuilds the views it is dispatched to. Until
                    // then the gap stays open, so the card lands in it with nothing moving back first.
                    dropping = true
                    post {
                        dropping = false
                        dropped(g, id, at)
                    }
                    true
                }
                DragEvent.ACTION_DRAG_ENDED -> {
                    mark(id, null, dashed); lifted?.alpha = 1f; showFirstNote(null)
                    if (id == "deck" && !dropping) gap(g, null)
                    true
                }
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

    /** A drop is on its way to the deck: the gap waits for it. */
    private var dropping = false
    /** The slot the gap is open at; null: the row is as it is laid out. */
    private var gapAt: Int? = null

    /**
     * Opens the gap for [g] at the deck slot [at] (from [deckIndex]; where it lands is [DeckEditor.slot]'s to say), the
     * other cards sliding aside; null closes it.
     */
    private fun gap(g: Drag, at: Int?) {
        val c = g.card
        val from = if (g.from == "deck") g.index else -1
        val n = deckRow.childCount
        val slot = if (at == null || c == null || n == 0) null
            else DeckEditor.slot(if (from >= 0) deck.cards.filterIndexed { i, _ -> i != from } else deck.cards, c, at)
        if (slot == gapAt) return
        gapAt = slot
        val moves = if (slot == null) List(n) { 0 } else {
            val first = deckRow.getChildAt(0); val last = deckRow.getChildAt(n - 1)
            val step = first.width + px(2f)
            val room = deckRow.width - deckRow.paddingLeft - deckRow.paddingRight - (last.right - first.left)
            DeckEditor.aside(List(n) { deckRow.getChildAt(it).left }, from, slot, step, room)
        }
        for (i in 0 until n) deckRow.getChildAt(i).animate().translationX(moves[i].toFloat()).setDuration(GAP_MS).start()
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
        private const val GAP_MS = 140L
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
            "views" to "Left to right is the order you swipe through on the home screen; it loops from two cards up. Widgets and Home can be added several times: each is a screen of its own.",
        )
        private const val PAGES_ONLY = "Drop on the deck to add a home page; drop a page here to take it out"
        /** One line under each palette group (2026-11-27, owner: actions and shortcuts shown apart). */
        private val TABS = listOf(
            "Drop on the deck to add a home page, or on a swipe to make a page only it opens",
            "Run when the swipe ends, and go with a page and each other",
            "Replace the swipe: they follow your finger, and are alone on their side",
        )
    }

    /** The page as a settings row; the view is kept, so a rebind keeps the working deck and Undo. */
    class Row(ctx: Context, private val swipes: Boolean = true) : Preference(ctx) {
        private var view: GestureDeckView? = null
        init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = "gesture_deck_page"; layoutResource = R.layout.pref_preview }
        override fun onBindViewHolder(holder: PreferenceViewHolder) {
            super.onBindViewHolder(holder)
            val root = holder.itemView as ViewGroup
            root.removeAllViews()
            val v = view ?: GestureDeckView(context, swipes).also { view = it }
            (v.parent as? ViewGroup)?.removeView(v)
            root.addView(v, ViewGroup.LayoutParams(-1, -2))
        }
    }

    /** The home screen's view indicator dots, one per page, the first lit. */
    private class Dots(ctx: Context) : View(ctx) {
        var count = 0; set(v) { field = v; invalidate() }
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { contentDescription = "deck dots"; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_YES }
        override fun onDraw(c: Canvas) {
            val d = resources.displayMetrics.density
            val r = 2.2f * d; val gap = 8 * d
            var x = (width - (count - 1) * gap) / 2f
            for (i in 0 until count) { p.color = if (i == 0) 0xFFFFFFFF.toInt() else 0xFF555555.toInt(); c.drawCircle(x, height / 2f, r, p); x += gap }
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
     * name under it. [art] is a [Type] id or "status". Required cards get a red dot, the one that is always first ([fixed]) a
     * blue one; a swipe-only one a dashed accent
     * frame; a missing one a red ring.
     */
    class CardView(ctx: Context, private val art: String, private val variant: Int, private val name: String, mini: Boolean,
                   private val required: Boolean = false, private val only: Boolean = false, private val need: Boolean = false,
                   private val scrolls: Boolean = false, private val fixed: Boolean = false) : View(ctx) {
        private val d = resources.displayMetrics.density
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        private val artW = (if (mini) 52 else 78) * d
        private val artH = (if (mini) 78 else 118) * d
        private val ring = 3 * d
        private val textSize = (if (mini) 9 else 11) * resources.displayMetrics.scaledDensity
        private val radius = (if (mini) 8 else 11) * d

        private val appIcon = if (art == Type.APP.id && variant >= 0) runCatching {
            val cn = android.content.ComponentName.unflattenFromString(AppPanes.component(context, variant)!!)!!
            android.graphics.drawable.BitmapDrawable(resources, IconFactory.render(context.packageManager.getActivityIcon(cn), (artW * 24 / 60).toInt(), cn))
        }.getOrNull() else null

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
            // The name under the card; a red dot before a required one, a blue one before the one that cannot move. Shrinks to fit, never wraps.
            p.style = Paint.Style.FILL; p.typeface = N9.FONT; p.textSize = textSize
            val dot = if (required || fixed) "● " else ""
            val full = p.measureText(dot + name)
            if (full > width) p.textSize = textSize * width / full
            val y = box.bottom + 5 * d - p.fontMetrics.ascent
            var x = (width - p.measureText(dot + name)) / 2
            if (dot.isNotEmpty()) { p.color = if (required) DENY else OK; c.drawText(dot, x, y, p); x += p.measureText(dot) }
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
                "widgets" -> {
                    WIDGETS[variant % 3].forEach { b ->
                        rr(c, b.x, b.y, b.w, b.h, 4f, b.color)
                        l(c, b.x + 4, b.y + 5, b.w * 0.4f, WHITE, 1.6f)
                    }
                    // One scrolling list (Home screen views → Widgets layout): its scroll bar; fixed screens have none.
                    if (scrolls) { rr(c, 57.5f, 4f, 1.5f, 82f, 0.75f, 0xFF333333.toInt()); rr(c, 57.5f, 6f, 1.5f, 26f, 0.75f, 0xFFAAAAAA.toInt()) }
                }
                // A Home view: a widget among application icons, placed freely (gaps where nothing is).
                "home" -> {
                    rr(c, 5f, 8f, 36f, 25f, 4f, 0xFF1C3A5C.toInt()); l(c, 9f, 13f, 14f, WHITE, 1.6f)
                    HOME[variant % 2].forEachIndexed { i, (k, r) -> sq(c, 5 + k * 13.2f, 8 + r * 15.5f, 9.5f, ICON[(i * 3 + variant) % 8]) }
                }
                // Smartspacer draws its own view: the card shows Smartspacer's own icon.
                "smartspacer" -> runCatching { context.packageManager.getApplicationIcon(Smartspacer.PACKAGE) }.getOrNull()?.let {
                    it.setBounds(15, 30, 45, 60); it.draw(c)
                }
                // An application standing in its view, with its border; its icon once one is chosen.
                "app" -> {
                    rr(c, 6f, 9f, 48f, 72f, 3f, 0xFF1C1C1E.toInt())
                    p.style = Paint.Style.STROKE; p.strokeWidth = 0.8f; p.color = 0xFF8C8C8C.toInt()
                    c.drawRoundRect(6f, 9f, 54f, 81f, 3f, 3f, p)
                    if (appIcon != null) { appIcon.setBounds(18, 33, 42, 57); appIcon.draw(c) } else sq(c, 18f, 33f, 24f, ICON[0])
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
            // A Home view's icons, as column and row of the Applications drawing's grid: two arrangements.
            val HOME = listOf(
                listOf(3 to 0, 3 to 1, 0 to 2, 1 to 2, 3 to 2, 2 to 3, 0 to 4, 1 to 4, 2 to 4, 3 to 4),
                listOf(3 to 1, 0 to 2, 2 to 2, 1 to 3, 3 to 3, 0 to 4, 1 to 4, 2 to 4, 3 to 4))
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
