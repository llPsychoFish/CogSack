# PROJECT STRUCTURE

```
cogsack/
├── Docs/                      # these planning docs
├── AGENTS.md                  # copy of Docs/AGENT_RULES.md for agent tools that look at repo root
├── settings.gradle.kts
├── build.gradle.kts
├── gradle/libs.versions.toml
├── app/                       # :app
│   └── src/main/java/<pkg>/
│       ├── MainActivity.kt
│       ├── navigation/
│       ├── ui/
│       │   ├── theme/
│       │   ├── chat/          # ChatScreen, MessageList, Composer, ToolCallCard
│       │   ├── models/        # ModelLibraryScreen, DownloadSheet, ModelDetail
│       │   ├── agent/         # AgentScreen, FileTree, TerminalPane, PreviewPane, PermissionDialog
│       │   ├── settings/
│       │   └── components/
│       └── di/
├── core/                      # :core (models, Result, dispatchers, logging)
├── inference/                 # :inference
│   ├── src/main/cpp/          # CMakeLists.txt, jni_bridge.cpp, llama.cpp (git submodule)
│   └── src/main/java/<pkg>/   # LlamaEngine, ModelManager, SamplerConfig, GrammarBuilder
├── agent/                     # :agent
│   └── src/main/java/<pkg>/   # AskMode, AgentMode, AgentLoop, ToolRegistry, PromptBuilder,
│                              # ToolCallParser, Permissions, tools/ (BashTool, ReadFile, WriteFile,
│                              # EditFile, ListDir, WebSearchTool, FetchTool)
├── tools-web/                 # :tools-web (providers/, Fetcher, HtmlCleaner)
├── sandbox/                   # :sandbox (RootfsInstaller, ProotRunner, Workspace, PreviewServer)
├── data/                      # :data (db/, datastore/, repositories/)
└── docs-adr/                  # architecture decision records (short, numbered)
```

## Conventions
- Package prefix placeholder: `com.cogsack.app` (change in Phase 0 if renaming).
- One responsibility per file; UI state via `ViewModel` + `StateFlow`; UI is stateless composables.
- Tools live in `:agent/tools/`, each implements `Tool`, each has a unit test.
- Native code only in `:inference/src/main/cpp`.
- Every non-trivial decision gets a 10-line ADR in `docs-adr/`.
