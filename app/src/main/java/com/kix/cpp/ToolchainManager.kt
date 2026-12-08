package com.kix.cpp

import android.content.Context
import android.net.Uri
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class ToolchainManager(private val context: Context) {
    val toolchainDirectory = File(context.filesDir, "toolchain")
    val binDirectory = File(toolchainDirectory, "bin").apply { mkdirs() }
    val libraryDirectory = File(toolchainDirectory, "lib").apply { mkdirs() }
    val includeDirectory = File(toolchainDirectory, "include").apply { mkdirs() }
    val sysrootDirectory = File(toolchainDirectory, "sysroot")
    val projectDirectory = File(context.filesDir, "projects").apply { mkdirs() }
    val buildDirectory = File(context.filesDir, "build").apply { mkdirs() }
    val raylibDirectory = File(context.filesDir, "raylib-sdk")

    private val allowedTools = setOf("clang++", "clangd", "cmake", "ninja", "gdb")
    private val maxBundleBytes = 600L * 1024L * 1024L

    init {
        toolchainDirectory.mkdirs()
        binDirectory.mkdirs()
        libraryDirectory.mkdirs()
        includeDirectory.mkdirs()
    }

    fun compiler(): File? = executable("clang++")
    fun clangd(): File? = executable("clangd")
    fun cmake(): File? = executable("cmake")
    fun ninja(): File? = executable("ninja")
    fun debugger(): File? = executable("gdb")

    fun executable(name: String): File? {
        if (name !in allowedTools) return null
        val file = File(binDirectory, name)
        return file.takeIf { it.isFile && it.canExecute() && it.length() > 0L }
    }

    fun installToolFromUri(uri: Uri, toolName: String): File {
        require(toolName in allowedTools) { "Unsupported tool name" }
        val destination = File(binDirectory, toolName)
        val temporary = File(binDirectory, "$toolName.installing")
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open selected file")
        input.use { source ->
            FileOutputStream(temporary).use { output -> source.copyTo(output) }
        }
        verifyElfArchitecture(temporary)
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

    // Bundle layout: bin/, lib/, include/, sysroot/. The archive is imported as one unit.
    fun importToolchainBundle(uri: Uri): File {
        val staging = File(context.filesDir, "toolchain.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        extractZipSafely(uri, staging, maxBundleBytes)

        val compilerFile = File(staging, "bin/clang++")
        val clangdFile = File(staging, "bin/clangd")
        verifyElfArchitecture(compilerFile)
        verifyElfArchitecture(clangdFile)

        val hasCppHeaders = File(staging, "include/c++").isDirectory ||
            File(staging, "sysroot/usr/include/c++").isDirectory
        val hasResourceHeaders = File(staging, "lib/clang").isDirectory
        val hasRuntimeLibraries = File(staging, "lib").listFiles()?.any {
            it.isFile && it.name.contains(".so")
        } ?: false

        require(hasCppHeaders) { "Toolchain bundle is missing C++ standard-library headers (include/c++)" }
        require(hasResourceHeaders) { "Toolchain bundle is missing Clang resource headers (lib/clang)" }
        require(hasRuntimeLibraries) { "Toolchain bundle is missing shared runtime libraries (lib/*.so)" }
        File(staging, "bin").listFiles()?.filter { it.isFile }?.forEach { it.setExecutable(true, true) }
        require(compilerFile.canExecute() && clangdFile.canExecute()) {
            "Could not mark the compiler and language server as executable"
        }

        val backup = File(context.filesDir, "toolchain.previous")
        deleteRecursively(backup)
        if (toolchainDirectory.exists() && !toolchainDirectory.renameTo(backup)) {
            deleteRecursively(staging)
            throw IllegalStateException("Cannot back up the previous toolchain")
        }
        if (!staging.renameTo(toolchainDirectory)) {
            if (backup.exists()) backup.renameTo(toolchainDirectory)
            deleteRecursively(staging)
            throw IllegalStateException("Cannot activate the new toolchain")
        }
        deleteRecursively(backup)
        return toolchainDirectory
    }

    fun importRaylibSdk(uri: Uri): File {
        val staging = File(context.filesDir, "raylib-sdk.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        extractZipSafely(uri, staging, 180L * 1024L * 1024L)

        val valid = File(staging, "include/raylib.h").isFile &&
            File(staging, "arm64-v8a/libraylib.a").isFile &&
            File(staging, "armeabi-v7a/libraylib.a").isFile
        require(valid) {
            "Invalid Raylib SDK: include/raylib.h and both ARM static libraries are required"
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
                    val relative = entry.name.replace('\\', '/')
                    val segments = relative.split('/')
                    require(
                        relative.isNotBlank() &&
                        !relative.startsWith("/") &&
                        segments.none { it == ".." || it.isBlank() }
                    ) { "Unsafe archive path: $relative" }

                    val outputFile = File(destination, relative)
                    val rootPath = destination.canonicalPath + File.separator
                    require(outputFile.canonicalPath.startsWith(rootPath)) {
                        "Archive entry escaped the destination folder"
                    }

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
                                require(extractedBytes <= sizeLimit) {
                                    "Archive expands beyond the allowed size limit"
                                }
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
            file.delete()
            throw IllegalStateException("Selected executable is missing or too small")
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
        if (
            header[0] != 0x7f.toByte() || header[1] != 69.toByte() ||
            header[2] != 76.toByte() || header[3] != 70.toByte()
        ) {
            file.delete()
            throw IllegalStateException("Expected an Android/Linux ELF executable")
        }

        val machine = (header[18].toInt() and 0xff) or
            ((header[19].toInt() and 0xff) shl 8)
        val expected = if (android.os.Process.is64Bit()) 183 else 40
        if (machine != expected) {
            file.delete()
            val expectedName = if (expected == 183) "ARM64 (aarch64)" else "ARM32 (armv7)"
            throw IllegalStateException("Wrong binary architecture. This app requires $expectedName")
        }
    }

    fun environment(): Map<String, String> = mapOf(
        "PATH" to (binDirectory.absolutePath + ":" + (System.getenv("PATH") ?: "")),
        "LD_LIBRARY_PATH" to (libraryDirectory.absolutePath + ":" + (System.getenv("LD_LIBRARY_PATH") ?: "")),
        "TMPDIR" to context.cacheDir.absolutePath
    )

    fun summary(): String {
        fun state(name: String) = if (executable(name) != null) "ready" else "missing"
        val raylib = if (
            File(raylibDirectory, "include/raylib.h").isFile &&
            File(raylibDirectory, "arm64-v8a/libraylib.a").isFile &&
            File(raylibDirectory, "armeabi-v7a/libraylib.a").isFile
        ) "ready" else "missing"
        val standardHeaders = if (
            File(includeDirectory, "c++").isDirectory ||
            File(sysrootDirectory, "usr/include/c++").isDirectory
        ) "present" else "missing"
        return "clang++: ${state("clang++")} | clangd: ${state("clangd")} | C++ headers: $standardHeaders | CMake: ${state("cmake")} | GDB: ${state("gdb")} | Raylib SDK: $raylib"
    }

    private fun deleteRecursively(file: File) {
        if (file.isDirectory) file.listFiles()?.forEach(::deleteRecursively)
        file.delete()
    }
}
