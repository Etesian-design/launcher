package com.bompotis.etesian.launcher

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri

/**
 * The Etesian weather place (Settings → Events and notifications → Weather location), for Glance built into the ROM:
 * one row, the picked place or, with none picked, the phone's last fix ("phone" = 1). Etesian-signed apps only.
 */
class WeatherPlaceProvider : ContentProvider() {
    override fun onCreate() = true

    override fun query(uri: Uri, projection: Array<out String>?, selection: String?, args: Array<out String>?, sort: String?): Cursor {
        val ctx = context!!
        val out = MatrixCursor(arrayOf("name", "detail", "lat", "lon", "phone"))
        Weather.place(ctx)?.let { (name, detail, at) -> out.addRow(arrayOf(name, detail, at.first, at.second, if (detail == null) 1 else 0)) }
        return out
    }

    override fun getType(uri: Uri) = "vnd.android.cursor.item/vnd.etesian.weather-place"
    override fun insert(uri: Uri, values: ContentValues?) = null
    override fun delete(uri: Uri, s: String?, a: Array<out String>?) = 0
    override fun update(uri: Uri, v: ContentValues?, s: String?, a: Array<out String>?) = 0

    companion object {
        val URI: Uri = Uri.parse("content://com.bompotis.etesian.launcher.weather/place")
    }
}
