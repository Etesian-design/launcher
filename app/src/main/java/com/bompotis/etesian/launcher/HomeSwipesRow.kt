package com.bompotis.etesian.launcher

import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.preference.Preference
import androidx.preference.PreferenceViewHolder

/**
 * Etesian settings → Home screen and gestures → Swipes on the home screen (2026-11-27, owner): two and three finger
 * swipes inside the application list or the task list ([HomeSwipes]). Grouped buttons pick the view and the number of
 * fingers; each direction's row opens the selection sheet of actions and shortcuts, or Nothing.
 */
class HomeSwipesRow(ctx: Context) : Preference(ctx) {
    private var view = HomeSwipes.View.APPS
    private var fingers = 2

    init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = "home_swipes_page"; layoutResource = R.layout.pref_preview }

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
            contentDescription = "Swipes on the home screen"
            addView(TextView(ctx).apply {
                text = "Swipe with two or three fingers inside a view, not from an edge"
                textSize = N9.NOTE_SP; setTextColor(N9.TEXT_SECONDARY); typeface = N9.FONT
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10f) })
            addView(N9.segmented(ctx, HomeSwipes.View.entries.map { it.title }, view.ordinal) { i ->
                view = HomeSwipes.View.entries[i]; notifyChanged()
            }, LinearLayout.LayoutParams(-1, -2))
            addView(N9.segmented(ctx, HomeSwipes.FINGERS.map { "$it fingers" }, HomeSwipes.FINGERS.indexOf(fingers)) { i ->
                fingers = HomeSwipes.FINGERS[i]; notifyChanged()
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8f) })
            for (dir in HomeSwipes.Dir.entries) {
                val a = HomeSwipes.get(ctx, view, fingers, dir)
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = px(N9.ROW_MIN_DP)
                    contentDescription = "swipe:${HomeSwipes.key(view, fingers, dir)}"
                    isClickable = true
                    addView(TextView(ctx).apply {
                        text = dir.title; textSize = N9.TITLE_SP; setTextColor(N9.TEXT); typeface = N9.FONT_BOLD
                    }, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(TextView(ctx).apply {
                        text = a?.title ?: "Nothing"; textSize = N9.SUMMARY_SP; typeface = N9.FONT
                        setTextColor(if (a == null) N9.TEXT_SECONDARY else N9.SELECTED)
                    })
                    setOnClickListener {
                        val items = listOf(N9Sheet.Item("Nothing") { HomeSwipes.set(ctx, view, fingers, dir, null); notifyChanged() }) +
                            HomeSwipes.CHOICES.map { c -> N9Sheet.Item(c.title) { HomeSwipes.set(ctx, view, fingers, dir, c); notifyChanged() } }
                        N9Sheet.show(ctx, items, title = "${view.title}: $fingers fingers ${dir.title.lowercase()}", label = "Swipe")
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }
}
