# Editor and Language Services

Cosmic IDE features an in-house Jetpack Compose editor stack decoupled from third-party editor
engines. It is architected across four focused core modules under `core/`:

```text
┌────────────────────────────────────────────────────────────────────────┐
│                        :core:editor                                    │
│  - Compose CodeEditor Canvas          - EditorState & TextBuffer       │
│  - LineMetrics 2D virtualization       - SpanManager bucketed spans    │
│  - TextMate regex grammar engine       - Native folding & gestures     │
└───────────────────────────────────▲────────────────────────────────────┘
                                    │ wraps / renders spans
┌───────────────────────────────────┴────────────────────────────────────┐
│                        :core:editor-lsp                                │
│  - LspCodeEditor & Coordinator        - LspSemanticTokensAdapter       │
│  - Diagnostics, Hovers, Inlay hints   - Completion, Signature help     │
│  - StandardLanguageServerClient       - LSP4J adapters & protocol      │
└──────────────────────▲──────────────────────────────────▲──────────────┘
                       │ syntax AST                       │ Markdown docs
┌──────────────────────┴───────────────┐ ┌────────────────┴──────────────┐
│       :core:editor-treesitter        │ │        :core:markdown         │
│  - Incremental AST tree-sitter parse │ │  - CommonMark AST parser      │
│  - ktreesitter grammar queries       │ │  - Compose MarkdownView       │
└──────────────────────────────────────┘ └───────────────────────────────┘
```

---

## 1. Core Editor (`:core:editor`)

The editor UI is built natively in Compose. It manages touch gestures, IME keyboard bridges, smooth
2D fling scrolling, and virtualized canvas painting.

### State & Buffer Architecture

- **`TextBuffer`**: Line-indexed text model with `StringBuilder` lines for $O(1)$ line access and
  efficient text mutations without copying entire file strings.
- **`EditorState`**: Central observable holder passed to composables. Manages cursor positions,
  selections, scroll offsets, zoom levels, folding state (`FoldingModel`), and text spans
  (`SpanManager`).
- **`LineMetrics`**: Computes visible viewport ranges based on scroll offsets, line heights,
  character widths, and folded sections, rendering only lines visible on screen.

### Span Manager & Highlight Priority Hierarchy

Visual decorations (syntax colors, squiggles, backgrounds) are registered in `SpanManager`. Spans
are bucketed per line and composited using strict priority ordering:

```text
Priority 100 : Diagnostic squiggles (Errors: red wavy, Warnings: amber wavy)
Priority 75  : Document highlights (Read/write symbol occurrences under cursor)
Priority 50  : LSP Semantic Tokens (Fine-grained type/parameter/field semantic tokens)
Priority 40  : Base Syntax Highlighting (Tree-sitter AST queries or TextMate grammar)
```

Higher priority spans override overlapping lower priority styles, ensuring diagnostics and compiler
feedback remain legible over syntax tokens.

### User-provided color themes

**Settings > Code editor > Custom color theme** imports a standard `.tmTheme` XML plist, a TextMate
JSON theme, or a VS Code Color Theme JSON file (`*.color-theme.json`). VS Code themes are read from
their `colors`, `tokenColors`, and `semanticTokenColors` sections; JSON comments and trailing commas
are accepted, and VS Code's `#RRGGBBAA` alpha notation is converted correctly. Relative `tokenColors`
file references and included themes are not resolved, so import a self-contained JSON file.

Imported files are validated, copied into app-private storage, and selected through **Syntax theme**.
The parsed colors set the editor background, foreground, gutter, selection, caret, line highlight,
indent guides, and bracket matching; scope rules drive syntax styles through longest-prefix TextMate
scope matching. Tree-sitter captures and LSP semantic token types are translated to equivalent
TextMate scopes before lookup, so imported themes color both AST-based and semantic highlighting.

### Composable Usage

```kotlin
val state = remember { EditorState(initialText = "fun main() {\n    println(\"Hello\")\n}") }

CodeEditor(
    state = state,
    modifier = Modifier.fillMaxSize(),
    theme = EditorTheme.CosmicDark,
    options = CodeEditorOptions(
        fontSize = 14.sp,
        tabSize = 4,
        showLineNumbers = true,
        wordWrap = false
    ),
    onCursorChange = { position ->
        println("Cursor at line ${position.line}, column ${position.column}")
    }
)
```

---

## 2. LSP Integration (`:core:editor-lsp`)

`:core:editor-lsp` bridges the LSP protocol to `:core:editor` via standard LSP4J data types.

### `LspCodeEditor` & `LspEditorCoordinator`

`LspCodeEditor` wraps `CodeEditor`, attaching overlay popups (`CompletionPopup`, `HoverDocPopup`,
`SignatureHelpPopup`, `CodeActionPopup`) and synchronizing document state with an
`LspEditorCoordinator`:

```kotlin
@Composable
fun DocumentEditor(
    state: EditorState,
    client: LspServerClient,
    fileUri: String,
    languageId: String
) {
    val coordinator = remember(fileUri, client) {
        LspEditorCoordinator(
            serverClient = client,
            state = state,
            documentUri = fileUri,
            languageId = languageId
        )
    }

    LspCodeEditor(
        state = state,
        coordinator = coordinator,
        modifier = Modifier.fillMaxSize(),
        theme = EditorTheme.CosmicDark
    )
}
```

### Protocol Features & Adapters

| LSP Feature         | Adapter / Handler          | How it affects EditorState                                                                                             |
|---------------------|----------------------------|------------------------------------------------------------------------------------------------------------------------|
| **Semantic Tokens** | `LspSemanticTokensAdapter` | Queries `textDocument/semanticTokens/full`, maps token types/modifiers to theme colors, and adds spans at Priority 50. |
| **Diagnostics**     | `DiagnosticManager`        | Receives `textDocument/publishDiagnostics` and paints squiggles at Priority 100 with tooltip data.                     |
| **Hover**           | `HoverDocPopup`            | Queries `textDocument/hover`, parses markdown content via `:core:markdown`, and renders popup near touch target.       |
| **Completions**     | `CompletionManager`        | Queries `textDocument/completion`, renders suggestions popup, and handles snippet tab-stops.                           |
| **Inlay Hints**     | `InlayHintManager`         | Displays inline type annotations and parameter names without modifying buffer text.                                    |
| **Code Actions**    | `CodeActionPopup`          | Presents quick-fixes on diagnostic taps and applies `WorkspaceEdit` changes across files.                              |

---

## 3. Real-Time Tree-sitter Syntax Highlighting (`:core:editor-treesitter`)

Tree-sitter provides real-time, error-resilient AST syntax highlighting via native JNI wrappers
(`ktreesitter`).

### How It Works

1. **Attachment**: When a file is loaded into `CustomComposeEditorContent`, it calls:
   ```kotlin
   val highlighter = state.attachTreeSitterForFile(file.name, theme)
       ?: state.attachTreeSitter(languageIdFromExtension(file.extension), theme)
   ```
2. **Incremental Parse**: On every text edit in `TextBuffer`, Tree-sitter updates its syntax tree
   incrementally in milliseconds rather than reparsing from scratch.
3. **Query Execution**: Highlight queries (defined via S-expressions like
   `(function_declarator declarator: (identifier) @function)`) are matched against the tree.
4. **Theme Mapping**: Captured tokens are mapped to `EditorTheme` color properties and added as
   spans at Priority 40.

---

## 4. Markdown Previews & Documentation (`:core:markdown`)

`:core:markdown` is an in-house CommonMark parser and Compose renderer:

- **`MarkdownView`**: Compose composable rendering headings, code blocks, tables, blockquotes, task
  lists, and inline links.
- **LSP Integration**: Used directly by `HoverDocPopup` and `SignatureHelpPopup` to render rich
  markdown documentation returned by language servers without needing an Android `WebView`.
- **Side-by-Side Preview**: Powers the live Markdown preview tab in the editor.

---

## 5. Session Management & Process Isolation (`:app`)

`LspSessionManager` in `:app` manages Language Server subprocesses:

```text
EditorScreen (Tab 1: Foo.kt) ────┐
                                  ├──► LspSessionManager ──► LspSession ──► [Server Subprocess]
EditorScreen (Tab 2: Bar.kt) ────┘         (Shared per Project)                (e.g., rust-analyzer)
```

- **Per-Project Sharing**: All open tabs in a project matching a server definition share the same
  `LspSession`.
- **Reference Counting**: The server starts when the first document opens and shuts down when the
  last document closes.
- **Protocol Framing**: Communication uses standard `Content-Length` headers over stdin/stdout.
  Server stderr is streamed on a daemon background thread directly to `LspLogStore`, preventing
  stderr contamination from breaking JSON-RPC framing.

---

## 6. Registering Custom Language Servers

Users can register custom stdio language servers under **Settings > Extensions > Languages**:

| Field            | Example                     | Purpose                                              |
|------------------|-----------------------------|------------------------------------------------------|
| **Name**         | `Rust Analyzer`             | Display label in status messages.                    |
| **File Types**   | `rs`                        | Associated extensions (comma- or space-separated).   |
| **Starter Code** | `exec rust-analyzer`        | Bash script run in project root to start the server. |
| **Grammar Link** | `https://...` or local path | Optional syntax grammar link.                        |

Starter code runs as `bash -i -c "<starter code>"` with:

- `COSMIC_PROJECT_ROOT`: Absolute project directory path.
- `COSMIC_FILE`: Triggering file path.
- `APP_FILES_DIR`: Path to the Arch Linux userland root (`files/arch`).

Always use `exec` in starter scripts so signals cleanly terminate the server subprocess rather than
the intermediate shell.
