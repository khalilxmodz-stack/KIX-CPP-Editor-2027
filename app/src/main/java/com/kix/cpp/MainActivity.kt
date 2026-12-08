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
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.app.ProgressDialog
import android.view.MotionEvent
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
    private lateinit var explorerDivider: View
    private var explorerWidthDp = 136
    private var explorerDragStartX = 0f
    private var explorerDragStartWidth = 136
    private lateinit var explorerItems: LinearLayout
    private lateinit var tabsStrip: LinearLayout
    private lateinit var problemsPanel: LinearLayout
    private lateinit var problemsOutput: TextView
    private val openTabs = mutableListOf<String>()
    private val openTabBuffers = mutableMapOf<String, String>()
    private val expandedExplorerFolders = mutableSetOf<String>("")
    private var explorerRowCount = 0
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
            setBackgroundColor(Color.rgb(15, 19, 27))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(14), dp(8), dp(12), dp(8))
            setBackgroundColor(Color.rgb(24, 29, 39))
        }
        header.addView(TextView(this).apply {
            text = "KIX  /  C++"
            setTextColor(Color.rgb(231, 239, 250))
            textSize = 17f
            typeface = Typeface.DEFAULT_BOLD
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(toolButton("▶ RUN") { runCurrentCode() }.apply {
            textSize = 12f
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(27, 112, 190)))
            contentDescription = "Compile and run the current project"
        })
        root.addView(header)

        val toolbarScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(31, 37, 49))
        }
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(7), dp(5), dp(7), dp(5))
        }
        toolbar.addView(toolButton("Explorer") { showProjectExplorer() })
        toolbar.addView(toolButton("New") { createNewFile() })
        toolbar.addView(toolButton("Open") { openDocument() })
        toolbar.addView(toolButton("Save") { saveDocument() })
        toolbar.addView(toolButton("Build") { buildCurrentProject() })
        toolbar.addView(toolButton("Tab") { editor.insertTab() })
        toolbar.addView(toolButton("Install APK") { installBuiltApk() })
        toolbar.addView(toolButton("Debug") { debugBinary() })
        toolbar.addView(toolButton("Terminal") { toggleTerminal() })
        toolbar.addView(toolButton("Problems") { showProblems() })
        toolbar.addView(toolButton("Toolchain") { showToolchainMenu() })
        toolbarScroll.addView(toolbar)
        root.addView(toolbarScroll)

        val tabsScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            setBackgroundColor(Color.rgb(21, 26, 36))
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
            setTextColor(Color.rgb(151, 166, 188))
            setPadding(dp(12), dp(6), dp(10), dp(6))
            setBackgroundColor(Color.rgb(18, 23, 32))
        }
        root.addView(fileLabel)

        val workspace = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(15, 19, 27))
        }
        explorerPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(24, 29, 39))
            setPadding(dp(7), dp(8), dp(6), dp(8))
        }
        explorerPanel.addView(TextView(this).apply {
            text = "EXPLORER"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(142, 158, 180))
            setPadding(dp(4), dp(4), 0, dp(10))
        })
        explorerPanel.addView(TextView(this).apply {
            text = activeProject().name.uppercase()
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(206, 218, 235))
            setPadding(dp(4), dp(5), 0, dp(5))
        })
        val explorerScroll = ScrollView(this)
        explorerItems = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        explorerScroll.addView(explorerItems)
        explorerPanel.addView(explorerScroll, LinearLayout.LayoutParams(-1, 0, 1f))
        val explorerActions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        explorerActions.addView(toolButton("+ File") { createNewFile() })
        explorerActions.addView(toolButton("+ Folder") { createNewFolder() })
        explorerPanel.addView(explorerActions)
        explorerWidthDp = getSharedPreferences("kix-editor-ui", MODE_PRIVATE)
            .getInt("explorer_width_dp", 136).coerceIn(88, 280)
        workspace.addView(explorerPanel, LinearLayout.LayoutParams(dp(explorerWidthDp), -1))
        explorerDivider = View(this).apply {
            setBackgroundColor(Color.rgb(47, 61, 80))
            contentDescription = "Drag left or right to resize the file explorer"
            setOnTouchListener { _, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        explorerDragStartX = event.rawX
                        explorerDragStartWidth = explorerWidthDp
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val delta = ((event.rawX - explorerDragStartX) / resources.displayMetrics.density).toInt()
                        val newWidth = (explorerDragStartWidth + delta).coerceIn(88, 280)
                        if (newWidth != explorerWidthDp) {
                            explorerWidthDp = newWidth
                            explorerPanel.layoutParams = explorerPanel.layoutParams.apply {
                                width = dp(explorerWidthDp)
                            }
                        }
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        getSharedPreferences("kix-editor-ui", MODE_PRIVATE)
                            .edit().putInt("explorer_width_dp", explorerWidthDp).apply()
                        true
                    }
                    else -> true
                }
            }
        }
        workspace.addView(explorerDivider, LinearLayout.LayoutParams(dp(14), -1))

        val editorArea = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.rgb(15, 19, 27))
        }
        gutter = TextView(this).apply {
            text = "1"
            textSize = 13f
            typeface = Typeface.MONOSPACE
            gravity = Gravity.TOP or Gravity.END
            setTextColor(Color.rgb(91, 105, 129))
            setPadding(dp(8), dp(12), dp(8), dp(24))
            setBackgroundColor(Color.rgb(19, 24, 34))
        }
        editorArea.addView(gutter, LinearLayout.LayoutParams(dp(38), -1))
        editor = CodeEditor(this)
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
            setBackgroundColor(Color.rgb(18, 23, 32))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        terminalPanel.addView(TextView(this).apply {
            text = "TERMINAL  ·  PROJECT DIRECTORY"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(111, 179, 255))
        })
        val terminalScroll = ScrollView(this)
        terminalOutput = TextView(this).apply {
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(190, 201, 219))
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
            setBackgroundColor(Color.rgb(31, 39, 52))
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
            setBackgroundColor(Color.rgb(18, 23, 32))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        problemsPanel.addView(TextView(this).apply {
            text = "PROBLEMS"
            textSize = 10f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(235, 174, 95))
        })
        problemsOutput = TextView(this).apply {
            text = "No problems detected."
            textSize = 11f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(190, 201, 219))
            setPadding(0, dp(7), 0, 0)
        }
        problemsPanel.addView(ScrollView(this).apply {
            addView(problemsOutput)
        }, LinearLayout.LayoutParams(-1, dp(105)))
        root.addView(problemsPanel)

        status = TextView(this).apply {
            textSize = 10f
            setTextColor(Color.rgb(228, 237, 250))
            setPadding(dp(12), dp(7), dp(8), dp(7))
            setBackgroundColor(Color.rgb(43, 91, 145))
        }
        root.addView(status)
        setContentView(root)
        refreshTabs()
        refreshExplorerPanel()
    }

    private fun refreshExplorerPanel() {
        if (!::explorerItems.isInitialized) return
        explorerItems.removeAllViews()
        explorerRowCount = 0
        val root = activeProject().canonicalFile
        renderExplorerDirectory(root, root, 0)
        if (explorerRowCount == 0) {
            explorerItems.addView(TextView(this).apply {
                text = "  Empty workspace"
                textSize = 11f
                setTextColor(Color.rgb(121, 137, 160))
                setPadding(dp(5), dp(10), dp(3), dp(8))
            })
        }
    }

    private fun renderExplorerDirectory(directory: File, root: File, depth: Int) {
        if (depth > 12 || explorerRowCount >= 350) return
        val ignored = setOf(".git", ".gradle", ".idea", ".kix-build", "build", ".cxx")
        val children = directory.listFiles()
            ?.filter { it.name != ".DS_Store" && !(it.isDirectory && it.name in ignored) }
            ?.sortedWith(compareBy<File>({ !it.isDirectory }, { it.name.lowercase() }))
            ?: return
        children.forEach { child ->
            if (explorerRowCount >= 350) return
            val relative = child.relativeTo(root).invariantSeparatorsPath
            val folder = child.isDirectory
            val expanded = relative in expandedExplorerFolders
            val symbol = if (folder) {
                if (expanded) "▾" else "▸"
            } else when (child.extension.lowercase()) {
                "c", "cc", "cpp", "cxx", "h", "hh", "hpp" -> "C"
                "cmake", "txt" -> "≡"
                "md" -> "M"
                "png", "jpg", "jpeg" -> "▧"
                else -> "·"
            }
            explorerItems.addView(TextView(this).apply {
                text = "  ".repeat(depth) + symbol + " " + child.name
                textSize = 11f
                maxLines = 1
                setTextColor(when {
                    relative == currentName -> Color.rgb(137, 191, 255)
                    folder -> Color.rgb(212, 179, 126)
                    else -> Color.rgb(183, 194, 212)
                })
                setPadding(dp(4), dp(7), dp(3), dp(7))
                setOnClickListener {
                    if (folder) {
                        if (expanded) expandedExplorerFolders.remove(relative)
                        else expandedExplorerFolders.add(relative)
                        refreshExplorerPanel()
                    } else openProjectFile(child)
                }
                setOnLongClickListener {
                    if (folder) {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle(child.name)
                            .setItems(arrayOf("Create file here", "Create folder here")) { _, which ->
                                if (which == 0) createNewFileIn(relative) else createNewFolderIn(relative)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    } else {
                        AlertDialog.Builder(this@MainActivity)
                            .setTitle(child.name)
                            .setItems(arrayOf("Open", "Delete")) { _, which ->
                                if (which == 0) openProjectFile(child) else deleteProjectFile(child)
                            }
                            .setNegativeButton("Cancel", null)
                            .show()
                    }
                    true
                }
            })
            explorerRowCount++
            if (folder && expanded) renderExplorerDirectory(child, root, depth + 1)
        }
    }

    private fun refreshTabs() {
        if (!::tabsStrip.isInitialized) return
        tabsStrip.removeAllViews()
        openTabs.toList().forEach { tab ->
            val active = tab == currentName
            val tabView = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setBackgroundColor(if (active) Color.rgb(39, 47, 62) else Color.TRANSPARENT)
            }
            tabView.addView(TextView(this).apply {
                text = (if (active) "● " else "  ") + tab.substringAfterLast("/")
                textSize = 11f
                setTextColor(if (active) Color.rgb(229, 239, 254) else Color.rgb(144, 157, 179))
                setPadding(dp(11), dp(8), dp(5), dp(8))
                setOnClickListener { activateTab(tab) }
            }, LinearLayout.LayoutParams(0, -2, 1f))
            tabView.addView(TextView(this).apply {
                text = "×"
                textSize = 17f
                setTextColor(Color.rgb(144, 157, 179))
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
            refreshExplorerPanel()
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
        openTabBuffers[currentName] = value
        highlighter.apply(editor.text)
        updateLineNumbers()
        if (!openTabs.contains(currentName)) openTabs.add(currentName)
        refreshTabs()
        refreshExplorerPanel()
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
            refreshExplorerPanel()
            setEditorText(content)
            startClangdIfAvailable()
            setStatus("Opened $currentName")
        } catch (error: Exception) {
            setStatus("Open failed: ${error.message}")
        }
    }

    private fun createNewFolder() = createNewFolderIn("")

    private fun createNewFolderIn(parent: String) {
        val input = EditText(this).apply { hint = "Folder name"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle(if (parent.isBlank()) "New folder" else "New folder in " + parent)
            .setView(input).setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank() || name.startsWith("/") || name.split('/').any { it.isBlank() || it == ".." }) { setStatus("Invalid folder name"); return@setPositiveButton }
                val relative = listOf(parent, name).filter { it.isNotBlank() }.joinToString("/")
                val root = activeProject().canonicalFile
                val folder = File(root, relative).canonicalFile
                if (!folder.path.startsWith(root.path + File.separator)) { setStatus("Invalid folder path"); return@setPositiveButton }
                if (!folder.exists() && !folder.mkdirs()) { setStatus("Could not create folder"); return@setPositiveButton }
                expandedExplorerFolders.add(parent)
                expandedExplorerFolders.add(relative)
                refreshExplorerPanel()
                setStatus("Created folder " + relative)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun createNewFileIn(parent: String) {
        val input = EditText(this).apply { hint = "main.cpp"; setSingleLine(true) }
        AlertDialog.Builder(this).setTitle("New file in " + parent)
            .setView(input).setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isBlank() || name.startsWith("/") || name.split('/').any { it.isBlank() || it == ".." }) { setStatus("Invalid file name"); return@setPositiveButton }
                val relative = listOf(parent, name).filter { it.isNotBlank() }.joinToString("/")
                val root = activeProject().canonicalFile
                val file = File(root, relative).canonicalFile
                if (!file.path.startsWith(root.path + File.separator) || file.isDirectory) { setStatus("Invalid project file"); return@setPositiveButton }
                file.parentFile?.mkdirs()
                if (!file.exists()) file.writeText("", Charsets.UTF_8)
                expandedExplorerFolders.add(parent)
                openProjectFile(file)
            }.setNegativeButton("Cancel", null).show()
    }

    private fun deleteProjectFile(file: File) {
        val root = activeProject().canonicalFile
        val selected = file.canonicalFile
        if (!selected.path.startsWith(root.path + File.separator) || !selected.isFile) { setStatus("Cannot delete this file"); return }
        val relative = selected.relativeTo(root).invariantSeparatorsPath
        if (relative == currentName) { setStatus("Close the active tab before deleting it"); return }
        AlertDialog.Builder(this).setTitle("Delete " + relative + "?")
            .setMessage("Remove this file from the current workspace?")
            .setPositiveButton("Delete") { _, _ ->
                if (selected.delete()) {
                    openTabs.remove(relative)
                    openTabBuffers.remove(relative)
                    refreshTabs()
                    refreshExplorerPanel()
                    setStatus("Deleted " + relative)
                } else setStatus("Could not delete file")
            }.setNegativeButton("Cancel", null).show()
    }
    private fun showProjectExplorer() {
        refreshExplorerPanel()
        if (::explorerPanel.isInitialized) {
            val visibility = if (explorerPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
            explorerPanel.visibility = visibility
            explorerDivider.visibility = visibility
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
                if (!openTabs.contains(currentName)) openTabs.add(currentName)
                refreshTabs()
                refreshExplorerPanel()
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
            refreshExplorerPanel()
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
                            AlertDialog.Builder(this)
                                .setTitle("Could not install development tools")
                                .setMessage(message + "\n\nCheck your Internet connection and try again.")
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

    private fun showToolchainMenu() {
        val items = arrayOf(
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
                    0 -> ensureRequiredTools(activeProject()) { setStatus("Development tools are ready") }
                    1 -> chooseToolFile("clang++", chooseCompiler)
                    2 -> chooseToolFile("clangd", chooseClangd)
                    3 -> chooseToolFile("cmake", chooseCmake)
                    4 -> chooseToolFile("ninja", chooseNinja)
                    5 -> chooseRaylibSdkArchive()
                    6 -> createRaylibProject(false)
                    7 -> createRaylibProject(true)
                    8 -> createRaylibProject(true)
                    9 -> chooseToolchainBundleArchive()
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
