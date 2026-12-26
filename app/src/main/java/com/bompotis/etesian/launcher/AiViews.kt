package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.TextView

/** The parts the AI workspace's page and its question are made of. */
internal object AiParts {
    fun text(ctx: Context, size: Float, color: Int = N9.TEXT, face: android.graphics.Typeface = N9.FONT) = TextView(ctx).apply {
        textSize = size; setTextColor(color); typeface = face; textAlignment = View.TEXT_ALIGNMENT_VIEW_START
    }

    /** The accent's outline around what has the keyboard's focus. */
    fun ring(ctx: Context, radius: Float = 8f): Drawable = StateListDrawable().apply {
        addState(intArrayOf(android.R.attr.state_focused), GradientDrawable().apply { cornerRadius = ctx.dp(radius).toFloat(); setStroke(ctx.dp(2f), 0xFFFFFFFF.toInt()) })
    }

    /** A button of the design: the [accent]'s for what the page is for, a dark one for the rest. */
    fun button(ctx: Context, label: String, accent: Boolean, small: Boolean = false, icon: Bitmap? = null, onClick: () -> Unit) = TextView(ctx).apply {
        text = label
        setTextColor(N9.TEXT); textSize = if (small) AiLook.SMALL else 15f; typeface = N9.FONT_BOLD
        gravity = Gravity.CENTER; maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        // room for a bold letter that is wider than it says, or its end is cut off
        setShadowLayer(ctx.dp(2f).toFloat(), 0f, 0f, 0)
        minHeight = ctx.dp(if (small) 30f else 38f)
        setPadding(ctx.dp(if (small) 11f else 15f), ctx.dp(5f), ctx.dp(if (small) 11f else 15f), ctx.dp(5f))
        icon?.let { b ->
            val s = ctx.dp(18f)
            setCompoundDrawablesRelative(android.graphics.drawable.BitmapDrawable(resources, b).apply { setBounds(0, 0, s, s) }, null, null, null); compoundDrawablePadding = ctx.dp(7f)
        }
        background = FieldDrawable(if (accent) intArrayOf(0xFF2D77DA.toInt(), 0xFF185FBE.toInt()) else intArrayOf(0xFF1C1C1C.toInt(), 0xFF101010.toInt(), 0xFF080808.toInt()),
            if (accent) 0 else 0xFF393839.toInt(), resources.displayMetrics.density, ctx.dp(38f).toFloat(), shade = false)
        foreground = ring(ctx, 11f)
        defaultFocusHighlightEnabled = false
        accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: android.view.accessibility.AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.className = "android.widget.Button" }
        }
        setOnClickListener { onClick() }
    }

    fun picture(ctx: Context) = ImageView(ctx).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
    /** [b], or a plain tile while there is none. */
    fun show(v: ImageView, b: Bitmap?) {
        if (b != null) { v.setImageBitmap(b); v.background = null }
        else { v.setImageDrawable(null); v.background = GradientDrawable().apply { cornerRadius = v.dp(9f).toFloat(); setColor(N9.BUTTON) } }
    }

    fun surface(ctx: Context, color: Int) = GradientDrawable().apply { cornerRadius = ctx.dp(8f).toFloat(); setColor(color) }
}

/** Children in lines, from the start, as many in each as fit. */
internal class FlowLayout(ctx: Context, private val gap: Int) : ViewGroup(ctx) {
    override fun onMeasure(ws: Int, hs: Int) {
        val w = MeasureSpec.getSize(ws)
        val h = lay(w) { v, _, _ -> v }
        setMeasuredDimension(w, h)
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val rtl = layoutDirection == LAYOUT_DIRECTION_RTL
        lay(w) { v, x, y -> (if (rtl) w - x - v.measuredWidth else x).let { v.layout(it, y, it + v.measuredWidth, y + v.measuredHeight) }; v }
    }
    private fun lay(w: Int, place: (View, Int, Int) -> View): Int {
        var x = 0; var y = 0; var line = 0
        for (i in 0 until childCount) {
            val v = getChildAt(i)
            if (v.visibility == GONE) continue
            if (!isLayoutRequested || v.measuredWidth == 0 || v.isLayoutRequested || v.measuredWidth > w)
                v.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            if (x > 0 && x + v.measuredWidth > w) { x = 0; y += line + gap; line = 0 }
            place(v, x, y)
            x += v.measuredWidth + gap; line = maxOf(line, v.measuredHeight)
        }
        return y + line
    }
}

/** Scrolls what is taller than [most]. */
@SuppressLint("ViewConstructor")
internal class MostScroll(ctx: Context) : ScrollView(ctx) {
    private var most = Int.MAX_VALUE
    /** For the parent, while it measures. */
    fun atMost(v: Int) { if (v != most) { most = v; forceLayout() } }
    init { isFocusable = false; overScrollMode = OVER_SCROLL_NEVER; isVerticalScrollBarEnabled = true }
    override fun onMeasure(w: Int, h: Int) = super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST))
    val longer get() = (getChildAt(0)?.height ?: 0) > height
}
