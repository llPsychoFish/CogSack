# ROADMAP

Each phase ends with a working, installable build and its acceptance criteria met. Do not start a phase before the previous one passes.

## Phase 0 — Scaffold and risk spikes
- Create multi-module Gradle project (see PROJECT_STRUCTURE.md), version catalog, theme, navigation shell, DI.
- **Spike A:** build llama.cpp for arm64 with CMake, load a small GGUF on a real device, print tokens from a native test.
- **Spike B:** prove PRoot can run `echo hello` in Alpine on a real device under the target SDK (research current Android exec restrictions first).
- Write ADRs for DI choice, terminal approach, sandbox binary strategy.
- Accept: app launches, both spikes documented with results, CI builds debug APK.

## Phase 1 — Inference core
- `LlamaEngine` with load/generate/cancel/unload, sampler params, chat templates from GGUF, stats.
- Grammar-constrained generation working (JSON schema or GBNF).
- Model manager: import from file picker, metadata read (name, quant, context), RAM-fit estimate.
- Accept: loads 1B and ~3–4B models, streams tokens off main thread, cancel is instant, grammar test returns valid JSON 20/20.

## Phase 2 — Chat UI and model library
- Models screen (import, download with resume, delete), Chat screen, markdown + code blocks, Room history.
- Accept: full offline chat with history; app survives rotation and process death; OOM shows friendly error.

## Phase 3 — Ask mode with web search
- `SearchProvider` interface + at least one keyed provider + one keyless fallback; fetcher with HTML cleaning.
- Search toggle, citations, source sheet, offline handling, settings for keys.
- Accept: question needing fresh info returns answer with working numbered citations on a small model.

## Phase 4 — Sandbox
- First-run installer (download, verify, extract rootfs), `ProotRunner.exec` with timeout/kill, workspace mount, package bundle install.
- Accept: from app code, run `python3 -c "print(1)"`, `node -v`, `git --version` in the sandbox; cancel kills process tree.

## Phase 5 — Agent mode core
- Tool registry and tools (bash, read/write/edit/list, web_search, fetch, final), loop with grammar-enforced calls, permissions, step persistence, loop detection, context trimming.
- Agent screen with step cards and permission dialog.
- Accept: prompt "make a to-do web app in plain HTML/JS" produces files in `/workspace` using a 3–4B model within 25 steps at least 3 of 5 tries; Stop works; errors recover.

## Phase 6 — Workspace UX
- Files tab (view/edit/export zip), interactive terminal tab, preview WebView with local server, workspace management.
- Accept: agent-built page opens in Preview; user can edit a file and reload.

## Phase 7 — Hardening and release
- Performance pass (thermals, battery warnings), crash handling, settings polish, license screen, onboarding, README, signed release APK, GitHub release.
- Accept: 30-minute soak test without leaks or crashes on two devices.

## Future
Skills system, cloud providers, document generation helpers, MCP-style tools, GPU/NPU backends, vision models, voice input.
