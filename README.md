# Cosmic IDE

<div align="center">

### Complete Software Development on Android

Write, build, and run real applications directly on your Android phone, tablet, or desktop setup.

[![Android CI](https://github.com/Cosmic-Ide/Cosmic-IDE/actions/workflows/android.yml/badge.svg)](https://github.com/Cosmic-Ide/Cosmic-IDE/actions/workflows/android.yml)
[![License](https://img.shields.io/github/license/Cosmic-Ide/Cosmic-IDE)](LICENSE)
[![Discord](https://img.shields.io/discord/867985135931383809)](https://discord.gg/46wCMRVAre)

[Latest Release (v3.0.2)](https://github.com/Cosmic-Ide/Cosmic-IDE/releases/latest) · [Nightly](https://nightly.link/Cosmic-Ide/Cosmic-IDE/workflows/android/main/app-arm64-v8a.zip) · [User Guide](docs/user-guide.md) · [Documentation](docs/README.md) · [Discord](https://discord.gg/46wCMRVAre)

</div>

<table>
  <tr>
    <td align="center" width="50%">
      <a href="docs/images/scala-code-completion.jpeg">
        <img src="docs/images/scala-code-completion.jpeg" width="220" alt="Scala code completion in Cosmic IDE">
      </a>
      <br>
      <sub><strong>Code completion powered by LSP</strong></sub>
    </td>
    <td align="center" width="50%">
      <a href="docs/images/scala-gradle-build.jpeg">
        <img src="docs/images/scala-gradle-build.jpeg" width="220" alt="A successful build in the Cosmic IDE terminal">
      </a>
      <br>
      <sub><strong>Integrated build output and task execution</strong></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <a href="docs/images/java-diagnostics-quick-fixes.jpeg">
        <img src="docs/images/java-diagnostics-quick-fixes.jpeg" width="220" alt="Java error diagnostics and quick fixes in Cosmic IDE">
      </a>
      <br>
      <sub><strong>Inline diagnostics and quick fixes</strong></sub>
    </td>
    <td align="center" width="50%">
      <a href="docs/images/java-code-completion.jpeg">
        <img src="docs/images/java-code-completion.jpeg" width="220" alt="Java code completion in Cosmic IDE while an application is running">
      </a>
      <br>
      <sub><strong>Code completion backed by Language Server Protocol</strong></sub>
    </td>
  </tr>
  <tr>
    <td align="center" width="50%">
      <a href="docs/images/java-symbol-information.jpeg">
        <img src="docs/images/java-symbol-information.jpeg" width="220" alt="Java symbol information displayed over the Cosmic IDE editor">
      </a>
      <br>
      <sub><strong>Types and documentation in the editor</strong></sub>
    </td>
    <td align="center" width="50%">
      <a href="docs/images/project-explorer.jpeg">
        <img src="docs/images/project-explorer.jpeg" width="220" alt="A repository open in the Cosmic IDE project explorer">
      </a>
      <br>
      <sub><strong>Touch-friendly project explorer</strong></sub>
    </td>
  </tr>
</table>

## What You Can Do

Cosmic IDE turns your Android device into a Linux-backed development environment, combining a custom Jetpack Compose editor, Language Server Protocol (LSP) support, a modular plugin system, and an interactive Arch Linux ARM terminal.

### Editor & Code Intelligence

- **Custom Jetpack Compose Editor (`:core:editor`)**: Multi-tab editing with autosave, sticky scroll, Tree-sitter AST syntax highlighting, code minimap, inline Find & Replace, bracket auto-completion, and custom font support.
- **Full LSP Integration**: Real-time diagnostics, autocomplete, quick fixes, hover/type inspection, signature help, go-to-definition, document highlights, document links, color decorators, code lenses, formatting, and semantic tokens.
- **Navigation & Search Workflows**: Built-in Command Palette, Problems panel, and project-wide text search.
- **Themes & Grammars**: Built-in syntax themes plus import support for `.tmTheme`, TextMate JSON, and VS Code Color Theme JSON files, as well as custom TextMate and Tree-sitter grammars.
- **Side-by-Side Previews**: Live previews for Markdown (rich inline rendering via `:core:markdown`), HTML, and images alongside your source code.

### Linux Runtime, Builds & Terminal

- **Arch Linux ARM Userland**: Runs real compilers, SDKs, language servers, and developer tools via the app's glibc compatibility layer with `pacman` package management.
- **Built-in Terminal (`:core:terminal`)**: Interactive PTY tabs with ANSI color support, job control, and resizable bottom tool windows for Sync, build logs, project tasks, and shell sessions.
- **Background Task Protection**: Foreground service keeps builds, long-running processes, and local servers alive without OS process termination.
- **Custom Project Types & Storage**: Define custom shell-based project templates and sync/build/run commands, import/export ZIP archives, and access project files via Android's Storage Access Framework (`DocumentsProvider`).

### Extensibility, Marketplace & MCP

- **Plugin System & Marketplace**: Discover, install, update, uninstall, and reinstall plugins from the extensions marketplace (including license-key installs and `cosmic://` deep links). Plugins can contribute languages, build systems, project templates, VCS screens, editor commands, status bar items, tool windows, and schema-driven settings UI.
- **Model Context Protocol (MCP)**: Built-in IDE MCP server and client support (local HTTP/Streamable HTTP and stdio transports with OAuth management) so external or plugin-provided tools can interact with the workspace.

---

## Languages, Build Tools & Optional Plugins

Core language support and the custom stdio LSP runner are built in. Most additional ecosystems, debuggers, version control UIs, and AI tooling are provided as **optional installable plugins** via the marketplace (and require their corresponding `pacman` packages or tools inside the Arch Linux ARM environment):

| Category                    | Available Integrations (Built-in / Optional Marketplace Plugins)                                                     |
|-----------------------------|----------------------------------------------------------------------------------------------------------------------|
| **Built-in Core**           | Java/Kotlin project & LSP paths, custom stdio Language Server definitions, custom shell project types, Markdown/HTML/image previews, IDE MCP server |
| **JVM & Android**           | Java, Kotlin, Scala, Gradle, Maven, Ant, Android                                                                     |
| **System & Native**         | C/C++ (`clangd`), Rust (`rust-analyzer`), Go, Zig, Swift, Gleam, CMake                                               |
| **Scripting, Web & Mobile** | Python (`pyright`), Lua (`LuaLS`), Web, Vue, Bun, Dart, Flutter, JSON, Markdown, HTTP Client                         |
| **Tools & Workflows**       | Git UI (`git-support`), Diff viewer, Debugging (`dap-support`), VNC viewer, AI Agent (`ai-agent-support`)            |

> Plugin availability and capabilities depend on the external marketplace catalog and installed userland packages.

---

## Requirements

- **Architecture**: `arm64-v8a` Android device (universal APK generation is disabled).
- **Android Version**: Android 9.0 (API 28) or newer.
- **Storage**: At least **4 GB of free storage** before setup to accommodate the Arch Linux ARM userland, SDKs, language servers, and build caches.

## Quick Start

1. **Download**: Get the [latest release APK](https://github.com/Cosmic-Ide/Cosmic-IDE/releases/latest) (or the [nightly build](https://nightly.link/Cosmic-Ide/Cosmic-IDE/workflows/android/main/app-arm64-v8a.zip) for unreleased changes).
2. **Setup**: Follow the initial setup to extract the glibc runtime and bootstrap the Arch Linux ARM userland.
3. **Install Extensions**: Open **Settings → Extensions** to install optional plugins (such as Git, Gradle, Python, Rust, or AI Agent support).
4. **Start Coding**: Create a new project, import a ZIP archive, or open local files.

For detailed instructions and tips, see the [User Guide](docs/user-guide.md).

---

## Documentation

Browse the full [Documentation Hub](docs/README.md) or jump straight to a guide:

- **[User Guide](docs/user-guide.md)**: Workspace overview, builds, terminal, and `pacman` packages.
- **[Settings Reference](docs/settings-reference.md)**: Themes, fonts, custom language servers, and project templates.
- **[Editor & Language Services](docs/editor-and-language-services.md)**: Compose editor internals, Tree-sitter, and LSP coordination.
- **[Plugin Architecture](docs/plugin-architecture.md)**: Extension points, classloading, and context services.
- **[Plugin Development Guide](docs/plugin-development-guide.md)**: Building and packaging custom plugins.
- **[Codebase Architecture](docs/codebase-architecture.md)**: Module boundaries, ART vs. glibc runtime, and startup flow.
- **[Process Execution & Terminal](docs/process-execution-and-terminal.md)**: Subprocess execution, PTY JNI, and shell environment.
- **[glibc Runtime & Shims](docs/glibc-runtime-and-shims.md)**: Compatibility loader and path redirection details.
- **[Storage Architecture](docs/storage-architecture.md)**: App-private storage layout and path mappings.
- **[Security & Permissions](docs/data-permissions-and-security.md)**: Permissions, sandboxing, and trust boundaries.
- **[Development Guide](docs/development-guide.md)**: Building Cosmic IDE from source and generating native artifacts.

---

## Support the Project

Cosmic IDE is free and open source under GPLv3. If you find it useful, consider supporting its development.

<p align="center">
  <a href="https://invokevirtual.org/sponsor">
    <img src="docs/images/sponsor-button.svg" width="196" height="40" alt="Sponsor Cosmic IDE">
  </a>
</p>

## License

Cosmic IDE is licensed under the [GNU General Public License v3.0](LICENSE).

Cosmic IDE core and all official plugins in [Cosmic-Ide/plugins-repo](https://github.com/Cosmic-Ide/plugins-repo) are 100% free and open source under the GNU General Public License v3.0 and will remain freely available without paywalls. The license-key install flow in **Settings → Extensions** is solely an optional mechanism for users installing third-party or private/internal extensions from external sources.
