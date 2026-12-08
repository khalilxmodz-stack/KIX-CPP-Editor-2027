#include "raylib.h"

int main() {
    InitWindow(960, 540, "KIX Raylib 3D");

    Camera3D camera = {};
    camera.position = Vector3{ 4.0f, 4.0f, 4.0f };
    camera.target = Vector3{ 0.0f, 1.0f, 0.0f };
    camera.up = Vector3{ 0.0f, 1.0f, 0.0f };
    camera.fovy = 45.0f;
    camera.projection = CAMERA_PERSPECTIVE;

    SetTargetFPS(60);
    while (!WindowShouldClose()) {
        UpdateCamera(&camera, CAMERA_ORBITAL);

        BeginDrawing();
        ClearBackground(Color{ 18, 24, 38, 255 });
        BeginMode3D(camera);
        DrawGrid(20, 1.0f);
        DrawCube(Vector3{ 0.0f, 1.0f, 0.0f }, 2.0f, 2.0f, 2.0f, ORANGE);
        DrawCubeWires(Vector3{ 0.0f, 1.0f, 0.0f }, 2.0f, 2.0f, 2.0f, MAROON);
        EndMode3D();
        DrawText("KIX C++ Editor - Raylib 3D", 24, 22, 28, SKYBLUE);
        EndDrawing();
    }

    CloseWindow();
    return 0;
}
