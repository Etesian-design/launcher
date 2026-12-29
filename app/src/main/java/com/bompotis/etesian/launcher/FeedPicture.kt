package com.bompotis.etesian.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import java.util.concurrent.Executors

/**
 * Pictures under entries of Events: feed posts' (from the Feeds app, which fetches them) and those in messages. Read once,
 * off the main thread, at the size shown.
 */
object FeedPicture {
    private val made = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, b: Bitmap) = b.byteCount
    }
    private val none = HashSet<String>()
    private val waiting = HashMap<String, MutableList<(Bitmap) -> Unit>>()
    private val io = Executors.newFixedThreadPool(2)
    private val main = Handler(Looper.getMainLooper())

    /** The picture at [address] (a content uri), about [px] wide, when it is there already; else [ready] gets it later, if there is one. */
    fun get(ctx: Context, address: String, px: Int, ready: (Bitmap) -> Unit): Bitmap? {
        if (address.isEmpty()) return null
        val key = "$address/$px"
        made.get(key)?.let { return it }
        if (key in none) return null
        waiting[key]?.let { it += ready; return null }
        waiting[key] = mutableListOf(ready)
        val app = ctx.applicationContext
        io.execute {
            val b = runCatching {
                val bytes = app.contentResolver.openInputStream(Uri.parse(address))!!.use { it.readBytes() }
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
                var sample = 1
                while (size.outWidth / (sample * 2) >= px) sample *= 2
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
