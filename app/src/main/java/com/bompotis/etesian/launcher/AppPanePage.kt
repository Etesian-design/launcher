package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.ActivityOptions
import android.content.ComponentName
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * An application's own home view ([AppPanes]): the application as it was last seen, standing a little back with a border
 * round it; a tap brings it forward. Not open: its icon and name in the same place, and a tap opens it.
 */
@SuppressLint("ViewConstructor")
class AppPanePage(context: Context, val variant: Int, val component: String) : FrameLayout(context), HomePage {
    private val picture = ImageView(context).apply { scaleType = ImageView.ScaleType.FIT_CENTER }
    private val icon = ImageView(context)
    private val name = TextView(context).apply {
        setTextColor(N9.TEXT); textSize = 20f; typeface = N9.FONT; gravity = Gravity.CENTER
        setPadding(dp(16f), dp(14f), dp(16f), 0)
    }
    private val closed = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        addView(icon, LinearLayout.LayoutParams(dp(72f), dp(72f)))
        addView(name)
    }
    private val card = FrameLayout(context).apply {
        setBackgroundColor(0xFF1C1C1E.toInt())
        addView(closed, LayoutParams(-1, -1)); addView(picture, LayoutParams(-1, -1))
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, AppPanes.CORNER)
        }
        clipToOutline = true
        setOnClickListener { open() }
    }

    private var taskId = -1
    private var seen = -1
    private var opening = false
    /** Being closed: its picture must not stand behind the window that is going. */
    var closing = false
        set(v) { field = v; show() }
    /** Its window is on the move ([com.bompotis.etesian.launcher] platform WindowDrag): that is the application, not this. */
    var away = false
        set(v) { field = v; card.visibility = if (v) INVISIBLE else VISIBLE }

    /** Round the application, not over it: it shows round its window too, once that has gone back far enough. */
    private val border = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeWidth = context.dp(1.5f).toFloat(); color = 0xFF6A6A6A.toInt()
    }

    init { addView(card); setWillNotDraw(false) }

    override fun onDraw(c: Canvas) {
        val o = border.strokeWidth / 2
        c.drawRoundRect(card.left - o, card.top - o, card.right + o, card.bottom + o, AppPanes.CORNER + o, AppPanes.CORNER + o, border)
    }

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), MeasureSpec.getSize(h))
        val r = AppPanes.rect(measuredWidth, measuredHeight)
        card.measure(MeasureSpec.makeMeasureSpec(r.width(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(r.height(), MeasureSpec.EXACTLY))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        AppPanes.rect(r - l, b - t).let { card.layout(it.left, it.top, it.right, it.bottom) }
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) = Unit
    override fun exitModes() = false
    override fun onShown() = refresh()

    private val changed: () -> Unit = { refresh() }
    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        RunningApps.addListener(changed); AppRepository.watch(changed)
        refresh()
    }
    override fun onDetachedFromWindow() {
        RunningApps.removeListener(changed); AppRepository.unwatch(changed)
        super.onDetachedFromWindow()
    }

    private fun info() = AppRepository.apps.firstOrNull { it.component.flattenToString() == component }

    private fun refresh() {
        info()?.let { icon.setImageBitmap(it.icon); name.text = it.label }
        if (name.text.isEmpty()) name.text = AppPanes.title(context, variant)
        card.contentDescription = name.text
        val id = RunningApps.panes[variant] ?: -1
        if (id != taskId) { taskId = id; picture.setImageDrawable(null) }
        show()
        // Once for each reading of the tasks: only leaving the application changes its picture.
        if (id >= 0 && seen != RunningApps.syncs) { seen = RunningApps.syncs; load(id); again(id) }
    }

    private fun show() { picture.visibility = if (taskId >= 0 && !closing && picture.drawable != null) VISIBLE else GONE }

    /** The system saves the picture a moment after the application is left: until then there is none, or the one before. */
    private fun again(id: Int) {
        postDelayed({ if (id == taskId) load(id) }, 900)
        postDelayed({ if (id == taskId && picture.drawable == null) load(id) }, 2500)
    }

    private fun load(id: Int) {
        val w = (if (width > 0) width else resources.displayMetrics.widthPixels).let { AppPanes.rect(it, it).width() }
        io.execute {
            val bmp: Bitmap = SystemTasks.snapshot(id, w, null) ?: return@execute
            post { if (id == taskId) { picture.setImageBitmap(bmp); show() } }
        }
    }

    /** The window is about to move from in front: its picture as it is now, for when it stands here again. */
    fun leaving(id: Int) {
        taskId = id
        io.execute { SystemTasks.takeSnapshot(id); post { load(id) } }
    }

    /** Brings the application forward from where it stands, or opens it there. */
    fun open() {
        if (opening) return
        opening = true
        postDelayed({ opening = false }, 700)
        val at = IntArray(2).also { card.getLocationOnScreen(it) }
        val r = Rect(at[0], at[1], at[0] + card.width, at[1] + card.height)
        val zoom = Platform.zoomOptions
        if (taskId >= 0 && SystemTasks.start(taskId, zoom?.invoke(r))) return
        val cn = ComponentName.unflattenFromString(component) ?: return
        val ring = Platform.zoomLaunch?.let { LoadingRing.start(icon) }
        val opts = Platform.zoomLaunch?.invoke(r) { ring?.stop() }
            ?: ActivityOptions.makeScaleUpAnimation(card, 0, 0, card.width, card.height).toBundle()
        runCatching {
            context.getSystemService(LauncherApps::class.java).startMainActivity(cn, android.os.Process.myUserHandle(), r, opts)
        }.onSuccess { AppRepository.opened(context, component) }.onFailure { ring?.stop() }
    }

    private companion object { val io = Executors.newSingleThreadExecutor() }
}
