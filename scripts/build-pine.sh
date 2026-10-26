#!/usr/bin/env bash
#
# Builds Pine (github.com/canyie/pine) core for arm64-v8a from source and
# places the outputs directly into the app:
#   app/src/main/jniLibs/arm64-v8a/libpine.so
#   app/libs/core-0.3.0.aar
#
# Sources are cloned to a temp dir and patched with the minimal fixes needed
# for current pine master + modern NDK/CMake (see run_patch below):
#   - scoped_local_ref.h: add #include <cstddef> for std::nullptr_t
#     (older NDK toolchains exposed it transitively; NDK r30 does not)
#   - CMakeLists.txt: bump minimum to 3.22, drop the Rikka cxx prefab
#     dependency, add 16 KiB page-size link flags
#
# Dependencies:
#   Android NDK (ANDROID_NDK_HOME or the latest in ANDROID_HOME/ndk)
#   android.jar (ANDROID_JAR or latest in ANDROID_HOME/platforms)
#   cmake (in PATH, or /opt/homebrew/bin/cmake)
#   javac + jar from a JDK

set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT_JNI="$ROOT/app/src/main/jniLibs/arm64-v8a"
OUT_LIB="$ROOT/app/libs"
mkdir -p "$OUT_JNI" "$OUT_LIB"

BUILD_DIR="${TMPDIR:-/tmp}/pine-build"
SRC_DIR="${TMPDIR:-/tmp}/pine-source"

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

# --- fetch sources (idempotent) ---
# Pin pine to the commit validated with these patches; override with
# PINE_REF=master (or another tag/branch/commit) to track upstream.
PINE_REF="${PINE_REF:-216d910f18b18430a5d21c510affb221a9833a55}"
if [[ ! -f "$SRC_DIR/core/src/main/cpp/CMakeLists.txt" ]]; then
  rm -rf "$SRC_DIR"
  git init -q "$SRC_DIR"
  git -C "$SRC_DIR" remote add origin https://github.com/canyie/pine
  git -C "$SRC_DIR" fetch -q --depth 1 origin "$PINE_REF"
  git -C "$SRC_DIR" checkout -q FETCH_HEAD
fi
cd "$SRC_DIR"
git checkout -- .          # reset any tracked-file changes so the patch below is idempotent

XZ_DIR="$SRC_DIR/core/src/main/cpp/external/xz-embedded"
[[ -d "$XZ_DIR/.git" ]] || git clone --depth 1 https://github.com/tukaani-project/xz-embedded "$XZ_DIR"

# Dobby is only needed by the (optional) enhances/ modules, not by core;
# keep it available anyway so the working tree is complete.
DOBBY_DIR="$SRC_DIR/enhances/src/main/cpp/external/dobby"
[[ -d "$DOBBY_DIR/.git" ]] || git clone --depth 1 https://github.com/jmpews/Dobby "$DOBBY_DIR"
cd "$ROOT"

# --- patch pine sources (deterministic, fails loudly if upstream changes) ---
python3 - "$SRC_DIR" << 'PYTHON'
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

# --- build native library ---
rm -rf "$BUILD_DIR"
"$CMAKE_BIN" -B "$BUILD_DIR" -S "$SRC_DIR/core/src/main/cpp" \
  -DCMAKE_TOOLCHAIN_FILE="$ANDROID_NDK_ROOT/build/cmake/android.toolchain.cmake" \
  -DANDROID_ABI="arm64-v8a" -DANDROID_PLATFORM="android-26" \
  -DCMAKE_BUILD_TYPE="Release" -DANDROID_STL="c++_static"

"$CMAKE_BIN" --build "$BUILD_DIR"

STRIP="$(find "$ANDROID_NDK_ROOT" -name llvm-strip | head -n1)"
"$STRIP" --strip-unneeded "$BUILD_DIR/libpine.so" -o "$OUT_JNI/libpine.so"

# --- package the Java (classes) + native (jni/) into an AAR ---
CLS="${TMPDIR:-/tmp}/pine-classes"
rm -rf "$CLS" && mkdir -p "$CLS"
SOURCES=$(find "$SRC_DIR/core/src/main/java" -name "*.java")
javac -source 8 -target 8 -cp "$ANDROID_JAR" -d "$CLS" $SOURCES
[[ "$(find "$CLS" -name '*.class' | wc -l)" -gt 0 ]] || { echo "Error: javac produced no class files" >&2; exit 1; }

ST="${TMPDIR:-/tmp}/pine-aar"
rm -rf "$ST" && mkdir -p "$ST/jni/arm64-v8a"
(cd "$CLS" && jar cf "$ST/classes.jar" .)
cp "$OUT_JNI/libpine.so" "$ST/jni/arm64-v8a/"
cp "$SRC_DIR/core/src/main/AndroidManifest.xml" "$ST/"
[ -f "$SRC_DIR/core/consumer-rules.pro" ] && cp "$SRC_DIR/core/consumer-rules.pro" "$ST/proguard.txt"
touch "$ST/R.txt"
(cd "$ST" && jar cf "$OUT_LIB/core-0.3.0.aar" .)

echo "Built $OUT_JNI/libpine.so and $OUT_LIB/core-0.3.0.aar"
