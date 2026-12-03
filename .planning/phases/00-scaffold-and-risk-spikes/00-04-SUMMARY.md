---
phase: 00-scaffold-and-risk-spikes
plan: 04
subsystem: inference
tags: [llama.cpp, jni, llama_batch, sigsegv, device-verified, phase-0-close]

# Dependency graph
requires:
  - phase: 00-scaffold-and-risk-spikes
    provides: [llama.cpp submodule 2614270, CMake/NDK build, JNI bridge, SpikeATest scaffold, device + GGUF setup]
provides:
  - Correct llama_batch construction in jni_bridge.cpp (no reinterpret_cast of llama_batch_ext)
  - One-time llama_backend_init() and cleaned failure paths for file-level JNI pointers
  - SpikeATest asserting non-empty generation output
  - Real-device Spike A PASS with token logcat, ADR-0004 resolution, closed Phase 0
affects: [Phase 1 Inference core (LlamaEngine builds on this bridge)]

# Actuals
actuals:
  tokens: 30000
  tasks: 3
  commits: 1

# Tech tracking
tech-stack:
  added: [llama_backend_init, plain llama_batch with owned token/logits vectors, null pos auto-generation]
  patterns: [stack-built C structs across JNI boundary, fail-closed pointer cleanup, real-device tombstone diagnosis]

key-files:
  created:
    - .planning/phases/00-scaffold-and-risk-spikes/00-04-SUMMARY.md
  modified:
    - inference/src/main/cpp/jni_bridge.cpp
    - inference/src/androidTest/java/com/cogsack/app/inference/SpikeATest.kt
    - .planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md
    - docs-adr/ADR-0004-Native-build-strategy.md
    - .planning/STATE.md
    - .planning/ROADMAP.md

key-decisions:
  - "Root cause was ABI/layout mismatch, not CPU flags, OOM, null pointer lifetime or backend init: llama_batch_ext is a C++ object (vectors/sets) cast to C struct llama_batch."
  - "Use a real llama_batch with token/logits owned by std::vector; leave pos/n_seq_id/seq_id null so pinned llama.cpp auto-generates contiguous positions from the KV cache."
  - "Set logits only on the final token so llama_sampler_sample(ctx, -1) reads valid output."
  - "Call llama_backend_init() once before model load; clear all file-level pointers on every failure path."
  - "llama_decode is deprecated in this revision (warning only); Phase 1 may migrate to llama_process."

patterns-established:
  - "Never cast between an internal C++ wrapper and a public C ABI struct — build the public struct explicitly."
  - "Diagnose native crashes from the top tombstone frames and faulting register before hypothesising about toolchain/environment."
  - "Instrumented tests assert non-empty output and fail on missing fixtures — no silent passes."

requirements-completed: [R1]

# Coverage metadata
coverage:
  - id: F1
    description: "jni_bridge.cpp builds a layout-correct llama_batch and calls llama_decode without crashing"
    requirement: "R1"
    verification:
      - kind: unit
        ref: "./gradlew :inference:assembleDebug"
        status: pass
    human_judgment: false
  - id: F2
    description: "SpikeATest loads a small GGUF, generates non-empty output, cancels/unloads/reloads on a real device"
    requirement: "R1"
    verification:
      - kind: integration
        ref: "./gradlew :inference:connectedDebugAndroidTest (Infinix X6728B, Android 15/API 35)"
        status: pass
    human_judgment: true
    rationale: "OK (2 tests), token logcat under tag CogSackSpike, no SIGSEGV. Real device; no emulator/run-as."
  - id: F3
    description: "Phase 0 acceptance gate closed and documented"
    requirement: "R1"
    verification:
      - kind: other
        ref: "grep -c 'Resolution (2026-12-03' docs-adr/ADR-0004-Native-build-strategy.md + STATE.md + ROADMAP.md"
        status: pass
    human_judgment: false

# Metrics
duration: 25min
completed: 2026-12-03
status: complete
---

# Phase 0 Plan 04: Fix Spike A SIGSEGV in `llama_decode`

**Spike A now passes on the Infinix X6728B: GGUF loaded, tokens printed, `OK (2 tests)`, 0 failures — Phase 0 is closed.**

## Performance

- **Duration:** 25 min
- **Started:** 2026-12-03T11:40:00Z
- **Completed:** 2026-12-03T12:00:00Z
- **Tasks:** 3
- **Files modified:** 6

## Accomplishments

- Captured the full tombstone from `adb logcat -d` before changing code: `SEGV_MAPERR` at `0x0000168000000001`, faulting register `x8` = same bogus pointer, top frames `llama_batch_compat::init` → `llama_batch_compat(llama_context*, ...)` → `llama_context::decode` → `llama_decode` → `Java_..._generate`
- Confirmed from pinned headers (`src/llama-batch.h`, `include/llama.h`) that `llama_batch_ext` has `std::vector`/`std::unordered_set` members and is **not** layout-compatible with the C `llama_batch` struct — the 00-02 `reinterpret_cast` was the root cause
- Eliminated the alternative hypotheses with evidence: model/context/sampler pointers were valid (load succeeded), no OOM/mmap failure (20 MB GGUF, `n_ctx=2048`, 3.8 GB device), no `-march=native` / dotprod/i8mm/SVE flags (`GGML_NATIVE=OFF`, NDK clang defaults)
- Rewrote `jni_bridge.cpp`: real `llama_batch` from owned `std::vector<llama_token>` + `std::vector<int8_t>` logits, null `pos` (pinned llama.cpp auto-generates positions), logits only on final token, one-time `llama_backend_init()`, all error paths cleared
- Strengthened `SpikeATest` to assert non-empty generation output
- Device verification: `OK (2 tests)` in ~3 s, token pieces under logcat tag `CogSackSpike`, no SIGSEGV
- Full command `./gradlew :inference:connectedDebugAndroidTest :sandbox:testDebugUnitTest :sandbox:connectedDebugAndroidTest assembleDebug` — **BUILD SUCCESSFUL**
- ADR-0004 has an appended resolution section; 00-02-SPIKE-A-RESULTS.md is updated from BLOCKED to PASSED; STATE.md and ROADMAP.md mark Phase 0 complete (4/4)

## Task Commits

1. **Tasks 1–3 (implementation): JNI batch fix and non-empty output assertion** - `a69db67` (fix)
2. **Tasks 1–3 (documentation): ADR resolution, Spike A results, Phase 0 closure** - committed separately in `docs(00-04)` on `dev`.

## Files Created/Modified

- `inference/src/main/cpp/jni_bridge.cpp` — layout-correct batch, backend init, pointer cleanup
- `inference/src/androidTest/java/com/cogsack/app/inference/SpikeATest.kt` — non-empty output assertion
- `.planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md` — real device transcript, PASSED
- `docs-adr/ADR-0004-Native-build-strategy.md` — append-only failure + resolution sections
- `.planning/STATE.md`, `.planning/ROADMAP.md` — Phase 0 closed
- `.planning/phases/00-scaffold-and-risk-spikes/00-04-SUMMARY.md` — this summary

## Decisions Made

- Explicit public-ABI struct construction over casting internal C++ wrappers
- Null positions + auto-generation from the KV cache (pinned llama.cpp feature)
- `llama_backend_init()` once; no CMake/toolchain changes
- `llama_decode` deprecation accepted for the spike; Phase 1 considers `llama_process`

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 1 - Bug] `reinterpret_cast<llama_batch*>(llama_batch_ext*)`**
- **Found during:** tombstone analysis on device
- **Fix:** build a real `llama_batch` with owned vectors and null pos
- **Verification:** `OK (2 tests)` on device, no crash

**2. [Rule 1 - Bug] Test did not assert non-empty output**
- **Found during:** verification review
- **Fix:** `assertTrue(output.isNotEmpty())`
- **Verification:** green on device

## Issues Encountered

- Direct `adb shell am instrument` after `connectedDebugAndroidTest` failed because AGP uninstalls the test APK at task completion; the Gradle task result is authoritative.
- Reinstalling a test APK clears its `Android/data` dir; the GGUF/tarball must be re-pushed before a repeat run.

## User Setup Required

None beyond the attached device with USB debugging and the staged GGUF (both present).

## Next Phase Readiness

Phase 0 is complete. Phase 1 plan 01-01 can start: wrap the device-verified JNI surface in `LlamaEngine` with a Flow API, sampler params, GGUF chat templates and stats.

---
*Phase: 00-scaffold-and-risk-spikes*
*Completed: 2026-12-03*
