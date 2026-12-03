# ADR-0003: Sandbox binary strategy — PRoot loader in jniLibs (W^X workaround)

## Status
Accepted (Phase 0)

## Context
Android 10+ (targetSdk 29+) blocks `execve()` on files labelled app_data_file (app's own storage under /data/data/<pkg>/...). PRoot needs to run guest binaries inside the rootfs, which live in app-private storage. Research (`.planning/research/proot-android.md`) shows the workaround: files in `nativeLibraryDir` (`apk_data_file` label) remain executable; PRoot can intercept guest execve via ptrace and have its own loader map guest binary segments, so the kernel never sees execve of an app-data file.

## Decision
Ship PRoot's loader as **`libproot-loader.so`** in `jniLibs/arm64-v8a/` (plus busybox as `lib*.so`). Before launching proot, set `PROOT_LOADER=<nativeLibraryDir>/libproot-loader.so`. Install `minSdk 26` (raised from the earlier 24) — verify against the real-device Spike B; the W^X behavior is enforced from Android 10 (API 29) regardless of minSdk, so 26 is a floor for the target devices, not a mitigation. Also handle seccomp blocks on `fchmodat`/`chmod`/`chdir` with SIGSYS handlers returning no-op/0 (proot does this itself; confirm during the spike).

## Consequences
- Native binaries shipped as `.so` in jniLibs are extracted at install time — no runtime download of executables needed for the loader itself (rootfs still downloaded on first use; Play policy risk 5 remains, target GitHub/F-Droid).
- Future Android versions may tighten mmap(PROT_EXEC) enforcement on app data further; re-verify per Android release.
- Real-device verification required (AGENT_RULES); state clearly when the spike result is from an emulator or limited device set.
- Reversing this means re-architecting how the sandbox executes anything — record a new ADR if the strategy changes.

## Phase 0 verification result (2026-12-03)

**PASSED — real device, not an emulator.** `SpikeBTest` ran in the app process
(`com.cogsack.app.sandbox.test`, SELinux `untrusted_app`) and executed `/bin/echo hello`
inside a SHA-256-verified Alpine 3.24.4 rootfs. Full transcript:
`.planning/phases/00-scaffold-and-risk-spikes/00-03-SPIKE-B-RESULTS.md`.

| Field | Result |
|---|---|
| Date | 2026-12-03 |
| Device | Infinix X6728B (`Infinix-X6728B`), serial `14733405B5002246` |
| Android / API | 15 / API 35, `arm64-v8a` |
| SELinux | `Enforcing` (`adb shell getenforce`) |
| targetSdk / minSdk | 37 / 26 (installed and ran on device) |
| App packaging | `useLegacyPackaging = true`, `extractNativeLibs=true` |
| Rootfs | `alpine-minirootfs-3.24.4-aarch64.tar.gz`, 4,029,843 bytes, SHA-256 `4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de` (verified on host and on device) |
| Command line | `<nativeLibraryDir>/libproot.so -r <filesDir>/rootfs -0 /bin/echo hello` |
| `PROOT_LOADER` | `<nativeLibraryDir>/libproot-loader.so` (absolute path, statically linked loader) |
| `LD_LIBRARY_PATH` | `<filesDir>/sandbox/lib` (staged `libtalloc.so.2`, `libandroid-shmem.so`) |
| Captured stdout | `hello` |
| Exit code | 0 |
| Device tests | `OK (2 tests)` — `testToyboxEcho`, `testProotEchoHelloInAlpineRootfs` |
| JVM tests | 9 passed (timeout/kill, output cap, exit/stdout, env, SHA-256, tar extractor) |
| Verdict | **PASS** |

The W^X assumption in the Decision above holds: the proot executable and its loader were
executed from `nativeLibraryDir` (`apk_data_file`) on an SELinux-Enforcing Android 15
device; the kernel never had to execve a guest binary from app data — the loader maps the
guest ELF segments. `PROOT_LOADER` was required and used for every guest exec.

### Locked Decision 2 — minSdk 26 verification

`minSdk = 26` with `targetSdk = 37` built, installed and ran both instrumented tests on the
device above. No blocker found; the floor is retained. W^X is driven by targetSdk ≥ 29, not
by minSdk, exactly as the Decision states.

### Binary provenance and license obligations

Phase 0 shipped **unmodified prebuilt Termux arm64 packages** rather than building from
source via `scripts/build-proot.sh` (a documented deviation; the script remains as the
source-build recipe for hardening):

| Binary | Package | Version | Upstream license |
|---|---|---|---|
| `libproot.so`, `libproot-loader.so` | termux `proot` | 5.1.107.104 | GPL-2.0-or-later (PRoot/CARE) |
| `libtalloc.so*` | termux `libtalloc` | 2.5.0 | LGPL-3.0-or-later (talloc library headers) |
| `libandroid-shmem.so` | termux `libandroid-shmem` | 0.7 | permissive |
| `libbusybox.so*` | termux `busybox` | 1.38.0-1 | GPL-2.0-only |
| `libandroid-selinux.so` | termux `libandroid-selinux` | 14.0.0.11-2 | permissive |
| `libpcre2-8.so` | termux `pcre2` | 10.49 | pcre2 project license |

Correction to the plan's coarse "GPL-3.0" label: upstream PRoot is GPL-2.0-or-later,
BusyBox is GPL-2.0-only, and talloc's library headers are LGPL-3.0-or-later. The Phase 7
license screen must ship the actual license texts and an offer of corresponding source;
none of these binaries were copied from a reference app.

### Device-specific limitations recorded

- Termux's prebuilt busybox exits with `SIGILL` (132) on this device, so it is packaged but
  not on the verified path. System toybox `tar` refuses the Alpine rootfs's absolute
  symlinks in app-private storage; extraction is done by a unit-tested Kotlin
  `RootfsExtractor` instead.
- AGP only packages `lib*.so`, so `libtalloc.so.2` is staged at runtime under its SONAME
  and resolved through `LD_LIBRARY_PATH`.
- Proot emits harmless warnings about its baked-in Termux `/data/data/com.termux/.../tmp`
  path; `TMPDIR` is redirected to the app cache.
- PRoot ptrace remains an isolation mechanism, not a security boundary (T-03-02 accepted);
  process-tree kill is best effort in this spike and is hardened in Phase 4 (R5).
- One device was tested. State clearly if a future device or emulator run is the only
  evidence for a different device class.

