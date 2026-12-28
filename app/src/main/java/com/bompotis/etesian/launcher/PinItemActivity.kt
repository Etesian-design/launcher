package com.bompotis.etesian.launcher

import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.pm.LauncherApps
import android.os.Bundle
import android.widget.Toast

/**
 * An application asks to put a shortcut or a widget of its own on the home screen (its "Add to home screen"): the user
 * says which Home view, or no. Android asks the default home app only.
 */
class PinItemActivity : Activity() {
    private companion object { const val REQ_BIND = 1; const val REQ_SETUP = 2 }

    private var request: LauncherApps.PinItemRequest? = null
    private var view = 0
    private var widget = -1

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val r = runCatching { getSystemService(LauncherApps::class.java).getPinItemRequest(intent) }.getOrNull()?.takeIf { it.isValid }
        request = r
        val what = when (r?.requestType) {
            LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT -> r.shortcutInfo?.let(HomeShortcuts::name)
            LauncherApps.PinItemRequest.REQUEST_TYPE_APPWIDGET -> r.getAppWidgetProviderInfo(this)?.loadLabel(packageManager)
            else -> null
        }
        if (r == null || what == null) { finish(); return }
        val views = HomeAdd.views(this)
        val rows = if (views.isEmpty()) listOf(N9Sheet.Item("Add it on a new Home view", "Before the other views of the home screen") {
            val deck = Prefs.gestureDeck(this)
            val v = deck.next(GestureDeck.Type.HOME)
            if (Prefs.setGestureDeck(this, deck.withCards(listOf(GestureDeck.Card(GestureDeck.Type.HOME, v)) + deck.cards))) add(v)
        }) else views.map { v -> N9Sheet.Item(if (views.size == 1) "Add to Home view" else "Add to Home ${v + 1}") { add(v) } }
        var taken = false
        val sheet = N9Sheet.show(this, rows.map { i -> N9Sheet.Item(i.title, i.subtitle) { taken = true; i.onClick() } } + N9Sheet.Item("Cancel") {}, title = what, label = "Add to the home screen")
        sheet.setOnDismissListener { window.decorView.post { if (!taken) finish() } }
    }

    private fun add(v: Int) {
        view = v
        val r = request ?: return finish()
        if (r.requestType == LauncherApps.PinItemRequest.REQUEST_TYPE_SHORTCUT) {
            val i = r.shortcutInfo ?: return finish()
            val done = r.isValid && HomeAdd.on(this, v) { p, b -> p.addShortcut(i.`package`, i.id, HomeShortcuts.name(i), b) }
            if (done) runCatching { r.accept() }
            return end(done)
        }
        val info = r.getAppWidgetProviderInfo(this) ?: return finish()
        widget = WidgetHosting.host(this).allocateAppWidgetId()
        if (AppWidgetManager.getInstance(this).bindAppWidgetIdIfAllowed(widget, info.provider)) setUp()
        else @Suppress("DEPRECATION") startActivityForResult(Intent(AppWidgetManager.ACTION_APPWIDGET_BIND)
            .putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widget).putExtra(AppWidgetManager.EXTRA_APPWIDGET_PROVIDER, info.provider), REQ_BIND)
    }

    private fun setUp() {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(widget) ?: return drop()
        if (info.configure == null) return place()
        runCatching { WidgetHosting.host(this).startAppWidgetConfigureActivityForResult(this, widget, 0, REQ_SETUP, null) }.onFailure { place() }
    }

    private fun place() {
        val info = AppWidgetManager.getInstance(this).getAppWidgetInfo(widget) ?: return drop()
        val cell = resources.displayMetrics.widthPixels / Prefs.gridColumns(this)
        val done = HomeAdd.on(this, view) { p, b ->
            p.addWidget(widget, WidgetHosting.defaultCols(info, cell, b.grid.cols), WidgetHosting.defaultRows(info, cell, b.grid.rows), b)
        }
        if (!done) return drop().also { full() }
        runCatching { request?.accept(Bundle().apply { putInt(AppWidgetManager.EXTRA_APPWIDGET_ID, widget) }) }
        end(true)
    }

    private fun drop() { WidgetHosting.host(this).deleteAppWidgetId(widget); finish() }
    private fun full() = Toast.makeText(this, "No room on that view", Toast.LENGTH_SHORT).show()
    private fun end(done: Boolean) {
        if (done) Toast.makeText(this, "Added to Home view", Toast.LENGTH_SHORT).show() else full()
        finish()
    }

    @Deprecated("Widget bind and setup results")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) drop() else if (requestCode == REQ_BIND) setUp() else place()
    }
}
