# Spike B — PRoot executing on current Android

## Question
Can PRoot run `echo hello` in an Alpine rootfs on a real arm64 Android device under targetSdk 37, given W^X exec restrictions on app data directories?

## Findings (sources: Android 10 behavior changes, oonid/pr docs, TermFold ANDROID-COMPATIBILITY.md, Bibarud/TermFold docs, app_neverallows.te)
- Android 10+ (targetSdk 29+) blocks `execve()` on files labelled app_data_file (app's own storage under /data/data/<pkg>/...). SELinux enforces W^X on untrusted_app domain.
- Exception: nativeLibraryDir (/data/app/~~/pkg/lib/arm64/, labelled apk_data_file) is executable; populated from jniLibs/lib*.so at install time.
- Solution: ship PRoot loader as `libproot-loader.so` in jniLibs/arm64-v8a/, set `PROOT_LOADER=<nativeLibDir>/libproot-loader.so` before launching proot. PRoot intercepts guest execve via ptrace; loader maps guest binary segments itself — kernel never sees execve of app-data file.
- seccomp (zygote BPF) blocks fchmodat/chmod/chdir — need SIGSYS handlers returning 0/noop.
- Verified: targetSdk 35 works on Android 16 via PROOT_LOADER; targetSdk 34 works on Android 16 (TermFold). Alpine apk update/install all OK.
- run-as tests are misleading (different SELinux domain); must verify from app UI process (untrusted_app).
- Google Play policy concern: downloading executables — target GitHub/F-Droid distribution first (ARCHITECTURE.md Risk 5).

## Plan for Phase 0 Spike B
1. Research current Android exec restrictions (done above); confirm targetSdk 37 behavior
2. Add PRoot source/binary to `:sandbox`; ship loader + busybox as lib*.so in jniLibs/arm64-v8a/
3. Write `ProotRunner.exec` with PROOT_LOADER, timeout, kill process tree, output cap
4. First-run installer: download Alpine minirootfs, verify checksum, extract into app-private storage
5. On real device: run `echo hello`, `python3 -c "print(1)"`, `node -v`, `git --version` in sandbox; verify cancel kills process tree
6. Record result in docs-adr/ (ADR for sandbox binary strategy)

## Risks
- Future Android may enforce mmap(PROT_EXEC) of app data more strictly; PRoot approach could break at any target.
- Only tested on limited devices/versions so far; real-device verification required, state when untested.
- Play Store may reject; target GitHub/F-Droid distribution.
