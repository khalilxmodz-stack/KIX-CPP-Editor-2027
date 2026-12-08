package com.kix.cpp

object CompletionProvider {
    private val words = listOf(
        "alignas", "alignof", "auto", "bool", "break", "case", "catch", "char",
        "class", "const", "constexpr", "continue", "default", "delete", "do",
        "double", "else", "enum", "explicit", "extern", "false", "float", "for",
        "friend", "if", "inline", "int", "long", "namespace", "new", "noexcept",
        "nullptr", "private", "protected", "public", "return", "short", "signed",
        "sizeof", "static", "struct", "switch", "template", "this", "throw", "true",
        "try", "typedef", "typename", "union", "unsigned", "using", "virtual",
        "void", "volatile", "while",
        "std::array", "std::cout", "std::cin", "std::string", "std::vector",
        "std::map", "std::unordered_map", "std::unique_ptr", "std::shared_ptr",
        "std::make_unique", "std::make_shared", "std::move", "std::sort",
        "std::thread", "std::optional", "std::filesystem", "std::chrono",
        "printf", "fprintf", "malloc", "free",
        "InitWindow", "CloseWindow", "WindowShouldClose", "SetTargetFPS",
        "BeginDrawing", "EndDrawing", "ClearBackground", "DrawText", "DrawCircle",
        "DrawRectangle", "DrawTexture", "LoadTexture", "UnloadTexture",
        "BeginMode3D", "EndMode3D", "UpdateCamera", "Camera3D", "Vector3",
        "KeyboardKey", "IsKeyDown", "IsKeyPressed", "GetFrameTime"
    )

    fun suggest(prefix: String, limit: Int = 24): List<String> =
        words.asSequence()
            .filter { prefix.isEmpty() || it.startsWith(prefix, ignoreCase = true) }
            .distinct()
            .take(limit)
            .toList()
}
