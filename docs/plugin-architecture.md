# Plugin Architecture & Extensibility

Cosmic IDE features an in-process, modular plugin architecture (Host API **1.1.0**, backward-compatible with **1.0.0**). Plugins run directly inside the Android runtime (ART), extending the editor, adding language servers, contributing Command Palette actions, rendering Compose tool windows and status bar items, supplying VCS/run integrations, or executing project commands without compiling against application implementation classes.

```text
┌────────────────────────────────────────────────────────────────────────┐
│                    :plugin-api (Stable Core Contracts)                 │
│  - CosmicPlugin lifecycle entry point   - PluginContext & Disposables  │
│  - CompositeDisposable / DisposableScope - PluginCapabilities          │
│  - PluginSettings, PluginStorage (confined), PluginEvents              │
│  - PluginDiagnosticsService, OwnedServices, HostPlatformServices       │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │
┌───────────────────────────────────┴────────────────────────────────────┐
│                    :ide-api (IDE Extension Points)                     │
│  - EditorExtensionPoints (LSP, Theme, Formatter, Actions, Intelligence)│
│  - CommandExtensionPoints (IdeCommand, CommandRegistryService)         │
│  - ProjectExtensionPoints (Commands, Tasks, RunConfigs, Creation, Type)│
│  - VcsExtensionPoints (VcsProvider, status, diffs)                     │
│  - UiExtensionPoints (Screens, Settings UI/Schema, StatusBar, Panels)  │
│  - WorkspaceService & WorkspaceEvent, UserInteractionService, Terminal │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │
┌───────────────────────────────────┴────────────────────────────────────┐
│                    :plugin-runtime (Host Engine)                       │
│  - PluginDiscovery & PluginManifestReader (schemaVersion, API ranges)  │
│  - DelegatingPluginClassLoader: DEX loading & dependency class sharing │
│  - Lifecycle: topological sort, rollback, enable/disable/reload        │
│  - SafeExtensionExecutor & DefaultPluginDiagnosticsService             │
└────────────────────────────────────────────────────────────────────────┘
```

---

## 1. Module Boundaries

- **`:plugin-api`**: The root contract library. Independent of Android UI. Defines `CosmicPlugin`, `PluginContext`, `PluginDescriptor`, `Disposable`/`CompositeDisposable`, `PluginCapabilities`, `PluginDiagnosticsService`, `HostPlatformServices`, and core host registries.
- **`:ide-api`**: Extends `:plugin-api` with IDE-specific extension points, Compose UI contracts, editor intelligence providers, Command Palette contracts, workspace/VCS services, LSP definitions, and Kotlin DSL builders.
- **`:plugin-runtime`**: Internal host runtime responsible for DEX/APK classloading, manifest & API-range verification, dependency sorting, runtime enable/disable/reload, fault isolation, and lifecycle management. `:plugin-runtime` depends only on `:plugin-api` (never `:ide-api` or `:app`).

> [!IMPORTANT]
> Plugins must compile only against `:plugin-api` and `:ide-api` as `compileOnly` dependencies. Never reference `:app` or `:plugin-runtime`.

---

## 2. Dynamic Classloading & Compatibility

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

### Dependency Sharing & Owned Services
1. When Plugin B declares `"dependencies": ["org.cosmicide.git"]` (or an object with `"minVersion"` / `"optional"`), Plugin B's classloader delegates fallback lookups to its declared dependencies.
2. Plugins can share typed runtime services via `OwnedServices` (`context.publishService` / `context.leaseService` / `context.observeService`). Leases automatically invalidate when either the publisher withdraws or the consumer plugin unloads, and `observeService` remains live across withdraw/republish cycles.

### API Version Compatibility & Capabilities
- `PluginCompatibility.PLUGIN_API_VERSION` and `IDE_API_VERSION` are currently **`1.1.0`**.
- Manifests with `"schemaVersion": 1` may declare half-open `[minInclusive, maxExclusive)` ranges for `pluginApi` and `ideApi`. Incompatible plugins are rejected before any plugin code loads and reported with their parsed `PluginDescriptor` and `PluginFailureKind.INCOMPATIBLE`.
- Plugins declare intended permissions/capabilities in `plugin.json`'s `capabilities` array using standard constants from `PluginCapabilities` (e.g., `editor.lsp`, `commands.register`, `ui.statusBar`, `vcs.provider`, `workspace.write`, `process.execute`). Plugins and host services can check them via `context.hasCapability(...)` / `context.requireCapability(...)`.

### Lifecycle Control & Fault Isolation
- `PluginManager` supports `load`, `unload`, `enable`, `disable`, and `reload` (plus async IO-dispatched variants on `AndroidPluginManager`), with topological dependency planning and atomic rollback of newly started dependencies on activation failure.
- Host extension calls run through `SafeExtensionExecutor` / `runPluginSafely`, recording recoverable exceptions to `PluginDiagnosticsService` (bounded ring-buffer of per-plugin logs and fault records) without crashing the IDE.

---

## 3. Extension Points Catalog

All extension points implement `ConfigurableExtension`, allowing individual contributions to be toggled reactively in **Settings > Extensions > Providers** without unloading the plugin.

### Editor Extension Points (`EditorExtensionPoints`)

| Extension Point              | Interface                  | Description                                                                        |
|------------------------------|----------------------------|------------------------------------------------------------------------------------|
| `LSP_SERVER_PROVIDER`        | `LspServerProvider`        | Connects an LSP server with command line, extensions, and grammar links.           |
| `LANGUAGE_PROVIDER`          | `EditorLanguageProvider`   | Low-level editor session configurator (used for custom non-LSP editors).           |
| `FORMATTER_PROVIDER`         | `EditorFormatterProvider`  | Synchronous (`format`) and suspendable (`formatAsync`) document/range formatting.  |
| `THEME_PROVIDER`             | `EditorThemeProvider`      | Provides an `EditorTheme` color token definition.                                  |
| `PREVIEW_PROVIDER`           | `EditorPreviewProvider`    | Legacy Android `View`-based visual preview panels.                                 |
| `CUSTOM_EDITOR_TAB_PROVIDER` | `CustomEditorTabProvider`  | Compose-native custom editor tabs and live previews (Markdown, SVG, diff, etc.).   |
| `EDITOR_ACTION_PROVIDER`     | `EditorActionProvider`     | Toolbar/overflow/run-menu actions (`EditorActionPlacement`).                       |
| `CONTEXT_MENU_PROVIDER`      | `EditorContextMenuProvider`| Long-click / right-click context menu items.                                       |
| `TEXT_ACTION_PROVIDER`       | `EditorTextActionProvider` | Floating text selection actions.                                                   |
| `CODE_ACTION_PROVIDER`       | `CodeActionProvider`       | Quick fixes and refactorings (`EditorCodeAction`).                                 |
| `DIAGNOSTIC_PROVIDER`        | `DiagnosticProvider`       | Non-LSP linters and static analyzers emitting `DiagnosticItem`s.                   |
| `GUTTER_DECORATION_PROVIDER` | `GutterDecorationProvider` | Custom gutter icons/indicators (`GutterItem`) with click handlers.                 |
| `INLAY_HINT_PROVIDER`        | `InlayHintProvider`        | Inline parameter and type hints (`InlayHintItem`).                                 |
| `HOVER_PROVIDER`             | `HoverProvider`            | Hover documentation Markdown/text at cursor positions.                             |
| `COMPLETION_PROVIDER`        | `CompletionProvider`       | Non-LSP code completions and snippets (`CompletionItem`).                          |
| `FOLDING_RANGE_PROVIDER`     | `FoldingRangeProvider`     | Custom collapsible code regions (`FoldRegion`).                                    |
| `SESSION_SUBSCRIBER`         | `EditorSessionSubscriber`  | Lifecycle-safe editor session hook with `DisposableScope` cleanup.                 |
| `EVENT_SUBSCRIBER`           | `EditorEventSubscriber`    | Legacy editor creation hook (prefer `SESSION_SUBSCRIBER`).                         |
| `TEXTMATE_GRAMMAR_PROVIDER`  | `TextMateGrammarProvider`  | Registers TextMate syntax grammars (restores previous grammar on dispose).         |
| `TREE_SITTER_PROVIDER`       | `TreeSitterGrammarProvider`| Registers Tree-sitter language pointers and highlight queries (cleans up on dispose).|
| `TOOL_WINDOW_PROVIDER`       | `EditorToolWindowProvider` | Custom bottom/side tool window Compose panels (also under `UiExtensionPoints`).    |
| `OVERLAY_PROVIDER`           | `EditorOverlayProvider`    | Floating Compose overlays inside the Editor screen (also under `UiExtensionPoints`).|

### Command, VCS & Project Extension Points

| Extension Point                                     | Interface                 | Description                                                        |
|-----------------------------------------------------|---------------------------|--------------------------------------------------------------------|
| `CommandExtensionPoints.COMMAND_PROVIDER`           | `IdeCommandProvider`      | Commands with categories, shortcuts, and predicates for the Command Palette. |
| `VcsExtensionPoints.VCS_PROVIDER`                   | `VcsProvider`             | Source control status (branch, ahead/behind, file badges) and file diffs. |
| `ProjectExtensionPoints.COMMAND_PROVIDER`           | `ProjectCommandProvider`  | Build, sync, run, or utility shell command trees for PTY tabs.     |
| `ProjectExtensionPoints.TASK_PROVIDER`              | `ProjectTaskProvider`     | Suspendable build-system task discovery.                           |
| `ProjectExtensionPoints.RUN_CONFIGURATION_PROVIDER` | `RunConfigurationProvider`| Named launch/debug configurations for quick run workflows.         |
| `ProjectExtensionPoints.CREATION_PROVIDER`          | `ProjectCreationProvider` | Project creation/import wizards on the Home screen.                |
| `ProjectExtensionPoints.ACTION_PROVIDER`            | `ProjectActionProvider`   | Context menu actions for projects.                                 |
| `ProjectExtensionPoints.TYPE_PROVIDER`              | `ProjectTypeProvider`     | Detects custom project types and associates language identities.   |

### UI Extension Points (`UiExtensionPoints`)

| Extension Point        | Interface                 | Description                                                               |
|------------------------|---------------------------|---------------------------------------------------------------------------|
| `PLUGIN_SCREEN`        | `PluginScreenProvider`    | Full-screen Compose UI tool with `LocalPluginScreenScope` navigation.     |
| `SETTINGS_UI`          | `SettingsUiProvider`      | Custom Compose preference screens under **Settings > Extensions**.        |
| `SETTINGS_SCHEMA`      | `SettingsSchemaProvider`  | Declarative settings (`Toggle`, `Text`, `IntSlider`, `Choice`) rendered natively by the host. |
| `STATUS_BAR_ITEM`      | `StatusBarItemProvider`   | Reactive compact pills (`Flow<StatusBarItem?>`) in the bottom status bar. |
| `TOOL_WINDOW_PROVIDER` | `EditorToolWindowProvider`| Bottom or side Compose tool windows with `icon`, `order`, `location`, and `observeBadgeCount`. |
| `OVERLAY_PROVIDER`     | `EditorOverlayProvider`   | Floating editor overlays.                                                 |

---

## 4. Priority Resolution Rules

When multiple providers support the same file or project, Cosmic IDE evaluates them in descending priority order:

```text
Priority 500 : User-defined custom language servers (Settings > Extensions > Languages)
Priority 350 : Plugin-provided LSP servers (default for registerLspServer DSL)
Priority 200 : Built-in generic LSP router (LspEditorLanguageProvider)
Priority MIN : Plain-text fallback (EmptyEditorLanguageProvider)
```

---

## 5. Host Services Available to Plugins

Plugins access host capabilities through `context.services`:

| Service Key                                | Interface                  | Capability                                                                               |
|--------------------------------------------|----------------------------|------------------------------------------------------------------------------------------|
| `IdeServices.COMMANDS`                     | `CommandRegistryService`   | Searches, resolves shortcuts, and executes registered `IdeCommand`s.                     |
| `IdeServices.WORKSPACE`                    | `WorkspaceService`         | Reactive `activeProject`/`activeFile`/`openFiles` flows and project-confined file I/O.   |
| `IdeServices.USER_INTERACTION`             | `UserInteractionService`   | Displays snackbar notifications, confirm dialogs, input prompts, and quick-pick sheets.  |
| `IdeServices.TERMINAL`                     | `TerminalHostService`      | Opens named interactive PTY terminal tabs in the editor.                                 |
| `IdeServices.DEBUGGER`                     | `EditorDebuggerService`    | Coordinates breakpoints, execution line highlights, and debugger navigation.             |
| `IdeServices.COMMAND_EXECUTION`            | `CommandExecutionService`  | Executes non-interactive commands in the Arch userland and streams stdout/stderr chunks. |
| `IdeServices.TOOL_PROCESS`                 | `ToolProcessService`       | Starts long-running tool processes with redirected standard I/O.                         |
| `IdeServices.MCP_CLIENT`                   | `McpClientService`         | Manages external MCP server connections (stdio/HTTP/OAuth 2.1) and invokes their tools/resources/prompts. |
| `IdeServices.MCP_SERVER`                   | `McpServerService`         | Hosts Cosmic IDE's loopback Streamable HTTP MCP server and registers IDE/plugin tools, resources, and prompts. |
| `PluginDiagnosticsService.KEY`             | `PluginDiagnosticsService` | Reads/observes structured plugin logs and fault records.                                 |
| `HostPlatformServices.APPLICATION_CONTEXT` | `android.content.Context`  | Accesses the Android application context (aliased by `AndroidPluginServices`).           |
| `HostPlatformServices.PLUGIN_DIRECTORY`    | `java.io.File`             | Accesses the plugin's private installation directory (aliased by `AndroidPluginServices`).|

### Context-Scoped Features

- **`context.launch { ... }`**: Supervised `CoroutineScope` (`PluginCoroutineScope.KEY`) that cancels all child jobs before registered disposables are cleaned up.
- **`context.events`**: Reactive Kotlin `Flow` event bus (`PluginEvents`) with isolated per-class and per-topic channels; carries typed `WorkspaceEvent`s (`ProjectOpened`, `DocumentOpened`, `DocumentSaved`, `ActiveEditorChanged`, etc.).
- **`context.settings`**: Namespaced key-value store (`plugin_settings_<id>`) supporting `String`, `Boolean`, `Int`, `Long`, `Float`, `Set<String>`, `contains`, `remove`, `clear`, `keys()`, and reactive `Flow` observers.
- **`context.storage`**: Isolated directories (`files/plugin_data/<id>`, `cache/plugin_cache/<id>`) with canonically confined `resolveData(relativePath)` and `resolveCache(relativePath)`.
- **Automatic Disposal**: Every registration helper returns a `Disposable` tracked on the context. Use `CompositeDisposable` / `DisposableScope` to group custom resources cleanly.
