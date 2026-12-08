package com.kix.cpp

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.PopupWindow

class CodeEditor(context: Context) : EditText(context) {
    private var suggestionPopup: PopupWindow? = null

    init {
        setTextColor(Color.rgb(221, 229, 240))
        setHintTextColor(Color.rgb(104, 117, 137))
        setBackgroundColor(Color.TRANSPARENT)
        typeface = Typeface.MONOSPACE
        textSize = 14f
        gravity = Gravity.TOP or Gravity.START
        setPadding(dp(12), dp(12), dp(18), dp(24))
        setHorizontallyScrolling(true)
        inputType = InputType.TYPE_CLASS_TEXT or
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS or
            InputType.TYPE_TEXT_FLAG_AUTO_CORRECT
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setLineSpacing(dp(3).toFloat(), 1.0f)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        textDirection = View.TEXT_DIRECTION_LTR
    }

    fun showSuggestions(items: List<String>, onSelected: (String) -> Unit) {
        suggestionPopup?.dismiss()
        if (items.isEmpty() || !isShown) return
        val list = ListView(context).apply {
            divider = ColorDrawable(Color.rgb(47, 58, 75))
            dividerHeight = dp(1)
            background = ColorDrawable(Color.rgb(29, 37, 51))
            adapter = ArrayAdapter(context, android.R.layout.simple_list_item_1, items)
            setOnItemClickListener { _, _, position, _ ->
                val selected = items.getOrNull(position) ?: return@setOnItemClickListener
                suggestionPopup?.dismiss()
                onSelected(selected)
            }
        }
        val height = (items.size * dp(44)).coerceAtMost(dp(240))
        val popup = PopupWindow(list, dp(260), height, true).apply {
            setBackgroundDrawable(ColorDrawable(Color.rgb(29, 37, 51)))
            isOutsideTouchable = true
            elevation = dp(8).toFloat()
        }
        suggestionPopup = popup
        val cursor = selectionStart.coerceAtLeast(0)
        val line = layout?.getLineForOffset(cursor) ?: 0
        val y = (layout?.getLineBottom(line) ?: 0) + paddingTop - scrollY
        popup.showAsDropDown(this, dp(4), y.coerceAtLeast(0))
    }

    fun dismissSuggestions() {
        suggestionPopup?.dismiss()
        suggestionPopup = null
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
