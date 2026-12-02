# STATE — CogSack project memory

## Current phase
0 (Scaffold and risk spikes) — executing. Plan 00-01 (scaffold) in progress: package renamed to com.cogsack.app (minSdk 26), Compose entry slice landed, 7-module scaffold + Hilt-on-KSP wiring under way.

## Decisions
- Package rename to com.cogsack.app NOW (before any native code) — Locked Decision 1.
- minSdk 26 (raised from 24; verify against PRoot spike, note in ADR-0003) — Locked Decision 2. targetSdk 37 unchanged.
- DI: Hilt (ADR-0001).
- Terminal: Termux terminal-view evaluated in Phase 6, plain Compose fallback (ADR-0002) — no library chosen now.
- Sandbox binary strategy: PRoot loader as libproot-loader.so in jniLibs/arm64-v8a/, PROOT_LOADER env (ADR-0003).
- Module config style: duplicated per-module android blocks (RESEARCH §3 fallback), NOT build-logic convention plugins — planner discretion confirmed at plan time (first build must not carry unproven build-logic against AGP 9).
- Search: keyed provider (Brave/Tavily/Serper/exa) via Settings API key, user's key for testing + fallback; DuckDuckGo HTML keyless fallback.
- Real-device testing: yes (required by AGENT_RULES for inference + sandbox).

## Research completed
- llama.cpp Android arm64 build → ADR-0004 candidate (native build strategy); spike research in .planning/research/llama-cpp-android.md
- PRoot/Android W^X exec restrictions + PROOT_LOADER workaround → ADR-0003; spike research in .planning/research/proot-android.md
- Phase 0 implementation research: .planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md (versions registry-verified, AGP 9 rules, spike mechanics)

## Planning completed
- Phase 0 plans: .planning/phases/00-scaffold-and-risk-spikes/{00-01,00-02,00-03}-PLAN.md (3 plans, waves 1/2/3)
- Validation strategy: 00-VALIDATION.md
- Plan-checker blockers fixed: GGUF/rootfs push paths now target the test packages' own external dirs (Android 11+ scoped-storage), VALIDATION.md created.

## Blockers
- No real arm64 device attached — Spike A/B device steps and app-launch verification stay BLOCKED until one is (never claim passed without it).
- No GitHub remote existed at planning time — user supplied https://github.com/llPsychoFish/CogSack.git for push; SC4 (CI green run) proven once pushed and Actions runs.

## Next step
Run /gsd-execute-phase 0 (start with plan 00-01; attach a device before the spike plans' device steps).
