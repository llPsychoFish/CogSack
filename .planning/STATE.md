# STATE — CogSack project memory

## Current phase
0 (Scaffold and risk spikes) — plan 00-02 COMPLETE (llama.cpp NDK build, JNI bridge, SpikeATest scaffold; green build). Next: plan 00-03 (Spike B: PRoot on real device).

## Progress
- Plans: 2/3 complete (00-01 ✅; 00-02 ✅; 00-03 pending)
- Requirements: R1 in progress (00-01 done; 00-02 build complete, device verification PENDING; shared with 00-03 so it stays open until both finish)

## Decisions
- Package rename to com.cogsack.app DONE in 00-01 (before any native code) — Locked Decision 1.
- minSdk 26 (raised from 24; verify against PRoot spike, note in ADR-0003) — Locked Decision 2. targetSdk 37 unchanged. Now live in build files + planning docs.
- DI: Hilt (ADR-0001) — implemented 00-01, @HiltAndroidApp + per-module KSP bindings, :core DispatchersModule first binding.
- Terminal: Termux terminal-view evaluated in Phase 6, plain Compose fallback (ADR-0002) — no library chosen now (verified: no terminal dep in catalog).
- Sandbox binary strategy: PRoot loader as libproot-loader.so in jniLibs/arm64-v8a/, PROOT_LOADER env (ADR-0003).
- Module config style: duplicated per-module android blocks (RESEARCH §3 fallback), NOT build-logic convention plugins — planner discretion confirmed at plan time (first build must not carry unproven build-logic against AGP 9). Revisit after Phase 0 if module count grows (open question 3 answered).
- AGP 9 built-in Kotlin: no kotlin-android plugin anywhere; Kotlin 2.4.21 aligned via compose/serialization compiler plugin versions (RESEARCH §1 rule, proven by green build).
- Search: keyed provider (Brave/Tavily/Serper/exa) via Settings API key, user's key for testing + fallback; DuckDuckGo HTML keyless fallback.
- Real-device testing: yes (required by AGENT_RULES for inference + sandbox). Scaffold app launch + 4-tab tap-through device-verified on Infinix X6728B (Android 15/API 35) in 00-01.
- Native build: llama.cpp as git submodule (commit 2614270), static linkage into libcogsack.so, useLegacyPackaging=true, arm64-v8a only (ADR-0004).

## Research completed
- llama.cpp Android arm64 build → ADR-0004 accepted (native build strategy); spike research in .planning/research/llama-cpp-android.md
- PRoot/Android W^X exec restrictions + PROOT_LOADER workaround → ADR-0003; spike research in .planning/research/proot-android.md
- Phase 0 implementation research: .planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md (versions registry-verified, AGP 9 rules, spike mechanics)

## Planning completed
- Phase 0 plans: .planning/phases/00-scaffold-and-risk-spikes/{00-01,00-02,00-03}-PLAN.md (3 plans, waves 1/2/3)
- Validation strategy: 00-VALIDATION.md
- Plan-checker blockers fixed: GGUF/rootfs push paths now target the test packages' own external dirs (Android 11+ scoped-storage), VALIDATION.md created.

## Blockers
- GitHub remote now exists (origin → git@github.com:llPsychoFish/CogSack.git) — SC4 (CI green run) proven once pushed and Actions runs; interim evidence: local assembleDebug green + .github/workflows/ci.yml committed.
- **Device blocker for Spike A/B:** No arm64 device currently attached. SpikeATest (00-02) and SpikeBTest (00-03) require real device per AGENT_RULES. Attach device before running connectedDebugAndroidTest.

## Last session
- Completed 00-scaffold-and-risk-spikes-00-02-PLAN.md; SUMMARY at .planning/phases/00-scaffold-and-risk-spikes/00-02-SUMMARY.md; commits 87be2a8, bb86bfe, 8d84fdc.

## Next step
Run plan 00-03 (Spike B: PRoot NDK build → jniLibs → Alpine rootfs → echo hello on device), then verify phase 0 completion.