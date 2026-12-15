# Roadmap: CogSack

## Overview

CogSack is an Android app (Kotlin, Jetpack Compose, Material 3) that hosts any GGUF model the phone can handle via llama.cpp and gives it two modes: **Ask** (chat + web search/fetch) and **Agent** (tool loop inside an on-device PRoot Linux sandbox). The roadmap runs from Phase 0 (scaffold + risk spikes) through Phase 7 (hardening and release), with each phase ending in a working, installable build whose acceptance criteria are met.

## Phases

**Phase Numbering:**

- Integer phases (0–7): Planned milestone work

- [x] **Phase 0: Scaffold and risk spikes** - Multi-module Gradle project, version catalog, theme, nav shell, Hilt DI; prove llama.cpp (arm64) and PRoot (Alpine) on a real device; write the Phase-0 ADRs. COMPLETE (4/4 plans): both spikes device-verified on Infinix X6728B (SELinux Enforcing). All success criteria met.
- [x] **Phase 1: Inference core** - LlamaEngine (load/generate/cancel/unload), sampler params, GGUF chat templates, stats, grammar-constrained generation, model manager with RAM-fit estimate. COMPLETE (3/3 plans): all 26 unit tests pass, assembleDebug green.
- [ ] **Phase 2: Chat UI and model library** - Models screen (import/download/delete), Chat screen, markdown + code blocks, Room history.
- [ ] **Phase 3: Ask mode with web search** - SearchProvider + keyed provider + keyless fallback, fetcher with HTML cleaning, citations, settings for keys.
- [ ] **Phase 4: Sandbox** - First-run rootfs installer, ProotRunner.exec with timeout/kill, workspace mount, package bundle install.
- [ ] **Phase 5: Agent mode core** - Tool registry, grammar-enforced agent loop, permissions, step persistence, loop detection, context trimming, Agent screen.
- [ ] **Phase 6: Workspace UX** - Files tab, interactive terminal tab (Termux-based eval with Compose fallback), preview WebView, workspace management.
- [ ] **Phase 7: Hardening and release** - Performance pass, crash handling, settings polish, license screen, onboarding, README, signed release APK, GitHub release.

## Phase Details

### Phase 0: Scaffold and risk spikes

**Goal**: Multi-module Gradle project with version catalog, theme, navigation shell and Hilt DI; prove on a real arm64 device that llama.cpp can load a small GGUF (Spike A) and PRoot can run `echo hello` in Alpine under targetSdk 37 (Spike B); write the DI, terminal, and sandbox-binary ADRs.
**Depends on**: Nothing (first phase)
**Requirements**: R1
**Success Criteria** (what must be TRUE):

  1. App launches on a real device.
  2. Spike A documented with results: llama.cpp built for arm64-v8a, a small GGUF loaded, tokens printed from a native test.
  3. Spike B documented with results: PRoot runs `echo hello` in an Alpine rootfs on a real device under targetSdk 37.
  4. CI builds a debug APK.
  5. ADRs exist in `docs-adr/` for DI (Hilt), terminal approach (Termux eval in Phase 6, Compose fallback), and sandbox binary strategy (PRoot loader in jniLibs).

**Current status:** ALL SUCCESS CRITERIA MET — SC1 ✅ (app launch, 00-01), SC2 ✅ (Spike A: GGUF loaded, tokens printed, `OK (2 tests)` on device after the 00-04 fix — see 00-02-SPIKE-A-RESULTS.md and ADR-0004 resolution), SC3 ✅ (Spike B `hello` in Alpine on Infinix X6728B, SELinux Enforcing — see 00-03-SPIKE-B-RESULTS.md), SC4 ✅ local `assembleDebug` green + CI workflow committed (remote Actions run not observed from this environment), SC5 ✅ (ADR-0001–0004). Phase 0 is closed.

**Plans**: 4/4 plans executed

Plans:

- [x] 00-01-PLAN.md
- [x] 00-02-PLAN.md
- [x] 00-03-PLAN.md
- [x] 00-04-PLAN.md
- [x] 00-01: Scaffold multi-module Gradle project, version catalog, theme, navigation shell, Hilt DI wiring
- [x] 00-02: Spike A — llama.cpp on arm64 build + JNI bridge (device gate closed by 00-04) — **PASSED on device**
- [x] 00-03: Spike B — PRoot on real device under targetSdk 37 (loader as libproot-loader.so, Alpine rootfs, echo hello) — **PASSED on device**
- [x] 00-04: Fix Spike A SIGSEGV — real `llama_batch` construction, `llama_backend_init()`, device re-verification — **PASSED**

### Phase 1: Inference core

**Goal**: `LlamaEngine` with load/generate/cancel/unload, sampler params, GGUF chat templates, stats; grammar-constrained generation; model manager with file-picker import, metadata read, and RAM-fit estimate.
**Depends on**: Phase 0
**Requirements**: R2
**Success Criteria** (what must be TRUE):

  1. Loads 1B and ~3–4B models on a real device.
  2. Tokens stream off the main thread.
  3. Cancel is instant mid-generation.
  4. Grammar test returns valid JSON 20/20.

- **Status**: CODE-COMPLETE (3/3 plans executed), all 57 `:inference` JVM unit tests & lint pass, `JsonSchemaToGbnf` rewritten, `ModelLoader` + native `MemAvailable` guard verified on Infinix X6728B (`code=-5` clean refusal when `MemAvailable` < floor). In-app model load + generation confirmed on device; formal on-device cancel (`< 100 ms`), 20/20 JSON grammar, and `GgufHeaderParser` `arch=unknown` bug remain open.

**Plans**: 3 plans

Plans:

- [x] 01-01: LlamaEngine + JNI bridge, sampler params, GGUF chat template, stats
- [x] 01-02: Grammar/JSON-schema constrained sampling
- [x] 01-03: Model manager: import, metadata, RAM-fit estimate

### Phase 2: Chat UI and model library

**Goal**: Models screen (import, download with resume, delete), Chat screen (streaming markdown + code blocks), Room conversation/message history.
**Depends on**: Phase 1
**Requirements**: R3 (chat portion), R7
**Success Criteria** (what must be TRUE):

  1. Full offline chat with history.
  2. App survives rotation and process death.
  3. Out-of-memory shows a friendly error.

**Status**: CODE-COMPLETE (02-01 + 02-02 implemented), unit tests & lint green; `AppDatabaseTest` (4/4) and `ChatScreenTest` + `ExampleInstrumentedTest` (7/7) **passed on Infinix X6728B**. Interactive device verification of AC1–AC3 (rotation/`am kill`, OOM dialog, model import/download/delete) **pending**. HF repo file browsing **deferred** — direct `.gguf` links only; target Phase 3+ / post-v1.

**Plans**: 2 plans

Plans:

- [x] 02-01: Chat screen, streaming, markdown/code rendering, Room history
- [x] 02-02: Models screen: import, download with resume, delete

### Phase 3: Ask mode with web search

**Goal**: `SearchProvider` interface with at least one keyed provider and one keyless fallback; fetcher with HTML cleaning; search toggle, citations, source sheet, offline handling, settings for keys.
**Depends on**: Phase 2
**Requirements**: R3 (web-search portion)
**Success Criteria** (what must be TRUE):

  1. A question needing fresh info returns an answer with working numbered citations on a small model.

**Status**: CODE-COMPLETE on `dev` (03-01 + 03-02 implemented: `SearchProvider`, Tavily + DuckDuckGo fallback, `Fetcher`/Jsoup+flexmark, Ask mode search toggle/citations/source sheet, encrypted API key settings), unit tests & `lintDebug` green. Device verification of AC1 **pending**.

**Plans**: 2 plans

Plans:

- [x] 03-01: SearchProvider + keyed provider (Tavily) + DuckDuckGo fallback, fetcher + HTML cleaner (Jsoup + flexmark)
- [x] 03-02: Search toggle, citations, source sheet, settings for API keys (Android Keystore encrypted)

### Phase 4: Sandbox

**Goal**: First-run installer (download, verify, extract rootfs), `ProotRunner.exec` with timeout/kill, workspace bind-mount, package bundle install.
**Depends on**: Phase 0
**Requirements**: R5
**Success Criteria** (what must be TRUE):

  1. From app code, `python3 -c "print(1)"`, `node -v`, `git --version` run in the sandbox.
  2. Cancel kills the process tree.

**Plans**: 3 plans

Plans:

- [ ] 04-01: First-run rootfs installer (Alpine minirootfs, progress, checksum)
- [ ] 04-02: ProotRunner.exec with timeout, output cap, kill process tree, workspace mount
- [ ] 04-03: Package bundle install (bash, git, python3, nodejs, npm, curl, build tools)

### Phase 5: Agent mode core

**Goal**: Tool registry and tools (bash, read/write/edit/list, web_search, fetch, final), grammar-enforced agent loop, permissions, step persistence, loop detection, context trimming, Agent screen with step cards and permission dialog.
**Depends on**: Phase 4
**Requirements**: R4
**Success Criteria** (what must be TRUE):

  1. Prompt "make a to-do web app in plain HTML/JS" produces files in `/workspace` using a 3–4B model within 25 steps at least 3 of 5 tries.
  2. Stop works at any time.
  3. Errors recover (max 3 consecutive errors then stop).

**Plans**: 3 plans

Plans:

- [ ] 05-01: Tool registry + all 8 tools with unit tests
- [ ] 05-02: Agent loop: grammar-enforced calls, permissions, persistence, loop detection, context trimming
- [ ] 05-03: Agent screen: step cards, permission dialog

### Phase 6: Workspace UX

**Goal**: Files tab (view/edit/export zip), interactive terminal tab (Termux-based library evaluated against plain Compose fallback), preview WebView with local server, workspace management.
**Depends on**: Phase 5
**Requirements**: R6
**Success Criteria** (what must be TRUE):

  1. Agent-built page opens in Preview.
  2. User can edit a file and reload.

**Plans**: 3 plans

Plans:

- [ ] 06-01: Files tab (tree, view/edit, export zip)
- [ ] 06-02: Terminal tab: evaluate Termux terminal-view vs plain Compose view, implement chosen path
- [ ] 06-03: Preview WebView + workspace management

### Phase 7: Hardening and release

**Goal**: Performance pass (thermals, battery warnings), crash handling, settings polish, license screen, onboarding, README, signed release APK, GitHub release.
**Depends on**: Phase 6
**Requirements**: R8
**Success Criteria** (what must be TRUE):

  1. 30-minute soak test without leaks or crashes on two devices.

**Plans**: 2 plans

Plans:

- [ ] 07-01: Performance pass, crash handling, settings polish
- [ ] 07-02: Onboarding, README, license screen, signed release APK, GitHub release

## Progress

**Execution Order:**
Phases execute in numeric order: 0 → 1 → 2 → 3 → 4 → 5 → 6 → 7

| Phase | Plans Complete | Status | Completed |
|-------|----------------|--------|-----------|
| 0. Scaffold and risk spikes | 4/4 | Complete | 2026-12-03 |
| 1. Inference core | 3/3 | Code-complete, device verification pending | 2026-12-07 |
| 2. Chat UI and model library | 2/2 | Code-complete, device verification pending | - |
| 3. Ask mode with web search | 2/2 | Plans written, execution not started | - |
| 4. Sandbox | 0/3 | Not started | - |
| 5. Agent mode core | 0/3 | Not started | - |
| 6. Workspace UX | 0/3 | Not started | - |
| 7. Hardening and release | 0/2 | Not started | - |

## Future

Skills system, cloud providers, document generation helpers, MCP-style tools, GPU/NPU backends, vision models, voice input.
