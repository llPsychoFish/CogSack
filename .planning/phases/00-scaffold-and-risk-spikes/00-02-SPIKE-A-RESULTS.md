# Spike A Results — llama.cpp arm64 native build

**Date:** 2026-12-02
**Phase:** 0 (scaffold-and-risk-spikes)
**Plan:** 00-02

## Build verification

- `./gradlew :inference:assembleDebug` — **PASSED**
- APK contains `libcogsack.so` for `arm64-v8a` only
- `useLegacyPackaging = true` confirmed in `inference/build.gradle.kts`
- CMake 3.22.1 pinned via `externalNativeBuild.cmake.version`
- GGML cross-compile flags set: `GGML_NATIVE=OFF`, `GGML_OPENMP=OFF`, `GGML_LLAMAFILE=OFF`, `LLAMA_OPENSSL=OFF`
- llama.cpp submodule commit: `2614270b2b1df64390820958f1becaa346f293be`

## Device verification

**BLOCKED — No arm64 device attached**

Per AGENT_RULES, real-device testing is required for inference work. The following verification steps cannot be completed without a connected device:

1. Install test APK: `./gradlew :inference:installDebugAndroidTest`
2. Push GGUF model to test package's external files dir:
   ```
   adb push model.gguf /sdcard/Android/data/com.cogsack.app.inference.test/files/model.gguf
   ```
3. Run instrumented test: `./gradlew :inference:connectedDebugAndroidTest`
4. Verify `SpikeATest` passes:
   - `testNativeVersion()` — `nativeVersion()` returns non-empty string
   - `testLoadModelAndGenerate()` — model loads, tokens generated, cancel/unload work

## Expected device test transcript

When a device is attached, the following should be recorded:

- Device model:
- Android version / API level:
- GGUF model used (name, size, quantization):
- Logcat output showing tokens printed via `__android_log_print`
- Test results (pass/fail for each assertion)
- Success Criterion 2 status: PASSED / FAILED

## Notes

- The native build is complete and the JNI bridge compiles without errors
- All five JNI operations (loadModel, generate, cancel, unload, stats) are exported
- The SpikeATest is ready to run on device once attached
- ADR-0004 documents the native build strategy with PENDING DEVICE verification section