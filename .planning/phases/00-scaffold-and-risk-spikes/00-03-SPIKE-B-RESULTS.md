# Spike B Results — PRoot on a real device

**Date:** 2026-12-03
**Phase:** 0 (scaffold-and-risk-spikes)
**Plan:** 00-03
**Result:** **PASSED on a real arm64 device** (Phase 0 Success Criterion 3 retired)

## Device facts (captured live from the attached device)

| Field | Value |
|---|---|
| Device | Infinix X6728B (`Infinix-X6728B`) |
| Serial | `14733405B5002246` |
| Android | 15 (`ro.build.version.release=15`) |
| API level | 35 (`ro.build.version.sdk=35`) |
| ABI | `arm64-v8a` |
| Security patch | 2026-09-05 |
| SELinux | `Enforcing` (`adb shell getenforce`) |
| Test APK `targetSdk` | 37 (merged `debugAndroidTest` manifest) |
| Test APK `minSdk` | 26 (merged manifest; install/run succeeded) |
| `extractNativeLibs` | `true` — `useLegacyPackaging = true` in `sandbox/build.gradle.kts` |
| Test package | `com.cogsack.app.sandbox.test` |

Evidence is from the app's own instrumented test process running as `untrusted_app` on the
device. No emulator and no `adb run-as` was used for the verification.

## Alpine rootfs verification

- Source: `https://dl-cdn.alpinelinux.org/alpine/latest-stable/releases/aarch64/alpine-minirootfs-3.24.4-aarch64.tar.gz`
- Size: 4,029,843 bytes (matches RESEARCH §5)
- SHA-256 (host, `sha256sum`): `4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de`
- SHA-256 (on device, `sha256sum` after `adb push`): `4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de`
- Contents: `/bin/busybox` (919,304 bytes), `/bin/echo -> /bin/busybox`, Alpine 3.24.4
- Pinned digest and filename are in `RootfsVerifier.kt`; the test fails closed on mismatch.

## Binary provenance (all Termux `aarch64` packages, unmodified)

| Shipped as | Package / version | Upstream license | Notes |
|---|---|---|---|
| `libproot.so` | `proot` 5.1.107.104 | GPL-2.0-or-later | Termux-patched PRoot; interpreter `/system/bin/linker64` |
| `libproot-loader.so` | same `proot` package | GPL-2.0-or-later | Statically linked loader, `PROOT_LOADER` target |
| `libtalloc.so`, `libtalloc.so.2`, `libtalloc.so.2.5.0` | `libtalloc` 2.5.0 | LGPL-3.0-or-later (talloc library headers) | `libproot.so` NEEDED is `libtalloc.so.2` |
| `libandroid-shmem.so` | `libandroid-shmem` 0.7 | permissive (Termux) | NEEDED by `libproot.so` |
| `libbusybox.so`, `libbusybox.so.1.38.0` | `busybox` 1.38.0-1 | GPL-2.0-only | Packaged; **not runnable on this device** (see deviations) |
| `libandroid-selinux.so` | `libandroid-selinux` 14.0.0.11-2 | permissive (SELinux project) | NEEDED by Termux busybox |
| `libpcre2-8.so` | `pcre2` 10.49 | MIT/PSF-style (pcre2 project) | NEEDED by `libandroid-selinux.so` |

No binary was copied from a reference app. `scripts/build-proot.sh` is retained as the
source-build recipe for a future hardening pass; the Phase 0 spike ships the prebuilt
Termux packages (deviation recorded below). GPL/LGPL source-availability obligations are
carried into the Phase 7 license screen.

## Commands executed

```sh
export PATH=/home/psychofsih/Android/Sdk/platform-tools:$PATH
adb devices -l                       # 14733405B5002246 device
adb shell getprop ro.product.model   # Infinix X6728B
adb shell getprop ro.build.version.release  # 15
adb shell getprop ro.build.version.sdk      # 35
adb shell getprop ro.product.cpu.abi        # arm64-v8a
adb shell getenforce                 # Enforcing

./gradlew :sandbox:installDebugAndroidTest
adb shell mkdir -p /sdcard/Android/data/com.cogsack.app.sandbox.test/files
adb push alpine-minirootfs-3.24.4-aarch64.tar.gz \
  /sdcard/Android/data/com.cogsack.app.sandbox.test/files/alpine-minirootfs-3.24.4-aarch64.tar.gz
./gradlew :sandbox:connectedDebugAndroidTest
```

The guest command line captured in logcat (app process, `untrusted_app`):

```
/data/app/~~XCeZnX6bAOVCBlj1M9ErgA==/com.cogsack.app.sandbox.test-QbU77wzjVe0jUpfITh3vJQ==/lib/arm64/libproot.so \
  -r /data/user/0/com.cogsack.app.sandbox.test/files/rootfs -0 /bin/echo hello
PROOT_LOADER=/data/app/~~XCeZnX6bAOVCBlj1M9ErgA==/com.cogsack.app.sandbox.test-QbU77wzjVe0jUpfITh3vJQ==/lib/arm64/libproot-loader.so
LD_LIBRARY_PATH=/data/user/0/com.cogsack.app.sandbox.test/files/sandbox/lib
TMPDIR=/data/user/0/com.cogsack.app.sandbox.test/cache
```

`libtalloc.so.2` is staged in `files/sandbox/lib` under its SONAME because AGP only packages
`lib*.so`, so the literal `libtalloc.so.2` name cannot come from `jniLibs`.

## Test results

```text
com.cogsack.app.sandbox.SpikeBTest:
testToyboxEcho ..................................................... PASS
testProotEchoHelloInAlpineRootfs .................................... PASS

OK (2 tests)
Time: 1.129
```

Instrumented transcript (logcat, tag `SpikeBTest`):

```text
12-03 10:35:37.120 SpikeBTest: device=Infinix X6728B api=35 abi=arm64-v8a
12-03 10:35:37.121 SpikeBTest: command=[.../lib/arm64/libproot.so, -r,
   /data/user/0/com.cogsack.app.sandbox.test/files/rootfs, -0, /bin/echo, hello]
   PROOT_LOADER=.../lib/arm64/libproot-loader.so extractor=RootfsExtractor
12-03 10:35:37.121 SpikeBTest: rootfs_sha256=4b14c18f7e90a063b61462ea1462a5732c154bf6adad594974fe6487cd98a8de
   exit=0 stdout=hello
12-03 10:35:37.121 SpikeBTest: stderr=proot warning: can't canonicalize
   /data/data/com.termux/files/usr/tmp/: No such file or directory
12-03 10:35:37.121 SpikeBTest: proot warning: Unable to create temp directory
   for f2fs bug probe: No such file or directory
```

Local JVM tests (host, no device):

```text
ProotRunnerTest        5 tests, 0 failures   (timeout kill, output cap, stdout/exit capture, env)
RootfsVerifierTest     3 tests, 0 failures   (pinned digest, tamper rejection, constant)
RootfsExtractorTest    1 test,  0 failures   (file, dir and symlink extraction)
```

`./gradlew :sandbox:testDebugUnitTest assembleDebug :sandbox:connectedDebugAndroidTest`
— **BUILD SUCCESSFUL**.

## Deviations from the plan (all recorded, none hidden)

1. **Prebuilt Termux binaries instead of `scripts/build-proot.sh` source build.** The spike
   ships unmodified Termux arm64 packages; the source-build script remains for a future
   hardening pass. Provenance and licenses are listed above.
2. **Termux busybox is unusable on this device.** `libbusybox.so.1.38.0` exits 132
   (`SIGILL`, "Illegal instruction") when executed directly, both from a shell and from
   the app process. It is packaged for later devices/targets but is not part of the
   verified path.
3. **System toybox `tar` cannot extract the Alpine rootfs** into app-private internal
   storage: it rejects the rootfs's absolute symlinks (`... /system/bin/busybox not under
   <rootfs>`), while FUSE-backed external storage cannot create symlinks at all. A small
   Kotlin `RootfsExtractor` (gzip + ustar: files, dirs, symlinks, executable bits) does the
   extraction instead — app code stays Kotlin-only and has a JVM unit test.
4. **`libtalloc.so.2` staged at runtime** under its SONAME with `LD_LIBRARY_PATH`, since
   AGP will not package a `lib*.so.2` file from `jniLibs`.
5. **Proot warnings about `/data/data/com.termux/files/usr/tmp/`** are harmless: the
   prebuilt proot has a Termux prefix baked in. `TMPDIR` is pointed at the app's cache;
   the warning does not affect guest command output. A source build could remove it.
6. **Process-tree kill is best effort** in this spike (`destroyForcibly` plus a
   `kill -9 -<pid>` attempt); a robust implementation is Phase 4 (R5) scope.
7. **PRoot ptrace is not a security boundary** (T-03-02 accepted). Only `echo hello` was
   executed; workspace isolation and permission hardening are Phase 4/7 work.

## Limitations

- Device set is one device (Infinix X6728B); other arm64 devices were not tested.
- Spike A device verification (GGUF load/tokens) remains separately tracked; this result
  covers Spike B only.
- No network access beyond the Alpine rootfs download was used on device.
- Reinstalling or uninstalling the test APK clears its `Android/data` directory; re-push
  the tarball before a repeat run (the fail-fast test reports a missing tarball clearly).
