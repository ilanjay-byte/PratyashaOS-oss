plugins {
    id("com.android.library")
    // See app/build.gradle.kts's own note on the AGP 9.1.1 bump — stays applied, KSP
    // (elsewhere in this project) doesn't yet support AGP's built-in Kotlin alternative.
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.agentos.llama"
    compileSdk = 34
    ndkVersion = "27.3.13750724"

    defaultConfig {
        minSdk = 26

        ndk {
            // Emulator + Firebase Test Lab target only (root CLAUDE.md) — no need
            // for x86_64/armeabi-v7a variants.
            abiFilters += "arm64-v8a"
        }

        externalNativeBuild {
            cmake {
                // Trims the vendored llama.cpp build down to just the core ggml/llama
                // libraries this JNI shim links against — no server, no CLI tools, no
                // tests/examples. GGML_NATIVE=OFF is required for cross-compilation
                // (otherwise ggml tries to autodetect the host Mac's arch, not the
                // Android target's). No explicit -march flag: the NDK toolchain's own
                // arm64-v8a baseline is safer across the emulator + a range of real
                // Test Lab devices than pinning a specific recent microarchitecture.
                //
                // CMAKE_BUILD_TYPE=RelWithDebInfo is deliberately forced regardless of
                // the surrounding Gradle debug/release variant — confirmed via
                // AGENTOS_F34_DEVICE_PLAN.md Phase 2's real-hardware audit that AGP's
                // default (CMake "Debug" for a Gradle debug build) applies genuinely
                // zero optimization flags to this module (CMAKE_CXX_FLAGS_DEBUG is
                // empty in the generated CMakeCache.txt) — measured as 125-397s per
                // classify() call on F34 with it, vs. the 1.2s budget. ggml's
                // matrix-multiply kernels need -O2 to be usable at all; this keeps
                // Kotlin/Java debuggable while fixing the actual bottleneck, rather
                // than requiring a full release build (signing config, R8, etc.) just
                // to get usable native performance during development.
                // GGML_VULKAN=ON was tried as part of AGENTOS_F34_DEVICE_PLAN.md Phase 2's
                // NPU/GPU acceleration research spike, then reverted — see the plan for the
                // full finding. Short version: llama.cpp has no NNAPI backend at all (only an
                // open upstream feature request, ggml-org/llama.cpp#23397), so Vulkan was the
                // only real lever; F34 does report genuine Vulkan 1.1 compute support, but the
                // vendored/pruned llama.cpp source tarball (see README — a tarball download,
                // not a git clone, so submodules were never fetched) is missing the
                // SPIRV-Headers dependency ggml-vulkan's CMakeLists needs, which needs `sudo
                // apt-get install spirv-headers` (and likely spirv-tools/glslang after that) —
                // blocked on sudo access this session. Left un-pursued rather than half-broken.
                arguments += listOf(
                    "-DCMAKE_BUILD_TYPE=RelWithDebInfo",
                    "-DBUILD_SHARED_LIBS=ON",
                    "-DLLAMA_BUILD_COMMON=OFF",
                    "-DLLAMA_BUILD_TESTS=OFF",
                    "-DLLAMA_BUILD_TOOLS=OFF",
                    "-DLLAMA_BUILD_EXAMPLES=OFF",
                    "-DLLAMA_BUILD_SERVER=OFF",
                    "-DLLAMA_BUILD_APP=OFF",
                    "-DGGML_LLAMAFILE=OFF",
                    "-DGGML_NATIVE=OFF",
                    "-DGGML_OPENMP=OFF",
                    "-DLLAMA_OPENSSL=OFF",
                    // Int8 dot-product + fp16 arithmetic kernels. Measured on the F34 (Exynos
                    // 1280: Cortex-A78/A55, both ARMv8.2-A with asimddp/fphp) for Qwen2-VL-2B:
                    // ~5 s per 64-px Rx-line crop vs 6-12 s with the baseline flags
                    // (phase_d/vlm_eval/F34_FEASIBILITY.md). Narrows the earlier "baseline
                    // arm64 for any Test Lab device" choice to ARMv8.2-A+ devices (most phones
                    // since 2019); a pre-v8.2 device would fault on the first dot-product kernel.
                    "-DGGML_CPU_ARM_ARCH=armv8.2-a+dotprod+fp16",
                )
            }
        }
    }

    externalNativeBuild {
        cmake {
            path("src/main/cpp/CMakeLists.txt")
            version = "3.31.6"
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

}

// See app/build.gradle.kts's own note on this block — same real "Inconsistent JVM Target
// Compatibility" error hit here too.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
}
