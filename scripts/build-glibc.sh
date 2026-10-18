#!/bin/sh

set -eu

ROOT="$(cd "$(dirname "$0")/.." && pwd)"

OUT_ROOT="$ROOT/glibc"
ASSETS_TAR_ZST="$ROOT/app/src/main/assets/glibc.tar.zst"
REUSE_GLIBC=0

OLD_EMBEDDED_PREFIX="/data/data/org.cosmicide/files/arch"
NEW_EMBEDDED_PREFIX="/data/data/org.cosmicide/files/glibc"

usage() {
    echo "usage: $0 [--reuse-glibc]" >&2
    echo "  --reuse-glibc  reuse existing ./glibc tree; skip clean + gpkg extraction" >&2
    exit 1
}

while [ "$#" -gt 0 ]; do
    case "$1" in
        --reuse-glibc|--no-extract)
            REUSE_GLIBC=1
            ;;
        --help|-h)
            usage
            ;;
        *)
            echo "error: unknown option: $1" >&2
            usage
            ;;
    esac
    shift
done

if ! command -v tar >/dev/null 2>&1; then
    echo "error: missing tar" >&2
    exit 1
fi

if ! command -v zstd >/dev/null 2>&1; then
    echo "error: missing zstd" >&2
    exit 1
fi

if ! command -v python3 >/dev/null 2>&1; then
    echo "error: missing python3" >&2
    exit 1
fi

if [ "$REUSE_GLIBC" = "0" ] && ! command -v jq >/dev/null 2>&1; then
    echo "error: missing jq" >&2
    exit 1
fi

if ! command -v infocmp >/dev/null 2>&1; then
    echo "error: missing infocmp" >&2
    exit 1
fi

if ! command -v tic >/dev/null 2>&1; then
    echo "error: missing tic" >&2
    exit 1
fi

download_file() {
    url="$1"
    destination="$2"
    temporary="$destination.tmp.$$"

    mkdir -p "$(dirname "$destination")"
    rm -f "$temporary"

    if command -v curl >/dev/null 2>&1; then
        curl \
            --fail \
            --location \
            --retry 3 \
            --retry-delay 2 \
            --connect-timeout 30 \
            --output "$temporary" \
            "$url"
    elif command -v wget >/dev/null 2>&1; then
        wget \
            --tries=3 \
            --timeout=30 \
            --output-document="$temporary" \
            "$url"
    else
        echo "error: curl or wget is required to download pacman" >&2
        return 1
    fi

    if [ ! -s "$temporary" ]; then
        echo "error: downloaded empty file: $url" >&2
        rm -f "$temporary"
        return 1
    fi

    mv -f "$temporary" "$destination"
}

cd "$ROOT"

chmod +x "$ROOT/scripts/build-shims.sh"

if [ "$REUSE_GLIBC" = "1" ]; then
    echo "reusing existing glibc tree: $OUT_ROOT"

    if [ ! -d "$OUT_ROOT" ]; then
        echo "error: cannot reuse missing directory: $OUT_ROOT" >&2
        exit 1
    fi
else
    echo "cleaning $OUT_ROOT"
    rm -rf "$OUT_ROOT"

    echo "building glibc..."
    chmod +x "$ROOT/scripts/glibc.sh"

    set -- \
        glibc \
        coreutils-glibc \
        bash-glibc \
        readline-glibc \
        ncurses-utils-glibc \
        bsdtar-glibc \
        xz-utils-glibc \
        ca-certificates-glibc \
        libgpg-error-glibc \
        libidn2-glibc \
        libssh2-glibc \
        libnghttp2-glibc \
        libseccomp-glibc \
        libsqlite-glibc \
        libgcrypt-glibc \
        curl-glibc

    echo "requested packages:"
    printf '  %s\n' "$@"

    "$ROOT/scripts/glibc.sh" \
        --install \
        --keep-symlinks \
        --out "$OUT_ROOT" \
        "$@"

    echo "checking required downloaded roots..."

    for pkg in "$@"; do
        filename="$(
            jq -r \
                --arg p "$pkg" \
                '.[$p].FILENAME // empty' \
                "$ROOT/gpkg-cache/gpkg.json"
        )"

        if [ -z "$filename" ]; then
            echo "error: package missing from gpkg.json: $pkg" >&2
            exit 1
        fi

        if [ ! -s "$ROOT/gpkg-cache/$filename" ]; then
            echo "error: package was not downloaded: $pkg -> $filename" >&2
            exit 1
        fi
    done
fi

"$ROOT/scripts/build-shims.sh"

echo "creating asset archive..."
mkdir -p "$(dirname "$ASSETS_TAR_ZST")" "$OUT_ROOT"
rm -f "$ASSETS_TAR_ZST"
rm -f "$ROOT/app/src/main/assets/glibc.zip"

rm -f "$OUT_ROOT/etc/ld.so.cache"

echo "relocating embedded paths and symlinks..."
echo "  old: $OLD_EMBEDDED_PREFIX"
echo "  new: $NEW_EMBEDDED_PREFIX"

python3 - \
    "$OUT_ROOT" \
    "$OLD_EMBEDDED_PREFIX" \
    "$NEW_EMBEDDED_PREFIX" <<'PY'
import os
import shutil
import stat
import subprocess
import sys
import tempfile
from pathlib import Path

root = Path(sys.argv[1])
old_text = sys.argv[2]
new_text = sys.argv[3]

old_bytes = old_text.encode("utf-8")
new_bytes = new_text.encode("utf-8")

terminfo_root = root / "share" / "terminfo"

patched_texts = 0
patched_terminfo_entries = 0
patched_occurrences = 0
skipped_elfs = 0
skipped_elf_occurrences = 0
skipped_archives = 0
skipped_archive_occurrences = 0
unresolved = []


def display_path(path: Path) -> str:
    try:
        return str(path.relative_to(root))
    except ValueError:
        return str(path)


def process_symlinks():
    manifest_entries = []
    symlinks = []

    for current_root, dirs, files in os.walk(
        root,
        followlinks=False,
    ):
        dirs.sort()
        files.sort()

        for name in files + dirs:
            path = Path(current_root) / name

            try:
                mode = os.lstat(path).st_mode
            except FileNotFoundError:
                continue

            if stat.S_ISLNK(mode):
                symlinks.append(path)

    symlinks.sort()

    for link in symlinks:
        link_rel = display_path(link)
        link_dir_rel = display_path(link.parent)
        try:
            raw_target = os.readlink(link)
        except OSError:
            continue

        if raw_target.startswith("/"):
            if raw_target.startswith(old_text + "/"):
                target_rel = raw_target[len(old_text) + 1 :]
            elif raw_target.startswith(new_text + "/"):
                target_rel = raw_target[len(new_text) + 1 :]
            elif raw_target.startswith("/usr/"):
                target_rel = raw_target[5:]
            else:
                print(
                    f"warning: skipping external symlink target: {link_rel} -> {raw_target}",
                    file=sys.stderr,
                )
                continue
        else:
            if link_dir_rel == ".":
                target_rel = raw_target
            else:
                target_rel = f"{link_dir_rel}/{raw_target}"

        norm_target = os.path.normpath(target_rel)
        if norm_target.startswith("..") or norm_target == ".":
            print(
                f"warning: skipping escaping symlink target: {link_rel} -> {raw_target} resolved={norm_target}",
                file=sys.stderr,
            )
            continue

        target_abs = root / norm_target
        if not target_abs.exists() and not target_abs.is_symlink():
            print(
                f"warning: skipping missing symlink target: {link_rel} -> {raw_target} resolved={norm_target}",
                file=sys.stderr,
            )
            continue

        if link_dir_rel == ".":
            clean_rel_target = norm_target
        else:
            clean_rel_target = os.path.relpath(
                norm_target,
                link_dir_rel,
            )

        manifest_entries.append((link_rel, clean_rel_target))

        if raw_target != clean_rel_target:
            try:
                link.unlink()
                link.symlink_to(clean_rel_target)
            except OSError as error:
                print(
                    f"warning: could not update symlink on disk: {link_rel} -> {clean_rel_target}: {error}",
                    file=sys.stderr,
                )

    manifest_path = root / ".symlinks"
    with manifest_path.open("w", encoding="utf-8") as output:
        for rel, target in manifest_entries:
            output.write(f"{rel}\t{target}\n")

    print(
        f"recorded {len(manifest_entries)} symlink(s) in {display_path(manifest_path)}"
    )


process_symlinks()

old_bytes = old_text.encode("utf-8")
new_bytes = new_text.encode("utf-8")

terminfo_root = root / "share" / "terminfo"

patched_texts = 0
patched_terminfo_entries = 0
patched_occurrences = 0
skipped_elfs = 0
skipped_elf_occurrences = 0
skipped_archives = 0
skipped_archive_occurrences = 0
unresolved = []


def display_path(path: Path) -> str:
    try:
        return str(path.relative_to(root))
    except ValueError:
        return str(path)


def regular_files(directory: Path):
    paths = []

    for current_root, directories, filenames in os.walk(
        directory,
        followlinks=False,
    ):
        directories.sort()
        filenames.sort()

        for filename in filenames:
            path = Path(current_root) / filename

            try:
                mode = os.lstat(path).st_mode
            except FileNotFoundError:
                continue

            if stat.S_ISREG(mode):
                paths.append(path)

    return paths


def command_output(command):
    result = subprocess.run(
        command,
        stdout=subprocess.PIPE,
        stderr=subprocess.PIPE,
        check=False,
    )

    if result.returncode != 0:
        error = result.stderr.decode(
            "utf-8",
            errors="replace",
        ).strip()

        if not error:
            error = f"exit code {result.returncode}"

        raise RuntimeError(
            f"{' '.join(command)} failed: {error}"
        )

    return result.stdout


def is_terminfo_entry(path: Path) -> bool:
    try:
        relative = path.relative_to(terminfo_root)
    except ValueError:
        return False

    return len(relative.parts) == 2


def is_ar_archive(content: bytes) -> bool:
    return content.startswith(b"!<arch>\n")


terminfo_lookup_temporary = tempfile.TemporaryDirectory(
    prefix="cosmic-terminfo-lookup-"
)
terminfo_lookup_root = Path(
    terminfo_lookup_temporary.name
)


def create_terminfo_lookup_database():
    """
    Make the bundled terminfo database readable by both layouts:

        w/wsvt25m
        77/wsvt25m

    macOS commonly looks for the hexadecimal form, while the packaged
    glibc database currently uses character directories.
    """

    for source in sorted(terminfo_root.glob("*/*")):
        if not source.is_file():
            continue

        terminal_name = source.name

        if not terminal_name:
            continue

        first_byte = terminal_name.encode(
            "ascii",
            errors="strict",
        )[0]

        buckets = {
            source.parent.name,
            terminal_name[0],
            f"{first_byte:02x}",
        }

        for bucket in buckets:
            destination = (
                terminfo_lookup_root
                / bucket
                / terminal_name
            )

            destination.parent.mkdir(
                parents=True,
                exist_ok=True,
            )

            if os.path.lexists(destination):
                continue

            os.symlink(
                os.path.abspath(source),
                destination,
            )


create_terminfo_lookup_database()


def find_generated_terminfo_entries(
    compiled_root: Path,
):
    entries = {}

    for generated in sorted(
        compiled_root.glob("*/*")
    ):
        if not generated.is_file():
            continue

        entries.setdefault(
            generated.name,
            generated,
        )

    return entries


def existing_terminfo_destinations(
    terminal_name: str,
):
    destinations = []

    for candidate in sorted(
        terminfo_root.glob(f"*/{terminal_name}")
    ):
        if candidate.is_file() or candidate.is_symlink():
            destinations.append(candidate)

    return destinations


def install_rebuilt_terminfo_entries(
    compiled_root: Path,
):
    generated_entries = find_generated_terminfo_entries(
        compiled_root
    )

    if not generated_entries:
        raise RuntimeError(
            "tic generated no compiled terminfo entries"
        )

    installed = []

    for terminal_name, generated in generated_entries.items():
        destinations = existing_terminfo_destinations(
            terminal_name
        )

        if not destinations:
            # Preserve the bundled database's character-directory
            # layout for newly generated aliases.
            destination = (
                terminfo_root
                / terminal_name[0]
                / terminal_name
            )

            destination.parent.mkdir(
                parents=True,
                exist_ok=True,
            )

            destinations = [destination]

        generated_data = generated.read_bytes()

        if old_bytes in generated_data:
            raise RuntimeError(
                f"rebuilt entry {terminal_name} still "
                "contains the old prefix"
            )

        for destination in destinations:
            # Writing through the existing file preserves hard-link
            # relationships where possible.
            if destination.is_symlink():
                destination.write_bytes(
                    generated_data
                )
            else:
                destination.parent.mkdir(
                    parents=True,
                    exist_ok=True,
                )

                with destination.open("wb") as output:
                    output.write(generated_data)

            installed.append(destination)

    return installed


def patch_terminfo(path: Path) -> int:
    terminal_name = path.name

    source = command_output(
        [
            "infocmp",
            "-x",
            "-A",
            os.fspath(terminfo_lookup_root),
            terminal_name,
        ]
    )

    occurrence_count = source.count(old_bytes)

    if occurrence_count == 0:
        raise RuntimeError(
            "infocmp output does not contain "
            "the old prefix"
        )

    updated_source = source.replace(
        old_bytes,
        new_bytes,
    )

    with tempfile.TemporaryDirectory(
        prefix="cosmic-terminfo-build-"
    ) as temporary_directory:
        temporary_root = Path(temporary_directory)
        source_path = temporary_root / "entry.src"
        compiled_root = temporary_root / "compiled"

        source_path.write_bytes(updated_source)
        compiled_root.mkdir()

        environment = os.environ.copy()

        # tic may need to resolve use= references. Point it at the
        # compatibility lookup database so either bucket layout works.
        environment["TERMINFO"] = os.fspath(
            terminfo_lookup_root
        )
        environment["TERMINFO_DIRS"] = os.fspath(
            terminfo_lookup_root
        )

        result = subprocess.run(
            [
                "tic",
                "-x",
                "-o",
                os.fspath(compiled_root),
                os.fspath(source_path),
            ],
            stdout=subprocess.PIPE,
            stderr=subprocess.PIPE,
            env=environment,
            check=False,
        )

        if result.returncode != 0:
            error = result.stderr.decode(
                "utf-8",
                errors="replace",
            ).strip()

            if not error:
                error = (
                    f"exit code {result.returncode}"
                )

            raise RuntimeError(
                f"tic failed for {terminal_name}: "
                f"{error}"
            )

        installed = install_rebuilt_terminfo_entries(
            compiled_root
        )

        if not installed:
            raise RuntimeError(
                f"tic generated no usable entries "
                f"for {terminal_name}"
            )

    destinations = existing_terminfo_destinations(
        terminal_name
    )

    if not destinations:
        raise RuntimeError(
            f"rebuilt entry disappeared: "
            f"{terminal_name}"
        )

    for destination in destinations:
        remaining = destination.read_bytes().count(
            old_bytes
        )

        if remaining:
            raise RuntimeError(
                f"{destination} still contains "
                f"{remaining} old-prefix occurrence(s)"
            )

    return occurrence_count


for path in regular_files(root):
    try:
        original = path.read_bytes()
    except OSError as error:
        unresolved.append(
            f"{display_path(path)}: could not read file: {error}"
        )
        continue

    original_count = original.count(old_bytes)

    if original_count == 0:
        continue

    shown_path = display_path(path)
    is_elf = original.startswith(b"\x7fELF")

    if is_elf:
        skipped_elfs += 1
        skipped_elf_occurrences += original_count
        continue

    if is_terminfo_entry(path):
        try:
            occurrence_count = patch_terminfo(path)
        except Exception as error:
            unresolved.append(
                f"{shown_path}: could not rebuild terminfo entry: {error}"
            )
            continue

        patched_terminfo_entries += 1
        patched_occurrences += original_count

        print(
            f"patched terminfo: {shown_path} "
            f"({occurrence_count} source occurrence(s))"
        )
        continue

    if b"\0" in original:
        if is_ar_archive(original):
            skipped_archives += 1
            skipped_archive_occurrences += original_count
            continue

        unresolved.append(
            f"{shown_path}: non-ELF binary contains "
            f"{original_count} old-prefix occurrence(s)"
        )
        continue

    try:
        original.decode("utf-8")
    except UnicodeDecodeError:
        unresolved.append(
            f"{shown_path}: non-UTF-8 file contains "
            f"{original_count} old-prefix occurrence(s)"
        )
        continue

    updated = original.replace(
        old_bytes,
        new_bytes,
    )

    try:
        with path.open("r+b") as output:
            output.write(updated)
            output.truncate()
    except OSError as error:
        unresolved.append(
            f"{shown_path}: could not write replacement: {error}"
        )
        continue

    patched_texts += 1
    patched_occurrences += original_count

    print(
        f"patched text:    {shown_path} "
        f"({original_count} occurrence(s))"
    )


if unresolved:
    print(
        "",
        file=sys.stderr,
    )
    print(
        "error: some embedded paths could not be safely relocated:",
        file=sys.stderr,
    )

    for entry in unresolved:
        print(
            f"  {entry}",
            file=sys.stderr,
        )

    print(
        "",
        file=sys.stderr,
    )
    print(
        "Terminfo entries are rebuilt using infocmp and tic. "
        "Other binary occurrences must be fixed at build time.",
        file=sys.stderr,
    )

    raise SystemExit(1)


if skipped_elfs:
    print(
        "skipped ELF relocation: "
        f"{skipped_elf_occurrences} occurrence(s) in "
        f"{skipped_elfs} ELF file(s)"
    )


if skipped_archives:
    print(
        "skipped archive relocation: "
        f"{skipped_archive_occurrences} occurrence(s) in "
        f"{skipped_archives} archive file(s)"
    )


print(
    "embedded path relocation complete: "
    f"{patched_occurrences} occurrence(s) in "
    f"{patched_terminfo_entries} terminfo entry/entries and "
    f"{patched_texts} text file(s)"
)
PY

# Disable macOS copyfile metadata to avoid "xattrs not supported"
# errors when extracting the tar on Linux.
export COPYFILE_DISABLE=1

TAR_LIST="$ROOT/.glibc-tar-files.$$"
ASSETS_TMP="$ASSETS_TAR_ZST.tmp.$$"

cleanup_archive() {
    rm -f "$TAR_LIST" "$ASSETS_TMP"
}

trap cleanup_archive EXIT HUP INT TERM

find glibc -type f -print | LC_ALL=C sort > "$TAR_LIST"

tar \
    --no-xattrs \
    -cf - \
    -T "$TAR_LIST" |
    zstd \
        -19 \
        -T0 \
        --long=30 \
        -f \
        -o "$ASSETS_TMP"

mv -f "$ASSETS_TMP" "$ASSETS_TAR_ZST"
mv \
    "$OUT_ROOT/lib/ld-linux-aarch64.so.1" \
    "$ROOT/app/src/main/jniLibs/arm64-v8a/libld_linux.so"

trap - EXIT HUP INT TERM
rm -f "$TAR_LIST"

echo "done: $ASSETS_TAR_ZST"
