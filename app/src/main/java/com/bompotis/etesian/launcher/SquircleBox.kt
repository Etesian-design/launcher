package com.bompotis.etesian.launcher

import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.drawable.Drawable
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sign
import kotlin.math.sin

/** What a badge, a chip or a tick stands on: a squircle, or when wider than tall a bar with a squircle's halves at its ends. */
class SquircleBox(color: Int, stroke: Int = 0, strokeWidth: Float = 0f) : Drawable() {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { this.color = color }
    private val rim = if (strokeWidth <= 0f) null else Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; this.color = stroke; this.strokeWidth = strokeWidth
    }
    private val path = Path()

    override fun onBoundsChange(b: Rect) {
        val inset = (rim?.strokeWidth ?: 0f) / 2
        val w = b.width() / 2f - inset; val h = b.height() / 2f - inset
        val r = minOf(w, h)
        fun at(v: Double, half: Float) = (sign(v) * (half - r + r * abs(v).pow(2 / 2.8))).toFloat()
        path.rewind()
        for (i in 0 until 96) {
            val x = b.exactCenterX() + at(cos(2 * PI * i / 96), w); val y = b.exactCenterY() + at(sin(2 * PI * i / 96), h)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        path.close()
    }

    override fun draw(c: Canvas) { c.drawPath(path, fill); rim?.let { c.drawPath(path, it) } }
    override fun getOutline(outline: Outline) = outline.setPath(path)
    override fun setAlpha(alpha: Int) { fill.alpha = alpha; rim?.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { fill.colorFilter = filter; rim?.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}
