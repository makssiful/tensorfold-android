#!/usr/bin/env bash
set -euo pipefail

# End-to-end Android build script:
#   1. Cross-compiles libtfqwen4.a + libtfqwen4_jni.so (aarch64-linux-android, API 28+)
#   2. Copies libtfqwen4_jni.so into app/src/main/jniLibs/arm64-v8a/
#   3. Runs Gradle JVM unit tests and builds app-debug.apk

APP_ROOT="$(cd "$(dirname "$0")/.." && pwd)"
TF_REPO="${TF_REPO:-$(cd "$APP_ROOT/../TensorFold" && pwd)}"
ZIG="${ZIG:-$(command -v zig || echo /home/antigravity/.local/zig)}"
ANDROID_NDK="${ANDROID_NDK:-/opt/android-sdk/ndk/28.2.13676358}"
JNI_OUT="$APP_ROOT/app/src/main/jniLibs/arm64-v8a"

echo "==> Building TensorFold Qwen4 native Android library..."
ZIG="$ZIG" ANDROID_NDK="$ANDROID_NDK" "$TF_REPO/tools/android/build_android_lib.sh" "$JNI_OUT"

echo "==> Running Android unit tests and assembling APK..."
(cd "$APP_ROOT" && gradle testDebugUnitTest assembleDebug)

APK="$APP_ROOT/app/build/outputs/apk/debug/app-debug.apk"
ls -lh "$APK"
echo "==> Done: $APK"
