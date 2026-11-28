#!/usr/bin/env bash
#
# Builds build-time dependencies from source:
#   1. Pine (github.com/canyie/pine) core for arm64-v8a:
#      - app/src/main/jniLibs/arm64-v8a/libpine.so
#      - app/libs/core-0.3.0.aar
#
# Temporary repository clones and build outputs are cleaned up after the build.
#
# Usage:
#   ./scripts/build-deps.sh          # build all dependencies (pine)
#   ./scripts/build-deps.sh pine     # build only pine
#
# Dependencies:
#   Android NDK (ANDROID_NDK_HOME or the latest in ANDROID_HOME/ndk)
#   android.jar (ANDROID_JAR or latest in ANDROID_HOME/platforms)
#   cmake (in PATH, or /opt/homebrew/bin/cmake)
#   javac + jar from a JDK (JDK 17+)
#   git

set -euo pipefail

TARGET="${1:-all}"

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_JNI="$ROOT/app/src/main/jniLibs/arm64-v8a"
OUT_LIB="$ROOT/app/libs"
mkdir -p "$OUT_JNI" "$OUT_LIB"

# --- ensure a working git is in PATH ---
if ! git --version >/dev/null 2>&1; then
  export PATH="/opt/homebrew/bin:/usr/bin:$PATH"
fi

# --- locate NDK ---
ANDROID_NDK_ROOT="${ANDROID_NDK_HOME:-${ANDROID_NDK_ROOT:-${NDK_HOME:-}}}"
if [[ -z "$ANDROID_NDK_ROOT" ]]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
  [[ -d "$SDK_ROOT/ndk" ]] && ANDROID_NDK_ROOT="$(ls -d "$SDK_ROOT/ndk/"* 2>/dev/null | sort -V | tail -n1)"
fi
[[ -z "$ANDROID_NDK_ROOT" || ! -d "$ANDROID_NDK_ROOT" ]] && { echo "Error: NDK not found" >&2; exit 1; }

# --- locate android.jar ---
ANDROID_JAR="${ANDROID_JAR:-}"
if [[ -z "$ANDROID_JAR" ]]; then
  SDK_ROOT="${ANDROID_HOME:-${ANDROID_SDK_ROOT:-$HOME/Library/Android/sdk}}"
  ANDROID_JAR="$(find "$SDK_ROOT/platforms" -name "android.jar" 2>/dev/null | sort -V | tail -n1)"
fi
[[ -z "$ANDROID_JAR" || ! -f "$ANDROID_JAR" ]] && { echo "Error: android.jar not found" >&2; exit 1; }

CMAKE_BIN="$(command -v cmake 2>/dev/null || echo /opt/homebrew/bin/cmake)"

# --- locate compatible Java for Gradle/javac if needed ---
detect_java() {
  local java_cmd="${JAVA_HOME:+$JAVA_HOME/bin/java}"
  java_cmd="${java_cmd:-$(command -v java 2>/dev/null || true)}"
  local major=0
  if [[ -n "$java_cmd" && -x "$java_cmd" ]]; then
    local ver_str
    ver_str="$("$java_cmd" -version 2>&1 | awk -F '"' '/version/ {print $2}' | cut -d'.' -f1)"
    major="${ver_str:-0}"
  fi
  if [[ "$major" -ge 26 || "$major" -eq 0 ]]; then
    for jbr_cand in \
      "$HOME/Library/Public/Android Studio Preview.app/Contents/jbr/Contents/Home" \
      "/Applications/Android Studio.app/Contents/jbr/Contents/Home" \
      "/Applications/Android Studio Preview.app/Contents/jbr/Contents/Home" \
      "/Applications/Kodin.app/Contents/Resources/tools/jdk"; do
      if [[ -x "$jbr_cand/bin/java" ]]; then
        export JAVA_HOME="$jbr_cand"
        export PATH="$JAVA_HOME/bin:$PATH"
        return
      fi
    done
  fi
  if [[ -n "${JAVA_HOME:-}" ]]; then
    export PATH="$JAVA_HOME/bin:$PATH"
  fi
}
detect_java

# ==============================================================================
# 1. Build Pine
# ==============================================================================
build_pine() {
  echo "==> Building Pine..."
  local PINE_BUILD_DIR="${TMPDIR:-/tmp}/pine-build-$$"
  local PINE_SRC_DIR="${TMPDIR:-/tmp}/pine-source-$$"
  local PINE_CLS="${TMPDIR:-/tmp}/pine-classes-$$"
  local PINE_ST="${TMPDIR:-/tmp}/pine-aar-$$"

  cleanup_pine() {
    rm -rf "$PINE_BUILD_DIR" "$PINE_SRC_DIR" "$PINE_CLS" "$PINE_ST"
  }
  trap cleanup_pine EXIT

  local PINE_REF="${PINE_REF:-216d910f18b18430a5d21c510affb221a9833a55}"
  rm -rf "$PINE_SRC_DIR"
  git init -q "$PINE_SRC_DIR"
  git -C "$PINE_SRC_DIR" remote add origin https://github.com/canyie/pine
  git -C "$PINE_SRC_DIR" fetch -q --depth 1 origin "$PINE_REF"
  git -C "$PINE_SRC_DIR" checkout -q FETCH_HEAD

  local XZ_DIR="$PINE_SRC_DIR/core/src/main/cpp/external/xz-embedded"
  [[ -d "$XZ_DIR/.git" ]] || git clone --depth 1 https://github.com/tukaani-project/xz-embedded "$XZ_DIR"

  local DOBBY_DIR="$PINE_SRC_DIR/enhances/src/main/cpp/external/dobby"
  [[ -d "$DOBBY_DIR/.git" ]] || git clone --depth 1 https://github.com/jmpews/Dobby "$DOBBY_DIR"

  python3 - "$PINE_SRC_DIR" << 'PYTHON'
import os, re, sys
src = sys.argv[1]

# 1) scoped_local_ref.h: std::nullptr_t needs <cstddef>
p = os.path.join(src, "core/src/main/cpp/utils/scoped_local_ref.h")
s = open(p).read()
if "#include <cstddef>" not in s:
    old = '#ifndef PINE_SCOPED_LOCAL_REF_H\n#define PINE_SCOPED_LOCAL_REF_H\n\n#include "macros.h"'
    assert old in s, "scoped_local_ref.h preamble changed upstream; adapt patch"
    s = s.replace(old, old.replace('#include "macros.h"', '#include <cstddef>\n#include "macros.h"'))
    open(p, "w").write(s)
    print("patched: scoped_local_ref.h (+<cstddef>)")

# 2) core CMakeLists.txt
p = os.path.join(src, "core/src/main/cpp/CMakeLists.txt")
s = open(p).read()
changed = False
if "find_package(cxx REQUIRED CONFIG)" in s:
    s = s.replace("find_package(cxx REQUIRED CONFIG)\n\n", "").replace("find_package(cxx REQUIRED CONFIG)\n", "").replace("find_package(cxx REQUIRED CONFIG)", "")
    s = s.replace("target_link_libraries(pine ${log-lib} cxx::cxx)", "target_link_libraries(pine ${log-lib})")
    changed = True
    print("patched: CMakeLists.txt (removed cxx prefab dependency)")
m = re.search(r"cmake_minimum_required\(VERSION ([0-9.]+)\)", s)
assert m, "no cmake_minimum_required in pine core CMakeLists.txt"
ver = tuple(int(x) for x in m.group(1).split("."))
if ver < (3, 22):
    s = s.replace(m.group(0), "cmake_minimum_required(VERSION 3.22)", 1)
    changed = True
    print("patched: CMakeLists.txt (minimum bumped to 3.22)")
if "-z,max-page-size=16384" not in s:
    s = s.rstrip() + '\n\ntarget_link_options(pine PRIVATE "-Wl,-z,max-page-size=16384" "-Wl,-z,common-page-size=16384")\n'
    changed = True
    print("patched: CMakeLists.txt (16 KiB page alignment)")
if changed:
    open(p, "w").write(s)
PYTHON

  rm -rf "$PINE_BUILD_DIR"
  "$CMAKE_BIN" -B "$PINE_BUILD_DIR" -S "$PINE_SRC_DIR/core/src/main/cpp" \
    -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
    -DANDROID_ABI="arm64-v8a" -DANDROID_PLATFORM="android-26" \
    -DCMAKE_BUILD_TYPE="Release" -DANDROID_STL="c++_static"

  "$CMAKE_BIN" --build "$PINE_BUILD_DIR"

  local STRIP
  STRIP="$(find "$ANDROID_NDK_ROOT" -name llvm-strip | head -n1)"
  "$STRIP" --strip-unneeded "$PINE_BUILD_DIR/libpine.so" -o "$OUT_JNI/libpine.so"

  rm -rf "$PINE_CLS" && mkdir -p "$PINE_CLS"
  local SOURCES
  SOURCES=$(find "$PINE_SRC_DIR/core/src/main/java" -name "*.java")
  javac -source 8 -target 8 -cp "$ANDROID_JAR" -d "$PINE_CLS" $SOURCES
  [[ "$(find "$PINE_CLS" -name '*.class' | wc -l)" -gt 0 ]] || { echo "Error: javac produced no class files" >&2; exit 1; }

  rm -rf "$PINE_ST" && mkdir -p "$PINE_ST/jni/arm64-v8a"
  (cd "$PINE_CLS" && jar cf "$PINE_ST/classes.jar" .)
  cp "$OUT_JNI/libpine.so" "$PINE_ST/jni/arm64-v8a/"
  cp "$PINE_SRC_DIR/core/src/main/AndroidManifest.xml" "$PINE_ST/"
  [ -f "$PINE_SRC_DIR/core/consumer-rules.pro" ] && cp "$PINE_SRC_DIR/core/consumer-rules.pro" "$PINE_ST/proguard.txt"
  touch "$PINE_ST/R.txt"
  (cd "$PINE_ST" && jar cf "$OUT_LIB/core-0.3.0.aar" .)

  cleanup_pine
  trap - EXIT
  echo "Built $OUT_JNI/libpine.so and $OUT_LIB/core-0.3.0.aar"
}

case "$TARGET" in
  pine|all)
    build_pine
    ;;
  *)
    echo "Unknown target: $TARGET (expected: all, pine)" >&2
    exit 1
    ;;
esac

echo "==> All dependencies successfully built."
