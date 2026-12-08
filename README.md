# KIX C++ Editor

KIX C++ Editor is a free, native Android C++ development environment by Khalil Xmodz.

## Editor features

- Native Android app with a Kotlin interface and C++ JNI engine.
- Dark, VS Code-inspired workspace with Explorer sidebar, file tabs, line-number gutter, toolbar and status bar.
- Integrated Terminal with a command input.
- Problems panel for compiler and CMake errors/warnings.
- C++ syntax highlighting, auto indentation, matching brackets/quotes, Tab and Shift+Tab indentation.
- Android Storage Access Framework file open/save.
- Project Explorer and multiple source tabs.
- Local C++ completion and optional Clangd Language Server Protocol integration.
- CMake build integration with optional Ninja.
- Basic batch GDB launch for imported device-native debuggers.
- Raylib 2D and 3D Android NativeActivity starter projects.

## Build the editor APK

Requirements: JDK 17, Android SDK Platform 35, Android NDK 27.2.12479018, CMake 3.22.1 and Gradle 8.9.

```bash
gradle --no-daemon assembleDebug
```

The debug APK is generated at `app/build/outputs/apk/debug/app-debug.apk`. Debug and release use the package ID `com.kix.cpp` so the compiler prefix and app-private files directory are consistent.

The Android APK workflow also compiles the binary NativeActivity manifest used by the in-app Raylib APK packager.

## Android-native Clang and Clangd distributions

The **Build KIX Clang and Clangd Toolchains** workflow builds complete Termux-compatible toolchain prefixes for two separate Android ABIs:

- `aarch64` — ARM64 Android process.
- `arm` — ARM32 / armeabi-v7a Android process.

Each archive contains a `usr/` runtime tree rather than single ELF files: Clang/Clangd executables, their shared libraries, libc++ runtime and headers, Clang resource headers, linker tools, Android headers and sysroot files. The build patches the Termux prefix to `/data/data/com.kix.cpp/files/usr`, which is KIX's app-private prefix.

Open GitHub Actions → **Build KIX Clang and Clangd Toolchains** and download the artifact matching the installed KIX app's process ABI. In KIX C++ Editor, open **Toolchain → Import complete Clang/Clangd + C++ toolchain ZIP**.

KIX detects its actual process ABI; it does not select the bundle based only on the phone CPU. A phone with a 64-bit-capable processor but a 32-bit Android OS must import the ARM32 `arm` archive. Do not import the ARM64 archive into a 32-bit app process.

The Clang toolchain workflow builds LLVM packages from the upstream Termux package recipes. It may take considerably longer than the Android app workflow.

## Raylib Android SDK

The **Build Raylib Android SDK** workflow builds Raylib 6.2 static libraries for both ARM ABIs and adds the Android NDK NativeActivity glue files. Its artifact contains:

- `include/` — Raylib public headers.
- `arm64-v8a/libraylib.a` — ARM64 static library.
- `armeabi-v7a/libraylib.a` — ARM32 static library.
- `native_app_glue/` — Android NativeActivity glue source and header.
- The upstream Raylib license and SDK notes.

Download the `KIX-Raylib-Android-SDK-6.2` artifact and import its ZIP in KIX C++ Editor → **Toolchain → Import Raylib SDK ZIP**.

## Build and run a Raylib game on Android

1. Install the Clang/Clangd archive that matches the KIX app ABI.
2. Import the Raylib SDK ZIP.
3. Create a Raylib 2D or 3D starter from the Toolchain menu.
4. Edit `app/src/main/cpp/main.cpp`.
5. Press **Build**. KIX compiles the game source and Android NativeActivity glue, links the matching Raylib static library, builds `libmain.so`, assembles an APK and signs it using a key held in Android Keystore.
6. Press **Run**. Android's package installer asks for user confirmation. After installation, KIX launches the game.

The resulting APK is written to the project's `build/KIX-Raylib-Game.apk` directory. The generated game uses the current KIX app process ABI; build separately on an ARM32 KIX app process and an ARM64 KIX app process to produce APKs for both architectures.

APK installation is deliberately user-confirmed by Android. KIX does not silently install applications. Keep KIX installed and its app data intact to preserve the locally generated signing key for subsequent game updates.

## Technical notes

- The Clang runtime bundle and Raylib SDK are separate downloads.
- ARM32 and ARM64 compiler archives are not interchangeable.
- The in-app APK packager requires the full matching toolchain and the Raylib SDK, including Android NativeActivity glue.
- The Android package installer requires permission to install apps from KIX; Android displays its own confirmation UI.
- CI success validates compilation and packaging. Testing actual game launch still requires an Android device or emulator.

## License

The application source is released under the MIT License. Third-party tools and libraries retain their own licenses. Raylib 6.2 is distributed under its upstream zlib/libpng license.


## Run versus APK export

- **Run** compiles the active C/C++ source and executes it directly; it never packages, signs, or installs an APK.
- Standalone C and C++ programs run as native console processes in the integrated terminal.
- CMake projects are configured, built, and launched from Run.
- Raylib projects compile into a native game module and open through KIX's NativeActivity runner. The same execution path supports Raylib 2D and 3D without creating an APK.
- **Build** remains a separate APK-export action for Raylib projects. **Install APK** is a separate action for a package explicitly exported by Build.
- Run requires an Android-compatible Clang toolchain and sysroot. Raylib also requires the matching Raylib SDK, NativeActivity glue, and libc++ runtime. Code using unavailable libraries or desktop-only APIs still needs compatible dependencies or porting.

## Explorer and editor

- Automatic code completion has been removed. Syntax highlighting, smart brackets, and indentation remain.
- The **Tab** toolbar key inserts indentation; hardware Tab and Shift+Tab remain supported.
- Explorer has collapsible directories, source file markers, file/folder creation, and file deletion actions.
- Tabs preserve unsaved buffers when switching and can be closed individually. At least one tab remains open.
