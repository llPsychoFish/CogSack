# CogSack

An Android app that runs local GGUF models with llama.cpp and gives them real tools: web
search/fetch in **Ask mode** and a Linux sandbox in **Agent mode**. Everything runs
on-device except the optional web search/fetch. Private by design — no telemetry, no cloud
model providers in v1.

## Status

**Phases 0–3 are implemented on `dev` (as of 2026-12-14).** Phase 0 is fully verified on a real
device; Phases 1–3 pass all JVM unit tests and `lintDebug`, with partial device verification
completed on an Infinix X6728B (Android 15, 3.83 GB RAM) and interactive/end-to-end device checks
pending before starting Phase 4.

| Phase | Status |
|---|---|
| 0 — Scaffold and risk spikes | ✅ Complete — both spikes verified on a real arm64 device |
| 1 — Inference core | 🟡 Code-complete — unit tests & lint pass; RAM-fit + native guards hardened; device AC1–AC4 pending |
| 2 — Chat UI and model library | 🟡 Code-complete — unit tests, lint, Room DB (4/4) & Compose UI (7/7) pass on device; interactive flows pending |
| 3 — Ask mode with web search | 🟡 Code-complete — search/fetch, citations, encrypted key settings implemented & unit-tested; device AC pending |
| 4 — Sandbox | Planned |
| 5 — Agent mode core | Planned |
| 6 — Workspace UX | Planned |
| 7 — Hardening and release | Planned |

Full detail is in [`.planning/ROADMAP.md`](.planning/ROADMAP.md), current state in
[`.planning/STATE.md`](.planning/STATE.md), and scope/vision in [`Docs/PROJECT.md`](Docs/PROJECT.md).

## What it is building toward

- **Ask mode** — chat with web search and page fetch, with numbered citations.
- **Agent mode** — a tool loop (bash, file tools, web tools) inside a PRoot Linux sandbox;
  can create a small HTML/JS project and show a live preview.
- Local model import/download, streaming responses, history, cancellation and a RAM-fit
  estimate before loading a model.
- Designed for mid-range arm64 phones (6–12 GB RAM); v1 targets `arm64-v8a` only.

## Phase 0 results

Both high-risk spikes were proven on a real **Infinix X6728B** (Android 15 / API 35,
SELinux Enforcing), not an emulator and not `adb run-as`:

- **Spike A — llama.cpp:** a small GGUF loads, tokens stream from JNI, generation cancels
  and unloads cleanly. The first device run crashed in `llama_decode`; the root cause was
  casting a C++ `llama_batch_ext` object to the unrelated C `llama_batch` struct. The fix
  builds a real `llama_batch` and is documented in
  [`00-02-SPIKE-A-RESULTS.md`](.planning/phases/00-scaffold-and-risk-spikes/00-02-SPIKE-A-RESULTS.md)
  and [`ADR-0004`](docs-adr/ADR-0004-Native-build-strategy.md).
- **Spike B — PRoot:** `/bin/echo hello` runs inside a SHA-256-verified Alpine 3.24.4
  rootfs from the app process under `targetSdk 37`, with `exit=0` and stdout `hello`.
  See [`00-03-SPIKE-B-RESULTS.md`](.planning/phases/00-scaffold-and-risk-spikes/00-03-SPIKE-B-RESULTS.md)
  and [`ADR-0003`](docs-adr/ADR-0003-Sandbox-binary-strategy.md).

## Architecture

Seven Gradle modules; dependencies point inward to `:core`:

| Module | Role |
|---|---|
| `:app` | Jetpack Compose UI, navigation, Hilt wiring, launcher `MainActivity` |
| `:core` | Shared models, result types, coroutine dispatchers |
| `:inference` | llama.cpp (vendored) + JNI bridge, `LlamaEngine`, `ModelManager`, `GgufHeaderParser` |
| `:agent` | Ask/Agent modes, tool registry, loop, permissions (future phases) |
| `:tools-web` | Search providers, fetcher, HTML cleaning |
| `:sandbox` | PRoot runner, SHA-256 rootfs verifier/extractor (Phase 4 hardens it) |
| `:data` | Room, DataStore, repositories |

See [`Docs/ARCHITECTURE.md`](Docs/ARCHITECTURE.md) and
[`Docs/PROJECT_STRUCTURE.md`](Docs/PROJECT_STRUCTURE.md). Architecture decisions are
numbered in [`docs-adr/`](docs-adr/).

## Requirements

- JDK 17, Android Studio (AGP 9.5.3 / Gradle 9.6.0 — use the bundled wrapper)
- Android SDK platform 37, NDK `28.2.13676358`, CMake `3.22.1`
- A **physical arm64-v8a device** with USB debugging for inference/sandbox tests

Key pins live in `gradle/libs.versions.toml`: Kotlin 2.4.21, Hilt 2.60.1, Compose BOM
2026.09.00. `minSdk = 26`, `targetSdk = 37`. Native code only in
`inference/src/main/cpp`; llama.cpp is vendored at `inference/src/main/cpp/llama.cpp`
(pinned to commit `2614270`, not a git submodule).

## Build

```sh
git clone <repo-url>
cd CogSack
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`. CI builds the same APK on
push/PR to `main` (see `.github/workflows/ci.yml`); it runs JVM unit tests and lint,
and installs the NDK/CMake components above.

In Android Studio, open the repository root, run **File → Sync Project with Gradle Files**,
select the **app** run configuration and the connected device, then press Run.

## Tests

```sh
# All JVM unit tests and lint (no device needed)
./gradlew testDebugUnitTest lintDebug

# Instrumented tests — require a real arm64 device
./gradlew :data:connectedDebugAndroidTest :app:connectedDebugAndroidTest
./gradlew :inference:installDebugAndroidTest :sandbox:installDebugAndroidTest

adb shell mkdir -p /sdcard/Android/data/com.cogsack.app.inference.test/files \
                /sdcard/Android/data/com.cogsack.app.sandbox.test/files
adb push path/to/model.gguf \
  /sdcard/Android/data/com.cogsack.app.inference.test/files/model.gguf
adb push path/to/alpine-minirootfs-3.24.4-aarch64.tar.gz \
  /sdcard/Android/data/com.cogsack.app.sandbox.test/files/alpine-minirootfs-3.24.4-aarch64.tar.gz

./gradlew :inference:connectedDebugAndroidTest :sandbox:connectedDebugAndroidTest assembleDebug
```

Real-device testing is mandatory for inference and sandbox work. Reinstalling a test APK
clears its `Android/data` directory, so re-push the fixtures before a repeat run. A missing
fixture fails the test; `SpikeATest` checks `ModelManager.estimateRamFit` before loading so
oversized models skip cleanly on low-RAM devices instead of triggering LMKD/OOM.

## Licensing and privacy

App code is [MIT](LICENSE). Bundled native binaries are third-party: PRoot
(GPL-2.0-or-later), BusyBox (GPL-2.0-only), talloc (LGPL-3.0-or-later), plus
libandroid-shmem, libandroid-selinux and pcre2. Their license texts and corresponding
source offers belong in the Phase 7 license screen; provenance for the Phase 0 binaries is
recorded in the ADRs above. No code was copied from reference apps.

No analytics, telemetry or background network calls; web access is limited to user-initiated
search/fetch and model/rootfs downloads.

## Development workflow

Work happens on the `dev` branch. Keep commits small and conventional, add a unit test for
every tool/parser/repository, run tests before declaring a task done, and write an ADR for
decisions that are hard to reverse. See [`Docs/AGENT_RULES.md`](Docs/AGENT_RULES.md) and
[`AGENTS.md`](AGENTS.md) for the full rules.
