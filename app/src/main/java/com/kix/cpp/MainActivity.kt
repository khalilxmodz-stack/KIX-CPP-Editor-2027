package com.kix.cpp

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.OpenableColumns
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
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
    private lateinit var explorerPanel: LinearLayout
    private lateinit var explorerList: LinearLayout
    private lateinit var tabsBar: LinearLayout
    private lateinit var problemsPanel: LinearLayout
    private lateinit var problemsOutput: TextView
    private val openTabs = linkedMapOf<String, String>()
    private val buildProblems = mutableListOf<String>()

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
    private var completionRunnable: Runnable? = null
    private var highlightRunnable: Runnable? = null
    private var pendingToolName = ""

    private val chooseOpen = 1001
    private val chooseSave = 1002
    private val chooseCompiler = 1003
    private val chooseClangd = 1004
    private val chooseCmake = 1005
    private val chooseNinja = 1006
    private val chooseGdb = 1007
    private val chooseRaylibSdk = 1008
    private val chooseToolchainBundle = 1009

    companion object {
        init { System.loadLibrary("kix_engine") }
    }

    private external fun nativeEngineInfo(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tools = ToolchainManager(this)
        projectRoot = File(tools.projectDirectory, "Workspace").apply { mkdirs() }
        window.statusBarColor = Color.rgb(16, 20, 29)
        window.navigationBarColor = Color.rgb(16, 20, 29)
        buildInterface()
        setEditorText(
            "#include <iostream>\n\nint main() {\n    std::cout << \"Hello from KIX C++ Editor!\\n\";\n    return 0;\n}\n"
        )
        openTabs[currentName] = editor.text.toString()
        renderTabs()
        status.text = tools.summary()
        appendTerminal("KIX C++ Editor 0.2.0\n")
        appendTerminal(nativeEngineInfo() + "\n")
        appendTerminal("Workspace: " + activeProject().absolutePath + "\n")
        appendTerminal("Auto indentation, smart brackets and Tab indentation are enabled.\n")
        startClangdIfAvailable()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(16, 20, 29))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(10), dp(12), dp(8))
            setBackgroundColor(Color.rgb(20, 27, 39))
        }
        header.addView(TextView(this).apply {
            text = "KIX C++ Editor"
            setTextColor(Color.rgb(235, 242, 252))
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(TextView(this).apply {
            text = "0.2"
            textSize = 12f
            setTextColor(Color.rgb(105, 172, 255))
        })
        root.addView(header)

        val toolbarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(25, 34, 48))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(8), dp(7), dp(8), dp(7))
        }
        toolbar.addView(toolButton("Explorer") { showProjectExplorer() })
        toolbar.addView(toolButton("New") { createNewFile() })
        toolbar.addView(toolButton("Open") { openDocument() })
        toolbar.addView(toolButton("Save") { saveDocument() })
        toolbar.addView(toolButton("Build") { buildCurrentProject() })
        toolbar.addView(toolButton("Run") { runBinary() })
        toolbar.addView(toolButton("Debug") { debugBinary() })
        toolbar.addView(toolButton("Complete") { showCompletions(true) })
        toolbar.addView(toolButton("Terminal") { toggleTerminal() })
        toolbar.addView(toolButton("Problems") { toggleProblems() })
        toolbar.addView(toolButton("Toolchain") { showToolchainMenu() })
        toolbarScroll.addView(toolbar)
        root.addView(toolbarScroll)

        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(19, 26, 38))
        }
        tabsBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(5), dp(3), dp(5), dp(3))
        }
        tabsScroll.addView(tabsBar)
        root.addView(tabsScroll, LinearLayout.LayoutParams(-1, dp(42)))

        fileLabel = TextView(this).apply {
            text = currentName
            textSize = 12f
            setTextColor(Color.rgb(145, 160, 181))
            setPadding(dp(14), dp(8), dp(10), dp(8))
            setBackgroundColor(Color.rgb(19, 26, 38))
        }
        root.addView(fileLabel)

        val editorArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(16, 20, 29))
        }
        explorerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.rgb(20, 27, 39))
            setPadding(dp(6), dp(6), dp(6), dp(4))
        }
        val explorerHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        explorerHeader.addView(TextView(this).apply {
            text = "EXPLORER"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(124, 164, 213))
        }, LinearLayout.LayoutParams(0, dp(34), 1f))
        explorerHeader.addView(toolButton("+") { createNewFile() })
        explorerPanel.addView(explorerHeader)
        explorerList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val explorerScroll = ScrollView(this)
        explorerScroll.addView(explorerList)
        explorerPanel.addView(explorerScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        editorArea.addView(explorerPanel, LinearLayout.LayoutParams(dp(154), -1))

        gutter = TextView(this).apply {
            text = "1"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.END
            setTextColor(Color.rgb(83, 101, 126))
            setPadding(dp(8), dp(12), dp(8), dp(24))
            setBackgroundColor(Color.rgb(18, 24, 35))
        }
        editorArea.addView(gutter, LinearLayout.LayoutParams(dp(42), -1))

        editor = CodeEditor(this)
        editor.hint = "Start writing C++…"
        editor.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                if (suppressChanges || s == null) return
                openTabs[currentName] = s.toString()
                scheduleHighlight()
                updateLineNumbers()
                scheduleLanguageServerChange()
                scheduleCompletion()
            }
        })
        editorArea.addView(editor, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(editorArea, LinearLayout.LayoutParams(-1, 0, 1f))

        problemsPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.rgb(20, 27, 39))
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }
        problemsPanel.addView(TextView(this).apply {
            text = "PROBLEMS"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(102, 174, 255))
        })
        problemsOutput = TextView(this).apply {
            text = "No build diagnostics yet."
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(186, 199, 218))
            setPadding(0, dp(5), 0, dp(5))
        }
        val problemsScroll = ScrollView(this)
        problemsScroll.addView(problemsOutput)
        problemsPanel.addView(problemsScroll, LinearLayout.LayoutParams(-1, dp(88)))
        root.addView(problemsPanel, LinearLayout.LayoutParams(-1, dp(120)))

        terminalPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.rgb(12, 17, 25))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        terminalPanel.addView(TextView(this).apply {
            text = "TERMINAL · project directory"
            textSize = 11f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(102, 174, 255))
        })
        val terminalScroll = ScrollView(this)
        terminalOutput = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(186, 199, 218))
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
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            hint = "Enter shell command…"
            setBackgroundColor(Color.rgb(28, 37, 51))
            setPadding(dp(8), 0, dp(8), 0)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    executeTerminalCommand()
                    true
                } else false
            }
        }
        commandRow.addView(terminalInput, LinearLayout.LayoutParams(0, dp(42), 1f))
        commandRow.addView(toolButton("Send") { executeTerminalCommand() })
        terminalPanel.addView(commandRow)
        root.addView(terminalPanel, LinearLayout.LayoutParams(-1, dp(190)))

        status = TextView(this).apply {
            textSize = 10f
            setTextColor(Color.rgb(150, 169, 195))
            setPadding(dp(12), dp(7), dp(8), dp(7))
            setBackgroundColor(Color.rgb(23, 31, 44))
        }
        root.addView(status)
        setContentView(root)
    }

    private fun toolButton(label: String, action: () -> Unit): Button =
        Button(this).apply {
            text = label
            textSize = 11f
            isAllCaps = false
            setTextColor(Color.rgb(224, 235, 249))
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(44, 60, 82)))
            setPadding(dp(9), 0, dp(9), 0)
            minHeight = dp(40)
            minimumHeight = dp(40)
            setOnClickListener { action() }
            val params = LinearLayout.LayoutParams(-2, dp(40))
            params.marginEnd = dp(6)
            layoutParams = params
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
        highlighter.apply(editor.text)
        updateLineNumbers()
        if (::tabsBar.isInitialized) {
            openTabs[currentName] = value
            renderTabs()
        }
    }

    private fun renderTabs() {
        if (!::tabsBar.isInitialized) return
        tabsBar.removeAllViews()
        openTabs.keys.toList().forEach { path ->
            val cell = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8), 0, dp(5), 0)
                setBackgroundColor(if (path == currentName) Color.rgb(43, 61, 83) else Color.rgb(27, 36, 51))
            }
            val label = TextView(this).apply {
                text = path.substringAfterLast('/')
                textSize = 11f
                setTextColor(if (path == currentName) Color.WHITE else Color.rgb(161, 177, 199))
                setPadding(0, dp(7), dp(5), dp(7))
                setOnClickListener { switchToTab(path) }
            }
            val close = TextView(this).apply {
                text = "×"
                textSize = 16f
                setTextColor(Color.rgb(145, 160, 181))
                setPadding(dp(5), dp(3), dp(3), dp(3))
                setOnClickListener { closeTab(path) }
            }
            cell.addView(label)
            cell.addView(close)
            cell.setOnClickListener { switchToTab(path) }
            val params = LinearLayout.LayoutParams(-2, dp(34))
            params.marginEnd = dp(5)
            tabsBar.addView(cell, params)
        }
    }

    private fun switchToTab(path: String) {
        if (path == currentName) return
        openTabs[currentName] = editor.text.toString()
        try {
            val root = activeProject().canonicalFile
            val selected = File(root, path).canonicalFile
            require(selected.path.startsWith(root.path + File.separator)) { "Tab is outside the active project" }
            currentName = path
            currentUri = null
            fileLabel.text = path
            val content = openTabs[path] ?: selected.readText(Charsets.UTF_8)
            setEditorText(content)
            renderTabs()
            startClangdIfAvailable()
            setStatus("Switched to $path")
        } catch (error: Exception) {
            setStatus("Cannot open tab: ${error.message}")
        }
    }

    private fun closeTab(path: String) {
        if (openTabs.size <= 1) {
            setStatus("Keep at least one editor tab open")
            return
        }
        openTabs.remove(path)
        if (path == currentName) {
            val next = openTabs.keys.first()
            currentName = next
            currentUri = null
            fileLabel.text = next
            val file = File(activeProject(), next)
            val content = openTabs[next] ?: if (file.isFile) file.readText(Charsets.UTF_8) else ""
            setEditorText(content)
            startClangdIfAvailable()
        }
        renderTabs()
    }

    private fun toggleProblems(forceShow: Boolean? = null) {
        problemsPanel.visibility = when (forceShow) {
            true -> View.VISIBLE
            false -> View.GONE
            null -> if (problemsPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    private fun updateProblems(output: String, exitCode: Int) {
        val diagnostics = output.lineSequence()
            .map { it.trim() }
            .filter { line ->
                val lower = line.lowercase()
                lower.contains("error:") || lower.contains("warning:") ||
                    lower.contains("fatal error:") || lower.contains("undefined reference")
            }
            .filter { it.isNotBlank() }
            .take(100)
            .toList()
        buildProblems.clear()
        buildProblems.addAll(diagnostics)
        if (exitCode != 0 && buildProblems.isEmpty()) {
            buildProblems.add("Build failed with exit code $exitCode (no diagnostic text returned).")
        }
        problemsOutput.text = if (buildProblems.isEmpty()) "No problems detected." else buildProblems.joinToString("\n")
        if (buildProblems.isNotEmpty()) toggleProblems(true)
    }

    private fun scheduleHighlight() {
        highlightRunnable?.let(mainHandler::removeCallbacks)
        val task = Runnable { highlighter.apply(editor.text) }
        highlightRunnable = task
        mainHandler.postDelayed(task, 100)
    }

    private fun updateLineNumbers() {
        val count = editor.text.toString().count { it == '\n' } + 1
        gutter.text = (1..count).joinToString("\n")
    }

    private fun currentPrefix(): String {
        val cursor = editor.selectionStart.coerceAtLeast(0)
        var start = cursor
        while (start > 0) {
            val char = editor.text[start - 1]
            if (!char.isLetterOrDigit() && char != '_') break
            start--
        }
        return editor.text.substring(start, cursor)
    }

    private fun scheduleLanguageServerChange() {
        val client = clangdClient ?: return
        val uri = editorFileUri()
        val content = editor.text.toString()
        val version = ++textVersion
        mainHandler.postDelayed({ client.changeDocument(uri, version, content) }, 250)
    }

    private fun scheduleCompletion() {
        completionRunnable?.let(mainHandler::removeCallbacks)
        val task = Runnable {
            val cursor = editor.selectionStart
            if (cursor <= 0) return@Runnable
            val prefix = currentPrefix()
            if (prefix.length >= 2 || editor.text[cursor - 1] == '.') showCompletions(false)
            else editor.dismissSuggestions()
        }
        completionRunnable = task
        mainHandler.postDelayed(task, 180)
    }

    private fun showCompletions(manual: Boolean) {
        val prefix = currentPrefix()
        val local = CompletionProvider.suggest(prefix, if (manual) 30 else 18)
        val client = clangdClient
        if (client == null) {
            editor.showSuggestions(local) { applyCompletion(it) }
            return
        }
        val cursor = editor.selectionStart.coerceAtLeast(0)
        val beforeCursor = editor.text.substring(0, cursor)
        val line = beforeCursor.count { it == '\n' }
        val column = beforeCursor.substringAfterLast('\n').length
        client.complete(editorFileUri(), line, column) { remote ->
            mainHandler.post {
                editor.showSuggestions((remote + local).distinct().take(35)) { applyCompletion(it) }
            }
        }
        if (local.isNotEmpty()) editor.showSuggestions(local) { applyCompletion(it) }
    }

    private fun applyCompletion(value: String) {
        val cursor = editor.selectionStart.coerceAtLeast(0)
        var start = cursor
        while (start > 0) {
            val char = editor.text[start - 1]
            if (!char.isLetterOrDigit() && char != '_') break
            start--
        }
        editor.text.replace(start, cursor, value)
        editor.setSelection((start + value.length).coerceAtMost(editor.text.length))
        editor.requestFocus()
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
            val content = selected.readText(Charsets.UTF_8)
            currentUri = null
            currentName = selected.relativeTo(root).invariantSeparatorsPath
            fileLabel.text = currentName
            setEditorText(content)
            renderTabs()
            refreshProjectExplorer()
            startClangdIfAvailable()
            setStatus("Opened $currentName")
        } catch (error: Exception) {
            setStatus("Open failed: ${error.message}")
        }
    }

    private fun showProjectExplorer() {
        explorerPanel.visibility = if (explorerPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        if (explorerPanel.visibility == View.VISIBLE) refreshProjectExplorer()
    }

    private fun refreshProjectExplorer() {
        if (!::explorerList.isInitialized) return
        explorerList.removeAllViews()
        val root = activeProject()
        val files = root.walkTopDown()
            .filter { it.isFile }
            .filter { !it.invariantSeparatorsPath.contains("/.kix-build/") }
            .filter { it.name != ".DS_Store" }
            .sortedBy { it.relativeTo(root).invariantSeparatorsPath.lowercase() }
            .take(300)
            .toList()
        if (files.isEmpty()) {
            explorerList.addView(TextView(this).apply {
                text = "No files yet"
                textSize = 11f
                setTextColor(Color.rgb(145, 160, 181))
                setPadding(dp(8), dp(10), dp(4), dp(8))
            })
            return
        }
        files.forEach { file ->
            val relative = file.relativeTo(root).invariantSeparatorsPath
            explorerList.addView(TextView(this).apply {
                text = relative
                textSize = 11f
                maxLines = 2
                setTextColor(if (relative == currentName) Color.WHITE else Color.rgb(174, 188, 207))
                setPadding(dp(7), dp(9), dp(3), dp(9))
                setBackgroundColor(
                    if (relative == currentName) Color.rgb(43, 61, 83) else Color.TRANSPARENT
                )
                setOnClickListener { openProjectFile(file) }
            }, LinearLayout.LayoutParams(-1, -2))
        }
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
                file.parentFile?.mkdirs()
                if (!file.exists()) file.writeText("", Charsets.UTF_8)
                currentUri = null
                currentName = name
                fileLabel.text = name
                setEditorText("")
                renderTabs()
                refreshProjectExplorer()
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
        renderTabs()
        refreshProjectExplorer()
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

    private fun openDocument() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
        }
        startActivityForResult(intent, chooseOpen)
    }

    private fun saveDocument() {
        val uri = currentUri
        if (uri != null) {
            writeToUri(uri)
            writeProjectCopy(editor.text.toString())
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/x-c++src"
            putExtra(Intent.EXTRA_TITLE, safeFileName(currentName))
        }
        startActivityForResult(intent, chooseSave)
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
            renderTabs()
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
        if (File(root, "CMakeLists.txt").isFile) {
            buildWithCmake(root)
        } else if (File(root, "app/src/main/cpp/CMakeLists.txt").isFile) {
            buildRaylibAndroidProject(root)
        } else buildSingleCppFile()
    }

    private fun buildWithCmake(root: File) {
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
                mainHandler.post {
                    appendTerminal(config.output)
                    updateProblems(config.output, config.exitCode)
                }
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
                    updateProblems(config.output + "\n" + built.output, built.exitCode)
                    outputBinary = outputDirectory.walkTopDown()
                        .firstOrNull { it.isFile && it.canExecute() && !it.name.endsWith(".so") && !it.name.endsWith(".a") }
                    setStatus(if (built.exitCode == 0) "CMake build succeeded" else "CMake build failed (${built.exitCode})")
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
        val compiler = tools.compiler()
        if (compiler == null) {
            showTerminalMessage("Import a device-compatible Android clang++ toolchain bundle before building Raylib.\n")
            setStatus("Android clang++ missing")
            updateProblems("Android clang++ toolchain is not installed.", 1)
            return
        }

        val sdk = File(root, "raylib-sdk")
        if (!File(sdk, "include/raylib.h").isFile &&
            File(tools.raylibDirectory, "include/raylib.h").isFile
        ) copyDirectory(tools.raylibDirectory, sdk)

        val abi = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
        val archive = File(sdk, "${abi}/libraylib.a")
        val sysroot = tools.sysrootDirectory
        if (!File(sdk, "include/raylib.h").isFile || !archive.isFile) {
            showTerminalMessage("Raylib SDK is missing the ${abi} library. Import the complete Raylib SDK ZIP.\n")
            setStatus("Raylib SDK missing for ${abi}")
            updateProblems("Raylib SDK library is missing for ${abi}.", 1)
            return
        }
        if (!sysroot.isDirectory) {
            showTerminalMessage("Clang sysroot missing. Import a complete toolchain ZIP containing sysroot/.\n")
            setStatus("Android sysroot missing")
            updateProblems("Android sysroot is missing from the toolchain bundle.", 1)
            return
        }

        val source = File(root, "app/src/main/cpp/main.cpp")
        if (!source.isFile) {
            showTerminalMessage("Raylib source not found: app/src/main/cpp/main.cpp\n")
            setStatus("Raylib source missing")
            updateProblems("Raylib main.cpp was not found.", 1)
            return
        }
        try {
            editorFile().writeText(editor.text.toString(), Charsets.UTF_8)
        } catch (error: Exception) {
            showTerminalMessage("Cannot save current editor buffer: ${error.message}\n")
            setStatus("Raylib source save failed")
            return
        }

        val target = if (abi == "arm64-v8a") "aarch64-linux-android23" else "armv7a-linux-androideabi23"
        val output = File(root, "app/src/main/jniLibs/${abi}/libmain.so")
        output.parentFile?.mkdirs()
        val command = listOf(
            compiler.absolutePath,
            "--target=${target}",
            "--sysroot=${sysroot.absolutePath}",
            "-std=c++17",
            "-O2",
            "-fPIC",
            "-shared",
            "-Wall",
            "-Wextra",
            "-Wl,-u,ANativeActivity_onCreate",
            "-Wl,--no-undefined",
            "-I${File(sdk, "include").absolutePath}",
            source.absolutePath,
            archive.absolutePath,
            "-llog", "-landroid", "-lEGL", "-lGLESv2", "-lOpenSLES", "-ldl", "-lm",
            "-o", output.absolutePath
        )
        toggleTerminal(true)
        appendTerminal("\n$ clang++ [Raylib/${abi}] main.cpp -> libmain.so\n")
        setStatus("Building Raylib native library for ${abi}…")
        worker.execute {
            try {
                val result = executeProcess(command, root)
                mainHandler.post {
                    appendTerminal(result.output)
                    updateProblems(result.output, result.exitCode)
                    if (result.exitCode == 0 && output.isFile && output.length() > 0L) {
                        outputBinary = output
                        setStatus("Raylib native library built for ${abi}")
                        appendTerminal(
                            "NativeActivity library: ${output.absolutePath}\n" +
                                "APK packaging still requires Android Gradle/NDK tools. " +
                                "Use the Raylib Game APKs workflow for the included 2D/3D starter APKs.\n"
                        )
                    } else {
                        outputBinary = null
                        setStatus("Raylib build failed (exit ${result.exitCode})")
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    val message = "Raylib build error: ${error.message}"
                    appendTerminal(message + "\n")
                    updateProblems(message, 1)
                    setStatus("Raylib build failed")
                }
            }
        }
    }

    private fun buildSingleCppFile() {
        val source = writeProjectCopy(editor.text.toString())
        val compiler = tools.compiler()
        if (compiler == null) {
            showTerminalMessage("BUILD BLOCKED: clang++ is not installed. Import a device-compatible compiler and runtime libraries.\n")
            setStatus("Compiler missing — install clang++")
            return
        }
        toggleTerminal(true)
        appendTerminal("\n$ clang++ ${source.name}\n")
        setStatus("Building ${source.name}…")
        worker.execute {
            try {
                val binary = File(tools.buildDirectory, source.nameWithoutExtension)
                val target = if (android.os.Process.is64Bit()) "aarch64-linux-android23" else "armv7a-linux-androideabi23"
                val command = arrayListOf(
                    compiler.absolutePath, "--target=$target", "-std=c++20", "-O0", "-g",
                    "-Wall", "-Wextra", source.absolutePath, "-o", binary.absolutePath
                )
                val sysroot = File(filesDir, "toolchain/sysroot")
                if (sysroot.isDirectory) command.add(1, "--sysroot=${sysroot.absolutePath}")
                val result = executeProcess(command, activeProject())
                mainHandler.post {
                    appendTerminal(result.output)
                    updateProblems(result.output, result.exitCode)
                    if (result.exitCode == 0 && binary.isFile) {
                        outputBinary = binary
                        setStatus("Build succeeded: ${binary.name}")
                        appendTerminal("Output: ${binary.absolutePath}\n")
                    } else {
                        outputBinary = null
                        setStatus("Build failed (exit ${result.exitCode})")
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    setStatus("Build error: ${error.message}")
                    appendTerminal("Build error: ${error.message}\n")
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

    private fun runBinary() {
        val binary = outputBinary
        if (binary == null || !binary.exists()) {
            showTerminalMessage("No executable output. Build the current source first.\n")
            setStatus("Nothing to run")
            return
        }
        if (binary.extension == "so" || binary.extension == "a" || binary.extension == "apk") {
            showTerminalMessage("This output is a native library or APK, not a console executable.\n")
            setStatus("Output cannot run as a console program")
            return
        }
        toggleTerminal(true)
        appendTerminal("\n$ ${binary.name}\n")
        worker.execute {
            try {
                binary.setExecutable(true, true)
                val result = executeProcess(listOf(binary.absolutePath), activeProject())
                mainHandler.post {
                    appendTerminal(result.output + "\n[process exited: ${result.exitCode}]\n")
                    setStatus("Program finished (exit ${result.exitCode})")
                }
            } catch (error: Exception) {
                mainHandler.post {
                    appendTerminal("Run error: ${error.message}\n")
                    setStatus("Could not run program")
                }
            }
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
    }

    private fun appendTerminal(message: String) {
        if (!::terminalOutput.isInitialized) return
        terminalOutput.append(message)
        terminalOutput.post {
            val parent = terminalOutput.parent
            if (parent is ScrollView) parent.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun showToolchainMenu() {
        val items = arrayOf(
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
                    0 -> chooseToolFile("clang++", chooseCompiler)
                    1 -> chooseToolFile("clangd", chooseClangd)
                    2 -> chooseToolFile("cmake", chooseCmake)
                    3 -> chooseToolFile("ninja", chooseNinja)
                    4 -> chooseToolFile("gdb", chooseGdb)
                    5 -> chooseRaylibSdkArchive()
                    6 -> createRaylibProject(false)
                    7 -> createRaylibProject(true)
                    8 -> chooseToolchainBundleArchive()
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
        val executable = tools.clangd() ?: return
        clangdClient?.close()
        val client = ClangdClient(executable, activeProject()) { message ->
            mainHandler.post { setStatus(message) }
        }
        if (client.start()) {
            clangdClient = client
            val source = writeProjectCopy(editor.text.toString())
            client.openDocument(source.toURI().toString(), editor.text.toString())
        }
    }

    private fun setStatus(message: String) {
        if (::status.isInitialized) status.text = message
    }

    @Deprecated("Uses the Storage Access Framework result callback for Android API 23+.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != Activity.RESULT_OK) return
        val uri = data?.data ?: return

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
