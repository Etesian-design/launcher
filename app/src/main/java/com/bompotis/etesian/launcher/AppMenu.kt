package com.bompotis.etesian.launcher

/**
 * The menu a hold on an application icon opens (Etesian settings → Applications → Shortcuts on long press, off until
 * turned on): the application's own shortcuts, then Edit, App info and Edit home screen. Without the option a hold
 * starts edit mode, as it always did; with it a hold on empty space still does, and so does Edit home screen here.
 */
object AppMenu {
    /** The most shortcuts shown: the sheet stays a menu, not a list to scroll. */
    const val MAX_SHORTCUTS = 5

    /** A shortcut as Android gives it. [manifest]: declared by the application, not made while it runs. */
    class Found(val id: String, val label: String, val manifest: Boolean, val rank: Int, val enabled: Boolean = true)

    sealed class Row {
        data class Shortcut(val id: String, val label: String) : Row()
        /** The application's page: its name and icon. */
        object Edit : Row()
        object Info : Row()
        /** On to a Home view ([HomeAdd]), where there is one and it is not there already. */
        object AddHome : Row()
        /** Edit mode, as the hold was before. */
        object EditHome : Row()
    }

    /**
     * The menu's rows. [shortcuts]: null when Android does not let the launcher read them (it is not the default home
     * app); the menu is then the same without them. The application's own first, in its order, then those it made;
     * disabled and unnamed ones are left out. [own]: an application of this user, whose name and icon can be changed.
     * [editHome]: not among a search's results, which are no place to move things about.
     */
    fun rows(shortcuts: List<Found>?, own: Boolean, home: Boolean = false, editHome: Boolean = true): List<Row> =
        shortcuts.orEmpty().filter { it.enabled && it.label.isNotBlank() }
            .sortedWith(compareBy<Found> { !it.manifest }.thenBy { it.rank })
            .take(MAX_SHORTCUTS).map { Row.Shortcut(it.id, it.label) } +
            listOfNotNull(Row.Edit.takeIf { own }, Row.AddHome.takeIf { home }, Row.Info, Row.EditHome.takeIf { editHome })

    fun title(r: Row) = when (r) {
        is Row.Shortcut -> r.label
        Row.Edit -> "Edit"
        Row.Info -> "App info"
        Row.AddHome -> "Add to Home view"
        Row.EditHome -> "Edit home screen"
    }

    fun subtitle(r: Row) = when (r) {
        Row.Edit -> "Its name and icon"
        Row.EditHome -> "Move, remove, folders"
        else -> null
    }
}
