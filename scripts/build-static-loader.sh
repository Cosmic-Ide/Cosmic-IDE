#!/usr/bin/env bash
set -euo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
SRC="$ROOT/scripts/glibc-shims/static_loader.c"
OUT="$ROOT/app/src/main/jniLibs/arm64-v8a/libstatic_loader.so"

mkdir -p "$(dirname "$OUT")"

# We must ensure _load_entry is hidden so it isn't routed through the PLT.
sed -i.bak 's/void _load_entry(unsigned long sp)/__attribute__((visibility("hidden"))) void _load_entry(unsigned long sp)/g' "$SRC"

echo "Compiling libstatic_loader.so (libc-free ET_DYN)..."
zig cc \
  -target aarch64-linux-gnu \
  -O2 \
  -shared \
  -nostdlib \
  -ffreestanding \
  -fno-builtin \
  -Wl,-e,_start \
  -Wl,-soname,libstatic_loader.so \
  -Wl,-Bsymbolic \
  -fvisibility=hidden \
  -o "$OUT" \
  "$SRC"

echo "Done. Built $OUT ($(stat -f%z "$OUT" 2>/dev/null || stat -c%s "$OUT") bytes)"
