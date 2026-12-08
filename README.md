# KIX C++ Editor

KIX C++ Editor is a free, native Android C++ development environment by Khalil Xmodz.

## Current milestone: 0.3.0

- Native Android app: Kotlin interface + C++ JNI engine.
- C++ syntax highlighting, line numbers, and a compact editor optimized for phone screens.
- Auto indentation on Enter, matching bracket/quote insertion, duplicate closer skipping, and Tab / Shift+Tab indentation.
- Open and save source files with Android's Storage Access Framework.
- Project Explorer with file creation and nested project files.
- Multi-document editor tabs with active-tab switching and close controls.
- Problems panel populated from C++ compiler and CMake errors and warnings.
- Local C++ and Raylib completion; optional Clangd Language Server Protocol integration.
- Integrated shell terminal.
- Single-file C++ compile/run integration for an imported device-native compiler.
- CMake configure/build integration with optional Ninja.
- Basic batch GDB launch for an imported device-native debugger.
- Raylib 2D and 3D Android NativeActivity starter projects.
- Separate GitHub Actions workflow to build Raylib 6.2 static libraries for ARM64 and ARM32.
- In-app ARM32/ARM64 Raylib native-library compilation when a matching Android-native Clang bundle and sysroot are installed.
- Raylib 2D and 3D starter APK CI workflow, built for both supported ABIs.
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

The generated Raylib game project is a standalone Android NativeActivity Gradle/NDK project. The editor can compile the active project's NativeActivity shared library in-app when a matching Android-native Clang/Clangd bundle, C++ headers, Android sysroot, and Raylib SDK are installed. The editor does not yet contain an Android Gradle runtime or Android SDK/NDK packager, so it cannot turn arbitrary edited game projects into installable APKs entirely on the phone. The Raylib Game APKs GitHub Actions workflow packages the included 2D and 3D starter projects into installable debug APKs for ARM32 and ARM64.

Raylib 6.2 is open source under its upstream zlib/libpng license. See the included SDK LICENSE file.

## Clang, Clangd and C++ toolchain

The editor APK does not bundle a full LLVM/Clang distribution. A usable compiler bundle must contain Android-native executables for the app's ABI, their shared runtime libraries, Clang resource headers, C++ standard-library headers, linker tools, and a correctly laid out Android sysroot.

Do not import desktop Linux compiler binaries or the NDK host executables as Android runtime tools. An ELF file alone is not enough: its ABI and runtime dependencies must also match the phone.

At this stage, Clang++/Clangd binaries and their full dependency bundle are not published by this repository. The app validates imported executables against the phone ABI and checks the required headers/runtime layout, but users still need a correctly built Android-native toolchain ZIP. Local completion remains available without Clangd. CMake, Ninja and GDB are optional imported executables; GDB currently runs a basic batch session rather than an interactive visual debugger.

## License

The application source is released under the MIT License. Third-party tools and libraries retain their own licenses.


## Build Raylib starter APKs

The Raylib Game APKs workflow builds the Raylib 6.2 Android SDK and packages both included starter games:

- KIX-Raylib-2D-debug.apk
- KIX-Raylib-3D-debug.apk

Open GitHub → Actions → Raylib Game APKs, select the latest successful run, and download the KIX-Raylib-Game-APKs artifact. Both APKs include ARM64 and ARM32 native libraries and target Android API 23 or newer.

These are reference starter APKs. Changes made to a project stored only on the phone are not uploaded to GitHub automatically; the changed source must be supplied to a build environment before a custom game APK can be created.
