# Security and Permissions

Cosmic IDE runs developer tools, language servers, and compilers on Android. It operates under the standard Android application sandbox with the app's Linux UID.

---

## 1. Trust & Execution Boundaries

Running code on an unrooted Android device shares the application's process and network authority. Treat untrusted code with the same care as on a desktop development environment:

- **Build Scripts & Daemons**: Gradle scripts, Cargo build hooks (`build.rs`), and CMake execution scripts run under the app UID and can access files in the app sandbox.
- **Custom Commands & Language Servers**: Custom starter scripts in Settings run as `bash -c` in the project root with full access to the project directory and network.
- **Plugins**: Loaded as dynamic DEX/APK bytecode into ART. Always verify plugin sources before installation.
- **Marketplace Verification**: The plugin marketplace enforces HTTPS download URLs and verifies SHA-256 package checksums before unpacking.

---

## 2. Android Permissions

| Permission | Justification |
|------------|---------------|
| `INTERNET` | Downloading pacman packages, Git remotes, Gradle dependencies, and marketplace plugins. |
| `FOREGROUND_SERVICE` | Keeps background builds, language servers, and terminal shells alive when the app is backgrounded. |
| `FOREGROUND_SERVICE_SPECIAL_USE` | Declares long-running compiler, daemon, and shell execution tasks under Android 14+. |
| `POST_NOTIFICATIONS` | Displays persistent foreground service notifications (`KeepAliveService`) on Android 13+. |
| `MANAGE_EXTERNAL_STORAGE` | Optional setting (Settings > About > Storage Access) for users who choose to work with projects on shared device storage. |
| `QUERY_ALL_PACKAGES` | Allows opening files with external Android editors or viewers. |

---

## 3. Sandboxing & Protocol Isolation

- **LSP Stdio Isolation**: Language Server Protocol communication runs over standard I/O using JSON-RPC `Content-Length` headers. Server stderr is drained independently by background daemon threads into `LspLogStore` to prevent stderr output from breaking protocol framing.
- **PTY Isolation**: Terminal tabs and interactive commands run inside a dedicated pseudo-terminal (PTY) allocating isolated master/slave file descriptors. Job control signals (`SIGINT`, `SIGWINCH`) are directed to foreground process groups.
