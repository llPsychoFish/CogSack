# STATE — CogSack project memory

## Current phase
2 (Chat UI and model library) — **IN PROGRESS**. 02-01 T01 (Room wiring, entities, DAOs, schema export), T02 (repositories + injectable `Clock`), T03 (`ChatViewModel`), T04 (markdown/message rendering) and T05 (real `ChatScreen`, OOM dialog, error banner) are done, together with plan Prerequisites 1 (`InferenceModule`) and 4 (markdown renderer). T06 (native token streaming) and T07 (GGUF chat template) were completed earlier in the phase. 16 `:data`, 45 `:inference` and 15 `:app` unit tests pass; `:data:assembleDebugAndroidTest` and `:app:assembleDebug` green. Instrumented DAO tests, the Compose UI tests and every device criterion are NOT run — no device attached. 02-02 is implemented on the host side: Room v2 `models` table + `MIGRATION_1_2` (schema committed and byte-compared against the generated `2.json`), `ModelRepository`, `ModelManager` SAF-correct import (DISPLAY_NAME, `.part` staging, GGUF magic validation, space check) behind the `ModelFiles` seam, `ModelsViewModel` (disk/Room reconciliation, import, delete-with-unload, URL validation, download rows), the Models screen (list, fit badges, import picker, delete/replace dialogs, transfer list, download dialog), and resumable downloads (`DownloadEngine` with `Range` resume + SHA-256, `DownloadTransport`/OkHttp, typed `dataSync` `DownloadService` with notification and cancel). 23 `:data` and 30 `:app` unit tests pass (8 new download, 10 new model-library); `ADRs: ADR-0005` records the storage/resume/FGS/deletion decisions. NOT implemented: HF repo file browsing (direct `.gguf` links only); nothing device-tested.

02-01 T10 is partly done: `lintDebug` passes with 0 errors (only Gradle-dependency version warnings) and `app/src/androidTest/.../ChatScreenTest.kt` adds six Compose UI tests including the mid-stream unterminated code fence; it compiles via `:app:assembleDebugAndroidTest` but has NOT been executed. T09's device checks and the rotate/process-death UI tests remain blocked — no device attached (`adb devices` empty).

1 (Inference core) — **COMPLETE**. Plan 01-01 complete: LlamaEngine Flow API, ChatTemplate, ModelManager, unit tests. Plan 01-02 complete: JsonSchemaToGbnf grammar converter wired into LlamaEngine. Plan 01-03 complete: ModelManager GGUF header parser + RAM-fit estimate. All 3 plans complete, all 26 unit tests pass, assembleDebug green.

Code review hardening applied (Phase 1 review):
- jni_bridge.cpp: std::mutex guards g_model/g_ctx/g_sampler/g_vocab; g_generation_in_flight atomic so unload()/loadModel() wait for in-flight generate(); g_cancel_flag no longer reset at generate() start; llama_memory_clear at start of each generate(); n_batch/n_ctx limits enforced with distinct error codes; llama_decode error codes (1/2/<0) surfaced via nativeLastError(); UTF-8 output via retry-with-larger-buffer for llama_token_to_piece; llama_perf_context_reset per generation; #include <cstdio> added.
- NativeBridge.kt: nativeLastError() added to external surface.
- LlamaEngine.kt: surfaces nativeLastError() as ERROR: messages in Flow output.
- SpikeATest.kt: load/generate/unload wrapped in try/finally; testRepeatedGenerateOnOneModel added.

## Progress
- Plans: 4/4 complete (00-01 ✅, 00-02 ✅, 00-03 ✅, 00-04 ✅).
- Requirements: R1 **complete** — Spike A and Spike B both PASSED on a real arm64 device.
- Phase 0 Success Criteria: SC1 (app launches) ✅ 00-01; SC2 (Spike A: GGUF loaded, tokens printed) ✅ 00-04; SC3 (Spike B: `hello` in Alpine on device) ✅ 00-03; SC4 (CI builds debug APK) ✅ local `assembleDebug` green + `.github/workflows/ci.yml` runs testDebugUnitTest + lintDebug + assembleDebug; SC5 (ADRs) ✅ ADR-0001/0002/0003/0004 exist.

## Decisions
- Package rename to com.cogsack.app DONE in 00-01 (before any native code) — Locked Decision 1.
- minSdk 26 (raised from 24; verified against BOTH spikes on device in 00-03) — Locked Decision 2, targetSdk 37. No blocker found; retained.
- DI: Hilt (ADR-0001) — implemented 00-01, @HiltAndroidApp + per-module KSP bindings, :core DispatchersModule first binding.
- Terminal: Termux terminal-view evaluated in Phase 6, plain Compose fallback (ADR-0002) — no library chosen now (verified: no terminal dep in catalog).
- Sandbox binary strategy (ADR-0003): PRoot loader as `libproot-loader.so` in jniLibs/arm64-v8a/, `PROOT_LOADER` env from nativeLibraryDir — **device-verified 2026-12-03** on Infinix X6728B, SELinux Enforcing, `exit=0 stdout=hello` in SHA-256-verified Alpine 3.24.4 rootfs.
- Sandbox binary provenance (00-03 deviation): unmodified prebuilt Termux arm64 packages ship for the spike (proot 5.1.107.104, libtalloc 2.5.0, libandroid-shmem 0.7, busybox 1.38.0-1, libandroid-selinux 14.0.0.11-2, pcre2 10.49); `scripts/build-proot.sh` retained as source-build recipe. Licenses corrected to PRoot GPL-2.0-or-later, BusyBox GPL-2.0-only, talloc LGPL-3.0-or-later; Phase 7 license screen must carry texts and source offers.
- Rootfs extraction: Kotlin `RootfsExtractor` (gzip + ustar) into internal app storage — system toybox tar rejects the Alpine rootfs's absolute symlinks there, FUSE external storage cannot create symlinks, and Termux busybox exits SIGILL (132) on this device. Unit-tested on JVM. Supports PAX/GNU long-name headers and hardlinks; throws IOException on unsafe entries with partial-tree cleanup.
- `libtalloc.so.2` staged at runtime under its SONAME with `LD_LIBRARY_PATH` because AGP only packages `lib*.so`. ProotRunner stages all required libs under SONAMEs atomically (temp file + rename), refreshes stale copies on size/mtime/hash mismatch, throws MissingLibraryException when a required packaged lib is missing. prepareSandbox() is a suspend function; exec() is suspend on Dispatchers.IO with TMPDIR=app cacheDir.
- PRoot ptrace is not a security boundary (T-03-02 accepted); process-tree kill now targets the process group (kill -9 -<pgid>) to reach grandchildren; destroyForcibly remains fallback.
- RootfsVerifier.ALPINE_URL points to the versioned path (/alpine/v3.24/releases/aarch64/...); verifyBytes propagates NoSuchAlgorithmException instead of returning false.
- Backup/data-extraction rules exclude sandbox/, models/, chat/ from cloud backup and device transfer.
- Theme: CogSackTheme derives dark/light from Configuration.UI_MODE_NIGHT (isSystemInDarkTheme equivalent); dark default per UI_SPEC; dynamicColor unused.
- NavigationBarItem: removed duplicated Modifier.semantics contentDescription (one content description per tab item via Icon only).
- Module config style: duplicated per-module android blocks (RESEARCH §3 fallback), NOT build-logic convention plugins — planner discretion confirmed at plan time. Revisit after Phase 0 if module count grows.
- AGP 9 built-in Kotlin: no kotlin-android plugin anywhere; Kotlin 2.4.21 aligned via compose/serialization compiler plugin versions (RESEARCH §1 rule, proven by green build).
- Search: keyed provider (Brave/Tavily/Serper/exa) via Settings API key, user's key for testing + fallback; DuckDuckGo HTML keyless fallback.
- Real-device testing: yes (required by AGENT_RULES for inference + sandbox). 00-01 app launch + 4-tab tap-through ✅; 00-03 Spike B ✅; 00-02 Spike A initially crashed, fixed and PASSED in 00-04 ✅. Both spikes now device-verified on Infinix X6728B.
- Native build: llama.cpp vendored at inference/src/main/cpp/llama.cpp (commit 2614270), static linkage into libcogsack.so, useLegacyPackaging=true, arm64-v8a only (ADR-0004). Not a git submodule; .gitattributes added so Windows checkouts get real files for libbusybox.so (was a symlink).

## Research completed
- llama.cpp Android arm64 build → ADR-0004 accepted (native build strategy); spike research in .planning/research/llama-cpp-android.md
- PRoot/Android W^X exec restrictions + PROOT_LOADER workaround → ADR-0003; spike research in .planning/research/proot-android.md
- Phase 0 implementation research: .planning/phases/00-scaffold-and-risk-spikes/00-RESEARCH.md
- Binary provenance verified against Termux `Packages.gz` (aarch64) and dl-cdn.alpinelinux.org on 2026-12-03.

## Planning completed
- Phase 2 plans: .planning/phases/02-chat-ui-and-model-library/{02-01-chat-screen,02-02-models-screen}/PLAN.md — written 2026-12-08, reviewed against the Phase 1 code the same day. Review corrections: replaced non-existent markdown libraries with `com.mikepenz:multiplatform-markdown-renderer` 0.46.0 (Apache-2.0, verified); added the missing Room wiring (room-compiler in catalog, `:data` deps, KSP schema export, FK CASCADE, on-device DAO tests); corrected the JNI task to `jni_bridge.cpp` + `NativeBridge` with JavaVM attach/detach constraints; recorded that `LlamaEngine` exposes `Flow<String>` + `stats()` (no `GenEvent`/`Done`); recorded that `ChatTemplate`/`ModelManager` do not read `tokenizer.chat_template` yet; added the missing `InferenceModule` Hilt bindings; added the manifest permissions and typed `dataSync` foreground service required at targetSdk 37; corrected the SAF import path (`DISPLAY_NAME`, `*/*`, progress, space check).
- Phase 0 plans: .planning/phases/00-scaffold-and-risk-spikes/{00-01,00-02,00-03,00-04}-PLAN.md — all 4 executed.
- Validation strategy: 00-VALIDATION.md
- 00-03 artifacts: 00-03-SUMMARY.md, 00-03-SPIKE-B-RESULTS.md, ADR-0003 appended Phase 0 verification section.
- 00-04 artifacts: 00-04-SUMMARY.md, 00-02-SPIKE-A-RESULTS.md (BLOCKED → PASSED), ADR-0004 appended failure + resolution sections.

## Blockers
- None.

## Last session
- Applied code review fixes across inference (thread-safe JNI bridge, KV cache clear, error codes, UTF-8 safety) and sandbox (SONAME staging, suspend exec, process-tree kill, RootfsExtractor PAX/hardlink support, RootfsVerifier versioned URL). Added tests: RootfsVerifierTest, RootfsExtractorTest, ProotRunnerStagingTest, repeated-generate in SpikeATest. All :sandbox:testDebugUnitTest and :inference:testDebugUnitTest pass. CI now runs testDebugUnitTest + lintDebug + assembleDebug with JDK 17. .gitattributes added for libbusybox.so. README/ADR-0004 updated to remove submodule claims (vendored tree).

## Next step
Device verification of Phase 2 on the Infinix X6728B (no device attached so far): chat streaming granularity/cancel latency, rotation + `am kill`, `connectedDebugAndroidTest` for `ChatScreenTest`, SAF import of a real GGUF, download pause/resume across `am kill`, delete of a loaded model, and the RAM-fit verdicts for 1B vs 3B files. Remaining build work: HF repo file browsing (deferred, direct `.gguf` links work), plus the ADRs already recorded.

## Phase 2 chat notes (T03)
- `ChatViewModel` (`app/.../ui/chat/ChatViewModel.kt`) owns one conversation: created lazily on the first send (title = clipped first user message, mode CHAT, `modelId` = model path), remembered in `SavedStateHandle` (`conversationId`, `modelPath`), messages always reloaded from Room. The engine is reused across turns and unloaded (with `cancel()`) in `onCleared()`, so a rotation mid-stream keeps the partial answer and stops the native loop.
- Writes are throttled: the assistant row is appended empty once, then written by id at most every 200 ms; `streamingText` in `ChatUiState` carries the text between flushes and the final write runs in `withContext(NonCancellable)`.
- RAM gate: `ModelCatalog` (`listModels`, `estimateRamFit`) is the new `:inference` seam implemented by `ModelManager`, so the OOM path is unit-tested without `ActivityManager`. A `loadModel() == false` above 70% of available RAM maps to `OomError`, below it to a generic load error.
- `:app` now depends on `:core` explicitly (it previously only got `Clock` transitively, which is `implementation`-scoped in `:data` and therefore invisible to KSP).

## Phase 2 chat UI notes (T04/T05)
- Rendering: `MarkdownText` wraps mikepenz 0.46.0 `rememberMarkdownState(markdown, retainState = true)` and `markdownComponents(codeBlock = highlightedCodeBlock, codeFence = highlightedCodeFence)`. Whole-text re-parse per token is intentional (the state is a string, not an append stream); `retainState` keeps the previous render on screen instead of a loading flash. Fenced code gets a language header + copy button from `-code`, so no hand-written `CodeBlock`.
- `ChatScreen` is stateless below `ChatContent`, which the three `@Preview`s drive (empty, streaming, OOM). No top bar yet: UI_SPEC's title/model-chip/web-toggle bar belongs to Ask mode (Phase 3), and `ChatUiState` has no conversation title.
- **Renderer JVM caveat:** the markdown artifact is compiled for Java 21 (class file 65). D8 dexes it fine, but it cannot be loaded by the JDK 17 unit-test JVM (`UnsupportedClassVersionError`), so partial-markdown tolerance is NOT unit-tested. Do not raise the project toolchain for this; a Compose UI test on a device is the honest check (T10, still unrun).
- `hiltViewModel` moved to `androidx.hilt.lifecycle.viewmodel.compose` in hilt-navigation-compose 1.4.0; the old `androidx.hilt.navigation.compose` import is deprecated.
- Compose UI tests use `androidx.compose.ui.test.junit4.v2.createComposeRule` (the non-`v2` one is deprecated: it ran on `UnconfinedTestDispatcher`). `assertExists` is a member of `SemanticsNodeInteraction`, so importing it is an error. `ui-test-junit4` (androidTest, BOM-managed) + `ui-test-manifest` (debug) are in the catalog now.

## Phase 2 model library notes (02-02)
- Storage: `models` table (Room v2, `MIGRATION_1_2`), entity mirrors the GGUF header + download state; `ModelRepository` is pure Room. `:data` still does not depend on `:inference`: `ModelsViewModel` reconciles disk (`ModelFiles.listModels()`) with rows and maps `ModelMetadata` <-> `ModelEntity` in `ui/models/ModelMapping.kt`.
- `ModelManager.importModel` now takes `displayName`/`sizeHint`/`overwrite`/progress, copies to `<name>.gguf.part`, rejects non-GGUF by magic (`header.version == 0`), checks `usableSpace`, and only then renames into place.
- Downloads: `DownloadEngine` resumes from the `.part` length with `Range`, restarts when the server ignores Range, and verifies SHA-256 when given; `DownloadTransport` isolates OkHttp (including HF `resolve` 302s and 401/403 messages); `DownloadService` is a typed `dataSync` FGS started via `DownloadController`, updating the row/notification at most every 500 ms and detaching the notification when the queue drains. Resume after process death is manual (Resume button) — no `START_STICKY` re-enqueue of the last URL.
- Navigation: tapping a model opens `chat/model/{modelPath}` (a second Chat destination) so a fresh `SavedStateHandle` carries the chosen path and starts a new conversation; a different model is never swallowed by a restored chat.

## Phase 2 engine notes
- Streaming API: `NativeBridge.generateStreaming(prompt, maxTokens, grammar, TokenCallback): Int` (`jni_bridge.cpp` `TokenEmitter`). The callback runs on the calling JVM thread, so no `AttachCurrentThread`; local refs are deleted per token and a throwing callback breaks the loop. Grammar filtering reuses `make_grammar_sampler()` (grammar node + greedy selector).
- `LlamaEngine` now takes `NativeApi` (default `NativeBridgeApi`) — context was dropped because it was unused; `InferenceModule` provides `LlamaEngine()`.
- Chat templates: `ChatTemplate.formatGgufPrompt(messages, ggufTemplate)` renders the GGUF Jinja template when it stays inside the supported subset (`GgufChatTemplate`), else falls back to the family formatter detected from the template's markers (llama3 / gemma / chatml). `ModelMetadata.chatTemplate` now carries `tokenizer.chat_template`; GGUF parsing moved to `GgufHeaderParser.kt` (top-level, unit-testable).
