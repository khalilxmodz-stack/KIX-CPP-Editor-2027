package com.kix.cpp

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.ZipInputStream

class ToolchainManager(private val context: Context) {
    // Termux-compatible prefix: the archive uses usr/bin, usr/lib and usr/include.
    val toolchainDirectory = File(context.filesDir, "usr")
    val prefixDirectory = toolchainDirectory
    val binDirectory = File(prefixDirectory, "bin").apply { mkdirs() }
    val libraryDirectory = File(prefixDirectory, "lib").apply { mkdirs() }
    val includeDirectory = File(prefixDirectory, "include").apply { mkdirs() }
    val sysrootDirectory = prefixDirectory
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
    fun isToolchainReady(): Boolean =
        compiler() != null &&
            cCompiler() != null &&
            clangd() != null &&
            File(includeDirectory, "c++/v1").isDirectory &&
            File(includeDirectory, "android").isDirectory &&
            File(includeDirectory, "stdlib.h").isFile &&
            File(libraryDirectory, "libc++_shared.so").isFile

    fun hasRaylibSdk(): Boolean =
        File(raylibDirectory, "include/raylib.h").isFile &&
            File(raylibDirectory, "arm64-v8a/libraylib.a").isFile &&
            File(raylibDirectory, "armeabi-v7a/libraylib.a").isFile &&
            File(raylibDirectory, "native_app_glue/android_native_app_glue.c").isFile

    fun downloadAndInstallToolchain(): File {
        if (isToolchainReady()) return prefixDirectory
        val arch = if (android.os.Process.is64Bit()) "aarch64" else "arm"
        val archive = File(context.cacheDir, "kix-clang-" + arch + ".zip")
        try {
            downloadAsset(
                "https://github.com/khalilxmodz-stack/KIX-CPP-Editor-2027/releases/download/kix-native-toolchain-v1/kix-clang-" + arch + ".zip",
                archive,
                maxBundleBytes
            )
            return importToolchainBundle(archive)
        } finally {
            archive.delete()
        }
    }

    fun downloadAndInstallRaylibSdk(): File {
        if (hasRaylibSdk()) return raylibDirectory
        val archive = File(context.cacheDir, "kix-raylib-android-sdk.zip")
        try {
            downloadAsset(
                "https://github.com/khalilxmodz-stack/KIX-CPP-Editor-2027/releases/download/kix-raylib-6.2-sdk1/raylib-android-sdk.zip",
                archive,
                220L * 1024L * 1024L
            )
            return archive.inputStream().use { installRaylibSdk(it) }
        } finally {
            archive.delete()
        }
    }

    private fun downloadAsset(url: String, destination: File, sizeLimit: Long) {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 25000
            readTimeout = 90000
            requestMethod = "GET"
            setRequestProperty("User-Agent", "KIX-CPP-Editor/2027")
            setRequestProperty("Accept", "application/octet-stream")
        }
        val temporary = File(destination.parentFile, destination.name + ".partial")
        try {
            val response = connection.responseCode
            if (response == HttpURLConnection.HTTP_NOT_FOUND) {
                val packageName = if (url.contains("kix-clang-")) "The automatic Clang toolchain archive" else "The requested development archive"
                throw IllegalStateException(packageName + " is not published at its GitHub download URL yet (HTTP 404). The server was reached successfully; this is not an Internet connection failure.")
            }
            if (response != HttpURLConnection.HTTP_OK) {
                throw IllegalStateException("Download server returned HTTP " + response)
            }
            val length = connection.contentLengthLong
            if (length > sizeLimit) throw IllegalStateException("Download exceeds the allowed size")
            temporary.delete()
            var copied = 0L
            BufferedInputStream(connection.inputStream).use { input ->
                BufferedOutputStream(FileOutputStream(temporary)).use { output ->
                    val buffer = ByteArray(64 * 1024)
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        if (count == 0) continue
                        copied += count
                        if (copied > sizeLimit) throw IllegalStateException("Download exceeded its size limit")
                        output.write(buffer, 0, count)
                    }
                }
            }
            if (copied == 0L || (length >= 0 && copied != length)) {
                throw IllegalStateException("The downloaded archive is incomplete")
            }
            destination.delete()
            if (!temporary.renameTo(destination)) {
                temporary.copyTo(destination, overwrite = true)
                temporary.delete()
            }
        } finally {
            temporary.delete()
            connection.disconnect()
        }
    }

    fun importToolchainBundle(uri: Uri): File {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open selected toolchain ZIP")
        return input.use { installToolchainBundle(it) }
    }

    private fun importToolchainBundle(archive: File): File =
        archive.inputStream().use { installToolchainBundle(it) }

    private fun installToolchainBundle(input: InputStream): File {
        val staging = File(context.filesDir, "kix-toolchain.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        try {
            extractZipSafely(input, staging, maxBundleBytes)
            return installExtractedToolchain(staging)
        } catch (error: Exception) {
            deleteRecursively(staging)
            throw error
        }
    }

    fun importToolchainFolder(uri: Uri): File {
        val staging = File(context.filesDir, "kix-toolchain.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        try {
            val treeId = DocumentsContract.getTreeDocumentId(uri)
            val counter = FolderCopyCounter()
            copyDocumentTree(uri, treeId, staging, 0, counter)
            require(counter.files > 0) { "The selected folder is empty." }
            return installExtractedToolchain(staging)
        } catch (error: Exception) {
            deleteRecursively(staging)
            throw error
        }
    }

    private data class FolderCopyCounter(var bytes: Long = 0L, var files: Int = 0)

    private fun copyDocumentTree(
        treeUri: Uri,
        parentDocumentId: String,
        destination: File,
        depth: Int,
        counter: FolderCopyCounter
    ) {
        require(depth <= 48) { "The selected folder is nested too deeply." }
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, parentDocumentId)
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE
        )
        val cursor = context.contentResolver.query(childrenUri, projection, null, null, null)
            ?: throw IllegalStateException("Android could not read the selected folder.")
        cursor.use {
            val idColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            val mimeColumn = it.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
            while (it.moveToNext()) {
                counter.files++
                require(counter.files <= 100000) { "The selected folder contains too many entries." }
                val documentId = it.getString(idColumn)
                val name = it.getString(nameColumn) ?: ""
                val mime = it.getString(mimeColumn) ?: "application/octet-stream"
                require(name.isNotBlank() && name != "." && name != ".." &&
                    !name.contains('/') && !name.contains('\\')) {
                    "The selected folder contains an unsafe file name."
                }
                val output = File(destination, name)
                val destinationRoot = destination.canonicalPath + File.separator
                require(output.canonicalPath.startsWith(destinationRoot)) {
                    "A selected file points outside the import folder."
                }
                if (mime == DocumentsContract.Document.MIME_TYPE_DIR) {
                    require(!output.exists() || output.isDirectory) { "Duplicate folder name: " + name }
                    output.mkdirs()
                    copyDocumentTree(treeUri, documentId, output, depth + 1, counter)
                } else {
                    require(!output.exists()) { "Duplicate entry name: " + name }
                    val documentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, documentId)
                    val input = context.contentResolver.openInputStream(documentUri)
                        ?: throw IllegalStateException("Cannot read selected file: " + name)
                    input.use { source ->
                        FileOutputStream(output).use { target ->
                            val buffer = ByteArray(64 * 1024)
                            while (true) {
                                val count = source.read(buffer)
                                if (count < 0) break
                                if (count == 0) continue
                                counter.bytes += count
                                require(counter.bytes <= maxBundleBytes) {
                                    "The selected Clang folder exceeds the allowed 1.8 GB size."
                                }
                                target.write(buffer, 0, count)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun installExtractedToolchain(staging: File): File {
        val payload = File(staging, "usr").takeIf { it.isDirectory } ?: staging
        val compilerFile = File(payload, "bin/clang++")
        val cCompilerFile = File(payload, "bin/clang")
        val clangdFile = File(payload, "bin/clangd")
        verifyElfArchitecture(compilerFile)
        verifyElfArchitecture(cCompilerFile)
        verifyElfArchitecture(clangdFile)

        val metadata = File(staging, "metadata.json").takeIf { it.isFile }
            ?: File(payload, "metadata.json").takeIf { it.isFile }
        if (metadata != null) {
            val metadataText = metadata.readText(Charsets.UTF_8)
            val expectedAbi = if (android.os.Process.is64Bit()) "aarch64" else "arm"
            require(metadataText.contains("\"abi\":\"" + expectedAbi + "\"")) {
                "This toolchain archive targets another ABI. Expected " + expectedAbi
            }
        }

        require(File(payload, "include/c++/v1").isDirectory ||
            File(payload, "include/c++").isDirectory) { "Toolchain is missing libc++ C++ headers" }
        require(File(payload, "lib/clang").isDirectory) { "Toolchain is missing Clang resource headers" }
        require(File(payload, "lib/libc++_shared.so").isFile) { "Toolchain is missing libc++_shared.so" }
        require(File(payload, "include/android").isDirectory) { "Toolchain is missing Android sysroot headers" }
        require(File(payload, "include/stdlib.h").isFile) { "Toolchain is missing standard C headers" }

        setExecutableTree(File(payload, "bin"))
        val libexec = File(payload, "libexec")
        if (libexec.isDirectory) setExecutableTree(libexec)
        require(compilerFile.canExecute() && cCompilerFile.canExecute() && clangdFile.canExecute()) {
            "Could not activate clang, clang++ and clangd executables"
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
        require(isToolchainReady()) { "The installed toolchain failed its final validation" }
        return prefixDirectory
    }

    fun importRaylibSdk(uri: Uri): File {
        val input = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Cannot open selected Raylib SDK ZIP")
        return input.use { installRaylibSdk(it) }
    }

    private fun installRaylibSdk(input: InputStream): File {
        val staging = File(context.filesDir, "raylib-sdk.installing")
        deleteRecursively(staging)
        staging.mkdirs()
        extractZipSafely(input, staging, 220L * 1024L * 1024L)
        require(
            File(staging, "include/raylib.h").isFile &&
                File(staging, "arm64-v8a/libraylib.a").isFile &&
                File(staging, "armeabi-v7a/libraylib.a").isFile &&
                File(staging, "native_app_glue/android_native_app_glue.c").isFile &&
                File(staging, "native_app_glue/android_native_app_glue.h").isFile
        ) { "The downloaded Raylib SDK is incomplete or incompatible." }
        val backup = File(context.filesDir, "raylib-sdk.previous")
        deleteRecursively(backup)
        if (raylibDirectory.exists() && !raylibDirectory.renameTo(backup)) {
            deleteRecursively(staging)
            throw IllegalStateException("Cannot back up the previous Raylib SDK")
        }
        if (!staging.renameTo(raylibDirectory)) {
            if (backup.exists()) backup.renameTo(raylibDirectory)
            deleteRecursively(staging)
            throw IllegalStateException("Cannot activate the Raylib SDK")
        }
        deleteRecursively(backup)
        require(hasRaylibSdk()) { "The Raylib SDK failed its final validation" }
        return raylibDirectory
    }

    private fun extractZipSafely(source: InputStream, destination: File, sizeLimit: Long) {
        var extractedBytes = 0L
        source.use { raw ->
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
            "ANDROID_SYSROOT" to prefixDirectory.absolutePath,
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
        val sysrootState = if (File(prefixDirectory, "include/android").isDirectory) "ready" else "missing"
        return abi + " | clang++: " + state("clang++") + " | clangd: " + state("clangd") +
            " | Android sysroot: " + sysrootState + " | libc++ headers: " + headerState +
            " | Raylib SDK: " + raylibState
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
