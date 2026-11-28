# Building and contributing

## Supported development shape

Cosmic IDE is a Gradle multi-project Android application written in Kotlin (Jetpack Compose) and C/C++ (for PTY, glibc loader, and runtime shims). Application and library bytecode targets Java 17 across all modules.

The runtime product has two distinct layers:

```text
Android application (APK)
  +-- Jetpack Compose UI, editor, and plugin runtime
  +-- Packaged glibc bootstrap (assets/glibc.tar.zst)
  +-- Packaged native loader, static loader, and preload shims (jniLibs/arm64-v8a)
  +-- Bundled external AAR dependency (Pine)
```

Standard Kotlin and Compose UI changes require only the Gradle build. Modifications to native shims, the glibc package tree, or binary dependencies require running their respective producer scripts before building the APK.

## Prerequisites

For building the Android application from source:

- JDK 17 (Gradle wrapper uses Gradle 9.8.2);
- Android SDK with compile SDK API 37 (minor 2) and build tools accepted by AGP 9.5.1;
- Kotlin compiler 2.4.21;
- Git and an active internet connection for Gradle dependencies.

Regenerating native shims, loaders, or runtime dependencies additionally requires:

- Zig (0.13.0+) for compiling `libpath_redirect.so` and `libstatic_loader.so`;
- Android NDK (r27+ / 30) and CMake 3.22.1+ for the `:exec` PTY JNI build and Pine;
- `zstd`, `tar` (GNU tar), `jq`, and `curl` for glibc packaging;
- Python 3 and standard build utilities (`binutils`, `ncurses`).

`gradle.properties` disables automatic toolchain discovery and download. Ensure that your `JAVA_HOME` points to a compatible JDK 17 distribution.

## Checkout and first build

Clone the repository and build the production debug APK:

```sh
# 1. Build required AAR dependency (Pine)
./scripts/build-deps.sh

# 2. Build production debug APK
./gradlew :app:assembleProdDebug
```

For a fast compile-only verification:

```sh
./gradlew :app:compileProdDebugKotlin
```

Output APKs are generated under `app/build/outputs/apk/prod/debug`. ABI splitting is enabled for `arm64-v8a` only (universal APKs are disabled).

The project defines two flavors: `dev` and `prod`. The default documented flavor is `prod`. The `dev` flavor contains hooks for Firebase Analytics in `:common`, but its implementation is commented out in `common/build.gradle.kts`. Use `prod` variants for all local development and continuous integration.

## Module map

| Module                   | Type            | Responsibility                                                                                         |
|--------------------------|-----------------|--------------------------------------------------------------------------------------------------------|
| `:app`                   | Android app     | Compose UI, Navigation 3, startup, built-in extensions, settings, and shell adapters                    |
| `:common`                | Android library | Preferences facade (`Prefs`), flavor analytics boundary, block cache, and memory monitoring            |
| `:util`                  | Android library | Persistent storage initialization (`FileUtil`) and ZIP traversal/archive helpers (`ZipUtil`)           |
| `:exec`                  | Android/native  | glibc command runner (`ProcessExecutor`, `LinuxProcessRunner`), JNI PTY, signals, login environment    |
| `:plugin-api`            | Android library | Stable plugin lifecycle (`CosmicPlugin`), descriptor, extension points, services, and setup actions   |
| `:plugin-runtime`        | Android library | Android plugin discovery, dex/apk classloading (`DelegatingPluginClassLoader`), activation, rollback   |
| `:ide-api`               | Android library | Editor, LSP, Tree-sitter, TextMate, formatter, preview, theme, UI screen, and project contracts        |
| `:core:editor`           | Android library | Compose `CodeEditor`, `EditorState`, `TextBuffer`, syntax highlighting, gutters, and key actions       |
| `:core:editor-lsp`       | Android library | `LspCodeEditor`, `LspEditorCoordinator`, LSP adapters (diagnostics, completion, semantic tokens, hints) |
| `:core:editor-treesitter`| Android library | Tree-sitter AST syntax highlighting integration via ktreesitter                                        |
| `:core:markdown`         | Android library | CommonMark parser, AST, and Compose `MarkdownView` renderer for previews and LSP docs                  |
| `:core:terminal`         | Android library | Compose `TerminalView`, VT/ANSI `TerminalEmulator`, packed-cell ring buffer, and key/mouse encoder     |
| `:core:editor-sample`    | Android app     | Standalone sample application demonstrating the `:core:editor` component                               |

Plugin-facing contracts must belong to `:plugin-api` or `:ide-api`. Application and internal implementation details must stay in `:app`. Never launch Linux tools through a raw `ProcessBuilder`; always use `:exec`.

## Plugin API baseline

Plugin-facing contracts are versioned independently of the app release version. The current contract baseline is `1.0.0` for both `pluginApi` (`org.cosmicide.plugin.api`) and `ideApi` (`org.cosmicide.editor` / `org.cosmicide.project`), tracked in `PluginCompatibility`.

Plugins declaring `"schemaVersion": 1` in `plugin.json` specify compatible host version ranges using half-open intervals `[minInclusive, maxExclusive)`. The runtime verifies these bounds before loading any plugin bytecode. Manifests without `schemaVersion` run in legacy unchecked mode.

## Useful Gradle commands

```sh
# Compile the production debug application
./gradlew :app:compileProdDebugKotlin

# Assemble production debug APK (arm64-v8a)
./gradlew :app:assembleProdDebug

# Run unit tests across all modules
./gradlew test --continue

# Run core editor and terminal tests specifically
./gradlew :core:editor:testDebugUnitTest \
  :core:editor-lsp:testDebugUnitTest \
  :core:editor-treesitter:testDebugUnitTest \
  :core:markdown:testDebugUnitTest \
  :core:terminal:testDebugUnitTest

# Run plugin runtime and app unit tests
./gradlew :plugin-api:test :plugin-runtime:testDebugUnitTest :app:testProdDebugUnitTest

# Publish snapshot artifacts for API modules to local/remote Maven
./gradlew publishSnapshots

# List available tasks
./gradlew tasks
```

## Generated and packaged runtime artifacts

### Dependency script (`build-deps.sh`)

`./scripts/build-deps.sh` builds bundled external dependencies:

- `./scripts/build-deps.sh` or `./scripts/build-deps.sh pine`: Clones and patches Banyie/Pine, builds `libpine.so` via NDK/CMake, and outputs `app/src/main/jniLibs/arm64-v8a/libpine.so` and `app/libs/core-0.3.0.aar`.

Run this script once after cloning the repository, or whenever updating the upstream pin. CI runs `build-deps.sh` before invoking Gradle.

### glibc runtime archive (`build-glibc.sh`)

Downloads, relocates, and archives the bootstrap glibc packages into `app/src/main/assets/glibc.tar.zst`:

```sh
./scripts/build-glibc.sh
```

To reuse an existing extracted `./glibc` tree during development:

```sh
./scripts/build-glibc.sh --reuse-glibc
```

### Compatibility shims and static loader (`build-shims.sh` & `build-static-loader.sh`)

With Zig installed:

```sh
# Builds libpath_redirect.so and libstatic_loader.so into jniLibs/arm64-v8a
./scripts/build-shims.sh

# Or rebuild the static loader individually:
./scripts/build-static-loader.sh
```

These compile the C sources in `scripts/glibc-shims/` into:
- `app/src/main/jniLibs/arm64-v8a/libpath_redirect.so`
- `app/src/main/jniLibs/arm64-v8a/libstatic_loader.so`

### PTY native library

The `:exec` module contains C++ JNI code compiled by Android Gradle Plugin using CMake and the NDK. It builds `libpty.so` automatically during Gradle assembly.

## Continuous integration (GitHub Actions)

- **`android.yml`**: Runs on macOS runners; configures Zig and JDK 17; installs `binutils`, `jq`, `ncurses`, `zstd`, `gnu-tar`, `python`, and `cmake` via Homebrew; runs `build-glibc.sh` and `build-deps.sh`; assembles `:app:assembleProdDebug`; and uploads `app-prod-arm64-v8a-debug.apk` as a build artifact.
- **`tests.yml`**: Triggered via manual workflow dispatch on Ubuntu runners; runs `build-deps.sh` followed by `./gradlew test --continue`.

## Testing strategy

| Area                       | Automated host checks                                                            | Manual / Device checks                                  |
|----------------------------|----------------------------------------------------------------------------------|---------------------------------------------------------|
| `:core:editor`             | TextBuffer, folding, line metrics, gutter, spans, undo/redo, key bindings        | Touch gestures, drag selection, IME virtual keyboard    |
| `:core:editor-lsp`         | LSP adapters (completion, diagnostics, hover, semantic tokens, inlay hints)      | Live LSP server communications                          |
| `:core:editor-treesitter`  | ktreesitter parser, queries, highlighting spans                                 | Syntax highlighting fidelity on real source files       |
| `:core:markdown`           | CommonMark parser, AST, link extraction                                          | Visual preview rendering and link click navigation      |
| `:core:terminal`           | Ring-buffer scrollback/reflow, VT/ANSI emulator, key/mouse encoding              | Touch selection, momentum scroll, IME input, PTY resize |
| `:app` editor integration  | WorkspaceEditManager, ThemeResolver, NavigationCoordinator                      | Multi-tab editing, autosave, file switching             |
| `:plugin-runtime`          | Discovery, manifest validation, dependency resolution, classloading, rollback   | Dynamic APK/DEX loading on real Android ART runtime     |
| `:exec`                    | LinuxProcessRunner argument resolution, environment capture                      | PTY terminal sessions, Arch userland execution, signals |
| `:common` & `:util`        | Preferences parsing and bounds, ZipUtil directory traversal and safety          | System storage integration, backup import/export        |

Android host unit tests cannot execute arm64 glibc binaries, live PTY sessions, or ART dex classloading. Always validate native toolchains and plugin loading on real arm64 hardware or an arm64 emulator.

## Pull requests

Before submitting a pull request:

1. Run `git diff --check` to check for stray whitespace or merge markers.
2. Compile the production debug target: `./gradlew :app:compileProdDebugKotlin`.
3. Run unit tests: `./gradlew test --continue`.
4. If native shims or dependencies changed, regenerate their artifacts via `build-shims.sh` or `build-deps.sh`.
5. Update related documentation under `docs/`.
