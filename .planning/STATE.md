# STATE — CogSack project memory

## Current phase
0 (Scaffold and risk spikes) — originally planned plans 3/3 EXECUTED (00-01 ✅, 00-02 ✅, 00-03 ✅). Phase 0 is **NOT CLOSED**: acceptance Criterion 2 (Spike A) failed on a real device. Plan 00-04 (Fix Spike A crash) was added and must pass before Phase 1 starts.

## Progress
- Plans: 3/3 originally planned complete (00-01, 00-02, 00-03). Added 00-04 as the Phase 0 acceptance gate (0/1 complete).
- Requirements: R1 in progress — Spike B **PASSED** on device (00-03); Spike A native crash **FAILED** on device (00-02 build green, device test crashed).
- Phase 0 Success Criteria: SC1 (app launches) ✅ from 00-01; SC2 (Spike A documented with device results) ❌ open; SC3 (Spike B echo hello in Alpine on device) ✅ from 00-03; SC4 (CI builds debug APK) evidence local `assembleDebug` green + workflow committed, remote run pending; SC5 (ADRs) ✅ ADR-0001/0002/0003/0004 exist.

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
- Real-device testing: yes (required by AGENT_RULES for inference + sandbox). 00-01 app launch + 4-tab tap-through ✅; 00-03 Spike B ✅; 00-02 Spike A attempted 2026-12-03 and **crashed** (see Blocker).
- Native build: llama.cpp as git submodule (commit 2614270), static linkage into libcogsack.so, useLegacyPackaging=true, arm64-v8a only (ADR-0004).

## Research completed
- llama.cpp Android arm64 build → ADR-0004 accepted (native build strategy); spike research in .planning/research/llama-cpp-android.md
- PRoot/Android W^X exec restrictions + PROOT_LOADER workaround → ADR-0003; spike research in .planning/research/proot-android.md
- Phase 0 implementation research: .planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md
- Binary provenance verified against Termux `Packages.gz` (aarch64) and dl-cdn.alpinelinux.org on 2026-12-03.

## Planning completed
- Phase 0 plans: .planning/phases/00-scaffold-and-risk-spikes/{00-01,00-02,00-03,00-04}-PLAN.md (00-04 added 2026-12-03 to close the Spike A gate)
- Validation strategy: 00-VALIDATION.md
- 00-03 artifacts: 00-03-SUMMARY.md, 00-03-SPIKE-B-RESULTS.md, ADR-0003 appended Phase 0 verification section.

## Blockers
- **Spike A device crash (open, Phase 0 gate):** 2026-12-03, Infinix X6728B (Android 15/API 35), `llama2.c-stories15M.Q4_K_M.gguf` (20,986,944 bytes) pushed to the inference test package's external files dir. `testNativeVersion()` passes; `testLoadModelAndGenerate()` crashes with SIGSEGV (`SEGV_MAPERR`) in `llama_batch_compat::init` → `llama_decode` → `Java_com_cogsack_app_inference_NativeBridge_generate`. Documented in ADR-0004 (appended "Device verification attempt" section) and captured in the instrument log. Fix tracked as plan 00-04; Phase 0 closes only when the device test passes.
- GitHub remote exists (origin → git@github.com:llPsychoFish/CogSack.git); SC4 still needs a remote CI green run — interim evidence is local `assembleDebug` green + committed `.github/workflows/ci.yml` + CI submodule checkout.

## Last session
- Completed 00-scaffold-and-risk-spikes-00-03-PLAN.md end to end, including a real-device full Alpine rootfs chroot test (PASSED). Writes: 00-03-SUMMARY.md, 00-03-SPIKE-B-RESULTS.md, appended ADR-0003 verification section, added plan 00-04, appended ADR-0004 failure record. Commits: 209f89d (feat 00-03), 16dfae1 (docs 00-03).

## Next step
Run plan 00-04 (Fix Spike A crash): correct the `llama_batch` construction in `jni_bridge.cpp`, re-run `SpikeATest` on the attached arm64 device, update 00-02-SPIKE-A-RESULTS.md and append the resolution to ADR-0004. Only then close Phase 0 and start Phase 1 (01-01).
