#include "raylib.h"

int main() {
    InitWindow(960, 540, "KIX Raylib 2D");
    SetTargetFPS(60);

    float ballX = 480.0f;
    float ballY = 270.0f;
    float speedX = 180.0f;
    float speedY = 140.0f;

    while (!WindowShouldClose()) {
        const float delta = GetFrameTime();
        ballX += speedX * delta;
        ballY += speedY * delta;

        if (ballX < 24.0f || ballX > GetScreenWidth() - 24.0f) speedX *= -1.0f;
        if (ballY < 24.0f || ballY > GetScreenHeight() - 24.0f) speedY *= -1.0f;

        BeginDrawing();
        ClearBackground(Color{ 18, 24, 38, 255 });
        DrawText("KIX C++ Editor - Raylib 2D", 24, 22, 28, SKYBLUE);
        DrawCircleV(Vector2{ ballX, ballY }, 22.0f, ORANGE);
        DrawText("Edit app/src/main/cpp/main.cpp to build your own game", 24, GetScreenHeight() - 38, 16, LIGHTGRAY);
        EndDrawing();
    }

    CloseWindow();
    return 0;
}
