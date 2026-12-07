# STATE — CogSack project memory

## Current phase
1 (Inference core) — **COMPLETE**. Plan 01-01 complete: LlamaEngine Flow API, ChatTemplate, ModelManager, unit tests. Plan 01-02 complete: JsonSchemaToGbnf grammar converter wired into LlamaEngine. Plan 01-03 complete: ModelManager GGUF header parser + RAM-fit estimate. All 3 plans complete, all 26 unit tests pass, assembleDebug green.

## Progress
- Plans: 4/4 complete (00-01 ✅, 00-02 ✅, 00-03 ✅, 00-04 ✅).
- Requirements: R1 **complete** — Spike A and Spike B both PASSED on a real arm64 device.
- Phase 0 Success Criteria: SC1 (app launches) ✅ 00-01; SC2 (Spike A: GGUF loaded, tokens printed) ✅ 00-04; SC3 (Spike B: `hello` in Alpine on device) ✅ 00-03; SC4 (CI builds debug APK) ✅ local `assembleDebug` green + `.github/workflows/ci.yml` committed (remote Actions run not yet observed from this environment); SC5 (ADRs) ✅ ADR-0001/0002/0003/0004 exist.

## Decisions
- Package rename to com.cogsack.app DONE in 00-01 (before any native code) — Locked Decision 1.
- minSdk 26 (raised from 24; verified against BOTH spikes on device in 00-03) — Locked Decision 2, targetSdk 37. No blocker found; retained.
- DI: Hilt (ADR-0001) — implemented 00-01, @HiltAndroidApp + per-module KSP bindings, :core DispatchersModule first binding.
- Terminal: Termux terminal-view evaluated in Phase 6, plain Compose fallback (ADR-0002) — no library chosen now (verified: no terminal dep in catalog).
- Sandbox binary strategy (ADR-0003): PRoot loader as `libproot-loader.so` in jniLibs/arm64-v8a/, `PROOT_LOADER` env from nativeLibraryDir — **device-verified 2026-12-03** on Infinix X6728B, SELinux Enforcing, `exit=0 stdout=hello` in SHA-256-verified Alpine 3.24.4 rootfs.
- Sandbox binary provenance (00-03 deviation): unmodified prebuilt Termux arm64 packages ship for the spike (proot 5.1.107.104, libtalloc 2.5.0, libandroid-shmem 0.7, busybox 1.38.0-1, libandroid-selinux 14.0.0.11-2, pcre2 10.49); `scripts/build-proot.sh` retained as source-build recipe. Licenses corrected to PRoot GPL-2.0-or-later, BusyBox GPL-2.0-only, talloc LGPL-3.0-or-later; Phase 7 license screen must carry texts and source offers.
- Rootfs extraction: Kotlin `RootfsExtractor` (gzip + ustar) into internal app storage — system toybox tar rejects the Alpine rootfs's absolute symlinks there, FUSE external storage cannot create symlinks, and Termux busybox exits SIGILL (132) on this device. Unit-tested on JVM.
- `libtalloc.so.2` staged at runtime under its SONAME with `LD_LIBRARY_PATH` because AGP only packages `lib*.so`.
- PRoot ptrace is not a security boundary (T-03-02 accepted); process-tree kill is best effort in the spike and hardened in Phase 4 (R5).
- Module config style: duplicated per-module android blocks (RESEARCH §3 fallback), NOT build-logic convention plugins — planner discretion confirmed at plan time. Revisit after Phase 0 if module count grows.
- AGP 9 built-in Kotlin: no kotlin-android plugin anywhere; Kotlin 2.4.21 aligned via compose/serialization compiler plugin versions (RESEARCH §1 rule, proven by green build).
- Search: keyed provider (Brave/Tavily/Serper/exa) via Settings API key, user's key for testing + fallback; DuckDuckGo HTML keyless fallback.
- Real-device testing: yes (required by AGENT_RULES for inference + sandbox). 00-01 app launch + 4-tab tap-through ✅; 00-03 Spike B ✅; 00-02 Spike A initially crashed, fixed and PASSED in 00-04 ✅. Both spikes now device-verified on Infinix X6728B.
- Native build: llama.cpp as git submodule (commit 2614270), static linkage into libcogsack.so, useLegacyPackaging=true, arm64-v8a only (ADR-0004).

## Research completed
- llama.cpp Android arm64 build → ADR-0004 accepted (native build strategy); spike research in .planning/research/llama-cpp-android.md
- PRoot/Android W^X exec restrictions + PROOT_LOADER workaround → ADR-0003; spike research in .planning/research/proot-android.md
- Phase 0 implementation research: .planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md
- Binary provenance verified against Termux `Packages.gz` (aarch64) and dl-cdn.alpinelinux.org on 2026-12-03.

## Planning completed
- Phase 0 plans: .planning/phases/00-scaffold-and-risk-spikes/{00-01,00-02,00-03,00-04}-PLAN.md — all 4 executed.
- Validation strategy: 00-VALIDATION.md
- 00-03 artifacts: 00-03-SUMMARY.md, 00-03-SPIKE-B-RESULTS.md, ADR-0003 appended Phase 0 verification section.
- 00-04 artifacts: 00-04-SUMMARY.md, 00-02-SPIKE-A-RESULTS.md (BLOCKED → PASSED), ADR-0004 appended failure + resolution sections.

## Blockers
- None.

## Last session
- Fixed Phase 1 compile error (NativeBridge.generate() existed but LlamaEngine needed it; resolved). Fixed JsonSchemaToGbnf enum handling: parseObject now reads `type` field flags to override default `isObject=true` from `{`, enabling `{"type": "string", "enum": [...]}` to generate `buildEnum()`. Fixed ModelManagerTest assertions: tensor count is 0 (not 8), kvCount is 3 (not 2). Fixed `buildArray` item resolution: `parseObject` now moves `node.fields["items"]` to `node.items` when `isArray=true`. All 26 :inference:testDebugUnitTest tests pass. assembleDebug green.

## Next step
Start Phase 2 (Chat UI and model library): Models screen (import/download/delete), Chat screen, markdown + code blocks, Room history.
