# Plugin Development Guide

This guide provides an end-to-end walkthrough for building, packaging, and testing plugins for Cosmic IDE.

---

## 1. Extension Architecture Overview

Cosmic IDE plugins are modular Android APK or JAR archives that load dynamically into the Android application process (ART). Plugins interact with the IDE through typed extension points in `:plugin-api` and `:ide-api`:

```text
┌──────────────────────────────────────────────────────────┐
│                   Cosmic IDE Runtime                     │
│  - PluginDiscovery (:plugin-runtime)                     │
│  - DelegatingPluginClassLoader (Dynamic dex loading)     │
│  - ExtensionRegistry & ServiceRegistry (:plugin-api)     │
└───────────────▲──────────────────────────▲───────────────┘
                │                          │
        implements contracts       consumes services
                │                          │
┌───────────────┴──────────────────────────┴───────────────┐
│                     Your Plugin                          │
│  - plugin.json (Manifest descriptor)                     │
│  - CosmicPlugin entry point                              │
│  - Contributed LSP servers, tools, UI, or commands       │
└──────────────────────────────────────────────────────────┘
```

A plugin can contribute:
- **Language Servers (LSP)**: Automatic language server integration with Tree-sitter or TextMate syntax highlighting.
- **Project Commands & Tasks**: Build, run, sync, and test commands executed in tool-window PTY terminals.
- **Project Creators & Actions**: Project templates and context menu actions for project folders.
- **Custom UI Screens**: Full-screen Compose UI tools (like Git, databases, or REST clients).
- **Settings UI**: Custom preference sections under **Settings > Extensions**.
- **Editor Actions**: Menu items inserted into the editor toolbar.
- **Terminal Setup Actions**: Automated toolchain installation via `pacman`.

---

## 2. Setting Up Your Project

Create a standard Android library project using Gradle.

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

    kotlinOptions {
        jvmTarget = "17"
    }
}

dependencies {
    // Compile-only dependencies provided by Cosmic IDE runtime
    compileOnly("org.cosmicide:plugin-api:1.0.0")
    compileOnly("org.cosmicide:ide-api:1.0.0")

    // Jetpack Compose (if contributing UI screens or settings)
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
  "description": "Provides Rust language server, syntax highlighting, and Cargo commands.",
  "author": "Your Name",
  "entryClass": "com.example.rustplugin.RustPlugin",
  "classPath": ["plugin.apk"],
  "compatibility": {
    "pluginApi": { "minInclusive": "1.0.0", "maxExclusive": "2.0.0" },
    "ideApi": { "minInclusive": "1.0.0", "maxExclusive": "2.0.0" }
  },
  "capabilities": [
    "editor.lsp",
    "project.commands"
  ],
  "enabledByDefault": true
}
```

### Manifest Specifications

- `schemaVersion`: Must be `1` for version compatibility checking.
- `id`: Unique reverse-domain identifier.
- `entryClass`: Fully-qualified class implementing `CosmicPlugin`.
- `classPath`: Array containing your compiled artifact name (e.g. `["plugin.apk"]`).
- `compatibility`: Declares supported host API ranges. Missing or incompatible host versions reject the plugin before code execution.
- `dependencies`: Optional array of plugin IDs required by this plugin. Declaring dependencies allows sharing compiled classes between plugins through `DelegatingPluginClassLoader`.

---

## 4. Writing Your Plugin Implementation

Create the entry class implementing `CosmicPlugin`:

```kotlin
package com.example.rustplugin

import org.cosmicide.editor.registerLspServer
import org.cosmicide.editor.registerProjectCommands
import org.cosmicide.plugin.api.CosmicPlugin
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.PluginSetupAction
import org.cosmicide.project.ProjectCommand
import org.cosmicide.project.ProjectCommandKind

class RustPlugin : CosmicPlugin {
    override val id = "com.example.rustplugin"

    // Optional setup prompt offered on install to install required tools
    override val setupActions = listOf(
        PluginSetupAction(
            id = "install-rust-toolchain",
            title = "Install Rust & rust-analyzer",
            command = "pacman -S --needed rust rust-analyzer"
        )
    )

    override fun activate(context: PluginContext) {
        // 1. Register Language Server Protocol (LSP)
        context.registerLspServer {
            name = "Rust Analyzer"
            command = "rust-analyzer"
            fileExtensions("rs")
            priority = 350
        }

        // 2. Register Project Commands (shown in Editor Tool Window & Menus)
        context.registerProjectCommands(
            predicate = { project -> project.root.resolve("Cargo.toml").exists() }
        ) { project ->
            listOf(
                ProjectCommand(
                    id = "cargo-build",
                    label = "Cargo Build",
                    command = "cargo build",
                    kind = ProjectCommandKind.BUILD
                ),
                ProjectCommand(
                    id = "cargo-run",
                    label = "Cargo Run",
                    command = "cargo run",
                    kind = ProjectCommandKind.RUN
                ),
                ProjectCommand(
                    id = "cargo-check",
                    label = "Cargo Check",
                    command = "cargo check",
                    kind = ProjectCommandKind.OTHER
                )
            )
        }
    }

    override fun deactivate(context: PluginContext) {
        // Disposables and extensions registered via context are automatically cleaned up!
    }
}
```

---

## 5. Contributing Custom Full-Screen UI

To contribute custom full-screen screens (e.g., database manager or Git UI):

```kotlin
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import org.cosmicide.editor.UiExtensionPoints
import org.cosmicide.plugin.api.PluginContext
import org.cosmicide.plugin.api.register
import org.cosmicide.project.PluginScreenProvider

class MyScreenProvider : PluginScreenProvider {
    override val id = "com.example.myplugin.screen"
    override val screenId = "my-tool"
    override val displayName = "My Tool"

    @Composable
    override fun Content(args: Map<String, String>) {
        Text("Hello from plugin UI!")
    }
}

// In activate(context):
context.register(UiExtensionPoints.PLUGIN_SCREEN, MyScreenProvider())
```

---

## 6. Built-in Services Available to Plugins

Plugins can access host services through `context.services`:

| Service Key | Interface | Role |
|-------------|-----------|------|
| `IdeServices.COMMAND_EXECUTION` | `CommandExecutionService` | Runs finite non-interactive shell commands in the Arch userland. |
| `IdeServices.TOOL_PROCESS` | `ToolProcessService` | Launches background tool processes with redirected standard I/O. |
| `AndroidPluginServices.APPLICATION_CONTEXT` | `android.content.Context` | Accesses the Android application context. |
| `AndroidPluginServices.PLUGIN_DIRECTORY` | `java.io.File` | Points to the plugin's private installation directory. |

Plugins also have access to:
- `context.settings`: Namespaced SharedPreferences store (`plugin_settings_<id>`).
- `context.storage`: Dedicated data and cache directories (`files/plugin_data/<id>`, `cache/plugin_cache/<id>`).
- `context.scope`: Supervised coroutine scope that cancels automatically on deactivation.
- `context.events`: Cross-plugin event bus backed by Kotlin `SharedFlow`.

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
