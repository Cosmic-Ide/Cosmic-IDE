# glibc runtime and compatibility shims

## Why this exists

Android uses bionic, but Cosmic IDE runs Linux/aarch64 JDKs and build tools compiled for glibc.
`LinuxProcessRunner` starts those binaries with the packaged glibc loader instead of Android's
linker:

```text
libld_linux.so
  --library-path <files/glibc/usr/lib:...>
  --preload libpath_redirect.so:libnss_wrapper.so
  <program> <arguments...>
```

This is a compatibility layer, not a container. Processes keep the app UID, SELinux restrictions,
and filesystem permissions.

## Runtime pieces

| Piece                 | Purpose                                                                      |
|-----------------------|------------------------------------------------------------------------------|
| `glibc.tar.zst`       | Relocated glibc, shells, compilers, and GNU tools deployed to `files/glibc`. |
| `libld_linux.so`      | Loads a glibc ELF without involving Android's linker.                        |
| `libstatic_loader.so` | libc-free ELF loader for statically linked Linux binaries on Android arm64.  |
| `libpath_redirect.so` | One preload library containing all six shim components below.                |
| `libnss_wrapper.so`   | Makes glibc user/group lookup use app-generated passwd and group files.      |

`scripts/build-glibc.sh` assembles and archives the runtime. `scripts/build-shims.sh` compiles the
six C sources into `app/src/main/jniLibs/arm64-v8a/libpath_redirect.so` and also builds
`libstatic_loader.so`. Neither script builds
`libld_linux.so`; the loader is a separately packaged binary.

## What each shim is for

### `libpath_redirect.c`: give Linux paths an app-private home

Linux tools contain absolute paths such as `/usr/bin`, `/etc/resolv.conf`, `/var`, and `/tmp`.
Those paths are unavailable or inappropriate inside an Android sandbox. The path shim rewrites
them to the deployed runtime:

| Requested path      | Effective location                       |
|---------------------|------------------------------------------|
| `/usr/...`          | `$APP_FILES_DIR/usr/...`                 |
| `/bin/...`          | `$APP_FILES_DIR/usr/bin/...`             |
| `/sbin/...`         | `$APP_FILES_DIR/usr/sbin/...`            |
| `/etc/...`          | `$APP_FILES_DIR/usr/etc/...`             |
| `/var/...`          | `$APP_FILES_DIR/usr/var/...`             |
| `/run/...`          | `$APP_FILES_DIR/usr/run/...`             |
| `/tmp/...`          | `$TMPDIR/...`                            |

`APP_FILES_DIR` is normally `files/glibc`. Paths already inside it are not redirected again.
Resolver files have explicit environment overrides and take precedence over the general `/etc`
mapping.

The shim covers normal libc path APIs, their `*at` variants, and selected direct syscalls. It also
redirects filesystem Unix sockets, preserves virtual symlink targets, and falls back to copying
when Android rejects a requested hardlink. That fallback preserves contents, not hardlink identity.

Two less obvious responsibilities belong here because they are path/identity observations:

- `/proc/self/exe` and `AT_EXECFN` are made to report the logical program instead of
  `libld_linux.so`;
- HotSpot `hsperfdata` metadata is adjusted so tools such as `jstat` recognize JVM performance
  files in app-private storage.

When a tool still reaches the real `/usr` or `/etc`, it is usually using an unwrapped libc symbol or
direct syscall. Add the narrowest missing interposer rather than special-casing the tool.

### `exec_wrap.c`: keep child processes on glibc

Loading the first JVM correctly is not enough. Gradle, Java, shells, and compilers continuously call
`exec*` and `posix_spawn*`; without interception their children would use the interpreter embedded
in the ELF or Android's process environment.

The exec shim resolves the child, identifies ELF files and supported shell scripts, and rebuilds
the launch through the sibling `libld_linux.so` (or `libstatic_loader.so` for statically linked
binaries). It preserves `LD_LIBRARY_PATH`, `LD_PRELOAD`, and
the logical executable identity for every generation.

It also:

- runs `sh`/`bash`-style scripts through a relocated glibc shell;
- prefers a relocated GNU tool when a child requests an Android system tool of the same name;
- injects `-Djava.io.tmpdir=$TMPDIR` for Java children when absent;
- delegates bionic ELF binaries with a `/system/bin/linker` interpreter to the Android linker;
- fakes UIDs/GIDs in `chown`/`fchown` requests to the app's UID/GID, avoiding failure in the
  sandbox;
- switches the virtual root (`APP_FILES_DIR`, `LD_LIBRARY_PATH`, `PATH`, `SHELL`, and `TMPDIR`)
  on `chroot`/`SYS_chroot` so `pacman --root` hooks and scriptlets execute inside the target root,
  and provides wrappers for `eaccess`, `euidaccess`, and `pathconf`;
- removes glibc preload/library variables before delegating a genuine Android executable.

The last rule is safety-critical: a bionic executable must never receive the glibc preload or be
passed to the glibc loader.

### `dns_fallback.c`: resolve names when glibc NSS cannot

glibc's resolver expects its normal `/etc` files and NSS environment, which do not naturally match
an Android app. The DNS shim always calls the real `getaddrinfo` first and returns successful
results unchanged. Only a failed hostname lookup enters the fallback.

The fallback reads the generated hosts, nsswitch, and resolv files. It supports `files`/`dns`
ordering, A/AAAA queries, search domains, bounded retries, CNAME following, TCP retry for
truncated UDP replies, large EDNS0 packets, and correctly handles numeric hosts and services
before attempting external lookups.

It is deliberately not a complete resolver: there is no DNSSEC, mDNS, LLMNR, arbitrary NSS module,
full `gai.conf` policy, or textual `/etc/services` fallback.

### `fake_root.c`: satisfy package-manager and sudo identity checks, not gain root

Pacman and sudo refuse some operations when UID/GID queries do not report root. This shim returns
zero only when the current executable is identified as `sudo`, `pacman`, or `pacman-key`; every
other process sees the real app identity. The path shim likewise reports root ownership only for
sudo's `/etc/sudo.conf`, `/etc/sudoers`, and `/etc/sudoers.d` metadata checks in those processes.

It does not grant capabilities, ownership changes, mount access, or any other kernel permission.
Pacman can still fail when an operation genuinely requires privilege. Pacman remains packaged by
the runtime builder, although the current application setup script does not invoke it.

### `syscall.c`: make seccomp-trapped feature probes fall back

Android's app seccomp policy traps some newer Linux syscalls. The syscall shim converts those traps
to `ENOSYS`, allowing callers to use their existing fallback instead of terminating. For example,
Go retries `faccessat2` with legacy `faccessat`, which avoids Android's blocked `faccessat2` call.
It emulates `statx` with legacy `fstatat` metadata—including synthesizing `STATX_MNT_ID` per device
when requested—because systemd v260+ requires `STATX_MNT_ID` during `chase()` path resolution and
otherwise fails with `-EUNATCH` (`Protocol driver not attached`).

### `net_shim.c`: mock loopback interface on permission failure

Android's sandboxing (netlink sockets) can block `getifaddrs`, causing networking code (like
Node.js)
to fail. The net shim intercepts `getifaddrs` and, if it fails with permission denied, supplies a
mock
loopback (`lo`) interface to allow applications to bind to localhost successfully.

### `static_loader.c`: libc-free loader for static Linux binaries

Linux binaries statically linked against musl/glibc do not use `libld_linux.so` and bypass
`LD_PRELOAD`.
Running them natively would result in them crashing due to hardcoded syscalls and absolute paths
incompatible with Android. The `static_loader.c` acts as a custom `exec` target for these binaries.
It parses the static ELF, maps it into memory (supporting both `ET_EXEC` and `ET_DYN` PIE
executables),
and jumps to its entry point, forcing the static binary to run under our compatibility layer.

Notable features include:

- A libc-free path redirection mirror for the initial ELF `openat`, ensuring absolute target paths
  (like `/usr/bin/something`) resolve properly to `$APP_FILES_DIR`.
- Parsing and skipping dynamic loader flags like `--argv0`, `--library-path`, and `--preload`.
- Memory protection alignment matching `PT_LOAD` segments, and wiping of `PT_GNU_RELRO` to ensure
  memory layout compatibility on Android.
- Populating a clean stack and rewriting auxiliary vectors (`AT_PHDR`, `AT_ENTRY`, `AT_EXECFN`,
  etc.) to fool the statically linked binary into thinking it was natively spawned.

## Environment owned by `LinuxProcessRunner`

`LinuxProcessRunner` is the single source of the runtime environment. Important values are:

| Variable                                                                | Purpose                                                                |
|-------------------------------------------------------------------------|------------------------------------------------------------------------|
| `LD_LIBRARY_PATH`                                                       | Relocated glibc libraries.                                             |
| `LD_PRELOAD`                                                            | Combined shim plus `libnss_wrapper.so`, inherited by descendants.      |
| `APP_FILES_DIR`                                                         | Physical root used by path redirection.                                |
| `SYSTEMD_OFFLINE`, `SYSTEMD_IGNORE_CHROOT`                              | Keep systemd package hooks offline; this runtime has no systemd PID 1. |
| `TMPDIR`, `TMP`, `TEMP`                                                 | Writable app cache and virtual `/tmp`.                                 |
| `RESOLV_CONF_PATH`, `HOSTS_PATH`, `NSSWITCH_CONF_PATH`, `GAI_CONF_PATH` | Generated resolver configuration.                                      |
| `NSS_WRAPPER_PASSWD`, `NSS_WRAPPER_GROUP`                               | Generated records for the real app UID/GID.                            |
| `COSMIC_EXECUTABLE`                                                     | Logical target hidden behind the explicit loader launch.               |

The runner also sets `HOME`, `SHELL`, and the selected `JAVA_HOME`. Caller
overrides are applied last, so they can intentionally replace defaults—and can also break the
environment.

## Deployment and symlinks

The runtime builder flattens Termux glibc packages into `glibc/usr` and rewrites baked-in Termux
symlinks. The asset tar contains regular files plus a `.symlinks` manifest. Android extraction
rejects escaping paths, skips link/device entries, then recreates only validated relative symlinks
from that manifest.

Changing C sources requires rebuilding the JNI `.so`. Changing runtime packages requires rebuilding
`glibc.tar.zst`. These are independent artifacts.

## Debugging

Enable tracing per process through environment overrides:

| Variable                | Shows                                                                            |
|-------------------------|----------------------------------------------------------------------------------|
| `PATH_REDIRECT_DEBUG=1` | Path rewrites and related filesystem compatibility decisions.                    |
| `EXEC_WRAP_TRACE=1`     | Target resolution, child wrapping, Java temp injection, and Android delegation.  |
| `DNS_TRACE=1`           | Resolver fallback configuration, queries, and results.                           |
| `STATIC_LOADER_DEBUG=1` | Static loader initialization, path redirection, ELF parsing, and memory mapping. |

Start diagnosis at the boundary matching the symptom:

- initial ELF fails: loader, architecture, or library path;
- first process works but a child fails: exec wrapping or inherited preload;
- absolute Linux path fails: missing path/syscall interposer;
- hostname fails: generated resolver files and DNS trace;
- Android binary crashes: it received glibc loader/preload state;
- `jstat` cannot find a JVM: temp path, executable identity, or hsperfdata metadata.

## Invariants

1. Initial and descendant launches use the same loader, libraries, and preloads.
2. Android executables never receive glibc preload state.
3. Physical paths below `APP_FILES_DIR` are never redirected twice.
4. Real `getaddrinfo` success always wins over the fallback.
5. Fake root identity is restricted to sudo and package-manager checks and does not imply privilege.
6. Packaged native/runtime artifacts are rebuilt when their sources change.

---

## Deep Technical Working Principles: How & Why They Are Shimmed

Cosmic IDE runs unmodified desktop Linux/aarch64 toolchains (Arch Linux packages, OpenJDK,
Kotlin/Gradle daemons, clang/LLVM, rustc, Go, Node.js, makepkg/pacman) directly inside an
unprivileged Android application sandbox—**without root, proot/ptrace overhead, or hardware
virtualization**.

```mermaid
flowchart TD
    A["Process Execution Entry (ProcessExecutor / LinuxProcessRunner)"] -->|" Rewrites command to invoke ld-linux-aarch64.so.1 or libstatic_loader.so "| B{"Target Binary Type?"}
    B -->|" Dynamic Glibc ELF "| C["ld-linux-aarch64.so.1 --preload libpath_redirect.so"]
    B -->|" Static ELF (Go/Rust/musl) "| D["libstatic_loader.so (Freestanding ET_DYN)"]
    B -->|" Android Bionic ELF (/system/bin/*, /apex/*) "| E["Android Bionic linker64 (Sanitized Env)"]
    C --> F["Layer 1: LD_PRELOAD Symbol Interposition (PLT/GOT)"]
    C --> G["Layer 2: Seccomp-BPF + SIGSYS Trap (Inline svc #0)"]
    D --> H["Userland ELF Mapper + 16KB Page Alignment + RELRO/mprotect"]
    H --> G
    F --> I["Virtual Filesystem & *at() DirFD Emulation (libpath_redirect.c)"]
    F --> J["Exec / Shebang / Spawn Wrapping (exec_wrap.c)"]
    F --> K["DNS Packet Synthesis (dns_fallback.c) & Netlink Bypass (net_shim.c)"]
    F --> L["Selective Fake Root & Sudo Stat Spoofing (fake_root.c)"]
    G --> I
```

### 1. ELF `PT_INTERP` & Dynamic Linker Bypassing

#### Why It Is Shimmed

Every dynamically linked Linux/aarch64 binary contains an ELF `.interp` (`PT_INTERP`) program header
pointing to `/lib/ld-linux-aarch64.so.1`. When the Linux kernel executes
`execve("/usr/bin/gcc", ...)`, the kernel opens the path specified in `PT_INTERP`. On Android:

1. The host root (`/`) is a read-only ramdisk/system image containing only Android's Bionic dynamic
   linker (`/system/bin/linker64`). The path `/lib/ld-linux-aarch64.so.1` does not exist on disk,
   causing the kernel to immediately reject `execve()` with `ENOENT`.
2. Android 10+ enforces strict `W^X` SELinux restrictions (`app_data_file` type): binaries located
   in app-private directories (`filesDir` or `cacheDir`) cannot be mapped with `PROT_EXEC`, failing
   with `EACCES`. However, native libraries stored under the app's `nativeLibraryDir`
   (`/data/app/.../lib/arm64`) carry the `apk_data_file` SELinux label and are explicitly allowed to
   execute.

#### How It Works (`exec_wrap.c`)

- `libld_linux.so` and `libstatic_loader.so` are built and placed into
  `app/src/main/jniLibs/arm64-v8a/` so Android unpacks them into `nativeLibraryDir` with executable
  permissions.
- When any process calls `execve`, `execv`, `execvp`, `execvpe`, `fexecve`, `posix_spawn`,
  `posix_spawnp`, `system`, or `popen`, `exec_wrap.c` intercepts the call:
    - **Shebang (`#!`) Scripts:** The kernel resolves `#! /bin/sh` or `#! /usr/bin/env` in kernel
      space. `exec_wrap.c` reads the first 256 bytes of the script, parses
      `#! <interpreter> [args]`, redirects the interpreter path (e.g., `/bin/bash` ->
      `$APP_FILES_DIR/usr/bin/bash`), and wraps the invocation.
    - **ELF Header Inspection (`elf_has_program_interpreter`):**
        - **Bionic Binaries (`PT_INTERP` matches `/system/bin/linker*` or `/apex/*`):** Tools like
          `/system/bin/sh`, `logcat`, or `am` must run under Bionic. `exec_wrap.c` strips
          `LD_PRELOAD` and `LD_LIBRARY_PATH` via `sanitize_envp_for_bionic` and lets Android's
          native linker run them directly.
        - **Dynamic Glibc Binaries (`PT_INTERP` matches `/lib/ld-linux*`):** Rewrites the execution
          vector to:
          ```text
          $GLIBC_LINKER --argv0 <orig_argv0> --library-path <LD_LIBRARY_PATH> --preload <LD_PRELOAD> <redirected_path> <args...>
          ```
        - **Static Binaries (`PT_INTERP` absent):** Rewrites the execution vector to invoke
          `$STATIC_LOADER --argv0 <orig_argv0> <redirected_path> <args...>`.

---

### 2. Virtual Filesystem Redirection & `*at()` DirFD Emulation

#### Why It Is Shimmed

Standard Linux software hardcodes paths such as `/usr`, `/etc`, `/var`, `/tmp`, `/dev/shm`, `/home`,
and `/bin`. An unprivileged Android app can only create and modify files inside its own private
sandbox (`$APP_FILES_DIR`, typically `/data/data/org.cosmicide/files/arch`). Furthermore:

- Android kernel multi-user path aliases (`/data/user/0/...` vs `/data/data/...`) cause subtle
  prefix mismatches.
- Android filesystem mounts (`sdcardfs` or SELinux policies) frequently block `link()` and
  `linkat()` calls (`EACCES` / `EXDEV`), breaking tools like `git`, `tar`, and `pacman`.

#### How It Works (`libpath_redirect.c`)

- **Symbol Interposition:** Hooks over 90 standard libc filesystem calls (`open*`, `stat*`, `statx`,
  `access*`, `fopen*`, `dlopen`, `opendir`, `scandir*`, `fts_open`, `glob*`, `nftw*`, `bind`/
  `connect` for `AF_UNIX` sockets, `shm_open`/`shm_unlink`) using `dlsym(RTLD_NEXT, ...)`.
- **Prefix Redirection (`redirect_path`):** Matches virtual Linux prefixes (`/usr`, `/etc`, `/var`,
  `/tmp`, `/dev/shm`, `/opt`, `/home`, `/root`, `/lib`, `/bin`) at path-component boundaries and
  prepends `$APP_FILES_DIR`. It canonicalizes `/data/user/<id>/` to `/data/data/` to avoid
  double-redirection bugs across multi-user or work-profile setups.
- **Virtual Root (`/`) Directory Merging:** When a program opens `/` or traverses entries from root
  using directory file descriptors (`dirfd`), `libpath_redirect.c` tracks these file descriptors
  (`register_virtual_root_fd`) and returns a synthetic directory stream merging simulated FHS root
  entries (`usr`, `etc`, `var`, `tmp`, `home`, `bin`) with real entries under `$APP_FILES_DIR`.
- **CWD Caching:** Avoids repetitive `getcwd()` syscall overhead across nested relative `*at()`
  invocations by maintaining a thread-safe cached working directory path, automatically invalidated
  whenever `chdir()` or `fchdir()` is called.
- **In-Kernel Hardlink Fallback (`SYS_copy_file_range`):** When `link()` or `linkat()` fails with
  `EACCES`, `EPERM`, or `EXDEV`, `copy_regular_file_at` creates a temporary file
  (`.cosmic_link_tmp.*`), copies data using the zero-copy `SYS_copy_file_range` syscall (falling
  back to an 8 KB buffer if unsupported), and atomically renames it into place.

---

### 3. Seccomp-BPF & `SIGSYS` Trap for Inline Syscalls

#### Why It Is Shimmed

`LD_PRELOAD` only intercepts calls routed through the dynamic ELF Procedure Linkage Table (PLT/GOT).
It is completely invisible to:

1. Direct inline assembly `svc #0` instructions inside internal glibc routines that do not go
   through PLT stubs.
2. Go runtime binaries (`go`, `gofmt`, `gopls`), which implement raw syscall wrappers in assembly
   and bypass libc entirely.

#### How It Works (`syscall.c`)

- **Self-Excluding BPF Filter:** On library initialization, `syscall.c` inspects `/proc/self/maps`
  to discover the memory bounds `[self_start, self_end)` of `libpath_redirect.so`. It constructs a
  Berkeley Packet Filter (BPF) program:
    - If the instruction pointer (`pc`) of the executing thread is *within* `libpath_redirect.so`,
      the filter yields `SECCOMP_RET_ALLOW`. This prevents recursive trap loops when our own shim
      performs a real syscall.
    - If the syscall number matches any of the intercepted path/exec operations (`SYS_openat`,
      `SYS_newfstatat`, `SYS_statx`, `SYS_faccessat`, `SYS_faccessat2`, `SYS_readlinkat`,
      `SYS_mkdirat`, `SYS_unlinkat`, `SYS_symlinkat`, `SYS_linkat`, `SYS_renameat`, `SYS_renameat2`,
      `SYS_chmod`/`fchmodat`, `SYS_fchownat`, `SYS_utimensat`, `SYS_chdir`, `SYS_getcwd`,
      `SYS_execve`, `SYS_execveat`), the kernel halts the syscall and delivers a `SIGSYS` signal
      (`SECCOMP_RET_TRAP`).
- **Context Register Rewriting:** The `sigsys_handler` receives `ucontext_t *ctx`, extracts AArch64
  registers (`x0`..`x5`), delegates to `path_redirect_syscall_dispatch`, and stores the result (or
  `-errno`) into `ctx->uc_mcontext.regs[0]` before resuming execution.
- **Go Runtime Signal Coexistence:** Go requires `SA_ONSTACK` for all signal handlers and crashes if
  a signal is handled on a goroutine stack without an alternate signal stack. `syscall.c` intercepts
  `sigaction` to ensure our `SIGSYS` handler remains installed, preserves `SA_ONSTACK`, and prevents
  Go or other runtimes from wiping the seccomp handler.

---

### 4. Freestanding Static ELF Loader (`libstatic_loader.so`)

#### Why It Is Shimmed

Statically linked Linux binaries (e.g., musl-static tools, static Go/Rust utilities) do not contain
a dynamic linker reference (`PT_INTERP`), so they completely ignore `LD_PRELOAD`. Running them
directly through the Android kernel fails due to `W^X` SELinux restrictions on app data files and
missing virtual path redirection.

#### How It Works (`static_loader.c`)

- **Freestanding `ET_DYN` Binary:** Compiled with
  `-nostdlib -ffreestanding -fno-builtin -Wl,-e,_start` into a shared object placed in
  `nativeLibraryDir`. It has no dependency on any libc.
- **Dynamic Page Size Detection (16 KB Kernel Support):** At startup, it parses `AT_PAGESZ` from the
  ELF auxiliary vector (`Elf64_auxv_t`), dynamically adapting page-alignment masks (`PG_START`,
  `PG_ALIGN`) to support both classic 4 KB pages and Android 15/16+ 16 KB page architectures without
  `EINVAL` memory-mapping failures.
- **Self-Relocation:** Iterates through `PT_DYNAMIC` to manually apply its own `R_AARCH64_RELATIVE`
  relocations before executing any C code requiring global data pointers.
- **In-Memory Program Loading:** Opens the target static binary, maps anonymous memory spanning
  `[min_page, max_page)`, and reads all `PT_LOAD` segments via `SYS_pread64`. This bypasses
  file-backed `mmap(PROT_EXEC)` restrictions on `app_data_file`. It strips `PT_GNU_RELRO` if page
  boundaries merged adjacent segments, and applies `mprotect` protections per page.
- **Synthetic Stack & Seccomp Engine:** Allocates a dedicated 4 MB stack, configures `argc`, `argv`,
  `envp`, and auxiliary vectors (`AT_PHDR`, `AT_ENTRY`, `AT_EXECFN`), installs its own Seccomp-BPF +
  `SIGSYS` filter (with signal-masking protection and child `execve` wrapping), and executes an
  indirect branch (`br x1`) directly to the static binary's entry point.

---

### 5. Raw UDP DNS Packet Synthesis & Netlink Bypass

#### Why It Is Shimmed

1. **DNS Architecture:** Android does not have a traditional `/etc/resolv.conf`; it routes DNS
   through a private local daemon (`/dev/socket/dnsproxyd`). glibc's resolver relies on
   `libnss_dns.so.2` and `libresolv.so.2`, which frequently fail to load in isolated chroot-like or
   relocated environments (`EAI_SYSTEM`).
2. **Netlink Route Blocking:** Starting with Android 11 (API 30), SELinux restricts
   `bind(AF_NETLINK, NETLINK_ROUTE)` for third-party apps (`EACCES`). glibc's `getifaddrs()` and
   `getaddrinfo()` (via `__check_pf()`) rely on Netlink route queries to detect network interfaces,
   crashing or failing lookups on Android.

#### How It Works (`net_shim.c` & `dns_fallback.c`)

- **Netlink / `getifaddrs` Interception (`net_shim.c`):**
    - Clears `AI_ADDRCONFIG` from `hints->ai_flags` prior to calling glibc's `getaddrinfo` to bypass
      `__check_pf()` netlink queries.
    - When glibc's `getifaddrs` fails with `EACCES`, `net_shim.c` synthesizes a dual-stack loopback
      interface (`lo`: `127.0.0.1/8` and `::1/128`). The allocation is tagged with a sentinel
      pointer (`mock_ifaddrs_cookie`) in `ifa_data` so `freeifaddrs()` safely frees the memory using
      a single `free()` without corrupting glibc's heap.
- **NSS-Free DNS Fallback (`dns_fallback.c`):**
    - Always executes the real glibc `getaddrinfo` first. If glibc fails, the fallback is engaged.
    - Parses nameservers from `$APP_FILES_DIR/etc/resolv.conf` (defaulting to `8.8.8.8` and
      `1.1.1.1`).
    - Constructs raw RFC 1035 UDP DNS query packets (`A` and `AAAA` records) with random transaction
      IDs, transmits them over standard UDP port 53 sockets (`SOCK_DGRAM`), and parses responses
      with full support for DNS label pointer compression (`0xC0`).
    - Co-allocates `struct addrinfo` and `struct sockaddr` in a single memory block and interposes
      `freeaddrinfo` to prevent memory leaks. Also provides `gethostbyname`, `gethostbyname2`, and
      reentrant `_r` variants.

---

### 6. Selective Fake Root & Sudo Privilege Emulation

#### Why It Is Shimmed

1. Tools like `pacman`, `makepkg`, `tar`, and `fakeroot` refuse to run or fail with `EPERM` if
   `geteuid() != 0`.
2. `sudo` checks the file ownership of `/etc/sudo.conf` and `/etc/sudoers` using `stat()` and
   immediately aborts if they are owned by the unprivileged Android application UID rather than root
   (UID 0).
3. Tools like `ssh`, `git`, and `gradle` must *not* see UID 0, or they will search for
   configurations in `/root` rather than `/home` or flag repository directories as insecure.

#### How It Works (`fake_root.c` & `libpath_redirect.c`)

- **Targeted Executable Filtering:** `fake_root.c` checks `COSMIC_FAKE_ROOT=1`, `AT_EXECFN`,
  `COSMIC_EXECUTABLE`, and the target binary argument in `/proc/self/cmdline` (skipping dynamic
  loader flags and inspecting shell script targets such as `bash /usr/bin/pacman-key`). Only
  authorized package/archive tools (`pacman`, `makepkg`, `tar`, `bsdtar`, `chown`, `chmod`,
  `install`, `fakeroot`, `patch`, `pacman-key`) receive spoofed `0` return values for `getuid`,
  `geteuid`, `getgid`, `getegid`, `getresuid`, and `getresgid`, as well as successful no-op returns
  for privilege change calls (`set*uid`, `set*gid`, `setgroups`, `initgroups`).
- **Silent `chown` Remapping:** `libpath_redirect.c` and `static_loader.c` intercept `chown`,
  `lchown`, `fchown`, and `fchownat`, rewriting requested target UIDs/GIDs to the Android app's real
  kernel UID/GID (`cached_app_uid()` / `cached_app_gid()`), allowing file extraction and ownership
  operations to succeed without kernel capabilities.
- **Sudo Configuration Stat Spoofing (`spoof_stat_if_sudo_configuration`):** Whenever `stat`,
  `lstat`, `fstat`, `newfstatat`, or `statx` queries sudo configuration files (`/etc/sudo.conf`,
  `/etc/sudoers*`, `/usr/bin/sudo`), the shim overwrites `st_uid = 0`, `st_gid = 0` (and
  `stx_uid = 0`, `stx_gid = 0`), and clears group/world write permissions (`0022`) to satisfy sudo's
  security validation checks.
