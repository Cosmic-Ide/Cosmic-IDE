#define _GNU_SOURCE

#include "exec_wrap.h"

#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <limits.h>
#include <pthread.h>
#include <spawn.h>
#include <signal.h>
#include <stdint.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/types.h>
#include <sys/wait.h>
#include <unistd.h>

#ifndef PATH_MAX
#define PATH_MAX 4096
#endif

/*
 * Compile-time policy switches. Flip these here if a build needs different
 * behavior. Runtime env toggles are intentionally avoided. The wrapper derives
 * the custom linker path from this preload library location, and reads
 * normal Unix variables only: LD_LIBRARY_PATH, LD_PRELOAD, SHELL, PATH.
 * Internal executable-identity variables are defined in exec_wrap.h and are
 * written only into wrapped child environments.
 */
#ifndef EXEC_WRAP_ENABLE
#define EXEC_WRAP_ENABLE 1
#endif

#ifndef EXEC_WRAP_ENABLE_SCRIPT_WRAP
#define EXEC_WRAP_ENABLE_SCRIPT_WRAP 1
#endif

#ifndef EXEC_WRAP_ALLOW_ANDROID_SYSTEM_EXEC
#define EXEC_WRAP_ALLOW_ANDROID_SYSTEM_EXEC 0
#endif

#define PATH_REDIRECT_PHYSICAL_CANONICAL_ENV "PATH_REDIRECT_PHYSICAL_CANONICAL"

extern char** environ;

typedef void* (*dlopen_fn_t)(const char*, int);
typedef int (*execve_fn_t)(const char*, char* const[], char* const[]);
typedef int (*execvp_fn_t)(const char*, char* const[]);
typedef int (*execvpe_fn_t)(const char*, char* const[], char* const[]);
typedef int (*posix_spawn_fn_t)(
    pid_t*,
    const char*,
    const posix_spawn_file_actions_t*,
    const posix_spawnattr_t*,
    char* const[],
    char* const[]
);

typedef struct {
    char** items;
    size_t count;
} owned_vec_t;

typedef enum {
    KIND_NONE = 0,
    KIND_ELF = 1,
    KIND_SCRIPT = 2
} exec_target_kind_t;

typedef struct {
    char line[4096];
    char interpreter[PATH_MAX];
    char argument[PATH_MAX];
    int has_argument;
} shebang_info_t;

static void* lookup_next_symbol(const char* name) {
    dlerror();
    return dlsym(RTLD_NEXT, name);
}

static void require_symbol_or_abort(const char* name, void* symbol) {
    if (!symbol) {
        fprintf(stderr, "exec_wrap: failed to resolve symbol: %s\n", name);
        abort();
    }
}

#define DECLARE_REAL_SYMBOL(sym)                                      \
    static void* real_##sym##_ptr = NULL;                             \
    static pthread_once_t real_##sym##_once = PTHREAD_ONCE_INIT;       \
    static void init_##sym(void) {                                     \
        __atomic_store_n(&real_##sym##_ptr, lookup_next_symbol(#sym), __ATOMIC_RELEASE); \
    }                                                                  \
    __attribute__((unused)) static inline void* get_##sym(int required) { \
        void* ptr = __atomic_load_n(&real_##sym##_ptr, __ATOMIC_ACQUIRE); \
        if (__builtin_expect(ptr == NULL, 0)) {                        \
            pthread_once(&real_##sym##_once, init_##sym);              \
            ptr = __atomic_load_n(&real_##sym##_ptr, __ATOMIC_ACQUIRE); \
        }                                                              \
        if (required) require_symbol_or_abort(#sym, ptr);              \
        return ptr;                                                    \
    }

#define REAL(sym, type) ((type) get_##sym(1))
#define OPT_REAL(sym, type) ((type) get_##sym(0))

DECLARE_REAL_SYMBOL(dlopen)
DECLARE_REAL_SYMBOL(execve)
DECLARE_REAL_SYMBOL(execvp)
DECLARE_REAL_SYMBOL(execvpe)
DECLARE_REAL_SYMBOL(posix_spawn)
DECLARE_REAL_SYMBOL(posix_spawnp)
DECLARE_REAL_SYMBOL(pclose)

static int trace_enabled(void) {
    static int cached = -1;
    int val = __atomic_load_n(&cached, __ATOMIC_ACQUIRE);
    if (__builtin_expect(val != -1, 1)) return val;
    const char* v = getenv("EXEC_WRAP_TRACE");
    int enabled = (v && *v && strcmp(v, "0") != 0) ||
                  (access("/data/data/org.cosmicide/files/arch/tmp/exec_trace", F_OK) == 0);
    __atomic_store_n(&cached, enabled, __ATOMIC_RELEASE);
    return enabled;
}

static void tracef(const char* fmt, ...) {
    if (!trace_enabled()) return;

    va_list ap;
    va_start(ap, fmt);
    int fd = open("/data/data/org.cosmicide/files/arch/tmp/exec_wrap.log", O_WRONLY | O_CREAT | O_APPEND, 0644);
    if (fd >= 0) {
        char buf[1024];
        int n = snprintf(buf, sizeof(buf), "[%d] exec_wrap: ", (int)getpid());
        if (n > 0) write(fd, buf, n);
        va_list ap2;
        va_copy(ap2, ap);
        n = vsnprintf(buf, sizeof(buf), fmt, ap2);
        va_end(ap2);
        if (n > 0) write(fd, buf, n);
        write(fd, "\n", 1);
        close(fd);
    }
    fprintf(stderr, "exec_wrap: ");
    vfprintf(stderr, fmt, ap);
    fprintf(stderr, "\n");
    va_end(ap);
}

static const char* env_get_from(char* const envp[], const char* key) {
    if (!key || !*key) return NULL;

    size_t key_len = strlen(key);
    if (envp) {
        for (size_t i = 0; envp[i]; i++) {
            if (strncmp(envp[i], key, key_len) == 0 && envp[i][key_len] == '=') {
                return envp[i] + key_len + 1;
            }
        }
    }

    return getenv(key);
}

static int path_has_slash(const char* path) {
    return path && strchr(path, '/') != NULL;
}

static const char* base_name_const(const char* path) {
    if (!path) return "";
    const char* slash = strrchr(path, '/');
    return slash ? slash + 1 : path;
}

static int same_path_string(const char* a, const char* b) {
    return a && b && strcmp(a, b) == 0;
}

static int string_starts_with(const char* value, const char* prefix) {
    if (!value || !prefix) return 0;
    size_t prefix_len = strlen(prefix);
    return strncmp(value, prefix, prefix_len) == 0;
}



static int readlink_short_option_requests_canonicalization(const char* argument) {
    if (!argument || argument[0] != '-' || argument[1] == '\0' || argument[1] == '-') {
        return 0;
    }

    for (const char* p = argument + 1; *p; p++) {
        if (*p == 'f' || *p == 'e' || *p == 'm') return 1;
    }
    return 0;
}

static int readlink_argv_requests_physical_canonical(
    const char* target_path,
    char* const argv[]
) {
    if (!target_path || strcmp(base_name_const(target_path), "readlink") != 0 || !argv) {
        return 0;
    }

    int parse_options = 1;
    for (size_t i = 1; argv[i]; i++) {
        const char* argument = argv[i];
        if (!parse_options) continue;
        if (strcmp(argument, "--") == 0) {
            parse_options = 0;
            continue;
        }
        if (strcmp(argument, "--canonicalize") == 0 ||
            strcmp(argument, "--canonicalize-existing") == 0 ||
            strcmp(argument, "--canonicalize-missing") == 0 ||
            readlink_short_option_requests_canonicalization(argument)) {
            return 1;
        }
    }
    return 0;
}

static int is_android_linker_path(const char* path) {
    if (!path) return 0;
    const char* base = base_name_const(path);
    return strcmp(base, "linker") == 0 || strcmp(base, "linker64") == 0;
}

static int is_android_system_path(const char* path) {
    if (!path) return 0;

    return string_starts_with(path, "/system/") ||
           string_starts_with(path, "/apex/") ||
           string_starts_with(path, "/vendor/") ||
           string_starts_with(path, "/odm/") ||
           string_starts_with(path, "/product/");
}

static int read_file_prefix(const char* path, unsigned char* buffer, size_t capacity, ssize_t* out_count) {
    if (!path || !*path || !buffer || capacity == 0 || !out_count) return -1;

    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;

    ssize_t n = read(fd, buffer, capacity);
    int saved_errno = errno;
    close(fd);
    errno = saved_errno;

    if (n < 0) return -1;
    *out_count = n;
    return 0;
}

static int is_readable_path(const char* path) {
    return path && *path && access(path, R_OK) == 0;
}

static int is_probably_elf_file(const char* path) {
    unsigned char magic[4];
    ssize_t n = 0;
    if (read_file_prefix(path, magic, sizeof(magic), &n) != 0) return 0;

    return n == 4 && magic[0] == 0x7f && magic[1] == 'E' && magic[2] == 'L' && magic[3] == 'F';
}

/*
 * Returns:
 *   1  ELF has PT_INTERP and may be started through a dynamic linker
 *   0  valid ELF with no PT_INTERP (static executable / static PIE)
 *  -1  unreadable, malformed, unsupported, or truncated ELF
 *
 * Merely checking the ELF magic is not enough. A static ELF cannot be passed
 * to ld-linux as the program argument.
 */
static int elf_has_program_interpreter(const char* path) {
    if (!path || !*path) {
        errno = EINVAL;
        return -1;
    }

    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return -1;

    unsigned char ident[EI_NIDENT];
    ssize_t n = pread(fd, ident, sizeof(ident), 0);
    if (n != (ssize_t) sizeof(ident) ||
        ident[EI_MAG0] != ELFMAG0 ||
        ident[EI_MAG1] != ELFMAG1 ||
        ident[EI_MAG2] != ELFMAG2 ||
        ident[EI_MAG3] != ELFMAG3) {
        close(fd);
        errno = ENOEXEC;
        return -1;
    }

    /* Cosmic currently launches aarch64 Linux binaries, hence ELF64/LSB. */
    if (ident[EI_CLASS] != ELFCLASS64 || ident[EI_DATA] != ELFDATA2LSB) {
        close(fd);
        errno = ENOEXEC;
        return -1;
    }

    Elf64_Ehdr ehdr;
    n = pread(fd, &ehdr, sizeof(ehdr), 0);
    if (n != (ssize_t) sizeof(ehdr) ||
        ehdr.e_ehsize < sizeof(Elf64_Ehdr) ||
        ehdr.e_phentsize < sizeof(Elf64_Phdr)) {
        close(fd);
        errno = ENOEXEC;
        return -1;
    }

    /* PN_XNUM is extremely unusual for executables; reject it safely. */
    if (ehdr.e_phnum == PN_XNUM) {
        close(fd);
        errno = ENOEXEC;
        return -1;
    }

    for (Elf64_Half i = 0; i < ehdr.e_phnum; i++) {
        uint64_t offset = (uint64_t) ehdr.e_phoff +
                          (uint64_t) i * (uint64_t) ehdr.e_phentsize;
        if ((off_t) offset < 0 || (uint64_t) (off_t) offset != offset) {
            close(fd);
            errno = ENOEXEC;
            return -1;
        }

        Elf64_Phdr phdr;
        n = pread(fd, &phdr, sizeof(phdr), (off_t) offset);
        if (n != (ssize_t) sizeof(phdr)) {
            close(fd);
            errno = ENOEXEC;
            return -1;
        }

        if (phdr.p_type == PT_INTERP) {
            char interp[256];
            size_t max_read = phdr.p_filesz < (sizeof(interp) - 1) ? (size_t)phdr.p_filesz : (sizeof(interp) - 1);
            ssize_t interp_n = pread(fd, interp, max_read, (off_t) phdr.p_offset);
            if (interp_n > 0) {
                interp[interp_n] = '\0';
                if (string_starts_with(interp, "/system/bin/linker") ||
                    string_starts_with(interp, "/apex/") ||
                    is_android_linker_path(interp)) {
                    close(fd);
                    return 2;
                }
            }
            close(fd);
            return 1;
        }
    }

    close(fd);
    return 0;
}

static int is_readable_elf_file(const char* path) {
    return is_readable_path(path) && is_probably_elf_file(path);
}

static int is_readable_dynamic_elf_file(const char* path) {
    return is_readable_elf_file(path) && elf_has_program_interpreter(path) == 1;
}

static int is_known_shell_name(const char* name) {
    if (!name || !*name) return 0;

    const char* base = base_name_const(name);
    return strcmp(base, "sh") == 0 ||
           strcmp(base, "bash") == 0 ||
           strcmp(base, "dash") == 0 ||
           strcmp(base, "ash") == 0 ||
           strcmp(base, "ksh") == 0 ||
           strcmp(base, "zsh") == 0;
}

static int shebang_uses_shell(const char* line) {
    if (!line || strncmp(line, "#!", 2) != 0) return 0;

    const char* p = line + 2;
    while (*p == ' ' || *p == '\t') p++;

    char interpreter[PATH_MAX];
    size_t len = 0;
    while (*p && *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r' && len + 1 < sizeof(interpreter)) {
        interpreter[len++] = *p++;
    }
    interpreter[len] = '\0';

    while (*p == ' ' || *p == '\t') p++;

    if (is_known_shell_name(interpreter)) return 1;

    const char* interp_base = base_name_const(interpreter);
    if (strcmp(interp_base, "env") == 0) {
        while (*p && *p != '\n' && *p != '\r') {
            while (*p == ' ' || *p == '\t') p++;
            if (!*p || *p == '\n' || *p == '\r') break;

            char arg[128];
            size_t arg_len = 0;
            while (*p && *p != ' ' && *p != '\t' && *p != '\n' && *p != '\r' && arg_len + 1 < sizeof(arg)) {
                arg[arg_len++] = *p++;
            }
            arg[arg_len] = '\0';

            if (arg[0] == '-') continue;
            return is_known_shell_name(arg);
        }
    }

    return 0;
}

/*
 * Parse the kernel-style shebang prefix.
 *
 * Linux passes at most one optional shebang argument to the interpreter. Keep
 * the complete remainder of the first line as that single argument so forms
 * such as `#!/usr/bin/env -S lua -E` retain their intended semantics.
 *
 * Returns:
 *   1  valid shebang
 *   0  not a script
 *  -1  malformed or too long
 */
static int read_script_shebang(const char* path, shebang_info_t* out) {
    if (!path || !*path || !out) {
        errno = EINVAL;
        return -1;
    }

    memset(out, 0, sizeof(*out));

    unsigned char buffer[sizeof(out->line)];
    ssize_t n = 0;
    if (read_file_prefix(path, buffer, sizeof(buffer) - 1, &n) != 0) {
        return -1;
    }

    if (n < 2 || buffer[0] != '#' || buffer[1] != '!') {
        return 0;
    }

    buffer[n] = '\0';

    char* line_end = strpbrk((char*)buffer, "\r\n");
    if (line_end) *line_end = '\0';

    size_t line_length = strlen((const char*)buffer);
    if (line_length >= sizeof(out->line)) {
        errno = ENAMETOOLONG;
        return -1;
    }
    memcpy(out->line, buffer, line_length + 1);

    const char* cursor = out->line + 2;
    while (*cursor == ' ' || *cursor == '\t') cursor++;

    if (*cursor == '\0') {
        errno = ENOEXEC;
        return -1;
    }

    const char* interpreter_start = cursor;
    while (*cursor && *cursor != ' ' && *cursor != '\t') cursor++;

    size_t interpreter_length = (size_t)(cursor - interpreter_start);
    if (interpreter_length == 0 ||
        interpreter_length >= sizeof(out->interpreter)) {
        errno = interpreter_length == 0 ? ENOEXEC : ENAMETOOLONG;
        return -1;
    }

    memcpy(out->interpreter, interpreter_start, interpreter_length);
    out->interpreter[interpreter_length] = '\0';

    while (*cursor == ' ' || *cursor == '\t') cursor++;

    const char* argument_start = cursor;
    const char* argument_end = argument_start + strlen(argument_start);
    while (argument_end > argument_start &&
           (argument_end[-1] == ' ' || argument_end[-1] == '\t')) {
        argument_end--;
    }

    size_t argument_length = (size_t)(argument_end - argument_start);
    if (argument_length > 0) {
        if (argument_length >= sizeof(out->argument)) {
            errno = ENAMETOOLONG;
            return -1;
        }

        memcpy(out->argument, argument_start, argument_length);
        out->argument[argument_length] = '\0';
        out->has_argument = 1;
    }

    return 1;
}

static char* duplicate_string(const char* value) {
    if (!value) return NULL;
    char* out = strdup(value);
    if (!out) errno = ENOMEM;
    return out;
}

/*
 * Some launchers (notably Homebrew's bin/brew) deliberately execute the next
 * stage through `env -i`. GNU env clears its own `environ` before calling
 * execvp(), so runtime values that were present when this interposer was loaded
 * are no longer available from either the supplied envp or getenv().
 *
 * Capture only compatibility-runtime state. Normal application variables such
 * as PATH, HOME, USER and SHELL must continue to obey the caller's filtered
 * environment.
 */
static const char* const persistent_runtime_env_keys[] = {
    "APP_FILES_DIR",
    "GLIBC_LINKER",
    "LD_LIBRARY_PATH",
    "LD_PRELOAD",
    "NSS_WEAK_ROUTE_CONFIG",
    "RESOLV_CONF_PATH",
    "HOSTS_PATH",
    "NSSWITCH_CONF_PATH",
    "GAI_CONF_PATH",
    "HOMEBREW_SPAWN_SYSTEM",
};

#define PERSISTENT_RUNTIME_ENV_COUNT \
    (sizeof(persistent_runtime_env_keys) / sizeof(persistent_runtime_env_keys[0]))

static char* persistent_runtime_env_values[PERSISTENT_RUNTIME_ENV_COUNT];
static pthread_once_t persistent_runtime_env_once = PTHREAD_ONCE_INIT;

static void init_persistent_runtime_env(void) {
    for (size_t i = 0; i < PERSISTENT_RUNTIME_ENV_COUNT; i++) {
        const char* value = getenv(persistent_runtime_env_keys[i]);
        if (value && *value) {
            persistent_runtime_env_values[i] = strdup(value);
        }
    }
}

__attribute__((constructor))
static void capture_persistent_runtime_env_at_load(void) {
    pthread_once(&persistent_runtime_env_once, init_persistent_runtime_env);
}

static const char* cached_runtime_env_value(const char* key) {
    if (!key || !*key) return NULL;

    pthread_once(&persistent_runtime_env_once, init_persistent_runtime_env);
    for (size_t i = 0; i < PERSISTENT_RUNTIME_ENV_COUNT; i++) {
        if (strcmp(key, persistent_runtime_env_keys[i]) == 0) {
            return persistent_runtime_env_values[i];
        }
    }
    return NULL;
}

static const char* runtime_env_get_from(char* const envp[], const char* key) {
    const char* value = env_get_from(envp, key);
    if (value && *value) return value;
    return cached_runtime_env_value(key);
}

static char* join_key_value(const char* key, const char* value) {
    if (!key || !value) return NULL;

    size_t key_len = strlen(key);
    size_t value_len = strlen(value);
    char* out = (char*) malloc(key_len + 1 + value_len + 1);
    if (!out) {
        errno = ENOMEM;
        return NULL;
    }

    memcpy(out, key, key_len);
    out[key_len] = '=';
    memcpy(out + key_len + 1, value, value_len);
    out[key_len + 1 + value_len] = '\0';
    return out;
}

static char* join_path2(const char* dir, const char* name) {
    if (!dir || !*dir || !name || !*name) return NULL;

    size_t dir_len = strlen(dir);
    size_t name_len = strlen(name);
    int needs_slash = dir[dir_len - 1] != '/';

    char* out = (char*) malloc(dir_len + (needs_slash ? 1 : 0) + name_len + 1);
    if (!out) {
        errno = ENOMEM;
        return NULL;
    }

    memcpy(out, dir, dir_len);
    size_t index = dir_len;
    if (needs_slash) out[index++] = '/';
    memcpy(out + index, name, name_len);
    out[index + name_len] = '\0';
    return out;
}

static char* directory_of_path(const char* path) {
    if (!path || !*path) return NULL;

    const char* slash = strrchr(path, '/');
    if (!slash) return duplicate_string(".");

    size_t len = (slash == path) ? 1 : (size_t) (slash - path);
    char* out = (char*) malloc(len + 1);
    if (!out) {
        errno = ENOMEM;
        return NULL;
    }

    memcpy(out, path, len);
    out[len] = '\0';
    return out;
}

static char* absolute_canonical_path(const char* path) {
    if (!path || !*path) return NULL;

    /*
     * /proc/self/exe normally exposes an absolute, symlink-resolved path. Use
     * realpath first so resource-relative launchers observe the same shape.
     */
    char* canonical = realpath(path, NULL);
    if (canonical) return canonical;

    int saved_errno = errno;

    if (path[0] == '/') {
        char* absolute = duplicate_string(path);
        if (absolute) errno = saved_errno;
        return absolute;
    }

    char cwd[PATH_MAX];
    if (!getcwd(cwd, sizeof(cwd))) {
        errno = saved_errno;
        return duplicate_string(path);
    }

    char* absolute = join_path2(cwd, path);
    if (absolute) errno = saved_errno;
    return absolute;
}

static char* resolve_static_loader_path(void) {
    const char* env_loader = cached_runtime_env_value("STATIC_LOADER");
    if (!env_loader || !*env_loader) {
        env_loader = getenv("STATIC_LOADER");
    }
    if (env_loader && *env_loader && access(env_loader, X_OK) == 0) {
        return duplicate_string(env_loader);
    }

    const char* env_linker = cached_runtime_env_value("GLIBC_LINKER");
    if (!env_linker || !*env_linker) {
        env_linker = getenv("GLIBC_LINKER");
    }
    if (env_linker && *env_linker) {
        char* dir = directory_of_path(env_linker);
        if (dir) {
            char* static_loader = join_path2(dir, "libstatic_loader.so");
            free(dir);
            if (static_loader && access(static_loader, X_OK) == 0) {
                return static_loader;
            }
            free(static_loader);
        }
    }

    Dl_info info;
    memset(&info, 0, sizeof(info));

    if (dladdr((void*) &resolve_static_loader_path, &info) != 0 && info.dli_fname && *info.dli_fname) {
        char* dir = directory_of_path(info.dli_fname);
        if (dir) {
            char* static_loader = join_path2(dir, "libstatic_loader.so");
            free(dir);
            if (static_loader && access(static_loader, X_OK) == 0) {
                return static_loader;
            }
            free(static_loader);
        }
    }

    return NULL;
}

static char* resolve_ld_linux_path(void) {
    const char* env_linker = cached_runtime_env_value("GLIBC_LINKER");
    if (!env_linker || !*env_linker) {
        env_linker = getenv("GLIBC_LINKER");
    }
    if (env_linker && *env_linker && access(env_linker, X_OK) == 0) {
        return duplicate_string(env_linker);
    }

    Dl_info info;
    memset(&info, 0, sizeof(info));

    if (dladdr((void*) &resolve_ld_linux_path, &info) != 0 && info.dli_fname && *info.dli_fname) {
        char* dir = directory_of_path(info.dli_fname);
        if (dir) {
            char* ld_linux = join_path2(dir, "libld_linux.so");
            free(dir);
            if (ld_linux && access(ld_linux, X_OK) == 0) {
                return ld_linux;
            }
            free(ld_linux);
        }
    }

    tracef("unable to resolve libld_linux.so");
    return NULL;
}

/*
 * The runtime linker is an ELF interpreter with no PT_INTERP of its own, so it
 * must not be wrapped as an ordinary dynamically linked program. Execute the
 * packaged compatibility linker directly instead.
 */
static int is_compat_loader_alias(const char* path) {
    if (!path || path[0] != '/') return 0;

    const char* base = base_name_const(path);
    if (strcmp(base, "ld-linux-aarch64.so.1") != 0 &&
        strcmp(base, "ld-linux.so.1") != 0) {
        return 0;
    }

    return string_starts_with(path, "/usr/lib/") ||
           string_starts_with(path, "/lib/") ||
           string_starts_with(path, "/lib64/");
}

static char* resolve_compat_loader_alias(const char* requested_path) {
    if (!is_compat_loader_alias(requested_path)) return NULL;

    char* loader = resolve_ld_linux_path();
    if (loader) {
        tracef("compat loader alias %s -> %s", requested_path, loader);
    }
    return loader;
}

static size_t argv_count(char* const argv[]) {
    size_t count = 0;
    if (!argv) return 0;
    while (argv[count]) count++;
    return count;
}

static size_t env_count(char* const envp[]) {
    size_t count = 0;
    if (!envp) return 0;
    while (envp[count]) count++;
    return count;
}

static int env_key_matches(const char* entry, const char* key) {
    if (!entry || !key) return 0;
    size_t key_len = strlen(key);
    return strncmp(entry, key, key_len) == 0 && entry[key_len] == '=';
}

static int env_index_of(char** env, size_t count, const char* key) {
    for (size_t i = 0; i < count; i++) {
        if (env_key_matches(env[i], key)) return (int) i;
    }
    return -1;
}

static int env_set_owned(char*** env_ref, size_t* count_ref, const char* key, const char* value) {
    if (!value) return 0;

    char* entry = join_key_value(key, value);
    if (!entry) return -1;

    int index = env_index_of(*env_ref, *count_ref, key);
    if (index >= 0) {
        free((*env_ref)[index]);
        (*env_ref)[index] = entry;
        return 0;
    }

    char** grown = (char**) realloc(*env_ref, sizeof(char*) * (*count_ref + 2));
    if (!grown) {
        free(entry);
        errno = ENOMEM;
        return -1;
    }

    *env_ref = grown;
    (*env_ref)[*count_ref] = entry;
    (*count_ref)++;
    (*env_ref)[*count_ref] = NULL;
    return 0;
}

static int env_copy_owned(char* const input_envp[], owned_vec_t* out) {
    memset(out, 0, sizeof(*out));

    if (!input_envp) input_envp = environ;

    size_t count = env_count(input_envp);
    char** copy = (char**) calloc(count + 1, sizeof(char*));
    if (!copy) {
        errno = ENOMEM;
        return -1;
    }

    for (size_t i = 0; i < count; i++) {
        copy[i] = duplicate_string(input_envp[i]);
        if (!copy[i]) {
            for (size_t j = 0; j < i; j++) free(copy[j]);
            free(copy);
            return -1;
        }
    }

    copy[count] = NULL;
    out->items = copy;
    out->count = count;
    return 0;
}

static void owned_vec_free(owned_vec_t* vec) {
    if (!vec || !vec->items) return;

    for (size_t i = 0; vec->items[i]; i++) free(vec->items[i]);
    free(vec->items);
    vec->items = NULL;
    vec->count = 0;
}

static int build_child_env(
    char* const envp[],
    const char* library_path,
    const char* preload,
    const char* executable_identity,
    const char* loader_identity,
    int physical_canonical_readlink,
    owned_vec_t* out
) {
    if (env_copy_owned(envp, out) != 0) return -1;

    /*
     * Re-add compatibility state removed by `env -i`. This keeps path and exec
     * interposition alive without restoring ordinary user environment values.
     */
    const char* restore_keys[] = {
        "APP_FILES_DIR",
        "GLIBC_LINKER",
        "STATIC_LOADER",
        "NSS_WEAK_ROUTE_CONFIG",
        "RESOLV_CONF_PATH",
        "HOSTS_PATH",
        "NSSWITCH_CONF_PATH",
        "GAI_CONF_PATH",
        "HOMEBREW_SPAWN_SYSTEM",
    };
    for (size_t i = 0; i < sizeof(restore_keys) / sizeof(restore_keys[0]); i++) {
        const char* value = runtime_env_get_from(envp, restore_keys[i]);
        if (value && *value &&
            env_set_owned(&out->items, &out->count, restore_keys[i], value) != 0) {
            goto fail;
        }
    }

    if (library_path && *library_path) {
        if (env_set_owned(&out->items, &out->count, "LD_LIBRARY_PATH", library_path) != 0) goto fail;
    }
    if (preload && *preload) {
        if (env_set_owned(&out->items, &out->count, "LD_PRELOAD", preload) != 0) goto fail;
    }
    if (executable_identity && *executable_identity) {
        if (env_set_owned(
                &out->items,
                &out->count,
                EXEC_WRAP_EXECUTABLE_ENV,
                executable_identity
            ) != 0) goto fail;
    }
    if (loader_identity && *loader_identity) {
        if (env_set_owned(
                &out->items,
                &out->count,
                EXEC_WRAP_LOADER_ENV,
                loader_identity
            ) != 0) goto fail;
    }
    if (physical_canonical_readlink) {
        if (env_set_owned(
                &out->items,
                &out->count,
                PATH_REDIRECT_PHYSICAL_CANONICAL_ENV,
                "1"
            ) != 0) goto fail;
    }
    return 0;

fail:
    owned_vec_free(out);
    return -1;
}

static char* resolve_from_path(const char* file, char* const envp[]) {
    if (!file || !*file) return NULL;

    if (path_has_slash(file)) {
        return duplicate_string(file);
    }

    const char* path_env = env_get_from(envp, "PATH");
    if (!path_env || !*path_env) path_env = "/bin:/usr/bin:/system/bin";

    char* paths = duplicate_string(path_env);
    if (!paths) return NULL;

    char* save = NULL;
    for (char* dir = strtok_r(paths, ":", &save); dir; dir = strtok_r(NULL, ":", &save)) {
        if (!*dir) dir = ".";

        char* candidate = join_path2(dir, file);
        if (!candidate) {
            free(paths);
            return NULL;
        }

        /*
         * Do not require X_OK here.
         *
         * For normal Unix execvp, X_OK would be correct. But this wrapper may
         * feed the resolved file to ld-linux as an argument, not execute it
         * directly. Symlinked/read-only ELF files are valid in that mode.
         */
        if (access(candidate, R_OK) == 0) {
            free(paths);
            return candidate;
        }

        free(candidate);
    }

    free(paths);
    return NULL;
}

static char* resolve_for_exec_lookup(const char* file, char* const envp[], int search_path) {
    if (!file || !*file) return NULL;
    return search_path ? resolve_from_path(file, envp) : duplicate_string(file);
}

static char* resolve_glibc_bin_replacement(
    const char* resolved_path,
    char* const envp[]
) {
    if (!resolved_path || !*resolved_path) return NULL;

    /*
     * If a script asks for /system/bin/uname, /system/bin/sh, etc. but an
     * equivalent glibc-side binary exists, prefer the glibc one. Derive the
     * root from APP_FILES_DIR rather than the first LD_LIBRARY_PATH component;
     * callers are allowed to prepend private library directories.
     */
    if (!is_android_system_path(resolved_path)) return NULL;

    const char* base = base_name_const(resolved_path);
    if (!base || !*base || strchr(base, '/') != NULL) return NULL;

    const char* app_root = runtime_env_get_from(envp, "APP_FILES_DIR");
    if (!app_root || !*app_root) return NULL;

    char* bin_dir = join_path2(app_root, "usr/bin");
    if (!bin_dir) return NULL;

    char* candidate = join_path2(bin_dir, base);
    free(bin_dir);
    if (!candidate) return NULL;

    if (is_readable_elf_file(candidate)) {
        tracef("replace Android tool %s with glibc tool %s", resolved_path, candidate);
        return candidate;
    }

    free(candidate);
    return NULL;
}

static int env_unset_owned(char*** env_ref, size_t* count_ref, const char* key) {
    int index = env_index_of(*env_ref, *count_ref, key);
    if (index < 0) return 0;

    free((*env_ref)[index]);
    for (size_t i = (size_t) index; i + 1 < *count_ref; i++) {
        (*env_ref)[i] = (*env_ref)[i + 1];
    }
    (*count_ref)--;
    (*env_ref)[*count_ref] = NULL;
    return 0;
}

static int build_android_delegate_env(char* const envp[], owned_vec_t* out) {
    if (env_copy_owned(envp, out) != 0) return -1;

    const char* remove_keys[] = {
        "LD_PRELOAD",
        "LD_LIBRARY_PATH",
        "APP_FILES_DIR",
        "LD_AUDIT",
        "LD_DEBUG",
        "NSS_WEAK_ROUTE_CONFIG",
        "RESOLV_CONF_PATH",
        "HOSTS_PATH",
        "NSSWITCH_CONF_PATH",
        "GAI_CONF_PATH",
        EXEC_WRAP_EXECUTABLE_ENV,
        EXEC_WRAP_LOADER_ENV,
    };

    for (size_t i = 0; i < sizeof(remove_keys) / sizeof(remove_keys[0]); i++) {
        if (env_unset_owned(&out->items, &out->count, remove_keys[i]) != 0) {
            owned_vec_free(out);
            return -1;
        }
    }

    return 0;
}

static int delegate_android_execve_if_needed(
    execve_fn_t real_execve,
    const char* requested_path,
    char* const argv[],
    char* const envp[],
    int search_path
) {
#if EXEC_WRAP_ALLOW_ANDROID_SYSTEM_EXEC
    (void) real_execve;
    (void) requested_path;
    (void) argv;
    (void) envp;
    (void) search_path;
    return 0;
#else
    char* resolved = resolve_for_exec_lookup(requested_path, envp, search_path);
    if (!resolved) return 0;

    int is_bionic = elf_has_program_interpreter(resolved) == 2;
    if (!is_android_system_path(resolved) && !is_android_linker_path(resolved) && !is_bionic) {
        free(resolved);
        return 0;
    }

    owned_vec_t clean_env;
    if (build_android_delegate_env(envp, &clean_env) != 0) {
        free(resolved);
        return -1;
    }

    tracef("delegate Android executable with sanitized env: %s -> %s", requested_path, resolved);

    int rc = real_execve(resolved, argv, clean_env.items);
    int saved_errno = errno;

    owned_vec_free(&clean_env);
    free(resolved);
    errno = saved_errno;
    return rc == -1 ? -1 : 1;
#endif
}

static int delegate_android_spawn_if_needed(
    posix_spawn_fn_t real_posix_spawn,
    pid_t* pid,
    const char* requested_path,
    const posix_spawn_file_actions_t* file_actions,
    const posix_spawnattr_t* attrp,
    char* const argv[],
    char* const envp[],
    int search_path
) {
#if EXEC_WRAP_ALLOW_ANDROID_SYSTEM_EXEC
    (void) real_posix_spawn;
    (void) pid;
    (void) requested_path;
    (void) file_actions;
    (void) attrp;
    (void) argv;
    (void) envp;
    (void) search_path;
    return 0;
#else
    char* resolved = resolve_for_exec_lookup(requested_path, envp, search_path);
    if (!resolved) return 0;

    int is_bionic = elf_has_program_interpreter(resolved) == 2;
    if (!is_android_system_path(resolved) && !is_android_linker_path(resolved) && !is_bionic) {
        free(resolved);
        return 0;
    }

    owned_vec_t clean_env;
    if (build_android_delegate_env(envp, &clean_env) != 0) {
        free(resolved);
        return errno ? errno : ENOMEM;
    }

    tracef("delegate Android spawn with sanitized env: %s -> %s", requested_path, resolved);

    int rc = real_posix_spawn(pid, resolved, file_actions, attrp, argv, clean_env.items);

    owned_vec_free(&clean_env);
    free(resolved);
    return rc == 0 ? -1 : rc;
#endif
}

/* Defined below; script-shell resolution needs the same virtual-root mapping
 * used for executable targets. */
static char* redirect_virtual_exec_path(const char* path, char* const envp[]);

static char* resolve_script_shell(char* const envp[]) {
    const char* candidates[] = {
        env_get_from(envp, "SHELL"),
        "/usr/bin/bash",
        "/bin/bash",
        "/usr/bin/sh",
        "/bin/sh",
    };

    for (size_t i = 0; i < sizeof(candidates) / sizeof(candidates[0]); i++) {
        const char* candidate = candidates[i];
        if (!candidate || !*candidate) continue;

        char* redirected = redirect_virtual_exec_path(candidate, envp);
        if (!redirected) return NULL;

        if (is_readable_dynamic_elf_file(redirected)) {
            tracef("script shell %s -> %s", candidate, redirected);
            return redirected;
        }

        tracef("script shell ignored, not readable dynamic ELF: %s -> %s", candidate, redirected);
        free(redirected);
    }

    return NULL;
}


static char* resolve_script_interpreter(
    const shebang_info_t* shebang,
    char* const envp[]
) {
    if (!shebang || !shebang->interpreter[0]) {
        errno = ENOEXEC;
        return NULL;
    }

    char* resolved = NULL;

    if (shebang->interpreter[0] == '/') {
        resolved = redirect_virtual_exec_path(shebang->interpreter, envp);
    } else if (path_has_slash(shebang->interpreter)) {
        resolved = absolute_canonical_path(shebang->interpreter);
    } else {
        resolved = resolve_from_path(shebang->interpreter, envp);
        if (resolved) {
            char* redirected = redirect_virtual_exec_path(resolved, envp);
            free(resolved);
            resolved = redirected;
        }
    }

    if (!resolved) {
        tracef(
            "script interpreter cannot be resolved: %s",
            shebang->interpreter
        );
        return NULL;
    }

    if (!is_readable_dynamic_elf_file(resolved)) {
        tracef(
            "script interpreter is not a readable dynamic ELF: %s -> %s",
            shebang->interpreter,
            resolved
        );
        free(resolved);
        errno = ENOEXEC;
        return NULL;
    }

    tracef(
        "script interpreter %s -> %s",
        shebang->interpreter,
        resolved
    );
    return resolved;
}

static int is_loader_path(const char* path) {
    if (!path) return 0;
    const char* base = base_name_const(path);
    return strcmp(base, "libld_linux.so") == 0 ||
           strcmp(base, "libstatic_loader.so") == 0 ||
           strcmp(base, "ld-linux.so") == 0 ||
           strcmp(base, "ld-linux-aarch64.so.1") == 0;
}

static int should_skip_common(const char* target_path, const char* ld_linux) {
    if (!target_path || !*target_path) return 1;
    if (same_path_string(target_path, ld_linux)) return 1;
    if (is_loader_path(target_path)) return 1;
    if (is_android_linker_path(target_path)) return 1;

#if !EXEC_WRAP_ALLOW_ANDROID_SYSTEM_EXEC
    if (is_android_system_path(target_path)) return 1;
#endif

    return 0;
}

static int build_wrapped_argv(
    const char* ld_linux,
    const char* loader_argv0,
    const char* library_path,
    const char* preload,
    const char* program_path,
    const char* script_argument,
    const char* script_path,
    char* const original_argv[],
    owned_vec_t* out
) {
    memset(out, 0, sizeof(*out));

    size_t original_count = argv_count(original_argv);
    int has_preload = preload && *preload;
    int has_loader_argv0 = loader_argv0 && *loader_argv0;

    size_t total = 0;
    total += 1;                    /* ld-linux argv[0] */
    if (has_loader_argv0) total += 2; /* --argv0 <original argv[0]> */
    total += 2;                    /* --library-path <path> */
    if (has_preload) total += 2;    /* --preload <libs> */
    total += 1;                    /* program path */
    if (script_argument) total += 1; /* optional shebang argument */
    if (script_path) total += 1;    /* script path passed to interpreter */
    total += original_count > 0 ? original_count - 1 : 0;

    char** argv = (char**) calloc(total + 1, sizeof(char*));
    if (!argv) {
        errno = ENOMEM;
        return -1;
    }

    size_t index = 0;
    argv[index++] = duplicate_string(ld_linux);

    if (has_loader_argv0) {
        argv[index++] = duplicate_string("--argv0");
        argv[index++] = duplicate_string(loader_argv0);
    }

    argv[index++] = duplicate_string("--library-path");
    argv[index++] = duplicate_string(library_path);

    if (has_preload) {
        argv[index++] = duplicate_string("--preload");
        argv[index++] = duplicate_string(preload);
    }

    argv[index++] = duplicate_string(program_path);

    if (script_argument) {
        argv[index++] = duplicate_string(script_argument);
    }

    if (script_path) {
        argv[index++] = duplicate_string(script_path);
    }

    for (size_t i = 1; i < original_count; i++) {
        argv[index++] = duplicate_string(original_argv[i]);
    }

    argv[index] = NULL;

    for (size_t i = 0; i < index; i++) {
        if (!argv[i]) {
            for (size_t j = 0; j < index; j++) free(argv[j]);
            free(argv);
            errno = ENOMEM;
            return -1;
        }
    }

    out->items = argv;
    out->count = index;
    return 0;
}

static char* prepend_root(
    const char* root,
    const char* prefix,
    const char* remainder
) {
    size_t size =
        strlen(root) +
        strlen(prefix) +
        strlen(remainder) + 1;

    char* result = malloc(size);
    if (!result) {
        errno = ENOMEM;
        return NULL;
    }

    snprintf(result, size, "%s%s%s", root, prefix, remainder);
    return result;
}

static int path_target_exists(const char* path) {
    if (!path || !*path) return 0;

    int saved_errno = errno;
    struct stat st;
    int exists = stat(path, &st) == 0;
    errno = saved_errno;
    return exists;
}

static const char* canonicalize_android_user_path_exec(
    const char* path,
    char* buf,
    size_t buf_size
) {
    if (!path) return NULL;
    if (strncmp(path, "/data/user/", 11) == 0 &&
        path[11] >= '0' && path[11] <= '9') {
        const char* p = path + 11;
        while (*p >= '0' && *p <= '9') p++;
        if (*p == '/') {
            int len = snprintf(buf, buf_size, "/data/data%s", p);
            if (len > 0 && (size_t)len < buf_size) {
                return buf;
            }
        }
    }
    return path;
}

static char* redirect_virtual_exec_path(
    const char* path,
    char* const envp[]
) {
    if (!path || path[0] != '/') {
        return duplicate_string(path);
    }

    /*
     * Canonicalize /data/user/<id>/ to /data/data/ to prevent string mismatch
     * with physical app directory checks.
     */
    char user_buf[PATH_MAX];
    path = canonicalize_android_user_path_exec(path, user_buf, sizeof(user_buf));

    const char* root = runtime_env_get_from(envp, "APP_FILES_DIR");
    if (!root || !*root) {
        return duplicate_string(path);
    }

    char root_buf[PATH_MAX];
    root = canonicalize_android_user_path_exec(root, root_buf, sizeof(root_buf));

    char trimmed_root[PATH_MAX];
    size_t root_len_trim = strlen(root);
    while (root_len_trim > 1 && root[root_len_trim - 1] == '/') {
        root_len_trim--;
    }
    if (root_len_trim < sizeof(trimmed_root)) {
        memcpy(trimmed_root, root, root_len_trim);
        trimmed_root[root_len_trim] = '\0';
        root = trimmed_root;
    }

    static const char* const direct_roots[] = {
        "/usr",
        "/home",
        "/etc",
        "/opt",
        "/var",
        "/tmp",
        "/root",
        "/srv",
        "/run",
        "/lib",
        "/lib64",
    };
    for (size_t i = 0; i < sizeof(direct_roots) / sizeof(direct_roots[0]); i++) {
        size_t prefix_len = strlen(direct_roots[i]);
        if (strncmp(path, direct_roots[i], prefix_len) == 0 &&
            (path[prefix_len] == '\0' || path[prefix_len] == '/')) {
            return prepend_root(root, "", path);
        }
    }

    if (strcmp(path, "/bin") == 0 ||
        string_starts_with(path, "/bin/")) {
        /*
         * Preserve a genuine /bin entry when the package root contains one.
         * Arch normally aliases /bin to /usr/bin, but that alias may be absent
         * or unusable in the Android-hosted root, so emulate it as a fallback.
         */
        char* primary = prepend_root(root, "", path);
        if (!primary) return NULL;
        if (path_target_exists(primary)) return primary;

        char* fallback = prepend_root(
            root,
            "/usr/bin",
            path + strlen("/bin")
        );
        if (!fallback) {
            free(primary);
            return NULL;
        }

        tracef("virtual /bin fallback: %s -> %s", primary, fallback);
        free(primary);
        return fallback;
    }

    if (strcmp(path, "/sbin") == 0 ||
        string_starts_with(path, "/sbin/")) {
        const char* remainder = path + strlen("/sbin");
        char* primary = prepend_root(root, "", path);
        if (!primary) return NULL;
        if (path_target_exists(primary)) return primary;

        char* usr_sbin = prepend_root(root, "/usr/sbin", remainder);
        if (usr_sbin && path_target_exists(usr_sbin)) {
            free(primary);
            return usr_sbin;
        }
        free(usr_sbin);

        char* usr_bin = prepend_root(root, "/usr/bin", remainder);
        if (!usr_bin) {
            free(primary);
            return NULL;
        }
        tracef("virtual /sbin fallback: %s -> %s", primary, usr_bin);
        free(primary);
        return usr_bin;
    }

    /*
     * If the path is already inside the physical root, check for /bin fallback:
     * e.g. <root>/bin/bash -> <root>/usr/bin/bash when <root>/bin/bash doesn't exist.
     */
    size_t root_len = strlen(root);
    if (strncmp(path, root, root_len) == 0) {
        const char* sub = path + root_len;
        if (string_starts_with(sub, "/bin/") && !path_target_exists(path)) {
            char* fallback = prepend_root(root, "/usr/bin", sub + strlen("/bin"));
            if (fallback && path_target_exists(fallback)) {
                tracef("physical /bin fallback: %s -> %s", path, fallback);
                return fallback;
            }
            free(fallback);
        }
    }

    return duplicate_string(path);
}


typedef struct {
    char** items;
    size_t count;
    size_t capacity;
} path_vec_t;

static void path_vec_free(path_vec_t* vec) {
    if (!vec) return;
    for (size_t i = 0; i < vec->count; i++) free(vec->items[i]);
    free(vec->items);
    memset(vec, 0, sizeof(*vec));
}

static int path_vec_add_unique(path_vec_t* vec, const char* path) {
    if (!vec || !path || !*path) return 0;

    for (size_t i = 0; i < vec->count; i++) {
        if (strcmp(vec->items[i], path) == 0) return 0;
    }

    if (vec->count == vec->capacity) {
        size_t next_capacity = vec->capacity ? vec->capacity * 2 : 8;
        char** grown = realloc(vec->items, next_capacity * sizeof(char*));
        if (!grown) {
            errno = ENOMEM;
            return -1;
        }
        vec->items = grown;
        vec->capacity = next_capacity;
    }

    vec->items[vec->count] = duplicate_string(path);
    if (!vec->items[vec->count]) return -1;
    vec->count++;
    return 0;
}

static char* path_vec_join(const path_vec_t* vec) {
    if (!vec || vec->count == 0) return duplicate_string("");

    size_t total = 1;
    for (size_t i = 0; i < vec->count; i++) {
        total += strlen(vec->items[i]);
        if (i + 1 < vec->count) total++;
    }

    char* out = malloc(total);
    if (!out) {
        errno = ENOMEM;
        return NULL;
    }

    size_t offset = 0;
    for (size_t i = 0; i < vec->count; i++) {
        size_t len = strlen(vec->items[i]);
        memcpy(out + offset, vec->items[i], len);
        offset += len;
        if (i + 1 < vec->count) out[offset++] = ':';
    }
    out[offset] = '\0';
    return out;
}

static char* expand_origin_tokens(const char* value, const char* origin) {
    if (!value) return NULL;
    if (!origin) origin = "";

    size_t result_size = 1;
    for (const char* p = value; *p;) {
        if (strncmp(p, "${ORIGIN}", 9) == 0) {
            result_size += strlen(origin);
            p += 9;
        } else if (strncmp(p, "$ORIGIN", 7) == 0) {
            result_size += strlen(origin);
            p += 7;
        } else {
            result_size++;
            p++;
        }
    }

    char* out = malloc(result_size);
    if (!out) {
        errno = ENOMEM;
        return NULL;
    }

    size_t offset = 0;
    for (const char* p = value; *p;) {
        if (strncmp(p, "${ORIGIN}", 9) == 0) {
            size_t len = strlen(origin);
            memcpy(out + offset, origin, len);
            offset += len;
            p += 9;
        } else if (strncmp(p, "$ORIGIN", 7) == 0) {
            size_t len = strlen(origin);
            memcpy(out + offset, origin, len);
            offset += len;
            p += 7;
        } else {
            out[offset++] = *p++;
        }
    }
    out[offset] = '\0';
    return out;
}

static char* normalize_library_entry(
    const char* entry,
    const char* origin,
    char* const envp[]
) {
    char* expanded = expand_origin_tokens(entry, origin);
    if (!expanded) return NULL;

    if (expanded[0] != '/') return expanded;

    char* redirected = redirect_virtual_exec_path(expanded, envp);
    free(expanded);
    return redirected;
}

static int append_library_path_list(
    path_vec_t* vec,
    const char* path_list,
    const char* origin,
    char* const envp[]
) {
    if (!path_list) return 0;

    const char* cursor = path_list;
    while (1) {
        const char* end = strchr(cursor, ':');
        size_t len = end ? (size_t)(end - cursor) : strlen(cursor);

        char* entry = NULL;
        if (len == 0) {
            entry = duplicate_string(".");
        } else {
            entry = malloc(len + 1);
            if (entry) {
                memcpy(entry, cursor, len);
                entry[len] = '\0';
            }
        }
        if (!entry) return -1;

        char* normalized = normalize_library_entry(entry, origin, envp);
        free(entry);
        if (!normalized) return -1;

        int rc = path_vec_add_unique(vec, normalized);
        free(normalized);
        if (rc != 0) return -1;

        if (!end) break;
        cursor = end + 1;
    }

    return 0;
}

/*
 * Read DT_RUNPATH (preferred) or DT_RPATH from an ELF64/LSB executable.
 * The dynamic loader evaluates these paths before any preload interposer can
 * redirect virtual /usr paths, so exec_wrap must translate them itself.
 */
static char* read_elf_dynamic_search_path(const char* path) {
    if (!path || !*path) return NULL;

    int fd = open(path, O_RDONLY | O_CLOEXEC);
    if (fd < 0) return NULL;

    Elf64_Ehdr ehdr;
    ssize_t n = pread(fd, &ehdr, sizeof(ehdr), 0);
    if (n != (ssize_t)sizeof(ehdr) ||
        memcmp(ehdr.e_ident, ELFMAG, SELFMAG) != 0 ||
        ehdr.e_ident[EI_CLASS] != ELFCLASS64 ||
        ehdr.e_ident[EI_DATA] != ELFDATA2LSB ||
        ehdr.e_phentsize < sizeof(Elf64_Phdr) ||
        ehdr.e_phnum == 0 ||
        ehdr.e_phnum == PN_XNUM) {
        close(fd);
        return NULL;
    }

    Elf64_Phdr* loads = calloc(ehdr.e_phnum, sizeof(Elf64_Phdr));
    if (!loads) {
        close(fd);
        errno = ENOMEM;
        return NULL;
    }

    size_t load_count = 0;
    Elf64_Phdr dynamic = {0};
    int has_dynamic = 0;
    for (Elf64_Half i = 0; i < ehdr.e_phnum; i++) {
        uint64_t offset = (uint64_t)ehdr.e_phoff +
                          (uint64_t)i * (uint64_t)ehdr.e_phentsize;
        if ((uint64_t)(off_t)offset != offset) goto fail;

        Elf64_Phdr phdr;
        n = pread(fd, &phdr, sizeof(phdr), (off_t)offset);
        if (n != (ssize_t)sizeof(phdr)) goto fail;

        if (phdr.p_type == PT_LOAD) loads[load_count++] = phdr;
        if (phdr.p_type == PT_DYNAMIC) {
            dynamic = phdr;
            has_dynamic = 1;
        }
    }
    if (!has_dynamic || dynamic.p_filesz < sizeof(Elf64_Dyn)) goto fail;

    Elf64_Addr string_table_address = 0;
    Elf64_Xword string_table_size = 0;
    Elf64_Xword runpath_offset = (Elf64_Xword)-1;
    Elf64_Xword rpath_offset = (Elf64_Xword)-1;
    uint64_t dynamic_count = dynamic.p_filesz / sizeof(Elf64_Dyn);
    if (dynamic_count > 16384) dynamic_count = 16384;

    for (uint64_t i = 0; i < dynamic_count; i++) {
        uint64_t offset = (uint64_t)dynamic.p_offset + i * sizeof(Elf64_Dyn);
        if ((uint64_t)(off_t)offset != offset) goto fail;

        Elf64_Dyn entry;
        n = pread(fd, &entry, sizeof(entry), (off_t)offset);
        if (n != (ssize_t)sizeof(entry)) goto fail;
        if (entry.d_tag == DT_NULL) break;

        switch (entry.d_tag) {
            case DT_STRTAB: string_table_address = entry.d_un.d_ptr; break;
            case DT_STRSZ: string_table_size = entry.d_un.d_val; break;
            case DT_RUNPATH: runpath_offset = entry.d_un.d_val; break;
            case DT_RPATH: rpath_offset = entry.d_un.d_val; break;
            default: break;
        }
    }

    Elf64_Xword selected = runpath_offset != (Elf64_Xword)-1
        ? runpath_offset
        : rpath_offset;
    if (!string_table_address || !string_table_size ||
        selected == (Elf64_Xword)-1 || selected >= string_table_size) {
        goto fail;
    }

    uint64_t string_table_file_offset = 0;
    int found_string_table = 0;
    for (size_t i = 0; i < load_count; i++) {
        uint64_t start = loads[i].p_vaddr;
        uint64_t end = start + loads[i].p_filesz;
        if (end < start) continue;
        if (string_table_address >= start && string_table_address < end) {
            string_table_file_offset = loads[i].p_offset +
                (string_table_address - start);
            found_string_table = 1;
            break;
        }
    }
    if (!found_string_table) goto fail;

    uint64_t remaining = string_table_size - selected;
    if (remaining > (1u << 20)) remaining = 1u << 20;
    if (remaining == 0 || remaining > SIZE_MAX - 1) goto fail;

    char* result = malloc((size_t)remaining + 1);
    if (!result) {
        errno = ENOMEM;
        goto fail;
    }

    uint64_t result_offset = string_table_file_offset + selected;
    if ((uint64_t)(off_t)result_offset != result_offset) {
        free(result);
        goto fail;
    }

    n = pread(fd, result, (size_t)remaining, (off_t)result_offset);
    if (n <= 0) {
        free(result);
        goto fail;
    }
    result[n] = '\0';
    char* terminator = memchr(result, '\0', (size_t)n);
    if (!terminator) result[n] = '\0';

    free(loads);
    close(fd);
    return result;

fail:
    free(loads);
    close(fd);
    return NULL;
}

static int build_library_paths(
    const char* program_path,
    const char* inherited_library_path,
    char* const envp[],
    char** normalized_environment_path_out,
    char** loader_path_out
) {
    *normalized_environment_path_out = NULL;
    *loader_path_out = NULL;

    path_vec_t paths = {0};
    if (append_library_path_list(&paths, inherited_library_path, NULL, envp) != 0) {
        path_vec_free(&paths);
        return -1;
    }

    char* normalized = path_vec_join(&paths);
    if (!normalized) {
        path_vec_free(&paths);
        return -1;
    }

    char* embedded = read_elf_dynamic_search_path(program_path);
    if (embedded && *embedded) {
        char* origin = directory_of_path(program_path);
        if (!origin || append_library_path_list(&paths, embedded, origin, envp) != 0) {
            free(origin);
            free(embedded);
            free(normalized);
            path_vec_free(&paths);
            return -1;
        }
        free(origin);
    }
    free(embedded);

    char* loader = path_vec_join(&paths);
    path_vec_free(&paths);
    if (!loader) {
        free(normalized);
        return -1;
    }

    *normalized_environment_path_out = normalized;
    *loader_path_out = loader;
    return 0;
}

static int prepare_wrap(
    const char* requested_path,
    char* const argv[],
    char* const envp[],
    int search_path,
    char** resolved_target_out,
    owned_vec_t* wrapped_argv_out,
    owned_vec_t* wrapped_env_out
) {
    memset(wrapped_argv_out, 0, sizeof(*wrapped_argv_out));
    memset(wrapped_env_out, 0, sizeof(*wrapped_env_out));
    *resolved_target_out = NULL;

#if !EXEC_WRAP_ENABLE
    (void) requested_path;
    (void) argv;
    (void) envp;
    (void) search_path;
    return 0;
#else
    tracef("prepare_wrap requested: %s", requested_path);

    char canon_req[PATH_MAX];
    requested_path = canonicalize_android_user_path_exec(
        requested_path,
        canon_req,
        sizeof(canon_req)
    );

    char* ld_linux = resolve_ld_linux_path();
    const char* inherited_library_path = runtime_env_get_from(envp, "LD_LIBRARY_PATH");
    const char* preload = runtime_env_get_from(envp, "LD_PRELOAD");

    if (!ld_linux || !*ld_linux || !inherited_library_path || !*inherited_library_path) {
        tracef("prepare_wrap skip %s: ld_linux=%s, lib_path=%s", requested_path ? requested_path : "(null)", ld_linux ? ld_linux : "(null)", inherited_library_path ? inherited_library_path : "(null)");
        free(ld_linux);
        return 0;
    }

    char* resolved = search_path ? resolve_from_path(requested_path, envp) : redirect_virtual_exec_path(requested_path, envp);
    if (!resolved) {
        tracef("prepare_wrap skip %s: unable to resolve target path", requested_path ? requested_path : "(null)");
        free(ld_linux);
        return 0;
    }

    if (search_path && resolved) {
        char* redirected = redirect_virtual_exec_path(resolved, envp);

        if (!redirected) {
            free(resolved);
            free(ld_linux);
            return -1;
        }

        free(resolved);
        resolved = redirected;
    }

    char* replacement = resolve_glibc_bin_replacement(resolved, envp);
    if (replacement) {
        free(resolved);
        resolved = replacement;
    }

    int physical_canonical_readlink =
        readlink_argv_requests_physical_canonical(resolved, argv);

    if (should_skip_common(resolved, ld_linux)) {
        tracef("prepare_wrap skip %s -> %s: explicitly skipped (same string or android linker/system)", requested_path, resolved);
        free(resolved);
        free(ld_linux);
        return 0;
    }

    exec_target_kind_t kind = KIND_NONE;
    char* program_path = NULL;
    const char* script_argument = NULL;
    const char* script_path = NULL;
    shebang_info_t shebang;
    memset(&shebang, 0, sizeof(shebang));

    /*
     * ldconfig on Android:
     * ldconfig is a static ELF that tries to update /etc/ld.so.cache.
     * On Android, untrusted_app SELinux policy forbids direct execve() on
     * files in /data/data, and dynamic linking in Cosmic IDE uses explicit
     * LD_LIBRARY_PATH rather than ld.so.cache. Stub ldconfig to /usr/bin/true
     * so pacman transactions and hooks succeed with exit code 0.
     */
    const char* base_name = base_name_const(resolved);
    if (base_name && strcmp(base_name, "ldconfig") == 0) {
        const char* app_root = runtime_env_get_from(envp, "APP_FILES_DIR");
        char* true_bin = NULL;
        if (app_root && *app_root) {
            true_bin = join_path2(app_root, "usr/bin/true");
            if (!true_bin || !is_readable_elf_file(true_bin)) {
                free(true_bin);
                true_bin = join_path2(app_root, "bin/true");
            }
        }
        if (!true_bin || !is_readable_elf_file(true_bin)) {
            free(true_bin);
            true_bin = duplicate_string("/usr/bin/true");
        }
        if (true_bin && is_readable_elf_file(true_bin)) {
            tracef("stub ldconfig %s -> %s", resolved, true_bin);
            free(resolved);
            resolved = true_bin;
        } else {
            free(true_bin);
        }
    }

    if (is_probably_elf_file(resolved)) {
        int has_interpreter = elf_has_program_interpreter(resolved);
        if (has_interpreter == 1) {
            kind = KIND_ELF;
            program_path = duplicate_string(resolved);
        } else if (has_interpreter == 0) {
            char* static_loader = resolve_static_loader_path();
            if (static_loader) {
                tracef("wrap static ELF %s -> %s via %s", requested_path, resolved, static_loader);
                free(ld_linux);
                ld_linux = static_loader;
                kind = KIND_ELF;
                program_path = duplicate_string(resolved);
            } else {
                tracef("skip %s -> %s: static ELF has no PT_INTERP and static_loader missing", requested_path, resolved);
                *resolved_target_out = resolved;
                free(ld_linux);
                return 0;
            }
        } else {
            tracef("skip %s -> %s: malformed or unsupported ELF", requested_path, resolved);
            *resolved_target_out = resolved;
            free(ld_linux);
            return 0;
        }
    }

#if EXEC_WRAP_ENABLE_SCRIPT_WRAP
    if (kind == KIND_NONE) {
        int shebang_result = read_script_shebang(resolved, &shebang);

        if (shebang_result == 1) {
            /*
             * Preserve the old shell-specialization behavior. It deliberately
             * replaces /system/bin/sh and similar Android interpreters with a
             * compatible glibc shell.
             */
            if (shebang_uses_shell(shebang.line)) {
                program_path = resolve_script_shell(envp);
            } else {
                program_path = resolve_script_interpreter(&shebang, envp);
                if (program_path && shebang.has_argument) {
                    script_argument = shebang.argument;
                }
            }

            if (program_path) {
                kind = KIND_SCRIPT;
                script_path = resolved;
            }
        } else if (shebang_result < 0) {
            tracef(
                "skip malformed script %s -> %s: errno=%d (%s)",
                requested_path,
                resolved,
                errno,
                strerror(errno)
            );
        }
    }
#endif

    if (kind == KIND_NONE || !program_path) {
        tracef("skip %s -> %s: non-ELF target delegated", requested_path, resolved);
        free(program_path);
        *resolved_target_out = resolved;
        free(ld_linux);
        return 0;
    }

    const char* loader_argv0 = NULL;
    if (kind == KIND_ELF) {
        loader_argv0 = argv && argv[0] && *argv[0]
            ? argv[0]
            : program_path;
    } else if (kind == KIND_SCRIPT) {
        loader_argv0 = argv && argv[0] && *argv[0]
            ? argv[0]
            : (script_path ? script_path : program_path);
    }

    const char* target_identity_path = (kind == KIND_SCRIPT && script_path)
        ? script_path
        : program_path;
    char* executable_identity = absolute_canonical_path(target_identity_path);
    char* loader_identity = absolute_canonical_path(ld_linux);
    if (!executable_identity || !loader_identity) {
        free(executable_identity);
        free(loader_identity);
        free(program_path);
        free(resolved);
        free(ld_linux);
        errno = ENOMEM;
        return -1;
    }

    char* normalized_library_path = NULL;
    char* loader_library_path = NULL;
    if (build_library_paths(
            program_path,
            inherited_library_path,
            envp,
            &normalized_library_path,
            &loader_library_path
        ) != 0) {
        free(executable_identity);
        free(loader_identity);
        free(program_path);
        free(resolved);
        free(ld_linux);
        return -1;
    }

    if (build_wrapped_argv(
            ld_linux,
            loader_argv0,
            loader_library_path,
            preload,
            program_path,
            script_argument,
            script_path,
            argv,
            wrapped_argv_out
        ) != 0) {
        free(normalized_library_path);
        free(loader_library_path);
        free(executable_identity);
        free(loader_identity);
        free(program_path);
        free(resolved);
        free(ld_linux);
        return -1;
    }

    if (build_child_env(
            envp,
            normalized_library_path,
            preload,
            executable_identity,
            loader_identity,
            physical_canonical_readlink,
            wrapped_env_out
        ) != 0) {
        owned_vec_free(wrapped_argv_out);
        free(normalized_library_path);
        free(loader_library_path);
        free(executable_identity);
        free(loader_identity);
        free(program_path);
        free(resolved);
        free(ld_linux);
        return -1;
    }

    if (kind == KIND_SCRIPT) {
        tracef(
            "wrap script %s -> %s via interpreter %s%s%s and linker %s; identity=%s",
            requested_path,
            resolved,
            program_path,
            script_argument ? " with argument " : "",
            script_argument ? script_argument : "",
            ld_linux,
            executable_identity
        );
    } else {
        tracef(
            "wrap ELF %s -> %s via %s; argv0=%s identity=%s",
            requested_path,
            resolved,
            ld_linux,
            loader_argv0,
            executable_identity
        );
    }

    free(normalized_library_path);
    free(loader_library_path);
    free(executable_identity);
    free(loader_identity);
    free(program_path);
    free(ld_linux);
    *resolved_target_out = resolved;
    return 1;
#endif
}

static void cleanup_prepare(char* resolved_target, owned_vec_t* wrapped_argv, owned_vec_t* wrapped_env) {
    free(resolved_target);
    owned_vec_free(wrapped_argv);
    owned_vec_free(wrapped_env);
}

int execve(const char* pathname, char* const argv[], char* const envp[]) {
    tracef("execve requested: pathname=%s", pathname);
    execve_fn_t real_execve = REAL(execve, execve_fn_t);

    char* compat_loader = resolve_compat_loader_alias(pathname);
    if (compat_loader) {
        int rc = real_execve(compat_loader, argv, envp);
        int saved_errno = errno;
        free(compat_loader);
        errno = saved_errno;
        return rc;
    }

    char* resolved = NULL;
    owned_vec_t wrapped_argv;
    owned_vec_t wrapped_env;

    int prep = prepare_wrap(pathname, argv, envp, 0, &resolved, &wrapped_argv, &wrapped_env);
    tracef("execve prepare_wrap for %s returned %d (resolved=%s)", pathname, prep, resolved ? resolved : "null");
    if (prep < 0) return -1;
    if (prep == 0) {
        const char* target = resolved ? resolved : pathname;
        int delegated = delegate_android_execve_if_needed(real_execve, target, argv, envp, 0);
        if (delegated != 0) {
            free(resolved);
            return delegated;
        }
        tracef("execve calling real_execve(%s)", target);
        int rc = real_execve(target, argv, envp);
        int saved = errno;
        tracef("execve real_execve(%s) returned %d (errno=%d %s)", target, rc, saved, strerror(saved));
        free(resolved);
        errno = saved;
        return rc;
    }

    const char* ld_linux = wrapped_argv.items[0];
    tracef("execve wrapping with ld_linux=%s", ld_linux);

    int rc = real_execve(ld_linux, wrapped_argv.items, wrapped_env.items);
    int saved_errno = errno;

    cleanup_prepare(resolved, &wrapped_argv, &wrapped_env);
    errno = saved_errno;
    return rc;
}

int execv(const char* pathname, char* const argv[]) {
    return execve(pathname, argv, environ);
}

int execvp(const char* file, char* const argv[]) {
    execve_fn_t real_execve = REAL(execve, execve_fn_t);

    char* compat_loader = resolve_compat_loader_alias(file);
    if (compat_loader) {
        int rc = real_execve(compat_loader, argv, environ);
        int saved_errno = errno;
        free(compat_loader);
        errno = saved_errno;
        return rc;
    }
    char* resolved = NULL;
    owned_vec_t wrapped_argv;
    owned_vec_t wrapped_env;

    int prep = prepare_wrap(file, argv, environ, !path_has_slash(file), &resolved, &wrapped_argv, &wrapped_env);
    if (prep < 0) return -1;
    if (prep == 0) {
        const char* target = resolved ? resolved : file;
        int delegated = delegate_android_execve_if_needed(real_execve, target, argv, environ, 0);
        if (delegated != 0) {
            free(resolved);
            return delegated;
        }
        int rc = real_execve(target, argv, environ);
        int saved = errno;
        free(resolved);
        errno = saved;
        return rc;
    }

    const char* ld_linux = wrapped_argv.items[0];

    int rc = real_execve(ld_linux, wrapped_argv.items, wrapped_env.items);
    int saved_errno = errno;

    cleanup_prepare(resolved, &wrapped_argv, &wrapped_env);
    errno = saved_errno;
    return rc;
}

int execvpe(const char* file, char* const argv[], char* const envp[]) {
    execve_fn_t real_execve = REAL(execve, execve_fn_t);

    char* compat_loader = resolve_compat_loader_alias(file);
    if (compat_loader) {
        int rc = real_execve(compat_loader, argv, envp);
        int saved_errno = errno;
        free(compat_loader);
        errno = saved_errno;
        return rc;
    }
    char* resolved = NULL;
    owned_vec_t wrapped_argv;
    owned_vec_t wrapped_env;

    int prep = prepare_wrap(file, argv, envp, !path_has_slash(file), &resolved, &wrapped_argv, &wrapped_env);
    if (prep < 0) return -1;
    if (prep == 0) {
        const char* target = resolved ? resolved : file;
        int delegated = delegate_android_execve_if_needed(real_execve, target, argv, envp, 0);
        if (delegated != 0) {
            free(resolved);
            return delegated;
        }
        int rc = real_execve(target, argv, envp);
        int saved_errno = errno;
        free(resolved);
        errno = saved_errno;
        return rc;
    }

    const char* ld_linux = wrapped_argv.items[0];

    int rc = real_execve(ld_linux, wrapped_argv.items, wrapped_env.items);
    int saved_errno = errno;

    cleanup_prepare(resolved, &wrapped_argv, &wrapped_env);
    errno = saved_errno;
    return rc;
}

static char** collect_exec_args_from_va(const char* arg0, va_list ap, char*** envp_out, int has_env_after_null) {
    size_t capacity = 8;
    size_t count = 0;
    char** argv = (char**) calloc(capacity, sizeof(char*));
    if (!argv) {
        errno = ENOMEM;
        return NULL;
    }

    if (arg0) argv[count++] = (char*) arg0;

    while (1) {
        char* arg = va_arg(ap, char*);
        if (!arg) break;

        if (count + 2 > capacity) {
            capacity *= 2;
            char** grown = (char**) realloc(argv, capacity * sizeof(char*));
            if (!grown) {
                free(argv);
                errno = ENOMEM;
                return NULL;
            }
            argv = grown;
        }

        argv[count++] = arg;
    }

    argv[count] = NULL;

    if (has_env_after_null && envp_out) {
        *envp_out = va_arg(ap, char**);
    }

    return argv;
}

int execl(const char* pathname, const char* arg, ...) {
    va_list ap;
    va_start(ap, arg);
    char** argv = collect_exec_args_from_va(arg, ap, NULL, 0);
    va_end(ap);
    if (!argv) return -1;

    int rc = execve(pathname, argv, environ);
    int saved_errno = errno;
    free(argv);
    errno = saved_errno;
    return rc;
}

int execlp(const char* file, const char* arg, ...) {
    va_list ap;
    va_start(ap, arg);
    char** argv = collect_exec_args_from_va(arg, ap, NULL, 0);
    va_end(ap);
    if (!argv) return -1;

    int rc = execvp(file, argv);
    int saved_errno = errno;
    free(argv);
    errno = saved_errno;
    return rc;
}

int execle(const char* pathname, const char* arg, ...) {
    va_list ap;
    va_start(ap, arg);
    char** envp = NULL;
    char** argv = collect_exec_args_from_va(arg, ap, &envp, 1);
    va_end(ap);
    if (!argv) return -1;

    int rc = execve(pathname, argv, envp);
    int saved_errno = errno;
    free(argv);
    errno = saved_errno;
    return rc;
}

int __execve(
    const char* pathname,
    char* const argv[],
    char* const envp[]
) {
    return execve(pathname, argv, envp);
}

int __execv(
    const char* pathname,
    char* const argv[]
) {
    return execve(pathname, argv, environ);
}

int fexecve(
    int fd,
    char* const argv[],
    char* const envp[]
) {
    if (fd < 0) {
        errno = EBADF;
        return -1;
    }

    char path[64];
    int length = snprintf(
        path,
        sizeof(path),
        "/proc/self/fd/%d",
        fd
    );

    if (length < 0 || (size_t)length >= sizeof(path)) {
        errno = ENAMETOOLONG;
        return -1;
    }

    /*
     * Keep fd open across the loader exec. The shell or ELF loader must still
     * be able to access /proc/self/fd/<fd>.
     */
    int flags = fcntl(fd, F_GETFD);
    if (flags == -1) return -1;

    if ((flags & FD_CLOEXEC) != 0 &&
        fcntl(fd, F_SETFD, flags & ~FD_CLOEXEC) == -1) {
        return -1;
    }

    int result = execve(path, argv, envp);
    int saved_errno = errno;

    if ((flags & FD_CLOEXEC) != 0) {
        (void)fcntl(fd, F_SETFD, flags);
    }

    errno = saved_errno;
    return result;
}

int posix_spawn(
    pid_t* pid,
    const char* path,
    const posix_spawn_file_actions_t* file_actions,
    const posix_spawnattr_t* attrp,
    char* const argv[],
    char* const envp[]
) {
    tracef("posix_spawn requested: path=%s", path);
    posix_spawn_fn_t real_posix_spawn = REAL(posix_spawn, posix_spawn_fn_t);

    char* compat_loader = resolve_compat_loader_alias(path);
    if (compat_loader) {
        int rc = real_posix_spawn(
            pid,
            compat_loader,
            file_actions,
            attrp,
            argv,
            envp
        );
        free(compat_loader);
        return rc;
    }

    char* resolved = NULL;
    owned_vec_t wrapped_argv;
    owned_vec_t wrapped_env;

    int prep = prepare_wrap(path, argv, envp, 0, &resolved, &wrapped_argv, &wrapped_env);
    tracef("posix_spawn prepare_wrap for %s returned %d (resolved=%s)", path, prep, resolved ? resolved : "null");
    if (prep < 0) return errno ? errno : ENOMEM;
    if (prep == 0) {
        const char* target = resolved ? resolved : path;
        int delegated = delegate_android_spawn_if_needed(real_posix_spawn, pid, target, file_actions, attrp, argv, envp, 0);
        if (delegated != 0) {
            free(resolved);
            return delegated == -1 ? 0 : delegated;
        }
        tracef("posix_spawn calling real_posix_spawn(%s)", target);
        int rc = real_posix_spawn(pid, target, file_actions, attrp, argv, envp);
        tracef("posix_spawn real_posix_spawn(%s) returned %d (errno=%d)", target, rc, errno);
        free(resolved);
        return rc;
    }

    const char* ld_linux = wrapped_argv.items[0];
    tracef("posix_spawn wrapping with ld_linux=%s", ld_linux);

    int rc = real_posix_spawn(pid, ld_linux, file_actions, attrp, wrapped_argv.items, wrapped_env.items);

    cleanup_prepare(resolved, &wrapped_argv, &wrapped_env);
    return rc;
}

int posix_spawnp(
    pid_t* pid,
    const char* file,
    const posix_spawn_file_actions_t* file_actions,
    const posix_spawnattr_t* attrp,
    char* const argv[],
    char* const envp[]
) {
    tracef("posix_spawnp requested: file=%s", file);
    posix_spawn_fn_t real_posix_spawn = REAL(posix_spawn, posix_spawn_fn_t);
    posix_spawn_fn_t real_posix_spawnp = REAL(posix_spawnp, posix_spawn_fn_t);

    char* compat_loader = resolve_compat_loader_alias(file);
    if (compat_loader) {
        int rc = real_posix_spawn(
            pid,
            compat_loader,
            file_actions,
            attrp,
            argv,
            envp
        );
        free(compat_loader);
        return rc;
    }
    char* resolved = NULL;
    owned_vec_t wrapped_argv;
    owned_vec_t wrapped_env;

    int prep = prepare_wrap(file, argv, envp, !path_has_slash(file), &resolved, &wrapped_argv, &wrapped_env);
    tracef("posix_spawnp prepare_wrap for %s returned %d (resolved=%s)", file, prep, resolved ? resolved : "null");
    if (prep < 0) return errno ? errno : ENOMEM;
    if (prep == 0) {
        const char* target = resolved ? resolved : file;
        int delegated = delegate_android_spawn_if_needed(real_posix_spawnp, pid, target, file_actions, attrp, argv, envp, !path_has_slash(target));
        if (delegated != 0) {
            free(resolved);
            return delegated == -1 ? 0 : delegated;
        }
        tracef("posix_spawnp calling real_posix_spawnp(%s)", target);
        int rc = real_posix_spawnp(pid, target, file_actions, attrp, argv, envp);
        tracef("posix_spawnp real_posix_spawnp(%s) returned %d (errno=%d)", target, rc, errno);
        free(resolved);
        return rc;
    }

    const char* ld_linux = wrapped_argv.items[0];
    tracef("posix_spawnp wrapping with ld_linux=%s", ld_linux);

    int rc = real_posix_spawn(pid, ld_linux, file_actions, attrp, wrapped_argv.items, wrapped_env.items);

    cleanup_prepare(resolved, &wrapped_argv, &wrapped_env);
    return rc;
}


/*
 * glibc's popen() and system() call the hidden libc symbol __posix_spawn
 * directly with /bin/sh. Hidden intra-libc calls cannot be interposed through
 * LD_PRELOAD, so virtual /bin paths never reach the exec/spawn wrappers above.
 *
 * Implement these public entry points here and deliberately call this file's
 * posix_spawn() wrapper. That gives /bin/sh the same virtual-root and custom
 * ld-linux treatment as every other executable.
 */
typedef struct popen_child_entry {
    FILE* stream;
    pid_t pid;
    int fd;
    struct popen_child_entry* next;
} popen_child_entry_t;

static pthread_mutex_t popen_children_lock = PTHREAD_MUTEX_INITIALIZER;
static popen_child_entry_t* popen_children = NULL;

static int parse_popen_mode(
    const char* mode,
    int* reading_out,
    int* cloexec_out
) {
    if (!mode || !*mode || !reading_out || !cloexec_out) {
        errno = EINVAL;
        return -1;
    }

    int reading = 0;
    int writing = 0;
    int cloexec = 0;

    for (const char* p = mode; *p; p++) {
        switch (*p) {
            case 'r':
                if (reading) {
                    errno = EINVAL;
                    return -1;
                }
                reading = 1;
                break;
            case 'w':
                if (writing) {
                    errno = EINVAL;
                    return -1;
                }
                writing = 1;
                break;
            case 'e':
                cloexec = 1;
                break;
            default:
                errno = EINVAL;
                return -1;
        }
    }

    if (reading == writing) {
        errno = EINVAL;
        return -1;
    }

    *reading_out = reading;
    *cloexec_out = cloexec;
    return 0;
}

static int add_existing_popen_closes(
    posix_spawn_file_actions_t* actions,
    int preserved_fd
) {
    for (popen_child_entry_t* entry = popen_children;
         entry;
         entry = entry->next) {
        if (entry->fd == preserved_fd) continue;

        int rc = posix_spawn_file_actions_addclose(actions, entry->fd);
        if (rc != 0 && rc != EBADF) return rc;
    }

    return 0;
}

static int register_popen_child(FILE* stream, pid_t pid, int fd) {
    popen_child_entry_t* entry = calloc(1, sizeof(*entry));
    if (!entry) {
        errno = ENOMEM;
        return -1;
    }

    entry->stream = stream;
    entry->pid = pid;
    entry->fd = fd;

    pthread_mutex_lock(&popen_children_lock);
    entry->next = popen_children;
    popen_children = entry;
    pthread_mutex_unlock(&popen_children_lock);
    return 0;
}

static popen_child_entry_t* take_popen_child(FILE* stream) {
    pthread_mutex_lock(&popen_children_lock);

    popen_child_entry_t** cursor = &popen_children;
    while (*cursor) {
        if ((*cursor)->stream == stream) {
            popen_child_entry_t* found = *cursor;
            *cursor = found->next;
            found->next = NULL;
            pthread_mutex_unlock(&popen_children_lock);
            return found;
        }
        cursor = &(*cursor)->next;
    }

    pthread_mutex_unlock(&popen_children_lock);
    return NULL;
}

FILE* popen(const char* command, const char* mode) {
    if (!command) {
        errno = EINVAL;
        return NULL;
    }

    int reading = 0;
    int keep_cloexec = 0;
    if (parse_popen_mode(mode, &reading, &keep_cloexec) != 0) {
        return NULL;
    }

    int pipe_fds[2];
    if (pipe2(pipe_fds, O_CLOEXEC) != 0) {
        return NULL;
    }

    const int parent_end = reading ? pipe_fds[0] : pipe_fds[1];
    const int child_end = reading ? pipe_fds[1] : pipe_fds[0];
    const int child_target = reading ? STDOUT_FILENO : STDIN_FILENO;

    posix_spawn_file_actions_t actions;
    int rc = posix_spawn_file_actions_init(&actions);
    if (rc != 0) {
        close(pipe_fds[0]);
        close(pipe_fds[1]);
        errno = rc;
        return NULL;
    }

    rc = posix_spawn_file_actions_adddup2(&actions, child_end, child_target);
    if (rc == 0) {
        rc = posix_spawn_file_actions_addclose(&actions, parent_end);
    }
    if (rc == 0 && child_end != child_target) {
        rc = posix_spawn_file_actions_addclose(&actions, child_end);
    }

    pid_t pid = -1;
    if (rc == 0) {
        /*
         * Keep the registry stable while the close actions are copied and the
         * child is spawned, matching the no-leaked-popen-stream requirement.
         */
        pthread_mutex_lock(&popen_children_lock);
        rc = add_existing_popen_closes(&actions, child_target);
        if (rc == 0) {
            char* const shell_argv[] = {
                (char*)"sh",
                (char*)"-c",
                (char*)"--",
                (char*)command,
                NULL
            };

            rc = posix_spawn(
                &pid,
                "/bin/sh",
                &actions,
                NULL,
                shell_argv,
                environ
            );
        }
        pthread_mutex_unlock(&popen_children_lock);
    }

    posix_spawn_file_actions_destroy(&actions);
    close(child_end);

    if (rc != 0) {
        close(parent_end);
        errno = rc;
        tracef("popen failed command=%s errno=%d (%s)", command, rc, strerror(rc));
        return NULL;
    }

    if (!keep_cloexec) {
        int flags = fcntl(parent_end, F_GETFD);
        if (flags == -1 || fcntl(parent_end, F_SETFD, flags & ~FD_CLOEXEC) == -1) {
            int saved_errno = errno;
            close(parent_end);
            (void)waitpid(pid, NULL, 0);
            errno = saved_errno;
            return NULL;
        }
    }

    FILE* stream = fdopen(parent_end, reading ? "r" : "w");
    if (!stream) {
        int saved_errno = errno;
        close(parent_end);
        (void)waitpid(pid, NULL, 0);
        errno = saved_errno;
        return NULL;
    }

    if (register_popen_child(stream, pid, parent_end) != 0) {
        int saved_errno = errno;
        fclose(stream);
        (void)waitpid(pid, NULL, 0);
        errno = saved_errno;
        return NULL;
    }

    tracef("popen command via wrapped /bin/sh: pid=%ld command=%s", (long)pid, command);
    return stream;
}

int pclose(FILE* stream) {
    popen_child_entry_t* entry = take_popen_child(stream);
    if (!entry) {
        int (*real_pclose)(FILE*) = REAL(pclose, int (*)(FILE*));
        return real_pclose(stream);
    }

    pid_t pid = entry->pid;
    free(entry);

    int close_rc = fclose(stream);
    int close_errno = errno;

    int status = 0;
    pid_t waited;
    do {
        waited = waitpid(pid, &status, 0);
    } while (waited == -1 && errno == EINTR);

    if (waited == -1) return -1;
    if (close_rc != 0) {
        errno = close_errno;
        return -1;
    }

    return status;
}

int system(const char* command) {
    if (!command) {
        char* shell = redirect_virtual_exec_path("/bin/sh", environ);
        if (!shell) return 0;
        int available = is_readable_dynamic_elf_file(shell);
        free(shell);
        return available ? 1 : 0;
    }

    char* const shell_argv[] = {
        (char*)"sh",
        (char*)"-c",
        (char*)"--",
        (char*)command,
        NULL
    };

    pid_t pid = -1;
    int rc = posix_spawn(
        &pid,
        "/bin/sh",
        NULL,
        NULL,
        shell_argv,
        environ
    );
    if (rc != 0) {
        errno = rc;
        tracef("system failed command=%s errno=%d (%s)", command, rc, strerror(rc));
        return -1;
    }

    int status = 0;
    pid_t waited;
    do {
        waited = waitpid(pid, &status, 0);
    } while (waited == -1 && errno == EINTR);

    if (waited == -1) return -1;
    return status;
}


/*
 * dlopen() receives absolute paths from language runtimes after the process has
 * already started (Perl XSLoader is a common example). The ELF loader does not
 * route those paths through open()/stat() interposers, so translate them before
 * delegating to the real loader.
 */
void* dlopen(const char* filename, int flags) {
    dlopen_fn_t real_dlopen = REAL(dlopen, dlopen_fn_t);
    if (!filename || filename[0] != '/') return real_dlopen(filename, flags);

    static __thread int redirecting_dlopen = 0;
    if (redirecting_dlopen) return real_dlopen(filename, flags);

    redirecting_dlopen = 1;
    char* redirected = redirect_virtual_exec_path(filename, environ);
    void* handle = redirected ? real_dlopen(redirected, flags) : NULL;
    int saved_errno = errno;

    if (redirected && strcmp(filename, redirected) != 0) {
        tracef("dlopen path %s -> %s", filename, redirected);
    }

    free(redirected);
    redirecting_dlopen = 0;
    errno = saved_errno;
    return handle;
}
