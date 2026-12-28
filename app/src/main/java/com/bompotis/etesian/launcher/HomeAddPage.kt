package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.appwidget.AppWidgetProviderInfo
import android.content.Context
import android.content.pm.LauncherActivityInfo
import android.content.pm.ShortcutInfo
import android.graphics.Bitmap
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * Add, on a Home view (2026-12-28, owner): applications to tick, on the view or together in a new folder; the
 * applications' own shortcuts; widgets with their previews. One search field looks through whichever is showing.
 */
internal class HomeAddPage(context: Context, private val owner: Owner) : PickPage(context, "Add to this view", "Search") {
    interface Owner {
        fun apps(list: List<String>)
        fun folder(list: List<String>)
        fun shortcut(info: ShortcutInfo)
        /** A shortcut its application asks about first. */
        fun setup(info: LauncherActivityInfo)
        fun widget(info: AppWidgetProviderInfo)
    }

    private val grid = AppTicks(context) { countUp() }
    private val add = N9.editButton(context, "Add") { if (grid.ticked.isNotEmpty()) { dismiss(); owner.apps(grid.ticked.toList()) } }
    private val folder = N9.editButton(context, "New folder") { dismiss(); owner.folder(grid.ticked.toList()) }
    private val widgets by lazy { WidgetPickerView(context, page = false) { dismiss(); owner.widget(it) } }
    private val shortcuts by lazy { ShortcutList() }
    private var tab = last

    init {
        grid.offer(AppRepository.apps)
        show(tab)
    }

    private fun countUp() {
        val n = grid.ticked.size
        add.text = if (n == 0) "Add" else "Add $n"
        add.alpha = if (n == 0) 0.4f else 1f
        folder.text = if (n == 0) "New folder" else "In a folder"
    }

    private fun show(i: Int) {
        tab = i; last = i
        head.removeAllViews()
        head.addView(N9.segmented(context, listOf("Applications", "Shortcuts", "Widgets"), i) { if (it != tab) show(it) },
            LinearLayout.LayoutParams(-1, context.dp(36f)))
        content.removeAllViews()
        when (i) {
            0 -> { content.addView(grid); buttons(folder, add); countUp() }
            1 -> { content.addView(if (HomeShortcuts.allowed(context)) shortcuts else
                note("Android gives applications' shortcuts to the default home app only. Make Etesian the home app to add them here.")); buttons() }
            else -> { content.addView(widgets); buttons() }
        }
        searched(typed)
    }

    override fun searched(q: String) = when (tab) {
        0 -> grid.find(q)
        1 -> if (HomeShortcuts.allowed(context)) shortcuts.find(q) else Unit
        else -> widgets.find(q)
    }

    /** The applications with shortcuts, each with its own under it. */
    @SuppressLint("NotifyDataSetChanged")
    private inner class ShortcutList : RecyclerView(context) {
        private inner class Row(val pkg: String, val name: String, val info: ShortcutInfo? = null, val setup: LauncherActivityInfo? = null) {
            val head get() = info == null && setup == null
        }
        private var all: List<Row> = emptyList()
        private var shown: List<Row> = emptyList()
        private val icons = HashMap<Row, Bitmap?>()
        private val px = dp(40f)

        init {
            val labels = AppRepository.apps.associate { it.component.packageName to it.label }
            val own = HomeShortcuts.offered(context).map { Row(it.`package`, HomeShortcuts.name(it), info = it) }
            val asked = HomeShortcuts.setups(context).map { Row(it.componentName.packageName, it.label.toString(), setup = it) }
            all = (own + asked).filter { it.pkg in labels }.groupBy { it.pkg }.entries.sortedBy { labels.getValue(it.key).lowercase() }
                .flatMap { (pkg, rows) -> listOf(Row(pkg, labels.getValue(pkg))) + rows }
            layoutManager = LinearLayoutManager(context)
            clipToPadding = false
            setPadding(0, 0, 0, dp(24f))
            adapter = object : Adapter<ViewHolder>() {
                override fun getItemCount() = shown.size
                override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder = object : ViewHolder(RowView()) {}
                override fun onBindViewHolder(holder: ViewHolder, position: Int) = (holder.itemView as RowView).bind(shown[position])
            }
        }

        fun find(q: String) {
            fun hit(r: Row) = r.name.contains(q, ignoreCase = true)
            val whole = if (q.isEmpty()) null else all.filter { it.head && hit(it) }.map { it.pkg }.toSet()
            val some = whole?.let { w -> all.filter { !it.head && (it.pkg in w || hit(it)) }.map { it.pkg }.toSet() }
            shown = if (whole == null) all else all.filter { if (it.head) it.pkg in some!! else it.pkg in whole || hit(it) }
            adapter?.notifyDataSetChanged()
        }

        private inner class RowView : LinearLayout(context) {
            private val icon = ImageView(context)
            private val name = TextView(context).apply { setTextColor(N9.TEXT); typeface = N9.FONT; maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END }
            private val more = TextView(context).apply { text = "Asks first"; setTextColor(N9.TEXT_SECONDARY); textSize = 13f; typeface = N9.FONT }
            init {
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LayoutParams(-1, -2)
                addView(icon); addView(name, LayoutParams(0, -2, 1f)); addView(more)
            }
            fun bind(r: Row) {
                val s = if (r.head) dp(28f) else px
                setPadding(dp(if (r.head) 16f else 28f), dp(if (r.head) 14f else 7f), dp(16f), dp(7f))
                icon.layoutParams = LayoutParams(s, s).apply { marginEnd = dp(14f) }
                icon.setImageBitmap(icons.getOrPut(r) {
                    if (r.info != null) HomeShortcuts.icon(context, r.info, r.pkg, px) else AppRepository.iconFor(context, r.pkg)
                })
                name.text = r.name; name.textSize = if (r.head) 15f else 17f
                name.setTextColor(if (r.head) N9.TEXT_SECONDARY else N9.TEXT)
                more.visibility = if (r.setup != null) View.VISIBLE else View.GONE
                contentDescription = r.name
                if (r.head) { setOnClickListener(null); isClickable = false }
                else setOnClickListener { dismiss(); if (r.info != null) owner.shortcut(r.info) else owner.setup(r.setup!!) }
            }
        }
    }

    private companion object { var last = 0 }
}
