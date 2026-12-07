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
- Vendored llama.cpp at `inference/src/main/cpp/llama.cpp` (pinned to commit `2614270b2b1df64390820958f1becaa346f293be`, not a git submodule).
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
- Implement `jni_bridge.cpp` exporting JNI functions:
  - `nativeVersion()` — returns llama.cpp version string
  - `nativeLastError()` — returns last generate()/generateWithGrammar() error code
  - `loadModel(path, nCtx)` — initializes llama state from GGUF with mmap
  - `generate(prompt, maxTokens)` — returns concatenated token text, logs each token
  - `cancel()` — sets atomic flag checked inside generation loop (never blocks)
  - `unload()` — frees all resources without leaks (waits for in-flight generation)
  - `stats()` — returns per-generation prompt ms and tokens/sec as JSON
- Thread safety: `g_model`/`g_ctx`/`g_sampler`/`g_vocab` guarded by `std::mutex`; `g_generation_in_flight` atomic so `unload()`/`loadModel()` wait for in-flight `generate()`; `g_cancel_flag` no longer reset at generate() start so a pre-issued cancel is honoured.
- Each `generate()` clears the KV cache (`llama_memory_clear(llama_get_memory(g_ctx), true)`) and resets perf counters (`llama_perf_context_reset`) so calls are independent and stats() reports per-generation numbers.
- Limits enforced before decoding: prompt_tokens.size() > n_batch → error -2; prompt + max_tokens > n_ctx → error -3. `llama_decode` return codes 1/2/<0 are logged and surfaced via `nativeLastError()` (1/2/-1) instead of returning "".
- UTF-8 safety: `llama_token_to_piece` negative-size results are retried with the required buffer size; output returned as UTF-8 bytes.
- Create `NativeBridge.kt` with matching `external` declarations
- Add `SpikeATest.kt` instrumented test: load/generate/unload wrapped in try/finally; `testRepeatedGenerateOnOneModel` runs generate() twice on one loaded model and asserts both produce non-empty output.

## Consequences
- First native build compiles all of ggml for arm64 and takes many minutes; subsequent builds only recompile `jni_bridge.cpp` (no ggml recompile after first build)
- CI runs JVM unit tests and lint; llama.cpp is vendored (no submodule checkout needed)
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

## Device verification attempt (2026-12-03) — FAILED: SIGSEGV in `llama_decode`

The device was attached on 2026-12-03 and Spike A was attempted on a real arm64 device
(Infinix X6728B, Android 15/API 35, `arm64-v8a`, SELinux Enforcing). **This result is a FAIL,
not a pass** — the original PENDING DEVICE section above is retained verbatim as history.

| Field | Value |
|---|---|
| Device | Infinix X6728B, serial `14733405B5002246` |
| GGUF | `llama2.c-stories15M.Q4_K_M.gguf`, 20,986,944 bytes, SHA-256 prefix `212ddc793f14a6f0c90e6c2a8a22dc81` |
| Push path | `/sdcard/Android/data/com.cogsack.app.inference.test/files/model.gguf` |
| Result | Process crashed (SIGSEGV, `SEGV_MAPERR`, `0x0000168000000001`) |
| Crash stack | `llama_batch_compat::init(llama_batch_ext&, llama_batch const&, unsigned long)` → `llama_batch_compat(llama_context*, ...)` → `llama_context::decode` → `llama_decode` → `Java_com_cogsack_app_inference_NativeBridge_generate` |
| `testNativeVersion()` | passed (native library loads and version string is non-empty) |
| `testLoadModelAndGenerate()` | crashed in the first `generate()` call |
| Success Criterion 2 | **NOT MET** |

`SpikeATest` no longer returns silently when the GGUF is missing; a missing model now fails
the test. The crash is a genuine JNI/llama.cpp batch-compatibility bug in
`inference/src/main/cpp/jni_bridge.cpp` (the `llama_batch_ext*` calls followed by a
`reinterpret_cast<llama_batch*>` passed to `llama_decode`), not a test-setup problem.

Phase 0 plans are 3/3 executed, but the **Phase 0 acceptance gate remains open**. Fixing
this crash and re-running the device test is tracked as plan **00-04 (Fix Spike A crash)**,
which must complete before Phase 1 starts. No emulator or `run-as` evidence is being
counted as a substitute for this real-device result.

## Resolution (2026-12-03, plan 00-04) — PASSED on device

**Root cause (confirmed, not guessed):** `llama_batch_ext` (declared in
`inference/src/main/cpp/llama.cpp/src/llama-batch.h`) is a C++ object holding
`std::vector` and `std::unordered_set` members. The 00-02 bridge filled that object with
`llama_batch_ext_add_token()` and then passed it to `llama_decode()` via
`reinterpret_cast<struct llama_batch*>(g_batch)`. The two types are not
layout-compatible; `llama_decode` → `llama_context::decode` →
`llama_batch_compat::init` read garbage `token`/`pos`/`seq_id` pointers from the cast,
causing `SEGV_MAPERR` at `0x168000000001`. The tombstone's faulting register `x8` held
exactly that bogus pointer, and the top three native frames were all inside the batch
conversion, with no CPU/OS/allocator frame. This rules out the other hypotheses checked
before changing code: the context/model/sampler pointers were valid (loadModel succeeded
and `testNativeVersion` passed), there was no OOM/mmap failure (20 MB GGUF, `n_ctx=2048`
on a 3.8 GB device), and the build uses NDK clang defaults with `GGML_NATIVE=OFF` — no
`-march=native`, dotprod/i8mm/SVE flags were present.

**Fix:** `jni_bridge.cpp` no longer uses `llama_batch_ext`. Each decode now builds a plain,
layout-correct `llama_batch` on the stack from owned `std::vector<llama_token>` and
`std::vector<int8_t>` logits, with `pos`/`n_seq_id`/`seq_id` left null so pinned llama.cpp
auto-generates positions from the KV cache (contiguous across calls), and with the logits
flag set only on the final token so `llama_sampler_sample(ctx, -1)` reads its output.
`llama_backend_init()` is called once before model load, and all failure paths clear the
file-level pointers. No CMake flags, packaging, dependencies or later-phase features
changed. `llama_decode` is deprecated in this llama.cpp revision (warning only); Phase 1
may migrate to `llama_process`, but it is not a correctness issue for the spike.

| Field | Result |
|---|---|
| Date | 2026-12-03 |
| Device | Infinix X6728B, serial `14733405B5002246`, Android 15/API 35, `arm64-v8a` |
| GGUF | `llama2.c-stories15M.Q4_K_M.gguf`, 20,986,944 bytes (SHA-256 prefix `212ddc793f14a6f0c90e6c2a8a22dc81`) |
| Command | `./gradlew :inference:connectedDebugAndroidTest` (plus direct `adb shell am instrument -w` transcript) |
| `testNativeVersion()` | PASS |
| `testLoadModelAndGenerate()` | PASS, non-empty output asserted, no SIGSEGV |
| Native output | logcat tag `CogSackSpike`: `model loaded: n_ctx=2048 n_batch=512` followed by token pieces (`world`, `Her`, `was`, `so`, `excited`, `to`, `be`, …) |
| Test result | `OK (2 tests)`, Time ≈ 3.0 s, 0 failures |
| Verification build | `./gradlew :inference:connectedDebugAndroidTest :sandbox:testDebugUnitTest :sandbox:connectedDebugAndroidTest assembleDebug` — **BUILD SUCCESSFUL** |
| Verdict | **PASS — Phase 0 Success Criterion 2 met on a real device** |

The earlier failure section above is retained verbatim as history; this section is the
resolution. Phase 0 now closes with all five success criteria evidenced. Full results are
in `.planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md` and
`00-04-SUMMARY.md`. No emulator, `run-as` or simulated result was used.
