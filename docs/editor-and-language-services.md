# Editor and language services

## Purpose

The editor has one routing layer for built-in and plugin-provided language behavior. The UI does not
select Java, Kotlin, or custom servers itself; it asks registered providers to configure the
current file.

```text
file -> EditorLanguageRouter -> EditorLanguageProvider
                                  -> LspServerProvider -> LSP process
                                  -> non-LSP language support
                                  -> plain-text fallback

format request -> EditorFormatterProvider
```

The contracts live in `:ide-api`. Sora and the process implementation remain app details.
See [Plugin architecture](plugin-architecture.md) for registration and enablement.

## Routing contracts

| Contract                  | Purpose                                                                                                       |
|---------------------------|---------------------------------------------------------------------------------------------------------------|
| `EditorLanguageProvider`  | Configures Sora for a file. Use directly only for behavior that does not fit the standard LSP adapter.        |
| `LspServerProvider`       | Supplies a data-only server definition and connection factory. This is the normal language integration point. |
| `EditorFormatterProvider` | Returns replacement text for a document or range. Formatting is independent of language-provider selection.   |

Providers are evaluated by descending priority. A failed provider is logged and skipped; the router
stops at the first successful provider. The built-in generic LSP provider delegates to the first
matching LSP server provider, and the final provider installs `EmptyLanguage`.

`supports` is called during routing, so it must be fast and side-effect free. Start processes only
from the connection factory.

## LSP boundary

`LspServerDefinition` describes the server identity, supported extensions, connection factory,
optional bundled TextMate scope or linked TextMate grammar, initialization data, feature switches,
and timeout. It intentionally does not expose Sora classes.

The connection exposes server stdin, server stdout, startup, close, and liveness. Stderr is not part
of the LSP stream and must be drained separately by the provider. Anything written to stdout other
than `Content-Length`-framed LSP messages corrupts the session.

The app adapter owns the `LspProject`/`LspEditor`, attaches the `CodeEditor` for the current
session, connects on an IO coroutine, and sends post-initialization configuration. Incoming-frame
tracing can include source text and should be enabled only for diagnostics.

## Built-in servers

| Files                            | Process                                 |
|----------------------------------|-----------------------------------------|
| `.java`                          | Eclipse JDT LS through the selected JDK |
| `.kt`                            | `files/kotlin-lsp/bin/intellij-server`  |
| `.scala`, `.sc`, `.sbt`, `.mill` | `files/scala/bin/metals`                |

All launches use `ProcessExecutor`, inheriting the canonical glibc/JDK environment described
in [Process execution and terminal](process-execution-and-terminal.md).

The app adapter owns one language-server wrapper per provider and project. Every matching document,
including documents with different extensions declared by the same definition, attaches to that
wrapper. The wrapper starts one process on the first connection, keeps it alive while any editor is
attached, and closes it after the final editor disconnects. Providers must return a fresh connection
from their factory rather than caching processes themselves.

Each open text tab retains its own `CodeEditor` and LSP document session. Tab switches exchange the
visible session without replacing text or disconnecting the server. This preserves cursor,
selection, scroll, folding, and undo history while keeping all documents attached to the shared
server.

## Custom servers

Custom entries have higher priority than bundled providers and start with:

```text
bash -c <starter code>
```

The working directory is the project root, with `COSMIC_PROJECT_ROOT`, `COSMIC_FILE`, and `BASH_ENV`
set. `BASH_ENV` points to Cosmic's non-interactive Bash environment file. Starter code is executable
configuration with the app's permissions. Review it before importing from a project or third party.
Use `exec` for the final server command so closing the connection terminates the real process rather
than its shell parent.

Each entry may also carry one TextMate grammar link. Accepted sources: direct HTTP (S) URLs, Android
`content://` document URIs, `file://` URIs, and absolute paths. JSON, XML/plist, and YAML grammars
are detected from content; the grammar's own `scopeName` is used. The source is limited to 5 MB and
loaded on the IO dispatcher.

HTTPS sources use a URL-keyed cache under `cacheDir/textmate-grammar-cache`. A valid cached grammar
is reused for seven days. On expiry, the app downloads a candidate and replaces the cache atomically
only after TextMate accepts it. Network errors or invalid refreshed content fall back to the last
valid stale copy. Changing the link selects a different cache key immediately. Local files and
document URIs are read directly so edits are visible the next time the language is configured.

The store permits at most one enabled custom server per normalized file extension. Enabling or
saving an entry disables other custom entries for that extension. Legacy preference data containing
duplicates is normalized when read. The generic LSP router still selects only the highest-priority
matching provider across built-in and plugin providers.

## Editor session behavior

`EditorViewModel` caches each open document and writes active edits to disk immediately; this is an
autosave model, not a long-lived dirty buffer model.

Each open tab owns its `EditorTabSession`, which manages its `CodeEditor` instance and LSP document
session. Diagnostics and state remain confined to the relevant file.

Bundled TextMate language metadata comes from `assets/textmate/languages.json`. A server may request
a packaged grammar scope or provide a linked grammar. If neither is present, or a linked grammar
fails to load without a valid cache, its wrapper uses plain highlighting while allowing the LSP to
connect.

## Semantic highlighting

LSP integration supports semantic tokens (`textDocument/semanticTokens/full`) implemented in the
`:editor-lsp-semantic` module:

- `LspSemanticLanguage` operates standalone or wraps any base analyzer, completely decoupled from
  TextMate or tm4e dependencies.
- `LspSemanticTokensCoordinator` checks server capabilities on connect, queries semantic tokens safely
  via the underlying server's `TextDocumentService`, and debounces document edits.
- `SemanticTokensDecoder` decodes LSP 3.16+ delta-encoded 5-tuples and delta edits into line-indexed
  tokens.
- `SemanticColorMapper` maps token types and modifiers (e.g. `class`, `variable.readonly`,
  `parameter`, `deprecated`, `static`, `declaration`) directly to Sora's native `EditorColorScheme`
  IDs with cached $O(1)$ style resolution. No regex or TextMate grammar parsing overhead.
- `FastSpanBuilder` constructs contiguous, non-overlapping Sora `Span`s linearly in a single $O(N)$
  pass directly from decoded semantic tokens.
- `SpanMerger` optionally merges base syntax spans with semantic tokens on a line-by-line basis when
  a base analyzer is present, enriching identifiers with compiler-accurate semantics.

## Formatting status

The formatter router filters disabled providers, calls matching providers by priority, logs
failures, and applies the first successful result. Provider results are text values; providers
should not mutate or retain the editor.

Built-in Java and Kotlin formatters have been removed from the core registry. Formatting support
must be contributed by plugins.

## Adding language support

For a stdio server:

1. Implement `LspServerProvider` with a stable id and a cheap extension check.
2. Return a definition that starts the process lazily through `ProcessExecutor`.
3. Keep stdout protocol-only and drain stderr continuously.
4. Close streams and the process through the connection lifecycle.
5. Add a TextMate scope when the grammar is packaged, or a `textMateGrammarLink` when the source is
   external.
6. Test two files at once, project switching, disable/enable, startup failure, and timeout.

Use `EditorLanguageProvider` directly only when the standard LSP adapter is insufficient.

## Editor Features

### Code Minimap

The editor supports a visual code minimap sidebar rendered alongside the main Sora editor viewport.
Toggle it in **Settings > Code Editor > Show Minimap** (stored as the `minimap` boolean preference).

### Symbol Navigation & LSP Actions

Long-clicking on any code identifier symbol when a language server is connected opens an anchored,
scrollable Material 3 symbol actions popup in an IDE-like context menu layout. The popup queries the
language server directly and renders only available actions in a single flat list:

- **Go to Definition / Declaration / Implementation / Type Definition** — jump directly when a
  single
  target is found, or expand into a submenu-style list of locations when there are multiple.
- **Find Usages** — collapsed submenu listing all references by file, line, and column with a
  preview.
- **Refactorings & Fixes** — quick fixes and refactorings from `textDocument/codeAction` appear as
  first-class menu items alongside navigation.
- **Rename** — inline rename input with atomic workspace edit.
- **Select Word** — native word selection fallback.

Tapping any target navigates to that location immediately, dispatching across open tabs and files
seamlessly via `EditorNavigationCoordinator`. Only sections with real results are displayed.
Navigation
results are collapsed by destination (file, line, and column) in priority order, so a declaration,
type
definition, implementation, or reference that resolves to the same place as a definition is not
repeated.
Quick documentation is provided by the existing hover UI; the long-press menu stays focused on
navigation,
refactoring, and editor actions. Opening the popup disables the hover and signature-help windows
(not
merely hiding them once), keeping only one LSP surface visible at a time. The popup stays
non-focusable
so the editor keeps the soft keyboard; it takes focus only while the inline rename field is active.
User scrolling closes the popup, while layout-driven scroll events do not.

### Symbol Information & Hover Card

Hovering or inspecting symbol documentation uses an optimized Compose-based `HoverLayout`:
- Normalizes server responses (`LspHoverFormatter`), converting legacy HTML Javadoc fragments (`<pre><code>`, `<code>`, `{@code}`) and entities into clean Markdown code blocks.
- Renders code blocks inside styled Material 3 containers (`surfaceContainerHighest`) with rounded corners, language badges, a 1-tap copy action, horizontal scrolling (`softWrap = false`), and keyword/type syntax highlighting (`LspMarkdownComponents`).
- Respects the editor's configured typeface (`codeTypeface`) for both fenced code snippets and inline code symbols.
- Displays target location rows with formatted code preview snippets and line/column badges.

### Theme System

Editor syntax themes are provided via `EditorThemeProvider` implementations registered at
`EditorExtensionPoints.THEME_PROVIDER`. Core prebuilt themes include One Dark, Nord, Dracula, and
Monokai (with Solarized Dark/Light available via plugin). Users can choose a specific theme or set
`Auto` to follow system dark mode in **Settings > Code Editor > Theme**.

### Find & Replace

An inline Find & Replace bar can be toggled from the editor toolbar options menu or keyboard
shortcut. It supports string matching, match navigation, case sensitivity, and single or batch
replacement directly within the active document cache.

### Background Process Protection

Long-running background LSP operations and terminal tasks are protected from OS process termination
by `KeepAliveService`, a foreground service that maintains application runtime state while Cosmic
IDE is minimized or performing heavy background processing.

## Failure clues

| Symptom                           | Check first                                                                                        |
|-----------------------------------|----------------------------------------------------------------------------------------------------|
| Supported file remains plain text | provider enablement, extension match, priority, and `supports` failures                            |
| Editor stays non-editable         | connection timeout/failure recovery in the app adapter                                             |
| LSP parse errors                  | server logs or stderr reaching stdout                                                              |
| Server restarts on tab changes    | shared-process ownership and connection close behavior                                             |
| Custom server survives close      | starter did not `exec` its final command                                                           |
| Linked grammar is not highlighted | URL is not a raw file, document permission expired, file exceeds 5 MB, or grammar is malformed     |
| HTTPS grammar does not update yet | valid cache is younger than seven days; change the URL or clear app cache for an immediate refetch |
| Format command changes nothing    | selected provider may not be configured for the current file extension                             |