# Settings Reference

This document details the configuration options available under **Settings** in Cosmic IDE.

---

## 1. Code Editor

Access via **Settings > Code editor**. Controls appearance, typography, and editing behaviors.

### Theme & Typography

| Option | Key | Description |
|--------|-----|-------------|
| **Syntax theme** | `editor_theme` | Selects the editor color theme (Auto, bundled themes, or imported TextMate themes). |
| **Custom color theme** | `editor_theme` | Imports a `.tmTheme` plist, TextMate JSON, or VS Code Color Theme JSON (`*.color-theme.json`) file into app storage, adds it to the theme list, and selects it. "Remove" clears the currently selected imported theme. |
| **Font size** | `font_size` | Slider adjusting text size from 4sp to 32sp (default: 8sp). |
| **Tab size** | `tab_size` | Tab stop width in spaces from 1 to 16 (default: 4). |
| **Editor font** | `editor_font` | Custom font file loaded via the system file picker. "Reset" restores the bundled font. |

### Code Editing Toggles

| Toggle | Key | Effect |
|--------|-----|--------|
| **Sticky scroll** | `sticky_scroll` | Pins enclosing functions, classes, and scopes to the top during scroll. |
| **Use spaces instead of tabs** | `use_spaces` | Inserts space characters when pressing the Tab key. |
| **Font ligatures** | `font_ligatures` | Enables programming font ligatures (e.g., `->`, `!=`, `==`). |
| **Word wrap** | `word_wrap` | Wraps long lines visually without inserting linebreaks. |
| **Show Minimap** | `minimap` | Renders a mini overview map of the file in the right gutter. |
| **Bracket pair auto-completion** | `bracket_pair_autocomplete` | Automatically inserts matching brackets, braces, and quotes. |
| **Fast delete blank lines** | `quick_delete` | Removes entire empty or whitespace-only lines on single backspace. |
| **Line numbers** | `line_numbers` | Toggles display of line numbers in the editor gutter. |
| **Scrollbar** | `scrollbar` | Toggles display of vertical and horizontal scrollbars. |
| **Non-printable characters** | `non_printable_characters` | Renders visual glyphs for whitespace, tabs, and line endings. |
| **Hardware acceleration** | `hardware_acceleration` | Requests GPU acceleration for editor canvas drawing. |

---

## 2. Extensions

Access via **Settings > Extensions**. Manages marketplace plugins and developer definitions.

### Plugins
- Browse, install, update, or uninstall plugins from the marketplace repository.
- Tap the settings gear to customize the repository endpoint (default: `https://plugins.ide.invokevirtual.org/api/plugins`).

### Providers
- Toggles individual registered extension contributions (languages, formatters, project commands, actions) without uninstalling the owner plugin.
- Persisted under `extension_enabled.<id>`.

### Languages (Custom Language Servers)
- Add or edit user-defined Language Server Protocol configurations:
  - **Name**: Display label.
  - **File Types**: Associated extensions without dots (e.g., `rs`, `py`).
  - **Starter Code**: Shell script executed in project root (e.g., `exec rust-analyzer`).
  - **Grammar Link**: Optional TextMate grammar URL or local file path for syntax coloring.

### Projects (Custom Project Types)
- Define custom project workflows without writing an APK plugin:
  - **Name**: Project template name.
  - **Marker Files**: Relative marker paths matching existing projects (e.g., `Cargo.toml`).
  - **Creation Code**: Script run when creating a new project.
  - **Sync / Build / Run Code**: Commands added to editor tool windows and the toolbar Run button.
  - **Additional Commands**: Formatted as `Label :: shell code`.
