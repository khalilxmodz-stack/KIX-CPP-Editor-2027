package com.kix.cpp

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.tukaani.xz.XZInputStream
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

class ToolchainManager(private val context: Context) {
    // Legacy KIX prefix remains supported for previously imported ZIP bundles.
    val toolchainDirectory = File(context.filesDir, "usr")
    private val importedNdkDirectory = File(context.filesDir, "ndk-arm32")
    private val ndkToolchainDirectory: File
        get() = File(importedNdkDirectory, "toolchains/llvm/prebuilt/linux-arm")
    private fun hasImportedNdkLayout(): Boolean =
        File(ndkToolchainDirectory, "bin/clang").isFile &&
            File(ndkToolchainDirectory, "bin/clang++").isFile &&
            File(ndkToolchainDirectory, "sysroot/usr/include/stdlib.h").isFile

    val prefixDirectory: File
        get() = if (hasImportedNdkLayout()) ndkToolchainDirectory else toolchainDirectory
    val binDirectory: File
        get() = File(prefixDirectory, "bin")
    val libraryDirectory: File
        get() = if (hasImportedNdkLayout()) File(ndkToolchainDirectory, "sysroot/usr/lib")
            else File(toolchainDirectory, "lib")
    val includeDirectory: File
        get() = if (hasImportedNdkLayout()) File(ndkToolchainDirectory, "sysroot/usr/include")
            else File(toolchainDirectory, "include")
    val sysrootDirectory: File
        get() = if (hasImportedNdkLayout()) File(ndkToolchainDirectory, "sysroot")
            else toolchainDirectory
    val projectDirectory = File(context.filesDir, "projects").apply { mkdirs() }
    val buildDirectory = File(context.filesDir, "build").apply { mkdirs() }
    val raylibDirectory = File(context.filesDir, "raylib-sdk")
    private val legacyToolchainDirectory = File(context.filesDir, "toolchain")
    private val allowedTools = setOf("clang", "clang++", "clangd", "cmake", "ninja", "gdb")
    private val maxBundleBytes = 1800L * 1024L * 1024L

    init {
        toolchainDirectory.mkdirs()
        File(toolchainDirectory, "bin").mkdirs()
        File(toolchainDirectory, "lib").mkdirs()
        File(toolchainDirectory, "include").mkdirs()
    }

    fun compiler(): File? = executable("clang++")
    fun cCompiler(): File? = executable("clang")
    fun clangd(): File? = executable("clangd")
    fun cmake(): File? = executable("cmake")
    fun ninja(): File? = executable("ninja")
    fun debugger(): File? = executable("gdb")

    fun executable(name: String): File? {
        if (name !in allowedTools) return null
        val candidates = listOf(
            File(binDirectory, name),
            File(toolchainDirectory, "bin/" + name),
            File(legacyToolchainDirectory, "bin/" + name)
        )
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

    // clangd is optional: the editor keeps local completion when an NDK package does not ship it.
    fun isToolchainReady(): Boolean {
        if (hasImportedNdkLayout()) {
            return compiler() != null &&
                cCompiler() != null &&
                File(includeDirectory, "c++/v1").isDirectory &&
                File(includeDirectory, "android").isDirectory &&
                File(includeDirectory, "stdlib.h").isFile &&
                File(sysrootDirectory, "usr/lib/arm-linux-androideabi").isDirectory
        }
        return compiler() != null &&
            cCompiler() != null &&
            File(includeDirectory, "c++/v1").isDirectory &&
            File(includeDirectory, "android").isDirectory &&
            File(includeDirectory, "stdlib.h").isFile &&
            File(libraryDirectory, "libc++_shared.so").isFile
    }

    // Imported binaries remain in app-private storage across normal restarts and reboots.
    fun hasImportedArm32Ndk(): Boolean =
        hasImportedNdkLayout() && isToolchainReady()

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

    /**
     * Imports the custom Android NDK r30 package built for a 32-bit ARM/Bionic host.
     * The archive is stored only temporarily; the extracted NDK is kept inside app-private storage.
     */
    fun importAndroidNdkArchive(uri: Uri): File {
        require(!android.os.Process.is64Bit()) {
            "This archive contains ARM32 host tools. Install the 32-bit KIX Editor build to use it."
        }
        val source = context.contentResolver.openInputStream(uri)
            ?: throw IllegalStateException("Android could not open the selected .tar.xz file.")
        return source.use { input ->
            installAndroidNdkTarXz(BufferedInputStream(input, 32 * 1024))
        }
    }

    private fun installAndroidNdkTarXz(source: InputStream): File {
        val extraction = File(context.filesDir, "kix-ndk-r30.extracting")
        val candidate = File(context.filesDir, "ndk-arm32.installing")
        deleteRecursively(extraction)
        deleteRecursively(candidate)
        extraction.mkdirs()
        try {
            extractTarXzSafely(source, extraction)
            val ndkRoot = locateArm32NdkRoot(extraction)
                ?: throw IllegalStateException(
                    "This archive does not contain toolchains/llvm/prebuilt/linux-arm. " +
                        "Choose custom-android-ndk-r30-armv7a-linux-androideabi.tar.xz."
                )
            val prebuilt = File(ndkRoot, "toolchains/llvm/prebuilt/linux-arm")
            val clang = File(prebuilt, "bin/clang")
            val clangxx = File(prebuilt, "bin/clang++")
            val sysroot = File(prebuilt, "sysroot")
            require(clang.isFile && clangxx.isFile) {
                "The ARM32 NDK is missing clang or clang++."
            }
            verifyElfArchitecture(clang, 40)
            verifyElfArchitecture(clangxx, 40)
            require(File(sysroot, "usr/include/stdlib.h").isFile &&
                File(sysroot, "usr/include/c++/v1").isDirectory &&
                File(sysroot, "usr/include/android").isDirectory &&
                File(sysroot, "usr/lib/arm-linux-androideabi").isDirectory) {
                "The archive is missing the ARM32 Android sysroot or libc++ headers."
            }

            if (!ndkRoot.renameTo(candidate)) {
                throw IllegalStateException("Could not prepare the extracted NDK for installation.")
            }
            deleteRecursively(extraction)

            // Run the compiler before replacing the currently installed toolchain.
            testCompiler(File(candidate, "toolchains/llvm/prebuilt/linux-arm/bin/clang"))
            testCompiler(File(candidate, "toolchains/llvm/prebuilt/linux-arm/bin/clang++"))

            val backup = File(context.filesDir, "ndk-arm32.previous")
            deleteRecursively(backup)
            if (importedNdkDirectory.exists() && !importedNdkDirectory.renameTo(backup)) {
                throw IllegalStateException("Could not back up the currently installed ARM32 NDK.")
            }
            if (!candidate.renameTo(importedNdkDirectory)) {
                if (backup.exists()) backup.renameTo(importedNdkDirectory)
                throw IllegalStateException("Could not activate the imported ARM32 NDK.")
            }
            if (!hasImportedNdkLayout() || !isToolchainReady()) {
                deleteRecursively(importedNdkDirectory)
                if (backup.exists()) backup.renameTo(importedNdkDirectory)
                throw IllegalStateException("The imported NDK failed its final validation.")
            }
            deleteRecursively(backup)
            return ndkToolchainDirectory
        } catch (error: Throwable) {
            deleteRecursively(extraction)
            deleteRecursively(candidate)
            if (error is OutOfMemoryError) {
                throw IllegalStateException(
                    "The archive needs more memory than Android allows for KIX. " +
                        "No toolchain was installed. Close other apps and retry, or use a smaller-dictionary NDK archive.",
                    error
                )
            }
            if (error is Exception) throw error
            throw IllegalStateException("Unexpected error while importing the NDK archive.", error)
        }
    }

    private fun locateArm32NdkRoot(extraction: File): File? {
        val direct = File(extraction, "toolchains/llvm/prebuilt/linux-arm/bin/clang")
        if (direct.isFile) return extraction
        return extraction.listFiles()
            ?.firstOrNull { child ->
                child.isDirectory &&
                    File(child, "toolchains/llvm/prebuilt/linux-arm/bin/clang").isFile
            }
    }

    private fun extractTarXzSafely(source: InputStream, destination: File) {
        var extractedBytes = 0L
        var entryCount = 0
        val rootPath = destination.toPath().toAbsolutePath().normalize()
        // This archive declares an XZ dictionary requiring 262248 KiB; use 272 MiB to clear that exact requirement.
        // This increases memory use and may still trigger Android OOM on devices with a tight per-app limit.
        XZInputStream(BufferedInputStream(source), 272 * 1024).use { xz ->
            TarArchiveInputStream(xz).use { tar ->
                while (true) {
                    val entry = tar.nextTarEntry ?: break
                    entryCount++
                    require(entryCount <= 150000) { "The NDK archive contains too many entries." }
                    val output = safeTarEntry(rootPath, entry.name)
                    if (output == null) {
                        if (!entry.isDirectory && entry.size > 0L) skipTarEntry(tar, entry.size)
                        continue
                    }
                    ensureNoSymlinkParents(rootPath, output.toPath())
                    when {
                        entry.isDirectory -> {
                            output.mkdirs()
                        }
                        entry.isSymbolicLink -> {
                            val link = Paths.get(entry.linkName.replace('\\', '/'))
                            require(!link.isAbsolute) { "The archive contains an absolute symbolic link." }
                            val resolved = output.toPath().parent.resolve(link).normalize()
                            require(resolved.startsWith(rootPath)) {
                                "The archive contains a symbolic link outside its extraction directory."
                            }
                            output.parentFile?.mkdirs()
                            require(!output.exists() && !Files.isSymbolicLink(output.toPath())) {
                                "Duplicate archive entry: ${entry.name}"
                            }
                            Files.createSymbolicLink(output.toPath(), link)
                        }
                        entry.isLink -> {
                            val linkTarget = safeTarEntry(rootPath, entry.linkName)
                                ?: throw IllegalStateException("Invalid hard-link target in the NDK archive.")
                            require(linkTarget.isFile) { "A hard-link target is missing: ${entry.linkName}" }
                            output.parentFile?.mkdirs()
                            require(!output.exists()) { "Duplicate archive entry: ${entry.name}" }
                            try {
                                Files.createLink(output.toPath(), linkTarget.toPath())
                            } catch (_: Exception) {
                                linkTarget.copyTo(output, overwrite = false)
                            }
                        }
                        entry.isFile -> {
                            output.parentFile?.mkdirs()
                            require(!output.exists()) { "Duplicate archive entry: ${entry.name}" }
                            FileOutputStream(output).use { target ->
                                val buffer = ByteArray(64 * 1024)
                                while (true) {
                                    val count = tar.read(buffer)
                                    if (count < 0) break
                                    if (count == 0) continue
                                    extractedBytes += count
                                    require(extractedBytes <= maxBundleBytes) {
                                        "The extracted NDK exceeds the 1.8 GB safety limit."
                                    }
                                    target.write(buffer, 0, count)
                                }
                            }
                            if ((entry.mode and 0x49) != 0) output.setExecutable(true, false)
                        }
                        else -> {
                            if (entry.size > 0L) skipTarEntry(tar, entry.size)
                        }
                    }
                }
            }
        }
        require(entryCount > 0 && extractedBytes > 0L) { "The selected archive is empty or is not a TAR.XZ package." }
    }

    private fun safeTarEntry(root: Path, rawName: String): File? {
        val clean = rawName.replace('\\', '/')
        val relative = Paths.get(clean).normalize()
        if (relative.toString().isBlank() || relative.toString() == ".") return null
        require(!relative.isAbsolute &&
            relative.toString() != ".." &&
            !relative.toString().startsWith("../")) {
            "Unsafe path in NDK archive: $rawName"
        }
        val result = root.resolve(relative).normalize()
        require(result.startsWith(root) && result != root) {
            "Archive entry escapes the selected installation directory."
        }
        return result.toFile()
    }

    private fun ensureNoSymlinkParents(root: Path, target: Path) {
        val parent = target.parent ?: return
        val relative = root.relativize(parent.normalize())
        var current = root
        for (part in relative) {
            current = current.resolve(part)
            require(!Files.isSymbolicLink(current)) {
                "The archive tries to write through a symbolic link."
            }
        }
    }

    private fun skipTarEntry(tar: TarArchiveInputStream, size: Long) {
        var remaining = size
        val buffer = ByteArray(16 * 1024)
        while (remaining > 0L) {
            val count = tar.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
            if (count < 0) break
            if (count > 0) remaining -= count
        }
    }

    private fun testCompiler(compiler: File) {
        require(compiler.isFile && compiler.canExecute()) {
            "The extracted ARM32 compiler is missing or not executable: ${compiler.name}"
        }
        val process = ProcessBuilder(compiler.absolutePath, "--version")
            .directory(compiler.parentFile)
            .redirectErrorStream(true)
            .apply {
                val existing = environment()["LD_LIBRARY_PATH"] ?: ""
                environment()["LD_LIBRARY_PATH"] =
                    File(compiler.parentFile!!.parentFile, "lib").absolutePath +
                        if (existing.isBlank()) "" else ":$existing"
            }
            .start()
        val finished = process.waitFor(45, TimeUnit.SECONDS)
        if (!finished) {
            process.destroyForcibly()
            throw IllegalStateException("${compiler.name} did not start within 45 seconds.")
        }
        val output = process.inputStream.bufferedReader().use { it.readText() }.trim()
        require(process.exitValue() == 0) {
            "${compiler.name} could not run on this Android device: " +
                output.take(900)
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

    private fun verifyElfArchitecture(
        file: File,
        expectedMachine: Int = if (android.os.Process.is64Bit()) 183 else 40
    ) {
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
        val expected = expectedMachine
        if (machine != expected) {
            val expectedName = if (expected == 183) "ARM64 (aarch64)" else "ARM32 (armv7)"
            throw IllegalStateException("Wrong binary architecture. This app requires " + expectedName)
        }
    }

    fun androidAbi(): String = if (android.os.Process.is64Bit()) "arm64-v8a" else "armeabi-v7a"
    fun androidTarget(): String = if (android.os.Process.is64Bit()) "aarch64-linux-android23" else "armv7a-linux-androideabi23"

    private fun locateSharedCxxRuntime(): File? {
        val roots = linkedSetOf(
            libraryDirectory,
            File(sysrootDirectory, "usr/lib"),
            File(ndkToolchainDirectory, "lib"),
            File(toolchainDirectory, "lib")
        )
        roots.forEach { root ->
            if (root.isFile && root.name == "libc++_shared.so") return root
            if (!root.isDirectory) return@forEach
            val runtime = try {
                root.walkTopDown()
                    .maxDepth(4)
                    .firstOrNull { it.isFile && it.name == "libc++_shared.so" }
            } catch (_: Exception) {
                null
            }
            if (runtime != null) return runtime
        }
        return null
    }

    fun environment(additionalLibraryDirectories: List<File> = emptyList()): Map<String, String> {
        val oldPath = System.getenv("PATH") ?: ""
        val oldLib = System.getenv("LD_LIBRARY_PATH") ?: ""
        val libraryPaths = linkedSetOf<String>()

        fun addLibraryDirectory(directory: File) {
            if (directory.isDirectory) libraryPaths.add(directory.absolutePath)
        }

        // Android NDK libraries are normally stored below sysroot/usr/lib/<triple>/<api>.
        // The previous implementation used only prebuilt/linux-arm/lib, which misses
        // libc++_shared.so in the ARM32 Android sysroot and causes dlopen/linker failures.
        addLibraryDirectory(File(ndkToolchainDirectory, "lib"))
        addLibraryDirectory(libraryDirectory)
        addLibraryDirectory(File(sysrootDirectory, "usr/lib"))

        val targetTriple = if (android.os.Process.is64Bit()) {
            "aarch64-linux-android"
        } else {
            "arm-linux-androideabi"
        }
        val targetLibraryDirectory = File(libraryDirectory, targetTriple)
        addLibraryDirectory(targetLibraryDirectory)
        addLibraryDirectory(File(targetLibraryDirectory, "23"))
        addLibraryDirectory(File(targetLibraryDirectory, "24"))
        addLibraryDirectory(File(targetLibraryDirectory, "29"))

        locateSharedCxxRuntime()?.parentFile?.let(::addLibraryDirectory)
        additionalLibraryDirectories.forEach(::addLibraryDirectory)

        if (oldLib.isNotBlank()) {
            oldLib.split(File.pathSeparator)
                .filter { it.isNotBlank() }
                .forEach { libraryPaths.add(it) }
        }

        return mapOf(
            "PREFIX" to prefixDirectory.absolutePath,
            "HOME" to context.filesDir.absolutePath,
            "PATH" to (binDirectory.absolutePath + ":" + oldPath),
            "LD_LIBRARY_PATH" to libraryPaths.joinToString(File.pathSeparator),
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
        val abi = if (hasImportedNdkLayout()) "ARM32 NDK r30"
            else if (android.os.Process.is64Bit()) "ARM64" else "ARM32"
        val headerState = if (headers) "ready" else "missing"
        val raylibState = if (raylib) "ready" else "missing"
        val sysrootState = if (File(sysrootDirectory, "usr/include/stdlib.h").isFile ||
            File(prefixDirectory, "include/stdlib.h").isFile) "ready" else "missing"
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
