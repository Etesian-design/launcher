package com.bompotis.etesian.launcher

import android.app.Activity
import android.content.ComponentName
import android.content.Intent
import android.content.pm.LauncherActivityInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.MediaStore
import android.text.Editable
import android.text.TextWatcher
import android.util.Base64
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.ByteArrayOutputStream

/**
 * The grid's edit mode → tap an application: its name and its icon in the grid, each with Reset. The icon is one of
 * an installed icon pack's (any pack, not only the chosen one) or a picture from the phone (the system's photo
 * picker). Kept by [AppRepository.setCustom]; the grid reads them when it shows again. Always the launcher's own page.
 * Opened from an icon on a Home view it also has that icon's own swipe up and swipe down there ([HomePane.Item]).
 */
class AppEditActivity : Activity() {
    companion object {
        const val EXTRA_COMPONENT = "component"
        /** Opened from an icon on a Home view ([HomePanePage]): the view's variant and the icon's id there. */
        const val EXTRA_PANE = "pane"
        const val EXTRA_ITEM = "item"
        private const val REQ_PICTURE = 1
        /** A picture is kept at this size (the largest icon is 70dp), as a JPEG: the tile shape cuts its corners. */
        private const val PICTURE_PX = 192
    }

    private lateinit var key: String
    private var info: LauncherActivityInfo? = null
    private val original get() = info?.label?.toString().orEmpty()
    private lateinit var content: FrameLayout
    private var name: EditText? = null
    /** Showing a pack's icons (Back returns to the page). */
    private var choosing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Back.on(this) { back() }
        window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(N9.BACKGROUND))
        key = intent.getStringExtra(EXTRA_COMPONENT).orEmpty()
        val cn = ComponentName.unflattenFromString(key)
        info = cn?.let { c -> runCatching { AppRepository.activities(this).firstOrNull { it.componentName == c } }.getOrNull() }
        if (info == null) { finish(); return }
        content = FrameLayout(this)
        content.setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout()
                or android.view.WindowInsets.Type.ime())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom); insets
        }
        setContentView(content)
        showPage()
    }

    override fun onResume() {
        super.onResume()
        if (SystemToolbar.available(this)) SystemToolbar(this).set(back = true, items = emptyList(), style = "dark") { id -> if (id == "back") back() }
    }

    override fun onPause() { commitName(); super.onPause() }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = back()

    private fun back() { if (choosing) showPage() else { commitName(); finish() } }

    private fun custom() = AppRepository.custom(this)

    private val pane get() = intent.getIntExtra(EXTRA_PANE, -1)
    /** The icon on a Home view this page was opened from, as it is stored now. */
    private fun paneItem() = intent.getStringExtra(EXTRA_ITEM)?.takeIf { pane >= 0 }
        ?.let { HomePane.load(this, pane).item(it) }?.takeIf { it.kind == HomePane.Kind.APP }

    /** The name field's text becomes the name; empty, or the application's own, is no custom name. */
    private fun commitName() {
        val field = name ?: return
        val now = AppTweaks.withName(custom(), key, field.text.toString(), original)
        if (now != custom()) AppRepository.setCustom(this, now)
    }

    private fun setIcon(icon: String?) {
        commitName()
        AppRepository.setCustom(this, AppTweaks.withIcon(custom(), key, icon))
        showPage()
    }

    private fun iconBitmap(): Bitmap? {
        val px = dp(Prefs.ICON_SIZE_MAX.toFloat())
        return IconFactory.custom(this, AppTweaks.icon(custom(), key), px)
            ?: info?.let { runCatching { IconFactory.render(it.getIcon(resources.displayMetrics.densityDpi), px, it.componentName) }.getOrNull() }
    }

    // ---------------------------------------------------------------- the page

    private fun row(title: String, summary: String, enabled: Boolean = true, tap: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(N9.ROW_MIN_DP)
        setPadding(0, dp(8f), 0, dp(8f))
        addView(N9.rowTitle(context, title))
        addView(N9.rowSummary(context, summary))
        contentDescription = title
        alpha = if (enabled) 1f else 0.5f
        if (enabled) setOnClickListener { tap() }
    }

    private fun reset(label: String, tap: () -> Unit) = LinearLayout(this).apply {
        setPadding(0, dp(10f), 0, dp(6f))
        addView(N9.editButton(context, "Reset", tap).apply { contentDescription = label },
            LinearLayout.LayoutParams(dp(N9.EDIT_BUTTON_W), dp(N9.EDIT_BUTTON_H)))
    }

    private fun showPage() {
        choosing = false
        val c = custom()[key]
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16f), dp(4f), dp(16f), dp(16f)) }

        body.addView(N9.header(this, "Name"))
        val field = EditText(this).apply {
            setText(AppTweaks.label(custom(), key, original))
            hint = original
            setHintTextColor(N9.TEXT_SECONDARY); setTextColor(N9.TEXT); textSize = 17f; typeface = N9.FONT
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density)
            contentDescription = "Name"
            setOnEditorActionListener { v, _, _ ->
                commitName()
                getSystemService(InputMethodManager::class.java).hideSoftInputFromWindow(v.windowToken, 0)
                v.clearFocus()
                showPage()
                true
            }
        }
        name = field
        body.addView(field)
        if (c?.name != null) {
            body.addView(N9.note(this, "The application's own name is $original."))
            body.addView(reset("Reset name") {
                AppRepository.setCustom(this, AppTweaks.withName(custom(), key, null, original))
                name = null
                showPage()
            })
        }

        body.addView(N9.header(this, "Icon"))
        body.addView(ImageView(this).apply { setImageBitmap(iconBitmap()); contentDescription = "Icon" },
            LinearLayout.LayoutParams(dp(Prefs.ICON_SIZE_MAX.toFloat()), dp(Prefs.ICON_SIZE_MAX.toFloat())).apply { topMargin = dp(4f); bottomMargin = dp(8f) })
        val packs = IconPacks.installed(this)
        body.addView(row("Choose from an icon pack",
            if (packs.isEmpty()) "No icon pack is installed" else packs.joinToString(", ") { it.second }, enabled = packs.isNotEmpty()) {
            if (packs.size == 1) showPack(packs[0].first, packs[0].second)
            else N9Sheet.show(this, packs.map { (pkg, label) -> N9Sheet.Item(label) { showPack(pkg, label) } }, title = "Icon pack", label = "Icon packs")
        })
        body.addView(row("Choose a picture", "A picture from the phone, cut to the icon shape") { pickPicture() })
        if (c?.icon != null) body.addView(reset("Reset icon") { setIcon(null) })

        paneItem()?.let { item ->
            body.addView(N9.header(this, "Swipes on this icon"))
            body.addView(N9.note(this, "On the Home view it is on. A tap still opens the application."))
            for (d in HomePane.Dir.entries) body.addView(row(d.title, HomeTargetPicker.title(this, item.swipe(d))) {
                commitName()
                HomeTargetPicker.show(this, "$original: ${d.title.lowercase()}", "Swipe") { t ->
                    HomePane.save(this, pane, HomePane.load(this, pane).withSwipe(item.id, d, t))
                    name = null
                    showPage()
                }
            })
        }

        content.removeAllViews()
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.pageTitle(context, original))
            addView(ScrollView(context).apply { addView(body) }, LinearLayout.LayoutParams(-1, 0, 1f))
            // The name field does not take the keyboard up by itself when the page opens.
            isFocusableInTouchMode = true
        })
    }

    // ---------------------------------------------------------------- an icon pack's icons

    private fun showPack(pkg: String, label: String) {
        commitName()
        name = null
        val pack = IconPacks.read(this, pkg)
        val all = pack?.names.orEmpty()
        if (pack == null || all.isEmpty()) {
            android.widget.Toast.makeText(this, "$label has no icons to choose from", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        choosing = true
        // The pack's own icons for this application first, then every icon by name.
        val own = pack.items.filterKeys { it.substringBefore('/') == key.substringBefore('/') }.values.distinct()
        var shown = own + (all - own.toSet())
        val columns = 5
        val list = RecyclerView(this)
        class Holder(val icon: ImageView) : RecyclerView.ViewHolder(icon)
        val adapter = object : RecyclerView.Adapter<Holder>() {
            override fun getItemCount() = shown.size
            override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Holder {
                val side = (parent.width - parent.paddingLeft - parent.paddingRight) / columns
                val h = Holder(ImageView(parent.context).apply {
                    layoutParams = RecyclerView.LayoutParams(side, side)
                    val pad = ((side - dp(48f)) / 2).coerceAtLeast(dp(4f)); setPadding(pad, pad, pad, pad)
                })
                h.icon.setOnClickListener { shown.getOrNull(h.bindingAdapterPosition)?.let { setIcon(AppTweaks.packIcon(pkg, it)) } }
                return h
            }
            override fun onBindViewHolder(h: Holder, position: Int) {
                h.icon.setImageDrawable(pack.drawable(shown[position]))
                h.icon.contentDescription = "icon:${shown[position]}"
            }
        }
        list.layoutManager = GridLayoutManager(this, columns)
        list.adapter = adapter
        val search = EditText(this).apply {
            hint = "Search icons"
            setHintTextColor(N9.TEXT_SECONDARY); setTextColor(N9.TEXT); textSize = 17f; typeface = N9.FONT
            isSingleLine = true
            imeOptions = EditorInfo.IME_ACTION_SEARCH or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            setPadding(dp(18f), dp(10f), dp(18f), dp(10f))
            background = FieldDrawable(0xFF262626.toInt(), 0xFF393839.toInt(), resources.displayMetrics.density)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                @android.annotation.SuppressLint("NotifyDataSetChanged")
                override fun afterTextChanged(e: Editable?) {
                    val q = e?.toString().orEmpty().trim().lowercase().replace(' ', '_')
                    shown = if (q.isEmpty()) own + (all - own.toSet()) else all.filter { q in it.lowercase() }
                    adapter.notifyDataSetChanged()
                }
            })
        }
        content.removeAllViews()
        content.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(N9.pageTitle(context, label))
            addView(search, LinearLayout.LayoutParams(-1, -2).apply { setMargins(dp(14f), dp(12f), dp(14f), dp(8f)) })
            addView(list, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = dp(8f); marginEnd = dp(8f) })
            isFocusableInTouchMode = true
        })
    }

    // ---------------------------------------------------------------- a picture

    private fun pickPicture() {
        commitName()
        // The system's photo picker (no permission asked); before Android 13, the documents picker.
        val pick = if (Build.VERSION.SDK_INT >= 33) Intent(MediaStore.ACTION_PICK_IMAGES).setType("image/*")
            else Intent(Intent.ACTION_GET_CONTENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*")
        @Suppress("DEPRECATION")
        runCatching { startActivityForResult(pick, REQ_PICTURE) }
            .onFailure { android.widget.Toast.makeText(this, "No picture picker on this phone", android.widget.Toast.LENGTH_SHORT).show() }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(requestCode, resultCode, data)
        val uri = data?.data
        if (requestCode != REQ_PICTURE || resultCode != RESULT_OK || uri == null) return
        Thread {
            val icon = picture(uri)
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                if (icon == null) android.widget.Toast.makeText(this, "Couldn't use that picture", android.widget.Toast.LENGTH_SHORT).show()
                else setIcon(icon)
            }
        }.start()
    }

    /** The picture's middle square, small, as an [AppTweaks.imageIcon]. */
    private fun picture(uri: Uri): String? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (minOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= PICTURE_PX) sample *= 2
        val src = contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        }!!
        val side = minOf(src.width, src.height)
        val crop = Bitmap.createBitmap(src, (src.width - side) / 2, (src.height - side) / 2, side, side)
        val out = ByteArrayOutputStream()
        Bitmap.createScaledBitmap(crop, PICTURE_PX, PICTURE_PX, true).compress(Bitmap.CompressFormat.JPEG, 90, out)
        AppTweaks.imageIcon(Base64.encodeToString(out.toByteArray(), Base64.NO_WRAP))
    }.getOrNull()
}
