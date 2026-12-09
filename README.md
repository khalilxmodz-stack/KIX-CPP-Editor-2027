# KIX C++ Editor

KIX C++ Editor is a free, native Android C++ development environment by Khalil Xmodz.

## Editor features

- Native Android app with a Kotlin interface and C++ JNI engine.
- Integrated Terminal with a command input.
- Problems panel for compiler and CMake errors/warnings.
- C++ syntax highlighting, auto indentation, matching brackets/quotes, Tab and Shift+Tab indentation.
- Expanded context-aware C/C++ completion, project symbols, standard-library APIs, Raylib APIs and headers.
- Optional Clangd Language Server Protocol completion using the active source and cursor position.
- Dedicated black KIX Console screen for live program output, exit codes and stdin input.
- Android Storage Access Framework file open/save.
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

KIX publishes ARM32 and ARM64 toolchain ZIPs as fixed GitHub Release assets. The app selects the correct ABI and automatically downloads and installs Clang/Clang++, libc++, Android headers and sysroot the first time you press **Run** or **Build**.

You can also tap the dedicated **Clang** button and choose **Select Clang folder from device**. KIX copies the complete runtime tree into its private app storage, validates the compiler architecture, C/C++ headers, Clangd, libc++ and Android sysroot, then uses that local copy for subsequent builds. The selected source folder can be removed after import. A complete toolchain ZIP can also be imported from the same Clang Manager. After a successful import, compiling and running C/C++ sources does not require an Internet connection.

KIX detects its actual process ABI; it does not select the bundle based only on the phone CPU. A phone with a 64-bit-capable processor but a 32-bit Android OS must import the ARM32 `arm` archive. Do not import the ARM64 archive into a 32-bit app process.

The Clang toolchain workflow builds LLVM packages from the upstream Termux package recipes. It may take considerably longer than the Android app workflow.

## Raylib Android SDK

The **Build Raylib Android SDK** workflow builds Raylib 6.2 static libraries for both ARM ABIs and adds the Android NDK NativeActivity glue files. Its artifact contains:

- `include/` — Raylib public headers.
- `arm64-v8a/libraylib.a` — ARM64 static library.
- `armeabi-v7a/libraylib.a` — ARM32 static library.
- `native_app_glue/` — Android NativeActivity glue source and header.
- The upstream Raylib license and SDK notes.

The Raylib SDK is published at a fixed GitHub Release URL. The first Run or Build of a Raylib project downloads and installs it automatically; no ZIP picker is needed.

## Build and run a Raylib game on Android

1. Create a Raylib 2D or 3D starter from the Toolchain menu.
2. Edit `app/src/main/cpp/main.cpp`.
3. Press **Run**. KIX downloads missing compiler/sysroot and Raylib SDK files once, compiles a native game module and opens it in the in-app NativeActivity runner without creating an APK.
4. Use **Build** only when you explicitly want an installable APK, then **Install APK** to pass it to Android for confirmation.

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
- Standalone C and C++ programs open in a dedicated black KIX Console screen. Output and errors stream live, the exit code is shown at completion, and programs can receive line-based standard input.
- CMake projects are configured, built, and launched from Run.
- Raylib projects compile into a native game module and open through KIX's NativeActivity runner. The same execution path supports Raylib 2D and 3D without creating an APK.
- **Build** remains a separate APK-export action for Raylib projects. **Install APK** is a separate action for a package explicitly exported by Build.
- Run requires an Android-compatible Clang toolchain and sysroot. Raylib also requires the matching Raylib SDK, NativeActivity glue, and libc++ runtime. Code using unavailable libraries or desktop-only APIs still needs compatible dependencies or porting.

## C++ runtime loading

- Console launches inherit an expanded Android library search path that includes the selected toolchain runtime directories and the directory containing the resolved `libc++_shared.so`.
- For imported ARM32 NDK layouts, KIX searches the Android sysroot library folders instead of assuming the C++ shared runtime is in the prebuilt toolchain's top-level `lib` directory.
- The active executable output directory is also included in `LD_LIBRARY_PATH`, so project-local shared libraries can be resolved during Run.

## IntelliSense and Console

- Local completion suggests C/C++ keywords, standard-library APIs, C library functions, Raylib APIs and constants, common headers, and declarations found in the current project.
- When Clangd is installed, KIX sends Language Server Protocol completion requests for the active file and cursor position. Local suggestions remain available without Clangd.
- Suggestions can be accepted by tapping a row, pressing hardware Enter or Tab, and selected using hardware arrow keys.
- The black KIX Console is a separate Activity. It streams stdout and stderr, displays the exit code, accepts line-based stdin and includes Stop and Close controls. It is a lightweight process console, not a full PTY terminal emulator.

## Explorer and editor

- Syntax highlighting, smart brackets, and indentation remain.
- The **Tab** toolbar key inserts indentation; hardware Tab and Shift+Tab remain supported.
- Tabs preserve unsaved buffers when switching and can be closed individually. At least one tab remains open.


## Automatic one-time development setup

Run and Build offer automatic setup when compiler files or Raylib SDK files are missing. KIX downloads the matching Clang/Clang++ runtime, libc++ headers/runtime, Android sysroot and (for Raylib projects) Raylib 6.2 Android SDK from fixed HTTPS Release URLs. The app detects its own process ABI and installs everything into its private storage. Normal use no longer needs manual ZIP imports.

The initial compiler download is large and requires Internet. Installed files are reused locally on later runs. If KIX is reinstalled or its private app data is cleared, it may need to download them again.

The header has a persistent **▶ RUN** button. The Explorer divider can be dragged left or right; the selected width is saved.

- Minimal editor workspace without a permanent file-manager sidebar; use the top Open, New File and New Folder controls.
- Editor settings include a persistent code-font size and Dark, Midnight, Blue and Light themes.
