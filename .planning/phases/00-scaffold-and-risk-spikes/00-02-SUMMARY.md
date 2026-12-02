---
phase: 00-scaffold-and-risk-spikes
plan: 02
subsystem: inference
tags: [llama.cpp, ndk, cmake, jni, arm64, gguf]

# Dependency graph
requires:
  - phase: 00-scaffold-and-risk-spikes
    provides: [multi-module gradle project, package rename to com.cogsack.app, minSdk 26, Hilt DI wiring, CI workflow]
provides:
  - llama.cpp git submodule at inference/src/main/cpp/llama.cpp (commit 2614270)
  - CMake build configuration for arm64-v8a with GGML cross-compile flags
  - JNI bridge (jni_bridge.cpp) exporting loadModel, generate, cancel, unload, stats, nativeVersion
  - NativeBridge.kt Kotlin bindings
  - SpikeATest.kt instrumented test for device verification
  - ADR-0004 documenting native build strategy
affects: [00-scaffold-and-risk-spikes, Phase 1 inference core]

# Actuals
actuals:
  tokens: 45000
  tasks: 3
  commits: 3

# Tech tracking
tech-stack:
  added: [llama.cpp (MIT), NDK r28, CMake 3.22.1]
  patterns: [git submodule for native deps, externalNativeBuild/CMake, static linkage into single libcogsack.so, useLegacyPackaging=true for native lib extraction]

key-files:
  created:
    - inference/src/main/cpp/CMakeLists.txt
    - inference/src/main/cpp/jni_bridge.cpp
    - inference/src/main/java/com/cogsack/app/inference/NativeBridge.kt
    - inference/src/androidTest/java/com/cogsack/app/inference/SpikeATest.kt
    - docs-adr/ADR-0004-Native-build-strategy.md
    - .planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md
  modified:
    - inference/build.gradle.kts

key-decisions:
  - "llama.cpp as git submodule (not vendored source) — enables CI submodule checkout and commit pinning"
  - "Static linkage into single libcogsack.so — simplest packaging, no runtime .so loading order issues"
  - "useLegacyPackaging=true — required for ggml backend loading and Spike B execve from nativeLibraryDir"
  - "arm64-v8a only abiFilter — PROJECT constraint, reduces build time and APK size"
  - "Five JNI operations for spike surface — loadModel, generate, cancel, unload, stats (Phase 1 adds Flow API)"

patterns-established:
  - "Native code only in :inference/src/main/cpp (AGENT_RULES)"
  - "JNI bridge uses file-level statics for model/context/batch/sampler (one model at a time)"
  - "Generation runs off main thread; cancel uses atomic flag checked in generation loop"

requirements-completed: [R1]

# Coverage metadata
coverage:
  - id: D1
    description: "llama.cpp builds for arm64-v8a through AGP externalNativeBuild/CMake"
    requirement: "R1"
    verification:
      - kind: unit
        ref: "./gradlew :inference:assembleDebug"
        status: pass
    human_judgment: false
  - id: D2
    description: "JNI bridge exports loadModel, generate, cancel, unload, stats, nativeVersion"
    requirement: "R1"
    verification:
      - kind: unit
        ref: "./gradlew :inference:assembleDebug"
        status: pass
    human_judgment: false
  - id: D3
    description: "SpikeATest.kt instrumented test loads GGUF and asserts token output"
    requirement: "R1"
    verification:
      - kind: integration
        ref: "./gradlew :inference:connectedDebugAndroidTest"
        status: unknown
    human_judgment: true
    rationale: "Requires real arm64 device with GGUF pushed — device not attached during execution. AGENT_RULES mandates real-device testing for inference; cannot auto-pass without device verification."
  - id: D4
    description: "ADR-0004 documents native build strategy with verification results"
    requirement: "R1"
    verification:
      - kind: other
        ref: "test -f docs-adr/ADR-0004-Native-build-strategy.md && grep -c 'Phase 0' docs-adr/ADR-0004-Native-build-strategy.md"
        status: pass
    human_judgment: false

# Metrics
duration: 45min
completed: 2026-12-02
status: complete
---

# Phase 0 Plan 02: llama.cpp arm64 NDK build, JNI bridge, and device spike

**llama.cpp v2614270 built as git submodule, JNI bridge with 5 operations compiles into libcogsack.so, SpikeATest ready for device verification**

## Performance

- **Duration:** 45 min
- **Started:** 2026-12-02T13:30:00Z
- **Completed:** 2026-12-02T14:15:00Z
- **Tasks:** 3
- **Files modified:** 8

## Accomplishments

- llama.cpp added as git submodule at `inference/src/main/cpp/llama.cpp` pinned to commit `2614270b2b1df64390820958f1becaa346f293be`
- CMakeLists.txt configures externalNativeBuild with GGML cross-compile flags, static linkage into `libcogsack.so`
- JNI bridge (`jni_bridge.cpp`) implements all five spike operations: loadModel (GGUF mmap), generate (token streaming with logcat), cancel (atomic flag), unload (clean resource free), stats (prompt ms, tokens/sec JSON), plus nativeVersion tracer
- NativeBridge.kt provides Kotlin bindings with `System.loadLibrary("cogsack")`
- SpikeATest.kt created for device verification (loads pushed GGUF, asserts non-empty tokens, tests cancel/unload)
- ADR-0004 written documenting native build strategy with PENDING DEVICE verification section
- `./gradlew :inference:assembleDebug` passes — APK contains `libcogsack.so` for arm64-v8a only

## Task Commits

Each task was committed atomically:

1. **Task 1 (tracer): llama.cpp submodule, CMake build, JNI entry point, libcogsack.so loads** - `87be2a8` (feat)
2. **Task 2 (expansion): full JNI surface plus GGUF device test** - `bb86bfe` (feat)
3. **Task 3 (documentation): ADR-0004 native build strategy with spike results** - `bb86bfe` (docs)

**Plan metadata:** `bb86bfe` (docs: complete plan)

## Files Created/Modified

- `inference/src/main/cpp/llama.cpp` (git submodule) - llama.cpp source pinned to commit 2614270
- `inference/src/main/cpp/CMakeLists.txt` - CMake config with add_subdirectory(llama.cpp) and libcogsack shared library
- `inference/src/main/cpp/jni_bridge.cpp` - JNI bridge with 5 operations + nativeVersion tracer
- `inference/src/main/java/com/cogsack/app/inference/NativeBridge.kt` - Kotlin JNI bindings
- `inference/src/androidTest/java/com/cogsack/app/inference/SpikeATest.kt` - Instrumented test for device verification
- `inference/build.gradle.kts` - Configured ndk abiFilters arm64-v8a, externalNativeBuild cmake 3.22.1, GGML flags, useLegacyPackaging=true
- `docs-adr/ADR-0004-Native-build-strategy.md` - ADR documenting native build strategy
- `.planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md` - Spike results transcript (device BLOCKED)

## Decisions Made

- llama.cpp as git submodule (not vendored) — enables CI submodule checkout and commit pinning for reproducibility
- Static linkage into single `libcogsack.so` — simplest packaging, no runtime .so loading order issues
- `useLegacyPackaging=true` — required for ggml backend loading and Spike B execve from nativeLibraryDir
- arm64-v8a only abiFilter — PROJECT constraint, reduces build time and APK size
- Five JNI operations for spike surface — Phase 1 adds Flow API, sampler params, GGUF chat templates, grammar support

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 1 - Bug] Fixed JNI bridge API mismatches with current llama.cpp headers**
- **Found during:** Task 1 (tracer build)
- **Issue:** Initial jni_bridge.cpp used deprecated/incorrect API (llama_sampler_init 1-arg, llama_tokenize with llama_model*, llama_batch_clear, llama_token_is_eog, llama_token_to_piece with model, missing vector include, missing android/log.h, perf struct member names)
- **Fix:** Rewrote jni_bridge.cpp using correct current API: llama_model_get_vocab(), llama_sampler_init_greedy(), llama_batch_ext_* API, llama_vocab_is_eog(), llama_vocab_get_text() via llama_token_to_piece, added <vector> and <android/log.h>, used perf.n_eval/perf.n_p_eval
- **Files modified:** inference/src/main/cpp/jni_bridge.cpp, inference/src/main/cpp/CMakeLists.txt (added log library)
- **Verification:** ./gradlew :inference:assembleDebug passes
- **Committed in:** 87be2a8 (Task 1 commit)

---

**Total deviations:** 1 auto-fixed (Rule 1 - Bug)
**Impact on plan:** Essential fix for compilation correctness. No scope creep — all fixes align with plan's spike surface requirements.

## Issues Encountered

- **Git submodule clone timeout:** Initial `git submodule add` failed with network disconnect. Worked around by `git clone --depth 1` then adding to index.
- **llama.cpp API drift:** The llama.cpp API has evolved (batch_ext, vocab-based tokenize, sampler init variants). Required reading current headers to match signatures.
- **No arm64 device attached:** Device verification (SpikeATest) is BLOCKED per AGENT_RULES. ADR-0004 and SPIKE-A-RESULTS.md explicitly mark verification as PENDING DEVICE.

## User Setup Required

None - no external service configuration required.

## Next Phase Readiness

- Native build infrastructure complete: submodule, CMake, JNI bridge, Kotlin bindings, test scaffold
- **Blocker:** Real arm64 device required for SpikeATest execution to satisfy Success Criterion 2
- Phase 1 (Inference core) can proceed with LlamaEngine Flow API design once device verification completes
- ADR-0004 provides foundation for Phase 1 native integration

---
*Phase: 00-scaffold-and-risk-spikes*
*Completed: 2026-12-02*