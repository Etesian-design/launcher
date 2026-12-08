package com.bompotis.etesian.launcher

import android.app.Activity
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * The weather place: Settings → Events and notifications → Weather location, and a tap on the place of a Belle weather
 * widget. Laid out as Glance's weather page (owner 2026-12-04): the page title, a search field, a note, then the
 * phone's own location and the places found, each with its flag. The place is shared by every weather surface (the
 * widgets, the Events header, the lock screen) and by Glance built into the ROM.
 */
class WeatherPlaceActivity : Activity() {
    private lateinit var list: LinearLayout
    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    private var asked = 0
    private val search = Runnable { find() }
    private lateinit var field: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
        val d = resources.displayMetrics.density
        field = EditText(this).apply {
            hint = "Search for a town or city"; setSingleLine(true); textSize = 18f; typeface = N9.FONT
            setTextColor(N9.TEXT); setHintTextColor(N9.TEXT_SECONDARY)
            // Glance's field: a grey pill, its rim lit in the accent while typing.
            background = android.graphics.drawable.StateListDrawable().apply {
                addState(intArrayOf(android.R.attr.state_focused), FieldDrawable(0xFF262626.toInt(), N9.ACCENT, d))
                addState(intArrayOf(), FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), d))
            }
            setPadding(dp(18f), 0, dp(18f), 0); minHeight = dp(48f); height = dp(48f); gravity = Gravity.CENTER_VERTICAL
            contentDescription = "Search for a town or city"
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setOnEditorActionListener { _, _, _ -> main.removeCallbacks(search); find(); true }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) { main.removeCallbacks(search); main.postDelayed(search, 450) }
            })
        }
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(12f), dp(16f), dp(16f))
            addView(field, LinearLayout.LayoutParams(-1, -2))
            addView(N9.note(this@WeatherPlaceActivity, "Tap a place to show its weather; the phone's own location is first."))
            addView(list)
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.pageTitle(this@WeatherPlaceActivity, "Weather location"))
            addView(ScrollView(this@WeatherPlaceActivity).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        setContentView(root)
        SystemToolbar(this).set(back = true, items = emptyList()) { id -> if (id == "back") finish() }
        fill(null, null)
    }

    override fun onDestroy() { main.removeCallbacks(search); io.shutdownNow(); super.onDestroy() }

    private fun find() {
        val q = field.text.toString().trim()
        val n = ++asked
        if (q.length < 2) { fill(null, null); return }
        fill(null, "Finding…")
        io.execute {
            val found = runCatching { Weather.search(q) }
            main.post {
                if (n != asked || isDestroyed) return@post
                found.fold({ fill(it, if (it.isEmpty()) "Nothing found for “$q”" else null) }, { fill(null, "Can't search now. Check the connection.") })
            }
        }
    }

    private fun fill(places: List<Weather.Place>?, note: String?) {
        list.removeAllViews()
        val city = Prefs.weatherCity(this)
        row("Your location", "Where the phone is now: found once, not followed", city.isBlank()) { Weather.choose(this, null); finish() }
        if (places == null && city.isNotBlank()) row(city, "Chosen", true) { finish() }
        note?.let { list.addView(N9.note(this, it)) }
        places?.forEach { p -> row(listOf(p.name, p.flag).filter { it.isNotEmpty() }.joinToString(" "), p.detail, false) { Weather.choose(this, p); finish() } }
    }

    private fun row(title: String, sub: String, chosen: Boolean, tap: () -> Unit) {
        list.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(N9.ROW_MIN_DP)
            contentDescription = title; isSelected = chosen
            setOnClickListener { tap() }
            addView(N9.rowTitle(this@WeatherPlaceActivity, title).apply { if (chosen) setTextColor(N9.ACCENT) })
            if (sub.isNotBlank()) addView(N9.rowSummary(this@WeatherPlaceActivity, sub))
        })
    }
}
