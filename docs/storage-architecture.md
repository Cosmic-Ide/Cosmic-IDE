# Storage Architecture

Cosmic IDE manages all persistent files, user workspaces, plugin data, and the Arch Linux userland within the Android application's sandboxed storage.

```text
context.filesDir/ (chmod 0700)
├── arch/                     # Pacman-managed Arch Linux ARM userland
│   ├── home/                 # User home directory ($HOME) & dotfiles
│   ├── usr/                  # Linux binaries, headers, and libraries
│   ├── etc/                  # Pacman repos, resolv.conf, passwd, group
│   └── tmp/                  # Writable /tmp redirected by shims
├── glibc/                    # Bootstrap runtime (unpacked from assets/glibc.tar.zst)
├── projects/                 # User project workspaces (FileUtil.projectDir)
├── plugins/                  # Installed plugin APKs, JARs, and plugin.json manifests
└── plugin_data/<plugin-id>/  # Namespaced persistent storage per plugin
context.cacheDir/
├── textmate-grammar-cache/   # Cached remote TextMate grammars (SHA-256 hashed, 7-day TTL)
└── plugin_cache/<plugin-id>/ # Namespaced disposable cache per plugin
shared_prefs/
└── *.xml                     # Application settings & namespaced plugin_settings_<id>
```

---

## 1. Directory Ownership & Responsibilities

| Directory | Owner | Lifecycle & Purpose |
|-----------|-------|---------------------|
| `files/projects/` | User / Workspace | Contains user projects. Discovered on startup, imported from ZIP, or cloned via Git. Never altered by IDE updates. |
| `files/arch/` | Subprocess / `pacman` | The Linux root file tree. Created during initial setup by `setup.sh`. All compilers, language servers, and pacman packages reside here. |
| `files/arch/home/` | User Shell | Set as `HOME` for interactive bash shells, Git config, and build tool caches (e.g., `~/.cargo`, `~/.m2`). |
| `files/glibc/` | Runtime Loader | Minimal bootstrap environment unpacked from `assets/glibc.tar.zst`. Used to run `setup.sh` to install or repair the Arch userland. |
| `files/plugins/` | `CosmicPluginHost` | Storage for downloaded plugin packages and descriptors installed via the marketplace. |
| `files/plugin_data/<id>/` | Plugin (`PluginStorage`) | Persistent storage allocated to each plugin for databases, configs, or local state. Survives app restarts. |
| `cache/plugin_cache/<id>/` | Plugin (`PluginStorage`) | Disposable cache directory. Can be purged by the system or user at any time. |

---

## 2. Path Redirection Mapping (`libpath_redirect.so`)

Subprocesses running under glibc believe they are executing inside a traditional Linux filesystem. The path redirection shim intercepts libc calls (`open`, `stat`, `opendir`, `execve`, etc.) and remaps standard Linux paths into the app sandbox:

```text
/usr/...        ──────►   $APP_FILES_DIR/usr/...
/bin/...        ──────►   $APP_FILES_DIR/usr/bin/...
/etc/...        ──────►   $APP_FILES_DIR/usr/etc/...  (or generated resolver files)
/var/...        ──────►   $APP_FILES_DIR/usr/var/...
/tmp/...        ──────►   $TMPDIR/...                 (app cache or files/arch/tmp)
/home/...       ──────►   $APP_FILES_DIR/home/...
```

Paths already inside `$APP_FILES_DIR` (`files/arch`) are never redirected twice.

---

## 3. Storage Access Framework (`FilesDocumentsProvider`)

Cosmic IDE declares an Android `DocumentsProvider` under the authority `${applicationId}.documents` titled **Cosmic IDE Files**:
- Rooted at the internal app directory (`context.dataDir`).
- Allows external Android file managers to browse and transfer files in and out of the IDE sandbox.

> [!CAUTION]
> `FilesDocumentsProvider` resolves document IDs directly relative to `dataDir` without strict canonical confinement checks. Do not store sensitive private keys or system tokens in unconfined paths accessible via SAF.

---

## 4. Backups and Data Transfer

- **Android Auto Backup**: Configured via `res/xml/backup_rules.xml` and `res/xml/data_extraction_rules.xml`:
  - **Included**: `sharedpref`, `projects`, and `plugins`.
  - **Excluded**: `files/arch`, `files/glibc`, and `cache` (prevents multi-gigabyte cloud backup transfers).
- **ZIP Export**: Users can export any project workspace as a ZIP archive to external storage or cloud drives via Android's document picker.
