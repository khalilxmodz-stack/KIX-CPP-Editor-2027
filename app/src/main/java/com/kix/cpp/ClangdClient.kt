package com.kix.cpp

import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

class ClangdClient(
    private val executable: File,
    private val workingDirectory: File,
    private val onStatus: (String) -> Unit
) {
    private var process: Process? = null
    private var input: BufferedInputStream? = null
    private var output: BufferedOutputStream? = null
    private val outputLock = Any()
    private val nextId = AtomicInteger(2)
    private val callbacks = ConcurrentHashMap<Int, (List<String>) -> Unit>()
    @Volatile private var initialized = false
    @Volatile private var openedUri: String? = null
    @Volatile private var openedText: String = ""

    fun start(): Boolean {
        return try {
            val command = mutableListOf(
                executable.absolutePath,
                "--background-index=false",
                "--log=error",
                "--header-insertion=never"
            )
            val compileDatabase = File(workingDirectory, ".kix-build/compile_commands.json")
            if (compileDatabase.isFile) {
                command.add("--compile-commands-dir=${compileDatabase.parentFile?.absolutePath}")
            }
            process = ProcessBuilder(command).directory(workingDirectory).start()
            input = BufferedInputStream(process!!.inputStream)
            output = BufferedOutputStream(process!!.outputStream)
            Thread({ readLoop() }, "KIX-Clangd-LSP").apply { isDaemon = true; start() }
            Thread({
                process?.errorStream?.bufferedReader()?.useLines { lines ->
                    lines.forEach { line -> if (line.isNotBlank()) onStatus("clangd: $line") }
                }
            }, "KIX-Clangd-Errors").apply { isDaemon = true; start() }

            val params = JSONObject()
                .put("processId", android.os.Process.myPid())
                .put("rootUri", workingDirectory.toURI().toString())
                .put("capabilities", JSONObject()
                    .put("textDocument", JSONObject()
                        .put("completion", JSONObject()
                            .put("completionItem", JSONObject().put("snippetSupport", false)))))
                .put("clientInfo", JSONObject().put("name", "KIX C++ Editor").put("version", "0.1.0"))
            sendRequest(1, "initialize", params)
            onStatus("Starting Clangd language server…")
            true
        } catch (error: Exception) {
            onStatus("Clangd start failed: ${error.message}")
            false
        }
    }

    fun openDocument(uri: String, text: String) {
        openedUri = uri
        openedText = text
        if (initialized) sendDidOpen(uri, text)
    }

    private fun sendDidOpen(uri: String, text: String) {
        sendNotification("textDocument/didOpen", JSONObject()
            .put("textDocument", JSONObject()
                .put("uri", uri)
                .put("languageId", "cpp")
                .put("version", 1)
                .put("text", text)))
    }

    fun changeDocument(uri: String, version: Int, text: String) {
        if (!initialized || openedUri != uri) return
        sendNotification("textDocument/didChange", JSONObject()
            .put("textDocument", JSONObject().put("uri", uri).put("version", version))
            .put("contentChanges", JSONArray().put(JSONObject().put("text", text))))
    }

    fun complete(uri: String, line: Int, character: Int, callback: (List<String>) -> Unit) {
        if (!initialized) {
            callback(emptyList())
            return
        }
        val id = nextId.getAndIncrement()
        callbacks[id] = callback
        val params = JSONObject()
            .put("textDocument", JSONObject().put("uri", uri))
            .put("position", JSONObject().put("line", line).put("character", character))
        sendRequest(id, "textDocument/completion", params)
    }

    private fun sendRequest(id: Int, method: String, params: JSONObject) {
        send(JSONObject().put("jsonrpc", "2.0").put("id", id).put("method", method).put("params", params))
    }

    private fun sendNotification(method: String, params: JSONObject) {
        send(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params))
    }

    private fun send(message: JSONObject) {
        val bytes = message.toString().toByteArray(StandardCharsets.UTF_8)
        synchronized(outputLock) {
            val stream = output ?: return
            stream.write(("Content-Length: ${bytes.size}\r\n\r\n").toByteArray(StandardCharsets.US_ASCII))
            stream.write(bytes)
            stream.flush()
        }
    }

    private fun readLoop() {
        try {
            val stream = input ?: return
            while (!Thread.currentThread().isInterrupted) {
                var contentLength = -1
                while (true) {
                    val line = readHeaderLine(stream) ?: return
                    if (line.isEmpty()) break
                    if (line.startsWith("Content-Length:", ignoreCase = true)) {
                        contentLength = line.substringAfter(':').trim().toIntOrNull() ?: -1
                    }
                }
                if (contentLength < 0 || contentLength > 8 * 1024 * 1024) return
                val body = ByteArray(contentLength)
                var offset = 0
                while (offset < contentLength) {
                    val count = stream.read(body, offset, contentLength - offset)
                    if (count <= 0) return
                    offset += count
                }
                handleMessage(JSONObject(String(body, StandardCharsets.UTF_8)))
            }
        } catch (error: Exception) {
            onStatus("Clangd connection ended: ${error.message}")
        }
    }

    private fun readHeaderLine(stream: BufferedInputStream): String? {
        val bytes = ArrayList<Byte>()
        while (true) {
            val next = stream.read()
            if (next < 0) return if (bytes.isEmpty()) null else String(bytes.toByteArray(), StandardCharsets.US_ASCII)
            if (next == 10) break
            if (next != 13) bytes.add(next.toByte())
            if (bytes.size > 4096) throw IOException("LSP header too large")
        }
        return String(bytes.toByteArray(), StandardCharsets.US_ASCII)
    }

    private fun handleMessage(message: JSONObject) {
        val id = message.optInt("id", -1)
        if (id == 1 && message.has("result")) {
            initialized = true
            sendNotification("initialized", JSONObject())
            val uri = openedUri
            if (uri != null) sendDidOpen(uri, openedText)
            onStatus("Clangd connected")
            return
        }
        val callback = callbacks.remove(id) ?: return
        val result = message.opt("result")
        val items = when (result) {
            is JSONArray -> result
            is JSONObject -> result.optJSONArray("items") ?: JSONArray()
            else -> JSONArray()
        }
        val suggestions = ArrayList<String>()
        for (index in 0 until items.length()) {
            val item = items.optJSONObject(index) ?: continue
            val label = item.optString("label")
            if (label.isNotBlank()) suggestions.add(label)
        }
        callback(suggestions.distinct().take(40))
    }

    fun close() {
        try {
            if (initialized) sendNotification("shutdown", JSONObject())
        } catch (_: Exception) {
        }
        try { process?.destroy() } catch (_: Exception) { }
        initialized = false
        callbacks.clear()
    }
}
