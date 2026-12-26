package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.text.InputType
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The AI workspace's part of the desktop menu, under its windows (etesian-design XAiWorkspace): the newest answer with what the agents prepared, what is in the
 * workspace with ✕ on each, and the text field that writes to its agents. The conversation itself is in Messaging. What an agent says is
 * plain text here: nothing in it can be tapped but the buttons it prepared, and those only open something.
 */
@SuppressLint("ViewConstructor")
class AiPanel(context: Context, private val does: Does) : LinearLayout(context) {
    /** What the user does here. */
    interface Does {
        fun face(a: AiAgent): android.graphics.Bitmap?
        fun icon(pkg: String): android.graphics.Bitmap?
        /** Messaging's name on this phone. */
        val messages: String
        /** The agents can read the windows too. */
        val readsWindows: Boolean
        fun send(text: String, sent: (Boolean) -> Unit)
        fun stop()
        fun press(b: AiButton)
        fun conversation()
        fun remove(a: AiAgent)
        fun remove(a: AiApp)
        fun remove(i: AiItem)
        fun seen(yes: Boolean)
    }

    private val talk = LinearLayout(context).apply { orientation = VERTICAL }
    private val talkScroll = MostScroll(context).apply {
        background = AiParts.surface(context, 0x0FFFFFFF); clipToOutline = true
        foreground = AiParts.ring(context); defaultFocusHighlightEnabled = false
        addView(talk)
    }
    private val asked = AiParts.text(context, AiLook.SMALL).apply { background = AiParts.surface(context, 0xFF1B69D3.toInt()).apply { cornerRadius = dp(12f).toFloat() }; setPadding(dp(13f), dp(9f), dp(13f), dp(9f)) }
    private val heading = AiParts.text(context, AiLook.SMALL, AiLook.SECONDARY, N9.FONT_BOLD).apply { setText(R.string.ai_in_here); androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) }
    private val tray = FlowLayout(context, dp(8f))
    private val trayScroll = MostScroll(context).apply { addView(tray) }
    /** What went wrong, in words; read out when it changes. */
    private val word = AiParts.text(context, AiLook.SMALL, 0xFFFFB4A8.toInt()).apply { visibility = GONE; accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE }
    val field: EditText = object : EditText(context) {
        // A window's or an event's drag is for the page around the field, not text for it.
        override fun onDragEvent(e: DragEvent) = if (e.localState is DeskLoad) false else super.onDragEvent(e)
    }.apply {
        setHintTextColor(0x99FFFFFF.toInt()); setTextColor(N9.TEXT); textSize = 16f; typeface = N9.FONT_LIGHT
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        setHorizontallyScrolling(false); maxLines = 4
        imeOptions = EditorInfo.IME_ACTION_SEND or EditorInfo.IME_FLAG_NO_EXTRACT_UI or EditorInfo.IME_FLAG_NO_FULLSCREEN
        minHeight = dp(38f); setPadding(dp(15f), dp(8f), dp(15f), dp(8f)); gravity = Gravity.CENTER_VERTICAL or Gravity.START
        val shape = FieldDrawable(0xFF222222.toInt(), 0xFF3A3A3A.toInt(), resources.displayMetrics.density, dp(38f).toFloat())
        background = shape; defaultFocusHighlightEnabled = false
        setOnFocusChangeListener { _, on -> shape.rimColor = if (on) AiLook.ACCENT else 0xFF3A3A3A.toInt() }
        filters = arrayOf(android.text.InputFilter.LengthFilter(20_000))
        setOnEditorActionListener { _, action, e ->
            if (action == EditorInfo.IME_ACTION_SEND || e?.keyCode == KeyEvent.KEYCODE_ENTER || e?.keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER) { if (e == null || e.action == KeyEvent.ACTION_DOWN) send(); true } else false
        }
    }
    private val send = AiParts.button(context, context.getString(R.string.ai_send), accent = true) { send() }
    private val asking = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(field, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)); addView(send, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginStart = dp(10f) })
    }
    private val note = AiParts.text(context, AiLook.SMALL, AiLook.SECONDARY)

    private var state: AiState? = null
    private var answer: AiAnswer? = null
    private var sending = false

    init {
        orientation = VERTICAL
        setBackgroundColor(0xFF000000.toInt())
        isClickable = true   // empty space here is not the windows' empty space
        fun add(v: View, top: Float = 0f) = addView(v, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) })
        add(talkScroll); add(heading, 18f); add(trayScroll, 10f); add(word, 12f); add(asking, 16f); add(note, 10f)
        talk.setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        space(0, 0, true)
    }

    private var bottom = 0
    /** The room there is: the pane's [height], which has [windows] above or not, and what the bars or the keyboard cover [below]. */
    fun space(height: Int, below: Int, windows: Boolean) {
        val narrow = width in 1 until dp(560f)
        val side = dp(if (narrow) 16f else 40f)
        bottom = below
        setPadding(side, dp(10f), side, below + dp(if (narrow) 14f else 28f))
        if (height <= 0) return
        all = height
        // the windows keep some of the pane
        share = if (!windows) height else ((height - below) * (if (height - below < dp(620f)) 0.75f else 0.68f)).toInt() + below
        requestLayout()
    }

    private var all = 0
    private var share = 0

    /** The heading, the text field and the note are always whole, however many lines they take; the talk and the tray have what is left and scroll. */
    override fun onMeasure(w: Int, h: Int) {
        val widest = ((MeasureSpec.getSize(w) - paddingLeft - paddingRight) * 0.75f).toInt()
        if (widest > 0 && asked.maxWidth != widest) { asked.maxWidth = widest; talk.forceLayout(); talkScroll.forceLayout() }
        if (all > 0) {
            val inside = MeasureSpec.makeMeasureSpec(MeasureSpec.getSize(w) - paddingLeft - paddingRight, MeasureSpec.EXACTLY); val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            var fixed = paddingTop + paddingBottom
            for (i in 0 until childCount) getChildAt(i).takeIf { it.visibility != GONE }?.let { v ->
                fixed += (v.layoutParams as LayoutParams).topMargin
                if (v !== talkScroll && v !== trayScroll) { v.measure(inside, free); fixed += v.measuredHeight }
            }
            val room = maxOf(share - fixed, minOf(all - fixed, dp(142f)))
            tray.measure(inside, free)
            val inTray = minOf(dp(190f), (room * 0.45f).toInt()).coerceAtLeast(dp(46f))
            trayScroll.atMost(inTray)
            talkScroll.atMost((room - minOf(inTray, tray.measuredHeight)).coerceAtLeast(0))
        }
        super.onMeasure(w, h)
    }

    override fun onVisibilityAggregated(visible: Boolean) { super.onVisibilityAggregated(visible); does.seen(visible) }

    /** A drag of the menu's is over the page, or of another application. */
    fun say(text: String?) { word.text = text.orEmpty(); word.visibility = if (text.isNullOrEmpty()) GONE else VISIBLE }

    fun show(s: AiState, a: AiAnswer?, silent: Boolean) {
        val was = answer
        if (s != state || pictures) tray(s)
        talk(s, a)
        state = s; answer = a
        val names = s.agents.map { it.name }
        asking.visibility = if (names.isEmpty()) GONE else VISIBLE
        field.hint = context.getString(R.string.ai_write_to, if (names.size > 3 || names.size > 1 && names.sumOf { it.length } > 40) resources.getQuantityString(R.plurals.ai_agents, names.size, names.size) else and(names.map { if (it.length > 40) it.take(39).trimEnd() + "…" else it }))
        field.contentDescription = field.hint
        note.text = noteOf(s)
        enable()
        silentWord(silent)
        // The end is said once, not each word of it.
        if (was?.state == "writing" && a != null && a.state != "writing" && a.asked == was.asked)
            @Suppress("DEPRECATION") announceForAccessibility(a.said.joinToString("\n") { it.name + ": " + it.text.ifEmpty { it.problem }.take(400) })
    }

    private var isSilent = false
    private fun silentWord(silent: Boolean) {
        if (silent) say(context.getString(R.string.ai_silent, does.messages)) else if (isSilent) say(null)
        isSilent = silent
    }

    private fun enable() {
        val may = !sending && state?.writing != true && state?.agents.orEmpty().any { it.ready }
        send.isEnabled = may; send.alpha = if (may) 1f else 0.5f
    }

    private fun send() {
        val text = field.text.toString().trim()
        if (text.isEmpty() || !send.isEnabled) return
        sending = true; enable(); say(null)
        does.send(text) { ok ->
            sending = false; enable()
            // Kept when it did not go, and when more was written meanwhile.
            if (ok && field.text.toString().trim() == text) field.setText("")
        }
    }

    private fun and(l: List<String>) = when (l.size) { 0 -> ""; 1 -> l[0]; else -> context.getString(R.string.ai_and, l.dropLast(1).joinToString(", "), l.last()) }

    /** What they can read, and where they run. */
    private fun noteOf(s: AiState): String {
        if (s.agents.isEmpty()) return context.getString(R.string.ai_nobody, does.messages)
        val reads = context.getString(if (does.readsWindows) R.string.ai_reads_windows else R.string.ai_reads)
        val at = s.agents.filter { it.ready }.mapIndexed { i, a -> where(a, i == 0) }
        val idle = s.agents.filter { !it.ready }.map { it.name }
        return listOfNotNull(reads, at.takeIf { it.isNotEmpty() }?.joinToString(", ", postfix = "."), idle.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.ai_not_ready, and(it), does.messages) }).joinToString(" ")
    }
    private fun where(a: AiAgent, first: Boolean) = when (a.place) {
        "phone" -> context.getString(if (first) R.string.ai_runs_here else R.string.ai_also_here, a.name)
        "own" -> context.getString(if (first) R.string.ai_runs_own else R.string.ai_also_own, a.name, a.host)
        else -> context.getString(if (first) R.string.ai_runs_at else R.string.ai_also_at, a.name, a.host)
    }

    // ---- what is in it ----

    /** Some picture was not there yet. */
    private var pictures = false

    private fun tray(s: AiState) {
        val focused = tray.focusedChild?.let(tray::indexOfChild) ?: -1
        pictures = false
        tray.removeAllViews()
        s.agents.forEach { a -> tray.addView(chip(does.face(a), a.name, context.getString(R.string.ai_agent)) { does.remove(a) }) }
        s.apps.forEach { a -> tray.addView(chip(does.icon(a.pkg), a.title, if (a.there) a.line else context.getString(R.string.ai_app_gone)) { does.remove(a) }) }
        s.items.forEach { i -> tray.addView(chip(does.icon(i.from), i.name, itemNote(i), plain = i.from.isEmpty()) { does.remove(i) }) }
        val any = tray.childCount > 0
        heading.visibility = if (any) VISIBLE else GONE; trayScroll.visibility = heading.visibility
        // Taking one out with the keyboard goes on at the next.
        if (focused >= 0) (tray.getChildAt(minOf(focused, tray.childCount - 1))?.findViewWithTag<View>("out") ?: field).requestFocus()
        requestSpace()
    }

    private fun itemNote(i: AiItem) = when {
        i.copying -> context.getString(R.string.ai_copying)
        i.problem.isNotEmpty() -> context.getString(when (i.problem) {
            "no_pictures" -> R.string.ai_no_pictures; "big", "full", "many" -> R.string.ai_too_big; "empty" -> R.string.ai_nothing_in_it; "password" -> R.string.ai_password; "gone" -> R.string.ai_gone
            else -> R.string.ai_cant_read })
        i.note.isNotEmpty() -> i.note
        else -> context.getString(when (i.kind) { "picture" -> R.string.ai_picture; "text" -> R.string.ai_text; else -> R.string.ai_file })
    }

    private fun chip(icon: android.graphics.Bitmap?, title: String, line: String, plain: Boolean = false, out: () -> Unit) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL
        background = AiParts.surface(context, 0x17FFFFFF)
        setPaddingRelative(dp(7f), dp(6f), dp(4f), dp(6f))
        if (icon == null && !plain) pictures = true
        if (!plain) addView(AiParts.picture(context).also { AiParts.show(it, icon) }, LayoutParams(dp(30f), dp(30f)).apply { marginEnd = dp(9f) })
        addView(LinearLayout(context).apply {
            orientation = VERTICAL
            if (plain) setPaddingRelative(dp(4f), 0, 0, 0)
            for (t in listOf(AiParts.text(context, AiLook.SMALL).apply { text = title }, AiParts.text(context, AiLook.XSMALL, AiLook.SECONDARY).apply { text = line })) {
                t.includeFontPadding = false; t.maxLines = 1; t.ellipsize = TextUtils.TruncateAt.END; t.maxWidth = dp(260f)
                if (t.text.isNotEmpty()) addView(t, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { if (childCount > 0) topMargin = dp(3f) })
            }
        }, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f).apply { width = LayoutParams.WRAP_CONTENT })
        addView(ImageView(context).apply {
            tag = "out"
            setImageDrawable(context.getDrawable(R.drawable.ic_hd_close)?.mutate()?.apply { setTint(AiLook.SECONDARY) })
            setPadding(dp(7f), dp(7f), dp(7f), dp(7f))
            contentDescription = context.getString(R.string.ai_take_out, title); tooltipText = contentDescription
            foreground = AiParts.ring(context); defaultFocusHighlightEnabled = false
            setOnClickListener { isEnabled = false; out() }
        }, LayoutParams(dp(28f), dp(30f)).apply { marginStart = dp(6f) })
    }

    // ---- the newest answer ----

    /** One agent's words: kept while it writes, so that the keyboard's place and the reading go on. */
    private inner class Said(val key: String) {
        val face = AiParts.picture(context)
        val name = AiParts.text(context, AiLook.SMALL, face = N9.FONT_BOLD)
        val text = AiParts.text(context, AiLook.SMALL).apply { setLineSpacing(0f, 1.15f) }
        val state = AiParts.text(context, AiLook.SMALL, AiLook.SECONDARY)
        val buttons = FlowLayout(context, dp(8f))
        var shown: List<Any>? = null
        val column = LinearLayout(context).apply {
            orientation = VERTICAL
            addView(name); addView(text, below(4f)); addView(state, below(4f)); addView(buttons, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) })
        }
        val root = LinearLayout(context).apply {
            addView(face, LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(10f) }); addView(column, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        }
    }
    private fun below(top: Float) = LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(top) }
    private fun set(v: TextView, s: String) { if (v.text.toString() != s) v.text = s; v.visibility = if (s.isEmpty()) GONE else VISIBLE }

    private var said: List<Said> = emptyList()
    private fun talk(s: AiState, a: AiAnswer?) {
        talkScroll.visibility = if (a == null) GONE else VISIBLE
        if (a == null) { said = emptyList(); talk.removeAllViews(); return }
        // The end of what is being written stays in sight until the user scrolls away from it.
        val end = (a.state == "writing" || answer?.state == "writing") && talkScroll.scrollY + talkScroll.height >= talk.height - dp(8f)
        // Before anyone has spoken there is a line of its own for what goes on.
        val who = a.said.map { it.agent }.ifEmpty { listOf("") }.let { l -> l.mapIndexed { i, w -> w + "#" + l.take(i).count { it == w } } }
        if (who != said.map { it.key } || talk.childCount == 0) {
            talk.removeAllViews()
            talk.addView(asked, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { gravity = Gravity.END })
            val old = said
            said = who.map { w -> old.firstOrNull { it.key == w } ?: Said(w) }
            said.forEach { talk.addView(it.root, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(12f) }) }
        }
        set(asked, a.asked + (if (a.askedMore) "…" else "") + if (a.given.isEmpty()) "" else "\n" + context.getString(R.string.ai_with, a.given.joinToString(", ")))
        said.forEachIndexed { i, v -> bind(v, a.said.getOrNull(i), s, a, last = i == said.size - 1) }
        talkScroll.post {
            talkScroll.isFocusable = talkScroll.longer
            if (end && talkScroll.longer) talkScroll.scrollTo(0, talk.height)
        }
        requestSpace()
    }

    private fun bind(v: Said, x: AiSaid?, s: AiState, a: AiAnswer, last: Boolean) {
        val agent = s.agents.firstOrNull { it.id == x?.agent }
        v.face.visibility = if (x == null) GONE else VISIBLE
        if (x != null) AiParts.show(v.face, agent?.let(does::face) ?: v.face.drawable?.let { (it as? android.graphics.drawable.BitmapDrawable)?.bitmap })
        set(v.name, x?.name.orEmpty())
        set(v.text, x?.text.orEmpty() + if (x?.more == true) "…" else "")
        val lines = listOf(
            when {
                x?.state == "asks" || last && a.state == "asks" -> context.getString(R.string.ai_asks, does.messages)
                x?.state == "failed" -> x.problem.ifEmpty { context.getString(R.string.ai_failed) }
                x?.state == "stopped" || x == null && a.state == "stopped" -> context.getString(R.string.ai_stopped)
                x?.state == "writing" || last && a.state == "writing" -> context.getString(R.string.ai_writing)
                x == null -> context.getString(R.string.ai_no_answer)
                else -> ""
            },
            if (x?.more == true || last && a.more) context.getString(R.string.ai_more_there, does.messages) else "",
            if (last && a.waiting.isNotEmpty()) context.getString(R.string.ai_waiting, and(a.waiting), does.messages) else "")
        set(v.state, lines.filter { it.isNotEmpty() }.joinToString("\n"))
        val icons = x?.buttons.orEmpty().map { does.icon(it.pkg) }
        val shown = listOf<Any>(x?.buttons.orEmpty(), icons.map { it != null }, last, a.state)
        if (v.shown == shown) return
        val focused = v.buttons.focusedChild?.let(v.buttons::indexOfChild) ?: -1
        v.shown = shown
        v.buttons.removeAllViews()
        x?.buttons.orEmpty().forEachIndexed { i, b -> v.buttons.addView(AiParts.button(context, b.label, accent = true, small = true, icon = icons[i]) { does.press(b) }.apply { maxWidth = dp(420f) }) }
        if (last) {
            if (a.state == "writing") v.buttons.addView(AiParts.button(context, context.getString(R.string.ai_stop), accent = false, small = true) { does.stop() })
            val asks = a.state == "asks"
            v.buttons.addView(AiParts.button(context, context.getString(if (asks) R.string.ai_answer_in else R.string.ai_open_in, does.messages), accent = asks, small = true) { does.conversation() })
        }
        v.buttons.visibility = if (v.buttons.childCount == 0) GONE else VISIBLE
        if (focused >= 0) v.buttons.getChildAt(minOf(focused, v.buttons.childCount - 1))?.requestFocus()
    }

    /** Set by the page, which knows its height. */
    var onSpace: (() -> Unit)? = null
    private fun requestSpace() { post { onSpace?.invoke() } }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) { super.onSizeChanged(w, h, ow, oh); if (w != ow) requestSpace() }
}
