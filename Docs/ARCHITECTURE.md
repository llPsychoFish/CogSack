# ARCHITECTURE

## Modules (Gradle)
- `:app` — Compose UI, navigation, DI wiring
- `:core` — shared models, result types, utilities
- `:inference` — llama.cpp JNI bridge, model manager, sampling, grammar support
- `:agent` — modes, agent loop, tool registry, permissions, prompts
- `:tools-web` — search providers, fetch + clean
- `:sandbox` — PRoot install/manage, command runner, workspace files, preview server
- `:data` — Room, DataStore, repositories

Dependency direction: `:app` -> (`:agent`, `:data`, `:inference`, `:sandbox`, `:tools-web`) -> `:core`. `:agent` depends on interfaces from `:inference`, `:sandbox`, `:tools-web`, never on UI.

## Key interfaces
```kotlin
interface LlmEngine {
    suspend fun load(model: ModelConfig): Result<Unit>
    fun generate(request: GenRequest): Flow<GenEvent> // Token, Done(stats), Error
    suspend fun unload()
}
interface Tool { val name: String; val schema: ToolSchema; suspend fun run(args: JsonObject, ctx: ToolContext): ToolResult }
interface SearchProvider { suspend fun search(q: String, n: Int): List<SearchHit> }
interface Sandbox { suspend fun exec(cmd: String, cwd: String, timeoutMs: Long): ExecResult; val workspace: File }
```
Inference sits behind `LlmEngine` so cloud providers can be added later.

## Inference
- llama.cpp built via CMake for arm64-v8a with the best NEON/dotprod/i8mm flags the build supports; keep CPU baseline for compatibility. Consider GPU backends later, not v1.
- Run generation on a dedicated dispatcher thread; never on main.
- Use mmap for loading; estimate RAM = model file size + KV cache (context × layers × dims) and warn if it exceeds ~70% of available RAM.
- Use the chat template embedded in the GGUF; allow per-model override.
- Support: temperature, top-p, top-k, min-p, repeat penalty, context size, threads, max tokens, stop strings.
- Support **GBNF grammar / JSON-schema constrained sampling** (essential for small-model tool calls).
- Cancellation must work mid-generation. Expose tokens/sec and prompt-processing stats.

## Agent loop (summary; full detail in AGENT_SPEC.md)
build prompt -> generate (grammar-constrained) -> parse tool call -> permission check -> run tool -> append result -> repeat until `final` or limit.

## Web tools
- Search: pluggable providers (Brave / Tavily / Serper with user key; DuckDuckGo HTML as keyless fallback, expect it to be brittle). Keep provider list in settings.
- Fetch: OkHttp + Jsoup, strip boilerplate, convert to compact markdown, truncate to a token budget, return source URL.
- Ask mode injects top results as context with numbered citations; model must cite by number.

## Sandbox
- Rootfs: Alpine minirootfs by default (small), Debian optional. Downloaded on first use into app-private storage; show progress and checksum verification.
- PRoot runs commands; workspace directory bind-mounted into the rootfs at `/workspace` and also visible to the app for file browsing.
- Preinstall on first run: `bash`, `git`, `python3`, `nodejs`, `npm`, `curl`, common build tools (user-selectable bundle).
- Network from sandbox allowed; agent web access mostly goes through app tools.
- Preview: agent starts a local HTTP server inside the sandbox on a port; app opens `http://127.0.0.1:<port>` in a WebView pane.
- Command execution: timeout, output size cap, kill process tree on cancel.

## Risks (research these early with web search)
1. **Executing binaries on newer Android** (W^X): binaries in app data dirs may be blocked for apps targeting recent SDKs. Known approaches: ship PRoot and loader as native libraries in `jniLibs` (executable from `nativeLibraryDir`), or lower targetSdk for sideloaded builds. Verify current state first (Phase 0 spike).
2. **Small-model tool-calling quality**: mitigate with grammars, short steps, few tools, retries with error feedback.
3. **RAM/thermals**: crashes from OOM; add fit estimator and graceful errors.
4. **Search brittleness**: keyless scraping breaks; keep providers swappable.
5. **Google Play policy** on downloading executables: target GitHub/F-Droid style distribution first.
6. **Licensing**: check licenses of llama.cpp, any terminal library, and any code taken from reference apps.

## Data model (Room)
`Conversation(id, title, mode, modelId, createdAt)`, `Message(id, conversationId, role, content, toolCalls?, createdAt)`, `AgentRun(id, conversationId, workspacePath, status)`, `ModelEntry(id, name, path, sizeBytes, quant, contextDefault, templateOverride?)`.
