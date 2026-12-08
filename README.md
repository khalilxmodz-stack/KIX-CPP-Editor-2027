# KIX C++ Editor

KIX C++ Editor is a free, native Android C++ development environment by Khalil Xmodz.

## Current milestone: 0.1.0

- Native Android application (Kotlin UI + C++ JNI library).
- C++ editor with monospace text, line-number gutter, and syntax highlighting.
- Open and save source files using Android's Storage Access Framework.
- Local C++ and Raylib completion suggestions.
- Clangd Language Server Protocol (LSP) client for completions when an Android-compatible clangd executable is installed.
- Integrated project terminal using Android's system shell.
- Build and run pipeline that invokes an installed clang++ executable.
- ARM64 (arm64-v8a) and ARM32 (armeabi-v7a) native APK builds.
- GitHub Actions debug APK build.

## Build requirements

- JDK 17
- Android SDK Platform 35
- Android NDK 27.2.12479018
- CMake 3.22.1
- Gradle 8.9

Run gradle assembleDebug. The APK is generated at app/build/outputs/apk/debug/app-debug.apk.

## Native toolchain

The APK build contains the KIX JNI engine, not the full Clang/LLVM distribution. Compiler and language-server binaries are separate, architecture-specific runtime components and are not represented as bundled.

From the app's Toolchain menu, install Android/Linux ELF executables named clang++ and clangd. They are stored privately in files/toolchain/bin/.

For working compilation, the compiler package must execute on the device ABI and include or correctly locate its Android target sysroot, linker, C++ headers, and runtime libraries. A generic desktop Linux binary or Android NDK host binary will not work on the phone. If a sysroot is supplied, place it at files/toolchain/sysroot.

Clangd is started as an LSP subprocess and receives document-open, document-change, and completion messages. Without clangd, local completion remains available.

## Notes

- The integrated terminal runs commands in the app's private projects directory.
- Files opened through Android's document picker retain their URI for saving.
- Raylib completion names are included. A Raylib Android SDK/runtime and project templates will be added in a later milestone; Raylib is not bundled in 0.1.0.
- No network permission or paid service is required by the app.

## License

The application source is released under the MIT License. Third-party toolchains retain their own licenses.
