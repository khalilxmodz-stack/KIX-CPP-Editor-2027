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

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val highlighter = SyntaxHighlighter()
    private var currentUri: Uri? = null
    private var currentName = "main.cpp"
    private var outputBinary: File? = null
    private var clangdClient: ClangdClient? = null
    private var textVersion = 1
    private var suppressChanges = false
    private var completionRunnable: Runnable? = null
    private var highlightRunnable: Runnable? = null

    private val chooseOpen = 1001
    private val chooseSave = 1002
    private val chooseCompiler = 1003
    private val chooseClangd = 1004

    companion object {
        init { System.loadLibrary("kix_engine") }
    }

    private external fun nativeEngineInfo(): String

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        tools = ToolchainManager(this)
        window.statusBarColor = Color.rgb(16, 20, 29)
        window.navigationBarColor = Color.rgb(16, 20, 29)
        buildInterface()
        setEditorText(
            "#include <iostream>\\n\\nint main() {\\n    std::cout << \\"Hello from KIX C++ Editor!\\\\n\\";\\n    return 0;\\n}\\n"
        )
        status.text = tools.summary()
        appendTerminal("KIX C++ Editor 0.1.0\\n")
        appendTerminal(nativeEngineInfo() + "\\n")
        appendTerminal("Projects: " + tools.projectDirectory.absolutePath + "\\n")
        appendTerminal("Install Android-compatible clang++ and clangd from Toolchain to enable them.\\n")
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
        val title = TextView(this).apply {
            text = "KIX C++ Editor"
            setTextColor(Color.rgb(235, 242, 252))
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
        }
        header.addView(title, LinearLayout.LayoutParams(0, dp(38), 1f))
        header.addView(TextView(this).apply {
            text = "0.1"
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
        toolbar.addView(toolButton("Open") { openDocument() })
        toolbar.addView(toolButton("Save") { saveDocument() })
        toolbar.addView(toolButton("Build") { buildCpp() })
        toolbar.addView(toolButton("Run") { runBinary() })
        toolbar.addView(toolButton("Complete") { showCompletions(true) })
        toolbar.addView(toolButton("Terminal") { toggleTerminal() })
        toolbar.addView(toolButton("Toolchain") { showToolchainMenu() })
        toolbarScroll.addView(toolbar)
        root.addView(toolbarScroll)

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
                scheduleHighlight()
                updateLineNumbers()
                scheduleLanguageServerChange()
                scheduleCompletion()
            }
        })
        editorArea.addView(editor, LinearLayout.LayoutParams(0, -1, 1f))
        root.addView(editorArea, LinearLayout.LayoutParams(-1, 0, 1f))

        terminalPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            setBackgroundColor(Color.rgb(12, 17, 25))
            setPadding(dp(10), dp(6), dp(10), dp(8))
        }
        terminalPanel.addView(TextView(this).apply {
            text = "TERMINAL  ·  project directory"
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
            singleLine = true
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

    private fun setEditorText(value: String) {
        suppressChanges = true
        editor.setText(value)
        editor.setSelection(editor.text.length)
        suppressChanges = false
        highlighter.apply(editor.text)
        updateLineNumbers()
    }

    private fun scheduleHighlight() {
        highlightRunnable?.let(mainHandler::removeCallbacks)
        val task = Runnable { highlighter.apply(editor.text) }
        highlightRunnable = task
        mainHandler.postDelayed(task, 100)
    }

    private fun updateLineNumbers() {
        val lineCount = editor.text.toString().count { it == '\\n' } + 1
        gutter.text = (1..lineCount).joinToString("\\n")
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
            if (prefix.length >= 2 || editor.text[cursor - 1] == '.') {
                showCompletions(false)
            } else {
                editor.dismissSuggestions()
            }
        }
        completionRunnable = task
        mainHandler.postDelayed(task, 180)
    }

    private fun currentPrefix(): String {
        val cursor = editor.selectionStart.coerceAtLeast(0)
        var start = cursor
        val text = editor.text
        while (start > 0) {
            val char = text[start - 1]
            if (!char.isLetterOrDigit() && char != '_') break
            start--
        }
        return text.substring(start, cursor)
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
        val line = beforeCursor.count { it == '\\n' }
        val character = beforeCursor.substringAfterLast('\\n').length
        client.complete(editorFileUri(), line, character) { remote ->
            mainHandler.post {
                val merged = (remote + local).distinct().take(35)
                editor.showSuggestions(merged) { applyCompletion(it) }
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

    private fun editorFileUri(): String =
        File(tools.projectDirectory, safeFileName(currentName)).toURI().toString()

    private fun safeFileName(name: String): String {
        val cleaned = name.substringAfterLast('/').replace(Regex("[^A-Za-z0-9_.-]"), "_")
        return cleaned.ifBlank { "main.cpp" }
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
            return
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/x-c++src"
            putExtra(Intent.EXTRA_TITLE, currentName)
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
            appendTerminal("Save failed: ${error.message}\\n")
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

    private fun writeProjectCopy(content: String): File {
        val file = File(tools.projectDirectory, safeFileName(currentName))
        file.writeText(content, Charsets.UTF_8)
        return file
    }

    private fun buildCpp() {
        val source = writeProjectCopy(editor.text.toString())
        val compiler = tools.compiler()
        if (compiler == null) {
            toggleTerminal(true)
            appendTerminal("BUILD BLOCKED: clang++ is not installed.\\n")
            appendTerminal("Use Toolchain → Install clang++ and select an Android-compatible ELF executable.\\n")
            setStatus("Compiler missing — install clang++")
            return
        }
        toggleTerminal(true)
        appendTerminal("\\n$ clang++ ${source.name}\\n")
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
                val process = ProcessBuilder(command)
                    .directory(tools.projectDirectory)
                    .redirectErrorStream(true)
                    .apply { environment().putAll(tools.environment()) }
                    .start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                val exitCode = process.waitFor()
                mainHandler.post {
                    appendTerminal(output.ifBlank {
                        if (exitCode == 0) "Build completed.\\n" else "Compiler returned no output.\\n"
                    })
                    if (exitCode == 0 && binary.isFile) {
                        outputBinary = binary
                        setStatus("Build succeeded: ${binary.name}")
                        appendTerminal("Output: ${binary.absolutePath}\\n")
                    } else {
                        setStatus("Build failed (exit $exitCode)")
                        outputBinary = null
                    }
                }
            } catch (error: Exception) {
                mainHandler.post {
                    setStatus("Build error: ${error.message}")
                    appendTerminal("Build error: ${error.message}\\n")
                }
            }
        }
    }

    private fun runBinary() {
        val binary = outputBinary
        if (binary == null || !binary.exists()) {
            toggleTerminal(true)
            appendTerminal("No build output. Build the current file first.\\n")
            setStatus("Nothing to run")
            return
        }
        toggleTerminal(true)
        appendTerminal("\\n$ ${binary.name}\\n")
        worker.execute {
            try {
                binary.setExecutable(true, true)
                val process = ProcessBuilder(binary.absolutePath)
                    .directory(tools.projectDirectory)
                    .redirectErrorStream(true)
                    .apply { environment().putAll(tools.environment()) }
                    .start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                val exitCode = process.waitFor()
                mainHandler.post {
                    appendTerminal(output + "\\n[process exited: $exitCode]\\n")
                    setStatus("Program finished (exit $exitCode)")
                }
            } catch (error: Exception) {
                mainHandler.post {
                    appendTerminal("Run error: ${error.message}\\n")
                    setStatus("Could not run program")
                }
            }
        }
    }

    private fun executeTerminalCommand() {
        val command = terminalInput.text.toString().trim()
        if (command.isEmpty()) return
        terminalInput.text.clear()
        appendTerminal("\\n$ $command\\n")
        worker.execute {
            try {
                val process = ProcessBuilder("/system/bin/sh", "-c", command)
                    .directory(tools.projectDirectory)
                    .redirectErrorStream(true)
                    .apply { environment().putAll(tools.environment()) }
                    .start()
                val output = process.inputStream.bufferedReader().use { it.readText() }
                val exitCode = process.waitFor()
                mainHandler.post {
                    appendTerminal(output + if (output.endsWith("\\n") || output.isEmpty()) "" else "\\n")
                    appendTerminal("[exit $exitCode]\\n")
                }
            } catch (error: Exception) {
                mainHandler.post { appendTerminal("Terminal error: ${error.message}\\n") }
            }
        }
    }

    private fun toggleTerminal(forceShow: Boolean? = null) {
        terminalPanel.visibility = when (forceShow) {
            true -> View.VISIBLE
            false -> View.GONE
            null -> if (terminalPanel.visibility == View.VISIBLE) View.GONE else View.VISIBLE
        }
    }

    private fun appendTerminal(text: String) {
        if (!::terminalOutput.isInitialized) return
        terminalOutput.append(text)
        terminalOutput.post {
            val scrollParent = terminalOutput.parent
            if (scrollParent is ScrollView) scrollParent.fullScroll(View.FOCUS_DOWN)
        }
    }

    private fun showToolchainMenu() {
        AlertDialog.Builder(this)
            .setTitle("Install native tools")
            .setItems(arrayOf("Install clang++ compiler", "Install clangd language server")) { _, which ->
                val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = "*/*"
                }
                startActivityForResult(intent, if (which == 0) chooseCompiler else chooseClangd)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun startClangdIfAvailable() {
        val executable = tools.clangd() ?: return
        clangdClient?.close()
        val client = ClangdClient(executable, tools.projectDirectory) { message ->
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
        when (requestCode) {
            chooseOpen -> openUri(uri)
            chooseSave -> {
                currentUri = uri
                currentName = queryDisplayName(uri) ?: currentName
                fileLabel.text = currentName
                writeToUri(uri)
            }
            chooseCompiler, chooseClangd -> {
                val name = if (requestCode == chooseCompiler) "clang++" else "clangd"
                worker.execute {
                    try {
                        val installed = tools.installFromUri(uri, name)
                        mainHandler.post {
                            appendTerminal("Installed ${installed.name} (${installed.length()} bytes)\\n")
                            setStatus(tools.summary())
                            if (name == "clangd") startClangdIfAvailable()
                        }
                    } catch (error: Exception) {
                        mainHandler.post {
                            appendTerminal("Tool installation failed: ${error.message}\\n")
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
