---
phase: 00-scaffold-and-risk-spikes
plan: 03
subsystem: sandbox
tags: [proot, alpine, rootfs, arm64, w^X, seccomp, device-verified]

# Dependency graph
requires:
  - phase: 00-scaffold-and-risk-spikes
    provides: [multi-module gradle project, minSdk 26, targetSdk 37, useLegacyPackaging=true, Hilt DI]
provides:
  - Prebuilt Termux arm64 PRoot binaries in sandbox/src/main/jniLibs/arm64-v8a/ (proot 5.1.107.104, loader, talloc, libandroid-shmem, busybox, selinux, pcre2)
  - ProotRunner.kt with timeout/kill/output-cap and PROOT_LOADER/LD_LIBRARY_PATH wiring
  - RootfsVerifier.kt (pinned SHA-256) and RootfsExtractor.kt (gzip + ustar)
  - SpikeBTest.kt end-to-end device test (verify → extract → proot echo hello)
  - ADR-0003 Phase 0 verification section + 00-03-SPIKE-B-RESULTS.md transcript
affects: [00-scaffold-and-risk-spikes, Phase 4 Sandbox]

# Actuals
actuals:
  tokens: 60000
  tasks: 3
  commits: 1

# Tech tracking
tech-stack:
  added: [Termux proot 5.1.107.104, libtalloc 2.5.0, libandroid-shmem 0.7, busybox 1.38.0-1, Alpine minirootfs 3.24.4]
  patterns: [PROOT_LOADER from nativeLibraryDir, staged SONAME copy + LD_LIBRARY_PATH, Kotlin tar extractor, pinned digest fail-closed]

key-files:
  created:
    - sandbox/src/main/jniLibs/arm64-v8a/libproot.so
    - sandbox/src/main/jniLibs/arm64-v8a/libproot-loader.so
    - sandbox/src/main/jniLibs/arm64-v8a/libtalloc.so (plus .2 aliases)
    - sandbox/src/main/jniLibs/arm64-v8a/libandroid-shmem.so
    - sandbox/src/main/jniLibs/arm64-v8a/libbusybox.so (plus .1.38.0)
    - sandbox/src/main/jniLibs/arm64-v8a/libandroid-selinux.so
    - sandbox/src/main/jniLibs/arm64-v8a/libpcre2-8.so
    - sandbox/src/main/java/com/cogsack/app/sandbox/ProotRunner.kt
    - sandbox/src/main/java/com/cogsack/app/sandbox/RootfsVerifier.kt
    - sandbox/src/main/java/com/cogsack/app/sandbox/RootfsExtractor.kt
    - sandbox/src/test/java/com/cogsack/app/sandbox/{ProotRunnerTest,RootfsVerifierTest,RootfsExtractorTest}.kt
    - sandbox/src/androidTest/java/com/cogsack/app/sandbox/SpikeBTest.kt
    - scripts/build-proot.sh
    - .planning/phases/00-scaffold-and-risk-spikes/00-03-SPIKE-B-RESULTS.md
  modified:
    - sandbox/build.gradle.kts
    - .gitignore
    - docs-adr/ADR-0003-Sandbox-binary-strategy.md

key-decisions:
  - "Ship unmodified prebuilt Termux arm64 binaries for the spike; scripts/build-proot.sh retained as the source-build recipe for hardening (deviation from plan recorded)."
  - "PROOT_LOADER points at the static loader in nativeLibraryDir (apk_data_file) — the W^X-safe path; guest ELFs are mapped by the loader, never execve'd from app data."
  - "libtalloc.so.2 is staged at runtime under its SONAME with LD_LIBRARY_PATH because AGP will not package lib*.so.2 from jniLibs."
  - "Rootfs extraction uses a unit-tested Kotlin RootfsExtractor: system toybox tar rejects the Alpine rootfs's absolute symlinks in app-private storage and FUSE external storage cannot create symlinks."
  - "Termux busybox 1.38.0 exits SIGILL (132) on the Infinix X6728B, so it is packaged but not on the verified path."
  - "Rootfs SHA-256 is pinned in RootfsVerifier and checked on device before any extraction (fail closed)."
  - "GPL-2.0 / LGPL-3.0 license correction to the plan's coarse GPL-3.0 label; source-availability obligations deferred to Phase 7 license screen."

patterns-established:
  - "Long work (process wait, tar extraction) stays off the main thread; JVM-testable helper execProcess holds timeout/kill/cap logic."
  - "Instrumented tests fail on missing prerequisites — no silent returns that could masquerade as a pass."
  - "Device evidence is always recorded with model, API, SELinux mode, exact command line and stdout."

requirements-completed: [R1]

# Coverage metadata
coverage:
  - id: S1
    description: "PRoot binaries packaged in jniLibs and extracted to nativeLibraryDir with useLegacyPackaging=true"
    requirement: "R1"
    verification:
      - kind: other
        ref: "APK entry list + native-libs blame report"
        status: pass
    human_judgment: false
  - id: S2
    description: "RootfsVerifier rejects tampered tarballs and pins the Alpine 3.24.4 digest"
    requirement: "R1"
    verification:
      - kind: unit
        ref: "./gradlew :sandbox:testDebugUnitTest"
        status: pass
    human_judgment: false
  - id: S3
    description: "ProotRunner timeout kills the process tree and output is byte-capped with a marker"
    requirement: "R1"
    verification:
      - kind: unit
        ref: "./gradlew :sandbox:testDebugUnitTest"
        status: pass
    human_judgment: false
  - id: S4
    description: "SpikeBTest verifies, extracts, and runs /bin/echo hello in an Alpine rootfs on a real arm64 device"
    requirement: "R1"
    verification:
      - kind: integration
        ref: "./gradlew :sandbox:connectedDebugAndroidTest (Infinix X6728B, Android 15/API 35, SELinux Enforcing)"
        status: pass
    human_judgment: true
    rationale: "Real device attached and used; logcat transcript with command line, exit 0 and stdout=hello preserved in 00-03-SPIKE-B-RESULTS.md."
  - id: S5
    description: "ADR-0003 carries the Phase 0 verification result and minSdk 26 note; original text unchanged"
    requirement: "R1"
    verification:
      - kind: other
        ref: "grep -c 'Phase 0 verification result' docs-adr/ADR-0003-Sandbox-binary-strategy.md"
        status: pass
    human_judgment: false

# Metrics
duration: 45min
completed: 2026-12-03
status: complete
---

# Phase 0 Plan 03: Spike B — PRoot on a real device

**PRoot runs `/bin/echo hello` in a SHA-256-verified Alpine 3.24.4 rootfs on an Infinix X6728B (Android 15 / API 35, SELinux Enforcing, targetSdk 37) with exit 0 and stdout `hello`.**

## Performance

- **Duration:** 45 min
- **Started:** 2026-12-03T09:45:00Z
- **Completed:** 2026-12-03T10:40:00Z
- **Tasks:** 3
- **Files modified:** 14

## Accomplishments

- Packaged the Termux arm64 PRoot toolchain (proot 5.1.107.104 + static loader, libtalloc 2.5.0, libandroid-shmem 0.7, busybox 1.38.0-1 and its selinux/pcre2 dependencies) in `sandbox/src/main/jniLibs/arm64-v8a/`
- `ProotRunner` builds the `PROOT_LOADER`/`LD_LIBRARY_PATH` environment, stages SONAME-named libs, and exposes `exec` with timeout, process-tree kill and byte-capped stdout; `execProcess` is JVM-testable
- `RootfsVerifier` pins the Alpine minirootfs filename and SHA-256 (`4b14c18f…a8de`) and fails closed; digest verified on host and on device
- `RootfsExtractor` handles gzip + ustar files, directories, symlinks and executable bits in Kotlin
- `SpikeBTest` verifies → extracts → runs `proot -r <rootfs> -0 /bin/echo hello` from the app process; missing prerequisites now fail the test
- `./gradlew :sandbox:testDebugUnitTest assembleDebug :sandbox:connectedDebugAndroidTest` — **BUILD SUCCESSFUL**, 9 JVM tests and 2 instrumented tests green on the real device
- ADR-0003 gained the Phase 0 verification section (appended only) and the full transcript is in `00-03-SPIKE-B-RESULTS.md`

## Task Commits

Each task was committed atomically:

1. **Tasks 1–3 (implementation): sandbox binaries, runner, verifier/extractor, unit + device tests** - `209f89d` (feat)
2. **Task 3 (documentation): Spike B results, ADR-0003 verification, summary** - `16dfae1` (docs)

## Files Created/Modified

- `sandbox/src/main/jniLibs/arm64-v8a/*` — seven Termux arm64 libraries (proot, loader, talloc, shmem, busybox, selinux, pcre2)
- `sandbox/src/main/java/com/cogsack/app/sandbox/ProotRunner.kt` — exec env, timeout/kill, output cap, SONAME staging
- `sandbox/src/main/java/com/cogsack/app/sandbox/RootfsVerifier.kt` — pinned SHA-256 check
- `sandbox/src/main/java/com/cogsack/app/sandbox/RootfsExtractor.kt` — Kotlin gzip+ustar extractor
- `sandbox/src/test/java/.../{ProotRunnerTest,RootfsVerifierTest,RootfsExtractorTest}.kt` — real JVM tests
- `sandbox/src/androidTest/java/com/cogsack/app/sandbox/SpikeBTest.kt` — end-to-end device test
- `scripts/build-proot.sh` — retained source-build recipe; header marks prebuilt provenance
- `sandbox/build.gradle.kts`, `.gitignore` — `useLegacyPackaging`, test deps, rootfs ignores
- `docs-adr/ADR-0003-Sandbox-binary-strategy.md` — appended verification section
- `.planning/phases/00-scaffold-and-risk-spikes/00-03-SPIKE-B-RESULTS.md` — device transcript

## Decisions Made

- Prebuilt Termux binaries over a from-source build for the spike; source-build script kept for hardening
- `PROOT_LOADER` from `nativeLibraryDir` remains the load-bearing W^X workaround and is device-verified
- `LD_LIBRARY_PATH` staging for `libtalloc.so.2` (AGP cannot package that filename)
- Kotlin tar extraction after toybox tar and FUSE symlink limitations were measured on device
- Fail-closed SHA-256 verification before extraction
- License correction: PRoot GPL-2.0-or-later, BusyBox GPL-2.0-only, talloc LGPL-3.0-or-later

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 1 - Bug] Instrumented tests had silent early returns**
- **Found during:** pre-verification review
- **Fix:** missing binaries, tarball or rootfs now fail the test; output assertion reads stdout separately from proot's stderr warnings
- **Verification:** `OK (2 tests)` on device

**2. [Rule 1 - Bug] Output cap could write past the read buffer and drop fast-exit output**
- **Found during:** JVM unit tests
- **Fix:** `execProcess` caps by remaining bytes, appends `[OUTPUT_TRUNCATED]`, kills the process tree, and drains output after fast exits
- **Verification:** `ProotRunnerTest` 5/5 green

**3. [Rule 1 - Bug] Device extraction path incompatibilities**
- **Found during:** on-device runs (toybox tar "not under rootfs"; FUSE symlink `Permission denied`; Termux busybox `SIGILL` 132)
- **Fix:** Kotlin `RootfsExtractor` into internal app storage; proot stderr separated from stdout; `TMPDIR` redirected
- **Verification:** `exit=0 stdout=hello` in logcat on Infinix X6728B

**4. [Scope] Binaries are prebuilt Termux packages, not built by `scripts/build-proot.sh`**
- **Impact:** provenance, licenses and the retained recipe are documented in ADR-0003 and SPIKE-B-RESULTS; a source build remains a hardening task.

---

**Total deviations:** 3 auto-fixed bugs + 1 documented scope deviation
**Impact on plan:** All changes were required to prove the spike on the attached device; no later-phase features were built.

## Issues Encountered

- No device at first; the user attached it and the full device run completed.
- `connectedDebugAndroidTest` appeared to hang only because output was piped to `tail`; direct `adb shell am instrument -w` diagnosed each failure quickly.
- Proot warns about a baked-in Termux temp path; harmless with `TMPDIR` set.

## User Setup Required

None beyond attaching the arm64 device with USB debugging authorized and pushing the Alpine tarball to the test package's external files dir (both done).

## Next Phase Readiness

- 00-03 closed Spike B: 3/3 originally planned Phase 0 plans executed, Spike B PASSED and ADR-0003 documents it.
- Phase 0 is **not closed**: Spike A's device run (attempted 2026-12-03) crashed in `llama_decode`; plan 00-04 must fix it before Phase 1. See STATE.md and ADR-0004.
- Phase 4 will harden `ProotRunner` (real process-tree kill, timeouts, workspace mount, first-run installer) and can reuse the verified binary layout.
- GPL/LGPL source-availability obligations must be met in the Phase 7 license screen.

---
*Phase: 00-scaffold-and-risk-spikes*
*Completed: 2026-12-03*
