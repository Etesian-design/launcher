package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/** Feed posts' pictures, from the Feeds app, which fetches them: read once, off the main thread, at the size shown. */
object FeedPicture {
    private val made = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, b: Bitmap) = b.byteCount
    }
    private val none = HashSet<String>()
    private val waiting = HashMap<String, MutableList<(Bitmap) -> Unit>>()
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** [post]'s picture, about [px] wide, when it is there already; else [ready] gets it later, if there is one. */
    fun get(ctx: Context, post: Feeds.Item, px: Int, ready: (Bitmap) -> Unit): Bitmap? {
        if (post.picture.isEmpty()) return null
        val key = "${post.picture}/$px"
        made.get(key)?.let { return it }
        if (key in none) return null
        waiting[key]?.let { it += ready; return null }
        waiting[key] = mutableListOf(ready)
        val app = ctx.applicationContext
        io.execute {
            val b = runCatching {
                val bytes = app.contentResolver.openInputStream(Uri.parse(post.picture))!!.use { it.readBytes() }
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
                var sample = 1
                while (minOf(size.outWidth, size.outHeight) / (sample * 2) >= px) sample *= 2
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            }.getOrNull()
            main.post {
                if (b != null) made.put(key, b) else none += key
                waiting.remove(key).orEmpty().forEach { r -> if (b != null) r(b) }
            }
        }
        return null
    }

    /** The feeds were loaded again: what could not be fetched is tried again. */
    fun retry() = none.clear()
}
