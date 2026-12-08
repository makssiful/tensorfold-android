# TensorFold for Android (Qwen4-35B-A3B Preview)

Offline voice and text chat for Android running **Qwen4-35B-A3B (NVFP4)** on device with flash-streamed MoE experts, ported from [ThinkOffApp/tensorfold-iphone](https://github.com/ThinkOffApp/tensorfold-iphone) and [ThinkOffApp/TensorFold](https://github.com/ThinkOffApp/TensorFold/tree/phone-preview) (following [ashhart/TensorFold#6714](https://github.com/ashhart/TensorFold/issues/6714)).

## Architecture

| Component | Path | Role |
| --- | --- | --- |
| **Linux/Android FSR I/O** | `../TensorFold/zig/src/core/fsr/io_linux.zig`, `file.zig` | Bounded `pread` worker pool + `posix_fadvise(RANDOM + DONTNEED)` page-cache eviction (seccomp-safe; no `io_uring`) |
| **Android Qwen4 Engine** | `../TensorFold/zig/src/families/qwen4/cpu_storage.zig`, `cpu_gpu.zig`, `android_vulkan.zig` | Multi-threaded CPU Qwen4 backend (BF16/Q8/Q4/FP8/NVFP4 + flash-streamed `expert_cache` + layer-major prefill) and runtime `libvulkan.so` + `/proc/meminfo` device probe |
| **C ABI & JNI Bridge** | `../TensorFold/zig/qwen4_android_lib.zig`, `tools/android/tfqwen4.h`, `tfqwen4_jni.c` | Cross-compiled `arm64-v8a/libtfqwen4_jni.so` (16 KB page-size aligned) |
| **Android App (Kotlin + Compose)** | `app/src/main/java/com/thinkoff/tensorfold/` | Chat UI, live telemetry bar, cache tier & CPU thread picker, Greedy Reference Check, offline `SpeechRecognizer` + `TextToSpeech` hands-free voice loop, pinned Hugging Face resumable HTTP Range downloader (`qwen4.manifest.json`) |

## Quick Install (Prebuilt APK)

Download the prebuilt `arm64-v8a` APK directly from the `prebuilt` branch (includes `lib/arm64-v8a/libtfqwen4_jni.so`, pinned `qwen4.manifest.json`, and licence notices):

- **APK:** [`tensorfold-android-v0.1.0-preview-arm64-v8a-debug.apk`](https://github.com/makssiful/tensorfold-android/raw/prebuilt/tensorfold-android-v0.1.0-preview-arm64-v8a-debug.apk)
- **Checksums:** [`SHA256SUMS.txt`](https://github.com/makssiful/tensorfold-android/raw/prebuilt/SHA256SUMS.txt)
- **Release notes:** [v0.1.0-preview](https://github.com/makssiful/tensorfold-android/releases/tag/v0.1.0-preview)

## Build from Source

### Prerequisites
- **Zig 0.17.0**
- **Android SDK (API 35)** + **Android NDK r28c** (`ndk;28.2.13676358`)
- **Gradle 8.8+** and **JDK 17/21**

### Step 1: Apply the Android Engine Patch to `ThinkOffApp/TensorFold`

```bash
git clone --depth=1 --branch phone-preview https://github.com/ThinkOffApp/TensorFold.git ../TensorFold
git -C ../TensorFold am "$(pwd)/engine-patch/0001-android-add-io_linux-FSR-reader-Qwen4-CPU-backend-Vu.patch"
```

### Step 2: Cross-Compile Native `.so`, Run Unit Tests, and Build APK

```bash
ZIG=/path/to/zig ANDROID_NDK=/opt/android-sdk/ndk/28.2.13676358 ./scripts/build_android.sh
```

Output APK: `app/build/outputs/apk/debug/app-debug.apk`

### Installing a Model via USB (ADB)

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
adb shell mkdir -p /sdcard/Android/data/com.thinkoff.tensorfold/files/models
adb push Qwen4-35B-A3B-NVFP4 /sdcard/Android/data/com.thinkoff.tensorfold/files/models/
```

Or download directly inside the app via **Model Manager** (Wi-Fi resumable HTTP Range download with per-file SHA-256 verification against the pinned `qwen4.manifest.json`).

## Current Scope & Next Steps

- **Verified on Linux x86_64 host & cross-compiled to `arm64-v8a`**:
  - FSR `io_linux` + `posix_fadvise` unit tests (`zig build test-fsr-host`)
  - Qwen4 CPU backend binary64 oracle parity, C ABI `tf_qwen4_greedy`, and routed NVFP4 MoE flash-streaming parity (`zig build test-qwen4-android-host`)
  - `aarch64-linux-android` cross-compile + NDK link (`libtfqwen4.a` -> `arm64-v8a/libtfqwen4_jni.so`)
  - Android Kotlin/Compose JVM unit tests (`ModelDownloader` HTTP Range resume + SHA-256, `SentenceChunker`, `ModelDiscovery`, `EngineMemory`) and APK assembly
- **On-device work still needed on physical Android hardware (8–16 GB RAM, Snapdragon/Adreno)**:
  - Live on-device throughput, RSS, and thermal benchmarking with the full 46.9 GB `RadixArk/Qwen4-35B-A3B-NVFP4` checkpoint
  - Porting Qwen4 NVFP4/Q8 kernels to Vulkan compute shaders (Adreno) using the runtime `android_vulkan.zig` capability probe

## Licences

- **Android App**: AGPL-3.0-only (matching `ThinkOffApp/tensorfold-iphone`)
- **TensorFold Engine**: Apache License 2.0 (see `app/src/main/assets/acknowledgements/`)
