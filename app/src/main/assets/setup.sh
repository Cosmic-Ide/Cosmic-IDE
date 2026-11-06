#!/usr/bin/env bash

set -euo pipefail

FILES_DIR="${1:?Cosmic IDE files directory is required}"
CACHE_DIR="${2:?Cosmic IDE cache directory is required}"

ARCH_ROOT="$FILES_DIR/arch"
GLIBC_ROOT="$FILES_DIR/glibc"

mkdir -p "$CACHE_DIR" "$GLIBC_ROOT/tmp"

export SSL_CERT_FILE="$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt"
export CURL_CA_BUNDLE="$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt"

prompt_yes_no() {
    local prompt="$1"
    local answer

    while true; do
        if ! read -r -p "$prompt " answer; then
            echo
            return 1
        fi

        case "${answer,,}" in
            y|yes)
                return 0
                ;;
            ""|n|no)
                return 1
                ;;
            *)
                echo "Please enter y or n."
                ;;
        esac
    done
}

activate_arch_runtime() {
    export APP_FILES_DIR="$ARCH_ROOT"
    export PATH="$ARCH_ROOT/bin:$ARCH_ROOT/usr/bin:$ARCH_ROOT/sbin:$ARCH_ROOT/usr/sbin:$GLIBC_ROOT/bin:$GLIBC_ROOT/usr/bin:$GLIBC_ROOT/sbin:$GLIBC_ROOT/usr/sbin:$PATH"
    export LD_LIBRARY_PATH="$ARCH_ROOT/usr/lib:$ARCH_ROOT/lib:$GLIBC_ROOT/usr/lib:$GLIBC_ROOT/lib${LD_LIBRARY_PATH:+:$LD_LIBRARY_PATH}"
    export HOME="$ARCH_ROOT/home"
    mkdir -p "$HOME"
    hash -r
}

setup_bashrc() {
    local bashrc="$ARCH_ROOT/home/.bashrc"
    local home_decl='export HOME=$(cd /data/data/org.cosmicide/files/arch/home && pwd -P)'
    mkdir -p "$(dirname "$bashrc")"

    if [[ ! -f "$bashrc" ]] || ! grep -Fq "$home_decl" "$bashrc"; then
        cat << 'EOF' > "$bashrc"
export LANG="${LANG:-en_US.UTF-8}"
export LC_ALL="${LC_ALL:-en_US.UTF-8}"
[[ $- != *i* ]] && return
[[ $DISPLAY ]] && shopt -s checkwinsize

export HOME=$(cd /data/data/org.cosmicide/files/arch/home && pwd -P)
PS1='\[\e[0;32m\]\w\[\e[0m\] \[\e[0;97m\]\$\[\e[0m\] '

case ${TERM} in
  Eterm*|alacritty*|aterm*|foot*|gnome*|konsole*|kterm*|putty*|rxvt*|tmux*|xterm*)
    PROMPT_COMMAND+=('printf "\033]0;%s@%s:%s\007" "${USER}" "${HOSTNAME%%.*}" "${PWD/#$HOME/\~}"')
    ;;
  screen*)
    PROMPT_COMMAND+=('printf "\033_%s@%s:%s\033\\" "${USER}" "${HOSTNAME%%.*}" "${PWD/#$HOME/\~}"')
    ;;
esac
EOF
    elif ! grep -q 'LANG=' "$bashrc"; then
        local tmp="$bashrc.tmp"
        {
            echo 'export LANG="${LANG:-en_US.UTF-8}"'
            echo 'export LC_ALL="${LC_ALL:-en_US.UTF-8}"'
            cat "$bashrc"
        } > "$tmp" && mv "$tmp" "$bashrc"
    fi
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

    if [[ -d "$ARCH_ROOT/usr" ]]; then
        if ! prompt_yes_no "An Arch runtime already exists. Reinstall/update it? [y/N]"; then
            activate_arch_runtime
            setup_bashrc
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
    mkdir -p "$HOME"
    unset GNUPGHOME
    hash -r

    local bootstrap_conf="$GLIBC_ROOT/usr/etc/pacman.conf"
    local bootstrap_mirrorlist="$GLIBC_ROOT/usr/etc/pacman.d/mirrorlist"

    if [[ ! -f "$bootstrap_conf" || ! -f "$bootstrap_mirrorlist" ]]; then
        echo "Error: bootstrap pacman configuration missing in $GLIBC_ROOT/usr/etc" >&2
        return 1
    fi

    mkdir -p "$arch_gpg_dir" "$arch_db_path" "$arch_cache_dir" "$ARCH_ROOT/var/log" \
        "$ARCH_ROOT/etc/ssl/certs" "$ARCH_ROOT/etc/ca-certificates"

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

    [[ -d "$GLIBC_ROOT/etc/ca-certificates" ]] && cp -af "$GLIBC_ROOT/etc/ca-certificates/." "$ARCH_ROOT/etc/ca-certificates/" 2>/dev/null || true
    [[ -d "$GLIBC_ROOT/etc/ssl/certs" ]] && cp -af "$GLIBC_ROOT/etc/ssl/certs/." "$ARCH_ROOT/etc/ssl/certs/" 2>/dev/null || true
    [[ ! -e "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt" && -f "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt" ]] && \
        cp -Lf "$GLIBC_ROOT/etc/ssl/certs/ca-certificates.crt" "$ARCH_ROOT/etc/ssl/certs/ca-certificates.crt" 2>/dev/null || true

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
    pacman-key "${key_args[@]}" --init
    pacman-key "${key_args[@]}" --populate archlinuxarm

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

    local glibc_db_entries=("$arch_db_path"/local/glibc-*)
    if [[ ! -e "$ARCH_ROOT/usr/lib/libc.so" && ! -e "$ARCH_ROOT/lib/libc.so" && -d "${glibc_db_entries[0]:-}" ]]; then
        echo "Removing stale glibc package registration before reinstalling..."
        pacman "${pacman_args[@]}" -R --dbonly --noconfirm glibc linux-api-headers-glibc 2>/dev/null || true
    fi

    rm -rf "$ARCH_ROOT/data"

    local pacman_install=(pacman "${pacman_args[@]}" -S --noconfirm --noscriptlet --hookdir "$CACHE_DIR" --overwrite "*")

    "${pacman_install[@]}" --ignore "" gpkg/glibc

    "${pacman_install[@]}" \
        --needed \
        --quiet \
        filesystem \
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

    local extracted_glibc="$ARCH_ROOT/data/data/org.cosmicide/files/arch"
    if [[ -d "$extracted_glibc" ]]; then
        echo "Relocating extracted glibc environment to root and /usr targets..."
        local glibc_tar="$CACHE_DIR/glibc-relocate.tar"
        (cd "$extracted_glibc" && tar --exclude='./share/doc' --exclude='./share/LICENSES' -cf "$glibc_tar" .)
        tar -xf "$glibc_tar" -C "$ARCH_ROOT/usr"
        tar -xf "$glibc_tar" -C "$ARCH_ROOT"
        rm -f "$glibc_tar"
        rm -rf "$ARCH_ROOT/data"
    fi

    # From this point onward, prefer the real pacman-managed Arch userspace.
    activate_arch_runtime
    setup_bashrc
    install_makepkg_wrappers

    echo "Pacman-managed Arch root is ready at $ARCH_ROOT."
}

echo

echo "Configure pacman-managed Arch root..."

echo

setup_pacman

echo

update-ca-trust 2>/dev/null || true

echo

setup_paru

echo

echo "Arch runtime is ready."
