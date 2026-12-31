package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.Context
import android.content.Intent
import android.graphics.Matrix
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The open applications a search finds, side by side as small pictures under the other results: always in view, however
 * many of those there are. A tap goes to the application; a hold opens its menu ([openAppMenu]).
 */
@SuppressLint("ViewConstructor")
class OpenMatches(ctx: Context, private val opened: () -> Unit) : LinearLayout(ctx) {
    private val cells = LinearLayout(ctx).apply { setPadding(dp(10f), 0, dp(10f), 0) }
    private var shown: List<RunningApps.Entry> = emptyList()

    init {
        orientation = VERTICAL
        isClickable = true
        addView(TextView(ctx).apply {
            text = "OPEN APPLICATIONS"
            setTextColor(N9.ACCENT); textSize = 13f; typeface = N9.FONT
            setPadding(dp(18f), dp(8f), dp(18f), dp(6f))
        })
        addView(HorizontalScrollView(ctx).apply { isHorizontalScrollBarEnabled = false; addView(cells) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        setPadding(0, 0, 0, dp(6f))
        visibility = GONE
    }

    fun show(entries: List<RunningApps.Entry>) {
        visibility = if (entries.isEmpty()) GONE else VISIBLE
        if (entries == shown && cells.childCount == entries.size) return
        shown = entries
        cells.removeAllViews()
        entries.forEach { cells.addView(cell(it)) }
    }

    private fun cell(e: RunningApps.Entry): View {
        val card = FrameLayout(context).apply {
            background = GradientDrawable().apply { cornerRadius = dp(4f).toFloat(); setColor(N9.TILE) }
            outlineProvider = ViewOutlineProvider.BACKGROUND
            clipToOutline = true
            val picture = e.thumb
            if (picture != null) addView(TopCropImageView(context).apply { setImageBitmap(picture) }, FrameLayout.LayoutParams(-1, -1))
            else addView(ImageView(context).apply { setImageBitmap(AppRepository.iconFor(context, e.pkg, e.component)) },
                FrameLayout.LayoutParams(dp(40f), dp(40f), Gravity.CENTER))
        }
        return LinearLayout(context).apply {
            orientation = VERTICAL
            setPadding(dp(8f), 0, dp(8f), 0)
            contentDescription = "Open: ${e.title}"
            addView(card, LayoutParams(dp(84f), dp(74f)))
            addView(TextView(context).apply {
                text = e.title
                setTextColor(N9.TEXT); textSize = 12f; typeface = N9.FONT; gravity = Gravity.CENTER_HORIZONTAL
                maxLines = 1; ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(4f), 0, 0)
            }, LayoutParams(dp(84f), LayoutParams.WRAP_CONTENT))
            setOnClickListener { openTask(context, e); opened() }
            setOnLongClickListener { N9Sounds.longPress(it); openAppMenu(context, e); true }
        }
    }

    companion object {
        /** Those of [entries] a search for [query] finds, those that begin with it first. [name]: what an entry is called. */
        fun <T> matching(entries: List<T>, query: String, name: (T) -> String): List<T> {
            val n = AppTweaks.plain(query.trim())
            return entries.filter { AppTweaks.plain(name(it)).contains(n) }.sortedBy { if (AppTweaks.plain(name(it)).startsWith(n)) 0 else 1 }
        }
    }
}

/** Goes to an open application, as the task list does. */
internal fun openTask(context: Context, e: RunningApps.Entry) {
    val desk = DeskMotion.isDesk(context)
    val opts = ActivityOptions.makeCustomAnimation(context, R.anim.n9_task_enter, R.anim.n9_hold).toBundle()
    val restore = if (desk) DeskMotion.still(context) else Platform.restoreOptions?.invoke() ?: opts
    if (e.taskId >= 0 && SystemTasks.start(e.taskId, restore)) return
    val intent = context.packageManager.getLaunchIntentForPackage(e.pkg)
        ?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED) ?: return
    runCatching { context.startActivity(intent, if (desk) DeskMotion.open(context) else opts) }
    RunningApps.touch(context, e.pkg)
}

/** A hold on an open application among the results of a search. */
internal fun openAppMenu(context: Context, e: RunningApps.Entry) = N9Sheet.show(context, listOfNotNull(
    N9Sheet.Item("Close") { N9Sounds.play(context, N9Sounds.CLOSE); RunningApps.closeEntry(context, e) },
    N9Sheet.Item("Pop-up", "In a small window over the others") {
        if (Platform.popupTask?.invoke(e.taskId) == true) RunningApps.touch(context, e.pkg)
    }.takeIf { Platform.popupTask != null && e.taskId >= 0 && e.second == null },
    N9Sheet.Item("App info") { appInfo(context, e.pkg) },
    N9Sheet.Item("Uninstall") { uninstall(context, e.pkg) }.takeIf { e.second == null && AppRepository.apps.any { it.component.packageName == e.pkg && it.removable } },
), title = e.title, label = "Open application menu")

internal fun appInfo(context: Context, pkg: String) = runCatching {
    context.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, android.net.Uri.fromParts("package", pkg, null))
        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

internal fun uninstall(context: Context, pkg: String) = runCatching {
    context.startActivity(Intent(Intent.ACTION_DELETE, android.net.Uri.fromParts("package", pkg, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** A picture from its top, centred across, filling its frame. */
internal class TopCropImageView(ctx: Context) : ImageView(ctx) {
    init { scaleType = ScaleType.MATRIX }
    override fun setFrame(l: Int, t: Int, r: Int, b: Int): Boolean {
        val changed = super.setFrame(l, t, r, b)
        updateMatrix()
        return changed
    }
    fun updateMatrix() {
        val d = drawable ?: return
        if (width == 0 || d.intrinsicWidth <= 0) return
        val s = maxOf(width.toFloat() / d.intrinsicWidth, height.toFloat() / d.intrinsicHeight)
        // From the top, centred across (a landscape snapshot in a portrait card shows its middle).
        imageMatrix = Matrix().apply { setScale(s, s); postTranslate((width - d.intrinsicWidth * s) / 2f, 0f) }
    }
}
