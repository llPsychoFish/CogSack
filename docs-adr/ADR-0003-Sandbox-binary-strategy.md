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
