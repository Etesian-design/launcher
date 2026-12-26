package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The question when an application with a smart feature is dropped into the AI workspace (etesian-design XAiWorkspace, x-aiq): add the feature, or open the
 * application there. Messaging's feature is its agents, of which several can be ticked. It fills the menu: a click beside it, or Esc, is neither.
 */
@SuppressLint("ViewConstructor")
class AiAsk(context: Context, private val name: String, private val open: (() -> Unit)?, private val gone: () -> Unit) : FrameLayout(context) {
    private val title = AiParts.text(context, 20f, face = N9.FONT_LIGHT).apply { text = context.getString(R.string.ai_add_app, name); maxLines = 2; ellipsize = TextUtils.TruncateAt.END; androidx.core.view.ViewCompat.setAccessibilityHeading(this, true) }
    private val line = AiParts.text(context, AiLook.SMALL, AiLook.SECONDARY)
    private val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = MostScroll(context).apply { addView(rows) }
    private val buttons = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    val box = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(16f), dp(16f), dp(16f), dp(16f))
        background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat(); setColor(AiLook.SURFACE); setStroke(maxOf(1, dp(1f)), AiLook.EDGE) }
        elevation = dp(16f).toFloat()
        isClickable = true
        accessibilityPaneTitle = context.getString(R.string.ai_add_app, name)
        fun add(v: View, top: Float) = addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) })
        add(title, 0f); add(line, 4f); add(scroll, 8f); add(buttons, 12f)
    }

    init {
        addView(box, LayoutParams(dp(330f), LayoutParams.WRAP_CONTENT))
        setOnClickListener { gone() }
        isFocusable = false; importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        line.setText(R.string.ai_looking)
        buttons(null)
    }

    /** Places the box under [x], [y] of this view, as far as there is room. */
    fun at(x: Int, y: Int) {
        addOnLayoutChangeListener { _, l, t, r, b, _, _, _, _ ->
            val w = r - l; val h = b - t
            scroll.atMost((h - dp(260f)).coerceAtLeast(dp(110f)))
            box.translationX = x.coerceIn(dp(8f), maxOf(dp(8f), w - box.width - dp(8f))).toFloat() - box.left
            box.translationY = y.coerceIn(dp(8f), maxOf(dp(8f), h - box.height - dp(8f))).toFloat()
        }
        box.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) post { requestLayout() } }
    }

    private var accent: TextView? = null
    private fun buttons(add: Pair<String, () -> Unit>?) {
        val had = buttons.findFocus() != null
        buttons.removeAllViews(); accent = null
        fun put(v: View) = buttons.addView(v, LinearLayout.LayoutParams(-1, -2).apply { if (buttons.childCount > 0) topMargin = dp(8f) })
        add?.let { (label, go) -> put(AiParts.button(context, label, accent = true) { go() }.also { accent = it }) }
        open?.let { o -> put(AiParts.button(context, context.getString(R.string.ai_open_here, name), accent = false) { o() }) }
        if (had || add != null) (accent?.takeIf { it.isEnabled } ?: buttons.getChildAt(0))?.requestFocus()
    }

    /** An application's own feature. */
    fun feature(a: AiApp, add: () -> Unit) {
        line.text = listOfNotNull(a.reads.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.ai_feature_reads, it) }, a.prepares.takeIf { it.isNotEmpty() }?.let { context.getString(R.string.ai_feature_prepares, it) })
            .joinToString("\n").ifEmpty { a.title }
        buttons(context.getString(R.string.ai_add_app, name) to add)
    }

    /** Messaging's agents; those that are there already are ticked for good. */
    fun agents(all: List<AiAgent>, face: (AiAgent) -> android.graphics.Bitmap?, add: (List<String>) -> Unit) {
        val new = all.filter { !it.here }
        val ticked = LinkedHashSet<String>()
        if (new.size == 1) ticked += new[0].id
        line.setText(if (all.isEmpty()) R.string.ai_no_agents else if (new.isEmpty()) R.string.ai_all_here else R.string.ai_which)
        fun label() = accent?.let { b ->
            b.text = if (ticked.isEmpty()) context.getString(R.string.ai_add_agents) else resources.getQuantityString(R.plurals.ai_add_agents, ticked.size, ticked.size)
            b.isEnabled = ticked.isNotEmpty(); b.alpha = if (b.isEnabled) 1f else 0.5f
        }
        rows.removeAllViews()
        pictures.clear()
        all.forEach { a ->
            rows.addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(57f); setPadding(0, dp(7f), 0, dp(7f))
                val pic = AiParts.picture(context); pictures += { AiParts.show(pic, face(a)) }
                addView(pic, LinearLayout.LayoutParams(dp(32f), dp(32f)).apply { marginEnd = dp(10f) })
                val where = if (a.here) context.getString(R.string.ai_here_already) else when { !a.ready -> context.getString(R.string.ai_agent_not_ready); a.place == "phone" -> context.getString(R.string.ai_this_device); a.place == "own" -> context.getString(R.string.ai_own_server); else -> a.host }
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(AiParts.text(context, AiLook.SMALL).apply { text = a.name; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                    addView(AiParts.text(context, AiLook.XSMALL, AiLook.SECONDARY).apply { text = where; maxLines = 1; ellipsize = TextUtils.TruncateAt.END })
                }, LinearLayout.LayoutParams(0, -2, 1f))
                val tick = Tick(context)
                addView(tick, LinearLayout.LayoutParams(dp(28f), dp(28f)).apply { marginStart = dp(10f) })
                fun show() { tick.on = a.here || a.id in ticked }
                show()
                contentDescription = a.name + ", " + where
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.className = "android.widget.CheckBox"; info.isCheckable = true; @Suppress("DEPRECATION") info.isChecked = tick.on
                    }
                }
                if (a.here) { alpha = 0.6f; isEnabled = false }
                else {
                    foreground = AiParts.ring(context); defaultFocusHighlightEnabled = false
                    setOnClickListener { if (!ticked.remove(a.id)) ticked += a.id; show(); label(); sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) }
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        look()
        buttons(if (new.isEmpty()) null else "" to { add(ticked.toList()) })
        label()
        (rows.children().firstOrNull { it.isEnabled } ?: buttons.getChildAt(0))?.requestFocus()
    }

    /** It could not be asked what there is. */
    fun nothing(words: String) { line.text = words; buttons(null) }

    private val pictures = mutableListOf<() -> Unit>()
    /** Pictures came. */
    fun look() = pictures.forEach { it() }

    private fun android.view.ViewGroup.children() = (0 until childCount).map { getChildAt(it) }

    /** The design's check box. */
    private class Tick(ctx: Context) : FrameLayout(ctx) {
        private val mark = android.widget.ImageView(ctx).apply { setImageDrawable(ctx.getDrawable(R.drawable.ic_hd_check)?.mutate()?.apply { setTint(0xFFFFFFFF.toInt()) }); setPadding(dp(4f), dp(4f), dp(4f), dp(4f)) }
        init { addView(mark, LayoutParams(-1, -1)); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
        var on = false
            set(v) {
                field = v
                mark.visibility = if (v) VISIBLE else GONE
                background = GradientDrawable().apply { cornerRadius = dp(8f).toFloat(); if (v) setColor(AiLook.ACCENT) else setStroke(dp(2f), 0xFFB9B9B9.toInt()) }
            }
    }
}
