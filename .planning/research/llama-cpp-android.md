# Spike A — llama.cpp on arm64 Android

## Question
Can llama.cpp be built for arm64-v8a with the Android NDK and load/run a small GGUF on a real device, with tokens emitted from a JNI bridge?

## Findings (sources: llama.cpp docs/android.md, docs/build.md, examples/llama.android, Ertas AI guide)
- Build via NDK CMake toolchain: `-DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-28`
- Required flags: `GGML_NATIVE=OFF`, `GGML_OPENMP=OFF`, `LLAMA_OPENSSL=OFF`, `GGML_LLAMAFILE=OFF`
- Recommended perf flags: `GGML_CPU_ALL_VARIANTS=ON`, `GGML_BACKEND_DL=ON`, `GGML_CPU_KLEIDIAI=ON` (ARM), `GGML_OPENMP=ON` (ARM), `BUILD_SHARED_LIBS=ON`, `LLAMA_BUILD_COMMON=ON`
- `useLegacyPackaging = true` required in app/build.gradle.kts (else .so files stay compressed in APK and backends fail to load)
- NDK r29, CMake 3.31.6, compileSdk 36/37, JDK 17
- JNI bridge: ~8 functions; keep model/context/batch/sampler as file-level statics (one model at a time)
- llama.android example module exists as reference (check license before reusing code)

## Plan for Phase 0 Spike A
1. Add llama.cpp as git submodule under `:inference/src/main/cpp/`
2. Write `src/main/cpp/CMakeLists.txt` + `jni_bridge.cpp` (load/generate/cancel/unload + stats)
3. Configure `:inference/build.gradle.kts` with ndk, abiFilters arm64-v8a, externalNativeBuild cmake, useLegacyPackaging=true
4. Build debug APK, install on real arm64 device, load a small GGUF (e.g. 1B Q4), print tokens from native test
5. Record result in docs-adr/ (ADR for native build strategy)

## Risks
- First build compiles ggml per ABI (slow); trim abiFilters to one ABI while iterating.
- GPL-licensed code in llama.cpp? Verify license compatibility before shipping.
- RAM/OOM on 6–12 GB devices; fit estimator required.
