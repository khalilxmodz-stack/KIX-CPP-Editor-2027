package com.kix.cpp

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.android.apksig.ApkSigner
import java.io.File
import java.io.FileOutputStream
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.cert.X509Certificate
import java.util.Date
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import javax.security.auth.x500.X500Principal

class RaylibGameBuilder(
    private val context: Context,
    private val tools: ToolchainManager
) {
    data class BuildResult(
        val apk: File,
        val sharedLibrary: File,
        val abi: String,
        val target: String,
        val log: String
    )

    fun build(projectRoot: File): BuildResult {
        val sdk = tools.raylibDirectory
        val abi = tools.androidAbi()
        val target = tools.androidTarget()
        val compiler = tools.compiler()
            ?: throw IllegalStateException("Install the complete KIX Clang/Clangd toolchain first.")
        val raylibArchive = File(sdk, abi + "/libraylib.a")
        val raylibHeader = File(sdk, "include/raylib.h")
        val glueSource = File(sdk, "native_app_glue/android_native_app_glue.c")
        val glueInclude = File(sdk, "native_app_glue")
        val libcxx = File(tools.libraryDirectory, "libc++_shared.so")
        val systemLibraryDirectory = if (android.os.Process.is64Bit()) "/system/lib64" else "/system/lib"
        val candidates = listOf(
            File(projectRoot, "app/src/main/cpp/main.cpp"),
            File(projectRoot, "main.cpp")
        )
        val source = candidates.firstOrNull { it.isFile }
            ?: throw IllegalStateException("No main.cpp was found in this Raylib project.")

        require(raylibHeader.isFile && raylibArchive.isFile) {
            "Raylib does not contain a library for " + abi + ". Import the matching SDK archive."
        }
        require(glueSource.isFile) { "Android NativeActivity glue is missing from the Raylib SDK." }
        require(libcxx.isFile) { "The Clang distribution is missing libc++_shared.so." }

        val buildDir = File(projectRoot, ".kix-build/raylib-" + abi).apply { mkdirs() }
        val mainObject = File(buildDir, "main.o")
        val glueObject = File(buildDir, "android_native_app_glue.o")
        val sharedLibrary = File(buildDir, "libmain.so")
        val log = StringBuilder()

        val compileMain = listOf(
            compiler.absolutePath, "--target=" + target, "--sysroot=" + tools.sysrootDirectory.absolutePath,
            "-std=c++17", "-O2", "-DNDEBUG", "-fPIC", "-DPLATFORM_ANDROID",
            "-DGRAPHICS_API_OPENGL_ES2", "-stdlib=libc++",
            "-I" + File(sdk, "include").absolutePath,
            "-I" + glueInclude.absolutePath,
            "-I" + tools.includeDirectory.absolutePath,
            "-isystem", File(tools.includeDirectory, "c++/v1").absolutePath,
            "-c", source.absolutePath, "-o", mainObject.absolutePath
        )
        log.append(run(compileMain, projectRoot))
        val clang = tools.cCompiler() ?: compiler
        val compileGlue = listOf(
            clang.absolutePath, "--target=" + target, "--sysroot=" + tools.sysrootDirectory.absolutePath,
            "-x", "c", "-std=c11", "-O2", "-fPIC",
            "-I" + glueInclude.absolutePath,
            "-I" + tools.includeDirectory.absolutePath,
            "-c", glueSource.absolutePath, "-o", glueObject.absolutePath
        )
        log.append(run(compileGlue, projectRoot))
        val link = listOf(
            compiler.absolutePath, "--target=" + target, "--sysroot=" + tools.sysrootDirectory.absolutePath,
            "-shared", "-stdlib=libc++", "-Wl,-soname,libmain.so", "-Wl,-u,ANativeActivity_onCreate",
            "-Wl,--wrap=fopen", "-Wl,--no-undefined", mainObject.absolutePath, glueObject.absolutePath,
            raylibArchive.absolutePath, "-L" + tools.libraryDirectory.absolutePath,
            "-L" + systemLibraryDirectory, "-landroid", "-llog", "-lEGL", "-lGLESv2", "-lOpenSLES", "-ldl", "-lm",
            "-lc++_shared", "-o", sharedLibrary.absolutePath
        )
        log.append(run(link, projectRoot))
        require(sharedLibrary.isFile && sharedLibrary.length() > 0L) {
            "Native game library was not produced.\n" + log.toString()
        }

        val manifest = File(buildDir, "AndroidManifest.xml")
        context.assets.open("raylib/AndroidManifest.xml").use { input ->
            manifest.outputStream().use { output -> input.copyTo(output) }
        }
        val unsigned = File(buildDir, "game-unsigned.apk")
        val signed = File(projectRoot, "build/KIX-Raylib-Game.apk")
        signed.parentFile?.mkdirs()
        unsigned.delete()
        signed.delete()
        ZipOutputStream(FileOutputStream(unsigned)).use { zip ->
            addBytes(zip, "AndroidManifest.xml", manifest.readBytes())
            val resourceTable = File(buildDir, "resources.arsc")
            try {
                context.assets.open("raylib/resources.arsc").use { input ->
                    resourceTable.outputStream().use { output -> input.copyTo(output) }
                }
            } catch (_: java.io.FileNotFoundException) {
                resourceTable.delete()
            }
            if (resourceTable.isFile && resourceTable.length() > 0L) {
                addBytes(zip, "resources.arsc", resourceTable.readBytes())
            }
            addFile(zip, "lib/" + abi + "/libmain.so", sharedLibrary)
            addFile(zip, "lib/" + abi + "/libc++_shared.so", libcxx)
        }
        signApk(unsigned, signed)
        unsigned.delete()
        require(signed.isFile && signed.length() > 0L) { "APK signing did not produce a file." }
        return BuildResult(signed, sharedLibrary, abi, target, log.toString())
    }

    private fun run(command: List<String>, directory: File): String {
        val process = ProcessBuilder(command)
            .directory(directory)
            .redirectErrorStream(true)
            .apply { environment().putAll(tools.environment()) }
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exit = process.waitFor()
        if (exit != 0) {
            val name = command.firstOrNull()?.substringAfterLast('/') ?: "compiler"
            throw IllegalStateException("Command failed (exit " + exit + "): " + name + "\n" + output)
        }
        return output + "\n"
    }

    private fun addBytes(zip: ZipOutputStream, name: String, bytes: ByteArray) {
        val crc = CRC32().apply { update(bytes) }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = bytes.size.toLong()
            compressedSize = bytes.size.toLong()
            this.crc = crc.value
        }
        zip.putNextEntry(entry)
        zip.write(bytes)
        zip.closeEntry()
    }

    private fun addFile(zip: ZipOutputStream, name: String, file: File) {
        val crc = CRC32()
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                crc.update(buffer, 0, count)
            }
        }
        val entry = ZipEntry(name).apply {
            method = ZipEntry.STORED
            size = file.length()
            compressedSize = file.length()
            this.crc = crc.value
        }
        zip.putNextEntry(entry)
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                zip.write(buffer, 0, count)
            }
        }
        zip.closeEntry()
    }

    private fun signingConfig(): ApkSigner.SignerConfig {
        val alias = "kix-raylib-game-signing"
        var keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!keyStore.containsAlias(alias)) {
            val generator = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
            val now = System.currentTimeMillis()
            val spec = KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setKeySize(2048)
                .setDigests(KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA512)
                .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
                .setCertificateSubject(X500Principal("CN=KIX Raylib Game"))
                .setCertificateSerialNumber(BigInteger.valueOf(0x4B4958L))
                .setCertificateNotBefore(Date(now - 86_400_000L))
                .setCertificateNotAfter(Date(now + 20L * 365L * 24L * 60L * 60L * 1000L))
                .build()
            generator.initialize(spec)
            generator.generateKeyPair()
            keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        }
        val privateKey = keyStore.getKey(alias, null) as PrivateKey
        val certificate = keyStore.getCertificate(alias) as X509Certificate
        return ApkSigner.SignerConfig.Builder("KIX", privateKey, listOf(certificate)).build()
    }

    private fun signApk(input: File, output: File) {
        ApkSigner.Builder(listOf(signingConfig()))
            .setInputApk(input)
            .setOutputApk(output)
            .setV1SigningEnabled(true)
            .setV2SigningEnabled(true)
            .setV3SigningEnabled(true)
            .setV4SigningEnabled(false)
            .build()
            .sign()
    }
}
