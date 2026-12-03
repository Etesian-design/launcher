package com.bompotis.etesian.launcher

import android.annotation.SuppressLint
import android.content.Context
import android.database.ContentObserver
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.concurrent.Executors

/**
 * Glance's news as a home screen (Settings → Views → News), left of the others: its search bar on top (opens Glance
 * with the keyboard up, searching everything), then Top stories and For you as Glance ranked them. Tapping a story
 * opens it (Glance learns from it); a long press offers "Fewer like this".
 */
class NewsPage(context: Context) : FrameLayout(context), HomePage {

    private val list = RecyclerView(context)
    private val pull = PullRefresh(context) { android.util.Log.i("EtesianNews", "refresh: pulled"); refreshNow() }
    private val top = android.widget.LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
    private val adapter = Adapter()
    private val refreshButton = topButton(R.drawable.tb_refresh, "Refresh") {
        android.util.Log.i("EtesianNews", "refresh: button"); refreshNow()
    }
    private var stories: List<Glance.Story> = emptyList()
    private var cards: List<Glance.Card> = emptyList()
    private object CardsRow
    private var observer: ContentObserver? = null
    private val io = Executors.newSingleThreadExecutor()

    // Searching from this page happens here (2026-11-20, user: "when tapping the search bar, the actual glance app
    // opens instead of getting the keyboard"): the stories make way for Glance's results, each source as it answers.
    private val searchBar = android.widget.EditText(context).apply {
        hint = "Search your phone and the web"
        setHintTextColor(N9.TEXT_SECONDARY)
        setTextColor(N9.TEXT)
        textSize = 17f
        typeface = N9.FONT
        gravity = Gravity.CENTER_VERTICAL
        isSingleLine = true
        imeOptions = android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
        setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
        background = FieldDrawable(intArrayOf(0xFF262626.toInt()), 0xFF393839.toInt(), resources.displayMetrics.density)
        contentDescription = "news:search"
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) = search(s?.toString().orEmpty().trim())
        })
        setOnEditorActionListener { _, _, _ -> hideKeyboard(); true }
    }
    private var query = ""
    private var results: List<Glance.Result> = emptyList()
    private var searchSeq = 0
    private val searchIo = Executors.newCachedThreadPool()

    /** Each of Glance's sources on its own, all at once; sections keep a fixed order, so nothing jumps. */
    private fun search(q: String) {
        val seq = ++searchSeq
        query = q
        results = emptyList()
        refreshRows()
        if (q.isEmpty()) return
        val ctx = context.applicationContext
        val kinds = listOf("APP") + Glance.KINDS
        val got = HashMap<String, List<Glance.Result>>()
        postDelayed({
            if (seq != searchSeq) return@postDelayed
            kinds.forEach { kind ->
                searchIo.execute {
                    if (seq != searchSeq) return@execute
                    val answer = Glance.search(ctx, q, kinds = listOf(kind), apps = true)
                    post {
                        if (seq != searchSeq) return@post
                        if (answer.all) { if (got.isNotEmpty()) return@post; kinds.forEach { got[it] = emptyList() } }
                        got[kind] = answer.results
                        results = kinds.flatMap { got[it].orEmpty() }
                        refreshRows()
                    }
                }
            }
        }, 120)
    }

    private fun refreshRows() {
        @SuppressLint("NotifyDataSetChanged")
        adapter.notifyDataSetChanged()
    }

    private fun hideKeyboard() {
        context.getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(searchBar.windowToken, 0)
    }

    /** Leaves the search: the stories again, the keyboard down. */
    private fun closeSearch() {
        hideKeyboard()
        searchBar.setText("")
        searchBar.clearFocus()
    }

    init {
        list.layoutManager = LinearLayoutManager(context)
        list.adapter = adapter
        list.clipToPadding = false
        list.overScrollMode = OVER_SCROLL_NEVER
        // Pull down to refresh, as in the Glance app (2026-11-22).
        addView(pull.apply { setContent(list) }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        // Refresh and Settings beside the search bar, as in the Glance app's story list (which has no bottom bar).
        top.addView(searchBar, android.widget.LinearLayout.LayoutParams(0, dp(48f), 1f))
        top.addView(refreshButton, android.widget.LinearLayout.LayoutParams(dp(44f), dp(44f)).apply { marginStart = dp(6f) })
        top.addView(topButton(R.drawable.tb_settings, "Settings") { Glance.settings(context) },
            android.widget.LinearLayout.LayoutParams(dp(44f), dp(44f)))
        addView(top, LayoutParams(LayoutParams.MATCH_PARENT, dp(48f)))
        contentDescription = "news"
    }

    private fun dp(v: Float) = (v * resources.displayMetrics.density).toInt()


    private fun topButton(icon: Int, label: String, onTap: () -> Unit) = android.widget.ImageButton(context).apply {
        background = null
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(N9.TEXT)
        contentDescription = label
        setOnClickListener { onTap() }
    }

    /** While Glance fetches, the N9 loading arc runs round the Refresh button's squircle (2026-11-23, user: a refresh
     *  showed nothing). Glance says when it starts and ends (its news changes both times); [load] asks it then. */
    private var ring: LoadingRing? = null
    private fun showRefreshing(on: Boolean) {
        if (on == (ring != null)) return
        ring?.stop(); ring = null
        if (on) ring = LoadingRing.start(refreshButton, N9.TEXT, timeout = 60_000).also { refreshButton.contentDescription = "Refreshing" }
        else refreshButton.contentDescription = "Refresh"
    }

    private fun refreshNow() {
        showRefreshing(true)
        io.execute { Glance.refresh(context, force = true); val busy = Glance.refreshing(context); post { showRefreshing(busy) } }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        observer = Glance.observe(context) { load() }
        load()
    }

    override fun onDetachedFromWindow() {
        super.onDetachedFromWindow()
        showRefreshing(false)
        observer?.let { context.contentResolver.unregisterContentObserver(it) }
        observer = null
    }

    override fun onShown() {
        // Fresh news when the view comes up (Glance skips it if it fetched in the last few minutes).
        io.execute { Glance.refresh(context, force = false); Glance.refreshCards(context) }
    }

    private fun load() {
        val ctx = context.applicationContext
        io.execute {
            val s = Glance.stories(ctx)
            val k = Glance.cards(ctx)
            val busy = Glance.refreshing(ctx)
            post {
                showRefreshing(busy)
                stories = s
                cards = k
                @SuppressLint("NotifyDataSetChanged")
                adapter.notifyDataSetChanged()
            }
        }
    }

    override fun applyInsets(left: Int, top: Int, right: Int, bottom: Int) {
        (this.top.layoutParams as LayoutParams).apply {
            topMargin = top
            leftMargin = left + dp(16f)
            rightMargin = right + dp(8f)
        }
        this.top.requestLayout()
        list.setPadding(left, top + dp(60f), right, bottom + dp(16f))
        pull.labelTop = (top + dp(60f)).toFloat()
    }

    override fun exitModes(): Boolean {
        if (query.isEmpty() && !searchBar.hasFocus()) return false
        closeSearch()
        return true
    }

    /** Rows: a heading where the section changes, then the stories. */
    private val rows: List<Any> get() = if (query.isNotEmpty()) buildList {
        var section = ""
        results.forEach { r ->
            if (r.section != section) { section = r.section; add(section.uppercase()) }
            add(r)
        }
    } else buildList {
        add(CardsRow)
        if (stories.isEmpty()) add("Getting the news…")
        var section = ""
        stories.forEach { s ->
            if (s.section != section) {
                section = s.section
                add(if (section == "TOP") "TOP STORIES" else "FOR YOU")
            }
            add(s)
        }
    }

    private class Holder(val root: LinearLayout, val picture: Picture, val icon: ImageView, val title: TextView, val meta: TextView) :
        RecyclerView.ViewHolder(root)

    private class CardsHolder(val strip: LinearLayout, root: View) : RecyclerView.ViewHolder(root)

    private inner class Adapter : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        override fun getItemCount() = rows.size

        override fun getItemViewType(position: Int) = if (rows[position] === CardsRow) 1 else 0

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            if (viewType == 1) {
                val strip = LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(6f), dp(16f), dp(4f)); contentDescription = "news:cards"
                    layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                }
                return CardsHolder(strip, strip)
            }
            val title = TextView(context).apply { setTextColor(N9.TEXT); typeface = N9.FONT_BOLD; maxLines = 4; ellipsize = TextUtils.TruncateAt.END }
            val meta = TextView(context).apply { setTextColor(N9.TEXT_SECONDARY); textSize = 13f; typeface = N9.FONT }
            val picture = Picture(context)
            val icon = ImageView(context)
            val root = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                addView(picture, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                addView(icon, LinearLayout.LayoutParams(dp(40f), dp(40f)))
                addView(LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; addView(title); addView(meta) },
                    LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
                layoutParams = RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            }
            val h = Holder(root, picture, icon, title, meta)
            root.setOnClickListener {
                when (val r = rows.getOrNull(h.bindingAdapterPosition)) {
                    is Glance.Story -> Glance.open(context, r.open)
                    is Glance.Result -> if (Glance.open(context, r.open)) closeSearch()
                }
            }
            root.setOnLongClickListener { v ->
                val s = rows.getOrNull(h.bindingAdapterPosition) as? Glance.Story ?: return@setOnLongClickListener false
                N9Sounds.longPress(v)
                PopupMenu(context, v).apply {
                    menu.add("Fewer like this")
                    setOnMenuItemClickListener { io.execute { Glance.fewerLike(context, s.link) }; true }
                    show()
                }
                true
            }
            return h
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            if (holder is CardsHolder) { bindCards(holder.strip); return }
            val h = holder as Holder
            val r = rows[position]
            // A search result is one row: the icon beside its title and subtitle; stories and headings stack.
            h.root.orientation = if (r is Glance.Result) LinearLayout.HORIZONTAL else LinearLayout.VERTICAL
            h.icon.visibility = if (r is Glance.Result) View.VISIBLE else View.GONE
            when (r) {
                is Glance.Result -> {
                    h.picture.visibility = View.GONE
                    h.icon.setImageDrawable(r.pkg.takeIf { it.isNotEmpty() }
                        ?.let { runCatching { context.packageManager.getApplicationIcon(it) }.getOrNull() }
                        ?: context.getDrawable(android.R.drawable.ic_menu_search))
                    (h.icon.layoutParams as LinearLayout.LayoutParams).marginEnd = dp(14f)
                    h.title.text = r.title
                    h.title.setTextColor(N9.TEXT)
                    h.title.textSize = 16f
                    h.title.setPadding(0, 0, 0, 0)
                    h.meta.text = r.subtitle
                    h.meta.visibility = if (r.subtitle.isEmpty()) View.GONE else View.VISIBLE
                    h.meta.setPadding(0, dp(2f), 0, 0)
                    h.root.gravity = Gravity.CENTER_VERTICAL
                    h.root.setPadding(dp(18f), dp(8f), dp(18f), dp(8f))
                    h.root.isClickable = true
                    h.root.contentDescription = "glance:${r.kind.lowercase()}:${r.title}"
                }
                is String -> {
                    h.root.gravity = Gravity.NO_GRAVITY
                    h.title.text = r
                    h.title.setTextColor(N9.ACCENT)
                    h.title.textSize = 13f
                    h.meta.visibility = View.GONE
                    h.picture.visibility = View.GONE
                    h.title.setPadding(0, 0, 0, 0)
                    h.root.setPadding(dp(18f), dp(18f), dp(18f), dp(6f))
                    h.root.isClickable = false
                    h.root.contentDescription = null
                }
                is Glance.Story -> {
                    h.root.gravity = Gravity.NO_GRAVITY
                    val first = rows.indexOfFirst { it is Glance.Story } == position
                    // As in Google News: the picture edge to edge, the headline and where it's from under it.
                    h.picture.visibility = View.VISIBLE
                    (h.picture.layoutParams as LinearLayout.LayoutParams).bottomMargin = dp(12f)
                    val tile = Tile(r.source.ifEmpty { r.title }, resources.displayMetrics.density)
                    if (r.image.isNotEmpty()) Pictures.load(r.image, h.picture, tile) else { h.picture.tag = null; h.picture.setImageDrawable(tile) }
                    h.title.text = r.title
                    h.title.setTextColor(N9.TEXT)
                    h.title.textSize = if (first) 21f else 18f
                    h.title.setPadding(dp(18f), 0, dp(18f), 0)
                    h.meta.setPadding(dp(18f), dp(6f), dp(18f), 0)
                    h.meta.text = listOfNotNull(r.source.takeIf { it.isNotEmpty() }, ago(r.time),
                        if (r.outlets > 1) "${r.outlets} outlets" else null).joinToString(" · ")
                    h.meta.visibility = View.VISIBLE
                    h.root.setPadding(0, dp(8f), 0, dp(16f))
                    h.root.isClickable = true
                    h.root.contentDescription = "story:${r.title}"
                }
            }
        }
    }

    /**
     * The cards, small and centred, three to a row (owner 2026-12-03: they were huge and mostly empty). One row until
     * the arrow under it opens the rest; with "Move by themselves" on (Glance's settings) that row drifts slowly past
     * while the page stays at its top. A tap opens the card's own page in Glance, a long press its settings. Not a row
     * the finger scrolls: that would fight the home screen's swipes between views.
     */
    private var cardsOpen = false
    private var drift: CardsDrift? = null
    private var drifted = 0f

    private fun cardTile(desc: String, onTap: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density, corner = dp(20f).toFloat())
        setPadding(dp(8f), dp(4f), dp(8f), dp(4f)); contentDescription = desc; isClickable = true
        setOnClickListener { onTap() }
        setOnLongClickListener { v -> N9Sounds.longPress(v); Glance.settings(context, "cards"); true }
    }
    private fun cardText(t: String, size: Float, color: Int, bold: Boolean = false) = TextView(context).apply {
        text = t; textSize = size; typeface = if (bold) N9.FONT_BOLD else N9.FONT; setTextColor(color); gravity = Gravity.CENTER
        maxLines = 1; ellipsize = TextUtils.TruncateAt.END; includeFontPadding = false
    }

    /** Two lines (owner 2026-12-03): "GRE - SRB FT" over the score, home always first, its badge or flag on its side. */
    private fun cardView(c: Glance.Card, label: String = "card:${c.title}") = cardTile(label) { Glance.card(context, c.key) }.apply {
        fun sign(s: String, start: Boolean): View? = when {
            s.isEmpty() -> null
            s.startsWith("https://") -> ImageView(context).also { Pictures.load(s, it, android.graphics.drawable.ColorDrawable(0), alpha = true) }
            else -> cardText(s, 14f, N9.TEXT)
        }?.apply {
            if (c.kind == "TEAM") contentDescription = if (start) "home" else "away"
            layoutParams = LinearLayout.LayoutParams(if (this is ImageView) dp(18f) else ViewGroup.LayoutParams.WRAP_CONTENT, if (this is ImageView) dp(18f) else ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { if (start) marginEnd = dp(6f) else marginStart = dp(6f) }
        }
        val colour = when { c.live -> RED; c.trend > 0 -> GREEN; c.trend < 0 -> RED; else -> N9.TEXT_SECONDARY }
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER
            if (c.ball.isNotEmpty()) addView(cardText(c.ball, 9f, N9.TEXT).apply { setPadding(0, 0, dp(4f), 0) })
            addView(cardText(c.title, 12f, N9.TEXT_SECONDARY))
            if (c.live) addView(cardText("●", 9f, RED).apply { setPadding(dp(5f), 0, 0, 0); contentDescription = "live" })
            if (c.detail.isNotEmpty()) addView(cardText(c.detail, 11f, colour, bold = true).apply { setPadding(dp(if (c.live) 2f else 5f), 0, 0, 0) })
        })
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER; setPadding(0, dp(3f), 0, 0)
            sign(c.left, true)?.let { addView(it) }
            addView(cardText(c.value, if (c.value.length > 9) 14f else 17f, N9.TEXT, bold = true))
            sign(c.right, false)?.let { addView(it) }
        })
    }

    private fun addTile() = cardTile("cards:add") { Glance.settings(context, "cards") }.apply {
        addView(cardText("+", 20f, N9.TEXT)); addView(cardText(if (cards.isEmpty()) "Teams, stocks, rates" else "Add a card", 11f, N9.TEXT_SECONDARY))
    }

    private fun bindCards(strip: LinearLayout) {
        drift?.let { drifted = it.offset; it.stop() }; drift = null
        strip.removeAllViews()
        strip.gravity = Gravity.CENTER_HORIZONTAL
        val gap = dp(6f); val h = dp(52f)
        val w = (resources.displayMetrics.widthPixels - list.paddingLeft - list.paddingRight - strip.paddingLeft - strip.paddingRight - 2 * gap) / 3
        val more = cards.size + 1 > 3
        fun row(tiles: List<View>) = LinearLayout(context).apply {
            gravity = Gravity.CENTER
            tiles.forEachIndexed { i, t -> addView(t, LinearLayout.LayoutParams(if (cards.isEmpty()) w * 3 / 2 else w, h).apply { if (i > 0) marginStart = gap }) }
        }
        fun put(v: View) = strip.addView(v, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { bottomMargin = gap })
        if (!more || cardsOpen) (cards.map { cardView(it) } + addTile()).chunked(3).forEach { put(row(it)) }
        else if (Glance.carousel && cards.size > 3 && android.animation.ValueAnimator.areAnimatorsEnabled()) {
            // the row twice over, so it goes round without a seam; the copies are not announced
            val inner = row(cards.map { cardView(it) } + cards.map { cardView(it, "again:${it.title}").apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO } })
            drift = CardsDrift(context, inner, (w + gap) * cards.size, drifted) { calm() }.also {
                put(it); it.layoutParams.height = h; it.contentDescription = "cards:moving"; it.start() }
        } else put(row(cards.take(3).map { cardView(it) }))
        if (more) strip.addView(ImageView(context).apply {
            setImageResource(R.drawable.ic_set_chevron); rotation = if (cardsOpen) -90f else 90f; scaleType = ImageView.ScaleType.CENTER
            imageTintList = android.content.res.ColorStateList.valueOf(N9.TEXT_SECONDARY)
            contentDescription = if (cardsOpen) "Fewer cards" else "All cards"; isClickable = true
            setOnClickListener { cardsOpen = !cardsOpen; adapter.notifyItemChanged(0) }
        }, LinearLayout.LayoutParams(dp(72f), dp(28f)))
    }

    /** The page is up, at its top and not being touched: the cards may move. */
    private fun calm(): Boolean {
        if (!isShown || query.isNotEmpty() || list.scrollState != RecyclerView.SCROLL_STATE_IDLE || list.computeVerticalScrollOffset() > dp(4f)) return false
        val r = android.graphics.Rect()
        return hasWindowFocus() && getGlobalVisibleRect(r) && r.width() >= width * 0.98f
    }

    private fun ago(t: Long): String? {
        if (t <= 0) return null
        val m = (System.currentTimeMillis() - t) / 60_000
        return when { m < 1 -> "Now"; m < 60 -> "$m min"; m < 1440 -> "${m / 60} h"; else -> "${m / 1440} d" }
    }
}

/**
 * One row of cards drifting slowly to the left, round and round ([period] px), after the page has been calm for a few
 * seconds. Any touch stops it for as long again, so a card never slides from under the finger; off screen it only looks
 * again once a second.
 */
@SuppressLint("ViewConstructor")
private class CardsDrift(ctx: Context, private val row: View, private val period: Int, var offset: Float, private val calm: () -> Boolean) : FrameLayout(ctx) {
    private val speed = 14 * resources.displayMetrics.density   // px a second
    private var calmSince = 0L
    private var last = 0L
    private var running = false
    private val frame: android.view.Choreographer.FrameCallback = object : android.view.Choreographer.FrameCallback {
        override fun doFrame(ns: Long) {
            if (!running) return
            val now = android.os.SystemClock.uptimeMillis()
            if (!calm()) { calmSince = 0; last = 0; postDelayed(look, 1000); return }
            if (calmSince == 0L) calmSince = now
            if (now - calmSince < WAIT) { postDelayed(look, 500); return }
            if (last > 0) { offset = (offset + (now - last).coerceAtMost(100) * speed / 1000f) % period; row.translationX = -offset }
            last = now
            android.view.Choreographer.getInstance().postFrameCallback(this)
        }
    }
    private val look: Runnable = Runnable { if (running) android.view.Choreographer.getInstance().postFrameCallback(frame) }

    init {
        clipChildren = true
        addView(row, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.MATCH_PARENT, Gravity.START))
        row.translationX = -offset
    }

    // the row is wider than the page
    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        row.measure(MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED), MeasureSpec.makeMeasureSpec(measuredHeight, MeasureSpec.EXACTLY))
    }
    fun start() { if (running) return; running = true; look.run() }
    fun stop() { running = false; removeCallbacks(look); android.view.Choreographer.getInstance().removeFrameCallback(frame) }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); start() }
    override fun onDetachedFromWindow() { super.onDetachedFromWindow(); stop(); calmSince = 0; last = 0 }
    override fun dispatchTouchEvent(e: android.view.MotionEvent): Boolean { calmSince = 0; last = 0; return super.dispatchTouchEvent(e) }

    private companion object { const val WAIT = 5000L }
}

/** A story's picture: the width of the view, 16:9, cropped to fill. */
private class Picture(ctx: Context) : ImageView(ctx) {
    init { scaleType = ScaleType.CENTER_CROP }
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        setMeasuredDimension(width, width * 9 / 16)
    }
}

/** No picture: a colour of the outlet's own (the same each time, as in Glance) with its name. */
private class Tile(private val name: String, private val density: Float) : android.graphics.drawable.Drawable() {
    private val hue = ((name.hashCode() and 0x7fffffff) % 360).toFloat()
    private val bg = android.graphics.Paint()
    private val ink = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xE6FFFFFF.toInt(); typeface = N9.FONT_BOLD; textAlign = android.graphics.Paint.Align.CENTER
    }
    override fun draw(c: android.graphics.Canvas) {
        val b = bounds
        bg.shader = android.graphics.LinearGradient(0f, b.top.toFloat(), b.width().toFloat(), b.bottom.toFloat(),
            android.graphics.Color.HSVToColor(floatArrayOf(hue, 0.55f, 0.55f)),
            android.graphics.Color.HSVToColor(floatArrayOf((hue + 40) % 360, 0.6f, 0.3f)), android.graphics.Shader.TileMode.CLAMP)
        c.drawRect(b, bg)
        ink.textSize = 26 * density
        val label = TextUtils.ellipsize(name, android.text.TextPaint(ink), b.width() - 48 * density, TextUtils.TruncateAt.END).toString()
        c.drawText(label, b.exactCenterX(), b.exactCenterY() - (ink.descent() + ink.ascent()) / 2, ink)
    }
    override fun setAlpha(a: Int) { ink.alpha = a }
    override fun setColorFilter(f: android.graphics.ColorFilter?) {}
    @Deprecated("Deprecated in Java") override fun getOpacity() = android.graphics.PixelFormat.OPAQUE
}

/** Story pictures from the web, kept in memory while the launcher runs. */
private const val GREEN = 0xFF5FD35F.toInt()
private const val RED = 0xFFFF5A4F.toInt()

private object Pictures {
    private val cache = object : android.util.LruCache<String, android.graphics.Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: android.graphics.Bitmap) = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    /** [alpha]: keep transparency (badges and logos); pictures decode smaller without it. */
    fun load(url: String, into: ImageView, meanwhile: android.graphics.drawable.Drawable, alpha: Boolean = false) {
        into.tag = url
        cache.get(url)?.let { into.setImageBitmap(it); return }
        into.setImageDrawable(meanwhile)
        pool.execute {
            val bmp = runCatching {
                val c = java.net.URL(url).openConnection() as java.net.HttpURLConnection
                c.connectTimeout = 10_000; c.readTimeout = 15_000
                try {
                    val bytes = c.inputStream.readBytes()
                    val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
                    var sample = 1
                    while (o.outWidth / (sample * 2) >= 1080) sample *= 2
                    android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply {
                        inSampleSize = sample; inPreferredConfig = if (alpha) android.graphics.Bitmap.Config.ARGB_8888 else android.graphics.Bitmap.Config.RGB_565 })
                } finally { c.disconnect() }
            }.getOrNull() ?: return@execute
            cache.put(url, bmp)
            main.post { if (into.tag == url) into.setImageBitmap(bmp) }
        }
    }
}
