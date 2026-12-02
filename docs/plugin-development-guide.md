# Plugin Development Guide

This guide provides an end-to-end walkthrough for building, packaging, and testing plugins for Cosmic IDE (API **1.1.0**, backward-compatible with **1.0.0**).

---

## 1. Extension Architecture Overview

Cosmic IDE plugins are modular Android APK or JAR archives that load dynamically into the Android application process (ART). Plugins interact with the IDE through typed extension points and host services in `:plugin-api` and `:ide-api`:

```text
┌──────────────────────────────────────────────────────────┐
│                   Cosmic IDE Runtime                     │
│  - PluginDiscovery (:plugin-runtime)                     │
│  - DelegatingPluginClassLoader (Dynamic dex loading)     │
│  - ExtensionRegistry & ServiceRegistry (:plugin-api)     │
│  - SafeExtensionExecutor & Diagnostics                   │
└───────────────▲──────────────────────────▲───────────────┘
                │                          │
        implements contracts       consumes services
                │                          │
┌───────────────┴──────────────────────────┴───────────────┐
│                     Your Plugin                          │
│  - plugin.json (Manifest descriptor + capabilities)      │
│  - CosmicPlugin entry point                              │
│  - Commands, LSP, Status Bar, Settings Schema, VCS, UI   │
└──────────────────────────────────────────────────────────┘
```

A plugin can contribute:
- **Language Servers (LSP) & Grammars**: Automatic LSP integration with Tree-sitter or TextMate syntax highlighting (with automatic cleanup on unload).
- **Command Palette Commands**: Categorized `IdeCommand`s with optional `KeyShortcut`s and dynamic enablement predicates.
- **Status Bar & Tool Windows**: Reactive `StatusBarItem` pills and bottom/side Compose `EditorToolWindowProvider` panels with icons and live badge counts.
- **Declarative Settings & Custom Screens**: Zero-boilerplate `SettingsSchemaProvider` screens (rendered natively in Material 3 Expressive) or full-screen `PluginScreenProvider` UIs with `LocalPluginScreenScope`.
- **Editor Intelligence**: `CodeActionProvider`, `DiagnosticProvider`, `GutterDecorationProvider`, `InlayHintProvider`, `HoverProvider`, `CompletionProvider`, `FoldingRangeProvider`, `CustomEditorTabProvider`, and `EditorSessionSubscriber`.
- **Project, Run & VCS Integrations**: `ProjectCommandProvider`, `ProjectTaskProvider`, `RunConfigurationProvider`, `ProjectCreationProvider`, `ProjectTypeProvider`, and `VcsProvider`.
- **Terminal Setup Actions**: Automated toolchain installation via `pacman`.

---

## 2. Setting Up Your Project

Create an Android library module using Gradle:

### `build.gradle.kts`

```kotlin
plugins {
    id("com.android.library")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.example.myplugin"
    compileSdk = 37

    defaultConfig {
        minSdk = 26
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

dependencies {
    // Compile-only dependencies provided by Cosmic IDE runtime
    compileOnly("org.invokevirtual.cosmicide:plugin-api:1.1.0")
    compileOnly("org.invokevirtual.cosmicide:ide-api:1.1.0")

    // Jetpack Compose (if contributing UI screens, custom tabs, or tool windows)
    compileOnly(platform("androidx.compose:compose-bom:2026.09.00"))
    compileOnly("androidx.compose.runtime:runtime")
    compileOnly("androidx.compose.material3:material3")
}
```

> [!IMPORTANT]
> Always mark `:plugin-api`, `:ide-api`, and standard Android/Compose libraries as `compileOnly`. They are provided by Cosmic IDE at runtime and must not be packaged inside your plugin APK.

---

## 3. Plugin Manifest (`plugin.json`)

Place `plugin.json` at the root of your package:

```json
{
  "schemaVersion": 1,
  "id": "com.example.rustplugin",
  "name": "Rust Language Support",
  "version": "1.0.0",
  "description": "Provides Rust language server, Cargo commands, status bar, and settings.",
  "author": "Your Name",
  "entryClass": "com.example.rustplugin.RustPlugin",
  "classPath": ["plugin.apk"],
  "compatibility": {
    "pluginApi": { "minInclusive": "1.1.0", "maxExclusive": "2.0.0" },
    "ideApi": { "minInclusive": "1.1.0", "maxExclusive": "2.0.0" }
  },
  "capabilities": [
    "editor.lsp",
    "project.commands",
    "commands.register",
    "ui.statusBar",
    "ui.settings"
  ],
  "enabledByDefault": true
}
```

### Manifest Specifications

- `schemaVersion`: Must be `1` for version compatibility checking.
- `id`: Unique reverse-domain identifier matching the installation directory name.
- `entryClass`: Fully-qualified class implementing `CosmicPlugin`.
- `classPath`: Array of package-relative artifact paths (e.g. `["plugin.apk"]`).
- `compatibility`: Half-open `[minInclusive, maxExclusive)` ranges for `pluginApi` and `ideApi`. Use `"minInclusive": "1.0.0"` if your plugin only uses 1.0.0 APIs, or `"1.1.0"` when using 1.1.0 APIs.
- `capabilities`: Standard capability identifiers from `PluginCapabilities` declaring what the plugin uses.
- `dependencies`: Optional array of plugin IDs (or objects `{ "id": "...", "minVersion": "1.0.0", "optional": false }`) enabling classloader delegation and `OwnedServices` visibility.

---

## 4. Writing Your Plugin Implementation

```kotlin
package com.example.rustplugin

import kotlinx.coroutines.flow.flowOf
import org.cosmicide.command.registerCommand
import org.cosmicide.editor.registerLspServer
import org.cosmicide.plugin.api.CosmicPlugin
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginSetupAction
import org.cosmicide.project.IdeServices
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectCommandKind
import org.cosmicide.project.registerProjectCommands
import org.cosmicide.ui.NotificationSeverity
import org.cosmicide.ui.PluginSettingSpec
import org.cosmicide.ui.StatusBarAlignment
import org.cosmicide.ui.StatusBarItem
import org.cosmicide.ui.registerSettingsSchema
import org.cosmicide.ui.registerStatusBarItem

class RustPlugin : CosmicPlugin {
    override val setupActions = listOf(
        PluginSetupAction(
            id = "install-rust-toolchain",
            label = "Install Rust & rust-analyzer",
            command = "pacman -S --needed rust rust-analyzer"
        )
    )

    override fun activate(context: PluginContext) {
        // 1. Register Language Server Protocol (LSP)
        context.registerLspServer(
            id = "com.example.rustplugin.lsp",
            displayName = "Rust Analyzer"
        ) {
            command = "rust-analyzer"
            fileExtensions("rs")
            priority = 350
        }

        // 2. Register Project Commands (shown in Editor Tool Window & Run menu)
        context.registerProjectCommands(
            id = "com.example.rustplugin.commands",
            displayName = "Cargo Commands"
        ) { project ->
            if (!project.root.resolve("Cargo.toml").exists()) return@registerProjectCommands emptyList()
            listOf(
                ProjectCommand("cargo-build", "Cargo Build", "cargo build", kind = ProjectCommandKind.BUILD),
                ProjectCommand("cargo-run", "Cargo Run", "cargo run", kind = ProjectCommandKind.RUN),
                ProjectCommand("cargo-check", "Cargo Check", "cargo check", kind = ProjectCommandKind.OTHER)
            )
        }

        // 3. Register a Command Palette command with host notification feedback
        context.registerCommand(
            id = "rust.cargoCheck",
            title = "Cargo: Check Workspace",
            category = "Rust"
        ) { cmdContext ->
            val project = cmdContext.project ?: return@registerCommand
            val ui = context.services.get(IdeServices.USER_INTERACTION)
            val terminal = context.services.get(IdeServices.TERMINAL)
            terminal?.openTerminal("Cargo Check", project.root, "cargo", listOf("check"))
            ui?.notify("Started cargo check", NotificationSeverity.INFO)
        }

        // 4. Contribute a reactive Status Bar pill
        context.registerStatusBarItem(id = "com.example.rustplugin.status") { statusContext ->
            val isCargo = statusContext.project.root.resolve("Cargo.toml").exists()
            flowOf(
                if (isCargo) {
                    StatusBarItem(
                        id = "rust.toolchain",
                        text = "Cargo",
                        alignment = StatusBarAlignment.END,
                        priority = 100
                    )
                } else null
            )
        }

        // 5. Register a declarative Settings screen (rendered natively by Cosmic IDE)
        context.registerSettingsSchema(label = "Rust") {
            section("Analyzer") {
                add(
                    PluginSettingSpec.Toggle(
                        key = "checkOnSave",
                        title = "Run cargo check on save",
                        defaultValue = true
                    )
                )
            }
        }
    }

    override fun deactivate() {
        // Extensions, disposables, and coroutines registered via context are cleaned up automatically.
    }
}
```

---

## 5. Contributing Custom Full-Screen UI & Session Hooks

### Full-Screen Compose UI (`PluginScreenProvider`)

Use `LocalPluginScreenScope.current` (from `:ide-api`) for back navigation and opening files without referencing `:app`:

```kotlin
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register
import org.cosmicide.ui.LocalPluginScreenScope
import org.cosmicide.ui.PluginScreenProvider
import org.cosmicide.ui.UiExtensionPoints

class MyScreenProvider : PluginScreenProvider {
    override val id = "com.example.myplugin.screen"
    override val screenId = "my-tool"
    override val title = "My Tool"

    @Composable
    override fun Content() {
        val screenScope = LocalPluginScreenScope.current
        Button(onClick = { screenScope?.navigateBack() }) {
            Text("Close")
        }
    }
}

// In activate(context):
context.register(UiExtensionPoints.PLUGIN_SCREEN, MyScreenProvider())
```

### Lifecycle-Safe Editor Sessions & Workspace Events

```kotlin
import org.cosmicide.editor.subscribeEditorSession
import org.cosmicide.plugin.api.events
import org.cosmicide.plugin.api.launch
import org.cosmicide.plugin.api.observe
import org.cosmicide.workspace.WorkspaceEvent

// Deterministic cleanup when an editor tab closes:
context.subscribeEditorSession { editor, project, file, disposables ->
    val listener: () -> Unit = { /* react to edits */ }
    disposables.onDispose { /* detach listener */ }
}

// Observe typed workspace events:
context.launch {
    context.events.observe<WorkspaceEvent.DocumentSaved>().collect { event ->
        context.logger.info("Saved ${event.file.name}")
    }
}
```

---

## 6. Host Services Reference

Access host services through `context.services`:

| Service Key | Interface | Role |
|-------------|-----------|------|
| `IdeServices.COMMANDS` | `CommandRegistryService` | Search, resolve shortcuts, and invoke Command Palette commands. |
| `IdeServices.WORKSPACE` | `WorkspaceService` | Active project/file flows, open/save files, project-confined read/write/find. |
| `IdeServices.USER_INTERACTION` | `UserInteractionService` | Notifications, confirm dialogs, text prompts, and quick-pick sheets. |
| `IdeServices.TERMINAL` | `TerminalHostService` | Opens named interactive PTY terminal tabs. |
| `IdeServices.DEBUGGER` | `EditorDebuggerService` | Breakpoint and execution-position coordination. |
| `IdeServices.COMMAND_EXECUTION` | `CommandExecutionService` | Runs finite non-interactive shell commands in the Arch userland. |
| `IdeServices.TOOL_PROCESS` | `ToolProcessService` | Launches background tool processes with redirected standard I/O. |
| `PluginDiagnosticsService.KEY` | `PluginDiagnosticsService` | Structured plugin log and fault inspection. |
| `HostPlatformServices.APPLICATION_CONTEXT` | `android.content.Context` | Android application context (`AndroidPluginServices` alias preserved). |
| `HostPlatformServices.PLUGIN_DIRECTORY` | `java.io.File` | Plugin's private installation directory (`AndroidPluginServices` alias preserved). |

Context-scoped helpers:
- `context.settings`: Namespaced key-value store (`String`, `Boolean`, `Int`, `Long`, `Float`, `Set<String>`, `remove`, `clear`, `Flow` observers).
- `context.storage`: Isolated `dataDir` / `cacheDir` with canonically confined `resolveData(...)` and `resolveCache(...)`.
- `context.launch { ... }`: Supervised coroutine scope cancelled automatically on deactivation.
- `context.events`: Reactive `SharedFlow` event bus with per-class and per-topic isolation.
- `context.hasCapability(...)` / `context.requireCapability(...)`: Manifest capability checks.

---

## 7. Packaging and Publishing

1. **Build Artifact**: Assemble your plugin APK:
   ```sh
   ./gradlew assembleRelease
   ```
2. **Package ZIP**: Create a ZIP containing `plugin.json` and `plugin.apk` at the root of the archive:
   ```sh
   cp build/outputs/apk/release/myplugin-release.apk plugin.apk
   zip -r rust-support-1.0.0.zip plugin.json plugin.apk
   ```
3. **Generate Checksum**:
   ```sh
   sha256sum rust-support-1.0.0.zip
   ```
4. **Publish**: Host the `.zip` on an HTTPS server and register the entry with the plugin marketplace index.
