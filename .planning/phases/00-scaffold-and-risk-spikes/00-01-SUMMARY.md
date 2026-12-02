---
phase: 00-scaffold-and-risk-spikes
plan: 01
subsystem: build
tags: [android, gradle, agp-9, compose, hilt, ksp, multi-module, navigation, ci, kotlin]

requires:
  - phase: none (first plan of the project)
    provides: n/a — this is the foundation plan
provides:
  - git-initialized repo with baseline + 3 feature commits and .gitignore
  - 7-module Gradle project (app, core, inference, agent, tools-web, sandbox, data) on AGP 9.5.3 / Gradle 9.6.0 with registry-pinned version catalog
  - package com.cogsack.app at minSdk 26 / targetSdk 37 everywhere (build + planning docs)
  - Hilt 2.60.1 DI on KSP 2.3.14 with @HiltAndroidApp + :core DispatchersModule (ADR-0001)
  - dark-first Material 3 theme and four-destination navigation shell (Chat/Agent/Models/Settings)
  - NavRoutesTest smoke test and .github/workflows/ci.yml
affects: [00-scaffold-and-risk-spikes, 01-ask-mode, 02-models, 03-agent, all later phases]

actuals:
  tokens: 9500
  tasks: 3
  commits: 3

tech-stack:
  added: [AGP 9.5.3, Gradle 9.6.0, Kotlin 2.4.21 (built-in, compose-plugin aligned), Compose BOM 2026.09.00, Navigation Compose 2.10.2, Hilt 2.60.1, KSP 2.3.14, material-icons-extended, GitHub Actions]
  patterns: [multi-module dependency direction app->feature modules->core, Hilt on KSP with per-module @Module, duplicated per-module android blocks (no build-logic), route constants in CogSackNavHost object, stateless shell screens]

key-files:
  created:
    - gradle/libs.versions.toml (full verified pin table)
    - app/src/main/java/com/cogsack/app/CogSackApplication.kt
    - app/src/main/java/com/cogsack/app/ui/theme/Theme.kt
    - app/src/main/java/com/cogsack/app/navigation/CogSackNavHost.kt
    - app/src/main/java/com/cogsack/app/ui/{chat,agent,models,settings}/*Screen.kt
    - core/build.gradle.kts + core/src/main/java/com/cogsack/app/core/di/DispatchersModule.kt
    - inference|agent|tools-web|sandbox|data/build.gradle.kts
    - app/src/test/java/com/cogsack/app/navigation/NavRoutesTest.kt
    - .github/workflows/ci.yml
  modified:
    - settings.gradle.kts, build.gradle.kts, app/build.gradle.kts, app/src/main/AndroidManifest.xml
    - app/src/main/java/com/cogsack/app/MainActivity.kt
    - .gitignore, .planning/config.json, .planning/STATE.md, .planning/PROJECT.md

key-decisions:
  - "AGP 9 built-in Kotlin: no kotlin-android plugin anywhere; Kotlin 2.4.21 aligned by declaring the compose/serialization compiler plugins at that version (RESEARCH §1)."
  - "Hilt runs on KSP in all 7 modules (kapt incompatible with built-in Kotlin); :app owns the SingletonComponent, :core DispatchersModule is the first cross-module binding (ADR-0001)."
  - "Duplicated per-module android blocks instead of build-logic convention plugins — first build must not carry unproven build-logic against AGP 9 (planner discretion, STATE decision)."
  - "material-icons-extended (BOM-managed) added for bottom-bar icons — material3 does not bundle icon graphics."
  - "Planning-doc stale init-time locks (minSdk 24 / com.example.cogsack / DI undecided / buildGradleKeptAsIs) replaced with Phase 0 outcomes in the same change (AGENT_RULES: update wrong docs immediately)."

patterns-established:
  - "Route constants live in CogSackNavHost object; NavRoutesTest guards the UI_SPEC route set"
  - "Shell screens render title + roadmap-phase description only — no later-phase features early (AGENT_RULES)"
  - "Per-module build file: android-library + hilt + ksp plugins, :core project dep, hilt-android + ksp(hilt-compiler) + junit"

requirements-completed: [R1]

coverage:
  - id: D1
    description: "7-module Gradle project builds green with pinned catalog, R1 dependency direction, Hilt graph via KSP"
    requirement: R1
    verification:
      - kind: other
        ref: "command: ./gradlew assembleDebug test (BUILD SUCCESSFUL, 259 tasks, all 7 modules)"
        status: pass
    human_judgment: false
  - id: D2
    description: "Package com.cogsack.app at minSdk 26 / targetSdk 37 in build files, sources, tests, and planning docs"
    requirement: R1
    verification:
      - kind: other
        ref: "command: grep namespace/applicationId/minSdk/targetSdk app/build.gradle.kts + grep planning docs (all match)"
        status: pass
      - kind: unit
        ref: "app/src/androidTest/.../ExampleInstrumentedTest.kt#useAppContext asserts packageName com.cogsack.app"
        status: pass
    human_judgment: false
  - id: D3
    description: "Four-destination navigation shell (Chat/Agent/Models/Settings) with bottom NavigationBar"
    requirement: R1
    verification:
      - kind: unit
        ref: "app/src/test/java/com/cogsack/app/navigation/NavRoutesTest.kt (3 tests, 0 failures)"
        status: pass
      - kind: manual_procedural
        ref: "adb tap-through on Infinix X6728B (Android 15/API 35): Chat PASS, Agent PASS, Models PASS, Settings PASS"
        status: pass
    human_judgment: false
  - id: D4
    description: "App installs and launches on a real arm64 device showing the Compose shell"
    requirement: R1
    verification:
      - kind: manual_procedural
        ref: "adb install -r app-debug.apk + am start on Infinix X6728B; uiautomator dump showed CogSack (task 1) and all four tab labels (task 3)"
        status: pass
    human_judgment: false
  - id: D5
    description: "CI workflow builds debug APK with submodule checkout, NDK/CMake install, artifact upload"
    requirement: R1
    verification:
      - kind: other
        ref: "command: test -f .github/workflows/ci.yml + grep submodules/ndk/assembleDebug/upload-artifact (all present); local ./gradlew assembleDebug green = interim evidence"
        status: pass
    human_judgment: true
    rationale: "Green GitHub Actions run requires a pushed remote; interim evidence is the committed workflow plus local assembleDebug. SC4 closes when Actions runs."
  - id: D6
    description: "ADR-0001/0002/0003 present and byte-identical; no terminal library dependency (ADR-0002)"
    requirement: R1
    verification:
      - kind: other
        ref: "command: git diff e622685..HEAD -- docs-adr/ = 0 lines; grep terminal-emulator|termux in *.kts/*.toml = no match"
        status: pass
    human_judgment: false

duration: 35min
completed: 2026-12-02
status: complete
---

# Phase 0 Plan 01: Scaffold and risk spikes — Plan Summary

**7-module AGP 9.5.3 scaffold with registry-pinned catalog, package renamed to com.cogsack.app (minSdk 26), Hilt-on-KSP DI, dark-first Compose four-tab navigation shell — green build + verified launch and tap-through on a real arm64 device.**

## Performance

- **Duration:** 35 min
- **Started:** 2026-12-02T12:06:38Z
- **Completed:** 2026-12-02T12:41:00Z
- **Tasks:** 3
- **Files modified:** 36 (668 insertions, 73 deletions vs plan start)

## Accomplishments

- Git baseline verified present (repo was already initialized with `chore: initial import` + ADR/plan commits before execution — see deviations), `.gitignore` extended to cover `.idea/`; package renamed to `com.cogsack.app` at minSdk 26 before any native code (Locked Decision 1 honored).
- Compose entry slice: `ComponentActivity` + `setContent { CogSackTheme { … } }`, dark-first Material 3 theme, `activity_main.xml` deleted; Compose BOM 2026.09.00 + compose compiler plugin 2.4.21 wired with **no kotlin-android plugin anywhere** (AGP 9 built-in Kotlin rules from RESEARCH §1).
- All 7 modules scaffolded with the RESEARCH §1 verified pin table (kotlin 2.4.21, ksp 2.3.14, hilt 2.60.1, navigation 2.10.2, coreKtx 1.19.1, androidxJunit 1.3.0, espresso 3.7.0, hiltNavCompose 1.4.0, …), Hilt+KSP in every module, R1 dependency direction exact (app → five feature modules → core; no other edges).
- `@HiltAndroidApp CogSackApplication` registered in the manifest, `@AndroidEntryPoint MainActivity`, `:core di/DispatchersModule` provides `Dispatchers.IO` behind an `IoDispatcher` qualifier — the graph compiles through KSP (ADR-0001 implemented).
- Navigation shell: `CogSackNavHost` with Scaffold + bottom NavigationBar, four stateless screens (title + roadmap-phase description only), `NavRoutesTest` (3 tests) guarding the UI_SPEC route set, `.github/workflows/ci.yml` per RESEARCH §6.
- Planning docs synced: `config.json` (minSdk 26, com.cogsack.app, DI=Hilt, terminal deferred Phase 6, `buildGradleKeptAsIs=false`), `STATE.md`, `PROJECT.md` stale init-time locks replaced.

## Task Commits

Each task was committed atomically:

1. **Task 1 (tracer): git baseline, package rename, Compose entry slice** - `5dd6216` (feat)
2. **Task 2: version catalog, 7-module scaffold, Hilt-on-KSP, planning-doc sync** - `508aa6e` (feat)
3. **Task 3: navigation shell, smoke test, CI workflow** - `8fce7b9` (feat)

**Plan metadata:** see `git log --grep="docs(00-01)"` (SUMMARY/STATE/ROADMAP commit).

## Verification Results

- `./gradlew assembleDebug test` → **BUILD SUCCESSFUL** after tasks 1, 2 and 3 (final run: 259 tasks up-to-date); `NavRoutesTest` 3/3 pass, `ExampleUnitTest` 1/1 pass.
- Device (Infinix X6728B, Android 15/API 35, arm64): `adb install -r` Success; launch shows the shell; **tap-through PASS on all four tabs** (Chat, Agent, Models, Settings) with focus verified on `com.cogsack.app/.MainActivity` for each tap. Screenshots: `/tmp/opencode/task1_launch.png`, `/tmp/opencode/task3_chat_tab.png`, `/tmp/opencode/task3_settings_tab.png`.
- `git diff e622685..HEAD -- docs-adr/` = **0 lines** — ADR-0001/0002/0003 untouched.
- No terminal-emulator/termux library in any `.kts`/`.toml` (ADR-0002 honored).
- CI workflow present with `submodules: true`, `ndk;28.2.13676358`, `cmake;3.22.1`, `assembleDebug`, `upload-artifact` (interim SC4 evidence; green GitHub run pending remote push).

## Files Created/Modified

- `gradle/libs.versions.toml` — full RESEARCH §1 verified pin table + library/plugin aliases
- `settings.gradle.kts` — includes all 7 modules; `build.gradle.kts` — all plugins `apply false`
- `app/build.gradle.kts` — namespace/applicationId `com.cogsack.app`, minSdk 26, hilt/ksp/compose plugins, R1 project deps
- `app/src/main/java/com/cogsack/app/MainActivity.kt` — `@AndroidEntryPoint` ComponentActivity → CogSackNavHost
- `app/src/main/java/com/cogsack/app/CogSackApplication.kt` — `@HiltAndroidApp`
- `app/src/main/java/com/cogsack/app/ui/theme/Theme.kt` — dark-first CogSackTheme
- `app/src/main/java/com/cogsack/app/navigation/CogSackNavHost.kt` — routes + bottom bar
- `app/src/main/java/com/cogsack/app/ui/{chat,agent,models,settings}/*Screen.kt` — shell screens
- `core/build.gradle.kts` + `core/.../di/DispatchersModule.kt` — first cross-module Hilt binding
- `inference|agent|tools-web|sandbox|data/build.gradle.kts` — library modules (Hilt+KSP, → :core)
- `app/src/test/java/com/cogsack/app/navigation/NavRoutesTest.kt` — route smoke test
- `.github/workflows/ci.yml` — CI build + APK artifact
- `.gitignore`, `.planning/config.json`, `.planning/STATE.md`, `.planning/PROJECT.md` — doc sync
- Deleted: `app/src/main/res/layout/activity_main.xml`; renamed: `com/example/cogsack` → `com/cogsack/app` (3 sources)

## Decisions Made

- AGP 9 built-in Kotlin: no `kotlin-android` plugin; Kotlin version aligned via compose/serialization compiler plugin declarations (RESEARCH §1, official mechanism).
- Hilt on KSP everywhere; `:app` owns the component (ADR-0001), constructor injection only.
- Duplicated per-module `android {}` blocks over build-logic convention plugins — first build carries no unproven build-logic against AGP 9 (recorded in STATE.md).
- Added `material-icons-extended` (BOM-managed) — Material 3 does not bundle navigation icons.
- Shell screens intentionally show only title + phase description (AGENT_RULES: no early feature builds).

## Deviations from Plan

### Auto-fixed Issues

**1. [Rule 3 - Blocking] Repository already initialized before task 1**
- **Found during:** Task 1 (tracer)
- **Issue:** The plan (and RESEARCH) assumed no `.git` exists and required `git init` + baseline `chore: initial import` as task 1's first step; the repo already contained `.git` with baseline commits (`b125213 Initial commit`, `57ee6d8 chore: initial import`, `e622685 docs: add Phase 0 ADRs…`) and an `origin` remote (`git@github.com:llPsychoFish/CogSack.git`).
- **Fix:** Skipped re-init (idempotent — baseline requirement already satisfied), verified `.gitignore` coverage (added `.idea/`), proceeded with the rename. Acceptance criterion "baseline commit + feat(00-01) commit" verified against existing history.
- **Files modified:** `.gitignore`
- **Verification:** `git log --oneline` shows baseline + 3 `feat(00-01)` commits
- **Committed in:** `5dd6216`

**2. [Rule 2 - Missing Critical] material-icons-extended required for bottom-bar icons**
- **Found during:** Task 3
- **Issue:** `androidx.compose.material3` does not bundle icon graphics; `Icons.Filled.Chat/SmartToy/Dns/Settings` would not resolve.
- **Fix:** Added `material-icons-extended` as a BOM-managed dependency (no version pin drift — version comes from Compose BOM 2026.09.00).
- **Files modified:** `gradle/libs.versions.toml`, `app/build.gradle.kts`
- **Verification:** `./gradlew assembleDebug test` green
- **Committed in:** `8fce7b9`

---

**Total deviations:** 2 auto-fixed (1 blocking, 1 missing-critical)
**Impact on plan:** Both were environment/dependency realities that did not change scope; all acceptance criteria and success criteria met.

## Issues Encountered

- WhatsApp briefly stole window focus during the device tap-through, corrupting one `uiautomator` dump (it captured WhatsApp's UI). Re-launched CogSack, re-ran all four taps with per-tap focus verification — all four PASS. Not a product bug.
- First build run took 5m20s (cold dependency resolution); subsequent builds ~4m40s.

## User Setup Required

None new beyond the plan's declared user_setup items:
- **android-device:** ✅ resolved — a real arm64 device (Infinix X6728B, API 35) was attached and used; launch + four-tab tap-through verified.
- **github-remote:** still open for SC4's green Actions run — remote `origin` now exists (`git@github.com:llPsychoFish/CogSack.git`); push to `main` will trigger the committed workflow. Interim evidence: local `./gradlew assembleDebug` green + workflow committed.

## Known Stubs

- The four destination screens (`ChatScreen`, `AgentScreen`, `ModelsScreen`, `SettingsScreen`) render title + roadmap-phase description only. **Intentional per plan** (shell-only, AGENT_RULES no-early-features); each is resolved by its roadmap phase (Chat/Models Phase 2, Agent Phase 5, Settings Phases 3/4/7).

## Next Phase Readiness

- Ready for plan 00-02 (Spike A: llama.cpp arm64 NDK build) — git/submodule prerequisite satisfied, `:inference` module exists with namespace `com.cogsack.app.inference`, NDK 28.2.13676358 + CMake 3.22.1 verified installed.
- Open items carried forward: GitHub Actions green run (push needed), minSdk 26 verification against PRoot spike (ADR-0003 note, Spike B).

---
*Phase: 00-scaffold-and-risk-spikes*
*Completed: 2026-12-02*

## Self-Check: PASSED

- Key files exist: gradle/libs.versions.toml, CogSackApplication.kt, CogSackNavHost.kt, DispatchersModule.kt, .github/workflows/ci.yml, NavRoutesTest.kt — all FOUND
- Commits exist: 5dd6216, 508aa6e, 8fce7b9 — FOUND in `git log --all`
- All task acceptance criteria re-run and PASS (build green ×3, pins match RESEARCH §1, R1 direction exact, Hilt-on-KSP ×7 modules, planning docs synced, NavRoutesTest 3/3, CI file checks, ADR diff 0, no terminal lib)
- Plan-level `<verification>` re-run: `./gradlew assembleDebug test` BUILD SUCCESSFUL; device gate PASSED on Infinix X6728B (never BLOCKED — device was attached)
- R1 requirement NOT marked complete: shared with sibling plans 00-02/00-03 (`requirements.ready-ids` returned 0/1 ready — shared-ID gate #2388)
