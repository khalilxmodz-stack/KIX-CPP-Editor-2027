package com.kix.cpp

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class ToolchainManager(private val context: Context) {
    // Termux-compatible prefix: the archive uses usr/bin, usr/lib and usr/include.
    val toolchainDirectory = File(context.filesDir, "usr")
    val prefixDirectory = toolchainDirectory
    val binDirectory = File(prefixDirectory, "bin").apply { mkdirs() }
    val libraryDirectory = File(prefixDirectory, "lib").apply { mkdirs() }
    val includeDirectory = File(prefixDirectory, "include").apply { mkdirs() }
    val sysrootDirectory = context.filesDir
    val projectDirectory = File(context.filesDir, "projects").apply { mkdirs() }
    val buildDirectory = File(context.filesDir, "build").apply { mkdirs() }
    val raylibDirectory = File(context.filesDir, "raylib-sdk")
    private val legacyToolchainDirectory = File(context.filesDir, "toolchain")
    private val allowedTools = setOf("clang", "clang++", "clangd", "cmake", "ninja", "gdb")
    private val maxBundleBytes = 1800L * 1024L * 1024L

    init {
        prefixDirectory.mkdirs()
        binDirectory.mkdirs()
        libraryDirectory.mkdirs()
        includeDirectory.mkdirs()
    }

    fun compiler(): File? = executable("clang++")
    fun cCompiler(): File? = executable("clang")
    fun clangd(): File? = executable("clangd")
    fun cmake(): File? = executable("cmake")
    fun ninja(): File? = executable("ninja")
    fun debugger(): File? = executable("gdb")

    fun executable(name: String): File? {
        if (name !in allowedTools) return null
        val candidates = listOf(File(binDirectory, name), File(legacyToolchainDirectory, "bin/" + name))
        return candidates.firstOrNull { it.isFile && it.canExecute() && it.length() > 0L }
    }

    fun installToolFromUri(uri: Uri, toolName: String): File {
        require(toolName in allowedTools) { "Unsupported tool name" }
        val destination = File(binDirectory, toolName)
        val temporary = File(binDirectory, toolName + ".installing")
        context.contentResolver.openInputStream(uri)?.use { source ->
            FileOutputStream(temporary).use { output -> source.copyTo(output) }
        } ?: throw IllegalStateException("Cannot open selected file")
        verifyElfArchitecture(temporary)
        destination.delete()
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

    // Imports a complete Termux-style runtime tree, not isolated ELF binaries.
    fun importToolchainBundle(uri: Uri): File {
        val staging = File(context.filesDir, "kix-toolchain.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        extractZipSafely(uri, staging, maxBundleBytes)

        val payload = File(staging, "usr").takeIf { it.isDirectory } ?: staging
        val compilerFile = File(payload, "bin/clang++")
        val clangdFile = File(payload, "bin/clangd")
        verifyElfArchitecture(compilerFile)
        verifyElfArchitecture(clangdFile)

        val metadata = File(staging, "metadata.json").takeIf { it.isFile }
            ?: File(payload, "metadata.json").takeIf { it.isFile }
        if (metadata != null) {
            val text = metadata.readText(Charsets.UTF_8)
            val expectedAbi = if (android.os.Process.is64Bit()) "aarch64" else "arm"
            require(text.contains("\"abi\":\"" + expectedAbi + "\"")) {
                "This toolchain archive targets another ABI. Expected " + expectedAbi
            }
        }

        val hasCppHeaders = File(payload, "include/c++/v1").isDirectory ||
            File(payload, "include/c++").isDirectory
        val hasClangResourceHeaders = File(payload, "lib/clang").isDirectory
        val hasRuntime = File(payload, "lib/libc++_shared.so").isFile
        val hasAndroidHeaders = File(payload, "include/android").isDirectory
        require(hasCppHeaders) { "Toolchain is missing libc++ C++ headers" }
        require(hasClangResourceHeaders) { "Toolchain is missing Clang resource headers" }
        require(hasRuntime) { "Toolchain is missing lib/libc++_shared.so" }
        require(hasAndroidHeaders) { "Toolchain is missing Android NDK sysroot headers" }

        setExecutableTree(File(payload, "bin"))
        val libexec = File(payload, "libexec")
        if (libexec.isDirectory) setExecutableTree(libexec)
        require(compilerFile.canExecute() && clangdFile.canExecute()) {
            "Could not activate clang++ and clangd executables"
        }

        val activeStaging = if (payload == staging) staging else File(context.filesDir, "kix-toolchain-prefix.installing")
        if (activeStaging != staging) {
            deleteRecursively(activeStaging)
            if (!payload.renameTo(activeStaging)) copyDirectory(payload, activeStaging)
        }

        val backup = File(context.filesDir, "usr.previous")
        deleteRecursively(backup)
        if (prefixDirectory.exists() && !prefixDirectory.renameTo(backup)) {
            deleteRecursively(staging)
            deleteRecursively(activeStaging)
            throw IllegalStateException("Cannot back up the current toolchain prefix")
        }
        if (!activeStaging.renameTo(prefixDirectory)) {
            if (backup.exists()) backup.renameTo(prefixDirectory)
            deleteRecursively(staging)
            deleteRecursively(activeStaging)
            throw IllegalStateException("Cannot activate the new toolchain prefix")
        }
        deleteRecursively(backup)
        deleteRecursively(staging)
        return prefixDirectory
    }

    fun importRaylibSdk(uri: Uri): File {
        val staging = File(context.filesDir, "raylib-sdk.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        extractZipSafely(uri, staging, 220L * 1024L * 1024L)
        val valid = File(staging, "include/raylib.h").isFile &&
            File(staging, "arm64-v8a/libraylib.a").isFile &&
            File(staging, "armeabi-v7a/libraylib.a").isFile &&
            File(staging, "native_app_glue/android_native_app_glue.c").isFile &&
            File(staging, "native_app_glue/android_native_app_glue.h").isFile
        require(valid) {
            "Invalid Raylib SDK: both ARM libraries, headers and NativeActivity glue are required. Rebuild/download the latest SDK."
        }
        val backup = File(context.filesDir, "raylib-sdk.previous")
        deleteRecursively(backup)
        if (raylibDirectory.exists() && !raylibDirectory.renameTo(backup)) {
            deleteRecursively(staging)
            throw IllegalStateException("Cannot replace the previous Raylib SDK")
        }
        if (!staging.renameTo(raylibDirectory)) {
            if (backup.exists()) backup.renameTo(raylibDirectory)
            deleteRecursively(staging)
            throw IllegalStateException("Cannot activate Raylib SDK")
        }
        deleteRecursively(backup)
        return raylibDirectory
    }

    private fun extractZipSafely(uri: Uri, destination: File, sizeLimit: Long) {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open ZIP archive")
        var extractedBytes = 0L
        input.use { raw ->
            ZipInputStream(raw).use { zip ->
                while (true) {
                    val entry = zip.nextEntry ?: break
                    var relative = entry.name.replace('\\', '/')
                    while (relative.startsWith("./")) relative = relative.substring(2)
                    relative = relative.trimEnd('/')
                    if (relative.isBlank()) {
                        zip.closeEntry()
                        continue
                    }
                    val segments = relative.split('/')
                    require(!relative.startsWith("/") &&
                        segments.none { it == ".." || it == "." || it.isBlank() }) {
                        "Unsafe archive path: " + relative
                    }
                    val outputFile = File(destination, relative)
                    val rootPath = destination.canonicalPath + File.separator
                    require(outputFile.canonicalPath.startsWith(rootPath)) { "Archive entry escaped destination" }
                    if (entry.isDirectory) {
                        outputFile.mkdirs()
                    } else {
                        outputFile.parentFile?.mkdirs()
                        FileOutputStream(outputFile).use { output ->
                            val buffer = ByteArray(32 * 1024)
                            while (true) {
                                val count = zip.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                extractedBytes += count
                                require(extractedBytes <= sizeLimit) { "Archive expands beyond size limit" }
                                output.write(buffer, 0, count)
                            }
                        }
                    }
                    zip.closeEntry()
                }
            }
        }
    }

    private fun verifyElfArchitecture(file: File) {
        if (!file.isFile || file.length() < 20L) {
            throw IllegalStateException("Required executable is missing or too small: " + file.name)
        }
        val header = file.inputStream().use { stream ->
            ByteArray(20).also { bytes ->
                var offset = 0
                while (offset < bytes.size) {
                    val count = stream.read(bytes, offset, bytes.size - offset)
                    if (count <= 0) break
                    offset += count
                }
            }
        }
        if (header[0] != 0x7f.toByte() || header[1] != 69.toByte() ||
            header[2] != 76.toByte() || header[3] != 70.toByte()) {
            throw IllegalStateException(file.name + " is not an ELF executable")
        }
        val machine = (header[18].toInt() and 0xff) or ((header[19].toInt() and 0xff) shl 8)
        val expected = if (android.os.Process.is64Bit()) 183 else 40
        if (machine != expected) {
            val expectedName = if (expected == 183) "ARM64 (aarch64)" else "ARM32 (armv7)"
            throw IllegalStateException("Wrong binary architecture. This app requires " + expectedName)
        }
    }

    fun androidAbi(): String = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
    fun androidTarget(): String = if (android.os.Process.is64Bit()) "aarch64-linux-android23" else "armv7a-linux-androideabi23"

    fun environment(): Map<String, String> {
        val oldPath = System.getenv("PATH") ?: ""
        val oldLib = System.getenv("LD_LIBRARY_PATH") ?: ""
        return mapOf(
            "PREFIX" to prefixDirectory.absolutePath,
            "HOME" to context.filesDir.absolutePath,
            "PATH" to (binDirectory.absolutePath + ":" + oldPath),
            "LD_LIBRARY_PATH" to (libraryDirectory.absolutePath + ":" + oldLib),
            "C_INCLUDE_PATH" to includeDirectory.absolutePath,
            "CPLUS_INCLUDE_PATH" to (File(includeDirectory, "c++/v1").absolutePath + ":" + includeDirectory.absolutePath),
            "LIBRARY_PATH" to libraryDirectory.absolutePath,
            "TMPDIR" to context.cacheDir.absolutePath
        )
    }

    fun summary(): String {
        fun state(name: String) = if (executable(name) != null) "ready" else "missing"
        val headers = File(includeDirectory, "c++/v1").isDirectory
        val raylib = File(raylibDirectory, "include/raylib.h").isFile &&
            File(raylibDirectory, "native_app_glue/android_native_app_glue.c").isFile
        val abi = if (android.os.Process.is64Bit()) "ARM64" else "ARM32"
        val headerState = if (headers) "ready" else "missing"
        val raylibState = if (raylib) "ready" else "missing"
        return abi + " | clang++: " + state("clang++") + " | clangd: " + state("clangd") +
            " | libc++ headers: " + headerState + " | Raylib SDK: " + raylibState
    }

    private fun setExecutableTree(directory: File) {
        directory.walkTopDown().filter { it.isFile }.forEach { it.setExecutable(true, true) }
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

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }
}
