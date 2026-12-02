#!/usr/bin/env bash

set -euo pipefail

FILES_DIR="${1:?Cosmic IDE files directory is required}"
CACHE_DIR="${2:?Cosmic IDE cache directory is required}"

FILES_DIR="${FILES_DIR%/}"
CACHE_DIR="${CACHE_DIR%/}"

ARCH_ROOT="$FILES_DIR/arch"
GLIBC_ROOT="$FILES_DIR/glibc"

mkdir -p "$CACHE_DIR" "$GLIBC_ROOT/tmp"

set_ca_bundle_env() {
    local bundle="$1"
    if [[ -s "$bundle" ]]; then
        export SSL_CERT_FILE="$bundle"
        export CURL_CA_BUNDLE="$bundle"
    fi
}

if [[ -s "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt" ]]; then
    set_ca_bundle_env "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt"
else
    set_ca_bundle_env "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt"
fi

prompt_yes_no() {
    local prompt="$1"
    local answer

    while true; do
        if ! read -r -p "$prompt " answer; then
            echo
            return 1
        fi

        case "${answer,,}" in
            y|yes) return 0 ;;
            ""|n|no) return 1 ;;
            *) echo "Please enter y or n." ;;
        esac
    done
}

is_arch_runtime_installed() {
    [[ -x "$ARCH_ROOT/usr/bin/bash" ]] &&
        [[ -x "$ARCH_ROOT/usr/bin/pacman" ]] &&
        [[ -L "$ARCH_ROOT/bin" && -L "$ARCH_ROOT/lib" ]] &&
        compgen -G "$ARCH_ROOT/var/lib/pacman/local/filesystem-*" >/dev/null &&
        ([[ -e "$ARCH_ROOT/usr/lib/libc.so.6" ]] || [[ -e "$ARCH_ROOT/usr/lib/libc.so" ]])
}

activate_arch_runtime() {
    export APP_FILES_DIR="$ARCH_ROOT"
    export PATH="$ARCH_ROOT/usr/bin:$GLIBC_ROOT/bin:$GLIBC_ROOT/usr/bin:$PATH"
    export LD_LIBRARY_PATH="$ARCH_ROOT/usr/lib:$GLIBC_ROOT/usr/lib:$GLIBC_ROOT/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export HOME="$ARCH_ROOT/home"
    set_ca_bundle_env "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt"
    mkdir -p "$HOME"
    hash -r
}

copy_skel() {
    if [[ -d "$ARCH_ROOT/etc/skel" ]]; then
        mkdir -p "$ARCH_ROOT/home"
        cp -rn "$ARCH_ROOT/etc/skel/." "$ARCH_ROOT/home/" 2>/dev/null || cp -r "$ARCH_ROOT/etc/skel/." "$ARCH_ROOT/home/"
    fi
}

# gpkg/glibc is packaged under data/data/org.cosmicide/files/arch/... for
# glibc.tar.zst extraction; relocate its contents into Arch's merged-/usr tree
# without clobbering `filesystem`'s symlinks.
relocate_gpkg_glibc() {
    local staged="$ARCH_ROOT/data/data/org.cosmicide/files/arch"
    [[ -d "$staged" ]] || return 0

    echo "Relocating gpkg/glibc into Arch /usr layout..."
    rm -rf "$staged/share/doc" "$staged/share/LICENSES"

    local pair src_rel dst_rel
    for pair in \
        "bin:usr/bin" \
        "sbin:usr/bin" \
        "lib:usr/lib" \
        "lib64:usr/lib" \
        "include:usr/include" \
        "libexec:usr/libexec" \
        "share:usr/share"
    do
        src_rel="${pair%%:*}"
        dst_rel="${pair#*:}"
        if [[ -d "$staged/$src_rel" && ! -L "$staged/$src_rel" ]]; then
            mkdir -p "$ARCH_ROOT/$dst_rel"
            cp -a "$staged/$src_rel/." "$ARCH_ROOT/$dst_rel/"
        fi
    done

    if [[ -d "$staged/etc" && ! -L "$staged/etc" ]]; then
        mkdir -p "$ARCH_ROOT/etc"
        cp -an "$staged/etc/." "$ARCH_ROOT/etc/" 2>/dev/null || cp -rn "$staged/etc/." "$ARCH_ROOT/etc/" 2>/dev/null || true
    fi

    rm -rf "$ARCH_ROOT/data"
}

install_makepkg_wrappers() {
    mkdir -p "$ARCH_ROOT/usr/bin"

    cat << 'EOF' > "$ARCH_ROOT/usr/bin/fakeroot"
#!/bin/sh
export FAKE_ROOT=1 FAKEROOTKEY=1
while [ $# -gt 0 ]; do
    case "$1" in
        --) shift; break ;;
        -v|--version) echo "fakeroot version 1.37.2"; exit 0 ;;
        -h|--help) echo "fakeroot, create a fake root environment."; exit 0 ;;
        -l|--lib|-f|--faked|-i|-s|-b|--fd-base) shift 2 ;;
        -u|--unknown-is-real) shift ;;
        *) break ;;
    esac
done
[ $# -eq 0 ] && set -- "${SHELL:-/bin/sh}"
exec "$@"
EOF
    chmod +x "$ARCH_ROOT/usr/bin/fakeroot"

    cat << 'EOF' > "$ARCH_ROOT/usr/bin/sudo"
#!/bin/sh
export FAKE_ROOT=1
while [ $# -gt 0 ]; do
    case "$1" in
        -k|-K|-E|-n|-S|-v) shift ;;
        -u|-g|-p|-C|-D|-h|-R|-T|-U) shift 2 ;;
        -V|--version) echo "Sudo version 1.9.15p5"; exit 0 ;;
        -h|--help) echo "sudo wrapper for Cosmic IDE"; exit 0 ;;
        --) shift; break ;;
        -*) shift ;;
        *) break ;;
    esac
done
[ $# -eq 0 ] && set -- "${SHELL:-/bin/sh}"
exec "$@"
EOF
    chmod +x "$ARCH_ROOT/usr/bin/sudo"
}

setup_paru() {
    local prompt="Install paru (AUR helper)? [y/N]"
    if command -v paru &>/dev/null; then
        prompt="Paru is already installed. Reinstall it? [y/N]"
    fi

    prompt_yes_no "$prompt" || return 0

    install_makepkg_wrappers

    echo "Setting up paru..."
    pacman -Sy --needed --noconfirm pkgconf

    local build_dir="$ARCH_ROOT/tmp/paru-build"
    rm -rf "$build_dir"
    mkdir -p "$(dirname "$build_dir")"

    if git clone --depth=1 https://aur.archlinux.org/paru.git "$build_dir"; then
        (
            cd "$build_dir"
            makepkg -si --noconfirm --needed
        ) || echo "Warning: failed to build paru." >&2
        rm -rf "$build_dir"
    else
        echo "Warning: failed to clone paru repository." >&2
    fi
}

setup_pacman() {
    local arch_etc="$ARCH_ROOT/etc"
    local arch_pacman_conf="$arch_etc/pacman.conf"
    local arch_mirrorlist="$arch_etc/pacman.d/mirrorlist"
    local arch_gpg_dir="$arch_etc/pacman.d/gnupg"
    local arch_db_path="$ARCH_ROOT/var/lib/pacman"
    local arch_cache_dir="$ARCH_ROOT/var/cache/pacman/pkg"
    local arch_log_file="$ARCH_ROOT/var/log/pacman.log"

    if is_arch_runtime_installed; then
        if ! prompt_yes_no "An Arch runtime already exists. Reinstall/update it? [y/N]"; then
            activate_arch_runtime
            copy_skel
            echo "Keeping the existing Arch runtime at $ARCH_ROOT."
            setup_paru
            return
        fi
        echo "Updating the existing Arch runtime..."
    fi

    echo "Setting up pacman bootstrap runtime in $GLIBC_ROOT"

    mkdir -p "$GLIBC_ROOT" "$ARCH_ROOT"

    # alarm-pkg is only a bootstrap extractor. Keep everything it installs in
    # glibc/, never in the pacman-managed arch/ root.
    ./alarm-pkg \
        --prefix "$GLIBC_ROOT" \
        gnupg \
        gpgme \
        libassuan \
        pacman \
        pacman-mirrorlist \
        archlinuxarm-keyring \
        npth

    export APP_FILES_DIR="$GLIBC_ROOT"
    export PATH="$GLIBC_ROOT/bin:$GLIBC_ROOT/usr/bin:$GLIBC_ROOT/sbin:$GLIBC_ROOT/usr/sbin:$PATH"
    export LD_LIBRARY_PATH="$GLIBC_ROOT/usr/lib:$GLIBC_ROOT/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export HOME="$GLIBC_ROOT/home"
    set_ca_bundle_env "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt"
    mkdir -p "$HOME"
    unset GNUPGHOME
    hash -r

    local bootstrap_conf="$GLIBC_ROOT/usr/etc/pacman.conf"
    local bootstrap_mirrorlist="$GLIBC_ROOT/usr/etc/pacman.d/mirrorlist"

    if [[ ! -f "$bootstrap_conf" || ! -f "$bootstrap_mirrorlist" ]]; then
        echo "Error: bootstrap pacman configuration missing in $GLIBC_ROOT/usr/etc" >&2
        return 1
    fi

    mkdir -p "$arch_gpg_dir" "$arch_db_path" "$arch_cache_dir" "$ARCH_ROOT/var/log"

    if [[ ! -f "$arch_etc/resolv.conf" ]]; then
        cat > "$arch_etc/resolv.conf" <<'EOF'
nameserver 1.1.1.1
nameserver 8.8.8.8
EOF
    fi

    if [[ ! -f "$arch_etc/hosts" ]]; then
        cat > "$arch_etc/hosts" <<'EOF'
127.0.0.1 localhost
::1 localhost
EOF
    fi

    cp -f "$bootstrap_conf" "$arch_pacman_conf"

    # Prepend the geo-IP mirror to ensure it's preferred
    {
        echo 'Server = http://mirror.archlinuxarm.org/$arch/$repo'
        cat "$bootstrap_mirrorlist"
    } > "$arch_mirrorlist"

    # pacman --root does not chroot. Make Include point at the real host path.
    sed -i \
        -e 's/^[[:space:]]*DownloadUser/#DownloadUser/' \
        -e 's/^[[:space:]]*CheckSpace/#CheckSpace/' \
        -e 's/^[[:space:]]*#[[:space:]]*IgnorePkg[[:space:]]*=/IgnorePkg = glibc/' \
        -e 's/^[[:space:]]*#[[:space:]]*ParallelDownloads[[:space:]]*=.*/ParallelDownloads = 5/' \
        -e "s|^[[:space:]]*Include[[:space:]]*=[[:space:]]*/etc/pacman.d/mirrorlist|Include = $arch_mirrorlist|" \
        "$arch_pacman_conf"

    if ! grep -Fq '[gpkg]' "$arch_pacman_conf"; then
        printf '\n\n[gpkg]\nSigLevel = Never\nServer = https://ide-packages.cosmicide.invokevirtual.org/gpkg/aarch64\n' \
            >> "$arch_pacman_conf"
    fi

    echo "Bootstrap root: $GLIBC_ROOT"
    echo "Pacman root:    $ARCH_ROOT"
    echo "Pacman config:  $arch_pacman_conf"

    local key_args=(--config "$arch_pacman_conf" --gpgdir "$arch_gpg_dir")
    FAKE_ROOT=1 pacman-key "${key_args[@]}" --init
    FAKE_ROOT=1 pacman-key "${key_args[@]}" --populate archlinuxarm

    local pacman_args=(
        --root "$ARCH_ROOT"
        --config "$arch_pacman_conf"
        --dbpath "$arch_db_path"
        --cachedir "$arch_cache_dir"
        --gpgdir "$arch_gpg_dir"
        --logfile "$arch_log_file"
        --arch aarch64
    )

    pacman "${pacman_args[@]}" -Sy

    # If `filesystem` is not installed yet, clear any conflicting real usr-merge
    # directories (e.g. a leftover arch/bin from an interrupted setup) so pacman
    # can create Arch's canonical symlinks cleanly.
    if ! compgen -G "$arch_db_path/local/filesystem-*" >/dev/null; then
        local dir
        for dir in bin sbin lib lib64 usr/sbin data; do
            [[ -d "$ARCH_ROOT/$dir" && ! -L "$ARCH_ROOT/$dir" ]] && rm -rf "$ARCH_ROOT/$dir"
        done
    fi

    local pacman_install=(pacman "${pacman_args[@]}" -S --noconfirm --noscriptlet --overwrite "*")

    "${pacman_install[@]}" --needed --quiet filesystem

    local glibc_db_entries=("$arch_db_path"/local/glibc-*)
    if [[ ! -e "$ARCH_ROOT/usr/lib/libc.so" && ! -e "$ARCH_ROOT/usr/lib/libc.so.6" && -d "${glibc_db_entries[0]:-}" ]]; then
        echo "Removing stale glibc package registration before reinstalling..."
        pacman "${pacman_args[@]}" -Rdd --dbonly --noconfirm glibc 2>/dev/null || true
    fi

    # Skip gpkg/glibc's `linux-api-headers-glibc` dependency; Arch's `linux-api-headers`
    # below supplies the kernel headers cleanly under /usr/include.
    "${pacman_install[@]}" --ignore "" --nodeps --nodeps gpkg/glibc
    relocate_gpkg_glibc

    "${pacman_install[@]}" \
        --needed \
        --quiet \
        bash \
        pacman \
        pacman-mirrorlist \
        archlinuxarm-keyring \
        linux-api-headers \
        tzdata \
        curl \
        git \
        pigz \
        zip \
        tar \
        unzip

    # From this point onward, prefer the real pacman-managed Arch userspace.
    activate_arch_runtime
    copy_skel
    install_makepkg_wrappers

    echo "Pacman-managed Arch root is ready at $ARCH_ROOT."
}

if [[ "${BASH_SOURCE[0]}" == "$0" ]]; then
    echo
    echo "Configure pacman-managed Arch root..."
    echo
    setup_pacman
    echo
    update-ca-trust 2>/dev/null || true
    if [[ ! -s "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt" && -f "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt" ]]; then
        mkdir -p "$ARCH_ROOT/etc/ssl/certs"
        cp -Lf "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt" "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt" 2>/dev/null || true
    fi
    set_ca_bundle_env "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt"
    echo
    setup_paru
    echo
    echo "Arch runtime is ready."
fi
