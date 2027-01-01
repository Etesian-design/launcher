package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Bitmap
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** One thing a search found, as an icon with its name under it. */
internal class FoundTile(val title: String, val label: String, val icon: () -> Bitmap?, val tap: (View) -> Unit, val hold: (View) -> Unit)

/** A line of them: applications and shortcuts where the search has a size of its own for them, and Search in apps. */
internal class FoundLine(val tiles: List<FoundTile>)

internal class FoundTilesView(ctx: Context) : LinearLayout(ctx) {
    init { setPadding(dp(4f), dp(2f), dp(4f), dp(2f)) }

    fun show(line: FoundLine, columns: Int, size: Int) {
        removeAllViews()
        weightSum = columns.toFloat()
        line.tiles.forEach { t ->
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                dp(if (size < 36) 4f else 6f).let { setPadding(dp(2f), it, dp(2f), it) }
                addView(ImageView(context).apply { t.icon()?.let(::setImageBitmap) ?: setImageResource(android.R.drawable.ic_menu_search) }, LayoutParams(dp(size.toFloat()), dp(size.toFloat())))
                addView(TextView(context).apply {
                    text = t.title; setTextColor(N9.TEXT); textSize = if (size < 36) 10f else 11.5f; typeface = N9.FONT
                    gravity = Gravity.CENTER_HORIZONTAL; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                    setPadding(0, dp(4f), 0, 0)
                }, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
                contentDescription = t.label
                setOnClickListener(t.tap)
                setOnLongClickListener { t.hold(it); true }
            }, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
    }

    companion object {
        /** The icon's size, in dp. */
        const val MIN = 20; const val MAX = 70; const val DEFAULT = 44
        /** How many icons of [size] go on a line of [width] px: with room between them, and for some of the name. */
        fun columns(ctx: Context, width: Int, size: Int) = (width / ctx.dp(maxOf(size + 20, 46).toFloat())).coerceAtLeast(3)
    }
}
