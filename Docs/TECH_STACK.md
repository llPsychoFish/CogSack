# TECH STACK

Always check the latest stable versions before pinning. Use web search for this.

| Area | Choice | Notes |
|---|---|---|
| Language | Kotlin | Java only if a library forces it; C++ for llama.cpp glue |
| UI | Jetpack Compose + Material 3 | Single-activity, Navigation Compose |
| Async | Kotlin Coroutines + Flow | Stream tokens as Flow |
| DI | Hilt (or Koin) | Pick one in Phase 0 and stay consistent |
| Storage | Room (chats, messages, agent runs) + DataStore (settings) | |
| Networking | OkHttp (+ Kotlinx Serialization) | Search + fetch |
| HTML parsing | Jsoup | Clean fetched pages to markdown/text |
| Native | NDK + CMake, llama.cpp as submodule, JNI bridge | arm64-v8a only in v1 |
| Sandbox | PRoot + Alpine (default) or Debian rootfs | See ARCHITECTURE.md |
| Terminal | Termux terminal-view/terminal-emulator library (verify license/fit) or custom Compose view | Decide in Phase 6 |
| Markdown | Compose markdown renderer library with code highlighting | Pick in Phase 2 |
| Build | Gradle Kotlin DSL, version catalog (`libs.versions.toml`) | |
| Min SDK | 26 (raise if needed) | Verify against sandbox needs |
| Testing | JUnit, Turbine (Flow), Compose UI tests, instrumented tests on device | |

## Reference
- LLM Hub (open-source Android GGUF app): study model loading, download flow, chat UI. Check its license before reusing any code; write own agent and sandbox layers.
- llama.cpp Android example: JNI and build setup.
- Kelivo and SAM Agent: prior art for Linux sandbox via PRoot on Android.
