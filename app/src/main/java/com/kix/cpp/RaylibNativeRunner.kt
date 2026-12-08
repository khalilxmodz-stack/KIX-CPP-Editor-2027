package com.kix.cpp

import java.io.File

class RaylibNativeRunner(private val tools: ToolchainManager) {
    data class Result(val library: File, val cxxRuntime: File, val abi: String, val log: String)

    fun build(projectRoot: File): Result {
        val abi = tools.androidAbi()
        val target = tools.androidTarget()
        val cxx = tools.compiler() ?: throw IllegalStateException("Android clang++ is not installed.")
        val cCompiler = tools.cCompiler() ?: cxx
        val sdk = tools.raylibDirectory
        val include = File(sdk, "include")
        val archive = File(sdk, abi + "/libraylib.a")
        val glueDir = File(sdk, "native_app_glue")
        val glueSource = File(glueDir, "android_native_app_glue.c")
        val runtime = File(tools.libraryDirectory, "libc++_shared.so")
        val sysroot = tools.sysrootDirectory
        require(File(include, "raylib.h").isFile && archive.isFile) { "Raylib headers or $abi library are missing." }
        require(glueSource.isFile) { "android_native_app_glue.c is missing from the Raylib SDK." }
        require(runtime.isFile) { "libc++_shared.so is missing from the Clang runtime." }
        require(sysroot.isDirectory) { "Android sysroot is missing." }

        val source = listOf(
            File(projectRoot, "app/src/main/cpp/main.cpp"),
            File(projectRoot, "main.cpp")
        ).firstOrNull { it.isFile } ?: throw IllegalStateException("Raylib main.cpp was not found.")
        val outDir = File(projectRoot, ".kix-build/run-" + abi).apply { mkdirs() }
        val sourceObject = File(outDir, "game.o")
        val glueObject = File(outDir, "android_native_app_glue.o")
        val library = File(outDir, "libkix_raylib_game.so")
        library.delete()
        val log = StringBuilder()

        val compileGame = listOf(
            cxx.absolutePath, "--target=$target",
            "--sysroot=${sysroot.absolutePath}",
            "-std=c++17", "-O2", "-fPIC", "-DNDEBUG",
            "-DPLATFORM_ANDROID", "-DGRAPHICS_API_OPENGL_ES2", "-stdlib=libc++",
            "-I${include.absolutePath}", "-I${glueDir.absolutePath}",
            "-I${tools.includeDirectory.absolutePath}",
            "-isystem", File(tools.includeDirectory, "c++/v1").absolutePath,
            "-c", source.absolutePath, "-o", sourceObject.absolutePath
        )
        log.append(run(compileGame, projectRoot))

        val compileGlue = listOf(
            cCompiler.absolutePath, "--target=$target", "--sysroot=${sysroot.absolutePath}",
            "-x", "c", "-std=c11", "-O2", "-fPIC",
            "-I${glueDir.absolutePath}", "-I${tools.includeDirectory.absolutePath}",
            "-c", glueSource.absolutePath, "-o", glueObject.absolutePath
        )
        log.append(run(compileGlue, projectRoot))

        val link = listOf(
            cxx.absolutePath, "--target=$target", "--sysroot=${sysroot.absolutePath}",
            "-shared", "-stdlib=libc++", "-Wl,-soname,libkix_raylib_game.so",
            "-Wl,-u,ANativeActivity_onCreate", "-Wl,--wrap=fopen", "-Wl,--no-undefined",
            sourceObject.absolutePath, glueObject.absolutePath, archive.absolutePath,
            "-L${tools.libraryDirectory.absolutePath}",
            "-landroid", "-llog", "-lEGL", "-lGLESv2", "-lOpenSLES", "-ldl", "-lm",
            "-lc++_shared", "-o", library.absolutePath
        )
        log.append(run(link, projectRoot))
        require(library.isFile && library.length() > 0L) {
            "Raylib native library was not produced.\n" + log.toString()
        }
        return Result(library, runtime, abi, log.toString())
    }

    private fun run(command: List<String>, directory: File): String {
        val process = ProcessBuilder(command)
            .directory(directory)
            .redirectErrorStream(true)
            .apply { environment().putAll(tools.environment()) }
            .start()
        val output = process.inputStream.bufferedReader().use { it.readText() }
        val exitCode = process.waitFor()
        if (exitCode != 0) {
            val name = command.firstOrNull()?.substringAfterLast('/') ?: "compiler"
            throw IllegalStateException("Command failed ($exitCode): $name\n$output")
        }
        return output + "\n"
    }
}
