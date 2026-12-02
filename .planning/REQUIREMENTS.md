# REQUIREMENTS — CogSack v1

Scope: Phase 0–7 per Docs/ROADMAP.md. Non-goals per Docs/PROJECT.md (skills, cloud providers, iOS, desktop, training).

## R1 — Multi-module Gradle project
- Modules: :app, :core, :inference, :agent, :tools-web, :sandbox, :data
- Dependency direction: :app -> (:agent, :data, :inference, :sandbox, :tools-web) -> :core. :agent depends only on interfaces from :inference, :sandbox, :tools-web, never on UI.
- Version catalog (libs.versions.toml), Gradle Kotlin DSL.
- Kotlin only for app code; native code only in :inference/src/main/cpp.

## R2 — llama.cpp inference (arm64-v8a)
- Build llama.cpp via NDK CMake for arm64-v8a; JNI bridge (load/generate/cancel/unload).
- Generation on dedicated dispatcher, never main thread; stream tokens as Flow.
- Sampler params: temperature, top-p, top-k, min-p, repeat penalty, context size, threads, max tokens, stop strings.
- Chat template embedded in GGUF; per-model override.
- mmap loading; RAM-fit estimate = model file size + KV cache; warn if > ~70% available RAM.
- GBNF grammar / JSON-schema constrained sampling for tool calls.
- Cancellation mid-generation; expose tokens/sec and prompt-processing stats.

## R3 — Ask mode (chat + web search)
- Streaming chat with history, markdown, code blocks; Room persistence.
- Web search toggle; pluggable SearchProvider (keyed Brave/Tavily/Serper/exa via Settings API key + DuckDuckGo HTML keyless fallback).
- Fetch + clean pages (OkHttp + Jsoup) to compact markdown, truncated to token budget, return source URL.
- Numbered citations [1]; source sheet; offline handling.
- Model decides or user forces search; inject top results as context.

## R4 — Agent mode (PRoot sandbox agent loop)
- Workspace-bound conversation (/workspace in sandbox).
- Tools: bash, read_file, write_file, edit_file, list_dir, web_search, fetch_url, final.
- Grammar-enforced tool-call JSON: {"thought","tool","args"}; max 3 consecutive errors then stop.
- Loop: max steps (default 25), max wall time, loop detection on repeated identical calls.
- Context trimming: keep system prompt + task + last N steps; summarize/drop older outputs; keep file tree summary.
- Permissions: Ask each time (default), Auto for read-only, Auto-approve in workspace; always confirm danger list (rm -rf, writes outside /workspace, network installs if disabled) and first web-tool use per session.
- Every step persisted to Room; runs survive app restarts.
- Stop at any time.

## R5 — Sandbox (PRoot Linux)
- Rootfs: Alpine minirootfs default (Debian optional), downloaded first use into app-private storage; progress + checksum verification.
- PRoot runs commands; workspace bind-mounted at /workspace; visible to app for file browsing.
- Preinstall on first run: bash, git, python3, nodejs, npm, curl, common build tools (user-selectable bundle).
- exec with timeout, output size cap, kill process tree on cancel.
- W^X workaround: PRoot loader as libproot-loader.so in jniLibs/arm64-v8a/; PROOT_LOADER env var.
- Preview: agent starts local HTTP server in sandbox; app opens http://127.0.0.1:<port> in WebView pane.

## R6 — UI (Jetpack Compose + Material 3)
- Single activity, Navigation Compose; bottom bar/drawer: Chat, Agent, Models, Settings.
- Dark-first with light option; dynamic color optional; large touch targets; one-handed use; stream everything (no blocking spinners).
- Screens: Models (import/download/delete, RAM-fit estimate), Chat (Ask), Agent (step cards, files/terminal/preview tabs, permission dialog), Settings (search keys, agent perms, appearance, privacy).
- Footer stats: tokens/sec, context used/max; collapsible.
- Accessibility: content descriptions, 48dp targets, font scaling, contrast.

## R7 — Data (Room + DataStore)
- Entities: Conversation, Message, AgentRun, ModelEntry.
- DataStore for settings (search keys encrypted via Android Keystore, agent perms, appearance).

## R8 — Privacy & security
- No telemetry; no network except search/fetch/model downloads.
- Chats, models, workspaces on device only.
- Sandbox is security boundary; never expose app private data except workspace mount.

## Acceptance criteria (per phase)
See Docs/ROADMAP.md phases 0–7. Phase 0: app launches, both spikes documented with results, CI builds debug APK. Phase 7: 30-minute soak test without leaks/crashes on two devices.
