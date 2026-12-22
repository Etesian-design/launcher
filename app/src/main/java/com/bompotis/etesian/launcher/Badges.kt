package com.bompotis.etesian.launcher

/**
 * Notification badges on application icons (Etesian settings → Applications → Notification badges, off until chosen):
 * a dot, or the number of the application's notifications, on its icon in the Applications view, in folders and on
 * the Home views; a folder shows its applications' together. From the notification listener the Events view already
 * has ([EventsStore]), and counted by its rules: an ongoing notification (music, a download, a foreground service) is
 * not an event, nor is a group's summary or one with nothing to read.
 */
object Badges {
    const val OFF = "off"
    const val DOT = "dot"
    const val NUMBER = "number"
    /** A number's highest; past it "99+", as the mail widget's count. */
    const val MAX = 99

    /** A notification as the listener has it: whose, and what rules it out. [blank]: neither a title nor a text. */
    class Note(val pkg: String, val ongoing: Boolean = false, val groupSummary: Boolean = false, val blank: Boolean = false)

    fun counts(note: Note) = !note.ongoing && !note.groupSummary && !note.blank

    /** Package → how many of its notifications count; a package with none is not in it. */
    fun counts(notes: List<Note>): Map<String, Int> = notes.filter(::counts).groupingBy { it.pkg }.eachCount()

    /** A folder's count: its applications' together, each application once however many of its activities are in it. */
    fun folder(counts: Map<String, Int>, pkgs: List<String>) = pkgs.distinct().sumOf { counts[it] ?: 0 }

    /** What the badge says: null for no badge, "" for a dot, else the number. */
    fun text(mode: String, count: Int): String? = when {
        count <= 0 -> null
        mode == DOT -> ""
        mode == NUMBER -> if (count > MAX) "$MAX+" else count.toString()
        else -> null
    }
}
