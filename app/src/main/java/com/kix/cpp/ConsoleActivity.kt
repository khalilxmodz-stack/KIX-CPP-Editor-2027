package com.kix.cpp

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.io.BufferedWriter
import java.io.File
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.nio.charset.StandardCharsets
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ConsoleActivity : Activity() {
    companion object {
        const val EXTRA_COMMAND = "kix.console.command"
        const val EXTRA_WORKING_DIRECTORY = "kix.console.cwd"
        const val EXTRA_ENVIRONMENT = "kix.console.environment"
        private const val MAX_OUTPUT_CHARS = 500_000
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val outputBuffer = StringBuilder()
    @Volatile private var process: Process? = null
    @Volatile private var processWriter: BufferedWriter? = null
    @Volatile private var finished = false

    private lateinit var outputView: TextView
    private lateinit var scrollView: ScrollView
    private lateinit var inputView: EditText
    private lateinit var statusView: TextView
    private lateinit var sendButton: Button
    private lateinit var stopButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Color.BLACK
        window.navigationBarColor = Color.BLACK
        window.decorView.setBackgroundColor(Color.BLACK)
        window.setSoftInputMode(android.view.WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        buildConsole()
        startProgram()
    }

    private fun buildConsole() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4), dp(4), dp(4), dp(8))
        }
        header.addView(TextView(this).apply {
            text = "KIX CONSOLE"
            textSize = 14f
            typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            setTextColor(Color.rgb(100, 190, 255))
        }, LinearLayout.LayoutParams(0, dp(38), 1f))
        stopButton = Button(this).apply {
            text = "Stop"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(125, 48, 48)))
            setOnClickListener { stopProgram("Stopped by user.") }
        }
        header.addView(stopButton)
        header.addView(Button(this).apply {
            text = "Close"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(45, 55, 70)))
            setOnClickListener { finish() }
        })
        root.addView(header)

        statusView = TextView(this).apply {
            text = "Starting program…"
            textSize = 10f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(135, 145, 160))
            setPadding(dp(4), 0, dp(4), dp(8))
        }
        root.addView(statusView)

        scrollView = ScrollView(this).apply {
            isFillViewport = true
            isVerticalScrollBarEnabled = true
            setBackgroundColor(Color.BLACK)
        }
        outputView = TextView(this).apply {
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.rgb(225, 232, 240))
            setTextIsSelectable(true)
            setPadding(dp(5), dp(8), dp(5), dp(18))
            text = "KIX C++ Editor · Program Output\n\n"
        }
        scrollView.addView(outputView)
        root.addView(scrollView, LinearLayout.LayoutParams(-1, 0, 1f))

        val inputRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }
        inputView = EditText(this).apply {
            setSingleLine(true)
            textSize = 13f
            typeface = Typeface.MONOSPACE
            setTextColor(Color.WHITE)
            setHintTextColor(Color.rgb(115, 125, 140))
            hint = "Program input (stdin)…"
            setBackgroundColor(Color.rgb(24, 27, 33))
            setPadding(dp(10), 0, dp(8), 0)
            imeOptions = EditorInfo.IME_ACTION_SEND
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEND) {
                    sendInput()
                    true
                } else false
            }
        }
        inputRow.addView(inputView, LinearLayout.LayoutParams(0, dp(46), 1f))
        sendButton = Button(this).apply {
            text = "Send"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setBackgroundTintList(android.content.res.ColorStateList.valueOf(Color.rgb(30, 95, 150)))
            setOnClickListener { sendInput() }
        }
        inputRow.addView(sendButton)
        root.addView(inputRow)
        setContentView(root)
    }

    private fun startProgram() {
        val command = intent.getStringArrayListExtra(EXTRA_COMMAND)?.toList().orEmpty()
        if (command.isEmpty()) {
            appendOutput("[error] No executable was provided.\n")
            statusView.text = "Could not start"
            finished = true
            return
        }
        val directory = File(intent.getStringExtra(EXTRA_WORKING_DIRECTORY) ?: filesDir.absolutePath)
        val environment = intent.getStringArrayListExtra(EXTRA_ENVIRONMENT).orEmpty()
        appendOutput("$ " + command.joinToString(" ") + "\n\n")

        worker.execute {
            try {
                val builder = ProcessBuilder(command)
                    .directory(if (directory.isDirectory) directory else filesDir)
                    .redirectErrorStream(true)
                val env = builder.environment()
                environment.forEach { entry ->
                    val separator = entry.indexOf('=')
                    if (separator > 0) env[entry.substring(0, separator)] = entry.substring(separator + 1)
                }

                val started = builder.start()
                process = started
                processWriter = BufferedWriter(OutputStreamWriter(started.outputStream, StandardCharsets.UTF_8))
                mainHandler.post {
                    statusView.text = "RUNNING · " + command.last().substringAfterLast('/')
                    stopButton.isEnabled = true
                }

                InputStreamReader(started.inputStream, StandardCharsets.UTF_8).use { reader ->
                    val buffer = CharArray(2048)
                    while (true) {
                        val count = reader.read(buffer)
                        if (count < 0) break
                        if (count > 0) {
                            val chunk = String(buffer, 0, count)
                            mainHandler.post { appendOutput(chunk) }
                        }
                    }
                }
                val exitCode = started.waitFor()
                finished = true
                processWriter = null
                process = null
                mainHandler.post {
                    appendOutput("\n[process exited: " + exitCode + "]\n")
                    statusView.text = "FINISHED · exit code " + exitCode
                    stopButton.isEnabled = false
                    inputView.hint = "Program finished"
                    sendButton.isEnabled = false
                }
            } catch (error: Exception) {
                finished = true
                val message = error.message ?: error.javaClass.simpleName
                mainHandler.post {
                    appendOutput("\n[run error] " + message + "\n")
                    statusView.text = "RUN FAILED"
                    stopButton.isEnabled = false
                    sendButton.isEnabled = false
                }
            }
        }
    }

    private fun sendInput() {
        val value = inputView.text.toString()
        if (value.isEmpty() || finished) return
        try {
            val writer = processWriter
            if (writer == null) {
                appendOutput("[input unavailable: process is not accepting input]\n")
                return
            }
            writer.write(value)
            writer.newLine()
            writer.flush()
            appendOutput("> " + value + "\n")
            inputView.text.clear()
        } catch (error: Exception) {
            appendOutput("\n[input error] " + error.message + "\n")
        }
    }

    private fun appendOutput(value: String) {
        if (!::outputView.isInitialized) return
        outputBuffer.append(value)
        if (outputBuffer.length > MAX_OUTPUT_CHARS) {
            outputBuffer.delete(0, outputBuffer.length - MAX_OUTPUT_CHARS)
            val firstNewline = outputBuffer.indexOf("\n")
            if (firstNewline >= 0) outputBuffer.delete(0, firstNewline + 1)
        }
        outputView.text = outputBuffer.toString()
        scrollView.post { scrollView.fullScroll(ScrollView.FOCUS_DOWN) }
    }

    private fun stopProgram(message: String) {
        val running = process ?: return
        appendOutput("\n[" + message + "]\n")
        finished = true
        try { processWriter?.close() } catch (_: Exception) { }
        processWriter = null
        running.destroy()
        worker.execute {
            try {
                if (!running.waitFor(900, TimeUnit.MILLISECONDS)) running.destroyForcibly()
            } catch (_: Exception) {
                try { running.destroyForcibly() } catch (_: Exception) { }
            }
        }
        statusView.text = "STOPPED"
        stopButton.isEnabled = false
        sendButton.isEnabled = false
    }

    override fun onDestroy() {
        val running = process
        if (running != null) {
            try { processWriter?.close() } catch (_: Exception) { }
            try { running.destroy() } catch (_: Exception) { }
            if (running.isAlive) {
                try { running.destroyForcibly() } catch (_: Exception) { }
            }
        }
        processWriter = null
        worker.shutdownNow()
        super.onDestroy()
    }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
