package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/**
 * A page of its own over the home screen or a settings page. Left open through a lock it would cover home (black)
 * during the N9 unlock, which zooms home's content only: it closes when the screen goes off.
 */
internal open class OverHome(context: Context) : Dialog(context, android.R.style.Theme_DeviceDefault_NoActionBar) {
    init {
        window?.let { w ->
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            w.setDecorFitsSystemWindows(false)
            w.statusBarColor = android.graphics.Color.TRANSPARENT
            w.navigationBarColor = android.graphics.Color.TRANSPARENT
        }
    }

    private val screenOff = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: android.content.Intent) { dismiss() }
    }

    override fun onStart() {
        super.onStart()
        context.registerReceiver(screenOff, android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF), Context.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        runCatching { context.unregisterReceiver(screenOff) }
        super.onStop()
    }
}

/**
 * A page to choose from: the N9 header, a search field, what is on offer ([content]) and the buttons that take it, in
 * a bar that is always in view. Back leaves without taking anything.
 */
internal abstract class PickPage(context: Context, title: String, hint: String) : OverHome(context) {
    protected val content = FrameLayout(context)
    private val bar = N9.editBar(context)
    protected val head = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
    private val search = EditText(context).apply {
        this.hint = hint; contentDescription = hint
        setHintTextColor(N9.TEXT_SECONDARY); setTextColor(N9.TEXT); textSize = 17f; typeface = N9.FONT
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density)
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(e: Editable?) = searched(e?.toString().orEmpty().trim())
        })
    }
    protected val typed get() = search.text.toString().trim()

    /** The search field's text changed. */
    protected abstract fun searched(q: String)

    protected fun buttons(vararg b: View) {
        bar.visibility = if (b.isEmpty()) View.GONE else View.VISIBLE
        bar.removeAllViews()
        b.forEach { v ->
            bar.addView(v, LinearLayout.LayoutParams(context.dp(N9.EDIT_BUTTON_W), context.dp(N9.EDIT_BUTTON_H))
                .apply { marginStart = context.dp(3.5f); marginEnd = context.dp(3.5f) })
        }
    }

    init {
        val margins = context.dp(16f)
        setContentView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(N9.BACKGROUND)
            contentDescription = title
            addView(N9.pageTitle(context, title))
            addView(head, LinearLayout.LayoutParams(-1, -2).apply { setMargins(margins, dp(12f), margins, 0) })
            addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(margins, dp(12f), margins, dp(8f)) })
            addView(content, LinearLayout.LayoutParams(-1, 0, 1f))
            addView(bar, LinearLayout.LayoutParams(-1, -2))
            // The keyboard comes up when the field is tapped, not with the page.
            isFocusableInTouchMode = true
            setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                v.setPadding(b.left, b.top, b.right, b.bottom); ins
            }
        })
        buttons()
    }

    protected fun note(text: String) = TextView(context).apply {
        this.text = text; setTextColor(N9.TEXT_SECONDARY); textSize = 15f; typeface = N9.FONT; gravity = Gravity.CENTER
        setPadding(dp(32f), dp(32f), dp(32f), dp(32f))
    }
}

/**
 * Applications as the icons they are in the grid, ticked by a tap: [ticked] is what is chosen, in the order it was,
 * at most [most].
 */
@SuppressLint("ViewConstructor", "NotifyDataSetChanged")
internal class AppTicks(ctx: Context, private val most: Int = Int.MAX_VALUE, private val changed: () -> Unit) : RecyclerView(ctx) {
    val ticked = LinkedHashSet<String>()
    private var all: List<AppInfo> = emptyList()
    private var shown: List<AppInfo> = emptyList()
    private var query = ""
    private val iconPx = dp(Prefs.iconSizeDp(ctx).toFloat())
    private fun key(a: AppInfo) = a.component.flattenToString()

    private class Holder(val cell: IconCell, val tick: LitSquircle) : ViewHolder(cell.root)

    private val cells = object : Adapter<Holder>() {
        override fun getItemCount() = shown.size
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
            val c = IconCell(parent.context)
            c.badge.visibility = GONE
            c.size(iconPx, 12.5f, names = true, fixed = false)
            c.root.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            val tick = LitSquircle(parent.context, N9.SELECTED, "check")
            c.mark(tick)
            return Holder(c, tick).also { h ->
                c.root.setOnClickListener {
                    val a = shown.getOrNull(h.bindingAdapterPosition) ?: return@setOnClickListener
                    if (!ticked.remove(key(a)) && ticked.size < most) ticked += key(a)
                    show(h, a); changed()
                }
            }
        }
        override fun onBindViewHolder(h: Holder, position: Int) = show(h, shown[position])
    }

    private fun show(h: Holder, a: AppInfo) {
        val on = key(a) in ticked
        h.cell.icon.setImageBitmap(a.icon); h.cell.label.text = a.label
        h.cell.root.contentDescription = a.label; h.cell.root.isSelected = on
        h.tick.visibility = if (on) VISIBLE else GONE
    }

    init {
        layoutManager = GridLayoutManager(ctx, Prefs.gridColumns(ctx))
        adapter = cells
        itemAnimator = null
        clipToPadding = false
        setPadding(dp(8f), dp(4f), dp(8f), dp(16f))
    }

    fun offer(apps: List<AppInfo>) {
        val hidden = AppRepository.hidden(context)
        all = apps.filter { key(it) !in hidden && it.user == android.os.Process.myUserHandle() }.sortedBy { it.label.lowercase() }
        find(query)
    }

    fun find(q: String) {
        query = q
        shown = if (q.isEmpty()) all else all.filter { it.label.contains(q, ignoreCase = true) }
        cells.notifyDataSetChanged()
    }
}

/** Choosing applications for one place (the pinned row, a folder): tick them, then Done. */
internal class AppsPickPage(context: Context, title: String, ticked: Collection<String>, most: Int = Int.MAX_VALUE, done: (List<String>) -> Unit) :
    PickPage(context, title, "Search applications") {
    private val grid = AppTicks(context, most) {}

    init {
        grid.ticked += ticked
        content.addView(grid)
        buttons(N9.editButton(context, "Done") { dismiss(); done(grid.ticked.toList()) })
        if (AppRepository.apps.isNotEmpty()) grid.offer(AppRepository.apps) else AppRepository.loadAsync(context) { grid.offer(it) }
    }

    override fun searched(q: String) = grid.find(q)
}
