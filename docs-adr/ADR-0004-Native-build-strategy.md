# ADR-0004: Native build strategy — llama.cpp as git submodule, static linkage into libcogsack.so

## Status
Accepted (Phase 0)

## Context
Phase 0 requires proving llama.cpp inference on a real arm64 device (Success Criterion 2). The native build must:
- Compile for arm64-v8a only (PROJECT constraint)
- Use AGP externalNativeBuild/CMake via NDK r28 (28.2.13676358)
- Produce a single shared library `libcogsack.so` that the APK can load via `System.loadLibrary("cogsack")`
- Support loading a small GGUF model and printing tokens from an instrumented test

Key constraints from research (`.planning/research/llama-cpp-android.md` and `.planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md` §4):
- llama.cpp requires cross-compile flags: `GGML_NATIVE=OFF`, `GGML_OPENMP=OFF`, `GGML_LLAMAFILE=OFF`, `LLAMA_OPENSSL=OFF`
- CMake 3.22.1 pinned via AGP `externalNativeBuild.cmake.version` (within llama.cpp's supported 3.14–3.28 range)
- `useLegacyPackaging = true` is load-bearing: compressed `.so` files break ggml backend loading
- llama.cpp license is MIT (verified upstream) — ship license text, no source obligation
- Static linkage (default `BUILD_SHARED_LIBS=OFF`) yields one `libcogsack.so`, simplest packaging

## Decision
- Add llama.cpp as a git submodule at `inference/src/main/cpp/llama.cpp` (pinned to commit `2614270b2b1df64390820958f1becaa346f293be`)
- Write `inference/src/main/cpp/CMakeLists.txt` that:
  - Sets `cmake_minimum_required(VERSION 3.22)`
  - Disables llama.cpp tests/examples/server
  - Adds llama.cpp subdirectory
  - Creates `cogsack` shared library from `jni_bridge.cpp` linking `llama` and `ggml` (static)
  - Links `log` for `__android_log_print`
- Configure `inference/build.gradle.kts`:
  - `namespace = "com.cogsack.app.inference"`
  - `compileSdk = 37`, `minSdk = 26`
  - `ndk.abiFilters = arm64-v8a` only
  - `externalNativeBuild.cmake` pointing at `src/main/cpp/CMakeLists.txt` with version `3.22.1`
  - CMake arguments: the four GGML cross-compile flags
  - `packaging.jniLibs.useLegacyPackaging = true`
- Implement `jni_bridge.cpp` exporting five JNI functions for the spike surface:
  - `nativeVersion()` — returns llama.cpp version string
  - `loadModel(path, nCtx)` — initializes llama state from GGUF with mmap
  - `generate(prompt, maxTokens)` — returns concatenated token text, logs each token
  - `cancel()` — sets atomic flag checked inside generation loop
  - `unload()` — frees all resources without leaks
  - `stats()` — returns prompt ms and tokens/sec as JSON
- Create `NativeBridge.kt` with matching `external` declarations
- Add `SpikeATest.kt` instrumented test that loads a pushed GGUF and asserts non-empty token output

## Consequences
- First native build compiles all of ggml for arm64 and takes many minutes; subsequent builds only recompile `jni_bridge.cpp` (no ggml recompile after first build)
- CI must check out submodules (`actions/checkout@v4` with `submodules: true`)
- Phase 1 `LlamaEngine` builds on this JNI bridge — the Flow API, sampler params, GGUF chat templates, and grammar support are Phase 1 (R2) scope
- GPU backends (Metal/Vulkan/CL) deferred; CPU-only for v1
- License screen (Phase 7) must list llama.cpp (MIT)
- `useLegacyPackaging = true` also required by Spike B (PRoot binaries in nativeLibraryDir)

## Verification results
**PENDING DEVICE** — No arm64 device attached during execution. The native build (`./gradlew :inference:assembleDebug`) completes successfully and produces an APK containing `libcogsack.so` for arm64-v8a. Device verification steps (SpikeATest loading a GGUF, printing tokens, cancel/unload) are BLOCKED awaiting a connected real arm64 device per AGENT_RULES requirement for real-device testing of inference.

- Device model: PENDING DEVICE
- Android API level: PENDING DEVICE
- GGUF used: PENDING DEVICE
- Observed token output: PENDING DEVICE
- Test outcomes: PENDING DEVICE
- Success Criterion 2 (Spike A documented with results): PENDING DEVICE