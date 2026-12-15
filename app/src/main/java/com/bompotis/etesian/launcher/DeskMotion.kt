package com.bompotis.etesian.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.Display

/**
 * How windows move on a desktop (a monitor, or a PC's screen). The phone's motion (pages pushed in from the side,
 * windows sliding up) belongs to full-screen apps; on a desktop the windows are already where they stay.
 */
object DeskMotion {
    private fun displayOf(ctx: Context) = runCatching { ctx.display.displayId }.getOrDefault(Display.DEFAULT_DISPLAY)

    /** True when [ctx] (an activity or a display's context) is on a desktop. */
    fun isDesk(ctx: Context, displayId: Int = displayOf(ctx)) =
        displayId != Display.DEFAULT_DISPLAY || ctx.packageManager.hasSystemFeature(PackageManager.FEATURE_PC)

    /** A new window: a short fade in where it opens. */
    fun open(ctx: Context, displayId: Int = displayOf(ctx)): Bundle = Platform.deskOptions?.invoke(displayId, true) ?:
        ActivityOptions.makeCustomAnimation(ctx, R.anim.desk_window_in, 0).setLaunchDisplayId(displayId).toBundle()

    /** A window that is already open coming out of [from] (its Overview thumbnail, its dock icon, in display pixels). */
    fun from(ctx: Context, from: android.graphics.Rect, displayId: Int? = null): Bundle =
        Platform.deskFrom?.invoke(displayId, from) ?: still(ctx, displayId)

    /**
     * A window that is already open coming to the front, the Overview, the desktop: no motion at all. A window keeps
     * its display unless [displayId] is given (home on a monitor).
     */
    fun still(ctx: Context, displayId: Int? = null): Bundle = Platform.deskOptions?.invoke(displayId, false) ?:
        ActivityOptions.makeCustomAnimation(ctx, 0, 0).apply { displayId?.let { setLaunchDisplayId(it) } }.toBundle()
}
