package com.kix.cpp

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.ListView
import android.widget.PopupWindow

class CodeEditor(context: Context) : EditText(context) {
    private var suggestionPopup: PopupWindow? = null
    private var smartEditInProgress = false
    private var previousText = ""
    private var changedStart = 0
    private var changedBefore = 0
    private var changedCount = 0
    private val indentUnit = "    "
    private val bracketPairs = mapOf(
        '(' to ')', '[' to ']', '{' to '}', '"' to '"', '\'' to '\''
    )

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
            InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
        setLineSpacing(dp(3).toFloat(), 1.0f)
        isVerticalScrollBarEnabled = true
        isHorizontalScrollBarEnabled = true
        textDirection = View.TEXT_DIRECTION_LTR
        setTextIsSelectable(true)

        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {
                previousText = s?.toString() ?: ""
                changedStart = start
                changedBefore = count
                changedCount = after
            }

            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit

            override fun afterTextChanged(editable: Editable?) {
                if (smartEditInProgress || editable == null || changedBefore != 0 || changedCount == 0) return
                applySmartEdit(editable)
            }
        })

        setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            if (keyCode == KeyEvent.KEYCODE_TAB) {
                insertIndentOrUnindent(event.isShiftPressed)
                true
            } else false
        }
    }

    private fun applySmartEdit(editable: Editable) {
        val from = changedStart.coerceAtMost(editable.length)
        val to = (changedStart + changedCount).coerceAtMost(editable.length)
        val inserted = editable.subSequence(from, to).toString()
        val cursor = to

        if (inserted == "\n") {
            applyNewlineIndent(editable, cursor)
            return
        }
        if (inserted.length != 1) return

        val typed = inserted[0]
        if (typed in bracketPairs.values && cursor < editable.length && editable[cursor] == typed) {
            smartEditInProgress = true
            try {
                editable.delete(changedStart, cursor)
                setSelection((changedStart + 1).coerceAtMost(editable.length))
            } finally {
                smartEditInProgress = false
            }
            return
        }

        val closing = bracketPairs[typed] ?: return
        if ((typed == '"' || typed == '\'') &&
            changedStart > 0 && editable[changedStart - 1] == '\\') return
        if (cursor < editable.length && editable[cursor] == closing) return

        smartEditInProgress = true
        try {
            editable.insert(cursor, closing.toString())
            setSelection(cursor)
        } finally {
            smartEditInProgress = false
        }
    }

    private fun applyNewlineIndent(editable: Editable, cursor: Int) {
        val oldPrefix = previousText.substring(0, changedStart.coerceAtMost(previousText.length))
        val oldLine = oldPrefix.substringAfterLast('\n')
        val baseIndent = oldLine.takeWhile { it == ' ' || it == '\t' }
        val last = oldLine.trimEnd().lastOrNull()
        val expectedCloser = when (last) {
            '{' -> '}'
            '[' -> ']'
            '(' -> ')'
            else -> null
        }
        val opensBlock = expectedCloser != null
        val innerIndent = if (opensBlock) baseIndent + indentUnit else baseIndent
        val hasMatchingCloserAhead = expectedCloser != null &&
            cursor < editable.length && editable[cursor] == expectedCloser

        smartEditInProgress = true
        try {
            val addition = if (hasMatchingCloserAhead) {
                innerIndent + "\n" + baseIndent
            } else innerIndent
            editable.insert(cursor, addition)
            setSelection((cursor + innerIndent.length).coerceAtMost(editable.length))
        } finally {
            smartEditInProgress = false
        }
    }

    private fun insertIndentOrUnindent(unindent: Boolean) {
        val start = selectionStart.coerceAtLeast(0)
        val end = selectionEnd.coerceAtLeast(start)
        if (start != end) {
            val source = text.toString()
            val firstLine = source.lastIndexOf('\n', (start - 1).coerceAtLeast(0)) + 1
            val lastLineEnd = source.indexOf('\n', end).let { if (it < 0) source.length else it }
            val block = source.substring(firstLine, lastLineEnd)
            val changed = block.split('\n').joinToString("\n") { line ->
                if (unindent) when {
                    line.startsWith(indentUnit) -> line.removePrefix(indentUnit)
                    line.startsWith("\t") -> line.drop(1)
                    else -> line
                } else indentUnit + line
            }
            text.replace(firstLine, lastLineEnd, changed)
            setSelection(firstLine, (firstLine + changed.length).coerceAtMost(text.length))
        } else if (unindent) {
            val lineStart = text.toString().lastIndexOf('\n', (start - 1).coerceAtLeast(0)) + 1
            val currentLine = text.substring(lineStart)
            val remove = when {
                currentLine.startsWith(indentUnit) -> indentUnit.length
                currentLine.startsWith("\t") -> 1
                else -> 0
            }
            if (remove > 0) {
                text.delete(lineStart, lineStart + remove)
                setSelection((start - remove).coerceAtLeast(lineStart))
            }
        } else {
            text.insert(start, indentUnit)
            setSelection(start + indentUnit.length)
        }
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
