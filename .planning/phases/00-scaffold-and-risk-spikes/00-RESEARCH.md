# Phase 0: Scaffold and risk spikes — Research

**Researched:** 2026-12-02
**Domain:** Android multi-module Gradle build, Hilt DI, llama.cpp NDK build, PRoot sandbox, CI
**Confidence:** HIGH (versions registry-verified; AGP 9 built-in-Kotlin/Hilt wiring from official docs; proot build steps MEDIUM)

## Summary

Phase 0 creates a 7-module Gradle project on AGP 9.5.3 / Gradle 9.6.0 (both already pinned and mutually compatible), renames the package to `com.cogsack.app`, raises minSdk to 26, wires Hilt via KSP, and proves two risks on a real arm64 device: llama.cpp native inference (Spike A) and PRoot `echo hello` under targetSdk 37 (Spike B). The single biggest wiring change vs. a stock Android project: **AGP 9 has built-in Kotlin — do NOT apply `org.jetbrains.kotlin.android`**; Kotlin/KGP version is chosen by declaring the Compose/Serialization compiler plugins, kapt is incompatible (use KSP), and `useLegacyPackaging = true` is load-bearing for BOTH spikes (llama.cpp backends and execve of shipped `.so` binaries from `nativeLibraryDir`). The repo has **no `.git` yet** — `git init` must precede the llama.cpp submodule, and "CI builds debug APK" requires a GitHub remote.

**Primary recommendation:** Pin the verified version set below in one batch, scaffold all 7 modules with Hilt+KSP before any native code, then Spike A → Spike B, each ending with results appended to `docs-adr/`.

<phase_requirements>
## Phase Requirements

| ID | Description | Research Support |
|----|-------------|------------------|
| R1 | Multi-module Gradle project: :app, :core, :inference, :agent, :tools-web, :sandbox, :data; version catalog; Kotlin DSL; dependency direction `:app -> (:agent, :data, :inference, :sandbox, :tools-web) -> :core`; Kotlin only, native only in `:inference/src/main/cpp` | Technical Approach §1–3 (versions, module wiring, convention plugins, package rename) |
| R1-spike-A | (Roadmap SC2) llama.cpp arm64 built, small GGUF loaded, tokens printed from native test | Technical Approach §4 |
| R1-spike-B | (Roadmap SC3) PRoot runs `echo hello` in Alpine on real device under targetSdk 37 | Technical Approach §5 |
| R1-CI | (Roadmap SC4) CI builds debug APK | Technical Approach §6 |
| R1-ADR | (Roadmap SC5) ADRs for DI, terminal, sandbox binary strategy exist | Noted: ADR-0001/0002/0003 already written — do not rewrite; Spike A adds ADR-0004 (native build strategy) |
</phase_requirements>

## Locked Decisions (Phase 0)

(From orchestrator; no CONTEXT.md exists in the phase dir.)

1. **Package rename to `com.cogsack.app` NOW**, before any native code. Current is `com.example.cogsack`. Touches: Gradle `namespace`/`applicationId`, Kotlin source dirs, tests. (Manifest already has no `package` attribute — see §3.)
2. **minSdk 26** (currently 24 in `app/build.gradle.kts:13` `minSdk = 24`) — verify against PRoot spike and note in ADR-0003. targetSdk 37 stays (`targetSdk = 37`).
3. **DI: Hilt** (ADR-0001 accepted — implement, don't re-decide).
4. **Terminal:** Termux library evaluated in Phase 6, plain Compose fallback (ADR-0002) — do not pick a library in Phase 0.
5. **Sandbox binaries:** PRoot loader as `libproot-loader.so` in `jniLibs/arm64-v8a/`, `PROOT_LOADER` env var (ADR-0003 accepted — implement, don't re-decide).
6. **Real-device testing required** for inference + sandbox (AGENT_RULES); state clearly when something was not device-tested.
7. ADRs 0001/0002/0003 already exist in `docs-adr/` — **note them, do not rewrite**.

---

## Technical Approach

### 1. Version pins (registry-verified 2026-12-02)

| Library / Tool | Pin | Why / Provenance |
|---|---|---|
| AGP | **9.5.3** (already in `gradle/libs.versions.toml:2` `agp = "9.5.3"`) | Newest `<version>` in AGP maven-metadata; 9.5 line is current stable (9.5.0 Oct 2026) [VERIFIED: dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml] |
| Gradle wrapper | **9.6.0** (already pinned `gradle/wrapper/gradle-wrapper.properties:5` `distributionUrl=...gradle-9.6.0-bin.zip`) | AGP 9.5 minimum **and** default Gradle = 9.6.0 [CITED: developer.android.com/build/releases/agp-9-5-0-release-notes] |
| Kotlin (KGP) | **2.4.21** | Current documented-stable: matrix covers 2.4.20–2.4.21 → Gradle 7.6.3–9.7.0, AGP 8.5.2–9.3.1 [CITED: kotlinlang.org/docs/gradle-configure-project.html, updated 06 Oct 2026]. Kotlin 2.5.0 exists on Maven (`<release>2.5.0`) but is **not yet in the compatibility matrix** → prefer 2.4.21 [VERIFIED: repo1.maven.org/.../kotlin-gradle-plugin/maven-metadata.xml] |
| Hilt (dagger) | **2.60.1** | Latest `<release>` on Maven Central; official dagger.dev setup shows 2.60.1 [VERIFIED: repo1.maven.org/.../hilt-android/maven-metadata.xml] [CITED: dagger.dev/hilt/gradle-setup.html] |
| androidx.hilt:hilt-navigation-compose | **1.4.0** | Newest [VERIFIED: dl.google.com/.../androidx/hilt/hilt-navigation-compose/maven-metadata.xml] |
| KSP | **2.3.14** | Latest `<release>`; KSP ≥2.3.0 is no longer tied to Kotlin versions [VERIFIED: repo1.maven.org/.../symbol-processing-api/maven-metadata.xml] [CITED: developer.android.com/build/migrate-to-built-in-kotlin] |
| Compose BOM | **2026.09.00** (Compose 1.12.x, Material3 1.4.0) | Exists on Google Maven; needs compileSdk 37 + AGP ≥9.2 → satisfied [VERIFIED: dl.google.com/.../androidx/compose/compose-bom/maven-metadata.xml]. **Do not use 2026.11.01**: it exists but requires `compileSdk 37.1` + Kotlin 2.2+; SDK platform 37.1 is not installed locally [CITED: developer.android.com/blog/posts/jetpack-compose-november-2026-release] |
| Navigation Compose | **2.10.2** | newest [VERIFIED: maven metadata] |
| Room | **2.8.5** | newest in `room-runtime` line [VERIFIED: maven metadata]. NOTE: AndroidX also ships a new "Room3" line (3.0.3, listed on stable-channel page) — resolve Room2-vs-Room3 in Phase 2, not Phase 0 |
| DataStore | **1.3.0** (`datastore-preferences`) | newest [VERIFIED: maven metadata] |
| kotlinx-serialization-json | **1.13.0** | `<release>` [VERIFIED: repo1.maven.org] |
| OkHttp | **5.5.1** | `<release>` (OkHttp 5 is stable) [VERIFIED: repo1.maven.org] |
| Jsoup | **1.24.1** | `<release>` [VERIFIED: repo1.maven.org] |
| JUnit | **4.13.2** (keep) | `<release>` [VERIFIED: repo1.maven.org] |
| Turbine | **1.2.1** | `<release>` [VERIFIED: repo1.maven.org] |
| kotlinx-coroutines | **1.11.0** | `<release>` [VERIFIED: repo1.maven.org] |
| androidx.core:core-ktx | **1.19.1** | newest [VERIFIED: maven metadata] |
| androidx.test.ext:junit / espresso | **1.3.0 / 3.7.0** | newest (catalog has stale 1.1.5 / 3.5.1 — update) [VERIFIED: maven metadata] |
| NDK | **28.2.13676358** | AGP 9.x default; already installed at `~/Android/Sdk/ndk/28.2.13676358` [CITED: AGP 9.5 release notes] [VERIFIED: local SDK] |
| CMake | **3.22.1** (SDK copy) | installed; llama.cpp requires `cmake_minimum_required(VERSION 3.14...3.28)` → 3.22.1 in range [VERIFIED: raw.githubusercontent.com/ggml-org/llama.cpp/master/CMakeLists.txt] |
| JDK | **17** for compile (AGP min); daemon JDK **25** via `gradle/gradle-daemon-jvm.properties` (`toolchainVersion=25`, foojay-provisioned) | [CITED: AGP 9.5 release notes] [VERIFIED: gradle-daemon-jvm.properties] |

**AGP 9 built-in Kotlin — the critical wiring rule** [CITED: developer.android.com/build/migrate-to-built-in-kotlin]:
- Do **NOT** apply `org.jetbrains.kotlin.android` / `alias(libs.plugins.kotlin.android)` — it is incompatible with AGP 9's new DSL and fails with "plugin no longer required".
- AGP 9.0–9.5 default & minimum KGP = **2.2.10**. To use KGP 2.4.21: declare `org.jetbrains.kotlin.plugin.compose` and `org.jetbrains.kotlin.plugin.serialization` **with version 2.4.21** in the top-level `plugins` block — Gradle then aligns KGP to 2.4.21 automatically (official mechanism). Alternative: `buildscript { dependencies { classpath("org.jetbrains.kotlin:kotlin-gradle-plugin:2.4.21") } }`.
- **kapt is incompatible with built-in Kotlin.** Official: migrate to KSP (recommended); if kapt is unavoidable, use `com.android.legacy-kapt` at the AGP version. → **Use KSP** for Hilt.
- Do not set `android.builtInKotlin=false` (opt-out removed in AGP 10).

**Version catalog additions** (replace stale template entries):

```toml
[versions]
agp = "9.5.3"                     # keep
kotlin = "2.4.21"
ksp = "2.3.14"
hilt = "2.60.1"
composeBom = "2026.09.00"
navigation = "2.10.2"
room = "2.8.5"
datastore = "1.3.0"
serialization = "1.13.0"
okhttp = "5.5.1"
jsoup = "1.24.1"
coroutines = "1.11.0"
junit = "4.13.2"
turbine = "1.2.1"
coreKtx = "1.19.1"
androidxJunit = "1.3.0"
espresso = "3.7.0"
hiltNavCompose = "1.4.0"

[plugins]
android-application = { id = "com.android.application", version.ref = "agp" }
android-library      = { id = "com.android.library",      version.ref = "agp" }
kotlin-compose      = { id = "org.jetbrains.kotlin.plugin.compose", version.ref = "kotlin" }
kotlin-serialization = { id = "org.jetbrains.kotlin.plugin.serialization", version.ref = "kotlin" }
ksp                 = { id = "com.google.devtools.ksp", version.ref = "ksp" }
hilt                = { id = "com.google.dagger.hilt.android", version.ref = "hilt" }
```

**Installation:** no `npm`-style install — versions resolve through the catalog at first `./gradlew` run. Root `build.gradle.kts` declares all plugins `apply false`.

### 2. Hilt + multi-module wiring

[CITED: dagger.dev/hilt/gradle-setup.html] — official setup, current for 2.60.1:

- **Root** `build.gradle.kts`: `alias(libs.plugins.hilt) apply false`, `alias(libs.plugins.ksp) apply false`, `alias(libs.plugins.kotlin.compose) ...`, `alias(libs.plugins.kotlin.serialization) ...`.
- **Every module that declares bindings** (`:core`, `:inference`, `:agent`, `:tools-web`, `:sandbox`, `:data`): apply `libs.plugins.hilt` + `libs.plugins.ksp`; dependencies:
  ```kotlin
  implementation(libs.hilt.android)          // com.google.dagger:hilt-android
  ksp(libs.hilt.compiler)                    // com.google.dagger:hilt-compiler
  ```
- **`:app`**: additionally `@HiltAndroidApp` Application class (add `android:name=".CogSackApplication"` to manifest), `@AndroidEntryPoint` on `MainActivity`, `implementation(libs.hilt.navigation.compose)`.
- **Per-module `@Module @InstallIn(...)` classes** live in each module's `di/` package; `:app` owns the component, no service locator (ADR-0001).
- Constructor injection everywhere (keeps a future DI swap mechanical — ADR-0001 consequence).
- Testing deps if needed later: `hilt-android-testing` 2.60.1 + `ksp`/`kspAndroidTest` of `hilt-compiler` (verified present on Maven Central).

**Ordering caveat (MEDIUM confidence):** Hilt's Gradle plugin must be AGP-9-new-DSL compatible; 2.60.1 is current (Dec 2026) and AGP 9 went stable Jan 2026, so compatibility is expected but **unproven until first build** — first verification task in plan 00-01 is `./gradlew :app:assembleDebug`. If the Hilt plugin fails, fallback = check dagger issue tracker / bump (do NOT silently switch to Koin — locked decision).

### 3. Multi-module structure, conventions, package rename

**`settings.gradle.kts`** — append after existing `include(":app")` (line 26):

```kotlin
include(":app", ":core", ":inference", ":agent", ":tools-web", ":sandbox", ":data")
```

Repositories/`pluginManagement` blocks already correct (FAIL_ON_PROJECT_REPOS, google+mavenCentral) [VERIFIED: settings.gradle.kts:17-23].

**Convention config — recommend included-build convention plugins** (`build-logic/` + `includeBuild("build-logic")` in settings; now-in-android pattern): 3 plugins `cogsack.android.library`, `cogsack.android.application`, `cogsack.hilt` carrying compileSdk 37 / minSdk 26 / targetSdk 37 (app only) / JVM 11 / compose / ksp wiring; module files shrink to ~10 lines each. **Fallback (acceptable for 7 modules):** duplicate a ~20-line `android {}` block per module — fewer moving parts, but every module must be edited if minSdk changes. Pick convention plugins unless the first build surfaces AGP-9 issues with `build-logic`; do not mix both styles.

Per-module namespaces (AGP 9 `android.uniquePackageNames=true` default requires distinct namespaces [CITED: AGP 9.0 release notes]):

| Module | `namespace` | Plugin |
|---|---|---|
| `:app` | `com.cogsack.app` | com.android.application + hilt + compose |
| `:core` | `com.cogsack.app.core` | com.android.library (+ hilt) |
| `:inference` | `com.cogsack.app.inference` | com.android.library + hilt + native build (§4) |
| `:agent` | `com.cogsack.app.agent` | com.android.library + hilt |
| `:tools-web` | `com.cogsack.app.tools.web` | com.android.library + hilt |
| `:sandbox` | `com.cogsack.app.sandbox` | com.android.library + hilt |
| `:data` | `com.cogsack.app.data` | com.android.library + hilt |

**Dependency direction (R1):** `:app → (:agent, :data, :inference, :sandbox, :tools-web)`; all of those → `:core`. `:agent` may depend on **interfaces** from `:inference`/`:sandbox`/`:tools-web` (declare interfaces in `:core` or as `api`/`implementation` project deps per ARCHITECTURE "key interfaces") but never on `:app`/UI. Enforce later with a unit test that walks `configurations` (optional Phase 0 nice-to-have).

**Package rename checklist (`com.example.cogsack` → `com.cogsack.app`):**
1. `app/build.gradle.kts:6` `namespace = "com.cogsack.app"`; line 12 `applicationId = "com.cogsack.app"`; line 13 `minSdk = 26`.
2. Move sources: `app/src/main/java/com/example/cogsack/` → `app/src/main/java/com/cogsack/app/`; same for `src/test/...` and `src/androidTest/...` (3 files exist: MainActivity.kt, ExampleUnitTest.kt, ExampleInstrumentedTest.kt).
3. Update `package` statements + imports; `AndroidManifest.xml` has **no `package` attribute** [VERIFIED: app/src/main/AndroidManifest.xml:1-4 — `<manifest xmlns:android="http://schemas.android.com/apk/res/android" xmlns:tools="http://schemas.android.com/tools">`], so nothing to remove — only add `android:name=".CogSackApplication"` when Hilt app lands.
4. `android:name=".MainActivity"` in manifest (line 15) resolves against namespace → becomes `com.cogsack.app.MainActivity` automatically once namespace changes.
5. Update `.planning/config.json` `questions.minSdk`/`package` and STATE.md (they still say 24 / com.example.cogsack).
6. Old `com.example.cogsack` debug install on the device can be uninstalled — no data migration (greenfield, not in Runtime State Inventory scope: no git, no live services, no OS-registered state, no secrets, no build artifacts beyond `build/` which is regenerated).

**Do not touch:** `Docs/` structure, ADR-0001/2/3 content.

### 4. Spike A — llama.cpp NDK build (arm64-v8a)

Reuse `.planning/research/llama-cpp-android.md` (do not redo). Official docs confirm the flags [CITED: github.com/ggml-org/llama.cpp docs/android.md + docs/build.md via Context7]:

```
cmake -DCMAKE_TOOLCHAIN_FILE=$ANDROID_NDK/build/cmake/android.toolchain.cmake \
      -DANDROID_ABI=arm64-v8a -DANDROID_PLATFORM=android-26 \
      -DGGML_NATIVE=OFF -DGGML_OPENMP=OFF -DGGML_LLAMAFILE=OFF -DLLAMA_OPENSSL=OFF
```
(`GGML_NATIVE=OFF` mandatory for cross-compile; docs use `android-28`, we pass `android-26` to match locked minSdk — AGP's `externalNativeBuild` injects the platform from `minSdk` automatically; if link fails on missing APIs, raise minSdk and note it in ADR-0003 per locked decision 2.)

**Layout:**
```
inference/src/main/cpp/
├── CMakeLists.txt          # ours: add_subdirectory(llama.cpp) + add_library(cogsack SHARED jni_bridge.cpp)
├── jni_bridge.cpp          # ~8 JNI fns: load/generate/cancel/unload/stats
└── llama.cpp/              # git submodule https://github.com/ggml-org/llama.cpp
```
Our `CMakeLists.txt` (shape): `cmake_minimum_required(VERSION 3.22)` → `set(LLAMA_BUILD_TESTS/EXAMPLES/SERVER OFF CACHE BOOL "" FORCE)` → `add_subdirectory(llama.cpp)` → `add_library(cogsack SHARED jni_bridge.cpp)` → `target_link_libraries(cogsack PRIVATE llama ggml)`. Static linkage (default `BUILD_SHARED_LIBS=OFF`) → one `libcogsack.so`, simplest packaging.

**`:inference/build.gradle.kts` essentials:**
```kotlin
android {
    namespace = "com.cogsack.app.inference"
    compileSdk { version = release(37) }
    defaultConfig {
        minSdk = 26
        ndk { abiFilters += listOf("arm64-v8a") }          // arm64 only (PROJECT constraint)
        externalNativeBuild.cmake.arguments += listOf(
            "-DGGML_NATIVE=OFF", "-DGGML_OPENMP=OFF",
            "-DGGML_LLAMAFILE=OFF", "-DLLAMA_OPENSSL=OFF")
    }
    externalNativeBuild.cmake { path = file("src/main/cpp/CMakeLists.txt"); version = "3.22.1" }
    packaging { jniLibs { useLegacyPackaging = true } }     // REQUIRED (below)
}
```
- **`useLegacyPackaging = true`** — required so `.so` files are extracted to disk (`extractNativeLibs=true`): (a) llama.cpp ggml backend `.so` loading fails when compressed [CITED: .planning/research/llama-cpp-android.md], (b) Spike B needs real files in `nativeLibraryDir` for execve.
- **CMake version pinned via AGP `externalNativeBuild.cmake.version`** (3.22.1 installed; in llama.cpp's supported 3.14–3.28 range).
- 16 KB page alignment: NDK r28 default → satisfied (needed on Android 15+ arm64 devices) [CITED: TermFold ANDROID-COMPATIBILITY.md].
- Optional perf flags for later (`GGML_CPU_KLEIDIAI=ON`); not needed for Spike A success.

**Spike execution:**
1. `git init` + initial commit (submodule prerequisite — **repo is not a git repo today** [VERIFIED: env check "no .git"]).
2. `git submodule add https://github.com/ggml-org/llama.cpp inference/src/main/cpp/llama.cpp`.
3. `jni_bridge.cpp` with file-level statics for model/context/batch/sampler (one model at a time; per existing research).
4. Build debug APK → install on real arm64 device.
5. **Small GGUF:** ~100–400 MB class (e.g. SmolLM2-135M or Qwen2.5-0.5B-Instruct Q4_K_M) — download on host, install the test APK first (`./gradlew :inference:installDebugAndroidTest`), then `adb push model.gguf /sdcard/Android/data/com.cogsack.app.inference.test/files/` — the **test package's own** external dir; Android 11+ blocks cross-package reads of another app's `Android/data` (com.cogsack.app's dir returns EACCES), so the test resolves the path via its own `getExternalFilesDir(null)` (no runtime permission needed), instrumented test in `:inference` loads it and asserts token output; print tokens via `__android_log_print` + returned string.
6. **Results →** new `docs-adr/ADR-0004-Native-build-strategy.md` (per research plan) + device/test transcript. llama.cpp license = **MIT** (verified raw LICENSE: "MIT License / Copyright (c) 2023-2026 The ggml authors") [VERIFIED: raw.githubusercontent.com/ggml-org/llama.cpp/master/LICENSE] → ship license text, no source-obligation issues.

### 5. Spike B — PRoot `echo hello` under targetSdk 37

Reuse `.planning/research/proot-android.md` + ADR-0003. Concrete mechanics [CITED: Bibarud/TermFold docs/ANDROID-COMPATIBILITY.md, written 2026-10-01]:

- PRoot intercepts guest `execve` via ptrace; the **loader** (tiny static ELF, shipped as `libproot-loader.so` in `nativeLibraryDir`, which is `apk_data_file` and executable) maps guest segments itself — kernel never execve's an app-data file. Verified experiment on Android 16 (API 36), SELinux Enforcing, `untrusted_app` domain, targetSdk 34. oonid/pr targets 35. This is the exact strategy ADR-0003 already locks.

**jniLibs layout** (`sandbox/src/main/jniLibs/arm64-v8a/`):
| File | What it is |
|---|---|
| `libproot-loader.so` | PRoot's static loader (the PROOT_LOADER target) |
| `libproot.so` | the proot executable itself, renamed `lib*.so` so AGP packages it and it lands on disk in `nativeLibraryDir` |
| `libbusybox.so` | busybox for `tar`/bootstrap applets (also the extraction tool) |

All three must be **on disk** → `packaging { jniLibs { useLegacyPackaging = true } }` in the app/sandbox module (same switch as §4).

**Getting the binaries (build, don't copy):** source = `github.com/termux/proot` (PRoot + Termux Android patches; **GPL-3.0** — COPYING: "The copyright holder for PRoot and CARE is STMicroelectronics..."). Build with NDK clang; the loader must be **static** (it is mapped into guest address space). Exact make invocation is **unverified** — reference `termux-packages` proot `build.sh`; this is the first thing the spike must establish. Do NOT pull binaries from reference apps without license check (AGENT_RULES).

**Launch sequence (Kotlin):**
```kotlin
val libDir = applicationInfo.nativeLibraryDir          // e.g. /data/app/~~.../com.cogsack.app/lib/arm64
val pb = ProcessBuilder("$libDir/libproot.so", "-r", rootfsPath, "-0", "/bin/echo", "hello")
pb.environment()["PROOT_LOADER"] = "$libDir/libproot-loader.so"
pb.redirectErrorStream(true)
val out = pb.start().inputStream.readBytes().decodeToString()   // expect "hello\n"
```
- **Must run from the app UI process** (real `untrusted_app` domain). `adb run-as` uses a different, more permissive SELinux domain and proves nothing [CITED: proot-android research].
- `minSdk 26`: W^X is enforced by **targetSdk ≥29**, not minSdk — 26 is a device floor, not a mitigation (ADR-0003 already states this; spike confirms install/run on device).

**Alpine rootfs (download + verify):**
- URL: `https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz` (4,029,843 bytes) [VERIFIED: dl-cdn.alpinelinux.org directory listing + latest-releases.yaml]
- sha256: `4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de` [VERIFIED: latest-releases.yaml entry `file: alpine-minirootfs-3.24.4-aarch64.tar.gz / sha256: 4b14c18f...`]
- Verification approach: fetch `latest-releases.yaml` at runtime, parse the `sha256:` for the pinned filename, compare after download (Phase 4 hardens this; Phase 0 spike can hardcode the sha256 above and verify with `MessageDigest`).
- Extract: exec `libbusybox.so tar -xzf` from `nativeLibraryDir` (executable, allowed) into app-private files dir.

**"Documented with results" =** append a `## Phase 0 verification result` section to **ADR-0003** (do not alter existing text): date, device model, Android version/API, `getenforce`, `targetSdk 37`, exact command line, captured stdout (`hello`), pass/fail, and explicit note if emulator/limited devices. Full transcript/logcat in the phase dir.

**minSdk verification note:** run once with `minSdk = 26`; if the device test shows a blocker (none expected), record it in ADR-0003 and adjust per locked decision 2.

### 6. CI — "CI builds debug APK"

Repo has **no CI config and no git remote yet** [VERIFIED: env check]. Create `.github/workflows/ci.yml` (repo root is `/home/psychofsih/AndroidStudioProjects/CogSack`, so path = `CogSack/.github/workflows/ci.yml`):

```yaml
name: CI
on:
  push: { branches: [main] }
  pull_request: { branches: [main] }
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
        with: { submodules: true }        # llama.cpp submodule — required
      - uses: actions/setup-java@v4
        with: { distribution: temurin, java-version: "17", cache: gradle }
      - uses: android-actions/setup-android@v3
      - run: sdkmanager "ndk;28.2.13676358" "cmake;3.22.1" "platforms;android-37" "build-tools;36.0.0"
      - run: chmod +x gradlew && ./gradlew assembleDebug --stacktrace
      - uses: actions/upload-artifact@v4
        with: { name: app-debug-apk, path: app/build/outputs/apk/debug/*.apk }
```
- JDK 17 = AGP minimum [CITED]; `gradle-daemon-jvm.properties` pins daemon JDK 25 — Gradle provisions it via the foojay resolver already declared in `settings.gradle.kts:15` [VERIFIED: settings.gradle.kts:14-16].
- `submodules: true` is mandatory or `:inference` CMake fails on missing `llama.cpp/`.
- NDK/CMake step is mandatory because `assembleDebug` builds native code.
- **Acceptance:** green run on GitHub = success criterion 4. Requires `git init` + GitHub remote — **open question: repo URL/owner (user must confirm)**. Interim proxy: local `./gradlew assembleDebug` green + workflow file present.

### 7. Ordering & iteration strategy

1. **`git init` + first commit** (submodule + CI prerequisites).
2. **Plan 00-01 (scaffold):** package rename + minSdk 26 (before ANY native code — locked), settings includes, version catalog, convention/dup config, 7 module skeletons, Hilt+KSP wiring, theme + Navigation Compose shell (Chat/Agent/Models/Settings per UI_SPEC), `assembleDebug` green locally.
3. **Plan 00-02 (Spike A):** submodule → CMake → JNI → device test. First native build compiles all of ggml for arm64 — slow (many minutes): only one ABI is configured (arm64-only), configuration-cache is already on (`gradle.properties:17` `org.gradle.configuration-cache=true`), ninja parallel by default; iterate on `jni_bridge.cpp` alone (no ggml recompile after first build). Bump `org.gradle.jvmargs` from `-Xmx2048m` to `-Xmx4096m` if the daemon OOMs during native+Kotlin builds.
4. **Plan 00-03 (Spike B):** proot build → jniLibs → rootfs download/extract → `echo hello` from app UI → results into ADR-0003.
5. **CI last** (needs GitHub remote) or in parallel once the repo exists — CI must build the same native code, so do not land it before `:inference` compiles cleanly on a clean machine.

---

## Validation Architecture

(Test framework enabled — `.planning/config.json` has no `workflow.nyquist_validation` key → treat as enabled.)

### Test Framework
| Property | Value |
|----------|-------|
| Framework | JUnit 4.13.2 (unit) + androidx.test.ext:junit 1.3.0 / espresso 3.7.0 (instrumented) + Turbine 1.2.1 (Flow, Phase 1+) |
| Config file | none — default AGP test tasks (catalog deps only) |
| Quick run | `./gradlew test` (all unit tests, <30 s after first build) |
| Full suite | `./gradlew assembleDebug test` |
| On-device | `./gradlew connectedDebugAndroidTest` (requires attached arm64 device) |

### Phase Requirements → Test Map
| Req | Behavior | Test Type | Automated Command | File exists? |
|-----|----------|-----------|-------------------|-------------|
| R1 | All 7 modules compile; dependency direction holds | build | `./gradlew assembleDebug` | ❌ Wave 0 (scaffold creates modules) |
| R1 | Unit test sanity per module | unit | `./gradlew test` | ⚠️ only `app/src/test/.../ExampleUnitTest.kt` |
| SC2 | llama.cpp loads GGUF, prints tokens on device | instrumented | `./gradlew :inference:connectedDebugAndroidTest` (GGUF pre-pushed to `/sdcard/Android/data/com.cogsack.app.inference.test/files/`, test reads via its own `getExternalFilesDir(null)`) | ❌ Wave 0 |
| SC3 | PRoot runs `echo hello` from app process | instrumented/manual | `./gradlew :sandbox:connectedDebugAndroidTest` asserting stdout == `hello` (preferred: automate it; fallback manual run + logged transcript) | ❌ Wave 0 |
| SC4 | CI builds debug APK | CI | green `.github/workflows/ci.yml` run | ❌ Wave 0 |
| SC1 | App launches (nav shell) | manual + optional Compose smoke test | install debug APK, tap through 4 tabs | ❌ Wave 0 |

### Sampling Rate
- **Per task commit:** `./gradlew test` (and `assembleDebug` for build-script tasks).
- **Per wave merge:** `./gradlew assembleDebug test`.
- **Phase gate:** `connectedDebugAndroidTest` green on the real device for BOTH spikes + CI workflow green before `/gsd-verify-work`.

### Wave 0 Gaps
- [ ] `inference/src/androidTest/.../SpikeATest.kt` — loads pushed GGUF, asserts non-empty token stream
- [ ] `sandbox/src/androidTest/.../SpikeBTest.kt` (or app-level) — proot echo assertion
- [ ] 7 module skeletons + shared test fixtures (convention plugin `testing` setup)
- [ ] No framework install needed — JUnit deps already in catalog (versions bumped per §1)

---

## Environment Availability

| Dependency | Required By | Available | Version | Fallback |
|------------|------------|-----------|---------|----------|
| JDK | Gradle/AGP | ✓ | 17.0.21 (daemon JDK 25 auto-provisioned via foojay) | — |
| Android SDK | build | ✓ | platforms android-36 + android-37.0, build-tools 36.0.0 | — |
| NDK | Spike A/B | ✓ | 28.2.13676358 (AGP default) | — |
| CMake | Spike A | ✓ | 3.22.1 (in llama.cpp 3.14–3.28 range) | — |
| git | submodule, CI | ✓ | 2.43.0 | — |
| **git repo (.git)** | submodule, CI | **✗** | — | `git init` + first commit (task 1 of Phase 0) |
| adb | device tests | ✓ | 1.0.41 (SDK platform-tools) | — |
| **Connected arm64 device** | Spikes A/B (real device required) | **✗** | — | **Blocking for spike plans** — user must attach device; emulator NOT acceptable per AGENT_RULES (state clearly if used) |
| GitHub remote | CI acceptance | ✗ | — | local `./gradlew assembleDebug` + workflow file; confirm repo with user |
| `gh` CLI | CI setup convenience | ✗ | — | create workflow manually / via web |
| BRAVE_API_KEY (research seam) | research search | ✗ | — | used built-in WebSearch + Context7 + registry curl (all findings sourced) |

**Missing, blocking spikes:** connected device (scaffold + CI work can proceed without it).
**Missing, blocking acceptance:** GitHub remote for CI-green evidence.

---

## Risks

1. **AGP 9 × Kotlin wiring** — kapt hard-fails; kotlin-android hard-fails; KGP 2.4.21 is beyond the matrix's max AGP 9.3.1 (we run 9.5.3) → possible deprecation warnings. *Mitigation:* official alignment mechanism (compose plugin version), documented fallback to AGP-default KGP 2.2.10 (fully supported combo) by dropping the plugin versions.
2. **KSP 2.3.14 under AGP 9.0–9.5's runtime KSP constraint** (constraint removed only in 9.6) [CITED: migrate-to-built-in-kotlin]. Expected OK (docs describe only a floor upgrade to 2.2.10-2.0.2) but unproven. *Fallback:* KGP 2.2.10 default + KSP 2.2.10-2.0.2, or `com.android.legacy-kapt` + Hilt kapt.
3. **Hilt Gradle plugin vs AGP 9 new DSL** — verify on first `assembleDebug`; current Hilt 2.60.1 expected compatible (MEDIUM). Locked decision — no silent Koin switch.
4. **First native build is slow** (ggml for arm64, many files) — one ABI only, cache config on, iterate `jni_bridge.cpp` without touching ggml; consider `-j` via Gradle `org.gradle.workers.max`. Daemon may OOM at `-Xmx2048m` → raise to 4096.
5. **proot NDK build commands unverified** — loader static build is the riskiest unknown of Spike B; budget iteration; reference termux-packages build.sh. License: **GPL-3.0** → source availability obligation (link repo tag in README/license screen Phase 7). llama.cpp **MIT**, busybox **GPL-3.0** — license screen must list all three.
6. **No device attached right now** [VERIFIED: `adb devices` empty] — spike plans must gate on a connected arm64 device; AGENT_RULES requires stating what was device-tested.
7. **No git repo / no GitHub remote** — blocks submodule (must `git init` first) and CI acceptance (needs push). Confirm remote with user.
8. **Room2 vs Room3** — new "Room3" major exists; do not block Phase 0 (no Room yet); decide in Phase 2.
9. **Compose BOM drift** — 2026.11.01 exists but needs compileSdk 37.1 (not installed); pin 2026.09.00 and re-verify at Phase 2.
10. **16 KB page devices** — NDK r28 default alignment covers it; keep `useLegacyPackaging=true`; re-check when adding non-NDK prebuilts.
11. **Play policy** (downloading executables) — unchanged: GitHub/F-Droid first (ARCHITECTURE Risk 5, ADR-0003).
12. **Future Android tightening `mmap(PROT_EXEC)` of app data** could kill the PRoot loader route at any target — re-verify per Android release (ADR-0003 consequence).

---

## Source Notes (URLs)

### Primary (HIGH — registry/official, fetched this session)
- https://dl.google.com/dl/android/maven2/com/android/tools/build/gradle/maven-metadata.xml — AGP versions (9.5.3 newest)
- https://dl.google.com/dl/android/maven2/androidx/{compose/compose-bom,navigation/navigation-compose,room/room-runtime,datastore/datastore-preferences,hilt/hilt-navigation-compose,core/core-ktx,activity/activity-compose}/maven-metadata.xml — AndroidX versions
- https://repo1.maven.org/maven2/.../{com/google/dagger/hilt-android, org/jetbrains/kotlin/kotlin-gradle-plugin, com/google/devtools/ksp/symbol-processing-api, com/squareup/okhttp3/okhttp, org/jsoup/jsoup, app/cash/turbine/turbine, org/jetbrains/kotlinx/kotlinx-serialization-json, kotlinx-coroutines-core, junit/junit}/maven-metadata.xml — library versions
- https://developer.android.com/build/releases/agp-9-5-0-release-notes — Gradle 9.6.0 min, JDK 17, NDK 28.2.13676358, max API 37
- https://developer.android.com/build/migrate-to-built-in-kotlin — built-in Kotlin rules, kapt→KSP, KGP/KSP version alignment
- https://developer.android.com/build/releases/agp-9-0-0-release-notes — new DSL, uniquePackageNames, built-in Kotlin defaults
- https://raw.githubusercontent.com/ggml-org/llama.cpp/master/LICENSE — MIT
- https://raw.githubusercontent.com/ggml-org/llama.cpp/master/CMakeLists.txt — `cmake_minimum_required(VERSION 3.14...3.28)`
- https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/latest-releases.yaml — minirootfs 3.24.4 sha256

### Secondary (MEDIUM)
- https://kotlinlang.org/docs/gradle-configure-project.html — KGP/Gradle/AGP compatibility matrix (06 Oct 2026)
- https://dagger.dev/hilt/gradle-setup.html — Hilt 2.60.1 plugin + KSP/kapt setup (via Context7 `/websites/dagger_dev_hilt`)
- https://github.com/ggml-org/llama.cpp docs/android.md + docs/build.md — NDK CMake flags (via Context7 `/ggml-org/llama.cpp`)
- https://developer.android.com/build/configure-app-module — namespace vs applicationId, package attribute deprecation (via Context7 `/websites/developer_android_build`)
- https://developer.android.com/blog/posts/jetpack-compose-november-2026-release — BOM 2026.11.01 needs compileSdk 37.1 + Kotlin 2.2
- https://raw.githubusercontent.com/Bibarud/TermFold/master/docs/ANDROID-COMPATIBILITY.md — PRoot loader mechanics, nativeLibraryDir exec experiment (targetSdk 34, Android 16)
- https://github.com/termux/proot — proot source (GPL-3.0/STMicroelectronics COPYING)

### Tertiary (LOW — for validation)
- https://censuus.com/blog/for-developers/compose-bom-latest-version-compose-1-12 — Compose BOM mapping 2026.09.00 → 1.12.1/M3 1.4.0 (cross-checked against Google's stable-channel listing)
- Generic GitHub-Actions Android CI examples (dev.to, marketplace) — workflow shape only; action versions to be confirmed at write time
- Existing internal research: `.planning/research/llama-cpp-android.md`, `.planning/research/proot-android.md` (reused, not redone)

---

## Assumptions Log

| # | Claim | Section | Risk if Wrong |
|---|-------|---------|---------------|
| A1 | KSP 2.3.14 resolves cleanly under AGP 9.5.3's pre-9.6 KSP runtime constraint | §1, §2 | First build fails; fallback KSP 2.2.10-2.0.2 + KGP 2.2.10 or legacy-kapt (documented) |
| A2 | KGP 2.4.21 works with AGP 9.5.3 despite matrix max AGP 9.3.1 (docs allow newer with warnings) | §1 | Deprecation warnings only; fallback = AGP default KGP 2.2.10 |
| A3 | termux/proot builds statically for arm64 with NDK r28 (loader + proot) | §5 | Spike B slips; alternatives: termux-packages build recipe, upstream proot-me fork |
| A4 | A GitHub remote will be created for CI acceptance | §6, Env | SC4 unverifiable; interim = local assembleDebug + workflow file present |
| A5 | Compose BOM 2026.09.00 + Kotlin 2.4.21 + compileSdk 37 are mutually compatible | §1 | Swap to BOM 2026.04.01 (older, compileSdk 36-safe) or install SDK 37.1 for 2026.11.01 |
| A6 | Room 2.8.5 (not Room3 3.0.3) is the right line for Phase 2 | §1 | Re-decide in Phase 2 — no Phase 0 impact |

**Open questions for the planner/user:**
1. GitHub remote for CI (A4) — required to satisfy "CI builds debug APK" literally.
2. Connected arm64 test device — must be attached before plans 00-02/00-03 execute (blocking).
3. Convention-plugin vs duplicated-config (§3) — recommendation is convention plugins; confirm or let executor use the fallback if `build-logic` fights AGP 9.
