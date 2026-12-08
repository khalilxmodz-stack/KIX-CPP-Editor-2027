package com.kix.cpp

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream

class ToolchainManager(private val context: Context) {
    val binDirectory = File(context.filesDir, "toolchain/bin").apply { mkdirs() }
    val projectDirectory = File(context.filesDir, "projects").apply { mkdirs() }
    val buildDirectory = File(context.filesDir, "build").apply { mkdirs() }

    fun compiler(): File? = executable("clang++")
    fun clangd(): File? = executable("clangd")

    private fun executable(name: String): File? {
        val file = File(binDirectory, name)
        return file.takeIf { it.isFile && it.canExecute() && it.length() > 0L }
    }

    fun installFromUri(uri: Uri, targetName: String): File {
        require(targetName == "clang++" || targetName == "clangd")
        val destination = File(binDirectory, targetName)
        val temporary = File(binDirectory, "$targetName.installing")
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open selected file")
        input.use { source ->
            FileOutputStream(temporary).use { output -> source.copyTo(output) }
        }
        if (temporary.length() < 4L) {
            temporary.delete()
            throw IllegalStateException("Selected file is empty")
        }
        val header = temporary.inputStream().use { stream -> ByteArray(4).also { stream.read(it) } }
        if (header[0] != 0x7f.toByte() || header[1] != 69.toByte() ||
            header[2] != 76.toByte() || header[3] != 70.toByte()) {
            temporary.delete()
            throw IllegalStateException("Expected an Android/Linux ELF executable")
        }
        if (destination.exists() && !destination.delete()) {
            temporary.delete()
            throw IllegalStateException("Cannot replace existing tool")
        }
        if (!temporary.renameTo(destination)) {
            temporary.delete()
            throw IllegalStateException("Cannot install tool")
        }
        destination.setExecutable(true, true)
        if (!destination.canExecute()) {
            destination.delete()
            throw IllegalStateException("Android refused executable permission")
        }
        return destination
    }

    fun environment(): Map<String, String> = mapOf(
        "PATH" to (binDirectory.absolutePath + ":" + (System.getenv("PATH") ?: "")),
        "TMPDIR" to context.cacheDir.absolutePath
    )

    fun summary(): String {
        val compilerState = if (compiler() != null) "ready" else "missing"
        val clangdState = if (clangd() != null) "ready" else "missing"
        return "clang++: $compilerState  |  clangd: $clangdState"
    }
}
