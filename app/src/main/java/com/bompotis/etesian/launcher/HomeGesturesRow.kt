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
 * Nothing. Laid out as the swipes' rows ([HomeSwipesRow]).
 */
class HomeGesturesRow(ctx: Context) : Preference(ctx) {

    init { isSelectable = false; isPersistent = false; isIconSpaceReserved = false; key = "home_gestures_page"; layoutResource = R.layout.pref_preview }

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
            contentDescription = "Taps and pinches on the home screen"
            addView(TextView(ctx).apply {
                text = "Double tap where a view is empty: Applications, Widgets, Task list. Pinch with two fingers in " +
                    "Applications and Widgets; the task list keeps its own pinch"
                textSize = N9.NOTE_SP; setTextColor(N9.TEXT_SECONDARY); typeface = N9.FONT
            }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = px(10f) })
            for (g in HomeGestures.Gesture.entries) {
                val t = HomeGestures.get(ctx, g)
                addView(LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = px(N9.ROW_MIN_DP)
                    contentDescription = "gesture:${g.id}"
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
                        HomeTargetPicker.show(ctx, g.title, "Gesture") { HomeGestures.set(ctx, g, it); notifyChanged() }
                    }
                }, LinearLayout.LayoutParams(-1, -2))
            }
        }
    }
}
