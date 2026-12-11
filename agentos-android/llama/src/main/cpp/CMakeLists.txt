cmake_minimum_required(VERSION 3.22)
project(agentos_llama)

# Vendored upstream source (pinned to release tag b9995) — see
# agentos-android/llama/README.md. All the LLAMA_BUILD_*/GGML_* options that
# trim this down to just the core ggml/llama libraries are set as CMake
# command-line arguments in build.gradle.kts, not here, so they apply before
# llama.cpp's own CMakeLists.txt evaluates its option() defaults.
add_subdirectory(llama.cpp)

# Milestone 2 (photo reading): llama.cpp's multimodal library, vendored from the same b9995 release
# into llama.cpp/tools/mtmd (LLAMA_BUILD_TOOLS stays OFF, so it is added here directly). Video input
# shells out to ffmpeg — not available or wanted on Android.
set(MTMD_VIDEO OFF CACHE BOOL "" FORCE)
# llama.cpp's root CMakeLists defines this in its own scope; mtmd's set_target_properties(VERSION)
# needs it here. Value mirrors the pinned release.
set(LLAMA_INSTALL_VERSION 0.0.9995)
add_subdirectory(llama.cpp/tools/mtmd)
# AgentOS patch in tools/mtmd/clip.cpp (see ../../../README.md): map the vision projector's
# weights from the file instead of reading them into anonymous memory.
target_compile_definitions(mtmd PRIVATE AGENTOS_CLIP_MMAP)

add_library(llama_jni SHARED llama_jni.cpp)

find_library(log-lib log)

target_link_libraries(llama_jni
    llama
    ggml
    ggml-cpu # ggml_threadpool_new/free for the resident context's persistent thread pool
    mtmd # image input for Qwen2-VL (nativeLoadVision / nativeGenerateWithImage)
    ${log-lib}
)
