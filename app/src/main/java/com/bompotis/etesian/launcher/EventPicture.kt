package com.bompotis.etesian.launcher

import android.app.Notification
import android.app.Person
import android.content.Context
import android.content.pm.LauncherApps
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.drawable.Drawable
import android.graphics.drawable.Icon
import android.os.Bundle
import android.util.LruCache
import java.util.concurrent.Executors
import kotlin.math.max

/**
 * The picture a notification brings of its own (2026-12-28, owner): the person who wrote, the account that posted, the
 * album playing. Events shows it as Android does, with the application's icon small on its corner; the application's
 * icon alone stands for notifications without one, and for several of an application grouped together.
 */
class EventPicture(private val icon: Icon?, private val shortcut: ShortcutInfo?) {

    private fun drawable(ctx: Context): Drawable? = icon?.loadDrawable(ctx)
        ?: shortcut?.let { ctx.getSystemService(LauncherApps::class.java).getShortcutIconDrawable(it, 0) }

    /** A picture another application has to be asked for: never waited for while drawing. */
    private val slow get() = shortcut != null || icon?.type == Icon.TYPE_URI || icon?.type == Icon.TYPE_URI_ADAPTIVE_BITMAP

    companion object {
        /** Hidden in Android's API: what a messaging application gives its conversation. */
        private const val CONVERSATION_ICON = "android.conversationIcon"

        private val made = LruCache<String, Bitmap>(48)
        private val none = HashSet<String>()
        private val loading = HashSet<String>()
        private val io = Executors.newSingleThreadExecutor()
        private val main = android.os.Handler(android.os.Looper.getMainLooper())

        /**
         * [n]'s own picture, in Android's order: the conversation's, the caller's, the last person's who wrote (in a
         * conversation of two; a group's own picture comes first), the large icon, then the conversation's [shortcut].
         */
        fun of(n: Notification, shortcut: ShortcutInfo?): EventPicture? {
            val e = n.extras
            fun icon(key: String) = runCatching { @Suppress("DEPRECATION") (e.getParcelable<android.os.Parcelable>(key) as? Icon) }.getOrNull()
            val found = icon(CONVERSATION_ICON)
                ?: runCatching { @Suppress("DEPRECATION") e.getParcelable<Person>(Notification.EXTRA_CALL_PERSON)?.icon }.getOrNull()
                ?: (if (e.getBoolean(Notification.EXTRA_IS_GROUP_CONVERSATION)) n.getLargeIcon() else null)
                ?: writer(e) ?: n.getLargeIcon()
            return if (found != null || shortcut != null) EventPicture(found, shortcut) else null
        }

        /** The last person who wrote; the user's own messages have no sender. */
        private fun writer(e: Bundle): Icon? = runCatching {
            @Suppress("DEPRECATION")
            e.getParcelableArray(Notification.EXTRA_MESSAGES)?.asList()?.asReversed()?.firstNotNullOfOrNull { m ->
                ((m as? Bundle)?.getParcelable<android.os.Parcelable>("sender_person") as? Person)?.icon
            }
        }.getOrNull()

        /**
         * [item]'s picture at [px], with [app] on its corner; null when it has none, or not yet ([ready] is then
         * called once it is there).
         */
        fun bitmap(ctx: Context, item: EventItem, app: Bitmap?, px: Int, ready: () -> Unit): Bitmap? {
            val p = item.picture ?: return null
            val key = "${item.key}/${item.time}/$px"
            made.get(key)?.let { return it }
            if (key in none) return null
            if (!p.slow) return make(ctx, p, app, px).also { keep(key, it) }
            if (!loading.add(key)) return null
            io.execute {
                val b = make(ctx, p, app, px)
                main.post { loading -= key; keep(key, b); if (b != null) ready() }
            }
            return null
        }

        private fun keep(key: String, b: Bitmap?) {
            if (b != null) made.put(key, b) else { if (none.size > 200) none.clear(); none += key }
        }

        private fun make(ctx: Context, p: EventPicture, app: Bitmap?, px: Int): Bitmap? = runCatching {
            val d = p.drawable(ctx) ?: return null
            val picture = squircle(d, px)
            if (app == null) return picture
            val out = Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            c.drawBitmap(picture, null, android.graphics.RectF(0f, 0f, px * PICTURE, px * PICTURE), paint)
            // The application on the corner, with a black rim that keeps the two apart.
            val side = px * BADGE; val at = px - side; val rim = px * 0.035f
            c.save(); c.translate(at - rim, at - rim)
            c.drawPath(IconFactory.shape(side + 2 * rim), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = N9.BACKGROUND })
            c.restore()
            c.drawBitmap(app, null, android.graphics.RectF(at, at, px.toFloat(), px.toFloat()), paint)
            out
        }.getOrNull()

        private const val PICTURE = 0.94f
        private const val BADGE = 0.42f

        /**
         * [d] filling the launcher's icon shape. Applications often cut a person's picture round themselves: such a one
         * is enlarged until its circle covers the shape. A sign on nothing (a logo) stands on a dark tile instead.
         */
        private fun squircle(d: Drawable, px: Int): Bitmap {
            val w = d.intrinsicWidth.takeIf { it > 0 } ?: px; val h = d.intrinsicHeight.takeIf { it > 0 } ?: px
            // At the size it will have, never the size it came in: a photo may be several thousand pixels wide.
            val scale = px.toFloat() / minOf(w, h)
            val bw = max(1, (w * scale).toInt()); val bh = max(1, (h * scale).toInt())
            if (bw > px * 4 || bh > px * 4) return IconFactory.render(d, px, null)
            val src = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            d.setBounds(0, 0, bw, bh); d.draw(Canvas(src))
            return when (cut(src)) {
                Cut.FULL -> IconFactory.squircled(src, px)
                Cut.ROUND -> {
                    val inner = (minOf(bw, bh) / ROUND_ZOOM).toInt()
                    IconFactory.squircled(Bitmap.createBitmap(src, (bw - inner) / 2, (bh - inner) / 2, inner, inner), px)
                }
                Cut.SIGN -> Bitmap.createBitmap(px, px, Bitmap.Config.ARGB_8888).also { out ->
                    val c = Canvas(out)
                    c.drawPath(IconFactory.shape(px.toFloat()), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = N9.TILE })
                    val m = px * 0.16f
                    c.drawBitmap(src, null, android.graphics.RectF(m, m, px - m, px - m), Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
                }
            }
        }

        enum class Cut { FULL, ROUND, SIGN }
        /** How far the shape's corners reach beyond the circle inside the same square. */
        private const val ROUND_ZOOM = 1.24f

        private fun cut(b: Bitmap): Cut = cut { x, y ->
            Color.alpha(b.getPixel((x * (b.width - 1)).toInt(), (y * (b.height - 1)).toInt())) > 128
        }

        /** What a picture is cut to, from whether it is there ([solid]) at places given as parts of its width and height. */
        internal fun cut(solid: (Float, Float) -> Boolean): Cut {
            val corners = listOf(0.06f to 0.06f, 0.94f to 0.06f, 0.06f to 0.94f, 0.94f to 0.94f)
            if (corners.all { solid(it.first, it.second) }) return Cut.FULL
            // All along a circle a little inside the edge: a picture cut round, or cut to a rounder shape than ours.
            val round = (0 until 16).all { i ->
                val t = i / 16.0 * 2 * Math.PI
                solid((0.5 + 0.46 * Math.cos(t)).toFloat(), (0.5 + 0.46 * Math.sin(t)).toFloat())
            }
            return if (round) Cut.ROUND else Cut.SIGN
        }
    }
}
