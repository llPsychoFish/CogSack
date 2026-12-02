---
phase: 0
slug: scaffold-and-risk-spikes
# status lifecycle: draft (seeded by plan-phase) → validated (set by validate-phase §6)
status: draft
nyquist_compliant: false
wave_0_complete: false
created: 2026-12-02
---

# Phase 0 — Validation Strategy

> Per-phase validation contract for feedback sampling during execution.

---

## Test Infrastructure

| Property | Value |
|----------|-------|
| **Framework** | JUnit 4 (JVM unit tests) + AndroidX Test / instrumented tests (device) |
| **Config file** | none — Gradle `test` / `connectedDebugAndroidTest` tasks; framework declared in each module's `build.gradle.kts` (Wave 0 / plan 00-01 installs it) |
| **Quick run command** | `./gradlew testDebugUnitTest` |
| **Full suite command** | `./gradlew test connectedDebugAndroidTest` (device required for the instrumented half) |
| **Estimated runtime** | ~60s unit; first native build many minutes (ggml compiled per ABI once) |

---

## Sampling Rate

- **After every task commit:** Run `./gradlew testDebugUnitTest`
- **After every plan wave:** Run `./gradlew test` (and `connectedDebugAndroidTest` when a device is attached)
- **Before `/gsd-verify-work`:** Full suite must be green (device steps explicitly BLOCKED if no device — never faked)
- **Max feedback latency:** 120 seconds (native build excluded from quick run)

---

## Per-Task Verification Map

| Task ID | Plan | Wave | Requirement | Threat Ref | Secure Behavior | Test Type | Automated Command | File Exists | Status |
|---------|------|------|-------------|------------|-----------------|-----------|-------------------|-------------|--------|
| 00-01-01 | 01 | 1 | R1 | T-01-SC | Pinned coordinates only; rename before native code | build | `./gradlew assembleDebug test` | ✅ | ⬜ pending |
| 00-01-02 | 01 | 1 | R1 | T-01-03 | Hilt graph via KSP, no kapt/kotlin-android | build | `./gradlew assembleDebug test` | ✅ | ⬜ pending |
| 00-01-03 | 01 | 1 | R1 | T-01-01 | CI workflow pinned to major action versions | unit + file | `./gradlew test && test -f .github/workflows/ci.yml` | ✅ | ⬜ pending |
| 00-02-01 | 02 | 2 | R1 | T-02-SC | Submodule pinned to official llama.cpp repo, MIT license shipped | build + device | `./gradlew assembleDebug` | ✅ | ⬜ pending |
| 00-02-02 | 02 | 2 | R1 | T-02-02 | JNI resources released, cancel off main thread | device | `./gradlew :inference:connectedDebugAndroidTest` | ✅ | ⬜ pending |
| 00-02-03 | 02 | 2 | R1 | — | Results documented, nothing faked | file | `test -f docs-adr/ADR-0004-Native-build-strategy.md` | ✅ | ⬜ pending |
| 00-03-01 | 03 | 3 | R1 | T-03-01 | Binaries built from source, no reference-app copies | build + device | `./gradlew assembleDebug` | ✅ | ⬜ pending |
| 00-03-02 | 03 | 3 | R1 | T-03-SC / T-03-03 | SHA-256 fail-closed; timeout kills process tree | unit + device | `./gradlew :sandbox:testDebugUnitTest` + `connectedDebugAndroidTest` | ✅ | ⬜ pending |
| 00-03-03 | 03 | 3 | R1 | — | ADR append-only, minSdk 26 note recorded | file | `grep -c "Phase 0 verification result" docs-adr/ADR-0003-Sandbox-binary-strategy.md` | ✅ | ⬜ pending |

*Status: ⬜ pending · ✅ green · ❌ red · ⚠️ flaky*

---

## Wave 0 Requirements

- [ ] `gradle/libs.versions.toml` — JUnit 4.13.2, androidx-junit, espresso pinned (plan 00-01 task 2)
- [ ] `app/src/test/java/com/cogsack/app/navigation/NavRoutesTest.kt` — smoke test (plan 00-01 task 3)
- [ ] `sandbox/src/test/.../RootfsVerifierTest.kt`, `ProotRunnerTest.kt` — JVM fixtures (plan 00-03 task 2)
- [ ] `inference/src/androidTest/.../SpikeATest.kt`, `sandbox/src/androidTest/.../SpikeBTest.kt` — instrumented (plans 00-02 / 00-03)

*Existing Gradle template covers JUnit wiring; the listed files are the phase's actual test surface.*

---

## Manual-Only Verifications

| Behavior | Requirement | Why Manual | Test Instructions |
|----------|-------------|------------|-------------------|
| App launches showing the four-destination shell | R1 / SC1 | Real-device UI behavior | Attach arm64 device, `adb install -r` debug APK, launch, tap each bottom-bar item; record BLOCKED if no device |
| GGUF loads and tokens print on device | R1 / SC2 | Native inference on real hardware | `./gradlew :inference:connectedDebugAndroidTest` with GGUF pre-pushed to the **test package's** external dir (`com.cogsack.app.inference.test`), read via `getExternalFilesDir(null)` |
| PRoot runs `echo hello` in Alpine under targetSdk 37 | R1 / SC3 | W^X/SELinux behavior only observable on device | `./gradlew :sandbox:connectedDebugAndroidTest` with rootfs pre-pushed to `com.cogsack.app.sandbox.test`'s external dir; capture `getenforce` |
| CI builds debug APK (green GitHub run) | R1 / SC4 | Requires a remote + Actions run | Push to GitHub remote, confirm green `assembleDebug` workflow; interim evidence = local green + committed workflow |

*Device steps are **BLOCKED, never passed**, when no device is attached (AGENT_RULES: state clearly when untested).*

---

## Validation Sign-Off

- [ ] All tasks have `<automated>` verify or Wave 0 dependencies
- [ ] Sampling continuity: no 3 consecutive tasks without automated verify
- [ ] Wave 0 covers all MISSING references
- [ ] No watch-mode flags
- [ ] Feedback latency < 120s
- [ ] `nyquist_compliant: true` set in frontmatter

**Approval:** pending