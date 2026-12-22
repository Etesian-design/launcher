package com.bompotis.etesian.launcher

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder

/**
 * Etesian settings → Home screen and gestures → Taps and pinches on the home screen: a double tap on empty space, a
 * pinch in and a pinch out ([HomeGestures]). Each row opens the sheet of what it can do ([HomeTargetPicker]), or
 * Nothing. Laid out as the swipes' rows ([HomeSwipesRow]). The same rows show one finger's swipes on a Home view's
 * empty space ([paneSwipes], [HomePaneSwipes]).
 */
class HomeGesturesRow(ctx: Context, private val set: Set = taps(ctx)) : Preference(ctx) {

    /** One gesture's row: its name, what it does now, and how that is changed. */
    class Entry(val id: String, val title: String, val get: () -> HomeTarget?, val put: (HomeTarget?) -> Unit)
    class Set(val key: String, val label: String, val note: String, val entries: List<Entry>)

    companion object {
        fun taps(ctx: Context) = Set("home_gestures_page", "Taps and pinches on the home screen",
            "Double tap where a view is empty: Applications, Widgets, Home, Task list. Pinch with two fingers in " +
                "Applications, Widgets and Home; the task list keeps its own pinch",
            HomeGestures.Gesture.entries.map { g -> Entry("gesture:${g.id}", g.title, { HomeGestures.get(ctx, g) }, { HomeGestures.set(ctx, g, it) }) })

        fun paneSwipes(ctx: Context) = Set("home_pane_swipes_page", "Swipes on a Home view",
            "Swipe up or down with one finger where a Home view is empty. An icon there has its own two: hold the view, then tap the icon",
            HomePane.Dir.entries.map { d ->
                Entry("paneswipe:${d.id}", "${d.title} on empty space", { HomePaneSwipes.get(ctx, d) }, { HomePaneSwipes.set(ctx, d, it) })
            })
    }

    init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = set.key; layoutResource = R.layout.pref_preview }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val root = holder.itemView as ViewGroup
        root.removeAllViews()
        root.addView(build(), ViewGroup.LayoutParams(-1, -2))
    }

    private fun build(): LinearLayout {
        val ctx = context
        val d = ctx.resources.displayMetrics.density
        fun px(v: Float) = (v * d).toInt()
        return LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(16f), px(4f), px(16f), px(12f))
            contentDescription = set.label
            addView(TextView(ctx).apply {
                text = set.note
                textSize = N9.NOTE_SP; setTextColor(N9.TEXT_SECONDARY); typeface = N9.FONT
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10f) })
            for (g in set.entries) {
                val t = g.get()
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = px(N9.ROW_MIN_DP)
                    contentDescription = g.id
                    isClickable = true
                    addView(TextView(ctx).apply {
                        text = g.title; textSize = N9.TITLE_SP; setTextColor(N9.TEXT); typeface = N9.FONT_BOLD
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(ctx).apply {
                        text = HomeTargetPicker.title(ctx, t); textSize = N9.SUMMARY_SP; typeface = N9.FONT
                        gravity = Gravity.END
                        setTextColor(if (t == null) N9.TEXT_SECONDARY else N9.SELECTED)
                        setPadding(px(12f), 0, 0, 0)
                    })
                    setOnClickListener {
                        HomeTargetPicker.show(ctx, g.title, "Gesture") { g.put(it); notifyChanged() }
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }
}
