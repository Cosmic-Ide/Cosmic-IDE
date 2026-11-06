# Codebase architecture

## System shape

Cosmic IDE is an Android modular monolith with two process boundaries:

```text
Android app
  +-- editor, UI, project state, and plugins
  +-- glibc process runner
       +-- JDKs, compilers, shells, and language servers
```

The editor and plugin host run in ART. Desktop-oriented tools run as glibc Linux/aarch64
subprocesses.

## Module boundaries

| Module                 | Owns                                                                                          |
|------------------------|-----------------------------------------------------------------------------------------------|
| `:app`                 | Material 3 Expressive Compose UI, editor, built-in extensions, toolchain setup, Gradle client |
| `:exec`                | The only supported way to launch GNU/Linux tools, with plain-process and PTY transports       |
| `:plugin-api`          | Stable plugin lifecycle, registry, service, and descriptor contracts                          |
| `:ide-api`             | Editor, theme, preview, action, plugin screen, settings UI, formatter, and LSP contracts      |
| `:editor-lsp-semantic` | LSP semantic tokens decoding, TextMate theme mapping, and Sora Editor span enhancement         |
| `:plugin-runtime`      | Android plugin discovery, dex loading, activation, and cleanup                                |
| project/model logic    | Serializable `Project` and `Language` model (integrated)                                              |
| JDK management       | Foojay JDK discovery and download metadata (integrated)                                         |
| `:common`, `:util`     | Shared preferences/data types and low-level filesystem/archive helpers                        |

Plugin-facing code must depend on `:plugin-api` and `:ide-api`, not `:app` or `:plugin-runtime`.
External-process callers must use `:exec`; direct `ProcessBuilder` calls omit the glibc
compatibility environment.

`:app` is being reduced to the application composition root through buildable, behavior-preserving
steps. The target dependency rules and extraction sequence are tracked
in [App module refactoring](app-module-refactoring.md).

## Startup

`PreferencesInitializer` establishes persistent external storage through `FileUtil` and initializes
preferences. `App.onCreate` then loads TextMate assets, runtime hooks, and the plugin host. Built-in
editor extensions are registered before installed plugins so both use the same registries and
selection rules. `MainActivity` creates the activity-scoped `AppContainer`, which owns the concrete
repositories, project creator, ViewModel factory, and project-session adapter supplied to Compose.
Screens consume those contracts through `LocalAppContainer`; Android/global implementations remain
at the composition boundary.

Navigation chooses the first missing capability:

```text
glibc runtime -> selected JDK -> bundled language servers -> home
```

Leaving all project-related screens cleans up project-scoped resources.

## Storage ownership

| Location                                         | Contents                                                                                                            |
|--------------------------------------------------|---------------------------------------------------------------------------------------------------------------------|
| `files/glibc`                                    | Deployed glibc runtime and its home directory                                                                       |
| `files/jdks`                                     | Installed JDK distributions                                                                                         |
| `files/kotlin-lsp`, `files/jdtls`, `files/scala` | Language-server installations                                                                                       |
| `files/Android/sdk`                              | Optional Android SDK                                                                                                |
| `cacheDir`                                       | Resolver files, language-server workspaces, downloads, Java temp files, and validated HTTPS TextMate grammar copies |
| app-specific external files                      | User projects, plugins, and persistent IDE data managed by `FileUtil`                                               |

## Main ownership rules

- `EditorViewModel` owns open documents and saves; editor providers own language configuration; LSP
  providers own server creation.
- `CosmicPluginHost` owns the extension registry. Context facades map legacy CORE ownership to the
  plugin, reject foreign mutations, and track identity-token registrations. The default registry
  indexes by point id and caches immutable type-filtered ordered snapshots; mutations expose an
  optional revision without changing legacy interfaces.
- `:plugin-runtime` owns the per-runtime owned-service hub and context-local live host overlays.
  Installed contexts no longer copy host service maps. Optional `OwnedServices` contracts in
  `:plugin-api` expose duplicate-rejecting publication and withdrawal-aware leases/flows. Visibility
  covers self and direct version-compatible declared dependencies, not transitive dependencies or
  implementation classes. Context close invalidates owned services before resource disposal; raw
  instances and legacy extension sessions are not revocable. The legacy public host map remains
  mutable and uncached, with no observation guarantee.
- `LinuxProcessRunner` owns the glibc environment and command wrapping for every external tool.
- Project screens request command contributions and cleanup through `ProjectSessionServices`.
- HTTPS TextMate grammar cache entries are URL-keyed, parser-validated before replacement, and
  refreshed after seven days. Cache storage is disposable; user configuration remains in
  preferences.

## Generated runtime artifacts

The sources alone do not determine runtime behavior. Changes must regenerate the relevant packaged
artifact:

| Artifact                                | Producer                 |
|-----------------------------------------|--------------------------|
| `assets/glibc.tar.zst`                  | `scripts/build-glibc.sh` |
| `jniLibs/arm64-v8a/libpath_redirect.so` | `scripts/build-shims.sh` |

## Detailed references

- [glibc runtime and shims](glibc-runtime-and-shims.md)
- [Application UI and project lifecycle](app-ui-and-project-lifecycle.md)
- [Process execution and terminal](process-execution-and-terminal.md)
- [Editor and language services](editor-and-language-services.md)
- [Plugin architecture](plugin-architecture.md)