# Process Execution & Arch Linux Runtime

All developer tools—including compilers, language servers, Gradle daemons, pacman, and interactive shells—run as Linux/aarch64 subprocesses inside an app-private glibc and Arch Linux ARM userland.

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        :exec (Process Architecture)                    │
│  - LinuxProcessRunner: Loader selection & environment construction     │
│  - ProcessExecutor: Stdio execution for finite commands & LSP servers  │
│  - PtyTerminal & PtyProcess: JNI openpty, signals (Ctrl+C), and resize │
│  - ShellEnvironment: Caches login bash environment variables           │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │ wraps / launches
┌───────────────────────────────────┴────────────────────────────────────┐
│                        Linux Execution Subsystem                       │
│  - Dynamic ELF: libld_linux.so --preload libpath_redirect.so           │
│  - Static ELF: libstatic_loader.so (Freestanding ET_DYN ELF loader)    │
│  - Userland Root: files/arch (Pacman-managed Arch Linux ARM aarch64)   │
│  - Bootstrap Root: files/glibc (Unpacked from assets/glibc.tar.zst)    │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 1. Runtime Bootstrap & Userland Setup

Cosmic IDE sets up the Linux environment in two stages:

1. **Bootstrap Extraction (`files/glibc`)**:
   - On first launch, `assets/glibc.tar.zst` is unpacked into `files/glibc`.
   - Contains minimal glibc binaries, `pacman`, `bash`, `libld_linux.so`, and `libpath_redirect.so`.
2. **Arch Linux Userland Installation (`files/arch`)**:
   - `TerminalSetupScreen` launches `setup.sh` in an interactive PTY shell:
     ```sh
     bash files/setup.sh <filesDir> <cacheDir>
     ```
   - Unpacks repository keys (`alarm-pkg`) and initializes pacman.
   - Installs standard Arch Linux ARM packages from `https://ide-packages.cosmicide.invokevirtual.org/gpkg/aarch64` (`filesystem`, `glibc`, `bash`, `pacman`, `curl`, `git`, `tar`, `tzdata`).
   - Configures the user home directory (`files/arch/home`) and fakeroot/sudo wrappers.
   - Upon completion, all future tools execute inside `files/arch`. Users can repair the userland at any time via **Settings > About > Install or repair environment**.

---

## 2. Process Transports (`:exec`)

### 1. Plain Process (`ProcessExecutor.startCommand`)

Used for non-interactive commands and stdio-based protocols (like Language Server Protocol):
- Streams stdout for structured protocol framing (e.g., LSP `Content-Length`).
- Drains stderr independently on background threads into `LspLogStore`.
- Supports environment overrides and custom working directories.

### 2. PTY Process (`LinuxProcessRunner.startWithPty`)

Used for interactive shells, pacman transactions, and editor tool-window terminals:
- Allocates an isolated pseudo-terminal master/slave pair using native C++ JNI (`openpty`, `fork`, `login_tty`).
- Connects standard input, output, and error to the PTY slave.
- Forwards terminal window resize events (`TIOCSWINSZ` / `SIGWINCH`).
- Routes job control signals: `interrupt()` sends `SIGINT` (Ctrl+C) directly to the foreground process group.

---

## 3. How Linux Executables Run on Android (`LinuxProcessRunner`)

Android's native dynamic linker (`/system/bin/linker64`) cannot run desktop Linux glibc binaries. `LinuxProcessRunner` inspects the target binary and rewrites the execution vector:

| Binary Type | Inspection | How it is launched |
|-------------|------------|--------------------|
| **Dynamic glibc ELF** | `PT_INTERP` matches `/lib/ld-linux*` | `$GLIBC_LINKER --argv0 <orig> --library-path <paths> --preload <shims> <target> <args...>` |
| **Static ELF** | `PT_INTERP` absent (Go, Rust static, musl) | `$STATIC_LOADER --argv0 <orig> <target> <args...>` |
| **Shell Script** | Starts with shebang `#!` | Relocated to `$APP_FILES_DIR/usr/bin/bash <script> <args...>` |
| **Android Bionic ELF** | `PT_INTERP` matches `/system/bin/linker*` | Runs directly under Android's linker with glibc preloads stripped. |

### Environment Variables

Every process launched by `LinuxProcessRunner` receives:
- `APP_FILES_DIR`: Points to `files/arch` (or `files/glibc` during initial setup).
- `HOME`: Set to `files/arch/home`.
- `TMPDIR`: Set to `files/arch/tmp`.
- `LD_PRELOAD`: Injects `libpath_redirect.so` for path rewriting, DNS fallback, and syscall trapping.
- `COSMIC_EXECUTABLE`: Set to the logical target path.

---

## 4. Terminal UI Integration (`:core:terminal` & `TerminalController`)

The terminal views in **Settings > Terminal** and editor/task tool windows bridge `PtyProcess` directly to Cosmic IDE's in-house Compose terminal library (`:core:terminal`):

- **Zero-Allocation Cell Buffer & VT Emulator**: `TerminalEmulator` parses VT100/VT220/xterm-256color/TrueColor escape sequences on the background PTY reader thread into a packed 64-bit style `TerminalBuffer` ring buffer with reflow-aware resize, alternate screen (`?1049`), DECSTBM scroll regions, bracketed paste (`?2004`), synchronized output (`?2026`), and OSC 0/2/7/8/10/11/52 support.
- **Hardware-Accelerated Compose Canvas (`TerminalView`)**: Renders batched ASCII runs, coalesced background rectangles, and underlines directly onto `Canvas`, with momentum scrollback, pinch-to-zoom, edge-auto-scrolling teardrop selection handles, a Material 3 contextual selection toolbar (`TerminalSelectionAction`), and URL detection.
- **Reusable Session & Extra Keys (`TerminalSession`, `TerminalExtraKeysBar`)**: `TerminalSession` in `:core:terminal` owns the reusable 32 KiB `Dispatchers.IO` PTY read loop over `TerminalTransport`, `Channel.CONFLATED` frame dirty coalescing, and serialized IO writes, while `TerminalExtraKeysBar` provides sticky `CTRL`/`ALT` latches, hold-to-repeat navigation/delete keys, paste, and `^C` interrupt. `TerminalController` in `:app` adapts `PtyProcess` to `TerminalTransport`.
- **Low-Latency Input (`PlatformTextInputModifierNode`)**: Connects Android's soft keyboard directly to `TerminalKeyEncoder` without legacy `AndroidView` interop or Pine method hooks, honoring extra-key `CTRL`/`ALT` latches alongside hardware key events.
