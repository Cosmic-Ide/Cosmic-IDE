# User Guide

Cosmic IDE turns your Android device into a complete software development environment. It combines an intelligent Compose editor, real Linux build tools, Git version control, and an interactive terminal.

---

## 1. First Launch & Setup

On first launch, Cosmic IDE initializes the Linux development userland:

1. **Bootstrap Runtime**: Extracts the base glibc environment (`files/glibc`) from `assets/glibc.tar.zst`.
2. **Terminal Setup**: Launches an interactive setup script that initializes pacman and installs the Arch Linux ARM root (`files/arch`).
3. **Workspace Ready**: Once setup completes, the Projects screen opens.

> [!TIP]
> If packages are ever damaged, reinstall or repair the userland at any time via **Settings > About > Install or repair environment**.

---

## 2. Managing Projects

The Projects home screen displays directories located in `files/projects/`:

- **Open Workspace**: Tap any project card to enter the editor.
- **Add Project**: Create projects using templates from installed plugins or custom project types.
- **Clone Git Repository**: Tap the folder icon and select **Clone Git repository** (HTTPS or SSH supported).
- **Import / Export ZIP**: Import existing project archives or export projects to device storage via Android's document picker.
- **Delete Project**: Remove projects permanently via the card's overflow menu.

---

## 3. Workspace Layout

The editor workspace consists of four main areas:

```text
┌────────────────────────────────────────────────────────┐
│ Top Bar: File Name | Run | Undo | Redo | Options Menu  │
├──────────┬─────────────────────────────────────────────┤
│          │ Center: Open File Tabs                      │
│ Left     │                                             │
│ Drawer:  │ Compose CodeEditor Canvas                   │
│          │ (Tree-sitter AST & LSP Semantic Tokens)     │
│ Project  │                                             │
│ Tree     ├─────────────────────────────────────────────┤
│ Explorer │ Bottom Tool Window:                         │
│          │ Resizable PTY Tabs (Sync, Builds, Terminal) │
└──────────┴─────────────────────────────────────────────┘
```

- **Project Explorer**: Open the left drawer to create, rename, delete, or open files with external apps.
- **Tabs & Autosave**: Each open tab maintains its own `EditorState` and LSP document session. Changes save automatically to disk as you type.
- **Options Menu**: Access Git, Find & Replace, document statistics, line jumping, and code formatting.
- **Run Button**: Triggers the active project's run command (or Gradle `run` task) in the bottom tool window.

### Editor themes

Open **Settings > Code editor** to choose Auto, a built-in theme, or an imported theme. **Custom color theme** imports a `.tmTheme` XML plist, TextMate JSON, or VS Code Color Theme JSON file; it validates the file, copies it into app-private storage, adds it to **Syntax theme**, and selects it. Use **Remove** on that row to delete the selected imported theme and return to Auto. Imported scope colors also apply to Tree-sitter and LSP semantic highlighting.

---

## 4. Building and Running

The bottom tool window runs build commands inside interactive pseudo-terminals:
- **Sync Tab**: Automatically synchronizes project models. Uses `./gradlew` if present, or the first matching plugin `SYNC` command.
- **Tool-Window Tabs**: Each launched build task, project command, or shell session opens in a separate tab with ANSI color support, interactive input, and Ctrl+C job control.

---

## 5. Built-in Git Interface

Cosmic IDE includes a full-screen Git client accessible via the editor options menu or Home project cards:
- **Changes**: View working tree diffs, stage files, write commit messages, and execute Pull/Push.
- **Branches & Remotes**: Switch local branches, create new branches, and manage remote URLs.
- **History**: Inspect commit history logs with hashes, timestamps, and messages.
- **Settings**: Configure author name, email, and default branch names.

If `git` is not installed, Cosmic prompts to install it via `pacman -S --needed git`.

---

## 6. Language Servers & Compilers

Install compilers and language servers directly using `pacman` in the terminal:

```sh
# Rust development
pacman -S rust rust-analyzer

# Java development
pacman -S jdk17-openjdk

# Python development
pacman -S python pyright
```

Connect installed servers in **Settings > Extensions > Languages** by specifying the file extension (e.g. `rs`) and starter command (e.g. `exec rust-analyzer`).
