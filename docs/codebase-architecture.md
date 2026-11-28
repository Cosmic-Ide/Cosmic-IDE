# Codebase Architecture

Cosmic IDE is an Android-native modular IDE designed with two distinct execution environments: an Android ART runtime for UI and editor state, and a glibc Linux/aarch64 userland for developer toolchains.

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        Android Runtime (ART)                           │
│  - Jetpack Compose UI (Material 3 Expressive, Navigation 3)            │
│  - In-house Compose CodeEditor (:core:editor, :core:editor-lsp)        │
│  - Dynamic Plugin Host & Classloaders (:plugin-api, :plugin-runtime)   │
│  - Project & Document Workspace State                                  │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │ IPC / PTY Terminals / Subprocesses
┌───────────────────────────────────┴────────────────────────────────────┐
│              glibc / Arch Linux ARM Compatibility Layer (:exec)        │
│  - Custom dynamic ELF loader (libld_linux.so)                          │
│  - Freestanding static ELF loader (libstatic_loader.so)                │
│  - Preload path redirection & syscall shims (libpath_redirect.so)      │
│  - Pacman-managed Arch Linux aarch64 userland root (files/arch)        │
│  - Compilers, build daemons, language servers, and interactive shells   │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 1. Module Ownership Matrix

| Module | Responsibility | Public Dependencies |
|--------|----------------|---------------------|
| **`:app`** | Application composition root, Navigation 3 routing, `MainActivity`, built-in extension registration, and settings UI. | Depends on all feature modules. No module may depend on `:app`. |
| **`:core:editor`** | Standalone Compose `CodeEditor`, `EditorState`, `TextBuffer`, `LineMetrics` 2D virtualization, gutters, gestures, undo/redo, and TextMate grammar engine. | Independent UI library. |
| **`:core:editor-lsp`** | `LspCodeEditor`, `LspEditorCoordinator`, popups (hover, completion, signature help, code actions), and LSP4J protocol adapters. | Depends on `:core:editor`, `:core:markdown`, and LSP4J. |
| **`:core:editor-treesitter`** | Real-time incremental AST syntax highlighting integration using `ktreesitter`. | Depends on `:core:editor` and ktreesitter. |
| **`:core:markdown`** | In-house CommonMark parser, AST, and Compose `MarkdownView` renderer for live previews and hover documentation. | Depends on `:core:editor`. |
| **`:core:terminal`** | In-house Compose `TerminalView`, `TerminalEmulator`, packed-cell `TerminalBuffer` ring buffer, and `TerminalKeyEncoder`. | Independent UI library. |
| **`:ide-api`** | IDE-facing extension contracts (`LspServerProvider`, `EditorFormatterProvider`, `ProjectCommandProvider`, DSL builders). | Depends on `:plugin-api` and `:core:editor`. |
| **`:plugin-api`** | Stable plugin contracts (`CosmicPlugin`, `PluginContext`, `PluginEvents`, `PluginSettings`, `PluginStorage`). | Independent library. |
| **`:plugin-runtime`** | Android plugin discovery from `files/plugins/`, dynamic dex/apk loading via `DelegatingPluginClassLoader`, activation, and rollback. | Depends on `:plugin-api`, `compileOnly(:ide-api)`. |
| **`:exec`** | glibc execution facade (`ProcessExecutor`, `LinuxProcessRunner`), C++ JNI PTY transport, signals, and login environment capture. | Depends on `:common` and `:util`. |
| **`:common`** | Preferences facade (`Prefs`), analytics abstraction, block cache, and memory monitors. | Shared foundation. |
| **`:util`** | Storage roots (`FileUtil`) and safe ZIP traversal/extraction helpers (`ZipUtil`). | Shared foundation. |
| **`:core:editor-sample`** | Standalone demo app demonstrating `:core:editor` usage in isolation. | Independent app. |

---

## 2. Startup Flow

```text
1. PreferencesInitializer (AndroidX Startup)
   └── Initializes FileUtil.dataDir with context.filesDir (creates projects/, plugins/)
   └── Initializes Prefs shared preferences facade

2. App.onCreate()
   ├── Configures Analytics, metrics, and HookManager.context
   ├── Initializes IndexManager & applies HiddenApiBypass
   ├── Initializes CosmicPluginHost (registers built-in plugins & IDE services)
   ├── Starts MemoryMonitor periodic sweeps (every 5 seconds)
   └── Secures application storage (chmod 0700 on dataDir)

3. MainActivity
   ├── Enables edge-to-edge layout & starts KeepAliveService
   ├── Creates activity-scoped AppContainer (repositories, factories)
   └── Hosts IDENavigation with Navigation 3 backstack
```

---

## 3. Storage Hierarchy

All IDE files live within the application's internal sandbox (`context.filesDir`):

```text
context.filesDir/
├── arch/                     # Full Arch Linux ARM aarch64 userland
│   ├── home/                 # User home directory ($HOME)
│   ├── usr/                  # Linux binaries, libraries, headers
│   └── etc/                  # Pacman repos, resolv.conf, passwd
├── glibc/                    # Bootstrap glibc runtime (unpacked from assets/glibc.tar.zst)
├── projects/                 # User workspaces (cloned, created, imported)
├── plugins/                  # Installed third-party plugin APKs/JARs
└── plugin_data/<id>/         # Namespaced persistent data per plugin
context.cacheDir/
├── textmate-grammar-cache/   # Cached remote TextMate grammars (SHA-256 hashed, 7-day TTL)
└── plugin_cache/<id>/        # Namespaced disposable cache per plugin
```

---

## 4. Native & Runtime Artifacts

The application depends on precompiled runtime artifacts:

| Artifact | Built By | Role |
|----------|----------|------|
| `assets/glibc.tar.zst` | `scripts/build-glibc.sh` | Bootstrap glibc environment unpacked on first launch. |
| `jniLibs/arm64-v8a/libpath_redirect.so` | `scripts/build-shims.sh` | Preload library for path redirection, DNS fallback, and exec wrapping. |
| `jniLibs/arm64-v8a/libstatic_loader.so` | `scripts/build-shims.sh` | Freestanding libc-free loader for static Linux ELFs. |
| `jniLibs/arm64-v8a/libpine.so` | `scripts/build-deps.sh pine` | ART native method hooking engine. |
| `app/libs/core-0.3.0.aar` | `scripts/build-deps.sh pine` | Pine Java/Kotlin API library. |
