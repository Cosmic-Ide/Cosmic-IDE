#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a"

mkdir -p "$OUT"

echo "Compiling libpath_redirect.so..."
zig cc \
  -target aarch64-linux-gnu \
  -shared \
  -fPIC \
  -O2 \
  -Wall \
  -Wextra \
  -Wl,-soname,libpath_redirect.so \
  -o "$OUT/libpath_redirect.so" \
  "$ROOT/scripts/glibc-shims/libpath_redirect.c" \
  "$ROOT/scripts/glibc-shims/dns_fallback.c" \
  "$ROOT/scripts/glibc-shims/exec_wrap.c" \
  "$ROOT/scripts/glibc-shims/fake_root.c" \
  "$ROOT/scripts/glibc-shims/syscall.c" \
  "$ROOT/scripts/glibc-shims/net_shim.c" \
  -ldl \
  -pthread

"$ROOT/scripts/build-static-loader.sh"