package com.bompotis.etesian.launcher

import android.app.ActivityOptions
import android.content.Context
import android.content.pm.LauncherApps
import android.graphics.Rect
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.GridLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * An application or folder cell: the squircle icon, the edit-mode ✕ and the label. The Applications view's cells, its
 * open folder's, and a Home view's ([HomePanePage]): one look for all. [neutral]: a grey ✕ ([CloseBadge]).
 */
internal class IconCell(ctx: Context, neutral: Boolean = false) {
    val icon = ImageView(ctx).apply { tag = "icon" }
    val badge = CloseBadge(ctx, neutral)
    val label = TextView(ctx).apply {
        setTextColor(N9.TEXT)
        textSize = 12.5f
        typeface = N9.FONT
        gravity = Gravity.CENTER_HORIZONTAL
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
        setPadding(ctx.dp(2f), ctx.dp(6f), ctx.dp(2f), 0)
    }
    private val iconFrame = FrameLayout(ctx).apply {
        clipChildren = false
        addView(icon, FrameLayout.LayoutParams(dp(58f), dp(58f), Gravity.CENTER).apply { setMargins(dp(8f), dp(8f), dp(8f), 0) })
        // N9: the red lit squircle ✕ at the icon's top right.
        addView(badge, FrameLayout.LayoutParams(dp(26f), dp(26f), Gravity.TOP or Gravity.END))
    }
    val root = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        clipChildren = false
        setPadding(0, dp(6f), 0, dp(14f))
        addView(iconFrame, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        addView(label, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    /** The grid's settings: the icon's size, the name's, and ([fixed]) a row of a set height, the cell centred in it. */
    fun size(iconPx: Int, nameSp: Float, names: Boolean, fixed: Boolean) {
        icon.layoutParams = (icon.layoutParams as FrameLayout.LayoutParams).apply { width = iconPx; height = iconPx }
        label.textSize = nameSp
        label.visibility = if (names) View.VISIBLE else View.GONE
        root.gravity = if (fixed) Gravity.CENTER else Gravity.CENTER_HORIZONTAL
        root.setPadding(0, if (fixed) 0 else root.dp(6f), 0, if (fixed) 0 else root.dp(14f))
    }

    /** [v] on the icon's top right corner, where edit mode has its ✕: a tick. */
    fun mark(v: View) = iconFrame.addView(v, FrameLayout.LayoutParams(v.dp(26f), v.dp(26f), Gravity.TOP or Gravity.END))

    /** The notification badge, at the icon's top right where edit mode has its ✕. Not there until one is shown. */
    private var note: TextView? = null

    /**
     * Applications → Notification badges ([Badges]): a dot or [count] on the icon, in the Events view's count colours
     * (white on the accent); nothing for no notifications, or with the option off.
     */
    fun note(mode: String, count: Int) {
        val text = Badges.text(mode, count)
        if (text == null) { note?.visibility = View.GONE; return }
        val ctx = root.context
        val v = note ?: TextView(ctx).apply {
            tag = "note"
            setTextColor(N9.TEXT); textSize = 12f; typeface = N9.FONT_BOLD
            gravity = Gravity.CENTER
            includeFontPadding = false
            iconFrame.addView(this, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
            note = this
        }
        val dot = text.isEmpty()
        v.text = text
        v.contentDescription = if (dot) "New notifications" else "$text notifications"
        // A black rim keeps it apart from a light icon.
        v.background = SquircleBox(N9.ACCENT, N9.BACKGROUND, ctx.dp(1.5f).toFloat())
        v.minWidth = ctx.dp(if (dot) 14f else 22f); v.minimumWidth = v.minWidth
        v.minHeight = ctx.dp(if (dot) 14f else 22f); v.minimumHeight = v.minHeight
        v.setPadding(if (dot) 0 else ctx.dp(6f), 0, if (dot) 0 else ctx.dp(6f), 0)
        (v.layoutParams as FrameLayout.LayoutParams).apply {
            // On the icon's own corner (the icon sits 8 dp inside the frame): a dot further in than a number.
            val m = ctx.dp(if (dot) 10f else 2f)
            if (topMargin != m) { topMargin = m; marginEnd = m; v.requestLayout() }
        }
        v.alpha = icon.alpha
        v.visibility = View.VISIBLE
    }

    /** N9: edit mode dims the grid to half; an open folder dims everything but itself. */
    fun dim(on: Boolean) {
        icon.alpha = if (on) 0.5f else 1f
        label.alpha = if (on) 0.5f else 1f
        note?.alpha = icon.alpha
    }
}

/**
 * Starts [app] from its cell [from]. N9: the icon shows the loading ring while the application starts, and the
 * application only slides in once it's ready (no splash screen).
 */
internal fun launchApp(context: Context, app: AppInfo, from: View) {
    // An application with a home view of its own opens there ([AppPanes]).
    if (app.user == android.os.Process.myUserHandle() && !DeskMotion.isDesk(context) && HomeActivity.openPane(app.component.flattenToString())) return
    val icon = from.findViewWithTag<View>("icon") ?: from
    val loc = IntArray(2).also { icon.getLocationOnScreen(it) }
    val bounds = Rect(loc[0], loc[1], loc[0] + icon.width, loc[1] + icon.height)
    val desk = DeskMotion.isDesk(context)
    val ring = Platform.launchOptions?.takeUnless { desk }?.let { LoadingRing.start(icon) }
    val opts = if (desk) DeskMotion.open(context) else Platform.launchOptions?.invoke { ring?.stop() }
        ?: ActivityOptions.makeScaleUpAnimation(icon, 0, 0, icon.width, icon.height).toBundle()
    runCatching { context.getSystemService(LauncherApps::class.java).startMainActivity(app.component, app.user, bounds, opts) }
        .onSuccess { RunningApps.touch(context, app.component.packageName); AppRepository.opened(context, app.component.flattenToString()) }
        .onFailure { ring?.stop() }
}

/**
 * The menu a hold on [app]'s icon [from] opens (Applications → Shortcuts on long press, [AppMenu]): its shortcuts, Edit
 * ([edit]; null for an application whose name and icon can't be changed), App info and Edit home screen ([editHome]).
 * Android gives an application's shortcuts to the default home app only: anywhere else the menu is the same without them.
 */
internal fun showAppMenu(context: Context, app: AppInfo, from: View, edit: (() -> Unit)?, home: (() -> Unit)? = null,
                         more: List<N9Sheet.Item> = emptyList(), editHome: (() -> Unit)?): android.app.Dialog {
    val la = context.getSystemService(LauncherApps::class.java)
    val pkg = app.component.packageName
    val found = runCatching {
        if (!la.hasShortcutHostPermission()) null
        else la.getShortcuts(LauncherApps.ShortcutQuery().setPackage(pkg).setActivity(app.component)
            .setQueryFlags(LauncherApps.ShortcutQuery.FLAG_MATCH_MANIFEST or LauncherApps.ShortcutQuery.FLAG_MATCH_DYNAMIC), app.user)
    }.getOrNull()
    val rows = AppMenu.rows(found?.map {
        AppMenu.Found(it.id, (it.shortLabel ?: it.longLabel)?.toString().orEmpty(), it.isDeclaredInManifest, it.rank, it.isEnabled)
    }, own = edit != null, home = home != null, editHome = editHome != null)
    val icon = from.findViewWithTag<View>("icon") ?: from
    fun bounds() = IntArray(2).also { icon.getLocationOnScreen(it) }.let { Rect(it[0], it[1], it[0] + icon.width, it[1] + icon.height) }
    return N9Sheet.show(context, rows.map { r ->
        N9Sheet.Item(AppMenu.title(r), AppMenu.subtitle(r)) {
            when (r) {
                is AppMenu.Row.Shortcut -> runCatching {
                    la.startShortcut(pkg, r.id, bounds(), ActivityOptions.makeScaleUpAnimation(icon, 0, 0, icon.width, icon.height).toBundle(), app.user)
                }.onSuccess { RunningApps.touch(context, pkg) }
                AppMenu.Row.Edit -> edit?.invoke()
                AppMenu.Row.AddHome -> home?.invoke()
                AppMenu.Row.Info -> runCatching { la.startAppDetailsActivity(app.component, app.user, bounds(), null) }
                AppMenu.Row.EditHome -> editHome?.invoke()
            }
        }
    } + more, title = app.label, label = "Application menu")
}

/**
 * An open folder: the rule with its notch pointing at the folder, the name (a field while editing), and the folder's
 * applications as cells. [rename] hears the name once the user is done with it. [glass]: a Home view's folder, a
 * dark glass panel over the view with its name in the middle, and no rule or notch ([HomeFolder]).
 */
internal class FolderPanel(ctx: Context, private val glass: Boolean = false, private val rename: (String) -> Unit) {
    val notch = NotchRule(ctx)
    val name = EditText(ctx).apply {
        setTextColor(N9.TEXT)
        setHintTextColor(N9.TEXT_SECONDARY)
        hint = "Folder"
        textSize = 20f
        typeface = N9.FONT_LIGHT
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
    }
    val apps = GridLayout(ctx)
    /** The cells shown, with their applications: the badges change while the panel is open. */
    private var cells: List<Pair<AppInfo, IconCell>> = emptyList()

    /** Whether an application's cell is at this place on the screen. */
    fun appAt(rawX: Float, rawY: Float): Boolean = app(rawX, rawY) != null

    /** The application at this place of the screen. */
    fun app(rawX: Float, rawY: Float): AppInfo? {
        val at = IntArray(2)
        return if (!root.isShown) null else cells.firstOrNull { (_, c) ->
            c.root.getLocationOnScreen(at)
            rawX >= at[0] && rawX < at[0] + c.root.width && rawY >= at[1] && rawY < at[1] + c.root.height
        }?.first
    }

    /** Each application's notification badge ([IconCell.note]); [count]: how many it has now. */
    fun notes(mode: String, count: (AppInfo) -> Int) = cells.forEach { (app, c) -> c.note(mode, count(app)) }

    val root = RevealLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        if (glass) { background = HomeFolder.panel(ctx); setPadding(dp(12f), dp(6f), dp(12f), dp(10f)) }
        else {
            setBackgroundColor(N9.BACKGROUND)
            addView(notch, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(9f)))
        }
        addView(name, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT)
            .apply { setMargins(dp(4f), dp(10f), dp(4f), dp(6f)) })
        // A Home view's panel stays inside the screen: a long folder scrolls.
        if (glass) addView(object : android.widget.ScrollView(ctx) {
            override fun onMeasure(w: Int, h: Int) = super.onMeasure(w,
                View.MeasureSpec.makeMeasureSpec((resources.displayMetrics.heightPixels * 0.55f).toInt(), View.MeasureSpec.AT_MOST))
        }.apply { addView(apps) }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        else addView(apps, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        if (!glass) addView(View(ctx).apply { setBackgroundColor(NotchRule.RULE) },
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1f) / 2 + 1).apply { topMargin = dp(10f) })
        // Taps between the panel's icons leave it alone (they don't close the folder).
        isClickable = true
    }

    init {
        fun commit() = rename(name.text.toString().trim().ifEmpty { "Folder" })
        name.setOnEditorActionListener { v, _, _ ->
            commit()
            ctx.getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
            v.clearFocus()
            true
        }
        name.setOnFocusChangeListener { _, has -> if (!has) commit() }
        if (glass) name.gravity = Gravity.CENTER
    }

    /** How the cells look: the grid's icon size and names ([IconCell.size]); [neutral]: the grey ✕. */
    class Look(val iconPx: Int, val nameSp: Float, val names: Boolean, val neutral: Boolean = false)

    /**
     * Shows [title] and [list], [cols] cells of [cellWidth] a row, the notch at [notchX]. [badge]: which applications
     * get the ✕ ([onBadge]); [onTap] and [onHold] with the application and its cell; [onAdd]: a last place that adds.
     */
    fun bind(title: String, list: List<AppInfo>, cols: Int, cellWidth: Int, notchX: Float, editing: Boolean, look: Look,
             badge: (AppInfo) -> Boolean, onBadge: (AppInfo) -> Unit, onTap: (AppInfo, View) -> Unit, onHold: (AppInfo, View) -> Unit,
             onAdd: (() -> Unit)? = null) {
        val ctx = root.context
        notch.x0 = notchX
        name.setText(title)
        // N9: the name is plain text; in edit mode it becomes a field for renaming.
        name.isEnabled = editing
        name.background = if (editing) FieldDrawable(0x59FFFFFF, 0, ctx.resources.displayMetrics.density) else null
        name.setPadding(ctx.dp(14f), ctx.dp(8f), ctx.dp(14f), ctx.dp(8f))
        apps.removeAllViews()
        apps.columnCount = cols
        cells = list.map { app ->
            val c = IconCell(ctx, look.neutral)
            c.root.layoutParams = GridLayout.LayoutParams().apply { width = cellWidth }
            c.icon.setImageBitmap(app.icon)
            c.label.text = app.label
            c.label.textSize = look.nameSp
            c.label.visibility = if (look.names) View.VISIBLE else View.GONE
            c.root.contentDescription = app.label
            c.icon.layoutParams = (c.icon.layoutParams as FrameLayout.LayoutParams).apply { width = look.iconPx; height = look.iconPx }
            c.badge.visibility = if (badge(app)) View.VISIBLE else View.GONE
            c.badge.setOnClickListener { onBadge(app) }
            c.root.setOnClickListener { onTap(app, c.root) }
            c.root.setOnLongClickListener { onHold(app, c.root); true }
            apps.addView(c.root)
            app to c
        }
        if (onAdd != null) apps.addView(IconCell(ctx, look.neutral).apply {
            root.layoutParams = GridLayout.LayoutParams().apply { width = cellWidth }
            size(look.iconPx, look.nameSp, look.names, fixed = false)
            icon.setImageDrawable(EmptyPlace(ctx, plus = true)); label.text = "Add"
            this.badge.visibility = View.GONE
            root.contentDescription = "Add applications to $title"
            root.setOnClickListener { onAdd() }
        }.root)
        if (list.isEmpty()) apps.minimumHeight = ctx.dp(64f)
    }
}

/** A vertical layout that shows only the top [reveal] of its height (the folder panel unfolding);
 *  its children keep their full size and the rest is clipped. */
internal class RevealLayout(ctx: Context) : LinearLayout(ctx) {
    var reveal = 1f
        set(v) { field = v; requestLayout(); invalidate() }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        if (reveal < 1f) setMeasuredDimension(measuredWidth, (measuredHeight * reveal).toInt())
    }

    override fun dispatchDraw(canvas: android.graphics.Canvas) {
        canvas.save(); canvas.clipRect(0, 0, width, height); super.dispatchDraw(canvas); canvas.restore()
    }
}

/** The panel's top rule, with the N9's small notch pointing up at the open folder. */
internal class NotchRule(ctx: Context) : View(ctx) {
    var x0 = 0f
        set(v) { field = v; invalidate() }
    private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = RULE
        style = android.graphics.Paint.Style.STROKE
        strokeWidth = ctx.resources.displayMetrics.density
    }
    private val path = android.graphics.Path()
    override fun onDraw(c: android.graphics.Canvas) {
        val y = height - paint.strokeWidth / 2
        val w = height * 0.9f
        path.reset()
        path.moveTo(0f, y)
        path.lineTo(x0 - w, y)
        path.lineTo(x0, y - height + paint.strokeWidth)
        path.lineTo(x0 + w, y)
        path.lineTo(width.toFloat(), y)
        c.drawPath(path, paint)
    }

    companion object { const val RULE = 0xFFD8D8D8.toInt() }
}
