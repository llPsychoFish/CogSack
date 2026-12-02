# AGENT RULES (for the coding agent building this project)

## First
- Read every file in `Docs/` before planning. `PROJECT.md` is the source of truth for scope.

## Web search
- You may and should search the web during planning and research phases (library versions, llama.cpp Android build steps, PRoot on current Android, Compose APIs, Hugging Face GGUF details).
- You may also search the web whenever you are lost, blocked by an error, or unsure about an API. Prefer official docs and the project repos; note the source in the relevant ADR or commit message.
- Verify versions and APIs against current docs before pinning; do not rely on memory.

## Engineering rules
- Work phase by phase per `ROADMAP.md`. Do not build later-phase features early.
- Keep modules and dependency direction as in `ARCHITECTURE.md`.
- Kotlin only for app code; native code only in `:inference/src/main/cpp`.
- No heavy work on the main thread. Expose long work as Flows or suspend functions with cancellation.
- Every tool, parser, and repository gets unit tests. Run them before saying a task is done.
- Small commits with clear messages. Write an ADR in `docs-adr/` for any decision that is hard to reverse.
- Never add telemetry or network calls other than search/fetch/model downloads.
- Do not copy code from reference apps without checking its license.
- Real-device testing is required for inference and sandbox work; say clearly when something was not tested on a device.
- If a doc is wrong or incomplete, update it in the same change and mention it.
