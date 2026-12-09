package com.kix.cpp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.provider.DocumentsContract
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.app.ProgressDialog
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import java.io.File
import java.util.concurrent.Executors

class MainActivity : Activity() {
    private lateinit var tools: ToolchainManager
    private lateinit var editor: CodeEditor
    private lateinit var gutter: TextView
    private lateinit var status: TextView
    private lateinit var terminalPanel: LinearLayout
    private lateinit var terminalOutput: TextView
    private lateinit var terminalInput: EditText
    private lateinit var fileLabel: TextView
    private lateinit var tabsStrip: LinearLayout
    private lateinit var problemsPanel: LinearLayout
    private lateinit var problemsOutput: TextView
    private val openTabs = mutableListOf<String>()
    private val openTabBuffers = mutableMapOf<String, String>()
    private val installGameCode = 1010
    private var pendingGameInstall: File? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val highlighter = SyntaxHighlighter()
    private var projectRoot: File? = null
    private var currentUri: Uri? = null
    private var currentName = "main.cpp"
    private var outputBinary: File? = null
    private var clangdClient: ClangdClient? = null
    private var textVersion = 1
    private var suppressChanges = false
    private var highlightRunnable: Runnable? = null
    private var pendingToolName = ""
    private var selectedTheme = "Dark"
    private var editorFontSizeSp = 14f

    private val chooseOpen = 1001
    private val chooseSave = 1002
    private val chooseCompiler = 1003
    private val chooseClangd = 1004
    private val chooseCmake = 1005
    private val chooseNinja = 1006
    private val chooseGdb = 1007
    private val chooseRaylibSdk = 1008
    private val chooseToolchainBundle = 1009
    private val chooseClangFolder = 1011
    private val chooseClangArchive = 1012

    companion object {
        init { System.loadLibrary("kix_engine") }
    }

    private external fun nativeEngineInfo(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tools = ToolchainManager(this)
        val uiPreferences = getSharedPreferences("kix-editor-ui", MODE_PRIVATE)
        selectedTheme = uiPreferences.getString("editor_theme", "Vim") ?: "Dark"
        if (selectedTheme !in setOf("Vim", "Dark", "Midnight", "Blue", "Light")) selectedTheme = "Dark"
        editorFontSizeSp = uiPreferences.getFloat("editor_font_size_sp", 14f).coerceIn(10f, 30f)
        projectRoot = File(tools.projectDirectory, "Workspace").apply { mkdirs() }
        window.statusBarColor = uiColor(Color.rgb(16, 20, 29))
        window.navigationBarColor = uiColor(Color.rgb(16, 20, 29))
        buildInterface()
        setEditorText(
            "#include <iostream>\n\nint main() {\n    std::cout << \"Hello from KIX C++ Editor!\\n\";\n    return 0;\n}\n"
        )
        status.text = tools.summary()
        appendTerminal("KIX C++ Editor 0.2.0\n")
        appendTerminal(nativeEngineInfo() + "\n")
        appendTerminal("Workspace: " + activeProject().absolutePath + "\n")
        appendTerminal("Auto indentation, smart brackets and Tab indentation are enabled.\n")
        if (tools.hasImportedArm32Ndk()) {
            appendTerminal("Saved ARM32 Clang/NDK r30 detected. It is available offline; no re-import is needed.\n")
        }
        startClangdIfAvailable()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(uiColor(Color.rgb(15, 19, 27)))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            setBackgroundColor(uiColor(Color.rgb(24, 29, 39)))
        }
        header.addView(TextView(this).apply {
            text = "KIX  /  C++"
            setTextColor(uiColor(Color.rgb(231, 239, 250)))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(toolButton("Import Clang") { chooseClangArchive() })
        header.addView(toolButton("▶ RUN") { runCurrentCode() }.apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(uiColor(Color.rgb(27, 112, 190))))
            contentDescription = "Compile and run the current project"
        })
        root.addView(header)

        val toolbarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(uiColor(Color.rgb(31, 37, 49)))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(7), dp(5), dp(7), dp(5))
        }
        toolbar.addView(toolButton("New File") { createNewFile() })
        toolbar.addView(toolButton("New Folder") { createNewFolder() })
        toolbar.addView(toolButton("Open") { showWorkspaceFilePicker() })
        toolbar.addView(toolButton("Save") { saveDocument() })
        toolbar.addView(toolButton("Settings") { showSettings() })
        toolbar.addView(toolButton("Build") { buildCurrentProject() })
        toolbar.addView(toolButton("Tab") { editor.insertTab() })
        toolbar.addView(toolButton("Install APK") { installBuiltApk() })
        toolbar.addView(toolButton("Debug") { debugBinary() })
        toolbar.addView(toolButton("Terminal") { toggleTerminal() })
        toolbar.addView(toolButton("Problems") { showProblems() })
        toolbar.addView(toolButton("Toolchain") { showToolchainMenu() })
        toolbar.addView(toolButton("Raylib") { showRaylibMenu() })
        toolbarScroll.addView(toolbar)
        root.addView(toolbarScroll)

        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(uiColor(Color.rgb(21, 26, 36)))
        }
        tabsStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(5), dp(4), dp(5), dp(4))
        }
        tabsScroll.addView(tabsStrip)
        root.addView(tabsScroll, LinearLayout.LayoutParams(-1, dp(42)))

        fileLabel = TextView(this).apply {
            text = currentName
            textSize = 11f
            setTextColor(uiColor(Color.rgb(151, 166, 188)))
            setPadding(dp(12), dp(6), dp(10), dp(6))
            setBackgroundColor(uiColor(Color.rgb(18, 23, 32)))
        }
        root.addView(fileLabel)

        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(uiColor(Color.rgb(15, 19, 27)))
        }

        val editorArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(uiColor(Color.rgb(15, 19, 27)))
        }
        gutter = TextView(this).apply {
            text = "1"
            textSize = editorFontSizeSp
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.END
            setTextColor(uiColor(Color.rgb(91, 105, 129)))
            setPadding(dp(8), dp(12), dp(8), dp(24))
            setBackgroundColor(uiColor(Color.rgb(19, 24, 34)))
        }
        editorArea.addView(gutter, LinearLayout.LayoutParams(dp(38), -1))
        editor = CodeEditor(this)
        editor.setVimCompletionTheme(selectedTheme == "Vim")
        editor.textSize = editorFontSizeSp
        editor.setTextColor(uiColor(Color.rgb(221, 229, 240)))
        editor.setHintTextColor(uiColor(Color.rgb(104, 117, 137)))
        editor.hint = "Start writing C++…"
        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressChanges || s == null) return
                openTabBuffers[currentName] = s.toString()
                scheduleHighlight()
                updateLineNumbers()
                scheduleLanguageServerChange()
            }
        })
        editorArea.addView(editor, LinearLayout.LayoutParams(0, -1, 1f))
        workspace.addView(editorArea, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(workspace, LinearLayout.LayoutParams(-1, 0, 1f))

        terminalPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(uiColor(Color.rgb(18, 23, 32)))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        terminalPanel.addView(TextView(this).apply {
            text = "TERMINAL  ·  PROJECT DIRECTORY"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(uiColor(Color.rgb(111, 179, 255)))
        })
        val terminalScroll = ScrollView(this)
        terminalOutput = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(uiColor(Color.rgb(190, 201, 219)))
            setPadding(0, dp(6), 0, dp(6))
        }
        terminalScroll.addView(terminalOutput)
        terminalPanel.addView(terminalScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val commandRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        terminalInput = EditText(this).apply {
            setSingleLine(true)
            textSize = 12f
            typeface = Typeface.MONOSPACE
            setTextColor(uiColor(Color.rgb(221, 229, 240)))
            setHintTextColor(Color.GRAY)
            hint = "Enter shell command…"
            setBackgroundColor(uiColor(Color.rgb(31, 39, 52)))
            setPadding(dp(8), 0, dp(8), 0)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    executeTerminalCommand()
                    true
                } else false
            }
        }
        commandRow.addView(terminalInput, LinearLayout.LayoutParams(0, dp(40), 1f))
        commandRow.addView(toolButton("Send") { executeTerminalCommand() })
        terminalPanel.addView(commandRow)
        root.addView(terminalPanel, LinearLayout.LayoutParams(-1, dp(176)))

        problemsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(uiColor(Color.rgb(18, 23, 32)))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        problemsPanel.addView(TextView(this).apply {
            text = "PROBLEMS"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(uiColor(Color.rgb(235, 174, 95)))
        })
        problemsOutput = TextView(this).apply {
            text = "No problems detected."
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(uiColor(Color.rgb(190, 201, 219)))
            setPadding(0, dp(7), 0, 0)
        }
        problemsPanel.addView(ScrollView(this).apply {
            addView(problemsOutput)
        }, LinearLayout.LayoutParams(-1, dp(105)))
        root.addView(problemsPanel)

        status = TextView(this).apply {
            textSize = 10f
            setTextColor(uiColor(Color.rgb(228, 237, 250)))
            setPadding(dp(12), dp(7), dp(8), dp(7))
            setBackgroundColor(uiColor(Color.rgb(43, 91, 145)))
        }
        root.addView(status)
        setContentView(root)
        refreshTabs()
    }

    private fun refreshTabs() {
        if (!::tabsStrip.isInitialized) return
        tabsStrip.removeAllViews()
        openTabs.toList().forEach { tab ->
            val active = tab == currentName
            val tabView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(if (active) uiColor(Color.rgb(39, 47, 62)) else Color.TRANSPARENT)
            }
            tabView.addView(TextView(this).apply {
                text = (if (active) "● " else "  ") + tab.substringAfterLast("/")
                textSize = 11f
                setTextColor(if (active) uiColor(Color.rgb(229, 239, 254)) else uiColor(Color.rgb(144, 157, 179)))
                setPadding(dp(11), dp(8), dp(5), dp(8))
                setOnClickListener { activateTab(tab) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tabView.addView(TextView(this).apply {
                text = "×"
                textSize = 17f
                setTextColor(uiColor(Color.rgb(144, 157, 179)))
                setPadding(dp(5), dp(5), dp(10), dp(5))
                setOnClickListener { closeTab(tab) }
            })
            val params = LinearLayout.LayoutParams(-2, -1)
            params.marginEnd = dp(3)
            tabsStrip.addView(tabView, params)
        }
    }

    private fun activateTab(tab: String) {
        if (tab == currentName) return
        val buffer = openTabBuffers[tab]
        if (buffer != null) {
            currentUri = null
            currentName = tab
            fileLabel.text = tab
            setEditorText(buffer)
            refreshTabs()
            startClangdIfAvailable()
            return
        }
        val file = File(activeProject(), tab)
        if (file.isFile) openProjectFile(file)
    }

    private fun closeTab(tab: String) {
        if (openTabs.size <= 1) {
            setStatus("Keep at least one editor tab open")
            return
        }
        openTabs.remove(tab)
        openTabBuffers.remove(tab)
        if (tab == currentName && openTabs.isNotEmpty()) {
            activateTab(openTabs.last())
        } else {
            refreshTabs()
        }
    }

    private fun showProblems() {
        terminalPanel.visibility = View.GONE
        problemsPanel.visibility = if (problemsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    private fun updateProblems(output: String) {
        if (!::problemsOutput.isInitialized) return
        val lines = output.lineSequence()
            .filter { it.contains(": error:") || it.contains(": warning:") || it.contains(" error:") || it.contains(" warning:") }
            .take(40)
            .toList()
        problemsOutput.text = if (lines.isEmpty()) "No compiler errors or warnings." else lines.joinToString("\n")
        if (lines.isNotEmpty()) {
            problemsPanel.visibility = View.VISIBLE
            terminalPanel.visibility = View.GONE
        }
    }

    private fun toolButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(uiColor(Color.rgb(224, 235, 249)))
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(uiColor(Color.rgb(44, 60, 82))))
            setPadding(dp(9), 0, dp(9), 0)
            minHeight = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { action() }
            val params = LinearLayout.LayoutParams(-2, dp(40))
            params.marginEnd = dp(6)
            layoutParams = params
        }

    private fun showSettings() {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(12), dp(22), dp(4))
        }
        val fontLabel = TextView(this).apply {
            text = "Code text size: ${editorFontSizeSp.toInt()} sp"
            textSize = 14f
            setTextColor(uiColor(Color.rgb(231, 239, 250)))
        }
        content.addView(fontLabel)
        val fontSeek = SeekBar(this).apply {
            max = 20
            progress = (editorFontSizeSp.toInt() - 10).coerceIn(0, 20)
        }
        fontSeek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                editorFontSizeSp = (10 + progress).toFloat()
                editor.textSize = editorFontSizeSp
                gutter.textSize = editorFontSizeSp
                fontLabel.text = "Code text size: ${editorFontSizeSp.toInt()} sp"
            }
            override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar?) {
                getSharedPreferences("kix-editor-ui", MODE_PRIVATE).edit()
                    .putFloat("editor_font_size_sp", editorFontSizeSp).apply()
            }
        })
        content.addView(fontSeek, LinearLayout.LayoutParams(-1, dp(48)))
        content.addView(toolButton("Theme: ${selectedTheme}") { showThemePicker() })
        content.addView(TextView(this).apply {
            text = "Changes are saved automatically."
            textSize = 11f
            setTextColor(uiColor(Color.rgb(151, 166, 188)))
            setPadding(0, dp(8), 0, 0)
        })
        AlertDialog.Builder(this)
            .setTitle("Editor settings")
            .setView(content)
            .setPositiveButton("Done", null)
            .show()
    }

    private fun showThemePicker() {
        val themes = arrayOf("Vim", "Dark", "Midnight", "Blue", "Light")
        val selected = themes.indexOf(selectedTheme).coerceAtLeast(0)
        AlertDialog.Builder(this)
            .setTitle("Choose theme")
            .setSingleChoiceItems(themes, selected) { dialog, which ->
                val source = editor.text.toString()
                val cursor = editor.selectionStart.coerceIn(0, source.length)
                selectedTheme = themes[which]
                getSharedPreferences("kix-editor-ui", MODE_PRIVATE).edit()
                    .putString("editor_theme", selectedTheme).apply()
                dialog.dismiss()
                rebuildInterface(source, cursor)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun rebuildInterface(source: String, cursor: Int) {
        val terminalText = if (::terminalOutput.isInitialized) terminalOutput.text.toString() else ""
        val statusText = if (::status.isInitialized) status.text.toString() else ""
        val labelText = if (::fileLabel.isInitialized) fileLabel.text.toString() else currentName
        buildInterface()
        fileLabel.text = labelText
        setEditorText(source)
        editor.setSelection(cursor.coerceIn(0, editor.text.length))
        terminalOutput.text = terminalText
        status.text = statusText
        startClangdIfAvailable()
    }

    private fun uiColor(color: Int): Int {
        if (selectedTheme == "Vim") {
            return when (color) {
                Color.rgb(16, 20, 29) -> Color.rgb(16, 16, 16)
                Color.rgb(15, 19, 27) -> Color.rgb(24, 24, 24)
                Color.rgb(24, 29, 39) -> Color.rgb(35, 35, 35)
                Color.rgb(31, 37, 49) -> Color.rgb(42, 42, 42)
                Color.rgb(21, 26, 36) -> Color.rgb(30, 30, 30)
                Color.rgb(18, 23, 32) -> Color.rgb(32, 32, 32)
                Color.rgb(19, 24, 34) -> Color.rgb(18, 18, 18)
                Color.rgb(44, 60, 82) -> Color.rgb(55, 55, 55)
                Color.rgb(27, 112, 190) -> Color.rgb(75, 120, 75)
                Color.rgb(221, 229, 240) -> Color.rgb(212, 212, 212)
                Color.rgb(231, 239, 250) -> Color.rgb(238, 238, 238)
                Color.rgb(224, 235, 249) -> Color.rgb(220, 220, 220)
                Color.rgb(151, 166, 188) -> Color.rgb(135, 135, 135)
                Color.rgb(111, 179, 255) -> Color.rgb(135, 175, 215)
                Color.rgb(91, 105, 129) -> Color.rgb(105, 105, 105)
                Color.rgb(104, 117, 137) -> Color.rgb(135, 135, 135)
                Color.rgb(190, 201, 219) -> Color.rgb(200, 200, 200)
                Color.rgb(142, 158, 180) -> Color.rgb(150, 150, 150)
                else -> color
            }
        }
        if (selectedTheme == "Dark") return color
        if (selectedTheme == "Light") {
            return when (color) {
                Color.rgb(16, 20, 29) -> Color.rgb(241, 245, 251)
                Color.rgb(15, 19, 27) -> Color.rgb(247, 249, 253)
                Color.rgb(24, 29, 39) -> Color.rgb(232, 238, 247)
                Color.rgb(27, 112, 190) -> Color.rgb(24, 105, 184)
                Color.rgb(31, 37, 49) -> Color.rgb(222, 230, 241)
                Color.rgb(21, 26, 36) -> Color.rgb(235, 240, 248)
                Color.rgb(151, 166, 188) -> Color.rgb(77, 92, 115)
                Color.rgb(18, 23, 32) -> Color.rgb(242, 245, 250)
                Color.rgb(142, 158, 180) -> Color.rgb(81, 96, 118)
                Color.rgb(206, 218, 235) -> Color.rgb(42, 58, 80)
                Color.rgb(47, 61, 80) -> Color.rgb(160, 177, 199)
                Color.rgb(91, 105, 129) -> Color.rgb(92, 107, 131)
                Color.rgb(19, 24, 34) -> Color.rgb(229, 235, 243)
                Color.rgb(111, 179, 255) -> Color.rgb(25, 103, 181)
                Color.rgb(190, 201, 219) -> Color.rgb(50, 64, 86)
                Color.rgb(31, 39, 52) -> Color.rgb(224, 231, 241)
                Color.rgb(235, 174, 95) -> Color.rgb(155, 91, 24)
                Color.rgb(228, 237, 250) -> Color.rgb(31, 49, 73)
                Color.rgb(43, 91, 145) -> Color.rgb(36, 105, 173)
                Color.rgb(121, 137, 160) -> Color.rgb(106, 120, 142)
                Color.rgb(137, 191, 255) -> Color.rgb(25, 103, 184)
                Color.rgb(212, 179, 126) -> Color.rgb(137, 91, 34)
                Color.rgb(183, 194, 212) -> Color.rgb(55, 69, 91)
                Color.rgb(39, 47, 62) -> Color.rgb(215, 225, 239)
                Color.rgb(229, 239, 254) -> Color.rgb(29, 50, 75)
                Color.rgb(144, 157, 179) -> Color.rgb(88, 102, 125)
                Color.rgb(224, 235, 249) -> Color.rgb(29, 50, 75)
                Color.rgb(44, 60, 82) -> Color.rgb(41, 62, 93)
                Color.rgb(221, 229, 240) -> Color.rgb(35, 51, 73)
                Color.rgb(104, 117, 137) -> Color.rgb(105, 119, 142)
                else -> color
            }
        }
        return when (color) {
            Color.rgb(16, 20, 29) -> if (selectedTheme == "Midnight") Color.rgb(5, 11, 22) else Color.rgb(7, 18, 34)
            Color.rgb(15, 19, 27) -> if (selectedTheme == "Midnight") Color.rgb(7, 12, 23) else Color.rgb(8, 20, 38)
            Color.rgb(24, 29, 39) -> if (selectedTheme == "Midnight") Color.rgb(14, 22, 37) else Color.rgb(13, 31, 55)
            Color.rgb(27, 112, 190) -> if (selectedTheme == "Midnight") Color.rgb(35, 115, 196) else Color.rgb(35, 137, 222)
            Color.rgb(31, 37, 49) -> if (selectedTheme == "Midnight") Color.rgb(16, 25, 42) else Color.rgb(17, 40, 70)
            Color.rgb(21, 26, 36) -> if (selectedTheme == "Midnight") Color.rgb(11, 18, 32) else Color.rgb(10, 25, 46)
            Color.rgb(18, 23, 32) -> if (selectedTheme == "Midnight") Color.rgb(10, 17, 30) else Color.rgb(9, 24, 44)
            Color.rgb(19, 24, 34) -> if (selectedTheme == "Midnight") Color.rgb(12, 20, 35) else Color.rgb(11, 28, 50)
            Color.rgb(39, 47, 62) -> if (selectedTheme == "Midnight") Color.rgb(22, 34, 55) else Color.rgb(22, 52, 88)
            Color.rgb(47, 61, 80) -> if (selectedTheme == "Midnight") Color.rgb(36, 53, 79) else Color.rgb(31, 73, 111)
            Color.rgb(43, 91, 145) -> if (selectedTheme == "Midnight") Color.rgb(24, 69, 117) else Color.rgb(22, 88, 151)
            Color.rgb(44, 60, 82) -> if (selectedTheme == "Midnight") Color.rgb(31, 51, 78) else Color.rgb(22, 60, 100)
            else -> color
        }
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun activeProject(): File =
        projectRoot ?: File(tools.projectDirectory, "Workspace").apply {
            mkdirs()
            projectRoot = this
        }

    private fun setEditorText(value: String) {
        suppressChanges = true
        editor.setText(value)
        editor.setSelection(editor.text.length)
        suppressChanges = false
        openTabBuffers[currentName] = value
        highlighter.apply(editor.text, selectedTheme)
        updateLineNumbers()
        if (!openTabs.contains(currentName)) openTabs.add(currentName)
        refreshTabs()
    }

    private fun scheduleHighlight() {
        highlightRunnable?.let(mainHandler::removeCallbacks)
        val task = Runnable { highlighter.apply(editor.text, selectedTheme) }
        highlightRunnable = task
        mainHandler.postDelayed(task, 100)
    }

    private fun updateLineNumbers() {
        val count = editor.text.toString().count { it == '\n' } + 1
        gutter.text = (1..count).joinToString("\n")
    }

    private fun scheduleLanguageServerChange() {
        val client = clangdClient ?: return
        val uri = editorFileUri()
        val content = editor.text.toString()
        val version = ++textVersion
        mainHandler.postDelayed({ client.changeDocument(uri, version, content) }, 250)
    }
    private fun safeFileName(name: String): String {
        val cleaned = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return cleaned.ifBlank { "main.cpp" }
    }

    private fun editorFile(): File {
        val root = activeProject().canonicalFile
        val relativePath = currentName.replace('\\', '/')
        require(
            relativePath.isNotBlank() &&
            !relativePath.startsWith("/") &&
            relativePath.split('/').none { it.isBlank() || it == ".." }
        ) { "Invalid project-relative file path" }

        val selected = File(root, relativePath).canonicalFile
        require(selected.path.startsWith(root.path + File.separator)) {
            "Editor file is outside the active project"
        }
        selected.parentFile?.mkdirs()
        return selected
    }
    private fun editorFileUri(): String = editorFile().toURI().toString()

    private fun writeProjectCopy(content: String): File {
        val file = editorFile()
        file.parentFile?.mkdirs()
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun openProjectFile(file: File) {
        try {
            val root = activeProject().canonicalFile
            val selected = file.canonicalFile
            require(selected.path.startsWith(root.path + File.separator)) { "File is outside the active project" }
            val relativeName = selected.relativeTo(root).invariantSeparatorsPath
            val content = openTabBuffers[relativeName] ?: selected.readText(Charsets.UTF_8)
            currentUri = null
            currentName = relativeName
            fileLabel.text = currentName
            if (!openTabs.contains(currentName)) openTabs.add(currentName)
            refreshTabs()
            setEditorText(content)
            startClangdIfAvailable()
            setStatus("Opened $currentName")
        } catch (error: Exception) {
            setStatus("Open failed: ${error.message}")
        }
    }

    private fun createNewFolder() {
        val input = EditText(this).apply {
            hint = "Folder name"
            setSingleLine(true)
        }
        AlertDialog.Builder(this)
            .setTitle("Create folder")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank() || name == "." || name == ".." ||
                    name.contains('/') || name.contains('\\') || name.contains(':')) {
                    setStatus("Invalid folder name")
                    return@setPositiveButton
                }
                val root = activeProject().canonicalFile
                val folder = File(root, name).canonicalFile
                if (!folder.path.startsWith(root.path + File.separator)) {
                    setStatus("Invalid project folder")
                    return@setPositiveButton
                }
                if (folder.exists()) {
                    setStatus("A file or folder with that name already exists")
                    return@setPositiveButton
                }
                if (folder.mkdirs()) setStatus("Created folder " + name)
                else setStatus("Could not create folder")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun createNewFile() {
        val input = EditText(this).apply {
            hint = "main.cpp"
            setSingleLine(true)
            setText("main.cpp")
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Create source file")
            .setView(input)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank() || name.contains("..") || name.startsWith("/") ||
                    name.contains('\\') || name.contains(':')) {
                    setStatus("Invalid file name")
                    return@setPositiveButton
                }
                val file = File(activeProject(), name)
                if (!file.canonicalPath.startsWith(activeProject().canonicalPath + File.separator)) {
                    setStatus("Invalid project path")
                    return@setPositiveButton
                }
                if (file.exists()) {
                    setStatus("File already exists. Use Open to select it.")
                    return@setPositiveButton
                }
                file.parentFile?.mkdirs()
                file.writeText("", Charsets.UTF_8)
                currentUri = null
                currentName = name
                fileLabel.text = name
                if (!openTabs.contains(currentName)) openTabs.add(currentName)
                refreshTabs()
                setEditorText("")
                startClangdIfAvailable()
                setStatus("Created $name")
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun copyAssetsRecursively(assetPath: String, destination: File) {
        val children = assets.list(assetPath) ?: emptyArray()
        if (children.isNotEmpty()) {
            destination.mkdirs()
            children.forEach { child -> copyAssetsRecursively("$assetPath/$child", File(destination, child)) }
        } else {
            destination.parentFile?.mkdirs()
            assets.open(assetPath).use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun createRaylibProject(is3D: Boolean) {
        val projectName = if (is3D) "Raylib3DStarter" else "Raylib2DStarter"
        val root = File(tools.projectDirectory, projectName)
        val source = File(root, "app/src/main/cpp/main.cpp")
        if (source.isFile) {
            if (
                File(tools.raylibDirectory, "include/raylib.h").isFile &&
                !File(root, "raylib-sdk/include/raylib.h").isFile
            ) {
                copyDirectory(tools.raylibDirectory, File(root, "raylib-sdk"))
            }
            projectRoot = root
            currentUri = null
            currentName = "app/src/main/cpp/main.cpp"
            fileLabel.text = "$projectName/$currentName"
            openProjectFile(source)
            return
        }

        copyAssetsRecursively("templates/raylib-android", root)
        val sourceAsset = if (is3D) "templates/raylib-android/main-3d.cpp" else "templates/raylib-android/main-2d.cpp"
        source.parentFile?.mkdirs()
        assets.open(sourceAsset).use { input ->
            source.outputStream().use { output -> input.copyTo(output) }
        }
        if (File(tools.raylibDirectory, "include/raylib.h").isFile) {
            copyDirectory(tools.raylibDirectory, File(root, "raylib-sdk"))
            setStatus("Raylib SDK copied into $projectName")
        } else {
            appendTerminal("Raylib SDK not installed. Import the SDK ZIP in Toolchain to compile this project.\n")
            setStatus("$projectName created — Raylib SDK missing")
        }
        projectRoot = root
        currentUri = null
        currentName = "app/src/main/cpp/main.cpp"
        fileLabel.text = "$projectName/$currentName"
        setEditorText(source.readText(Charsets.UTF_8))
        startClangdIfAvailable()
    }

    private fun copyDirectory(source: File, destination: File) {
        if (source.isDirectory) {
            destination.mkdirs()
            source.listFiles()?.forEach { child -> copyDirectory(child, File(destination, child.name)) }
        } else {
            destination.parentFile?.mkdirs()
            source.inputStream().use { input ->
                destination.outputStream().use { output -> input.copyTo(output) }
            }
        }
    }

    private fun showWorkspaceFilePicker(directory: File = activeProject()) {
        val root = activeProject().canonicalFile
        val current = try {
            directory.canonicalFile
        } catch (_: Exception) {
            setStatus("Cannot open this workspace folder")
            return
        }
        if (current.path != root.path && !current.path.startsWith(root.path + File.separator)) {
            setStatus("Folder is outside the active workspace")
            return
        }

        val ignored = setOf(".git", ".gradle", ".idea", ".kix-build", "build", ".cxx")
        val children = current.listFiles()
            ?.filter { it.name != ".DS_Store" && !(it.isDirectory && it.name in ignored) }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            ?: emptyList()
        val entries = mutableListOf<File>()
        val labels = mutableListOf<String>()
        if (current != root) {
            current.parentFile?.let {
                entries.add(it)
                labels.add("↑  ..")
            }
        }
        children.forEach { child ->
            entries.add(child)
            labels.add((if (child.isDirectory) "▸  " else "•  ") + child.name)
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(if (current == root) "Workspace" else current.name)
            .setNeutralButton("From device") { _, _ -> openDocument() }
            .setNegativeButton("Close", null)
        if (entries.isEmpty()) {
            dialog.setMessage("This folder is empty.")
        } else {
            dialog.setItems(labels.toTypedArray()) { _, which ->
                val selected = entries[which]
                if (selected.isDirectory) showWorkspaceFilePicker(selected)
                else openProjectFile(selected)
            }
        }
        dialog.show()
    }

    private fun openDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, chooseOpen)
    }

    private fun saveDocument() {
        try {
            val content = editor.text.toString()
            val saved = writeProjectCopy(content)
            openTabBuffers[currentName] = content
            currentUri?.let { writeToUri(it) }
            setStatus("Saved " + saved.relativeTo(activeProject()).invariantSeparatorsPath)
        } catch (error: Exception) {
            setStatus("Save failed: " + (error.message ?: "unknown error"))
            appendTerminal("Save failed: " + (error.message ?: "unknown error") + "\n")
        }
    }
    private fun writeToUri(uri: Uri) {
        try {
            contentResolver.openOutputStream(uri, "wt")?.use { output ->
                output.write(editor.text.toString().toByteArray(Charsets.UTF_8))
            } ?: throw IllegalStateException("Cannot open destination")
            setStatus("Saved $currentName")
        } catch (error: Exception) {
            setStatus("Save failed: ${error.message}")
            appendTerminal("Save failed: ${error.message}\n")
        }
    }

    private fun openUri(uri: Uri) {
        try {
            val content = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                ?: throw IllegalStateException("Cannot open selected file")
            currentUri = uri
            currentName = queryDisplayName(uri) ?: "source.cpp"
            fileLabel.text = currentName
            setEditorText(content)
            writeProjectCopy(content)
            startClangdIfAvailable()
            setStatus("Opened $currentName")
        } catch (error: Exception) {
            setStatus("Open failed: ${error.message}")
        }
    }

    private fun queryDisplayName(uri: Uri): String? =
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor -> if (cursor.moveToFirst()) cursor.getString(0) else null }

    private fun buildCurrentProject() {
        val root = activeProject()
        ensureRequiredTools(root) { buildCurrentProjectReady(root) }
    }

    private fun buildCurrentProjectReady(root: File) {
        if (File(root, "CMakeLists.txt").isFile) {
            buildWithCmake(root)
        } else if (File(root, "app/src/main/cpp/CMakeLists.txt").isFile) {
            buildRaylibAndroidProject(root)
        } else buildSingleCppFile()
    }

    private fun buildWithCmake(root: File, runAfterBuild: Boolean = false) {
        val cmake = tools.cmake()
        if (cmake == null) {
            showTerminalMessage("CMake executable is missing. Import an Android-compatible cmake binary in Toolchain.\n")
            setStatus("CMake missing")
            return
        }
        toggleTerminal(true)
        val outputDirectory = File(root, ".kix-build")
        val configure = mutableListOf(
            cmake.absolutePath, "-S", root.absolutePath, "-B", outputDirectory.absolutePath,
            "-DCMAKE_BUILD_TYPE=Debug", "-DCMAKE_EXPORT_COMPILE_COMMANDS=ON"
        )
        if (tools.ninja() != null) configure.addAll(1, listOf("-G", "Ninja"))
        setStatus("Configuring CMake project…")
        worker.execute {
            try {
                val config = executeProcess(configure, root)
                mainHandler.post { appendTerminal(config.output) }
                if (config.exitCode != 0) {
                    mainHandler.post { setStatus("CMake configure failed (${config.exitCode})") }
                    return@execute
                }
                mainHandler.post { startClangdIfAvailable() }
                val built = executeProcess(
                    listOf(cmake.absolutePath, "--build", outputDirectory.absolutePath, "--config", "Debug"),
                    root
                )
                mainHandler.post {
                    appendTerminal(built.output)
                    updateProblems(built.output)
                    outputBinary = outputDirectory.walkTopDown()
                        .firstOrNull { it.isFile && it.canExecute() && !it.name.endsWith(".so") && !it.name.endsWith(".a") }
                    setStatus(if (built.exitCode == 0) "CMake build succeeded" else "CMake build failed (${built.exitCode})")
                    if (built.exitCode == 0 && runAfterBuild) runBinary()
                }
            } catch (error: Exception) {
                mainHandler.post {
                    appendTerminal("CMake error: ${error.message}\n")
                    setStatus("CMake failed")
                }
            }
        }
    }

    private fun buildRaylibAndroidProject(root: File) {
        val sdk = tools.raylibDirectory
        if (!File(sdk, "include/raylib.h").isFile) {
            showTerminalMessage("Raylib SDK is not imported. Open Toolchain → Import Raylib SDK first.\n")
            setStatus("Raylib SDK missing")
            return
        }
        if (tools.compiler() == null) {
            showTerminalMessage("A complete Android Clang toolchain is required. Import the ARM32 or ARM64 Clang/Clangd distribution first.\n")
            setStatus("Clang toolchain missing")
            return
        }
        outputBinary = null
        toggleTerminal(true)
        problemsPanel.visibility = View.GONE
        appendTerminal("\n$ Building Raylib NativeActivity APK for " + tools.androidAbi() + "\n")
        setStatus("Compiling Raylib game…")
        worker.execute {
            try {
                val result = RaylibGameBuilder(this, tools).build(root)
                mainHandler.post {
                    outputBinary = result.apk
                    appendTerminal(result.log)
                    appendTerminal("Native library: " + result.sharedLibrary.absolutePath + "\n")
                    appendTerminal("Installable APK: " + result.apk.absolutePath + "\n")
                    updateProblems(result.log)
                    setStatus("Raylib APK exported. Use Install APK to install it; Run executes inside KIX.")
                }
            } catch (error: Exception) {
                val message = error.message ?: "Unknown Raylib build error"
                mainHandler.post {
                    appendTerminal("Raylib APK build failed: " + message + "\n")
                    updateProblems(message)
                    setStatus("Raylib build failed")
                }
            }
        }
    }

    private fun buildSingleCppFile(runAfterBuild: Boolean = false) {
        problemsPanel.visibility = View.GONE
        val source = try { writeProjectCopy(editor.text.toString()) } catch (error: Exception) {
            showTerminalMessage("Could not save source: " + (error.message ?: "unknown error") + "\n")
            return
        }
        val isC = source.extension.equals("c", ignoreCase = true)
        if (source.extension.lowercase() !in setOf("c", "cc", "cpp", "cxx", "c++")) {
            showTerminalMessage("Run supports C/C++ sources (.c, .cc, .cpp, .cxx, .c++).\n")
            setStatus("Unsupported source type")
            return
        }
        val compiler = if (isC) tools.cCompiler() else tools.compiler()
        if (compiler == null) {
            val name = if (isC) "clang" else "clang++"
            showTerminalMessage("Compiler missing: install " + name + " and its Android runtime in Toolchain.\n")
            setStatus(name + " missing")
            return
        }
        toggleTerminal(true)
        appendTerminal("\n$ " + compiler.name + " " + source.name + "\n")
        setStatus("Compiling " + source.name + "…")
        worker.execute {
            try {
                val binary = File(tools.buildDirectory, source.nameWithoutExtension + ".kix-run")
                val command = arrayListOf(
                    compiler.absolutePath, "--target=" + tools.androidTarget(),
                    if (isC) "-std=c17" else "-std=c++20", "-O0", "-g", "-Wall", "-Wextra",
                    source.absolutePath, "-o", binary.absolutePath
                )
                if (tools.sysrootDirectory.isDirectory) command.add(1, "--sysroot=" + tools.sysrootDirectory.absolutePath)
                binary.delete()
                val result = executeProcess(command, activeProject())
                mainHandler.post {
                    appendTerminal(result.output)
                    updateProblems(result.output)
                    if (result.exitCode == 0 && binary.isFile) {
                        outputBinary = binary
                        setStatus("Compiled: " + binary.name)
                        appendTerminal("Executable: " + binary.absolutePath + "\n")
                        if (runAfterBuild) runBinary()
                    } else {
                        outputBinary = null
                        setStatus("Compile failed (exit " + result.exitCode + ")")
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    setStatus("Compile error: " + (error.message ?: "unknown error"))
                    appendTerminal("Compile error: " + (error.message ?: "unknown error") + "\n")
                }
            }
        }
    }
    private data class ProcessResult(val exitCode: Int, val output: String)

    private fun executeProcess(command: List<String>, directory: File): ProcessResult {
        val process = ProcessBuilder(command)
            .directory(directory)
            .redirectErrorStream(true)
            .apply { environment().putAll(tools.environment()) }
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        return ProcessResult(
            exitCode,
            output.ifBlank { if (exitCode == 0) "Completed successfully.\n" else "Process failed without output.\n" }
        )
    }

    private fun runCurrentCode() {
        val root = activeProject()
        ensureRequiredTools(root) { runCurrentCodeReady(root) }
    }

    private fun runCurrentCodeReady(root: File) {
        when {
            File(root, "app/src/main/cpp/CMakeLists.txt").isFile -> runRaylibProject(root)
            File(root, "CMakeLists.txt").isFile -> buildWithCmake(root, runAfterBuild = true)
            else -> buildSingleCppFile(runAfterBuild = true)
        }
    }

    private fun ensureRequiredTools(root: File, onReady: () -> Unit) {
        val needsRaylib = File(root, "app/src/main/cpp/CMakeLists.txt").isFile
        val needsCompiler = !tools.isToolchainReady()
        val needsRaylibSdk = needsRaylib && !tools.hasRaylibSdk()
        if (!needsCompiler && !needsRaylibSdk) {
            onReady()
            return
        }
        val details = buildString {
            if (needsCompiler) append("• Matching ARM Clang/Clang++, C++ runtime and Android sysroot\n")
            if (needsRaylibSdk) append("• Raylib Android SDK for ARM32 and ARM64\n")
            append("\nOne-time automatic download. The compiler package can be large and requires Internet.")
        }
        AlertDialog.Builder(this)
            .setTitle("KIX automatic development setup")
            .setMessage(details)
            .setPositiveButton("Download and install") { _, _ ->
                val progress = ProgressDialog(this).apply {
                    setMessage("Downloading and installing KIX development tools…")
                    setProgressStyle(ProgressDialog.STYLE_SPINNER)
                    setCancelable(false)
                    setCanceledOnTouchOutside(false)
                    show()
                }
                worker.execute {
                    try {
                        if (!tools.isToolchainReady()) {
                            mainHandler.post { appendTerminal("Downloading the matching KIX Clang/Clang++ toolchain…\n") }
                            tools.downloadAndInstallToolchain()
                        }
                        if (needsRaylibSdk && !tools.hasRaylibSdk()) {
                            mainHandler.post { appendTerminal("Downloading the Raylib Android SDK…\n") }
                            tools.downloadAndInstallRaylibSdk()
                        }
                        mainHandler.post {
                            progress.dismiss()
                            setStatus(tools.summary())
                            appendTerminal("Automatic development setup completed.\n")
                            startClangdIfAvailable()
                            onReady()
                        }
                    } catch (error: Exception) {
                        mainHandler.post {
                            progress.dismiss()
                            val message = error.message ?: "Unknown setup error"
                            appendTerminal("Automatic setup failed: " + message + "\n")
                            setStatus("Automatic toolchain setup failed")
                            val advice = if (message.contains("HTTP 404")) {
                                "GitHub was reached, but this development archive is not published at its download URL yet. This is not an Internet connection problem."
                            } else {
                                "Check your Internet connection and try again."
                            }
                            AlertDialog.Builder(this)
                                .setTitle("Could not install development tools")
                                .setMessage(message + "\n\n" + advice)
                                .setPositiveButton("OK", null)
                                .show()
                        }
                    }
                }
            }
            .setNegativeButton("Later", null)
            .show()
    }

    private fun installBuiltApk() {
        val apk = outputBinary
        if (apk == null || !apk.isFile || !apk.extension.equals("apk", true)) {
            showTerminalMessage("No APK has been exported. Use Build on a Raylib project first.\n")
            setStatus("No exported APK")
            return
        }
        installRaylibGame(apk)
    }

    private fun runRaylibProject(root: File) {
        val abi = tools.androidAbi()
        val sdk = tools.raylibDirectory
        if (!File(sdk, "include/raylib.h").isFile || !File(sdk, abi + "/libraylib.a").isFile ||
            !File(sdk, "native_app_glue/android_native_app_glue.c").isFile) {
            showTerminalMessage("Raylib SDK for " + abi + " is missing. Import the complete Raylib SDK ZIP.\n")
            setStatus("Raylib SDK missing")
            return
        }
        if (tools.compiler() == null || !tools.sysrootDirectory.isDirectory) {
            showTerminalMessage("Install the complete Android Clang toolchain and sysroot first.\n")
            setStatus("Clang toolchain missing")
            return
        }
        try { writeProjectCopy(editor.text.toString()) } catch (error: Exception) {
            showTerminalMessage("Cannot save Raylib source: " + (error.message ?: "unknown error") + "\n")
            return
        }
        outputBinary = null
        toggleTerminal(true)
        appendTerminal("\n$ Run Raylib native module (" + abi + ") — no APK packaging\n")
        setStatus("Compiling Raylib game…")
        worker.execute {
            try {
                val result = RaylibNativeRunner(tools).build(root)
                mainHandler.post {
                    appendTerminal(result.log)
                    appendTerminal("Game module: " + result.library.absolutePath + "\n")
                    updateProblems(result.log)
                    val intent = Intent(this, android.app.NativeActivity::class.java)
                        .putExtra("kix.game_library", result.library.absolutePath)
                        .putExtra("kix.cxx_runtime", result.cxxRuntime.absolutePath)
                    try {
                        startActivity(intent)
                        setStatus("Running Raylib " + result.abi + " game")
                    } catch (error: Exception) {
                        appendTerminal("Raylib launch failed: " + (error.message ?: "unknown error") + "\n")
                        setStatus("Raylib launch failed")
                    }
                }
            } catch (error: Exception) {
                val message = error.message ?: "Unknown Raylib build error"
                mainHandler.post {
                    appendTerminal("Raylib Run failed: " + message + "\n")
                    updateProblems(message)
                    setStatus("Raylib Run failed")
                }
            }
        }
    }
    private fun runBinary() {
        val binary = outputBinary
        if (binary == null || !binary.exists()) {
            showTerminalMessage("No executable output. Build the current source first.\n")
            setStatus("Nothing to run")
            return
        }
        if (binary.extension == "so" || binary.extension == "a" || binary.extension == "apk") {
            showTerminalMessage("This output is a native library or APK, not a console executable. Use Install APK only for exported packages.\n")
            setStatus("Output cannot run as a console program")
            return
        }
        try {
            binary.setExecutable(true, true)
            val environment = ArrayList<String>()
            tools.environment(listOfNotNull(binary.parentFile)).forEach { (key, value) ->
                environment.add(key + "=" + value)
            }
            val launch = Intent(this, ConsoleActivity::class.java)
                .putStringArrayListExtra(ConsoleActivity.EXTRA_COMMAND, arrayListOf(binary.absolutePath))
                .putExtra(ConsoleActivity.EXTRA_WORKING_DIRECTORY, activeProject().absolutePath)
                .putStringArrayListExtra(ConsoleActivity.EXTRA_ENVIRONMENT, environment)
            startActivity(launch)
            setStatus("Running " + binary.name + " in KIX Console")
        } catch (error: Exception) {
            val message = error.message ?: "Unknown launch error"
            appendTerminal("Run error: " + message + "\n")
            setStatus("Could not run program")
        }
    }

    private fun installRaylibGame(apk: File) {
        val stagedDirectory = File(cacheDir, "raylib-games").apply { mkdirs() }
        val stagedApk = File(stagedDirectory, "game.apk")
        try {
            apk.copyTo(stagedApk, overwrite = true)
            if (Build.VERSION.SDK_INT >= 26 && !packageManager.canRequestPackageInstalls()) {
                pendingGameInstall = stagedApk
                val settings = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + packageName)
                )
                startActivity(settings)
                showTerminalMessage("Allow KIX C++ Editor to install the game, then return here.\n")
                return
            }
            requestGameInstall(stagedApk)
        } catch (error: Exception) {
            showTerminalMessage("Could not prepare game installation: " + error.message + "\n")
            setStatus("Game installation could not start")
        }
    }

    private fun requestGameInstall(apk: File) {
        val uri = Uri.Builder()
            .scheme("content")
            .authority(packageName + ".editor.gameapks")
            .appendPath(apk.name)
            .build()
        val intent = Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivityForResult(intent, installGameCode)
        setStatus("Waiting for Android installation confirmation…")
    }

    private fun launchRaylibGame() {
        val launch = packageManager.getLaunchIntentForPackage("com.kix.cpp.game")
        if (launch == null) {
            showTerminalMessage("KIX Raylib Game is not installed yet. Build the project and press Run.\n")
            setStatus("Game is not installed")
            return
        }
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launch)
        setStatus("Launching Raylib game")
    }

    override fun onResume() {
        super.onResume()
        val pending = pendingGameInstall
        if (pending != null && pending.isFile &&
            (Build.VERSION.SDK_INT < 26 || packageManager.canRequestPackageInstalls())) {
            pendingGameInstall = null
            requestGameInstall(pending)
        }
    }

    private fun debugBinary() {
        val binary = outputBinary
        val gdb = tools.debugger()
        if (gdb == null) {
            showTerminalMessage("GDB is not installed. Import a device-compatible gdb executable and its runtime libraries in Toolchain.\n")
            setStatus("GDB missing")
            return
        }
        if (binary == null || !binary.exists() || binary.extension == "so" || binary.extension == "a") {
            showTerminalMessage("Build a console executable with debug symbols before starting GDB.\n")
            setStatus("No debug executable")
            return
        }
        val command = listOf(
            gdb.absolutePath, "--batch", "-q",
            "-ex", "set pagination off",
            "-ex", "break main",
            "-ex", "run",
            "-ex", "bt",
            "-ex", "continue",
            "--args", binary.absolutePath
        )
        toggleTerminal(true)
        appendTerminal("\n$ gdb ${binary.name}\n")
        setStatus("Running GDB session…")
        worker.execute {
            try {
                val result = executeProcess(command, activeProject())
                mainHandler.post {
                    appendTerminal(result.output)
                    setStatus(if (result.exitCode == 0) "GDB session finished" else "GDB exited (${result.exitCode})")
                }
            } catch (error: Exception) {
                mainHandler.post {
                    appendTerminal("GDB error: ${error.message}\n")
                    setStatus("GDB failed")
                }
            }
        }
    }

    private fun executeTerminalCommand() {
        val command = terminalInput.text.toString().trim()
        if (command.isEmpty()) return
        terminalInput.text.clear()
        appendTerminal("\n$ $command\n")
        worker.execute {
            try {
                val result = executeProcess(listOf("/system/bin/sh", "-c", command), activeProject())
                mainHandler.post {
                    appendTerminal(result.output)
                    appendTerminal("[exit ${result.exitCode}]\n")
                }
            } catch (error: Exception) {
                mainHandler.post { appendTerminal("Terminal error: ${error.message}\n") }
            }
        }
    }

    private fun showTerminalMessage(message: String) {
        toggleTerminal(true)
        appendTerminal(message)
    }

    private fun toggleTerminal(forceShow: Boolean? = null) {
        terminalPanel.visibility = when (forceShow) {
            true -> View.VISIBLE
            false -> View.GONE
            null -> if (terminalPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
        if (terminalPanel.visibility == View.VISIBLE) problemsPanel.visibility = View.GONE
    }

    private fun appendTerminal(message: String) {
        if (!::terminalOutput.isInitialized) return
        terminalOutput.append(message)
        terminalOutput.post {
            val parent = terminalOutput.parent
            if (parent is ScrollView) parent.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun showClangManager() {
        val state = if (tools.isToolchainReady()) "Installed and ready for offline use."
            else "No complete local Clang toolchain is installed."
        val options = arrayOf(
            "Import Clang (.tar.xz) — ARM32",
            "Select Clang folder from device",
            "Import complete Clang ZIP package",
            "Download KIX Clang package (Internet required)",
            "Show installed toolchain information"
        )
        AlertDialog.Builder(this)
            .setTitle("KIX Clang Manager")
            .setMessage(state + "\n\nLocal prefix:\n" + tools.prefixDirectory.absolutePath +
                "\n\nImported ARM32 NDK packages stay inside the app and work offline.")
            .setItems(options) { _, which ->
                when (which) {
                    0 -> chooseClangArchive()
                    1 -> chooseClangFolder()
                    2 -> chooseToolchainBundleArchive()
                    3 -> downloadClangOnly()
                    4 -> AlertDialog.Builder(this)
                        .setTitle("Clang status")
                        .setMessage(tools.summary() + "\n\nPrefix: " + tools.prefixDirectory.absolutePath)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun downloadClangOnly() {
        if (tools.isToolchainReady()) {
            setStatus("Clang is already installed and ready for offline use")
            AlertDialog.Builder(this)
                .setTitle("Clang is ready")
                .setMessage(tools.summary())
                .setPositiveButton("OK", null)
                .show()
            return
        }
        val progress = ProgressDialog(this).apply {
            setMessage("Downloading KIX Clang, Clang++, Clangd and Android C++ runtime…")
            setProgressStyle(ProgressDialog.STYLE_SPINNER)
            setCancelable(false)
            setCanceledOnTouchOutside(false)
            show()
        }
        clangdClient?.close()
        worker.execute {
            try {
                appendTerminal("Starting direct Clang download from the Internet…\n")
                val installed = tools.downloadAndInstallToolchain()
                mainHandler.post {
                    progress.dismiss()
                    appendTerminal("Clang toolchain downloaded and installed: ${installed.absolutePath}\n")
                    appendTerminal("Clang, Clang++, Clangd and the Android C++ runtime are now available offline.\n")
                    setStatus(tools.summary())
                    startClangdIfAvailable()
                }
            } catch (error: Exception) {
                val message = error.message ?: "Unknown download error"
                mainHandler.post {
                    progress.dismiss()
                    appendTerminal("Clang download failed: " + message + "\n")
                    setStatus("Clang download failed")
                    val advice = if (message.contains("HTTP 404")) {
                        "The Internet connection reached GitHub, but the matching KIX Clang package has not been published yet."
                    } else {
                        "Check the Internet connection and available storage, then try again."
                    }
                    AlertDialog.Builder(this)
                        .setTitle("Clang download failed")
                        .setMessage(message + "\n\n" + advice)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
        }
    }

    private fun chooseClangArchive(forceReplace: Boolean = false) {
        if (!forceReplace && tools.hasImportedArm32Ndk()) {
            setStatus("ARM32 Clang is installed and ready for offline use")
            AlertDialog.Builder(this)
                .setTitle("Clang already installed")
                .setMessage(
                    "Your ARM32 Clang/NDK is saved inside KIX and remains available when you reopen the app. " +
                        "You do not need to import it again.\n\n" + tools.summary()
                )
                .setPositiveButton("OK", null)
                .setNeutralButton("Replace") { _, _ -> chooseClangArchive(true) }
                .show()
            return
        }
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("application/x-xz", "application/octet-stream"))
        }
        startActivityForResult(intent, chooseClangArchive)
    }

    private fun chooseClangFolder() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        startActivityForResult(intent, chooseClangFolder)
    }

    private fun showRaylibMenu() {
        val items = arrayOf(
            "Create Raylib 2D project",
            "Create Raylib 3D project",
            "Import Raylib Android SDK",
            "Raylib SDK status"
        )
        AlertDialog.Builder(this)
            .setTitle("Raylib C/C++")
            .setMessage("Raylib is a C/C++ game-development library. KIX supports Android NativeActivity projects with 2D, 3D, input, audio and textures.")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> createRaylibProject(false)
                    1 -> createRaylibProject(true)
                    2 -> chooseRaylibSdkArchive()
                    3 -> AlertDialog.Builder(this)
                        .setTitle("Raylib SDK")
                        .setMessage(tools.summary() + "\\n\\nSDK path: " + tools.raylibDirectory.absolutePath)
                        .setPositiveButton("OK", null)
                        .show()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun showToolchainMenu() {
        val items = arrayOf(
            "Open Clang Manager",
            "Download and install required tools automatically",
            "Import clang++ executable",
            "Import clangd language server",
            "Import CMake executable",
            "Import Ninja executable",
            "Import GDB debugger",
            "Import Raylib SDK ZIP",
            "Create Raylib 2D starter",
            "Create Raylib 3D starter",
            "Import complete Clang/Clangd + C++ toolchain ZIP"
        )
        AlertDialog.Builder(this)
            .setTitle("Toolchain · ${tools.summary()}")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showClangManager()
                    1 -> ensureRequiredTools(activeProject()) { setStatus("Development tools are ready") }
                    2 -> chooseToolFile("clang++", chooseCompiler)
                    3 -> chooseToolFile("clangd", chooseClangd)
                    4 -> chooseToolFile("cmake", chooseCmake)
                    5 -> chooseToolFile("ninja", chooseNinja)
                    6 -> chooseToolFile("gdb", chooseGdb)
                    7 -> chooseRaylibSdkArchive()
                    8 -> createRaylibProject(false)
                    9 -> createRaylibProject(true)
                    10 -> chooseToolchainBundleArchive()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun chooseToolFile(name: String, requestCode: Int) {
        pendingToolName = name
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, requestCode)
    }

    private fun chooseRaylibSdkArchive() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }
        startActivityForResult(intent, chooseRaylibSdk)
    }

    private fun chooseToolchainBundleArchive() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "application/zip"
        }
        startActivityForResult(intent, chooseToolchainBundle)
    }

    private fun startClangdIfAvailable() {
        val executable = tools.clangd()
        clangdClient?.close()
        clangdClient = null
        if (executable == null) {
            editor.setCompletionProvider(null)
            return
        }
        val client = ClangdClient(executable, activeProject()) { message ->
            mainHandler.post { if (!isFinishing && !isDestroyed) setStatus(message) }
        }
        if (client.start()) {
            clangdClient = client
            editor.setCompletionProvider { line, character, callback ->
                client.requestCompletion(line, character, callback)
            }
            try {
                val source = writeProjectCopy(editor.text.toString())
                client.openDocument(source.toURI().toString(), editor.text.toString())
            } catch (error: Exception) {
                setStatus("Clangd could not open the current source: " + (error.message ?: "unknown error"))
                editor.setCompletionProvider(null)
                client.close()
                clangdClient = null
            }
        } else {
            editor.setCompletionProvider(null)
            client.close()
        }
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    @Deprecated("Uses the Storage Access Framework result callback for Android API 23+.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode == installGameCode) {
            if (packageManager.getLaunchIntentForPackage("com.kix.cpp.game") != null) {
                appendTerminal("Game installation detected. Starting game…\n")
                mainHandler.postDelayed({ launchRaylibGame() }, 700)
            } else {
                appendTerminal("Android installation was cancelled or is still pending.\n")
                setStatus("Game installation not confirmed")
            }
            return
        }
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return

        if (requestCode == chooseClangArchive) {
            val archiveName = try {
                queryDisplayName(uri) ?: uri.lastPathSegment ?: "selected archive"
            } catch (_: Exception) {
                uri.lastPathSegment ?: "selected archive"
            }
            if (!archiveName.lowercase().endsWith(".tar.xz")) {
                AlertDialog.Builder(this)
                    .setTitle("Select a TAR.XZ archive")
                    .setMessage("Choose custom-android-ndk-r30-armv7a-linux-androideabi.tar.xz.")
                    .setPositiveButton("OK", null)
                    .show()
                return
            }
            clangdClient?.close()
            val progress = ProgressDialog(this).apply {
                setMessage("Importing ARM32 Clang and Android NDK…\nThe archive is large; keep KIX open.")
                setProgressStyle(ProgressDialog.STYLE_SPINNER)
                setCancelable(false)
                setCanceledOnTouchOutside(false)
                show()
            }
            worker.execute {
                try {
                    val installed = tools.importAndroidNdkArchive(uri)
                    mainHandler.post {
                        progress.dismiss()
                        appendTerminal("Imported ARM32 NDK r30 into app-private storage: ${installed.absolutePath}\n")
                        appendTerminal("clang and clang++ were executed successfully. Internet is not needed after import.\n")
                        setStatus(tools.summary())
                        startClangdIfAvailable()
                        AlertDialog.Builder(this)
                            .setTitle("Import Clang complete")
                            .setMessage("ARM32 Clang is installed and ready for offline use.\n\n${tools.summary()}")
                            .setPositiveButton("OK", null)
                            .show()
                    }
                } catch (error: Throwable) {
                    val message = error.message ?: error.javaClass.simpleName
                    mainHandler.post {
                        if (!isFinishing && !isDestroyed) progress.dismiss()
                        appendTerminal("Import Clang failed: " + message + "\n")
                        setStatus("Clang import failed")
                        AlertDialog.Builder(this)
                            .setTitle("Could not import Clang")
                            .setMessage(message)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            return
        }

        if (requestCode == chooseClangFolder) {
            val flags = data.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            try {
                contentResolver.takePersistableUriPermission(uri, flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {
                // Some document providers issue only a temporary read grant; importing is completed immediately.
            }
            clangdClient?.close()
            val progress = ProgressDialog(this).apply {
                setMessage("Copying and validating the selected Clang folder…")
                setProgressStyle(ProgressDialog.STYLE_SPINNER)
                setCancelable(false)
                show()
            }
            worker.execute {
                try {
                    val installed = tools.importToolchainFolder(uri)
                    mainHandler.post {
                        progress.dismiss()
                        appendTerminal("Clang folder copied into the app-private offline toolchain: ${installed.absolutePath}\n")
                        appendTerminal("The selected external folder is no longer needed.\n")
                        setStatus(tools.summary())
                        startClangdIfAvailable()
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        progress.dismiss()
                        val message = error.message ?: "Unknown import error"
                        appendTerminal("Clang folder import failed: " + message + "\n")
                        setStatus("Clang import failed")
                        AlertDialog.Builder(this)
                            .setTitle("Could not install Clang folder")
                            .setMessage(message)
                            .setPositiveButton("OK", null)
                            .show()
                    }
                }
            }
            return
        }

        if (requestCode == chooseToolchainBundle) {
            clangdClient?.close()
            worker.execute {
                try {
                    val installed = tools.importToolchainBundle(uri)
                    mainHandler.post {
                        appendTerminal("Clang/Clangd toolchain imported into ${installed.absolutePath}\n")
                        setStatus(tools.summary())
                        startClangdIfAvailable()
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        appendTerminal("Toolchain import failed: ${error.message}\n")
                        setStatus("Toolchain import failed")
                    }
                }
            }
            return
        }

        if (requestCode == chooseRaylibSdk) {
            worker.execute {
                try {
                    val installed = tools.importRaylibSdk(uri)
                    mainHandler.post {
                        appendTerminal("Raylib SDK imported into ${installed.absolutePath}\n")
                        setStatus(tools.summary())
                    }
                } catch (error: Exception) {
                    mainHandler.post {
                        appendTerminal("Raylib SDK import failed: ${error.message}\n")
                        setStatus("Raylib SDK import failed")
                    }
                }
            }
            return
        }

        when (requestCode) {
            chooseOpen -> openUri(uri)
            chooseSave -> {
                currentUri = uri
                currentName = queryDisplayName(uri) ?: currentName
                fileLabel.text = currentName
                writeToUri(uri)
                writeProjectCopy(editor.text.toString())
            }
            chooseCompiler, chooseClangd, chooseCmake, chooseNinja, chooseGdb -> {
                val name = pendingToolName
                worker.execute {
                    try {
                        val installed = tools.installToolFromUri(uri, name)
                        mainHandler.post {
                            appendTerminal("Installed ${installed.name} (${installed.length()} bytes)\n")
                            setStatus(tools.summary())
                            if (name == "clangd") startClangdIfAvailable()
                        }
                    } catch (error: Exception) {
                        mainHandler.post {
                            appendTerminal("Tool installation failed: ${error.message}\n")
                            setStatus("Tool installation failed")
                        }
                    }
                }
            }
        }
    }

    override fun onDestroy() {
        clangdClient?.close()
        worker.shutdownNow()
        super.onDestroy()
    }
}
