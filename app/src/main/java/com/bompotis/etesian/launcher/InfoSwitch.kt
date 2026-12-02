package com.bompotis.etesian.launcher

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import androidx.preference.PreferenceViewHolder
import androidx.preference.SwitchPreferenceCompat

/**
 * A settings switch the N9 way (Settings → Flight mode, owner 2026-11-25): a bold title, the N9 [InfoButton], the
 * switch. The explanation is not on the page; the i button shows it under the title, and again hides it.
 */
open class InfoSwitch(ctx: Context) : SwitchPreferenceCompat(ctx) {
    private var open = false

    init {
        isSingleLineTitle = false; isIconSpaceReserved = false
        // every Etesian switch row looks the same (audit 2026-12-02): the N9 row and switch
        layoutResource = R.layout.pref_n9_switch_row
        widgetLayoutResource = R.layout.pref_n9_switch_widget
    }

    override fun onBindViewHolder(holder: PreferenceViewHolder) {
        super.onBindViewHolder(holder)
        val sum = holder.findViewById(android.R.id.summary) as? View ?: return
        val row = holder.itemView as ViewGroup
        val frame = holder.findViewById(android.R.id.widget_frame) as View
        val text = summary?.toString().orEmpty()
        sum.visibility = if (open && text.isNotEmpty()) View.VISIBLE else View.GONE
        var info = row.findViewWithTag<InfoButton>(TAG)
        if (text.isEmpty()) { info?.visibility = View.GONE; return }
        if (info == null) {
            info = InfoButton(context, "About $title").apply { tag = TAG }
            val d = context.resources.displayMetrics.density
            val px = (30 * d).toInt()
            // Beside the switch, whatever row layout holds it (the extras' or androidx's own).
            val parent = frame.parent as ViewGroup
            parent.addView(info, parent.indexOfChild(frame), LinearLayout.LayoutParams(px, px).apply {
                marginEnd = (12 * d).toInt(); gravity = android.view.Gravity.CENTER_VERTICAL })
        }
        info.visibility = View.VISIBLE
        info.contentDescription = "About $title"
        info.setOnClickListener { open = !open; notifyChanged() }
    }

    private companion object { const val TAG = "n9_info" }
}
