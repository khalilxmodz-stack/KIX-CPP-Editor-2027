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

data class CompletionSuggestion(val label: String, val insertText: String = label, val detail: String = "")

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
    private val completionRows = mutableListOf<View>()
    private val completionItems = mutableListOf<CompletionSuggestion>()
    private var completionProvider: ((Int, Int, (List<CompletionSuggestion>) -> Unit) -> Unit)? = null
    private var completionRequestToken = 0
    private var lastProviderQuery = ""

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

    private val cWords = listOf(
        "printf", "fprintf", "sprintf", "snprintf", "scanf", "sscanf", "fopen", "fclose",
        "fread", "fwrite", "fseek", "ftell", "rewind", "puts", "putchar", "getchar",
        "perror", "remove", "rename", "feof", "ferror", "fflush", "qsort", "bsearch",
        "getenv", "system", "malloc", "calloc", "realloc", "free", "memcmp", "memcpy",
        "memmove", "memset", "strlen", "strcmp", "strncmp", "strcpy", "strncpy",
        "strcat", "strncat", "strchr", "strrchr", "strstr", "strtok", "strtol",
        "strtoul", "strtod", "atoi", "atof", "isalpha", "isdigit", "isspace",
        "toupper", "tolower", "abs", "labs", "rand", "srand", "time", "clock",
        "localtime", "gmtime", "strftime", "assert", "setjmp", "longjmp",
        "va_start", "va_arg", "va_end", "stdin", "stdout", "stderr", "EXIT_SUCCESS", "EXIT_FAILURE"
    )

    private val advancedCppWords = """
        string_view deque forward_list unordered_map unordered_set multimap multiset tuple variant optional
        expected span any bitset valarray initializer_list priority_queue stack queue filesystem path chrono
        duration time_point thread jthread mutex recursive_mutex shared_mutex lock_guard unique_lock
        condition_variable future promise atomic atomic_flag unique_ptr shared_ptr weak_ptr make_unique make_shared
        allocator runtime_error logic_error invalid_argument out_of_range length_error system_error numeric_limits
        sort stable_sort partial_sort nth_element binary_search lower_bound upper_bound equal_range
        find find_if find_if_not count count_if copy copy_if transform replace replace_if remove_if
        accumulate reduce inner_product iota all_of any_of none_of for_each generate fill swap clamp
        begin end cbegin cend rbegin rend ssize starts_with ends_with try_emplace insert_or_assign
        stoi stol stoll stoul stoull stof stod stold to_string isalpha isdigit isspace toupper tolower
        sin cos tan asin acos atan atan2 exp log log10 pow sqrt cbrt ceil floor round fmod remainder hypot
        isnan isinf isfinite int8_t int16_t int32_t int64_t uint8_t uint16_t uint32_t uint64_t intptr_t uintptr_t
        ptrdiff_t size_t nullptr_t offsetof alignof decltype typeid dynamic_cast static_cast const_cast reinterpret_cast
        std::string std::string_view std::vector std::array std::map std::set std::unordered_map std::unordered_set
        std::unique_ptr std::shared_ptr std::weak_ptr std::make_unique std::make_shared std::move std::forward
        std::sort std::find std::copy std::transform std::filesystem std::chrono std::thread std::mutex std::optional
        std::variant std::tuple std::pair std::cout std::cin std::cerr std::endl std::ifstream std::ofstream
        std::stringstream std::runtime_error std::numeric_limits
    """.trimIndent().split(Regex("\\s+")).distinct()

    private val advancedRaylibWords = """
        IsWindowReady IsWindowFullscreen IsWindowHidden IsWindowMinimized IsWindowMaximized IsWindowFocused
        IsWindowResized SetWindowState ClearWindowState ToggleFullscreen ToggleBorderlessWindowed
        SetWindowIcon SetWindowTitle SetWindowPosition SetWindowMonitor SetWindowMinSize SetWindowSize
        GetRenderWidth GetRenderHeight GetMonitorCount GetMonitorWidth GetMonitorHeight GetMonitorRefreshRate
        DrawCircleSector DrawCircleSectorLines DrawCircleGradient DrawEllipse DrawEllipseLines DrawRing DrawRingLines
        DrawRectangleGradientEx DrawRectangleRounded DrawRectangleRoundedLines DrawTriangleFan DrawTriangleStrip
        DrawSplineLinear DrawSplineBasis DrawSplineCatmullRom DrawSplineBezier DrawSplineSegmentBezierCubic
        DrawTextPro DrawTextCodepoint DrawTextCodepoints GetGlyphIndex GetGlyphInfo GetGlyphAtlasRec
        LoadFontFromMemory IsFontReady ExportFontAsCode LoadImageRaw LoadImageAnim LoadImageFromMemory
        LoadImageFromTexture LoadImageFromScreen IsImageReady ExportImageAsCode ExportImageToMemory
        GenImageGradientLinear GenImageGradientRadial GenImageChecked GenImageWhiteNoise GenImagePerlinNoise
        ImageCopy ImageFromImage ImageFormat ImageToPOT ImageCrop ImageAlphaCrop ImageAlphaMask ImageBlurGaussian
        ImageKernelConvolution ImageResizeNN ImageResizeCanvas ImageMipmaps ImageDither ImageFlipVertical
        ImageFlipHorizontal ImageRotateCW ImageRotateCCW ImageColorTint ImageColorInvert ImageColorGrayscale
        ImageColorContrast ImageColorBrightness ImageColorReplace LoadTextureCubemap LoadRenderTexture
        IsTextureReady GenTextureMipmaps SetTextureFilter SetTextureWrap DrawTextureNPatch DrawTextureTiled
        LoadModelFromMesh IsModelReady GetModelBoundingBox LoadModelAnimations UpdateModelAnimation
        UnloadModelAnimation GenMeshPoly GenMeshPlane GenMeshCube GenMeshSphere GenMeshCylinder GenMeshCone
        GenMeshTorus GenMeshKnot GenMeshHeightmap GenMeshCubicmap UploadMesh UpdateMeshBuffer DrawMeshInstanced
        ExportMesh LoadMaterials LoadMaterialDefault IsMaterialReady SetMaterialTexture SetModelMaterialShader
        LoadShaderFromMemory IsShaderReady GetShaderLocationAttrib SetShaderValueV SetShaderValueMatrix
        SetShaderValueTexture LoadShaderCodepoints LoadWaveFromMemory IsWaveReady LoadSoundFromWave
        LoadSoundAlias IsSoundReady UpdateSound UnloadSoundAlias ExportWave PlaySoundMulti StopSoundMulti
        LoadMusicStreamFromMemory IsMusicReady GetMusicTimeLength GetMusicTimePlayed
        IsGamepadAvailable GetGamepadName IsGamepadButtonPressed IsGamepadButtonDown GetGamepadButtonPressed
        GetGamepadAxisCount GetGamepadAxisMovement SetGamepadMappings IsMouseButtonUp GetMouseWheelMoveV
        SetMouseOffset SetMouseScale GetMouseCursor IsCursorHidden IsCursorOnScreen IsFileDropped LoadDroppedFiles
        GetTouchPointId GetTouchPointCount GetGestureHoldDuration GetGestureDragVector GetGesturePinchVector
        SetGesturesEnabled SetTraceLogLevel SetTraceLogCallback MemAlloc MemRealloc MemFree TakeScreenshot
        LoadDirectoryFiles LoadDirectoryFilesEx UnloadDirectoryFiles ChangeDirectory GetWorkingDirectory
        GetApplicationDirectory FileExists DirectoryExists IsFileExtension GetFileLength GetFileModTime
        LoadFileData UnloadFileData SaveFileData LoadFileText UnloadFileText SaveFileText
        TextureCubemap RenderTexture2D Matrix Quaternion Transform Wave AudioStream
        MATERIAL_MAP_ALBEDO MATERIAL_MAP_METALNESS MATERIAL_MAP_NORMAL MATERIAL_MAP_ROUGHNESS
        MATERIAL_MAP_OCCLUSION MATERIAL_MAP_EMISSION MATERIAL_MAP_HEIGHT MATERIAL_MAP_CUBEMAP
        BLEND_ALPHA BLEND_ADDITIVE BLEND_MULTIPLIED CAMERA_CUSTOM CAMERA_FREE CAMERA_ORBITAL
        CAMERA_FIRST_PERSON CAMERA_THIRD_PERSON SHADER_LOC_VERTEX_POSITION SHADER_LOC_VERTEX_TEXCOORD01
        SHADER_LOC_VERTEX_NORMAL SHADER_LOC_VERTEX_COLOR SHADER_LOC_MATRIX_MVP SHADER_LOC_MATRIX_VIEW
        SHADER_LOC_MATRIX_PROJECTION SHADER_LOC_MATRIX_MODEL SHADER_LOC_MATRIX_NORMAL
    """.trimIndent().split(Regex("\\s+")).distinct()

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

    fun setCompletionProvider(provider: ((Int, Int, (List<CompletionSuggestion>) -> Unit) -> Unit)?) {
        completionProvider = provider
        lastProviderQuery = ""
        completionRequestToken++
        post { updateCompletionPopup() }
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

    private fun isInsideCommentOrString(source: String, cursor: Int): Boolean {
        var lineComment = false
        var blockComment = false
        var quote: Char? = null
        var escaped = false
        var index = 0
        val limit = cursor.coerceIn(0, source.length)
        while (index < limit) {
            val ch = source[index]
            val next = if (index + 1 < limit) source[index + 1] else '\u0000'
            if (lineComment) {
                if (ch == '\n') lineComment = false
                index++
                continue
            }
            if (blockComment) {
                if (ch == '*' && next == '/') {
                    blockComment = false
                    index += 2
                } else index++
                continue
            }
            if (quote != null) {
                if (escaped) escaped = false
                else if (ch == '\\') escaped = true
                else if (ch == quote) quote = null
                index++
                continue
            }
            if (ch == '/' && next == '/') {
                lineComment = true
                index += 2
            } else if (ch == '/' && next == '*') {
                blockComment = true
                index += 2
            } else if (ch == '"' || ch == '\'') {
                quote = ch
                index++
            } else index++
        }
        return lineComment || blockComment || quote != null
    }

    private fun projectCompletions(source: String): List<CompletionSuggestion> {
        val found = LinkedHashMap<String, CompletionSuggestion>()
        fun add(name: String, detail: String) {
            if (name.length > 1 && name.matches(Regex("[A-Za-z_][A-Za-z0-9_]*")) && !found.containsKey(name)) {
                found[name] = CompletionSuggestion(name, name, detail)
            }
        }
        Regex("\\b(?:class|struct|enum(?:\\s+class)?|namespace|concept|typedef)\\s+([A-Za-z_]\\w*)")
            .findAll(source).forEach { add(it.groupValues[1], "Project type") }
        Regex("(?m)^\\s*#\\s*define\\s+([A-Za-z_]\\w*)")
            .findAll(source).forEach { add(it.groupValues[1], "Project macro") }
        Regex("\\b(?:[A-Za-z_][A-Za-z0-9_:<>*&\\s]*\\s+)\\b([A-Za-z_]\\w*)\\s*\\([^;{}]*\\)\\s*(?:const\\s*)?(?:noexcept\\s*)?(?:\\{|;)")
            .findAll(source).forEach { add(it.groupValues[1], "Project function") }
        Regex("\\b(?:auto|int|float|double|bool|char|short|long|string|Vector[234]|[A-Z][A-Za-z0-9_]*)\\s+([A-Za-z_]\\w*)\\s*(?:[=;,)\\[])")
            .findAll(source).forEach { add(it.groupValues[1], "Project variable") }
        return found.values.toList()
    }

    private fun localCompletions(source: String, prefix: String, linePrefix: String): List<CompletionSuggestion> {
        val raylib = source.contains("raylib.h", ignoreCase = true) ||
            source.contains("InitWindow(") || source.contains("BeginDrawing(")
        val includeContext = linePrefix.contains("#include") &&
            (linePrefix.contains("<") || linePrefix.contains("\""))
        val all = LinkedHashMap<String, CompletionSuggestion>()
        fun add(item: CompletionSuggestion) {
            if (!all.containsKey(item.label)) all[item.label] = item
        }

        projectCompletions(source).forEach(::add)
        Regex("\\b[A-Za-z_][A-Za-z0-9_]*\\b").findAll(source).forEach {
            add(CompletionSuggestion(it.value, it.value, "Project symbol"))
        }

        val builtins = when {
            includeContext -> listOf(
                "iostream", "iomanip", "fstream", "sstream", "string", "vector", "array", "algorithm",
                "cmath", "math.h", "stdio.h", "stdlib.h", "stdint.h", "memory", "map", "set",
                "unordered_map", "unordered_set", "utility", "chrono", "thread", "filesystem", "cstdint"
            )
            raylib -> cppCompletions + advancedCppWords + cWords + raylibCompletions + advancedRaylibWords
            else -> cppCompletions + advancedCppWords + cWords
        }
        builtins.forEach {
            val detail = when {
                includeContext -> "Header"
                raylib && (it in raylibCompletions || it in advancedRaylibWords) -> "Raylib"
                it.startsWith("std::") -> "C++ standard"
                else -> "C/C++"
            }
            add(CompletionSuggestion(it, it, detail))
        }

        val scopeContext = linePrefix.trimEnd().endsWith("::")
        val memberContext = linePrefix.trimEnd().endsWith(".") || linePrefix.trimEnd().endsWith("->")
        return all.values.asSequence()
            .filter { prefix.isEmpty() || it.label.startsWith(prefix, ignoreCase = true) }
            .filter { prefix.isEmpty() || it.label.length > prefix.length }
            .sortedWith(
                compareBy<CompletionSuggestion>(
                    {
                        when {
                            includeContext && it.detail == "Header" -> 0
                            raylib && it.detail == "Raylib" -> 0
                            scopeContext && it.label.startsWith("std::") -> 0
                            memberContext && it.detail == "Project function" -> 0
                            it.detail == "Project function" -> 1
                            it.detail == "Project type" -> 2
                            it.detail == "Project variable" -> 3
                            it.detail == "Project macro" -> 4
                            it.detail == "C++ standard" -> 5
                            else -> 6
                        }
                    },
                    { if (it.label.equals(prefix, ignoreCase = true)) 0 else 1 },
                    { it.label.length },
                    { it.label.lowercase() }
                )
            )
            .take(12)
            .toList()
    }

    private fun updateCompletionPopup() {
        if (!hasFocus() || !isAttachedToWindow || selectionStart < 0 ||
            selectionStart != selectionEnd
        ) {
            completionRequestToken++
            lastProviderQuery = ""
            hideCompletionPopup()
            return
        }

        val source = text.toString()
        val cursor = selectionStart.coerceIn(0, source.length)
        val beforeCursor = source.substring(0, cursor)
        val lineStart = beforeCursor.lastIndexOf('\n') + 1
        val linePrefix = beforeCursor.substring(lineStart)
        if (isInsideCommentOrString(source, cursor)) {
            completionRequestToken++
            lastProviderQuery = ""
            hideCompletionPopup()
            return
        }

        val prefix = Regex("[A-Za-z_][A-Za-z0-9_]*$").find(beforeCursor)?.value.orEmpty()
        val triggered = linePrefix.endsWith(".") || linePrefix.endsWith("->") || linePrefix.endsWith("::")
        if (prefix.length < 2 && !triggered) {
            completionRequestToken++
            lastProviderQuery = ""
            hideCompletionPopup()
            return
        }

        val replaceStart = cursor - prefix.length
        val local = localCompletions(source, prefix, linePrefix)
        if (local.isNotEmpty()) showCompletionPopup(local, replaceStart, cursor)
        else hideCompletionPopup()

        val provider = completionProvider ?: return
        val line = beforeCursor.count { it == '\n' }
        val character = cursor - lineStart
        val queryKey = "$line:$character:$prefix:" + source.hashCode()
        if (lastProviderQuery == queryKey) return
        lastProviderQuery = queryKey
        val token = ++completionRequestToken
        provider(line, character) { remote ->
            post {
                if (token != completionRequestToken || !hasFocus() ||
                    selectionStart != cursor || selectionEnd != cursor
                ) return@post
                if (text.toString().hashCode() != source.hashCode()) return@post
                val merged = LinkedHashMap<String, CompletionSuggestion>()
                remote.forEach { item ->
                    if (item.label.isNotBlank() &&
                        (prefix.isEmpty() || item.label.startsWith(prefix, ignoreCase = true)) &&
                        !merged.containsKey(item.label)
                    ) merged[item.label] = item
                }
                local.forEach { item -> if (!merged.containsKey(item.label)) merged[item.label] = item }
                val combined = merged.values.take(12)
                if (combined.isNotEmpty()) showCompletionPopup(combined, replaceStart, cursor)
            }
        }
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
        val suggestion = completionItems.getOrNull(completionIndex) ?: run {
            hideCompletionPopup()
            return
        }
        val start = completionReplaceStart.coerceIn(0, text.length)
        val end = completionReplaceEnd.coerceIn(start, text.length)
        text.replace(start, end, suggestion.insertText)
        setSelection((start + suggestion.insertText.length).coerceAtMost(text.length))
        hideCompletionPopup()
        lastProviderQuery = ""
    }

    private fun showCompletionPopup(suggestions: List<CompletionSuggestion>, replaceStart: Int, cursor: Int) {
        val items = suggestions.distinctBy { it.label.lowercase() }.take(12)
        if (items.isEmpty()) {
            hideCompletionPopup()
            return
        }
        val content = completionContent ?: createCompletionPopupContent().also {
            completionContent = it
        }
        content.removeAllViews()

        val backgroundColor = if (vimCompletionTheme) Color.rgb(30, 30, 30) else Color.rgb(29, 36, 48)
        val foregroundColor = if (vimCompletionTheme) Color.rgb(220, 220, 220) else Color.rgb(221, 229, 240)
        val detailColor = if (vimCompletionTheme) Color.rgb(135, 155, 175) else Color.rgb(145, 169, 196)
        val borderColor = if (vimCompletionTheme) Color.rgb(90, 90, 90) else Color.rgb(55, 75, 100)

        completionReplaceStart = replaceStart.coerceIn(0, text.length)
        completionReplaceEnd = cursor.coerceIn(completionReplaceStart, text.length)
        completionIndex = completionIndex.coerceIn(0, items.lastIndex)
        completionRows.clear()
        completionItems.clear()
        completionItems.addAll(items)

        items.forEachIndexed { index, suggestion ->
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(9), 0, dp(8), 0)
                minHeight = dp(34)
                setOnClickListener {
                    completionIndex = index
                    acceptCompletion()
                }
            }
            row.addView(TextView(context).apply {
                text = suggestion.label
                textSize = 12f
                typeface = Typeface.MONOSPACE
                setTextColor(foregroundColor)
                maxLines = 1
            }, LinearLayout.LayoutParams(0, dp(34), 1f))
            if (suggestion.detail.isNotBlank()) {
                row.addView(TextView(context).apply {
                    text = suggestion.detail
                    textSize = 9f
                    setTextColor(detailColor)
                    maxLines = 1
                })
            }
            completionRows.add(row)
            content.addView(row, LinearLayout.LayoutParams(-1, dp(34)))
        }
        refreshCompletionSelection()

        val popup = completionPopup ?: PopupWindow(
            content,
            dp(252),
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
        val popupHeight = dp(34 * items.size + 4)
        val top = if (height - caretY < popupHeight) {
            (caretY - popupHeight).coerceAtLeast(0)
        } else caretY
        val x = (paddingLeft + textLayout.getPrimaryHorizontal(safeCursor).toInt())
            .coerceIn(0, (width - dp(252)).coerceAtLeast(0))

        try {
            if (popup.isShowing) {
                popup.update(this, x, top - height, dp(252), ViewGroup.LayoutParams.WRAP_CONTENT)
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
        completionRequestToken++
        completionRows.clear()
        completionItems.clear()
        super.onDetachedFromWindow()
    }

    fun insertTab() {
        requestFocus()
        insertIndentOrUnindent(false)
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
