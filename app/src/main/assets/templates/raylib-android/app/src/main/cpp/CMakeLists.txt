cmake_minimum_required(VERSION 3.22.1)
project(KIXRaylibGame LANGUAGES C CXX)

set(CMAKE_CXX_STANDARD 17)
set(CMAKE_CXX_STANDARD_REQUIRED ON)

get_filename_component(KIX_PROJECT_ROOT "${CMAKE_CURRENT_LIST_DIR}/../../../.." ABSOLUTE)
set(KIX_RAYLIB_ROOT "${KIX_PROJECT_ROOT}/raylib-sdk")
set(KIX_RAYLIB_ARCHIVE "${KIX_RAYLIB_ROOT}/${ANDROID_ABI}/libraylib.a")

if(NOT EXISTS "${KIX_RAYLIB_ROOT}/include/raylib.h")
    message(FATAL_ERROR "Raylib headers missing. Import the KIX Raylib Android SDK ZIP.")
endif()
if(NOT EXISTS "${KIX_RAYLIB_ARCHIVE}")
    message(FATAL_ERROR "Raylib library missing for ${ANDROID_ABI}. Import the correct ARM SDK.")
endif()

add_library(raylib STATIC IMPORTED GLOBAL)
set_target_properties(raylib PROPERTIES
    IMPORTED_LOCATION "${KIX_RAYLIB_ARCHIVE}"
    INTERFACE_INCLUDE_DIRECTORIES "${KIX_RAYLIB_ROOT}/include"
)

set(NATIVE_APP_GLUE_DIR "${KIX_RAYLIB_ROOT}/native_app_glue")
if(NOT EXISTS "${NATIVE_APP_GLUE_DIR}/android_native_app_glue.c")
    message(FATAL_ERROR "Android NativeActivity glue missing from the imported Raylib SDK.")
endif()

add_library(main SHARED
    main.cpp
    "${NATIVE_APP_GLUE_DIR}/android_native_app_glue.c"
)
target_include_directories(main PRIVATE "${NATIVE_APP_GLUE_DIR}")
target_compile_options(main PRIVATE -Wall -Wextra)
target_link_options(main PRIVATE "-u" "ANativeActivity_onCreate" "-Wl,--wrap=fopen")
target_link_libraries(main PRIVATE raylib log android EGL GLESv2 OpenSLES dl m)
