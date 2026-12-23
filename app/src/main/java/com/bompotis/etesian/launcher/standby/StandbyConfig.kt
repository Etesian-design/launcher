package com.bompotis.etesian.launcher.standby

import android.content.Context
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject

/**
 * The standby screen's settings (Etesian settings → Standby screen): what an AMOLED screen shows while the device is
 * locked. Lines built from [StandbyItems] and the user's own words, the colour, size and alignment, and whether the
 * clock, the battery glyph and the notification icons show. Kept as JSON in Settings.Secure "etesian_standby"; the
 * on/off switch is "etesian_standby_on", which the framework reads to hand the doze screen to [StandbyDream].
 */
data class StandbyConfig(
    val lines: List<Line> = emptyList(),
    val color: Int = WHITE,
    /** Line text size, sp. */
    val size: Int = 15,
    val align: Align = Align.CENTRE,
    val clock: Boolean = true,
    val battery: Boolean = false,
    val icons: Boolean = true,
    /** Minutes between updates of everything but the clock (which turns every minute); 0: only as the screen goes off. */
    val refresh: Int = 1,
    /** The doze screen's brightness in percent, or 0: by the room's light (owner 2026-12-08: the user's to set). */
    val brightness: Int = 0,
    /** New notifications' icons as they arrive (wakes the device for each), or only with the other items. */
    val liveIcons: Boolean = true,
    /** The clock's face: the N9's light digits, round dot-matrix pixels, the N9's digits in a ring of dots, or bigger. */
    val clockStyle: ClockStyle = ClockStyle.N9,
    /** Night hours (minutes of the day): only a red clock, or the screen fully off. */
    val night: Boolean = false,
    val nightFrom: Int = 23 * 60,
    val nightTo: Int = 7 * 60,
    val nightOff: Boolean = false,
    /** New messages and missed calls as a big dotted glyph with rings pulsing out (Symbian's Sleeping Screen). */
    val alerts: Boolean = true,
    /** Symbian's reminder: while some are unread, the rings pulse for a moment every minute. */
    val alertRemind: Boolean = true,
    /** Other apps whose notifications count as messages (besides the default SMS app). */
    val alertApps: List<String> = emptyList(),
    /** Pictures behind the clock (files made by [StandbyArt]), one each minute. */
    val pictures: List<String> = emptyList(),
    /** How many dots a photo becomes: 0 few (most black), 1 some, 2 many. */
    val pictureDots: Int = 0,
    /** Space between lines, % of the text size (150: as before). */
    val spacing: Int = 150,
) {
    enum class Align { LEFT, CENTRE, RIGHT }
    enum class ClockStyle(val label: String) { N9("N9"), DOTS("Dots"), RING("Ring"), BIG("Big") }

    /** Whether [minute] of the day falls in the night hours (which may run past midnight). */
    fun isNight(minute: Int) = night && nightFrom != nightTo &&
        (if (nightFrom < nightTo) minute in nightFrom until nightTo else minute >= nightFrom || minute < nightTo)

    /** What shows at night: the clock alone, in red. */
    fun nightLook() = copy(lines = listOf(Line(emptyList())), color = 0xFFE5484D.toInt(), battery = false, icons = false,
        alerts = false, pictures = emptyList(), clock = true)

    /** One piece of a line: an item (its id in [StandbyItems]) with the user's words before and after it, shown only
     *  with the item; or words on their own (older settings, still shown). */
    sealed class Part {
        data class Text(val text: String) : Part()
        data class Item(val id: String, val prefix: String = "", val suffix: String = "") : Part()
    }

    /** A line; when every item in it is empty, [empty] shows instead (the line hides when that is blank too). */
    data class Line(val parts: List<Part>, val empty: String = "")

    fun toJson(): String = JSONObject()
        .put("color", color).put("size", size).put("align", align.name)
        .put("clock", clock).put("battery", battery).put("icons", icons).put("refresh", refresh).put("brightness", brightness).put("liveIcons", liveIcons)
        .put("clockStyle", clockStyle.name).put("night", night).put("nightFrom", nightFrom).put("nightTo", nightTo)
        .put("nightOff", nightOff).put("alerts", alerts).put("alertRemind", alertRemind).put("alertApps", JSONArray(alertApps)).put("pictures", JSONArray(pictures))
        .put("pictureDots", pictureDots).put("spacing", spacing)
        .put("lines", JSONArray(lines.map { l ->
            JSONObject().put("empty", l.empty).put("parts", JSONArray(l.parts.map { p ->
                when (p) {
                    is Part.Text -> JSONObject().put("t", p.text)
                    is Part.Item -> JSONObject().put("i", p.id).apply {
                        if (p.prefix.isNotEmpty()) put("pre", p.prefix); if (p.suffix.isNotEmpty()) put("post", p.suffix) }
                }
            }))
        })).toString()

    companion object {
        const val KEY = "etesian_standby"
        const val KEY_ON = "etesian_standby_on"
        const val WHITE = 0xFFFFFFFF.toInt()
        /** The colours offered: white, N9 blue, green, amber, red (red is the kindest at night). */
        /** The update intervals offered, minutes (0: only as the screen goes off). */
        val REFRESH = intArrayOf(1, 5, 15, 30, 60, 0)
        /** The brightness choices: 0 by the room's light, then percent. */
        val BRIGHTNESS = listOf(0, 5, 10, 20, 35, 50)
        val COLOURS = intArrayOf(WHITE, 0xFF3D9BF0.toInt(), 0xFF33C46B.toInt(), 0xFFF2A33A.toInt(), 0xFFE5484D.toInt())

        fun fromJson(s: String?): StandbyConfig {
            if (s.isNullOrBlank()) return StandbyConfig()
            return runCatching {
                val o = JSONObject(s)
                val ls = o.optJSONArray("lines") ?: JSONArray()
                StandbyConfig(
                    lines = (0 until ls.length()).map { i ->
                        val l = ls.getJSONObject(i); val ps = l.optJSONArray("parts") ?: JSONArray()
                        Line((0 until ps.length()).map { j ->
                            val p = ps.getJSONObject(j)
                            if (p.has("i")) Part.Item(p.getString("i"), p.optString("pre"), p.optString("post")) else Part.Text(p.optString("t"))
                        }, l.optString("empty"))
                    },
                    color = o.optInt("color", WHITE), size = o.optInt("size", 15).coerceIn(10, 28),
                    align = runCatching { Align.valueOf(o.optString("align")) }.getOrDefault(Align.CENTRE),
                    clock = o.optBoolean("clock", true), battery = o.optBoolean("battery", false),
                    icons = o.optBoolean("icons", true),
                    refresh = o.optInt("refresh", 1).let { r -> if (r in REFRESH) r else 1 },
                    brightness = o.optInt("brightness", 0).let { b -> if (b in BRIGHTNESS) b else 0 },
                    liveIcons = o.optBoolean("liveIcons", true),
                    clockStyle = runCatching { ClockStyle.valueOf(o.optString("clockStyle")) }.getOrDefault(ClockStyle.N9),
                    night = o.optBoolean("night", false),
                    nightFrom = o.optInt("nightFrom", 23 * 60).coerceIn(0, 1439), nightTo = o.optInt("nightTo", 7 * 60).coerceIn(0, 1439),
                    nightOff = o.optBoolean("nightOff", false), alerts = o.optBoolean("alerts", true), alertRemind = o.optBoolean("alertRemind", true),
                    alertApps = o.optJSONArray("alertApps")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                    pictures = o.optJSONArray("pictures")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
                    pictureDots = o.optInt("pictureDots", 0).coerceIn(0, 2), spacing = o.optInt("spacing", 150).coerceIn(100, 250),
                )
            }.getOrDefault(StandbyConfig())
        }

        fun load(ctx: Context) = fromJson(Settings.Secure.getString(ctx.contentResolver, KEY))
        fun save(ctx: Context, c: StandbyConfig) { runCatching { Settings.Secure.putString(ctx.contentResolver, KEY, c.toJson()) } }

        /** On: the framework hands the doze screen to [StandbyDream] (etesian_standby_on, on unless the user turned it off;
         *  the framework reads the same key with the same default, so this switch and what the phone does always agree).
         *  2026-12-01: this also needed doze_always_on, off on a fresh install, so settings said off while the standby
         *  screen showed on the first lock. */
        fun isOn(ctx: Context) = Settings.Secure.getInt(ctx.contentResolver, KEY_ON, 1) == 1
        fun setOn(ctx: Context, on: Boolean) { runCatching { Settings.Secure.putInt(ctx.contentResolver, KEY_ON, if (on) 1 else 0) } }

        private fun i(s: String, pre: String = "", post: String = "") = Part.Item(s, pre, post)

        /** One tap fills the lines. */
        val PRESETS: List<Pair<String, StandbyConfig>> = listOf(
            "The N9" to StandbyConfig(lines = listOf(Line(listOf(i("date_compact")))), align = Align.CENTRE),
            "Weather" to StandbyConfig(lines = listOf(Line(listOf(i("date_compact"))), Line(listOf(i("weather"))))),
            "Billboard" to StandbyConfig(
                lines = listOf(
                    Line(listOf(i("date_full"))), Line(listOf(i("ip"))),
                    Line(listOf(i("battery", "Battery: ", "%"))), Line(listOf(i("battery_bar"))),
                    Line(listOf(i("song")), empty = "No media"),
                ),
                align = Align.RIGHT, battery = true, icons = false,
            ),
            "Everything" to StandbyConfig(
                lines = listOf(
                    Line(listOf(i("date_full"))), Line(listOf(i("weather"))), Line(listOf(i("song")), empty = "No media"),
                    Line(listOf(i("network", post = " · "), i("connection"))), Line(listOf(i("battery", post = "% "), i("battery_state"))),
                    Line(listOf(i("profile", "Profile: "))), Line(listOf(i("alarm", "Next alarm: "))),
                    Line(listOf(i("uptime", "Up "), i("load", " · load "))),
                    Line(listOf(i("ram", "Memory "), i("storage", " · storage "))),
                ),
                align = Align.CENTRE, battery = true, refresh = 5,
            ),
        )
    }
}
