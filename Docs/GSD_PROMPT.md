# Prompt to paste when starting the project with GSD

```
I'm starting a new project. Before you do anything else, read every markdown file in the Docs/ folder, starting with Docs/README.md and following its reading order (PROJECT.md, TECH_STACK.md, ARCHITECTURE.md, PROJECT_STRUCTURE.md, AGENT_SPEC.md, UI_SPEC.md, ROADMAP.md, AGENT_RULES.md). Treat them as the source of truth for scope, architecture, structure, and phases.

The project: an Android app (Kotlin, Jetpack Compose, Material 3) that hosts any GGUF model via llama.cpp, with two modes: Ask mode (chat + web search/fetch) and Agent mode (agent loop with tools inside an on-device PRoot Linux sandbox).

Instructions:
1. Use the phases in Docs/ROADMAP.md as the project's roadmap/milestones. Start with Phase 0, including the two risk spikes (llama.cpp on arm64, PRoot executing on current Android).
2. You are allowed and encouraged to search the web during the planning and research phases, and any time you are lost, blocked, or unsure. Check current docs for library versions, llama.cpp Android build steps, PRoot/Android execution restrictions, and Compose APIs before deciding. Record important findings in docs-adr/.
3. Follow Docs/AGENT_RULES.md throughout. Copy it to AGENTS.md at the repo root.
4. If something in Docs/ is unclear or conflicts with what research shows, tell me and propose an update instead of silently deviating.
5. Skills (Claude-style) and cloud providers are out of scope for v1; keep the code modular so they can be added later.

Start by summarizing your understanding of the project and the Phase 0 plan, then ask me only the questions you truly need answered.
```
