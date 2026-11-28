# Cosmic IDE Documentation

This directory contains technical documentation for developing, extending, and using Cosmic IDE.

## Using the IDE

| Document | Scope |
|----------|-------|
| [User Guide](user-guide.md) | Workspace layout, Git workflows, building/running in tool windows, and pacman packages |
| [Settings Reference](settings-reference.md) | Editor typography, toggles, custom language servers, and custom project templates |

## Architecture & Internals

| Document | Scope |
|----------|-------|
| [Codebase Architecture](codebase-architecture.md) | High-level system design: ART vs. glibc boundaries, module matrix, and startup flow |
| [Editor & Language Services](editor-and-language-services.md) | Compose `CodeEditor`, `TextBuffer`, span priority ordering, Tree-sitter, and LSP coordinator |
| [Process Execution & Arch Runtime](process-execution-and-terminal.md) | Subprocess execution, login shell environment, JNI PTY, and `:core:terminal` Compose integration |
| [glibc Runtime & Compatibility Shims](glibc-runtime-and-shims.md) | Deep technical breakdown of `libld_linux.so`, `libstatic_loader.so`, and `libpath_redirect.so` |
| [Storage Architecture](storage-architecture.md) | Sandboxed storage layout, directory ownership, path redirection mappings, and backup rules |
| [Security & Permissions](data-permissions-and-security.md) | Android permissions, sandboxing model, protocol isolation, and trust boundaries |

## Extension System

| Document | Scope |
|----------|-------|
| [Plugin Architecture](plugin-architecture.md) | Extension points catalog, priority rules, dynamic classloading, and context services |
| [Plugin Development Guide](plugin-development-guide.md) | End-to-end tutorial with complete Gradle and Kotlin code examples for building plugins |
| [Building & Contributing](development-guide.md) | Toolchain prerequisites, Gradle commands, CI workflows, and native artifact generation |
