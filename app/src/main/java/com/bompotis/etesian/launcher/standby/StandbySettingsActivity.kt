package com.bompotis.etesian.launcher.standby

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Switch
import android.widget.TextView
import com.bompotis.etesian.launcher.FieldDrawable
import com.bompotis.etesian.launcher.N9
import com.bompotis.etesian.launcher.N9Sheet
import com.bompotis.etesian.launcher.R
import com.bompotis.etesian.launcher.SystemToolbar
import com.bompotis.etesian.launcher.dp

/**
 * Etesian settings → Standby screen. The live preview first (rule 20), then the lines: each a row of items (blue
 * squircles) and the user's own words; a tap opens the line's sheet (add an item, the words before and after each, what to show when empty,
 * move, remove). + on the toolbar adds a line, the menu holds the presets. Then the appearance: colour, size,
 * alignment, and whether the clock, the battery glyph and the notification icons show. Every change saves at once.
 */
class StandbySettingsActivity : Activity() {
    // Etesian settings is its own app in the ROM; its preferences are the launcher's (com.bompotis.etesian.launcher.RemotePrefs).
    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(com.bompotis.etesian.launcher.RemotePrefs.wrap(base))

    private companion object { const val PICK = 41 }
    private var config = StandbyConfig()
    private lateinit var content: LinearLayout
    private lateinit var preview: StandbyView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.bompotis.etesian.launcher.SharedFiles.moveToLauncher(this)
        config = StandbyConfig.load(this)
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
        content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), 0, dp(16f), dp(24f)) }
        val scroll = ScrollView(this).apply { addView(content) }
        preview = StandbyView(this).apply { scale = 0.55f; fx = 0.5f; fy = 0.3f }
        // The preview stays at the top while the settings scroll under it (2026-12-02: it scrolled away).
        val previewFrame = FrameLayout(this).apply {
            background = FieldDrawable(intArrayOf(0xFF000000.toInt()), 0xFF2E2E2E.toInt(), resources.displayMetrics.density, corner = dp(28f).toFloat(), shade = false)
            addView(preview, FrameLayout.LayoutParams(-1, -1))
            contentDescription = "Preview"
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.pageTitle(this@StandbySettingsActivity, "Standby screen"))
            addView(previewFrame, LinearLayout.LayoutParams(-1, dp(190f)).apply { setMargins(dp(16f), dp(12f), dp(16f), dp(4f)) })
            addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        root.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        setContentView(root)
        build()
        SystemToolbar(this).set(back = true, items = listOf(
            SystemToolbar.Item("add", R.drawable.tb_add, "Add a line"),
            SystemToolbar.Item("menu", R.drawable.tb_menu, "Menu"))) { id ->
            when (id) {
                "back" -> finish()
                "add" -> pickItem { p -> change(config.copy(lines = config.lines + StandbyConfig.Line(listOf(p)))) }
                "menu" -> N9Sheet.show(this, StandbyConfig.PRESETS.map { (name, c) ->
                    N9Sheet.Item("Preset: $name") { change(c) }
                } + N9Sheet.Item("Clear all lines") { change(config.copy(lines = emptyList())) })
            }
        }
    }

    override fun onResume() { super.onResume(); refreshPreview() }

    private fun change(c: StandbyConfig) { config = c; StandbyConfig.save(this, c); build() }

    private fun refreshPreview() {
        preview.config = config
        preview.values = StandbyItems.values(this)
        preview.icons = StandbyDream.icons(this)
        preview.picture = config.pictures.firstOrNull()?.let { StandbyArt.load(this, it) }
    }

    private fun build() {
        content.removeAllViews()
        content.addView(row("On while locked", "The clock and what you choose stay on the black screen, moving every minute") {
            Switch(this).apply {
                isChecked = StandbyConfig.isOn(this@StandbySettingsActivity)
                contentDescription = "On while locked"
                setOnCheckedChangeListener { _, on -> StandbyConfig.setOn(this@StandbySettingsActivity, on) }
            }
        })
        refreshPreview()

        header("Clock")
        content.addView(toggle("Clock", config.clock) { change(config.copy(clock = it)) })
        if (config.clock) content.addView(N9.segmented(this, StandbyConfig.ClockStyle.entries.map { it.label }, config.clockStyle.ordinal) {
            change(config.copy(clockStyle = StandbyConfig.ClockStyle.entries[it]))
        }.apply {
            contentDescription = "Clock style"
            for (k in 0 until childCount) getChildAt(k).contentDescription = "Clock ${(getChildAt(k) as TextView).text}"
        }, LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(4f); bottomMargin = dp(8f) })
        content.addView(toggle("Battery above the clock", config.battery) { change(config.copy(battery = it)) })
        content.addView(toggle("Notification icons", config.icons, "Each app's icon and count, under the time") { change(config.copy(icons = it)) })
        if (config.icons) content.addView(toggle("New notifications at once", config.liveIcons,
            "Otherwise they appear at the next update") { change(config.copy(liveIcons = it)) })

        header("Lines")
        if (config.lines.isEmpty()) content.addView(note("None: the N9's own, the date under the clock; + adds a line"))
        config.lines.forEachIndexed { i, l -> content.addView(lineRow(i, l)) }

        header("Appearance")
        content.addView(row("Colour", null) { null })
        content.addView(LinearLayout(this).apply {
            setPadding(0, dp(8f), 0, dp(8f))
            StandbyConfig.COLOURS.forEach { col ->
                addView(View(this@StandbySettingsActivity).apply {
                    background = Sq(col, if (col == config.color) N9.ACCENT else 0xFF444444.toInt(), dp(if (col == config.color) 3f else 1f))
                    contentDescription = "Colour ${"%06X".format(col and 0xFFFFFF)}"
                    isSelected = col == config.color
                    setOnClickListener { change(config.copy(color = col)) }
                }, LinearLayout.LayoutParams(dp(36f), dp(36f)).apply { marginEnd = dp(12f) })
            }
        })
        content.addView(row("Size", "${config.size}") { null })
        content.addView(SeekBar(this).apply {
            max = 18; progress = config.size - 10; contentDescription = "Size"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, v: Int, user: Boolean) {
                    if (!user) return
                    config = config.copy(size = v + 10); StandbyConfig.save(this@StandbySettingsActivity, config); refreshPreview()
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) { build() }
            })
        })
        content.addView(row("Line spacing", "${config.spacing}%") { null })
        content.addView(SeekBar(this).apply {
            max = 15; progress = (config.spacing - 100) / 10; contentDescription = "Line spacing"
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar, v: Int, user: Boolean) {
                    if (!user) return
                    config = config.copy(spacing = 100 + v * 10); StandbyConfig.save(this@StandbySettingsActivity, config); refreshPreview()
                }
                override fun onStartTrackingTouch(b: SeekBar) {}
                override fun onStopTrackingTouch(b: SeekBar) { build() }
            })
        })
        content.addView(row("Alignment", null) { null })
        // Alignment: the design system's segmented control (2026-11-23, user: the plain row of boxes matched nothing).
        content.addView(N9.segmented(this, StandbyConfig.Align.entries.map { a -> a.name.lowercase().replaceFirstChar { it.uppercase() } },
            config.align.ordinal) { change(config.copy(align = StandbyConfig.Align.entries[it])) }.apply {
            contentDescription = "Alignment"
            for (k in 0 until childCount) getChildAt(k).contentDescription = "Align ${(getChildAt(k) as TextView).text}"
        }, LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(4f); bottomMargin = dp(8f) })

        header("Messages and missed calls")
        content.addView(toggle("Show them big", config.alerts,
            "A new text message or missed call, in dots, with rings pulsing out for a few seconds") { change(config.copy(alerts = it)) })
        if (config.alerts) content.addView(toggle("Remind every minute", config.alertRemind,
            "While some are unread, the rings pulse for two seconds") { change(config.copy(alertRemind = it)) })
        if (config.alerts) content.addView(row("Also count as messages", config.alertApps.joinToString { appName(it) }.ifEmpty { "Only text messages" }) { null }.apply {
            contentDescription = "Also count as messages"
            setOnClickListener {
                val apps = packageManager.queryIntentActivities(android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER), 0).map { it.activityInfo.packageName }.distinct()
                    .sortedBy { appName(it).lowercase() }
                N9Sheet.choose(this@StandbySettingsActivity, "Also count as messages",
                    apps.map { (if (it in config.alertApps) "✓ " else "") + appName(it) }, -1) { k ->
                    val a = apps[k]
                    change(config.copy(alertApps = if (a in config.alertApps) config.alertApps - a else config.alertApps + a))
                }
            }
        })

        // Pictures (2026-12-02, after Symbian's Sleeping Screen and Lumia's Glance Background)
        header("Pictures")
        if (config.pictures.isEmpty()) content.addView(note("None: your photos become pictures of dots behind the clock; with more than one, they take turns each minute"))
        else content.addView(LinearLayout(this).apply {
            setPadding(0, dp(6f), 0, dp(6f))
            config.pictures.forEach { name ->
                addView(android.widget.ImageView(this@StandbySettingsActivity).apply {
                    setImageBitmap(StandbyArt.load(this@StandbySettingsActivity, name)); scaleType = android.widget.ImageView.ScaleType.CENTER_CROP
                    contentDescription = "Picture"; setOnClickListener {
                        N9Sheet.show(this@StandbySettingsActivity, listOf(N9Sheet.Item("Remove the picture") {
                            StandbyArt.delete(this@StandbySettingsActivity, name); change(config.copy(pictures = config.pictures - name))
                        }))
                    }
                }, LinearLayout.LayoutParams(dp(56f), dp(100f)).apply { marginEnd = dp(8f) })
            }
        })
        content.addView(row("Dots in a photo", "Fewer dots keep more of the screen black") { null })
        content.addView(N9.segmented(this, listOf("Few", "Some", "Many"), config.pictureDots) { change(config.copy(pictureDots = it)) }
            .apply { contentDescription = "Dots in a photo" }, LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(4f); bottomMargin = dp(8f) })
        if (config.pictures.size < 4) {
            content.addView(row("Add a photo, in dots", null) { null }.apply { contentDescription = "Add a photo, in dots"; setOnClickListener { pickPhoto(StandbyArt.PictureStyle.DOTS) } })
            content.addView(row("Add a photo, in the standby colour", null) { null }.apply { contentDescription = "Add a photo, in the standby colour"; setOnClickListener { pickPhoto(StandbyArt.PictureStyle.TINT) } })
            content.addView(row("Add a pattern", StandbyArt.PATTERNS.joinToString { it.second.lowercase() }.replaceFirstChar { it.uppercase() }) { null }.apply {
                contentDescription = "Add a pattern"
                setOnClickListener {
                    N9Sheet.choose(this@StandbySettingsActivity, "Add a pattern", StandbyArt.PATTERNS.map { it.second }, -1) { k ->
                        change(config.copy(pictures = config.pictures + StandbyArt.pattern(this@StandbySettingsActivity, StandbyArt.PATTERNS[k].first, config.color)))
                    }
                }
            })
        }

        // Night (2026-12-02): the Sleeping Screen's red night clock, or nothing at all
        header("Night")
        content.addView(toggle("Night hours", config.night) { change(config.copy(night = it)) })
        if (config.night) {
            content.addView(row("From", hm(config.nightFrom)) { null }.apply { contentDescription = "Night from"; setOnClickListener { time(config.nightFrom) { change(config.copy(nightFrom = it)) } } })
            content.addView(row("To", hm(config.nightTo)) { null }.apply { contentDescription = "Night to"; setOnClickListener { time(config.nightTo) { change(config.copy(nightTo = it)) } } })
            content.addView(N9.segmented(this, listOf("Red clock", "Screen off"), if (config.nightOff) 1 else 0) {
                change(config.copy(nightOff = it == 1))
            }.apply { contentDescription = "At night" }, LinearLayout.LayoutParams(-1, dp(32f)).apply { topMargin = dp(8f); bottomMargin = dp(8f) })
        }

        // Battery (2026-11-23): the clock turns every minute; everything else waits for the user's interval, so the
        // device sleeps in between.
        header("Brightness")
        content.addView(row("Screen brightness", brightnessLabel(config.brightness)) { null }.apply {
            contentDescription = "Screen brightness"
            setOnClickListener {
                N9Sheet.choose(this@StandbySettingsActivity, "Screen brightness", StandbyConfig.BRIGHTNESS.map { brightnessLabel(it) },
                    StandbyConfig.BRIGHTNESS.indexOf(config.brightness)) { change(config.copy(brightness = StandbyConfig.BRIGHTNESS[it])) }
            }
        })
        content.addView(note("Dimmer lasts longer on battery. By the room's light: dim in the dark, brighter in daylight"))

        header("Updates")
        content.addView(row("Update the other items", refreshLabel(config.refresh)) { null }.apply {
            contentDescription = "Update the other items"
            setOnClickListener {
                N9Sheet.choose(this@StandbySettingsActivity, "Update the other items", StandbyConfig.REFRESH.map { refreshLabel(it) },
                    StandbyConfig.REFRESH.indexOf(config.refresh)) { change(config.copy(refresh = StandbyConfig.REFRESH[it])) }
            }
        })
        content.addView(note("The clock changes every minute; everything else (weather, battery, songs, network…) keeps its last value until then"))
    }

    private fun brightnessLabel(b: Int) = if (b == 0) "By the room's light" else "$b%"

    private fun appName(pkg: String) = runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)

    private fun hm(m: Int) = android.text.format.DateFormat.getTimeFormat(this).format(java.util.Date(0).let {
        java.util.Calendar.getInstance().apply { set(java.util.Calendar.HOUR_OF_DAY, m / 60); set(java.util.Calendar.MINUTE, m % 60) }.time })

    private fun time(m: Int, done: (Int) -> Unit) = android.app.TimePickerDialog(this, { _, h, mm -> done(h * 60 + mm) }, m / 60, m % 60,
        android.text.format.DateFormat.is24HourFormat(this)).show()

    private var pickStyle = StandbyArt.PictureStyle.DOTS
    private fun pickPhoto(style: StandbyArt.PictureStyle) {
        pickStyle = style
        startActivityForResult(android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT)
            .addCategory(android.content.Intent.CATEGORY_OPENABLE).setType("image/*"), PICK)
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: android.content.Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data ?: return
        if (requestCode != PICK || resultCode != RESULT_OK) return
        val style = pickStyle; val color = config.color; val amount = config.pictureDots
        Thread {
            val name = StandbyArt.fromPhoto(this, uri, style, color, amount)
            runOnUiThread { if (name != null) change(config.copy(pictures = config.pictures + name)) }
        }.start()
    }

    private fun refreshLabel(min: Int) = when (min) { 0 -> "Only when the screen goes off"; 1 -> "Every minute"; 60 -> "Every hour"; else -> "Every $min minutes" }

    private fun lineRow(i: Int, l: StandbyConfig.Line): View {
        val chips = Flow(this)
        l.parts.forEach { p ->
            chips.addView(TextView(this).apply {
                typeface = N9.FONT; textSize = 15f; setTextColor(N9.TEXT)
                when (p) {
                    is StandbyConfig.Part.Text -> text = p.text.replace(" ", " ")
                    // An item: a blue chip with squircle ends (as N9 buttons; a squircle stretched wide is no squircle), its
                    // words before and after it in quotes.
                    is StandbyConfig.Part.Item -> {
                        text = listOfNotNull(p.prefix.takeIf { it.isNotEmpty() }?.let { "“$it”" }, StandbyItems.label(p.id),
                            p.suffix.takeIf { it.isNotEmpty() }?.let { "“$it”" }).joinToString(" ")
                        background = FieldDrawable(intArrayOf(0xFF1F5A9E.toInt()), 0, resources.displayMetrics.density, shade = false)
                        setPadding(dp(14f), dp(6f), dp(14f), dp(6f))
                    }
                }
            })
        }
        if (l.empty.isNotBlank()) chips.addView(TextView(this).apply {
            text = "empty: “${l.empty}”"; textSize = 13f; setTextColor(N9.TEXT_SECONDARY); setPadding(dp(6f), dp(5f), 0, dp(5f))
        })
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(56f); setPadding(0, dp(6f), 0, dp(6f))
            contentDescription = "Line ${i + 1}"
            addView(chips, LinearLayout.LayoutParams(0, -2, 1f))
            addView(TextView(this@StandbySettingsActivity).apply { text = "›"; textSize = 22f; setTextColor(N9.TEXT_SECONDARY) })
            setOnClickListener { lineSheet(i) }
            setOnLongClickListener { lineSheet(i); true }
        }
    }

    private fun lineSheet(i: Int) {
        val l = config.lines[i]
        fun set(n: StandbyConfig.Line?) = change(config.copy(lines = config.lines.toMutableList().apply { if (n == null) removeAt(i) else this[i] = n }))
        val items = mutableListOf(N9Sheet.Item("Add an item") { pickItem { set(l.copy(parts = l.parts + it)) } })
        // Words go before or after an item and show only with it (2026-11-23, in place of loose words).
        l.parts.forEachIndexed { k, p ->
            if (p !is StandbyConfig.Part.Item) return@forEachIndexed
            val around = listOf(p.prefix, p.suffix).filter { it.isNotEmpty() }.joinToString(" … ") { "“$it”" }
            items += N9Sheet.Item("Words around ${StandbyItems.label(p.id)}", around.ifEmpty { "None" }) {
                words(StandbyItems.label(p.id), p.prefix, p.suffix) { pre, post ->
                    set(l.copy(parts = l.parts.toMutableList().apply { this[k] = p.copy(prefix = pre, suffix = post) }))
                }
            }
        }
        items += listOf(
            N9Sheet.Item("When empty", l.empty.ifBlank { "Hide the line" }) { ask("When its items are empty, show", l.empty) { set(l.copy(empty = it)) } },
        )
        if (l.parts.size > 1) items += N9Sheet.Item("Remove the last piece") { set(l.copy(parts = l.parts.dropLast(1))) }
        if (i > 0) items += N9Sheet.Item("Move up") { change(config.copy(lines = config.lines.toMutableList().apply { add(i - 1, removeAt(i)) })) }
        if (i < config.lines.size - 1) items += N9Sheet.Item("Move down") { change(config.copy(lines = config.lines.toMutableList().apply { add(i + 1, removeAt(i)) })) }
        items += N9Sheet.Item("Remove the line") { set(null) }
        N9Sheet.show(this, items, "Line ${i + 1}")
    }

    private fun pickItem(done: (StandbyConfig.Part) -> Unit) =
        N9Sheet.choose(this, "Add an item", StandbyItems.ALL.map { it.label }, -1) { done(StandbyConfig.Part.Item(StandbyItems.ALL[it].id)) }

    /** The words before and after an item. Spaces count: "Battery: " then the level. */
    private fun words(item: String, pre: String, post: String, done: (String, String) -> Unit) {
        fun field(hint: String, v: String) = EditText(this).apply { this.hint = hint; setText(v); isSingleLine = true; contentDescription = hint }
        val before = field("Before", pre); val after = field("After", post)
        AlertDialog.Builder(this).setTitle(item).setView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(20f), dp(8f), dp(20f), 0); addView(before); addView(after)
        }).setPositiveButton("Done") { _, _ -> done(before.text.toString(), after.text.toString()) }.setNegativeButton("Cancel", null).show()
    }

    private fun ask(title: String, value: String, done: (String) -> Unit) {
        val f = EditText(this).apply { setText(value); setSelection(value.length); isSingleLine = true }
        AlertDialog.Builder(this).setTitle(title).setView(FrameLayout(this).apply { setPadding(dp(20f), dp(8f), dp(20f), 0); addView(f) })
            .setPositiveButton("Done") { _, _ -> done(f.text.toString()) }.setNegativeButton("Cancel", null).show()
    }

    private fun header(t: String) = content.addView(N9.header(this, t))

    private fun note(t: String) = N9.note(this, t)

    private fun row(title: String, summary: String?, end: () -> View?) = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(N9.ROW_MIN_DP)
        addView(LinearLayout(this@StandbySettingsActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.rowTitle(this@StandbySettingsActivity, title))
            if (summary != null) addView(N9.rowSummary(this@StandbySettingsActivity, summary))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        end()?.let { addView(it) }
    }

    private fun toggle(title: String, on: Boolean, summary: String? = null, set: (Boolean) -> Unit) = row(title, summary) {
        Switch(this).apply { isChecked = on; contentDescription = title; setOnCheckedChangeListener { _, v -> set(v) } }
    }

    /** A squircle (n = 2.8) fill with an optional rim. */
    private class Sq(private val color: Int, private val rim: Int, private val rimW: Int) : Drawable() {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        override fun draw(c: Canvas) {
            val b = bounds; val path = Path(); val n = 2.8
            for (k in 0..120) {
                val t = Math.toRadians(k * 3.0); val cs = Math.cos(t); val sn = Math.sin(t)
                val x = (b.exactCenterX() + b.width() / 2 * Math.signum(cs) * Math.pow(Math.abs(cs), 2 / n)).toFloat()
                val y = (b.exactCenterY() + b.height() / 2 * Math.signum(sn) * Math.pow(Math.abs(sn), 2 / n)).toFloat()
                if (k == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            path.close()
            if (rimW > 0) { p.style = Paint.Style.FILL; p.color = rim; c.drawPath(path, p)
                c.save(); val s = 1f - 2f * rimW / b.width(); c.scale(s, 1f - 2f * rimW / b.height(), b.exactCenterX(), b.exactCenterY()) }
            p.color = color; c.drawPath(path, p)
            if (rimW > 0) c.restore()
        }
        override fun setAlpha(a: Int) { p.alpha = a }
        override fun setColorFilter(cf: ColorFilter?) { p.colorFilter = cf }
        @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
    }

    /** Lays its children left to right, wrapping. */
    private class Flow(ctx: android.content.Context) : android.view.ViewGroup(ctx) {
        private val gap = ctx.dp(6f)
        override fun onMeasure(ws: Int, hs: Int) {
            val w = MeasureSpec.getSize(ws); var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i); c.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.AT_MOST), MeasureSpec.UNSPECIFIED)
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + gap; rowH = 0 }
                x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
            }
            setMeasuredDimension(w, y + rowH)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val w = r - l; var x = 0; var y = 0; var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (x > 0 && x + c.measuredWidth > w) { x = 0; y += rowH + gap; rowH = 0 }
                c.layout(x, y + 0, x + c.measuredWidth, y + c.measuredHeight)
                x += c.measuredWidth + gap; rowH = maxOf(rowH, c.measuredHeight)
            }
        }
    }
}
