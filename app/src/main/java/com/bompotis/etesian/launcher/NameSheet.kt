package com.bompotis.etesian.launcher

import android.app.Dialog
import android.content.Context
import android.view.Gravity
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView

/** Asks for a name (a group of Events): a light panel over the keyboard, as [N9Sheet] and [EventsReply] are. */
object NameSheet {
    fun ask(ctx: Context, title: String, value: String = "", done: (String) -> Unit): Dialog {
        val d = Dialog(ctx, android.R.style.Theme_Translucent_NoTitleBar)
        val field = EditText(ctx).apply {
            setText(value); setSelection(value.length)
            hint = "Name"
            setTextColor(0xFF1A1A1A.toInt()); setHintTextColor(0xFF6E6E6E.toInt())
            textSize = 18f; typeface = N9.FONT; isSingleLine = true
            filters = arrayOf(android.text.InputFilter.LengthFilter(40))
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_EXTRACT_UI
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            contentDescription = title
            background = FieldDrawable(0xFFFFFFFF.toInt(), 0xFFB4B4B8.toInt(), resources.displayMetrics.density)
            setPadding(dp(16f), dp(10f), dp(16f), dp(10f))
        }
        fun save() {
            val name = field.text.toString().trim()
            if (name.isEmpty()) return
            d.dismiss(); done(name)
        }
        field.setOnEditorActionListener { _, _, _ -> save(); true }
        val panel = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFFF4F3F6.toInt()); isClickable = true
            setPadding(ctx.dp(16f), ctx.dp(12f), ctx.dp(16f), ctx.dp(12f))
            addView(TextView(ctx).apply { text = title; setTextColor(0xFF5A5A5A.toInt()); textSize = 15f; typeface = N9.FONT; setPadding(0, 0, 0, ctx.dp(8f)) })
            addView(field)
            addView(LinearLayout(ctx).apply {
                listOf("Cancel" to { d.dismiss() }, "Save" to { save() }).forEachIndexed { i, (label, act) ->
                    addView(N9.editButton(ctx, label, act), LinearLayout.LayoutParams(0, ctx.dp(40f), 1f).apply { if (i > 0) marginStart = ctx.dp(8f) })
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = ctx.dp(12f) })
        }
        d.setContentView(FrameLayout(ctx).apply {
            setOnClickListener { d.dismiss() }
            addView(panel, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
            setOnApplyWindowInsetsListener { v, ins ->
                val b = ins.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.systemBars())
                v.setPadding(0, b.top, 0, b.bottom); ins
            }
        })
        d.window?.apply {
            setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING or WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE)
            setDecorFitsSystemWindows(false)
        }
        d.show(); field.requestFocus()
        return d
    }
}
