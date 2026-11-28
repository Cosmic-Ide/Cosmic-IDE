# Plugin Architecture & Extensibility

Cosmic IDE features an in-process, modular plugin architecture. Plugins run directly inside the
Android runtime (ART), extending the editor, adding language servers, executing project commands, or
rendering custom Compose UI tools without compiling against application implementation classes.

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        :plugin-api (Stable Contracts)                  │
│  - CosmicPlugin lifecycle entry point   - PluginContext & Disposables  │
│  - PluginSettings, Storage, Events      - ConfigurableExtension        │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │
┌───────────────────────────────────┴────────────────────────────────────┐
│                        :ide-api (IDE Extension Points)                 │
│  - EditorExtensionPoints (LSP, Theme, Formatter, Actions, Previews)    │
│  - ProjectExtensionPoints (Commands, Tasks, Creation, Actions, Types)  │
│  - UiExtensionPoints (Plugin screens, Settings UI)                     │
│  - DSL Builders (registerLspServer, registerProjectCommands, etc.)     │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │
┌───────────────────────────────────┴────────────────────────────────────┐
│                        :plugin-runtime (Host Engine)                   │
│  - PluginDiscovery: scans files/plugins/ for plugin.json descriptors   │
│  - DelegatingPluginClassLoader: DEX loading & dependency class sharing │
│  - Lifecycle & Rollback: topological sort, activation, and cleanup     │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 1. Module Boundaries

- **`:plugin-api`**: The root contract library. Independent of Android UI. Defines `CosmicPlugin`,
  `PluginContext`, `PluginDescriptor`, `Disposable`, and core host services.
- **`:ide-api`**: Extends `:plugin-api` with IDE-specific extension points, UI screens, LSP
  definitions, and DSL builders. Plugins compiling against `:ide-api` gain full editor and project
  integration capabilities.
- **`:plugin-runtime`**: Internal host runtime responsible for DEX/APK classloading, manifest
  verification, dependency sorting, and lifecycle management.

> [!IMPORTANT]
> Plugins must compile only against `:plugin-api` and `:ide-api` as `compileOnly` dependencies.
Never reference `:app` or `:plugin-runtime`.

---

## 2. Dynamic Classloading (`DelegatingPluginClassLoader`)

Each installed plugin is loaded dynamically at runtime using `DelegatingPluginClassLoader`:

```text
                  App ClassLoader (Host APIs & Libraries)
                             ▲
                             │ parent
               ┌─────────────┴─────────────┐
               │                           │
  Plugin A ClassLoader            Plugin B ClassLoader
 (org.cosmicide.git)             (com.example.gitext)
               ▲                           │
               │ delegates fallback lookup │
               └───────────────────────────┘
```

### Dependency Sharing

In traditional Android classloaders, plugins cannot see each other's classes. Cosmic IDE's
`DelegatingPluginClassLoader` solves this:

1. When Plugin B declares `"dependencies": ["org.cosmicide.git"]` in its `plugin.json`, Plugin B's
   classloader holds a direct reference to Plugin A's classloader.
2. If Plugin B attempts to load a class not present in its own DEX or the parent app classloader, it
   delegates to the classloaders of its declared dependencies.
3. This allows ecosystem plugins to build on and extend other plugins (e.g., custom Git provider
   extensions).

---

## 3. Extension Points Catalog

All extension points implement `ConfigurableExtension`, allowing individual contributions to be
toggled in **Settings > Extensions > Providers** without unloading the plugin.

### Editor Extension Points (`EditorExtensionPoints`)

| Extension Point             | Interface                   | Description                                                                            |
|-----------------------------|-----------------------------|----------------------------------------------------------------------------------------|
| `LSP_SERVER_PROVIDER`       | `LspServerProvider`         | Connects an LSP server to the editor with command line, extensions, and grammar links. |
| `LANGUAGE`                  | `EditorLanguageProvider`    | Low-level editor session configurator (used for custom non-LSP editors).               |
| `FORMATTER`                 | `EditorFormatterProvider`   | Document and range code formatting.                                                    |
| `THEME`                     | `EditorThemeProvider`       | Provides an `EditorTheme` color token definition.                                      |
| `PREVIEW`                   | `EditorPreviewProvider`     | Renders visual preview panels (Markdown, HTML, image).                                 |
| `EDITOR_ACTION_PROVIDER`    | `EditorActionProvider`      | Adds action items to the editor toolbar menu.                                          |
| `TEXTMATE_GRAMMAR_PROVIDER` | `TextMateGrammarProvider`   | Registers raw TextMate syntax grammars.                                                |
| `TREE_SITTER_PROVIDER`      | `TreeSitterGrammarProvider` | Registers Tree-sitter language pointers and highlight queries.                         |

### Project Extension Points (`ProjectExtensionPoints`)

| Extension Point     | Interface                 | Description                                                              |
|---------------------|---------------------------|--------------------------------------------------------------------------|
| `COMMAND_PROVIDER`  | `ProjectCommandProvider`  | Adds build, sync, run, or utility shell commands to editor tool windows. |
| `TASK_PROVIDER`     | `ProjectTaskProvider`     | Discovers project tasks for the build runner.                            |
| `CREATION_PROVIDER` | `ProjectCreationProvider` | Adds project creation wizards to the Home screen.                        |
| `ACTION_PROVIDER`   | `ProjectActionProvider`   | Context menu actions for project folders in the explorer.                |
| `TYPE_PROVIDER`     | `ProjectTypeProvider`     | Detects project types and associates language identities.                |

### UI Extension Points (`UiExtensionPoints`)

| Extension Point | Interface              | Description                                                |
|-----------------|------------------------|------------------------------------------------------------|
| `PLUGIN_SCREEN` | `PluginScreenProvider` | Full-screen Compose UI tool (e.g., Git, database browser). |
| `SETTINGS_UI`   | `SettingsUiProvider`   | Custom preference screens under **Settings > Extensions**. |

---

## 4. Priority Resolution Rules

When multiple providers support the same file or project, Cosmic IDE evaluates them in descending
priority order:

```text
Priority 500 : User-defined custom language servers (Settings > Extensions > Languages)
Priority 350 : Plugin-provided LSP servers (default for registerLspServer DSL)
Priority 200 : Built-in generic LSP router (LspEditorLanguageProvider)
Priority MIN : Plain-text fallback (EmptyEditorLanguageProvider)
```

---

## 5. Host Services Available to Plugins

Plugins access host capabilities through `context.services`:

| Service Key                                 | Interface                 | Capability                                                                               |
|---------------------------------------------|---------------------------|------------------------------------------------------------------------------------------|
| `IdeServices.COMMAND_EXECUTION`             | `CommandExecutionService` | Executes non-interactive commands in the Arch userland and streams stdout/stderr chunks. |
| `IdeServices.TOOL_PROCESS`                  | `ToolProcessService`      | Starts long-running tool processes with redirected standard I/O.                         |
| `AndroidPluginServices.APPLICATION_CONTEXT` | `android.content.Context` | Accesses the Android application context.                                                |
| `AndroidPluginServices.PLUGIN_DIRECTORY`    | `java.io.File`            | Accesses the plugin's private installation directory.                                    |

### Context Scoped Features

- **`context.scope`**: Supervised `CoroutineScope` that automatically cancels all child jobs when
  the plugin is deactivated or uninstalled.
- **`context.events`**: Cross-plugin event bus backed by Kotlin `SharedFlow` (`PluginEvents`).
- **`context.settings`**: Namespaced `SharedPreferences` (`plugin_settings_<id>`).
- **`context.storage`**: Dedicated directories for persistent data (`files/plugin_data/<id>`) and
  disposable cache (`cache/plugin_cache/<id>`).
- **Automatic Disposal**: Every registration call returns a `Disposable` tracked by the context.
  Unloading a plugin automatically unregisters all its extensions, UI screens, and commands.
