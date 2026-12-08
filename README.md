# KIX C++ Editor

KIX C++ Editor is a free, native Android C++ development environment by Khalil Xmodz.

## Current milestone: 0.2.0

- Native Android app: Kotlin interface + C++ JNI engine.
- C++ syntax highlighting, line numbers, and a compact editor optimized for phone screens.
- Auto indentation on Enter, matching bracket/quote insertion, duplicate closer skipping, and Tab / Shift+Tab indentation.
- Open and save source files with Android's Storage Access Framework.
- Project Explorer with file creation and nested project files.
- Local C++ and Raylib completion; optional Clangd Language Server Protocol integration.
- Integrated shell terminal.
- Single-file C++ compile/run integration for an imported device-native compiler.
- CMake configure/build integration with optional Ninja.
- Basic batch GDB launch for an imported device-native debugger.
- Raylib 2D and 3D Android NativeActivity starter projects.
- Separate GitHub Actions workflow to build Raylib 6.2 static libraries for ARM64 and ARM32.
- APK CI for both arm64-v8a and armeabi-v7a.

## Build the editor APK

Requirements: JDK 17, Android SDK Platform 35, Android NDK 27.2.12479018, CMake 3.22.1 and Gradle 8.9.

    gradle assembleDebug

The debug APK is generated at app/build/outputs/apk/debug/app-debug.apk.

## Raylib Android SDK

The Build Raylib Android SDK workflow builds Raylib 6.2 for both Android ABIs with the Android NDK. It uploads a KIX-Raylib-Android-SDK-6.2 artifact containing:

- include/ public headers.
- arm64-v8a/libraylib.a.
- armeabi-v7a/libraylib.a.
- The upstream Raylib license and SDK notes.

Download that artifact from the workflow run, then import the ZIP in KIX C++ Editor > Toolchain > Import Raylib SDK ZIP. The editor can generate 2D and 3D Android NativeActivity projects whose CMake files link the selected ABI's Raylib static library.

The generated Raylib game project is a standalone Android Gradle/NDK project. In this milestone, the editor creates and configures the project; packaging and installing that separate game APK still requires an Android Gradle/NDK build environment. The editor's Build button does not yet package arbitrary NativeActivity game projects.

Raylib 6.2 is open source under its upstream zlib/libpng license. See the included SDK LICENSE file.

## Clang, Clangd and C++ toolchain

The editor APK does not bundle a full LLVM/Clang distribution. A usable compiler bundle must contain Android-native executables for the app's ABI, their shared runtime libraries, Clang resource headers, C++ standard-library headers, linker tools, and a correctly laid out Android sysroot.

Do not import desktop Linux compiler binaries or the NDK host executables as Android runtime tools. An ELF file alone is not enough: its ABI and runtime dependencies must also match the phone.

At this stage, Clang++/Clangd binaries and their full dependency bundle are not published by this repository. Local completion remains available without Clangd. CMake, Ninja and GDB are optional imported executables; GDB currently runs a basic batch session rather than an interactive visual debugger.

## License

The application source is released under the MIT License. Third-party tools and libraries retain their own licenses.
