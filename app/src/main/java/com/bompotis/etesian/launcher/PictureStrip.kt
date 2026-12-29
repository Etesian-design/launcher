package com.bompotis.etesian.launcher

import android.app.Notification
import android.content.Context
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView

/** A picture in an entry of Events: at an address, or in the notification itself. */
class EntryPicture(val address: String, val icon: Icon? = null) {
    companion object {
        /** What a notification shows: the last pictures among its messages, else its one big picture. */
        fun of(n: Notification): List<EntryPicture> = runCatching {
            @Suppress("DEPRECATION")
            val sent = n.extras.getParcelableArray(Notification.EXTRA_MESSAGES).orEmpty().filterIsInstance<Bundle>()
                .filter { it.getString("type").orEmpty().startsWith("image/") }
                .mapNotNull { it.getParcelable<Uri>("uri") }.map { EntryPicture(it.toString()) }
            if (sent.isNotEmpty()) return sent.takeLast(PictureStrip.MOST)
            @Suppress("DEPRECATION")
            val big = n.extras.getParcelable<Bitmap>(Notification.EXTRA_PICTURE)?.let { Icon.createWithBitmap(it) }
                ?: n.extras.getParcelable<Icon>(Notification.EXTRA_PICTURE_ICON)
            listOfNotNull(big?.let { if (it.type == Icon.TYPE_URI) EntryPicture(it.uri.toString()) else EntryPicture("", it) })
        }.getOrDefault(emptyList())
    }
}

/**
 * An entry's pictures as on the N9: under its text and as wide, past the application's icon. One is 16:9; several stand
 * side by side, square. One that cannot be read takes no space.
 */
class PictureStrip(ctx: Context) : ViewGroup(ctx) {
    private var shown: List<EntryPicture> = emptyList()
    private val gap = dp(3f)

    init { visibility = View.GONE }

    fun show(pictures: List<EntryPicture>) {
        shown = pictures
        removeAllViews(); visibility = View.GONE
        val px = resources.displayMetrics.widthPixels / pictures.size.coerceAtLeast(1)
        pictures.take(MOST).forEach { p ->
            val v = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; visibility = View.GONE; contentDescription = "Picture" }
            addView(v)
            fun put(b: Bitmap) { v.setImageBitmap(b); v.visibility = View.VISIBLE; visibility = View.VISIBLE }
            if (p.icon != null) p.icon.loadDrawable(context)?.let { v.setImageDrawable(it); v.visibility = View.VISIBLE; visibility = View.VISIBLE }
            else FeedPicture.get(context, p.address, px) { b -> if (shown === pictures) put(b) }?.let(::put)
        }
    }

    private fun there() = (0 until childCount).map(::getChildAt).filter { it.visibility != View.GONE }

    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w); val views = there()
        val each = if (views.isEmpty()) 0 else (width - gap * (views.size - 1)) / views.size
        val high = if (views.size == 1) width * 9 / 16 else each
        views.forEach { it.measure(MeasureSpec.makeMeasureSpec(each, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(high, MeasureSpec.EXACTLY)) }
        setMeasuredDimension(width, high)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        var x = 0
        there().forEach { it.layout(x, 0, x + it.measuredWidth, it.measuredHeight); x += it.measuredWidth + gap }
    }

    companion object {
        /** Side by side, at most. */
        const val MOST = 3
    }
}
