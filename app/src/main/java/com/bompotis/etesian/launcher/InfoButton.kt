package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Shader
import android.view.View

/**
 * The N9 info button (Settings, beside Flight mode; owner's screenshot, 2026-11-25): a small filled dark squircle, lit
 * from the top (#4A4A4C to #2C2C2E), with a bold white "i". It sits at the end of a row or a heading and opens the guide
 * for just that part, so the page itself carries no explanations. [label] names what it explains ("About actions").
 * Design system: HdInfoButton.
 */
class InfoButton(ctx: Context, label: String, private val sizeDp: Float = 30f) : View(ctx) {
    private val d = resources.displayMetrics.density
    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private var shape = Path()

    init {
        contentDescription = label
        isClickable = true; isFocusable = true
    }

    override fun onMeasure(w: Int, h: Int) {
        val s = (sizeDp * d).toInt()
        setMeasuredDimension(s, s)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        shape = IconFactory.superellipse(minOf(w, h).toFloat(), 2.8)
    }

    override fun setPressed(pressed: Boolean) { super.setPressed(pressed); invalidate() }

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height).toFloat()
        p.style = Paint.Style.FILL
        p.shader = LinearGradient(0f, 0f, 0f, s, 0xFF4A4A4C.toInt(), 0xFF2C2C2E.toInt(), Shader.TileMode.CLAMP)
        c.drawPath(shape, p)
        p.shader = null
        p.color = N9.TEXT
        p.typeface = N9.FONT_BOLD
        p.textSize = s * 0.6f
        p.textAlign = Paint.Align.CENTER
        val fm = p.fontMetrics
        c.drawText("i", s / 2, s / 2 - (fm.ascent + fm.descent) / 2, p)
        // Pressed: darker, as the design system's brightness(.7).
        if (isPressed) { p.color = 0x4D000000; c.drawPath(shape, p) }
    }
}
