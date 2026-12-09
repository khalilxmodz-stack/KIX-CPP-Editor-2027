package com.kix.cpp

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView

class CodeEditor(context: Context) : EditText(context) {
    private var smartEditInProgress = false
    private var previousText = ""
    private var changedStart = 0
    private var changedBefore = 0
    private var changedCount = 0
    private val indentUnit = "    "
    private val bracketPairs = mapOf(
        '(' to ')', '[' to ']', '{' to '}', '"' to '"', '\'' to '\''
    )

    private var completionPopup: PopupWindow? = null
    private var completionContent: LinearLayout? = null
    private var vimCompletionTheme = true
    private var completionIndex = 0
    private var completionReplaceStart = 0
    private var completionReplaceEnd = 0
    private val completionRows = mutableListOf<TextView>()

    private val cppCompletions = listOf(
        "alignas", "alignof", "auto", "bool", "break", "case", "catch", "char",
        "class", "const", "constexpr", "continue", "default", "delete", "do",
        "double", "else", "enum", "explicit", "extern", "false", "float", "for",
        "friend", "if", "inline", "int", "long", "namespace", "new", "noexcept",
        "nullptr", "private", "protected", "public", "return", "short", "signed",
        "sizeof", "static", "struct", "switch", "template", "this", "throw",
        "true", "try", "typedef", "typename", "union", "unsigned", "using",
        "virtual", "void", "volatile", "while", "std", "string", "vector",
        "array", "map", "set", "pair", "unique_ptr", "shared_ptr", "optional",
        "cout", "cin", "cerr", "endl", "printf", "scanf", "main", "include",
        "iostream", "iomanip", "fstream", "sstream", "memory", "algorithm",
        "strlen", "malloc", "free", "size_t", "uint32_t", "int32_t"
    )

    private val raylibCompletions = listOf(
        "InitWindow", "CloseWindow", "WindowShouldClose", "SetTargetFPS", "GetFPS",
        "GetFrameTime", "GetTime", "BeginDrawing", "EndDrawing", "ClearBackground",
        "DrawPixel", "DrawLine", "DrawCircle", "DrawCircleLines", "DrawRectangle",
        "DrawRectangleLines", "DrawTriangle", "DrawPoly", "DrawText", "MeasureText",
        "LoadTexture", "LoadTextureFromImage", "UnloadTexture", "DrawTexture",
        "DrawTextureEx", "DrawTexturePro", "LoadImage", "UnloadImage", "GenImageColor",
        "LoadFont", "LoadFontEx", "DrawTextEx", "UnloadFont", "IsKeyDown", "IsKeyPressed",
        "IsKeyReleased", "GetMousePosition", "IsMouseButtonDown", "IsMouseButtonPressed",
        "SetMousePosition", "Vector2", "Vector3", "Vector4", "Rectangle", "Color",
        "Camera2D", "Camera3D", "Camera", "Texture2D", "Image", "Font", "Mesh",
        "Model", "Material", "Shader", "RenderTexture2D", "Sound", "Music",
        "LoadSound", "PlaySound", "StopSound", "UnloadSound", "LoadMusicStream",
        "PlayMusicStream", "UpdateMusicStream", "SetMusicVolume", "SetSoundVolume",
        "BeginMode2D", "EndMode2D", "BeginMode3D", "EndMode3D", "UpdateCamera",
        "UpdateCameraPro", "GetRandomValue", "Fade", "WHITE", "BLACK", "RAYWHITE",
        "RED", "GREEN", "BLUE", "YELLOW", "SKYBLUE", "DARKGRAY", "LIGHTGRAY",
        "MOUSE_BUTTON_LEFT", "KEY_SPACE", "KEY_ESCAPE", "FLAG_WINDOW_RESIZABLE",
        "FLAG_VSYNC_HINT", "CAMERA_PERSPECTIVE", "CAMERA_ORTHOGRAPHIC"
    )

    init {
        setTextColor(Color.rgb(212, 212, 212))
        setHintTextColor(Color.rgb(135, 135, 135))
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
                if (editable != null && !smartEditInProgress &&
                    changedBefore == 0 && changedCount > 0
                ) {
                    applySmartEdit(editable)
                }
                post { updateCompletionPopup() }
            }
        })

        setOnFocusChangeListener { _, focused ->
            if (focused) post { updateCompletionPopup() } else hideCompletionPopup()
        }

        setOnKeyListener { _, keyCode, event ->
            if (event.action != KeyEvent.ACTION_DOWN) return@setOnKeyListener false
            when {
                completionPopup?.isShowing == true && keyCode == KeyEvent.KEYCODE_DPAD_DOWN -> {
                    moveCompletionSelection(1)
                    true
                }
                completionPopup?.isShowing == true && keyCode == KeyEvent.KEYCODE_DPAD_UP -> {
                    moveCompletionSelection(-1)
                    true
                }
                completionPopup?.isShowing == true &&
                    (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_TAB) -> {
                    acceptCompletion()
                    true
                }
                keyCode == KeyEvent.KEYCODE_TAB -> {
                    insertIndentOrUnindent(event.isShiftPressed)
                    true
                }
                else -> false
            }
        }
    }

    fun setVimCompletionTheme(enabled: Boolean) {
        vimCompletionTheme = enabled
        hideCompletionPopup()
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
            changedStart > 0 && editable[changedStart - 1] == '\\'
        ) return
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
        val innerIndent = if (expectedCloser != null) baseIndent + indentUnit else baseIndent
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

    private fun updateCompletionPopup() {
        if (!hasFocus() || !isAttachedToWindow || selectionStart < 0 ||
            selectionStart != selectionEnd
        ) {
            hideCompletionPopup()
            return
        }

        val source = text.toString()
        val cursor = selectionStart.coerceIn(0, source.length)
        val beforeCursor = source.substring(0, cursor)
        val linePrefix = beforeCursor.substringAfterLast('\n')
        if (linePrefix.contains("//") ||
            linePrefix.count { it == '"' } % 2 == 1 ||
            linePrefix.count { it == '\'' } % 2 == 1
        ) {
            hideCompletionPopup()
            return
        }

        val prefix = Regex("[A-Za-z_][A-Za-z0-9_]*$").find(beforeCursor)?.value
        if (prefix == null || prefix.length < 2) {
            hideCompletionPopup()
            return
        }

        val documentWords = Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b")
            .findAll(source)
            .map { it.value }
            .toList()
        val isRaylibDocument = source.contains("raylib.h") ||
            source.contains("raylib::") || source.contains("InitWindow(")
        val libraryWords = if (isRaylibDocument) cppCompletions + raylibCompletions else cppCompletions
        val suggestions = (documentWords + libraryWords)
            .asSequence()
            .filter { it.startsWith(prefix, ignoreCase = true) && !it.equals(prefix, ignoreCase = true) }
            .distinct()
            .sortedWith(
                compareBy<String>(
                    { if (isRaylibDocument && it in raylibCompletions) 0 else 1 },
                    { it.length },
                    { it.lowercase() }
                )
            )
            .take(8)
            .toList()

        if (suggestions.isEmpty()) {
            hideCompletionPopup()
            return
        }
        showCompletionPopup(suggestions, cursor - prefix.length, cursor)
    }

    private fun moveCompletionSelection(delta: Int) {
        if (completionRows.isEmpty()) return
        completionIndex = (completionIndex + delta).coerceIn(0, completionRows.lastIndex)
        refreshCompletionSelection()
    }

    private fun refreshCompletionSelection() {
        completionRows.forEachIndexed { index, row ->
            row.setBackgroundColor(
                if (index == completionIndex) Color.rgb(54, 86, 125) else Color.TRANSPARENT
            )
        }
    }

    private fun acceptCompletion() {
        if (completionRows.isEmpty()) {
            hideCompletionPopup()
            return
        }
        val suggestion = completionRows.getOrNull(completionIndex)?.text?.toString() ?: return
        text.replace(completionReplaceStart, completionReplaceEnd, suggestion)
        setSelection((completionReplaceStart + suggestion.length).coerceAtMost(text.length))
        hideCompletionPopup()
    }

    private fun showCompletionPopup(suggestions: List<String>, replaceStart: Int, cursor: Int) {
        val content = completionContent ?: createCompletionPopupContent().also {
            completionContent = it
        }
        content.removeAllViews()

        val backgroundColor = if (vimCompletionTheme) Color.rgb(30, 30, 30) else Color.rgb(29, 36, 48)
        val foregroundColor = if (vimCompletionTheme) Color.rgb(220, 220, 220) else Color.rgb(221, 229, 240)
        val borderColor = if (vimCompletionTheme) Color.rgb(90, 90, 90) else Color.rgb(55, 75, 100)

        completionReplaceStart = replaceStart
        completionReplaceEnd = cursor
        completionIndex = completionIndex.coerceIn(0, suggestions.lastIndex)
        completionRows.clear()
        suggestions.forEachIndexed { index, suggestion ->
            val row = TextView(context).apply {
                text = suggestion
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(foregroundColor)
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(10), 0, dp(8), 0)
                minHeight = dp(31)
                setOnClickListener {
                    completionIndex = index
                    acceptCompletion()
                }
            }
            completionRows.add(row)
            content.addView(row, LinearLayout.LayoutParams(-1, dp(31)))
        }
        refreshCompletionSelection()

        val popup = completionPopup ?: PopupWindow(
            content,
            dp(204),
            ViewGroup.LayoutParams.WRAP_CONTENT,
            false
        ).also {
            it.isTouchable = true
            it.isFocusable = false
            it.isOutsideTouchable = false
            it.inputMethodMode = PopupWindow.INPUT_METHOD_NOT_NEEDED
            it.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
            it.elevation = dp(7).toFloat()
            completionPopup = it
        }

        popup.setBackgroundDrawable(GradientDrawable().apply {
            setColor(backgroundColor)
            cornerRadius = dp(5).toFloat()
            setStroke(dp(1), borderColor)
        })

        val textLayout = layout ?: return
        val safeCursor = cursor.coerceIn(0, text.length)
        val line = textLayout.getLineForOffset(safeCursor)
        val caretY = (textLayout.getLineBottom(line) - scrollY).coerceAtLeast(0)
        val popupHeight = dp(31 * suggestions.size + 4)
        val top = if (height - caretY < popupHeight) {
            (caretY - popupHeight).coerceAtLeast(0)
        } else caretY
        val x = (paddingLeft + textLayout.getPrimaryHorizontal(safeCursor).toInt())
            .coerceIn(0, (width - dp(204)).coerceAtLeast(0))

        try {
            if (popup.isShowing) {
                popup.update(this, x, top - height, dp(204), ViewGroup.LayoutParams.WRAP_CONTENT)
            } else {
                popup.showAsDropDown(this, x, top - height)
            }
        } catch (_: Exception) {
            hideCompletionPopup()
        }
    }

    private fun createCompletionPopupContent(): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(2))
            setBackgroundColor(Color.TRANSPARENT)
        }

    private fun hideCompletionPopup() {
        completionPopup?.dismiss()
    }

    override fun onSelectionChanged(selStart: Int, selEnd: Int) {
        super.onSelectionChanged(selStart, selEnd)
        if (isAttachedToWindow) post { updateCompletionPopup() }
    }

    override fun onDetachedFromWindow() {
        hideCompletionPopup()
        completionPopup = null
        completionContent = null
        completionRows.clear()
        super.onDetachedFromWindow()
    }

    fun insertTab() {
        requestFocus()
        insertIndentOrUnindent(false)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
