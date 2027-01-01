package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.PreferenceManager

/**
 * What search finds: the search as it is set now, at half its size, redrawn at every change. The phone's own applications,
 * made-up people and messages, drawn by what draws the real results ([FoundTilesView], [IconCell], [OpenMatches]).
 */
@SuppressLint("ViewConstructor")
class SearchPreview(ctx: Context, private val tasks: Boolean) : ViewGroup(ctx) {
    private val wide = minOf(resources.displayMetrics.widthPixels, dp(480f))
    private val high = dp(500f)
    private val keys = dp(44f)
    private val bar = TextView(ctx).apply {
        text = QUERY; textSize = 17f; setTextColor(N9.TEXT); typeface = N9.FONT; gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18f), 0, dp(18f), 0)
        background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density)
    }
    private val keyboard = View(ctx).apply { setBackgroundColor(0xFF1C1C1C.toInt()) }
    private val results = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    /** The open applications, where they stay in view at the results' far end. */
    private val pinned = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    private val screen = object : ViewGroup(ctx) {
        override fun onMeasure(w: Int, h: Int) {
            fun exactly(n: Int) = MeasureSpec.makeMeasureSpec(n, MeasureSpec.EXACTLY)
            val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
            bar.measure(exactly(wide - dp(28f)), exactly(dp(46f)))
            keyboard.measure(exactly(wide), exactly(keys))
            results.measure(exactly(wide), free); pinned.measure(exactly(wide), free)
            setMeasuredDimension(wide, high)
        }
        override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val up = SearchFinds.up(context, tasks); val atTop = Prefs.searchAtTop(context, tasks)
            keyboard.layout(0, high - keys, wide, high)
            val y = if (atTop) dp(10f) else high - keys - dp(56f)
            bar.layout(dp(14f), y, wide - dp(14f), y + dp(46f))
            var from = if (atTop) dp(62f) else dp(8f)
            var to = if (atTop) high - keys else y - dp(4f)
            val p = pinned.measuredHeight
            if (up) { pinned.layout(0, from, wide, from + p); from += p } else { pinned.layout(0, to - p, wide, to); to -= p }
            val top = if (up) to - results.measuredHeight else from
            results.layout(0, top, wide, top + results.measuredHeight)
            // what does not fit is cut off, as it scrolls out of sight on the phone
            results.clipBounds = Rect(0, from - top, wide, to - top)
        }
    }

    private class App(val pkg: String, val name: String)
    private val apps: List<App> = runCatching {
        ctx.getSystemService(LauncherApps::class.java).getActivityList(null, android.os.Process.myUserHandle()).map { App(it.applicationInfo.packageName, it.label.toString()) }
    }.getOrDefault(emptyList()).distinctBy { it.pkg }.sortedBy { it.name.lowercase() }
        .sortedBy { if (it.name.startsWith(QUERY, true)) 0 else if (it.name.contains(QUERY, true)) 1 else 2 }.take(16)
    /** The applications Glance searches in, once it has said. */
    private var inApps: List<App> = apps.take(8).reversed()
    private val icons = HashMap<String, Bitmap?>()
    private fun icon(pkg: String) = icons.getOrPut(pkg) { AppRepository.iconFor(context, pkg) }

    private val changed = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> fill() }

    init {
        contentDescription = "Preview: search"
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        screen.background = GradientDrawable().apply { setColor(0xFF0A0A0A.toInt()); cornerRadius = dp(20f).toFloat(); setStroke(dp(2f), 0xFF393839.toInt()) }
        screen.clipToOutline = true
        listOf(results, pinned, bar, keyboard).forEach(screen::addView)
        screen.pivotX = 0f; screen.pivotY = 0f; screen.scaleX = SCALE; screen.scaleY = SCALE
        addView(screen)
        fill()
        val app = ctx.applicationContext
        kotlin.concurrent.thread {
            val real = Glance.search(app, QUERY, kinds = listOf("SEARCH_IN")).results.filter { it.kind == "SEARCH_IN" }.map { App(it.pkg, it.title) }
            if (real.isNotEmpty()) post { inApps = real; fill() }
        }
    }

    private fun tiles(list: List<App>, columns: Int, size: Int) = list.chunked(columns).map { l ->
        FoundTilesView(context).apply { show(FoundLine(l.map { a -> FoundTile(a.name, a.name, { icon(a.pkg) }, {}, {}) }), columns, size) }
    }

    /** As the Applications view's grid has them. */
    private fun cells(list: List<App>): List<View> {
        val n = Prefs.gridColumns(context)
        return list.take(n).chunked(n).map { l -> LinearLayout(context).apply {
            weightSum = n.toFloat(); setPadding(dp(8f), 0, dp(8f), 0)
            l.forEach { a -> addView(IconCell(context).apply {
                size(dp(Prefs.iconSizeDp(context).toFloat()), AppTweaks.nameSizeSp(n, Prefs.appNameSize(context)), true, false)
                badge.visibility = View.GONE; icon.setImageBitmap(icon(a.pkg)); label.text = a.name
            }.root, LinearLayout.LayoutParams(0, -2, 1f)) }
        } }
    }

    private fun words(t: String, size: Float, color: Int) = TextView(context).apply {
        text = t; textSize = size; setTextColor(color); typeface = N9.FONT; maxLines = 1; ellipsize = TextUtils.TruncateAt.END
    }
    private fun heading(t: String) = words(t.uppercase(), 13f, N9.ACCENT).apply { setPadding(dp(18f), dp(18f), dp(18f), dp(4f)) }
    private fun row(title: String, sub: String, pkg: String?) = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
        addView(ImageView(context).apply { pkg?.let { icon(it) }?.let(::setImageBitmap) ?: setImageResource(android.R.drawable.ic_menu_search) },
            LinearLayout.LayoutParams(dp(40f), dp(40f)).apply { marginEnd = dp(14f) })
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(words(title, 16f, N9.TEXT)); if (sub.isNotEmpty()) addView(words(sub, 13.5f, N9.TEXT_SECONDARY))
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    private fun fill() {
        val chosen = SearchFinds.chosen(context, tasks)
        val order = SearchFinds.order(context, tasks).filter { it in chosen }
        val up = SearchFinds.up(context, tasks)
        val set = SearchFinds.iconSize(context, tasks); val size = set ?: FoundTilesView.DEFAULT
        val columns = FoundTilesView.columns(context, wide - dp(16f), size)
        val out = mutableListOf<View>()
        fun part(title: String, rows: List<View>) { if (up) { out += rows; out += heading(title) } else { out += heading(title); out += rows } }
        pinned.removeAllViews()
        for (id in order) when (id) {
            SearchFinds.APPS -> (if (set == null) cells(apps) else tiles(apps.take(2 * columns), columns, size)).let { if (out.isEmpty()) out += it else part("Applications", it) }
            SearchFinds.OPEN -> OpenMatches(context) {}.apply { show(apps.take(2).map { RunningApps.Entry(it.pkg, it.name, null) }) }.let { if (order.last() == id) pinned.addView(it) else out += it }
            "shortcuts" -> NAMES.zip(apps.reversed()).let { s ->
                part("Shortcuts", if (SearchFinds.small(context, tasks)) tiles(s.map { (n, a) -> App(a.pkg, n) }, columns, size) else s.take(2).map { (n, a) -> row(n, a.name, a.pkg) })
            }
            "inapps" -> part("Search in apps", tiles(inApps, columns, size))
            else -> SAMPLES[id]?.let { (title, sub) ->
                val pkg = when (id) { "settings" -> "com.android.settings"; "messages" -> android.provider.Telephony.Sms.getDefaultSmsPackage(context)
                    "notifications" -> apps.firstOrNull()?.pkg; "stores" -> "com.bompotis.etesian.store"; else -> null }
                part(SearchFinds.ALL.first { it.id == id }.title, listOf(row(title, sub, pkg)))
            }
        }
        results.removeAllViews()
        (if (up) out.reversed() else out).forEach { results.addView(it, LinearLayout.LayoutParams(-1, -2)) }
        screen.requestLayout()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); PreferenceManager.getDefaultSharedPreferences(context).registerOnSharedPreferenceChangeListener(changed) }
    override fun onDetachedFromWindow() { PreferenceManager.getDefaultSharedPreferences(context).unregisterOnSharedPreferenceChangeListener(changed); super.onDetachedFromWindow() }

    override fun onMeasure(w: Int, h: Int) {
        screen.measure(0, 0)
        setMeasuredDimension(MeasureSpec.getSize(w), (high * SCALE).toInt() + dp(8f))
    }
    override fun onLayout(c: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val x = ((r - l) - wide * SCALE).toInt() / 2
        screen.layout(x, 0, x + wide, high)
    }

    /** A picture: nothing in it is touched. */
    override fun onInterceptTouchEvent(e: MotionEvent) = true

    private companion object {
        const val SCALE = 0.5f
        const val QUERY = "m"
        val NAMES = listOf("Maria", "New message", "My music", "Map of home", "Mute", "Memo", "Meeting", "Mum")
        val SAMPLES = mapOf("contacts" to ("Maria" to "+30 210 000 0000"), "messages" to ("Maria" to "See you at the museum"),
            "notifications" to ("Music" to "My favourites is playing"), "settings" to ("Mobile network" to "Settings"), "files" to ("map.pdf" to "Download"),
            "news" to ("Museum opens its doors at night" to "City news"), "stores" to ("Memo" to "Notes, to install"), "web" to ("Search the web for \u201cm\u201d" to ""))
    }
}
