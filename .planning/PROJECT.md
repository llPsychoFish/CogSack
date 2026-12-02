# PROJECT — CogSack (project context)

## Source of truth
`Docs/PROJECT.md`, `Docs/ARCHITECTURE.md`, `Docs/AGENT_RULES.md` (copied to `AGENTS.md`). `PROJECT.md` wins on conflict.

## Problem
Android apps that run local LLMs (LLM Hub, Google AI Edge Gallery, LLM Lab) are chat-first. They do not give a local model tools, so it cannot browse the web, run code, or produce files. Result: local models feel weak for coding and real tasks.

## Vision
One Android app that hosts any GGUF model the phone can handle and gives it:
1. Ask mode — normal chat plus web search and page fetch (like ChatGPT with search).
2. Agent mode — an agent loop (feel of Claude Code / OpenCode / Kilo Code) running inside an integrated Linux sandbox: write files, run commands, build quick prototypes and UI, generate documents.

Everything runs on-device except optional web search/fetch.

## Goals (v1)
- Import/download GGUF models; run them with llama.cpp (arm64).
- Streaming chat with history, markdown, code blocks.
- Web search + fetch tools with citations in Ask mode.
- Agent mode with `bash`, file tools, and web tools inside a PRoot Linux sandbox.
- Reliable tool calling even from small models (grammar-constrained output).
- Live preview of web prototypes served from the sandbox.

## Non-goals (v1)
- Skills system (planned later; keep agent core modular).
- Cloud model providers (inference layer behind an interface so they can be added).
- iOS, desktop, Play Store polish, root features, multi-user.
- Training or fine-tuning.

## Users
Developers and students on mid-range Android phones (6–12 GB RAM) who want a private, offline-capable assistant that can actually build things.

## Constraints
- Device RAM limits model size: show a fit estimate before loading a model.
- arm64-v8a only for v1.
- Battery and thermals: allow stopping generation, show tokens/sec, warn on long agent runs.
- Android restricts executing binaries from app data directories (W^X on newer Android). Sandbox plan must account for this (see ARCHITECTURE.md, Risks).
- Privacy: no telemetry; chats, models, and workspaces stay on device.

## Success criteria
- A 1–4B model can: answer with web search citations, and in Agent mode create a small HTML/JS project, run it, and show a preview, with the user only typing a request.
- App stays responsive while generating (inference off the main thread).

## Decisions locked at initialization → resolved by Phase 0 (plan 00-01)
- minSdk 26, targetSdk 37, package com.cogsack.app — Locked Decisions 1–2 executed in plan 00-01 (build changed; `buildGradleKeptAsIs` flipped to false in config.json).
- Package: com.cogsack.app (renamed from com.example.cogsack in Phase 0; namespace, applicationId and sources all match).
- Real-device testing required for inference + sandbox (AGENT_RULES); state clearly when untested.
- Search provider: user adds a Brave/Tavily/Serper/exa API key in Settings (Android Keystore-backed); used for testing and as fallback; keyless DuckDuckGo HTML fallback per ARCHITECTURE.md.
- DI: Hilt (ADR-0001 accepted, implemented in Phase 0 with KSP). Terminal library: deferred to Phase 6 with plain-Compose fallback (ADR-0002).
