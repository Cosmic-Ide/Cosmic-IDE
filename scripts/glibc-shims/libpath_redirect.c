#define _GNU_SOURCE
#define _LARGEFILE64_SOURCE

#include "exec_wrap.h"
#include "fake_root.h"

#include <dlfcn.h>
#include <dirent.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stddef.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/inotify.h>
#include <sys/socket.h>
#include <sys/un.h>
#include <sys/xattr.h>
#include <sys/stat.h>
#include <sys/statfs.h>
#include <sys/statvfs.h>
#include <sys/syscall.h>
#include <sys/time.h>
#include <sys/types.h>
#include <time.h>
#include <unistd.h>
#include <utime.h>

#ifndef PATH_MAX
#define PATH_MAX 4096
#endif

#define REDIR_BUF_SIZE PATH_MAX
#define ARRAY_LEN(a) (sizeof(a) / sizeof((a)[0]))

#define APP_FILES_DIR_DEFAULT "/data/data/org.cosmicide/files/glibc"
#define PHYSICAL_CANONICAL_ENV "PATH_REDIRECT_PHYSICAL_CANONICAL"

/* ------------------------------------------------------------------------- */
/* RTLD_NEXT symbol lookup                                                    */
/* ------------------------------------------------------------------------- */

static void* lookup_next_symbol(const char* name) {
    dlerror();
    return dlsym(RTLD_NEXT, name);
}

static void require_symbol_or_abort(const char* name, void* symbol) {
    if (symbol != NULL) return;
    fprintf(stderr, "path_redirect: failed to resolve symbol: %s\n", name);
    abort();
}

#define DECLARE_REAL_SYMBOL(sym)                                      \
    static void* real_##sym##_ptr = NULL;                             \
    static pthread_once_t real_##sym##_once = PTHREAD_ONCE_INIT;      \
    static void init_##sym(void) {                                    \
        __atomic_store_n(&real_##sym##_ptr, lookup_next_symbol(#sym), __ATOMIC_RELEASE); \
    }                                                                 \
    __attribute__((unused)) static inline void* get_##sym(int required) { \
        void* ptr = __atomic_load_n(&real_##sym##_ptr, __ATOMIC_ACQUIRE); \
        if (__builtin_expect(ptr == NULL, 0)) {                       \
            pthread_once(&real_##sym##_once, init_##sym);             \
            ptr = __atomic_load_n(&real_##sym##_ptr, __ATOMIC_ACQUIRE); \
        }                                                             \
        if (required) require_symbol_or_abort(#sym, ptr);             \
        return ptr;                                                   \
    }

#define REAL(sym, type) ((type)get_##sym(1))
#define OPT_REAL(sym, type) ((type)get_##sym(0))

DECLARE_REAL_SYMBOL(access)
DECLARE_REAL_SYMBOL(bind)
DECLARE_REAL_SYMBOL(connect)
DECLARE_REAL_SYMBOL(canonicalize_file_name)
DECLARE_REAL_SYMBOL(chdir)
DECLARE_REAL_SYMBOL(fchdir)
DECLARE_REAL_SYMBOL(chmod)
DECLARE_REAL_SYMBOL(chown)
DECLARE_REAL_SYMBOL(creat)
DECLARE_REAL_SYMBOL(eaccess)
DECLARE_REAL_SYMBOL(euidaccess)
DECLARE_REAL_SYMBOL(creat64)
DECLARE_REAL_SYMBOL(faccessat)
DECLARE_REAL_SYMBOL(faccessat2)
DECLARE_REAL_SYMBOL(fchmodat)
DECLARE_REAL_SYMBOL(fchownat)
DECLARE_REAL_SYMBOL(fopen)
DECLARE_REAL_SYMBOL(fopen64)
DECLARE_REAL_SYMBOL(freopen)
DECLARE_REAL_SYMBOL(freopen64)
DECLARE_REAL_SYMBOL(fstat)
DECLARE_REAL_SYMBOL(fstat64)
DECLARE_REAL_SYMBOL(fstatat)
DECLARE_REAL_SYMBOL(fstatat64)
DECLARE_REAL_SYMBOL(futimesat)
DECLARE_REAL_SYMBOL(getauxval)
DECLARE_REAL_SYMBOL(pathconf)
DECLARE_REAL_SYMBOL(getxattr)
DECLARE_REAL_SYMBOL(lgetxattr)
DECLARE_REAL_SYMBOL(listxattr)
DECLARE_REAL_SYMBOL(llistxattr)
DECLARE_REAL_SYMBOL(inotify_add_watch)
DECLARE_REAL_SYMBOL(lchown)
DECLARE_REAL_SYMBOL(link)
DECLARE_REAL_SYMBOL(linkat)
DECLARE_REAL_SYMBOL(lstat)
DECLARE_REAL_SYMBOL(lstat64)
DECLARE_REAL_SYMBOL(lutimes)
DECLARE_REAL_SYMBOL(mkdir)
DECLARE_REAL_SYMBOL(mkdirat)
DECLARE_REAL_SYMBOL(mkfifo)
DECLARE_REAL_SYMBOL(mkfifoat)
DECLARE_REAL_SYMBOL(mknod)
DECLARE_REAL_SYMBOL(mknodat)
DECLARE_REAL_SYMBOL(mkdtemp)
DECLARE_REAL_SYMBOL(mkstemp)
DECLARE_REAL_SYMBOL(mkostemp)
DECLARE_REAL_SYMBOL(mkstemps)
DECLARE_REAL_SYMBOL(mkostemps)
DECLARE_REAL_SYMBOL(mkstemp64)
DECLARE_REAL_SYMBOL(mkostemp64)
DECLARE_REAL_SYMBOL(mkstemps64)
DECLARE_REAL_SYMBOL(mkostemps64)
DECLARE_REAL_SYMBOL(open)
DECLARE_REAL_SYMBOL(open64)
DECLARE_REAL_SYMBOL(openat)
DECLARE_REAL_SYMBOL(openat64)
DECLARE_REAL_SYMBOL(__open_2)
DECLARE_REAL_SYMBOL(__open64_2)
DECLARE_REAL_SYMBOL(__openat_2)
DECLARE_REAL_SYMBOL(__openat64_2)
DECLARE_REAL_SYMBOL(opendir)
DECLARE_REAL_SYMBOL(readlink)
DECLARE_REAL_SYMBOL(readlinkat)
DECLARE_REAL_SYMBOL(__readlink_chk)
DECLARE_REAL_SYMBOL(__readlinkat_chk)
DECLARE_REAL_SYMBOL(realpath)
DECLARE_REAL_SYMBOL(remove)
DECLARE_REAL_SYMBOL(removexattr)
DECLARE_REAL_SYMBOL(lremovexattr)
DECLARE_REAL_SYMBOL(rename)
DECLARE_REAL_SYMBOL(renameat)
DECLARE_REAL_SYMBOL(renameat2)
DECLARE_REAL_SYMBOL(rmdir)
DECLARE_REAL_SYMBOL(scandir)
DECLARE_REAL_SYMBOL(scandirat)
DECLARE_REAL_SYMBOL(sendmsg)
DECLARE_REAL_SYMBOL(sendto)
DECLARE_REAL_SYMBOL(setxattr)
DECLARE_REAL_SYMBOL(lsetxattr)
DECLARE_REAL_SYMBOL(stat)
DECLARE_REAL_SYMBOL(stat64)
DECLARE_REAL_SYMBOL(statfs)
DECLARE_REAL_SYMBOL(statfs64)
DECLARE_REAL_SYMBOL(statvfs)
DECLARE_REAL_SYMBOL(statvfs64)
DECLARE_REAL_SYMBOL(statx)
DECLARE_REAL_SYMBOL(syscall)
DECLARE_REAL_SYMBOL(symlink)
DECLARE_REAL_SYMBOL(symlinkat)
DECLARE_REAL_SYMBOL(truncate)
DECLARE_REAL_SYMBOL(truncate64)
DECLARE_REAL_SYMBOL(unlink)
DECLARE_REAL_SYMBOL(unlinkat)
DECLARE_REAL_SYMBOL(utime)
DECLARE_REAL_SYMBOL(utimensat)
DECLARE_REAL_SYMBOL(utimes)
DECLARE_REAL_SYMBOL(__fxstat)
DECLARE_REAL_SYMBOL(__fxstat64)
DECLARE_REAL_SYMBOL(__fxstatat)
DECLARE_REAL_SYMBOL(__fxstatat64)
DECLARE_REAL_SYMBOL(__lxstat)
DECLARE_REAL_SYMBOL(__lxstat64)
DECLARE_REAL_SYMBOL(__rmdir)
DECLARE_REAL_SYMBOL(__unlink)
DECLARE_REAL_SYMBOL(__unlinkat)
DECLARE_REAL_SYMBOL(__xstat)
DECLARE_REAL_SYMBOL(__xstat64)

/*
 * Always use the next libc syscall implementation from internal fallbacks.
 * Calling syscall() here would re-enter this interposer, redirect paths twice,
 * and (for calls with fewer than six arguments) used to trigger varargs UB.
 */
static long real_syscall_call(
    long number,
    long argument1,
    long argument2,
    long argument3,
    long argument4,
    long argument5,
    long argument6
) {
    long (*fn)(long, ...) = REAL(syscall, long (*)(long, ...));
    return fn(
        number,
        argument1,
        argument2,
        argument3,
        argument4,
        argument5,
        argument6
    );
}

/* ------------------------------------------------------------------------- */
/* Debugging                                                                  */
/* ------------------------------------------------------------------------- */

static int path_redirect_debug_enabled(void) {
    static int cached = -1;
    int val = __atomic_load_n(&cached, __ATOMIC_ACQUIRE);
    if (__builtin_expect(val != -1, 1)) return val;
    const char* value = getenv("PATH_REDIRECT_DEBUG");
    int enabled = value != NULL && value[0] != '\0' && strcmp(value, "0") != 0;
    __atomic_store_n(&cached, enabled, __ATOMIC_RELEASE);
    return enabled;
}

static uid_t cached_app_uid(void) {
    static uid_t uid = (uid_t)-1;
    uid_t val = __atomic_load_n(&uid, __ATOMIC_ACQUIRE);
    if (__builtin_expect(val != (uid_t)-1, 1)) return val;
    val = (uid_t)real_syscall_call(SYS_getuid, 0, 0, 0, 0, 0, 0);
    __atomic_store_n(&uid, val, __ATOMIC_RELEASE);
    return val;
}

static gid_t cached_app_gid(void) {
    static gid_t gid = (gid_t)-1;
    gid_t val = __atomic_load_n(&gid, __ATOMIC_ACQUIRE);
    if (__builtin_expect(val != (gid_t)-1, 1)) return val;
    val = (gid_t)real_syscall_call(SYS_getgid, 0, 0, 0, 0, 0, 0);
    __atomic_store_n(&gid, val, __ATOMIC_RELEASE);
    return val;
}

static void debug_redirect(const char* operation, const char* from, const char* to) {
    if (!path_redirect_debug_enabled()) return;
    if (from == NULL || to == NULL || strcmp(from, to) == 0) return;
    fprintf(stderr, "path_redirect: %s %s -> %s\n", operation, from, to);
}

/* Kept for compatibility with the original implementation and its log labels. */
static void debug_path_operation(const char* operation, const char* from, const char* to) {
    debug_redirect(operation, from, to);
}


/*
 * GNU readlink -f/-e/-m canonicalizes a path component by component. Merely
 * redirecting lstat/readlink to the physical root leaves the printed spelling
 * virtual (for example /usr/bin/ldd). For canonicalizing readlink processes,
 * present the first virtual root component as a synthetic symlink whose target
 * is the corresponding physical app-root directory. The canonicalizer then
 * continues from that absolute physical target and naturally prints a physical
 * path. Ordinary readlink calls remain unchanged.
 */
static ssize_t copy_readlink_result(const char* target, char* out, size_t out_size);

static int environment_flag_enabled(const char* name, int* was_set) {
    const char* value = getenv(name);
    if (was_set != NULL) *was_set = value != NULL && value[0] != '\0';
    return value != NULL && value[0] != '\0' && strcmp(value, "0") != 0;
}

static const char* path_base_name(const char* path) {
    if (path == NULL) return "";
    const char* slash = strrchr(path, '/');
    return slash != NULL ? slash + 1 : path;
}

static int short_option_requests_canonicalization(const char* argument) {
    if (argument == NULL || argument[0] != '-' || argument[1] == '\0' ||
        argument[1] == '-') {
        return 0;
    }
    for (const char* p = argument + 1; *p != '\0'; ++p) {
        if (*p == 'f' || *p == 'e' || *p == 'm') return 1;
    }
    return 0;
}

static int detect_readlink_canonical_process(void) {
    int (*real_open_fn)(const char*, int, ...) =
        REAL(open, int (*)(const char*, int, ...));
    int fd = real_open_fn("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);
    if (fd < 0) return 0;

    char command_line[REDIR_BUF_SIZE];
    ssize_t count = read(fd, command_line, sizeof(command_line) - 1);
    int saved_errno = errno;
    close(fd);
    errno = saved_errno;
    if (count <= 0) return 0;
    command_line[count] = '\0';

    size_t offset = 0;
    const char* argv0 = command_line;
    size_t argv0_length = strnlen(argv0, (size_t)count);
    if (argv0_length == (size_t)count ||
        strcmp(path_base_name(argv0), "readlink") != 0) {
        return 0;
    }
    offset = argv0_length + 1;

    int parse_options = 1;
    while (offset < (size_t)count) {
        const char* argument = command_line + offset;
        size_t remaining = (size_t)count - offset;
        size_t length = strnlen(argument, remaining);
        if (length == remaining) break;
        offset += length + 1;

        if (!parse_options || argument[0] == '\0') continue;
        if (strcmp(argument, "--") == 0) {
            parse_options = 0;
            continue;
        }
        if (strcmp(argument, "--canonicalize") == 0 ||
            strcmp(argument, "--canonicalize-existing") == 0 ||
            strcmp(argument, "--canonicalize-missing") == 0 ||
            short_option_requests_canonicalization(argument)) {
            return 1;
        }
    }
    return 0;
}

static pthread_once_t readlink_canonical_once = PTHREAD_ONCE_INIT;
static int readlink_canonical_process = 0;

static void init_readlink_canonical_process(void) {
    readlink_canonical_process = detect_readlink_canonical_process();
}

static int physical_canonical_output_enabled(void) {
    int was_set = 0;
    int enabled = environment_flag_enabled(PHYSICAL_CANONICAL_ENV, &was_set);
    if (was_set) return enabled;
    pthread_once(&readlink_canonical_once, init_readlink_canonical_process);
    return readlink_canonical_process;
}

static int is_virtual_root_component(const char* path) {
    if (path == NULL) return 0;
    return strcmp(path, "/usr") == 0 ||
           strcmp(path, "/bin") == 0 ||
           strcmp(path, "/sbin") == 0 ||
           strcmp(path, "/lib") == 0 ||
           strcmp(path, "/lib64") == 0 ||
           strcmp(path, "/etc") == 0 ||
           strcmp(path, "/var") == 0 ||
           strcmp(path, "/run") == 0 ||
           strcmp(path, "/home") == 0 ||
           strcmp(path, "/tmp") == 0 ||
           strcmp(path, "/boot") == 0 ||
           strcmp(path, "/include32") == 0 ||
           strcmp(path, "/include") == 0 ||
           strcmp(path, "/local") == 0 ||
           strcmp(path, "/mnt") == 0 ||
           strcmp(path, "/opt") == 0 ||
           strcmp(path, "/root") == 0 ||
           strcmp(path, "/share") == 0 ||
           strcmp(path, "/srv") == 0;
}

static int should_synthesize_physical_root_symlink(
    const char* original,
    const char* redirected
) {
    return physical_canonical_output_enabled() &&
           is_virtual_root_component(original) &&
           redirected != NULL && strcmp(original, redirected) != 0;
}

static void spoof_stat_as_symlink(struct stat* st, const char* target) {
    st->st_mode = (st->st_mode & ~S_IFMT) | S_IFLNK | 0777;
    st->st_nlink = 1;
    st->st_size = (off_t)strlen(target);
}

#if defined(__USE_LARGEFILE64) || defined(_LARGEFILE64_SOURCE)
static void spoof_stat64_as_symlink(struct stat64* st, const char* target) {
    st->st_mode = (st->st_mode & ~S_IFMT) | S_IFLNK | 0777;
    st->st_nlink = 1;
    st->st_size = (off64_t)strlen(target);
}
#endif

static void spoof_statx_as_symlink(struct statx* st, const char* target) {
    st->stx_mode = (st->stx_mode & ~S_IFMT) | S_IFLNK | 0777;
    st->stx_nlink = 1;
    st->stx_size = (uint64_t)strlen(target);
}

static int copy_physical_canonical_target(
    const char* original,
    const char* redirected,
    char* out,
    size_t out_size,
    ssize_t* result
) {
    if (!should_synthesize_physical_root_symlink(original, redirected)) return 0;
    debug_path_operation("canonical-physical", original, redirected);
    *result = copy_readlink_result(redirected, out, out_size);
    return 1;
}

/* ------------------------------------------------------------------------- */
/* Executable identity virtualization                                         */
/* ------------------------------------------------------------------------- */

static int is_current_process_exe_path(const char* path) {
    if (path == NULL || path[0] == '\0') return 0;

    if (strcmp(path, "/proc/self/exe") == 0 ||
        strcmp(path, "/proc/thread-self/exe") == 0) {
        return 1;
    }

    if (strncmp(path, "/proc/", 6) != 0) return 0;

    const char* pid_start = path + 6;
    char* pid_end = NULL;
    errno = 0;
    long pid = strtol(pid_start, &pid_end, 10);
    if (errno != 0 || pid_end == pid_start || pid <= 0) return 0;
    if (strcmp(pid_end, "/exe") != 0) return 0;
    return pid == (long)getpid();
}

static ssize_t copy_readlink_result(const char* target, char* out, size_t out_size) {
    if (target == NULL) {
        errno = ENOENT;
        return -1;
    }
    if (out == NULL) {
        errno = EFAULT;
        return -1;
    }
    if (out_size == 0) {
        errno = EINVAL;
        return -1;
    }

    size_t target_len = strlen(target);
    size_t copy_len = target_len < out_size ? target_len : out_size;
    memcpy(out, target, copy_len);
    return (ssize_t)copy_len;
}

static pthread_once_t expected_loader_once = PTHREAD_ONCE_INIT;
static char expected_loader_path[REDIR_BUF_SIZE];

static void init_expected_loader_path(void) {
    const char* configured_loader = getenv(EXEC_WRAP_LOADER_ENV);
    if (configured_loader != NULL && configured_loader[0] == '/') {
        snprintf(expected_loader_path, sizeof(expected_loader_path), "%s", configured_loader);
        return;
    }

    Dl_info info;
    memset(&info, 0, sizeof(info));
    if (dladdr((void*)&init_expected_loader_path, &info) == 0 ||
        info.dli_fname == NULL || info.dli_fname[0] == '\0') {
        return;
    }

    const char* slash = strrchr(info.dli_fname, '/');
    if (slash == NULL) return;

    size_t directory_len = (size_t)(slash - info.dli_fname);
    const char loader_name[] = "/libld_linux.so";
    if (directory_len + sizeof(loader_name) > sizeof(expected_loader_path)) return;

    memcpy(expected_loader_path, info.dli_fname, directory_len);
    memcpy(expected_loader_path + directory_len, loader_name, sizeof(loader_name));
}

static const char* active_executable_identity(void) {
    const char* executable = getenv(EXEC_WRAP_EXECUTABLE_ENV);
    if (executable == NULL || executable[0] != '/') return NULL;

    pthread_once(&expected_loader_once, init_expected_loader_path);
    if (expected_loader_path[0] == '\0') return NULL;

    ssize_t (*real_readlink_fn)(const char*, char*, size_t) =
        REAL(readlink, ssize_t (*)(const char*, char*, size_t));

    char actual[REDIR_BUF_SIZE];
    ssize_t count = real_readlink_fn("/proc/self/exe", actual, sizeof(actual) - 1);
    if (count <= 0 || (size_t)count >= sizeof(actual)) return NULL;
    actual[count] = '\0';

    if (strcmp(actual, expected_loader_path) != 0) return NULL;
    return executable;
}

static const char* executable_identity_for_path(const char* path) {
    return is_current_process_exe_path(path) ? active_executable_identity() : NULL;
}

/* ------------------------------------------------------------------------- */
/* Path redirection                                                           */
/* ------------------------------------------------------------------------- */

typedef struct {
    const char* virtual_path;
    const char* environment;
} config_redirect_t;

static const config_redirect_t config_redirects[] = {
    { "/etc/resolv.conf",   "RESOLV_CONF_PATH" },
    { "/etc/hosts",         "HOSTS_PATH" },
    { "/etc/nsswitch.conf", "NSSWITCH_CONF_PATH" },
    { "/etc/gai.conf",      "GAI_CONF_PATH" },
};

static const char* canonicalize_android_user_path(
    const char* path,
    char* buf,
    size_t buf_size
) {
    if (path == NULL) return NULL;
    if (strncmp(path, "/data/user/", 11) == 0 &&
        path[11] >= '0' && path[11] <= '9') {
        const char* p = path + 11;
        while (*p >= '0' && *p <= '9') p++;
        if (*p == '/') {
            int len = snprintf(buf, buf_size, "/data/data%s", p);
            if (len > 0 && (size_t)len < buf_size) {
                return buf;
            }
            errno = ENAMETOOLONG;
            return NULL;
        }
    }
    return path;
}

static const char* app_files_dir(void) {
    static __thread char canon_buf[PATH_MAX];
    const char* value = getenv("APP_FILES_DIR");
    if (value != NULL && value[0] != '\0') {
        const char* canon = canonicalize_android_user_path(value, canon_buf, sizeof(canon_buf));
        return canon != NULL ? canon : value;
    }
    return APP_FILES_DIR_DEFAULT;
}

static int path_starts_with_component(const char* path, const char* prefix) {
    if (path == NULL || prefix == NULL) return 0;
    size_t length = strlen(prefix);
    if (strncmp(path, prefix, length) != 0) return 0;
    return path[length] == '\0' || path[length] == '/';
}

static int app_files_base_dir(char* buffer, size_t buffer_size) {
    const char* root = app_files_dir();
    if (root == NULL || root[0] != '/') return 0;

    size_t root_length = strlen(root);
    while (root_length > 1 && root[root_length - 1] == '/') {
        root_length--;
    }

    size_t separator = root_length;
    while (separator > 0 && root[separator - 1] != '/') {
        separator--;
    }

    if (separator <= 1) return 0;

    size_t base_length = separator - 1;
    if (base_length + 1 > buffer_size) return 0;

    memcpy(buffer, root, base_length);
    buffer[base_length] = '\0';
    return 1;
}

static int path_is_physical_app_path(const char* path) {
    if (path == NULL || path[0] != '/') return 0;

    if (path_starts_with_component(path, app_files_dir())) return 1;

    /*
     * APP_FILES_DIR normally points to either .../files/glibc or
     * .../files/arch. Paths under their common .../files parent are already
     * real Android filesystem paths and must never be interpreted as virtual
     * Linux paths. This is especially important while bootstrap pacman runs
     * from glibc but manages the sibling arch root.
     */
    char base[REDIR_BUF_SIZE];
    if (!app_files_base_dir(base, sizeof(base))) return 0;
    return path_starts_with_component(path, base);
}

static int path_is_config_virtual_alias(
    const char* path,
    const char* virtual_path
) {
    if (path == NULL || virtual_path == NULL) return 0;

    /* The genuine virtual root path, for example /etc/resolv.conf. */
    return strcmp(path, virtual_path) == 0;
}

static const char* redirect_prefix_path(
    const char* path,
    const char* source_prefix,
    const char* destination_prefix,
    char* buffer,
    size_t buffer_size
) {
    const char* remainder = path + strlen(source_prefix);
    int result = snprintf(buffer, buffer_size, "%s%s", destination_prefix, remainder);
    if (result < 0 || (size_t)result >= buffer_size) {
        errno = ENAMETOOLONG;
        return NULL;
    }
    return buffer;
}

static const char* redirect_virtual_root(
    const char* path,
    const char* virtual_prefix,
    const char* physical_suffix,
    char* buffer,
    size_t buffer_size
) {
    char physical_prefix[REDIR_BUF_SIZE];
    int result = snprintf(
        physical_prefix,
        sizeof(physical_prefix),
        "%s%s",
        app_files_dir(),
        physical_suffix
    );
    if (result < 0 || (size_t)result >= sizeof(physical_prefix)) {
        errno = ENAMETOOLONG;
        return NULL;
    }
    return redirect_prefix_path(path, virtual_prefix, physical_prefix, buffer, buffer_size);
}

static int is_virtual_root_path(const char* path) {
    if (path == NULL || path[0] != '/') return 0;

    /* Match exact "/", "//", "///", etc. */
    const char* p = path;
    while (*p == '/') {
        p++;
    }
    if (*p == '\0') return 1;

    /* Match "/." or "/.." which also point to root in a top-level context */
    if (strcmp(path, "/.") == 0 || strcmp(path, "/..") == 0) return 1;

    return 0;
}

static const char* redirect_path(const char* path, char* buffer, size_t buffer_size) {
    if (path == NULL || path[0] == '\0' || path[0] != '/') return path;

    /*
     * Canonicalize /data/user/<id>/ to /data/data/ to prevent string mismatch
     * issues with physical path checks and prefix evaluations.
     */
    const char* check_path = canonicalize_android_user_path(path, buffer, buffer_size);
    if (check_path == NULL) return NULL;

    /* Never redirect an already-physical app path a second time. */
    if (path_is_physical_app_path(check_path)) return check_path;

    if (is_virtual_root_path(check_path)) {
        int result = snprintf(buffer, buffer_size, "%s", app_files_dir());
        if (result < 0 || (size_t)result >= buffer_size) {
            errno = ENAMETOOLONG;
            return NULL;
        }
        debug_redirect("root-dir", check_path, buffer);
        return buffer;
    }

    /*
     * Special config overrides apply only to exact virtual aliases. Never use
     * a suffix match here: a real package path such as
     * .../usr/share/factory/etc/hosts must remain literal.
     */
    for (size_t i = 0; i < ARRAY_LEN(config_redirects); ++i) {
        if (!path_is_config_virtual_alias(
                check_path,
                config_redirects[i].virtual_path
            )) {
            continue;
        }
        const char* replacement = getenv(config_redirects[i].environment);
        if (replacement == NULL || replacement[0] == '\0') break;
        int result = snprintf(buffer, buffer_size, "%s", replacement);
        if (result < 0 || (size_t)result >= buffer_size) {
            errno = ENAMETOOLONG;
            return NULL;
        }
        debug_redirect("config", check_path, buffer);
        return buffer;
    }

    if (path_starts_with_component(check_path, "/etc")) {
        const char* redirected = redirect_virtual_root(check_path, "/etc", "/etc", buffer, buffer_size);
        debug_redirect("etc", check_path, redirected);
        return redirected;
    }

    /* Avoid absolute /var/run -> /run and /var/lock -> /run/lock symlinks. */
    if (path_starts_with_component(check_path, "/var/run")) {
        const char* redirected = redirect_virtual_root(check_path, "/var/run", "/var/run", buffer, buffer_size);
        debug_redirect("var-run", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/var/lock")) {
        const char* redirected = redirect_virtual_root(check_path, "/var/lock", "/var/lock", buffer, buffer_size);
        debug_redirect("var-lock", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/var")) {
        const char* redirected = redirect_virtual_root(check_path, "/var", "/var", buffer, buffer_size);
        debug_redirect("var", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/run")) {
        const char* redirected = redirect_virtual_root(check_path, "/run", "/run", buffer, buffer_size);
        debug_redirect("run", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/usr")) {
        const char* redirected = redirect_virtual_root(check_path, "/usr", "/usr", buffer, buffer_size);
        debug_redirect("usr", check_path, redirected);
        return redirected;
    }


    if (path_starts_with_component(check_path, "/home")) {
        const char* redirected = redirect_virtual_root(check_path, "/home", "/home", buffer, buffer_size);
        debug_redirect("home", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/bin")) {
        /*
         * Prefer a genuine entry below /bin. If it is absent, emulate Arch's
         * merged-/usr layout and resolve the same path below /usr/bin instead.
         * Use the real lstat implementation so this existence probe cannot
         * recurse through the interposer.
         */
        const char* redirected =
            redirect_virtual_root(check_path, "/bin", "/bin", buffer, buffer_size);
        if (redirected == NULL) return NULL;

        int saved_errno = errno;
        struct stat st;
        int (*real_lstat_fn)(const char*, struct stat*) =
            REAL(lstat, int (*)(const char*, struct stat*));
        int primary_exists = real_lstat_fn(redirected, &st) == 0;
        errno = saved_errno;

        if (primary_exists) {
            debug_redirect("bin", check_path, redirected);
            return redirected;
        }

        redirected =
            redirect_virtual_root(check_path, "/bin", "/usr/bin", buffer, buffer_size);
        debug_redirect("bin-fallback", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/sbin")) {
        const char* redirected = redirect_virtual_root(check_path, "/sbin", "/sbin", buffer, buffer_size);
        debug_redirect("sbin", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/lib64")) {
        const char* redirected = redirect_virtual_root(check_path, "/lib64", "/lib64", buffer, buffer_size);
        debug_redirect("lib64", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/lib")) {
        const char* redirected = redirect_virtual_root(check_path, "/lib", "/lib", buffer, buffer_size);
        debug_redirect("lib", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/dev/shm")) {
        const char* redirected = redirect_virtual_root(check_path, "/dev/shm", "/tmp", buffer, buffer_size);
        debug_redirect("dev-shm", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/tmp")) {
        const char* redirected = redirect_virtual_root(check_path, "/tmp", "/tmp", buffer, buffer_size);
        debug_redirect("tmp", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/boot")) {
        const char* redirected = redirect_virtual_root(check_path, "/boot", "/boot", buffer, buffer_size);
        debug_redirect("boot", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/include32")) {
        const char* redirected = redirect_virtual_root(check_path, "/include32", "/include32", buffer, buffer_size);
        debug_redirect("include32", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/include")) {
        const char* redirected = redirect_virtual_root(check_path, "/include", "/include", buffer, buffer_size);
        debug_redirect("include", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/local")) {
        const char* redirected = redirect_virtual_root(check_path, "/local", "/local", buffer, buffer_size);
        debug_redirect("local", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/mnt")) {
        const char* redirected = redirect_virtual_root(check_path, "/mnt", "/mnt", buffer, buffer_size);
        debug_redirect("mnt", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/opt")) {
        const char* redirected = redirect_virtual_root(check_path, "/opt", "/opt", buffer, buffer_size);
        debug_redirect("opt", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/root")) {
        const char* redirected = redirect_virtual_root(check_path, "/root", "/root", buffer, buffer_size);
        debug_redirect("root", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/share")) {
        const char* redirected = redirect_virtual_root(check_path, "/share", "/share", buffer, buffer_size);
        debug_redirect("share", check_path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/srv")) {
        const char* redirected = redirect_virtual_root(check_path, "/srv", "/srv", buffer, buffer_size);
        debug_redirect("srv", check_path, redirected);
        return redirected;
    }

    return check_path;
}

static int read_dirfd_path(int dirfd, char* buffer, size_t buffer_size) {
    if (dirfd == AT_FDCWD || buffer == NULL || buffer_size < 2) return 0;

    char proc_path[64];
    int count = snprintf(proc_path, sizeof(proc_path), "/proc/self/fd/%d", dirfd);
    if (count < 0 || (size_t)count >= sizeof(proc_path)) return 0;

    ssize_t (*real_readlink_fn)(const char*, char*, size_t) =
        REAL(readlink, ssize_t (*)(const char*, char*, size_t));
    ssize_t length = real_readlink_fn(proc_path, buffer, buffer_size - 1);
    if (length <= 0 || (size_t)length >= buffer_size) return 0;
    buffer[length] = '\0';

    static const char deleted_suffix[] = " (deleted)";
    size_t path_length = (size_t)length;
    size_t suffix_length = sizeof(deleted_suffix) - 1;
    if (path_length >= suffix_length &&
        strcmp(buffer + path_length - suffix_length, deleted_suffix) == 0) {
        buffer[path_length - suffix_length] = '\0';
    }
    return buffer[0] == '/';
}

static int dirfd_path_can_contain_virtual_root(const char* path) {
    if (path == NULL || path[0] != '/') return 0;
    if (strcmp(path, "/") == 0) return 1;
    if (path_starts_with_component(path, "/etc")) return 1;
    if (path_starts_with_component(path, "/var")) return 1;
    if (path_starts_with_component(path, "/run")) return 1;
    if (path_starts_with_component(path, "/usr")) return 1;
    if (path_starts_with_component(path, "/home")) return 1;
    if (path_starts_with_component(path, "/bin")) return 1;
    if (path_starts_with_component(path, "/sbin")) return 1;
    if (path_starts_with_component(path, "/lib")) return 1;
    if (path_starts_with_component(path, "/lib64")) return 1;
    if (path_starts_with_component(path, "/dev/shm")) return 1;
    if (path_starts_with_component(path, "/tmp")) return 1;
    if (path_starts_with_component(path, "/boot")) return 1;
    if (path_starts_with_component(path, "/include32")) return 1;
    if (path_starts_with_component(path, "/include")) return 1;
    if (path_starts_with_component(path, "/local")) return 1;
    if (path_starts_with_component(path, "/mnt")) return 1;
    if (path_starts_with_component(path, "/opt")) return 1;
    if (path_starts_with_component(path, "/root")) return 1;
    if (path_starts_with_component(path, "/share")) return 1;
    if (path_starts_with_component(path, "/srv")) return 1;

    return 0;
}

static pthread_mutex_t cwd_cache_lock = PTHREAD_MUTEX_INITIALIZER;
static char cwd_cache_buf[REDIR_BUF_SIZE];
static int cwd_cache_valid = 0;

static void invalidate_cwd_cache(void) {
    pthread_mutex_lock(&cwd_cache_lock);
    cwd_cache_valid = 0;
    pthread_mutex_unlock(&cwd_cache_lock);
}

static int get_cached_cwd(char* buffer, size_t buffer_size) {
    pthread_mutex_lock(&cwd_cache_lock);
    if (!cwd_cache_valid) {
        if (getcwd(cwd_cache_buf, sizeof(cwd_cache_buf)) != NULL) {
            cwd_cache_valid = 1;
        }
    }
    int ok = 0;
    if (cwd_cache_valid) {
        size_t len = strlen(cwd_cache_buf);
        if (len + 1 <= buffer_size) {
            memcpy(buffer, cwd_cache_buf, len + 1);
            ok = 1;
        }
    }
    pthread_mutex_unlock(&cwd_cache_lock);
    if (ok) return 1;
    return getcwd(buffer, buffer_size) != NULL;
}

static void debug_hardlink_operation(
    const char* operation,
    int olddirfd,
    const char* old_original,
    const char* old_redirected,
    int newdirfd,
    const char* new_original,
    const char* new_redirected,
    int flags,
    int result,
    int operation_errno
) {
    if (!path_redirect_debug_enabled()) return;

    if (result == 0) {
        fprintf(
            stderr,
            "path_redirect: %s "
            "olddirfd=%d old=%s redirected_old=%s "
            "newdirfd=%d new=%s redirected_new=%s "
            "flags=0x%x result=0\n",
            operation,
            olddirfd,
            old_original != NULL ? old_original : "(null)",
            old_redirected != NULL ? old_redirected : "(null)",
            newdirfd,
            new_original != NULL ? new_original : "(null)",
            new_redirected != NULL ? new_redirected : "(null)",
            flags
        );
    } else {
        fprintf(
            stderr,
            "path_redirect: %s "
            "olddirfd=%d old=%s redirected_old=%s "
            "newdirfd=%d new=%s redirected_new=%s "
            "flags=0x%x result=-1 errno=%d (%s)\n",
            operation,
            olddirfd,
            old_original != NULL ? old_original : "(null)",
            old_redirected != NULL ? old_redirected : "(null)",
            newdirfd,
            new_original != NULL ? new_original : "(null)",
            new_redirected != NULL ? new_redirected : "(null)",
            flags,
            operation_errno,
            strerror(operation_errno)
        );
    }
}

static const char* redirect_at_path(
    int dirfd,
    const char* path,
    char* buffer,
    size_t buffer_size
) {
    if (path == NULL || path[0] == '\0') {
        return path;
    }

    if (path[0] == '/') {
        return redirect_path(path, buffer, buffer_size);
    }

    char directory[REDIR_BUF_SIZE];

    /*
     * AT_FDCWD still needs resolving. Archive extractors commonly use
     * relative paths with AT_FDCWD, including for hard-link entries.
     */
    if (dirfd == AT_FDCWD) {
        if (!get_cached_cwd(directory, sizeof(directory))) {
            return path;
        }
    } else {
        if (!read_dirfd_path(dirfd, directory, sizeof(directory))) {
            return path;
        }
    }

    /*
     * Relative paths below the physical app root are already correct.
     */
    if (path_is_physical_app_path(directory)) {
        return path;
    }

    if (!dirfd_path_can_contain_virtual_root(directory)) {
        return path;
    }

    char absolute[REDIR_BUF_SIZE];
    int result;

    if (strcmp(directory, "/") == 0) {
        result = snprintf(
            absolute,
            sizeof(absolute),
            "/%s",
            path
        );
    } else {
        result = snprintf(
            absolute,
            sizeof(absolute),
            "%s/%s",
            directory,
            path
        );
    }

    if (result < 0 || (size_t)result >= sizeof(absolute)) {
        errno = ENAMETOOLONG;
        return NULL;
    }

    const char* redirected = redirect_path(
        absolute,
        buffer,
        buffer_size
    );

    debug_redirect("dirfd-relative", absolute, redirected);
    return redirected;
}

/*
 * Redirect an absolute virtual path against an explicit root (used when a
 * bootstrap process with APP_FILES_DIR=.../files/glibc creates symlinks inside
 * the sibling .../files/arch root).
 */
static const char* redirect_virtual_path_for_root(
    const char* path,
    const char* root,
    char* buffer,
    size_t buffer_size
) {
    if (path == NULL || path[0] == '\0' || path[0] != '/') return path;

    const char* check_path = canonicalize_android_user_path(path, buffer, buffer_size);
    if (check_path == NULL) return NULL;

    if (path_is_physical_app_path(check_path)) return check_path;

    if (is_virtual_root_path(check_path)) {
        int result = snprintf(buffer, buffer_size, "%s", root);
        if (result < 0 || (size_t)result >= buffer_size) {
            errno = ENAMETOOLONG;
            return NULL;
        }
        return buffer;
    }

    static const struct {
        const char* virtual_prefix;
        const char* physical_suffix;
    } mappings[] = {
        {"/etc", "/etc"},
        {"/var/run", "/var/run"},
        {"/var/lock", "/var/lock"},
        {"/var", "/var"},
        {"/run", "/run"},
        {"/usr", "/usr"},
        {"/home", "/home"},
        {"/bin", "/bin"},
        {"/sbin", "/sbin"},
        {"/lib64", "/lib64"},
        {"/lib", "/lib"},
        {"/dev/shm", "/tmp"},
        {"/tmp", "/tmp"},
        {"/boot", "/boot"},
        {"/include32", "/include32"},
        {"/include", "/include"},
        {"/local", "/local"},
        {"/mnt", "/mnt"},
        {"/opt", "/opt"},
        {"/root", "/root"},
        {"/share", "/share"},
        {"/srv", "/srv"},
    };

    for (size_t i = 0; i < ARRAY_LEN(mappings); ++i) {
        if (!path_starts_with_component(check_path, mappings[i].virtual_prefix)) {
            continue;
        }
        char physical_prefix[REDIR_BUF_SIZE];
        int result = snprintf(
            physical_prefix,
            sizeof(physical_prefix),
            "%s%s",
            root,
            mappings[i].physical_suffix
        );
        if (result < 0 || (size_t)result >= sizeof(physical_prefix)) {
            errno = ENAMETOOLONG;
            return NULL;
        }
        return redirect_prefix_path(
            check_path,
            mappings[i].virtual_prefix,
            physical_prefix,
            buffer,
            buffer_size
        );
    }

    return check_path;
}

static int resolve_sibling_arch_root(
    int dirfd,
    const char* link_path,
    char* root_buffer,
    size_t root_buffer_size
) {
    char base[REDIR_BUF_SIZE];
    if (!app_files_base_dir(base, sizeof(base))) return 0;

    char arch_root[REDIR_BUF_SIZE];
    int arch_len = snprintf(arch_root, sizeof(arch_root), "%s/arch", base);
    if (arch_len < 0 || (size_t)arch_len >= sizeof(arch_root)) return 0;

    /* Already running with APP_FILES_DIR=<base>/arch; default redirect_path applies. */
    if (strcmp(app_files_dir(), arch_root) == 0) return 0;

    char resolved_link_buf[REDIR_BUF_SIZE];
    const char* resolved_link = NULL;

    if (link_path != NULL && link_path[0] == '/') {
        resolved_link = canonicalize_android_user_path(
            link_path,
            resolved_link_buf,
            sizeof(resolved_link_buf)
        );
    } else {
        char dir_path[REDIR_BUF_SIZE];
        if (dirfd == AT_FDCWD) {
            if (!get_cached_cwd(dir_path, sizeof(dir_path))) return 0;
        } else if (!read_dirfd_path(dirfd, dir_path, sizeof(dir_path))) {
            return 0;
        }

        if (link_path != NULL && link_path[0] != '\0') {
            const char* rel = link_path;
            while (rel[0] == '.' && rel[1] == '/') {
                rel += 2;
                while (*rel == '/') rel++;
            }
            char combined_link[REDIR_BUF_SIZE];
            int n = snprintf(combined_link, sizeof(combined_link), "%s/%s", dir_path, rel);
            if (n < 0 || (size_t)n >= sizeof(combined_link)) return 0;
            resolved_link = canonicalize_android_user_path(
                combined_link,
                resolved_link_buf,
                sizeof(resolved_link_buf)
            );
        } else {
            resolved_link = canonicalize_android_user_path(
                dir_path,
                resolved_link_buf,
                sizeof(resolved_link_buf)
            );
        }
    }

    if (resolved_link == NULL || !path_starts_with_component(resolved_link, arch_root)) {
        return 0;
    }

    if ((size_t)arch_len + 1 > root_buffer_size) {
        errno = ENAMETOOLONG;
        return -1;
    }
    memcpy(root_buffer, arch_root, (size_t)arch_len + 1);
    return 1;
}

/*
 * The kernel resolves symlink targets without calling libc again. Therefore an
 * absolute virtual target such as /usr/lib/go/bin/go cannot be left unchanged:
 * a symlink stored below APP_FILES_DIR would otherwise escape to Android's real
 * root when followed. Convert absolute virtual targets to their physical app
 * paths (resolving into .../files/arch when a bootstrap tool under files/glibc
 * creates a symlink inside the sibling arch root). Relative targets already
 * resolve relative to the physical link and must remain byte-for-byte unchanged.
 */
static const char* redirect_symlink_target_for_link(
    const char* target,
    int dirfd,
    const char* link_path,
    char* buffer,
    size_t buffer_size
) {
    if (target == NULL || target[0] != '/') return target;

    char sibling_root[REDIR_BUF_SIZE];
    int sibling_status = resolve_sibling_arch_root(
        dirfd,
        link_path,
        sibling_root,
        sizeof(sibling_root)
    );
    if (sibling_status < 0) return NULL;
    if (sibling_status > 0) {
        const char* redirected = redirect_virtual_path_for_root(
            target,
            sibling_root,
            buffer,
            buffer_size
        );
        if (redirected == NULL) return NULL;

        debug_redirect("symlink-target-sibling", target, redirected);
        return redirected;
    }

    const char* redirected = redirect_path(target, buffer, buffer_size);
    if (redirected == NULL) return NULL;

    debug_redirect("symlink-target", target, redirected);
    return redirected;
}

static const struct sockaddr* redirect_unix_socket_address(
    const struct sockaddr* address,
    socklen_t address_length,
    struct sockaddr_un* redirected_address,
    socklen_t* redirected_length,
    char* path_buffer,
    size_t path_buffer_size
) {
    if (redirected_length != NULL) *redirected_length = address_length;
    if (address == NULL || address->sa_family != AF_UNIX) return address;

    const size_t path_offset = offsetof(struct sockaddr_un, sun_path);
    if ((size_t)address_length <= path_offset) return address;

    const struct sockaddr_un* unix_address = (const struct sockaddr_un*)address;
    size_t available = (size_t)address_length - path_offset;
    if (available > sizeof(unix_address->sun_path)) available = sizeof(unix_address->sun_path);
    if (available == 0 || unix_address->sun_path[0] == '\0') {
        /* Linux abstract-namespace socket: it is not a filesystem path. */
        return address;
    }

    size_t original_length = strnlen(unix_address->sun_path, available);
    if (original_length == available && available == sizeof(unix_address->sun_path)) {
        errno = ENAMETOOLONG;
        return NULL;
    }

    char original_path[sizeof(unix_address->sun_path) + 1];
    memcpy(original_path, unix_address->sun_path, original_length);
    original_path[original_length] = '\0';

    const char* redirected_path = redirect_path(
        original_path,
        path_buffer,
        path_buffer_size
    );
    if (redirected_path == NULL) return NULL;
    if (redirected_path == original_path || strcmp(redirected_path, original_path) == 0) {
        return address;
    }

    size_t redirected_path_length = strlen(redirected_path);
    if (redirected_path_length >= sizeof(redirected_address->sun_path)) {
        errno = ENAMETOOLONG;
        return NULL;
    }

    memset(redirected_address, 0, sizeof(*redirected_address));
    redirected_address->sun_family = AF_UNIX;
    memcpy(redirected_address->sun_path, redirected_path, redirected_path_length + 1);
    if (redirected_length != NULL) {
        *redirected_length = (socklen_t)(path_offset + redirected_path_length + 1);
    }
    debug_redirect("unix-socket", original_path, redirected_path);
    return (const struct sockaddr*)redirected_address;
}

/* ------------------------------------------------------------------------- */
/* Unix-domain socket path wrappers                                           */
/* ------------------------------------------------------------------------- */

int connect(int socket_fd, const struct sockaddr* address, socklen_t address_length) {
    int (*fn)(int, const struct sockaddr*, socklen_t) =
        REAL(connect, int (*)(int, const struct sockaddr*, socklen_t));
    struct sockaddr_un redirected_address;
    socklen_t redirected_length = address_length;
    char path_buffer[REDIR_BUF_SIZE];
    const struct sockaddr* redirected = redirect_unix_socket_address(
        address,
        address_length,
        &redirected_address,
        &redirected_length,
        path_buffer,
        sizeof(path_buffer)
    );
    if (redirected == NULL) return -1;
    return fn(socket_fd, redirected, redirected_length);
}

int bind(int socket_fd, const struct sockaddr* address, socklen_t address_length) {
    int (*fn)(int, const struct sockaddr*, socklen_t) =
        REAL(bind, int (*)(int, const struct sockaddr*, socklen_t));
    struct sockaddr_un redirected_address;
    socklen_t redirected_length = address_length;
    char path_buffer[REDIR_BUF_SIZE];
    const struct sockaddr* redirected = redirect_unix_socket_address(
        address,
        address_length,
        &redirected_address,
        &redirected_length,
        path_buffer,
        sizeof(path_buffer)
    );
    if (redirected == NULL) return -1;
    return fn(socket_fd, redirected, redirected_length);
}

ssize_t sendto(
    int socket_fd,
    const void* data,
    size_t data_length,
    int flags,
    const struct sockaddr* destination,
    socklen_t destination_length
) {
    ssize_t (*fn)(int, const void*, size_t, int, const struct sockaddr*, socklen_t) =
        REAL(sendto, ssize_t (*)(int, const void*, size_t, int, const struct sockaddr*, socklen_t));
    struct sockaddr_un redirected_address;
    socklen_t redirected_length = destination_length;
    char path_buffer[REDIR_BUF_SIZE];
    const struct sockaddr* redirected = redirect_unix_socket_address(
        destination,
        destination_length,
        &redirected_address,
        &redirected_length,
        path_buffer,
        sizeof(path_buffer)
    );
    if (redirected == NULL) return -1;
    return fn(socket_fd, data, data_length, flags, redirected, redirected_length);
}

ssize_t sendmsg(int socket_fd, const struct msghdr* message, int flags) {
    ssize_t (*fn)(int, const struct msghdr*, int) =
        REAL(sendmsg, ssize_t (*)(int, const struct msghdr*, int));
    if (message == NULL || message->msg_name == NULL) return fn(socket_fd, message, flags);

    struct sockaddr_un redirected_address;
    socklen_t redirected_length = (socklen_t)message->msg_namelen;
    char path_buffer[REDIR_BUF_SIZE];
    const struct sockaddr* redirected = redirect_unix_socket_address(
        (const struct sockaddr*)message->msg_name,
        (socklen_t)message->msg_namelen,
        &redirected_address,
        &redirected_length,
        path_buffer,
        sizeof(path_buffer)
    );
    if (redirected == NULL) return -1;
    if (redirected == (const struct sockaddr*)message->msg_name) {
        return fn(socket_fd, message, flags);
    }

    struct msghdr redirected_message = *message;
    redirected_message.msg_name = (void*)redirected;
    redirected_message.msg_namelen = redirected_length;
    return fn(socket_fd, &redirected_message, flags);
}

/* ------------------------------------------------------------------------- */
/* HotSpot hsperfdata compatibility                                           */
/* ------------------------------------------------------------------------- */

static int is_perf_path(const char* path) {
    return path != NULL && strstr(path, "hsperfdata_") != NULL;
}

static int is_perf_path_either(const char* original, const char* redirected) {
    return is_perf_path(original) || is_perf_path(redirected);
}

static int fd_points_to_perf_data(int fd) {
    char proc_path[64];
    char target[REDIR_BUF_SIZE];
    snprintf(proc_path, sizeof(proc_path), "/proc/self/fd/%d", fd);

    ssize_t (*real_readlink_fn)(const char*, char*, size_t) =
        REAL(readlink, ssize_t (*)(const char*, char*, size_t));
    ssize_t length = real_readlink_fn(proc_path, target, sizeof(target) - 1);
    if (length <= 0 || (size_t)length >= sizeof(target)) return 0;
    target[length] = '\0';
    return is_perf_path(target);
}

static int is_sudo_configuration_path(const char* path) {
    if (path == NULL) return 0;

    if (strcmp(path, "/etc/sudo.conf") == 0 ||
        strcmp(path, "/etc/sudoers") == 0 ||
        strcmp(path, "/etc") == 0 ||
        path_starts_with_component(path, "/etc/sudoers.d")) {
        return 1;
    }

    char physical_etc[REDIR_BUF_SIZE];
    int length = snprintf(
        physical_etc,
        sizeof(physical_etc),
        "%s/etc",
        app_files_dir()
    );
    if (length < 0 || (size_t)length >= sizeof(physical_etc)) return 0;

    char physical_sudo_conf[REDIR_BUF_SIZE];
    char physical_sudoers[REDIR_BUF_SIZE];
    char physical_sudoers_d[REDIR_BUF_SIZE];
    int sudo_conf_length = snprintf(
        physical_sudo_conf,
        sizeof(physical_sudo_conf),
        "%s/sudo.conf",
        physical_etc
    );
    int sudoers_length = snprintf(
        physical_sudoers,
        sizeof(physical_sudoers),
        "%s/sudoers",
        physical_etc
    );
    int sudoers_d_length = snprintf(
        physical_sudoers_d,
        sizeof(physical_sudoers_d),
        "%s/sudoers.d",
        physical_etc
    );
    if (sudo_conf_length < 0 || sudoers_length < 0 || sudoers_d_length < 0 ||
        (size_t)sudo_conf_length >= sizeof(physical_sudo_conf) ||
        (size_t)sudoers_length >= sizeof(physical_sudoers) ||
        (size_t)sudoers_d_length >= sizeof(physical_sudoers_d)) {
        return 0;
    }

    return strcmp(path, physical_sudo_conf) == 0 ||
           strcmp(path, physical_sudoers) == 0 ||
           path_starts_with_component(path, physical_sudoers_d);
}

static int is_sudo_configuration_path_either(const char* original, const char* redirected) {
    return is_sudo_configuration_path(original) || is_sudo_configuration_path(redirected);
}

static int fd_points_to_sudo_configuration(int fd) {
    char proc_path[64];
    char target[REDIR_BUF_SIZE];
    snprintf(proc_path, sizeof(proc_path), "/proc/self/fd/%d", fd);

    ssize_t (*real_readlink_fn)(const char*, char*, size_t) =
        REAL(readlink, ssize_t (*)(const char*, char*, size_t));
    ssize_t length = real_readlink_fn(proc_path, target, sizeof(target) - 1);
    if (length <= 0 || (size_t)length >= sizeof(target)) return 0;
    target[length] = '\0';
    return is_sudo_configuration_path(target);
}

static void spoof_stat_if_sudo_configuration(struct stat* st) {
    if (st == NULL || !fake_root_is_fake()) return;
    st->st_uid = 0;
    st->st_gid = 0;
}

#if defined(__USE_LARGEFILE64) || defined(_LARGEFILE64_SOURCE)
static void spoof_stat64_if_sudo_configuration(struct stat64* st) {
    if (st == NULL || !fake_root_is_fake()) return;
    st->st_uid = 0;
    st->st_gid = 0;
}
#endif

static void spoof_statx_if_sudo_configuration(struct statx* st) {
    if (st == NULL || !fake_root_is_fake()) return;
    st->stx_uid = 0;
    st->stx_gid = 0;
}

static void spoof_stat_if_perf_data(struct stat* st) {
    if (st == NULL) return;
    st->st_uid = geteuid();
    st->st_mode &= ~(S_IWGRP | S_IWOTH);
    if (S_ISREG(st->st_mode)) st->st_nlink = 1;
}

#if defined(__USE_LARGEFILE64) || defined(_LARGEFILE64_SOURCE)
static void spoof_stat64_if_perf_data(struct stat64* st) {
    if (st == NULL) return;
    st->st_uid = geteuid();
    st->st_mode &= ~(S_IWGRP | S_IWOTH);
    if (S_ISREG(st->st_mode)) st->st_nlink = 1;
}
#endif

static void spoof_statx_if_perf_data(struct statx* st) {
    if (st == NULL) return;
    st->stx_uid = geteuid();
    st->stx_mode &= (uint16_t)~(S_IWGRP | S_IWOTH);
    if ((st->stx_mode & S_IFMT) == S_IFREG) st->stx_nlink = 1;
}

/* ------------------------------------------------------------------------- */
/* Temporary-file template wrappers                                           */
/* ------------------------------------------------------------------------- */

/*
 * Lua built with LUA_USE_POSIX implements os.tmpname() with
 * mkstemp("/tmp/lua_XXXXXX"). glibc's mkstemp implementation performs its
 * file creation internally, so interposing open/openat alone does not reliably
 * expose the template path to this library.
 *
 * Redirect the template before calling libc, then copy only the generated six
 * characters back into the caller's original virtual template. The caller
 * continues to observe a virtual name such as /tmp/lua_ab12CD, while the real
 * file is created below the redirected TMPDIR.
 */
static int validate_temp_template(
    const char* template_path,
    int suffix_length,
    size_t* marker_offset_out
) {
    if (template_path == NULL || marker_offset_out == NULL || suffix_length < 0) {
        errno = EINVAL;
        return -1;
    }

    size_t length = strlen(template_path);
    size_t suffix = (size_t)suffix_length;
    if (length < suffix + 6) {
        errno = EINVAL;
        return -1;
    }

    size_t marker = length - suffix - 6;
    if (memcmp(template_path + marker, "XXXXXX", 6) != 0) {
        errno = EINVAL;
        return -1;
    }

    *marker_offset_out = marker;
    return 0;
}

static int prepare_redirected_temp_template(
    char* logical_template,
    int suffix_length,
    char* physical_buffer,
    size_t physical_buffer_size,
    const char** physical_template_out,
    size_t* logical_marker_out
) {
    if (validate_temp_template(
            logical_template,
            suffix_length,
            logical_marker_out
        ) != 0) {
        return -1;
    }

    const char* physical = redirect_path(
        logical_template,
        physical_buffer,
        physical_buffer_size
    );
    if (physical == NULL) return -1;

    if (physical != logical_template) {
        size_t ignored_marker = 0;
        if (validate_temp_template(
                physical,
                suffix_length,
                &ignored_marker
            ) != 0) {
            return -1;
        }
    }

    *physical_template_out = physical;
    return 0;
}

static void copy_generated_temp_marker_back(
    char* logical_template,
    size_t logical_marker,
    const char* physical_template,
    int suffix_length
) {
    if (logical_template == physical_template) return;

    size_t physical_length = strlen(physical_template);
    size_t suffix = (size_t)suffix_length;
    if (physical_length < suffix + 6) return;

    size_t physical_marker = physical_length - suffix - 6;
    memcpy(logical_template + logical_marker, physical_template + physical_marker, 6);
}

static void debug_temp_template(
    const char* function_name,
    const char* logical_template,
    const char* physical_template,
    int result,
    int operation_errno
) {
    if (!path_redirect_debug_enabled()) return;

    fprintf(
        stderr,
        "path_redirect: %s logical=%s physical=%s result=%d errno=%d (%s)\n",
        function_name,
        logical_template != NULL ? logical_template : "(null)",
        physical_template != NULL ? physical_template : "(null)",
        result,
        operation_errno,
        operation_errno != 0 ? strerror(operation_errno) : "success"
    );
}

char* mkdtemp(char* template_path) {
    char* (*fn)(char*) = REAL(mkdtemp, char* (*)(char*));
    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;

    if (prepare_redirected_temp_template(
            template_path,
            0,
            physical_buffer,
            sizeof(physical_buffer),
            &physical,
            &logical_marker
        ) != 0) {
        return NULL;
    }

    char* result = fn((char*)physical);
    int operation_errno = result == NULL ? errno : 0;
    if (result != NULL) {
        copy_generated_temp_marker_back(
            template_path,
            logical_marker,
            physical,
            0
        );
        result = template_path;
    }
    debug_temp_template("mkdtemp", template_path, physical, result != NULL ? 0 : -1, operation_errno);
    if (result == NULL) errno = operation_errno;
    return result;
}

int mkstemp(char* template_path) {
    int (*fn)(char*) = REAL(mkstemp, int (*)(char*));
    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;

    if (prepare_redirected_temp_template(
            template_path,
            0,
            physical_buffer,
            sizeof(physical_buffer),
            &physical,
            &logical_marker
        ) != 0) {
        return -1;
    }

    int result = fn((char*)physical);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path,
            logical_marker,
            physical,
            0
        );
    }
    debug_temp_template("mkstemp", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkostemp(char* template_path, int flags) {
    int (*fn)(char*, int) = REAL(mkostemp, int (*)(char*, int));
    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;

    if (prepare_redirected_temp_template(
            template_path,
            0,
            physical_buffer,
            sizeof(physical_buffer),
            &physical,
            &logical_marker
        ) != 0) {
        return -1;
    }

    int result = fn((char*)physical, flags);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path,
            logical_marker,
            physical,
            0
        );
    }
    debug_temp_template("mkostemp", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkstemps(char* template_path, int suffix_length) {
    int (*fn)(char*, int) = REAL(mkstemps, int (*)(char*, int));
    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;

    if (prepare_redirected_temp_template(
            template_path,
            suffix_length,
            physical_buffer,
            sizeof(physical_buffer),
            &physical,
            &logical_marker
        ) != 0) {
        return -1;
    }

    int result = fn((char*)physical, suffix_length);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path,
            logical_marker,
            physical,
            suffix_length
        );
    }
    debug_temp_template("mkstemps", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkostemps(char* template_path, int suffix_length, int flags) {
    int (*fn)(char*, int, int) =
        REAL(mkostemps, int (*)(char*, int, int));
    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;

    if (prepare_redirected_temp_template(
            template_path,
            suffix_length,
            physical_buffer,
            sizeof(physical_buffer),
            &physical,
            &logical_marker
        ) != 0) {
        return -1;
    }

    int result = fn((char*)physical, suffix_length, flags);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path,
            logical_marker,
            physical,
            suffix_length
        );
    }
    debug_temp_template("mkostemps", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkstemp64(char* template_path) {
    int (*fn)(char*) = OPT_REAL(mkstemp64, int (*)(char*));
    if (fn == NULL) return mkstemp(template_path);

    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;
    if (prepare_redirected_temp_template(
            template_path, 0, physical_buffer, sizeof(physical_buffer),
            &physical, &logical_marker
        ) != 0) return -1;

    int result = fn((char*)physical);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(template_path, logical_marker, physical, 0);
    }
    debug_temp_template("mkstemp64", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkostemp64(char* template_path, int flags) {
    int (*fn)(char*, int) = OPT_REAL(mkostemp64, int (*)(char*, int));
    if (fn == NULL) return mkostemp(template_path, flags);

    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;
    if (prepare_redirected_temp_template(
            template_path, 0, physical_buffer, sizeof(physical_buffer),
            &physical, &logical_marker
        ) != 0) return -1;

    int result = fn((char*)physical, flags);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(template_path, logical_marker, physical, 0);
    }
    debug_temp_template("mkostemp64", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkstemps64(char* template_path, int suffix_length) {
    int (*fn)(char*, int) = OPT_REAL(mkstemps64, int (*)(char*, int));
    if (fn == NULL) return mkstemps(template_path, suffix_length);

    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;
    if (prepare_redirected_temp_template(
            template_path, suffix_length, physical_buffer, sizeof(physical_buffer),
            &physical, &logical_marker
        ) != 0) return -1;

    int result = fn((char*)physical, suffix_length);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path, logical_marker, physical, suffix_length
        );
    }
    debug_temp_template("mkstemps64", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

int mkostemps64(char* template_path, int suffix_length, int flags) {
    int (*fn)(char*, int, int) =
        OPT_REAL(mkostemps64, int (*)(char*, int, int));
    if (fn == NULL) return mkostemps(template_path, suffix_length, flags);

    char physical_buffer[REDIR_BUF_SIZE];
    const char* physical = NULL;
    size_t logical_marker = 0;
    if (prepare_redirected_temp_template(
            template_path, suffix_length, physical_buffer, sizeof(physical_buffer),
            &physical, &logical_marker
        ) != 0) return -1;

    int result = fn((char*)physical, suffix_length, flags);
    int operation_errno = result == -1 ? errno : 0;
    if (result != -1) {
        copy_generated_temp_marker_back(
            template_path, logical_marker, physical, suffix_length
        );
    }
    debug_temp_template("mkostemps64", template_path, physical, result, operation_errno);
    if (result == -1) errno = operation_errno;
    return result;
}

/* ------------------------------------------------------------------------- */
/* General wrappers                                                           */
/* ------------------------------------------------------------------------- */

int access(const char* pathname, int mode) {
    int (*fn)(const char*, int) = REAL(access, int (*)(const char*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

int faccessat(int dirfd, const char* pathname, int mode, int flags) {
    int (*fn)(int, const char*, int, int) =
        REAL(faccessat, int (*)(int, const char*, int, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, mode, flags);
}

int faccessat2(int dirfd, const char* pathname, int mode, int flags) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    /* Always fallback to faccessat, avoiding SYS_faccessat2 which Android seccomp blocks */
    int (*fallback)(int, const char*, int, int) =
        REAL(faccessat, int (*)(int, const char*, int, int));
    if (fallback != NULL) {
        return fallback(dirfd, path, mode, flags);
    }
    errno = ENOSYS;
    return -1;
}

int chdir(const char* pathname) {
    int (*fn)(const char*) = REAL(chdir, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int rc = fn(path);
    if (rc == 0) invalidate_cwd_cache();
    return rc;
}

int fchdir(int fd) {
    int (*fn)(int) = REAL(fchdir, int (*)(int));
    int rc = fn(fd);
    if (rc == 0) invalidate_cwd_cache();
    return rc;
}

ssize_t readlink(const char* pathname, char* out, size_t out_size) {
    const char* identity = executable_identity_for_path(pathname);
    if (identity != NULL) return copy_readlink_result(identity, out, out_size);

    ssize_t (*fn)(const char*, char*, size_t) =
        REAL(readlink, ssize_t (*)(const char*, char*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    ssize_t synthetic_result;
    if (copy_physical_canonical_target(pathname, path, out, out_size, &synthetic_result)) {
        return synthetic_result;
    }
    return fn(path, out, out_size);
}

ssize_t readlinkat(int dirfd, const char* pathname, char* out, size_t out_size) {
    if (pathname[0] == '/') {
        const char* identity = executable_identity_for_path(pathname);
        if (identity != NULL) return copy_readlink_result(identity, out, out_size);
    }

    ssize_t (*fn)(int, const char*, char*, size_t) =
        REAL(readlinkat, ssize_t (*)(int, const char*, char*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    ssize_t synthetic_result;
    if (copy_physical_canonical_target(pathname, path, out, out_size, &synthetic_result)) {
        return synthetic_result;
    }
    return fn(dirfd, path, out, out_size);
}

/*
 * glibc _FORTIFY_SOURCE entry points.
 *
 * Fortified programs may call these symbols directly instead of the public
 * readlink/readlinkat symbols. Redirect before forwarding to glibc's real
 * checked implementation so its normal object-size validation is preserved.
 */
ssize_t __readlink_chk(
    const char* pathname,
    char* out,
    size_t out_size,
    size_t out_object_size
) {
    const char* identity = executable_identity_for_path(pathname);
    if (identity != NULL) {
        if (out_size > out_object_size) {
            errno = ERANGE;
            return -1;
        }
        return copy_readlink_result(identity, out, out_size);
    }

    ssize_t (*fn)(const char*, char*, size_t, size_t) =
        REAL(__readlink_chk, ssize_t (*)(const char*, char*, size_t, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    ssize_t synthetic_result;
    if (copy_physical_canonical_target(pathname, path, out, out_size, &synthetic_result)) {
        return synthetic_result;
    }
    return fn(path, out, out_size, out_object_size);
}

ssize_t __readlinkat_chk(
    int dirfd,
    const char* pathname,
    char* out,
    size_t out_size,
    size_t out_object_size
) {
    if (pathname != NULL && pathname[0] == '/') {
        const char* identity = executable_identity_for_path(pathname);
        if (identity != NULL) {
            if (out_size > out_object_size) {
                errno = ERANGE;
                return -1;
            }
            return copy_readlink_result(identity, out, out_size);
        }
    }

    ssize_t (*fn)(int, const char*, char*, size_t, size_t) =
        REAL(__readlinkat_chk, ssize_t (*)(int, const char*, char*, size_t, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    ssize_t synthetic_result;
    if (copy_physical_canonical_target(pathname, path, out, out_size, &synthetic_result)) {
        return synthetic_result;
    }
    return fn(dirfd, path, out, out_size, out_object_size);
}

unsigned long getauxval(unsigned long type) {
    if (type == AT_EXECFN) {
        const char* identity = active_executable_identity();
        if (identity != NULL) return (unsigned long)(uintptr_t)identity;
    }
    unsigned long (*fn)(unsigned long) =
        REAL(getauxval, unsigned long (*)(unsigned long));
    return fn(type);
}

/* ------------------------------------------------------------------------- */
/* stdio and directory wrappers                                               */
/* ------------------------------------------------------------------------- */

FILE* fopen(const char* pathname, const char* mode) {
    FILE* (*fn)(const char*, const char*) = REAL(fopen, FILE* (*)(const char*, const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path, mode);
}

FILE* fopen64(const char* pathname, const char* mode) {
    FILE* (*fn)(const char*, const char*) = OPT_REAL(fopen64, FILE* (*)(const char*, const char*));
    if (fn == NULL) fn = REAL(fopen, FILE* (*)(const char*, const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path, mode);
}

FILE* freopen(const char* pathname, const char* mode, FILE* stream) {
    FILE* (*fn)(const char*, const char*, FILE*) =
        REAL(freopen, FILE* (*)(const char*, const char*, FILE*));
    if (pathname == NULL) return fn(NULL, mode, stream);
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path, mode, stream);
}

FILE* freopen64(const char* pathname, const char* mode, FILE* stream) {
    FILE* (*fn)(const char*, const char*, FILE*) =
        OPT_REAL(freopen64, FILE* (*)(const char*, const char*, FILE*));
    if (fn == NULL) fn = REAL(freopen, FILE* (*)(const char*, const char*, FILE*));
    if (pathname == NULL) return fn(NULL, mode, stream);
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path, mode, stream);
}

DIR* opendir(const char* pathname) {
    DIR* (*fn)(const char*) = REAL(opendir, DIR* (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path);
}

int scandir(
    const char* pathname,
    struct dirent*** namelist,
    int (*filter)(const struct dirent*),
    int (*compare)(const struct dirent**, const struct dirent**)
) {
    int (*fn)(const char*, struct dirent***, int (*)(const struct dirent*),
              int (*)(const struct dirent**, const struct dirent**)) =
        REAL(scandir, int (*)(const char*, struct dirent***,
                             int (*)(const struct dirent*),
                             int (*)(const struct dirent**, const struct dirent**)));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, namelist, filter, compare);
}

int scandirat(
    int dirfd,
    const char* pathname,
    struct dirent*** namelist,
    int (*filter)(const struct dirent*),
    int (*compare)(const struct dirent**, const struct dirent**)
) {
    int (*fn)(int, const char*, struct dirent***, int (*)(const struct dirent*),
              int (*)(const struct dirent**, const struct dirent**)) =
        OPT_REAL(scandirat, int (*)(int, const char*, struct dirent***,
                                   int (*)(const struct dirent*),
                                   int (*)(const struct dirent**, const struct dirent**)));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, namelist, filter, compare);
}

/* ------------------------------------------------------------------------- */
/* open/create wrappers                                                       */
/* ------------------------------------------------------------------------- */

static int open_needs_mode(int flags) {
    if ((flags & O_CREAT) != 0) return 1;
#ifdef O_TMPFILE
    if ((flags & O_TMPFILE) == O_TMPFILE) return 1;
#endif
    return 0;
}

int open(const char* pathname, int flags, ...) {
    int (*fn)(const char*, int, ...) = REAL(open, int (*)(const char*, int, ...));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    if (open_needs_mode(flags)) {
        va_list arguments;
        va_start(arguments, flags);
        mode_t mode = va_arg(arguments, mode_t);
        va_end(arguments);
        return fn(path, flags, mode);
    }
    return fn(path, flags);
}

int open64(const char* pathname, int flags, ...) {
    int (*fn)(const char*, int, ...) = OPT_REAL(open64, int (*)(const char*, int, ...));
    if (fn == NULL) fn = REAL(open, int (*)(const char*, int, ...));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    if (open_needs_mode(flags)) {
        va_list arguments;
        va_start(arguments, flags);
        mode_t mode = va_arg(arguments, mode_t);
        va_end(arguments);
        return fn(path, flags, mode);
    }
    return fn(path, flags);
}

int openat(int dirfd, const char* pathname, int flags, ...) {
    int (*fn)(int, const char*, int, ...) =
        REAL(openat, int (*)(int, const char*, int, ...));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    if (open_needs_mode(flags)) {
        va_list arguments;
        va_start(arguments, flags);
        mode_t mode = va_arg(arguments, mode_t);
        va_end(arguments);
        return fn(dirfd, path, flags, mode);
    }
    return fn(dirfd, path, flags);
}

int openat64(int dirfd, const char* pathname, int flags, ...) {
    int (*fn)(int, const char*, int, ...) =
        OPT_REAL(openat64, int (*)(int, const char*, int, ...));
    if (fn == NULL) fn = REAL(openat, int (*)(int, const char*, int, ...));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    if (open_needs_mode(flags)) {
        va_list arguments;
        va_start(arguments, flags);
        mode_t mode = va_arg(arguments, mode_t);
        va_end(arguments);
        return fn(dirfd, path, flags, mode);
    }
    return fn(dirfd, path, flags);
}


/*
 * glibc fortify redirects open/openat calls with no mode argument to these
 * entry points. libstdc++'s std::filesystem directory iterator can therefore
 * reach __openat_2 directly and bypass the public openat() interposer.
 */
int __open_2(const char* pathname, int flags) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(
        pathname,
        path_buffer,
        sizeof(path_buffer)
    );
    if (path == NULL) return -1;

    debug_redirect("__open_2", pathname, path);

    int (*fn)(const char*, int) =
        OPT_REAL(__open_2, int (*)(const char*, int));
    if (fn != NULL) {
        return fn(path, flags);
    }

    int (*fallback)(const char*, int, ...) =
        REAL(open, int (*)(const char*, int, ...));
    return fallback(path, flags);
}

int __open64_2(const char* pathname, int flags) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(
        pathname,
        path_buffer,
        sizeof(path_buffer)
    );
    if (path == NULL) return -1;

    debug_redirect("__open64_2", pathname, path);

    int (*fn)(const char*, int) =
        OPT_REAL(__open64_2, int (*)(const char*, int));
    if (fn != NULL) {
        return fn(path, flags);
    }

    int (*fallback)(const char*, int, ...) =
        OPT_REAL(open64, int (*)(const char*, int, ...));
    if (fallback == NULL) {
        fallback = REAL(open, int (*)(const char*, int, ...));
    }
    return fallback(path, flags);
}

int __openat_2(int dirfd, const char* pathname, int flags) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(
        dirfd,
        pathname,
        path_buffer,
        sizeof(path_buffer)
    );
    if (path == NULL) return -1;

    debug_redirect("__openat_2", pathname, path);

    int (*fn)(int, const char*, int) =
        OPT_REAL(__openat_2, int (*)(int, const char*, int));
    if (fn != NULL) {
        return fn(dirfd, path, flags);
    }

    int (*fallback)(int, const char*, int, ...) =
        REAL(openat, int (*)(int, const char*, int, ...));
    return fallback(dirfd, path, flags);
}

int __openat64_2(int dirfd, const char* pathname, int flags) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(
        dirfd,
        pathname,
        path_buffer,
        sizeof(path_buffer)
    );
    if (path == NULL) return -1;

    debug_redirect("__openat64_2", pathname, path);

    int (*fn)(int, const char*, int) =
        OPT_REAL(__openat64_2, int (*)(int, const char*, int));
    if (fn != NULL) {
        return fn(dirfd, path, flags);
    }

    int (*fallback)(int, const char*, int, ...) =
        OPT_REAL(openat64, int (*)(int, const char*, int, ...));
    if (fallback == NULL) {
        fallback = REAL(openat, int (*)(int, const char*, int, ...));
    }
    return fallback(dirfd, path, flags);
}

int creat(const char* pathname, mode_t mode) {
    int (*fn)(const char*, mode_t) = REAL(creat, int (*)(const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

int creat64(const char* pathname, mode_t mode) {
    int (*fn)(const char*, mode_t) = OPT_REAL(creat64, int (*)(const char*, mode_t));
    if (fn == NULL) fn = REAL(creat, int (*)(const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

/* ------------------------------------------------------------------------- */
/* stat wrappers                                                              */
/* ------------------------------------------------------------------------- */

#ifndef STATX_MNT_ID
#define STATX_MNT_ID 0x00001000U
#endif
#ifndef STATX_MNT_ID_UNIQUE
#define STATX_MNT_ID_UNIQUE 0x00004000U
#endif

/* Linux UAPI ABI-fixed offset of stx_mnt_id in struct statx (Linux 5.8+). */
#define STATX_MNT_ID_OFFSET 0x90U

_Static_assert(
    sizeof(struct statx) >= STATX_MNT_ID_OFFSET + sizeof(uint64_t),
    "struct statx layout smaller than expected for stx_mnt_id"
);

static void fill_statx_mnt_id_if_missing(struct statx* st, unsigned int mask) {
    if (st == NULL) return;
    if ((mask & (STATX_MNT_ID | STATX_MNT_ID_UNIQUE)) == 0) return;
    if ((st->stx_mask & (STATX_MNT_ID | STATX_MNT_ID_UNIQUE)) != 0) return;

    uint32_t dev_hash = (st->stx_dev_major << 20) ^ st->stx_dev_minor;
    uint32_t mnt_id_32 = dev_hash & 0x7fffffffU;
    uint64_t mnt_id = mnt_id_32 != 0U ? (uint64_t)mnt_id_32 : 1ULL;
    memcpy((unsigned char*)st + STATX_MNT_ID_OFFSET, &mnt_id, sizeof(mnt_id));
    st->stx_mask |= STATX_MNT_ID;
}

int statx(int dirfd, const char* pathname, int flags, unsigned int mask, struct statx* st) {
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    int (*fn)(int, const char*, int, unsigned int, struct statx*) =
        OPT_REAL(statx, int (*)(int, const char*, int, unsigned int, struct statx*));
    int result;
    if (fn != NULL) {
        result = fn(dirfd, path, flags, mask, st);
    } else {
#ifdef SYS_statx
        result = (int)real_syscall_call(
            SYS_statx,
            dirfd,
            (long)path,
            flags,
            mask,
            (long)st,
            0
        );
#else
        errno = ENOSYS;
        return -1;
#endif
    }

    if (result == 0) fill_statx_mnt_id_if_missing(st, mask);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_statx_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_statx_if_sudo_configuration(st);
    }
    if (result == 0 && (flags & AT_SYMLINK_NOFOLLOW) != 0 &&
        should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-lstatx", pathname, path);
        spoof_statx_as_symlink(st, path);
    }
    return result;
}

int stat(const char* pathname, struct stat* st) {
    int (*fn)(const char*, struct stat*) = REAL(stat, int (*)(const char*, struct stat*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    return result;
}

int lstat(const char* pathname, struct stat* st) {
    int (*fn)(const char*, struct stat*) = REAL(lstat, int (*)(const char*, struct stat*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    if (result == 0 && should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-lstat", pathname, path);
        spoof_stat_as_symlink(st, path);
    }
    return result;
}

int fstat(int fd, struct stat* st) {
    int (*fn)(int, struct stat*) = REAL(fstat, int (*)(int, struct stat*));
    int result = fn(fd, st);
    if (result == 0 && fd_points_to_perf_data(fd)) spoof_stat_if_perf_data(st);
    if (result == 0 && fd_points_to_sudo_configuration(fd)) {
        spoof_stat_if_sudo_configuration(st);
    }
    return result;
}

int fstatat(int dirfd, const char* pathname, struct stat* st, int flags) {
    int (*fn)(int, const char*, struct stat*, int) =
        REAL(fstatat, int (*)(int, const char*, struct stat*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(dirfd, path, st, flags);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    if (result == 0 && (flags & AT_SYMLINK_NOFOLLOW) != 0 &&
        should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-fstatat", pathname, path);
        spoof_stat_as_symlink(st, path);
    }
    return result;
}

int newfstatat(int dirfd, const char* pathname, struct stat* st, int flags) {
    return fstatat(dirfd, pathname, st, flags);
}

int __newfstatat(int dirfd, const char* pathname, struct stat* st, int flags) {
    return fstatat(dirfd, pathname, st, flags);
}

#if defined(__USE_LARGEFILE64) || defined(_LARGEFILE64_SOURCE)
int stat64(const char* pathname, struct stat64* st) {
    int (*fn)(const char*, struct stat64*) =
        OPT_REAL(stat64, int (*)(const char*, struct stat64*));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    return result;
}

int lstat64(const char* pathname, struct stat64* st) {
    int (*fn)(const char*, struct stat64*) =
        OPT_REAL(lstat64, int (*)(const char*, struct stat64*));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    if (result == 0 && should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-lstat64", pathname, path);
        spoof_stat64_as_symlink(st, path);
    }
    return result;
}

int fstat64(int fd, struct stat64* st) {
    int (*fn)(int, struct stat64*) = OPT_REAL(fstat64, int (*)(int, struct stat64*));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    int result = fn(fd, st);
    if (result == 0 && fd_points_to_perf_data(fd)) spoof_stat64_if_perf_data(st);
    if (result == 0 && fd_points_to_sudo_configuration(fd)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    return result;
}

int fstatat64(int dirfd, const char* pathname, struct stat64* st, int flags) {
    int (*fn)(int, const char*, struct stat64*, int) =
        OPT_REAL(fstatat64, int (*)(int, const char*, struct stat64*, int));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn(dirfd, path, st, flags);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    if (result == 0 && (flags & AT_SYMLINK_NOFOLLOW) != 0 &&
        should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-fstatat64", pathname, path);
        spoof_stat64_as_symlink(st, path);
    }
    return result;
}
#endif

int __xstat(int version, const char* pathname, struct stat* st) {
    int (*fn)(int, const char*, struct stat*) =
        OPT_REAL(__xstat, int (*)(int, const char*, struct stat*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, path, st)
                            : REAL(stat, int (*)(const char*, struct stat*))(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    return result;
}

int __lxstat(int version, const char* pathname, struct stat* st) {
    int (*fn)(int, const char*, struct stat*) =
        OPT_REAL(__lxstat, int (*)(int, const char*, struct stat*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, path, st)
                            : REAL(lstat, int (*)(const char*, struct stat*))(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    if (result == 0 && should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-__lxstat", pathname, path);
        spoof_stat_as_symlink(st, path);
    }
    return result;
}

int __fxstat(int version, int fd, struct stat* st) {
    int (*fn)(int, int, struct stat*) =
        OPT_REAL(__fxstat, int (*)(int, int, struct stat*));
    int result = fn != NULL ? fn(version, fd, st)
                            : REAL(fstat, int (*)(int, struct stat*))(fd, st);
    if (result == 0 && fd_points_to_perf_data(fd)) spoof_stat_if_perf_data(st);
    if (result == 0 && fd_points_to_sudo_configuration(fd)) {
        spoof_stat_if_sudo_configuration(st);
    }
    return result;
}

int __fxstatat(int version, int dirfd, const char* pathname, struct stat* st, int flags) {
    int (*fn)(int, int, const char*, struct stat*, int) =
        OPT_REAL(__fxstatat, int (*)(int, int, const char*, struct stat*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, dirfd, path, st, flags)
                            : REAL(fstatat, int (*)(int, const char*, struct stat*, int))(
                                  dirfd, path, st, flags
                              );
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat_if_sudo_configuration(st);
    }
    if (result == 0 && (flags & AT_SYMLINK_NOFOLLOW) != 0 &&
        should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-__fxstatat", pathname, path);
        spoof_stat_as_symlink(st, path);
    }
    return result;
}

#if defined(__USE_LARGEFILE64) || defined(_LARGEFILE64_SOURCE)
int __xstat64(int version, const char* pathname, struct stat64* st) {
    int (*fn)(int, const char*, struct stat64*) =
        OPT_REAL(__xstat64, int (*)(int, const char*, struct stat64*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, path, st) : stat64(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    return result;
}

int __lxstat64(int version, const char* pathname, struct stat64* st) {
    int (*fn)(int, const char*, struct stat64*) =
        OPT_REAL(__lxstat64, int (*)(int, const char*, struct stat64*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, path, st) : lstat64(path, st);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    if (result == 0 && should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-__lxstat64", pathname, path);
        spoof_stat64_as_symlink(st, path);
    }
    return result;
}

int __fxstat64(int version, int fd, struct stat64* st) {
    int (*fn)(int, int, struct stat64*) =
        OPT_REAL(__fxstat64, int (*)(int, int, struct stat64*));
    int result = fn != NULL ? fn(version, fd, st) : fstat64(fd, st);
    if (result == 0 && fd_points_to_perf_data(fd)) spoof_stat64_if_perf_data(st);
    if (result == 0 && fd_points_to_sudo_configuration(fd)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    return result;
}

int __fxstatat64(
    int version,
    int dirfd,
    const char* pathname,
    struct stat64* st,
    int flags
) {
    int (*fn)(int, int, const char*, struct stat64*, int) =
        OPT_REAL(__fxstatat64, int (*)(int, int, const char*, struct stat64*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    int result = fn != NULL ? fn(version, dirfd, path, st, flags)
                            : fstatat64(dirfd, path, st, flags);
    if (result == 0 && is_perf_path_either(pathname, path)) spoof_stat64_if_perf_data(st);
    if (result == 0 && is_sudo_configuration_path_either(pathname, path)) {
        spoof_stat64_if_sudo_configuration(st);
    }
    if (result == 0 && (flags & AT_SYMLINK_NOFOLLOW) != 0 &&
        should_synthesize_physical_root_symlink(pathname, path)) {
        debug_path_operation("canonical-__fxstatat64", pathname, path);
        spoof_stat64_as_symlink(st, path);
    }
    return result;
}
#endif

/* ------------------------------------------------------------------------- */
/* Directory and node creation                                                */
/* ------------------------------------------------------------------------- */

int mkdir(const char* pathname, mode_t mode) {
    int (*fn)(const char*, mode_t) = REAL(mkdir, int (*)(const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

int mkdirat(int dirfd, const char* pathname, mode_t mode) {
    int (*fn)(int, const char*, mode_t) =
        REAL(mkdirat, int (*)(int, const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, mode);
}

int mkfifo(const char* pathname, mode_t mode) {
    int (*fn)(const char*, mode_t) = REAL(mkfifo, int (*)(const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

int mkfifoat(int dirfd, const char* pathname, mode_t mode) {
    int (*fn)(int, const char*, mode_t) =
        REAL(mkfifoat, int (*)(int, const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, mode);
}

int mknod(const char* pathname, mode_t mode, dev_t device) {
    int (*fn)(const char*, mode_t, dev_t) =
        REAL(mknod, int (*)(const char*, mode_t, dev_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode, device);
}

int mknodat(int dirfd, const char* pathname, mode_t mode, dev_t device) {
    int (*fn)(int, const char*, mode_t, dev_t) =
        REAL(mknodat, int (*)(int, const char*, mode_t, dev_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, mode, device);
}

int rmdir(const char* pathname) {
    int (*fn)(const char*) = REAL(rmdir, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path);
}

int __rmdir(const char* pathname) {
    int (*fn)(const char*) = OPT_REAL(__rmdir, int (*)(const char*));
    if (fn == NULL) fn = REAL(rmdir, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path);
}

/* ------------------------------------------------------------------------- */
/* Permissions and ownership                                                  */
/* ------------------------------------------------------------------------- */

int chmod(const char* pathname, mode_t mode) {
    int (*fn)(const char*, mode_t) = REAL(chmod, int (*)(const char*, mode_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

static int emulate_fchmodat_empty_path(int dirfd, mode_t mode) {
    if (dirfd < 0) {
        errno = EBADF;
        return -1;
    }

    int (*real_fstatat_fn)(int, const char*, struct stat*, int) =
        REAL(fstatat, int (*)(int, const char*, struct stat*, int));
    struct stat st;
    if (real_fstatat_fn(dirfd, "", &st, AT_EMPTY_PATH) == 0 && S_ISLNK(st.st_mode)) {
        errno = EOPNOTSUPP;
        return -1;
    }

    if (fchmod(dirfd, mode) == 0) {
        return 0;
    }

    /*
     * O_PATH file descriptors fail fchmod(2) with EBADF. Fall back to chmod()
     * via /proc/self/fd/<dirfd>, and if Android SELinux blocks that, via the
     * resolved physical path.
     */
    if (errno == EBADF || errno == EINVAL) {
        int (*real_chmod_fn)(const char*, mode_t) =
            REAL(chmod, int (*)(const char*, mode_t));
        char proc_fd[64];
        int n = snprintf(proc_fd, sizeof(proc_fd), "/proc/self/fd/%d", dirfd);
        if (n > 0 && (size_t)n < sizeof(proc_fd) &&
            real_chmod_fn(proc_fd, mode) == 0) {
            return 0;
        }

        char resolved[REDIR_BUF_SIZE];
        if (read_dirfd_path(dirfd, resolved, sizeof(resolved)) &&
            real_chmod_fn(resolved, mode) == 0) {
            return 0;
        }
    }

    return -1;
}

int fchmodat(int dirfd, const char* pathname, mode_t mode, int flags) {
    int (*fn)(int, const char*, mode_t, int) =
        REAL(fchmodat, int (*)(int, const char*, mode_t, int));
    int empty_path = (flags & AT_EMPTY_PATH) != 0 && (pathname == NULL || pathname[0] == '\0');
    const char* path = "";
    char path_buffer[REDIR_BUF_SIZE];
    if (!empty_path) {
        path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
    }
    int rc = fn(dirfd, path, mode, flags);
    if (rc != 0 && empty_path &&
        (errno == EINVAL || errno == ENOSYS || errno == EOPNOTSUPP || errno == EBADF)) {
        return emulate_fchmodat_empty_path(dirfd, mode);
    }
    return rc;
}

int chown(const char* pathname, uid_t owner, gid_t group) {
    int (*fn)(const char*, uid_t, gid_t) = REAL(chown, int (*)(const char*, uid_t, gid_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    uid_t app_uid = cached_app_uid();
    gid_t app_gid = cached_app_gid();
    return fn(path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group);
}

int lchown(const char* pathname, uid_t owner, gid_t group) {
    int (*fn)(const char*, uid_t, gid_t) = REAL(lchown, int (*)(const char*, uid_t, gid_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    uid_t app_uid = cached_app_uid();
    gid_t app_gid = cached_app_gid();
    return fn(path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group);
}

int fchownat(int dirfd, const char* pathname, uid_t owner, gid_t group, int flags) {
    int (*fn)(int, const char*, uid_t, gid_t, int) = REAL(fchownat, int (*)(int, const char*, uid_t, gid_t, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    uid_t app_uid = cached_app_uid();
    gid_t app_gid = cached_app_gid();
    return fn(dirfd, path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, flags);
}

int fchown(int fd, uid_t owner, gid_t group) {
    uid_t app_uid = cached_app_uid();
    gid_t app_gid = cached_app_gid();
    return real_syscall_call(SYS_fchown, fd, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, 0, 0, 0);
}

/* ------------------------------------------------------------------------- */
/* Removal, links and renames                                                 */
/* ------------------------------------------------------------------------- */

int unlink(const char* pathname) {
    int (*fn)(const char*) = REAL(unlink, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path);
}

int __unlink(const char* pathname) {
    int (*fn)(const char*) = OPT_REAL(__unlink, int (*)(const char*));
    if (fn == NULL) fn = REAL(unlink, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path);
}

int unlinkat(int dirfd, const char* pathname, int flags) {
    int (*fn)(int, const char*, int) = REAL(unlinkat, int (*)(int, const char*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, flags);
}

int __unlinkat(int dirfd, const char* pathname, int flags) {
    int (*fn)(int, const char*, int) =
        OPT_REAL(__unlinkat, int (*)(int, const char*, int));
    if (fn == NULL) fn = REAL(unlinkat, int (*)(int, const char*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, flags);
}

int remove(const char* pathname) {
    int (*fn)(const char*) = REAL(remove, int (*)(const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path);
}

static int path_is_android_external_storage(const char* path) {
    if (path == NULL || path[0] != '/') return 0;

    return path_starts_with_component(path, "/storage/emulated") ||
           path_starts_with_component(path, "/sdcard") ||
           path_starts_with_component(path, "/mnt/user") ||
           path_starts_with_component(path, "/mnt/runtime");
}

static int path_reference_is_android_external_storage(
    int dirfd,
    const char* path
) {
    if (path == NULL || path[0] == '\0') return 0;
    if (path[0] == '/') return path_is_android_external_storage(path);

    char directory[REDIR_BUF_SIZE];
    if (dirfd == AT_FDCWD) {
        if (getcwd(directory, sizeof(directory)) == NULL) return 0;
    } else if (!read_dirfd_path(dirfd, directory, sizeof(directory))) {
        return 0;
    }

    return path_is_android_external_storage(directory);
}

static int path_reference_is_physical_app_storage(
    int dirfd,
    const char* path
) {
    if (path == NULL || path[0] == '\0') return 0;

    if (path[0] == '/') {
        return path_is_physical_app_path(path);
    }

    char directory[REDIR_BUF_SIZE];
    if (dirfd == AT_FDCWD) {
        if (getcwd(directory, sizeof(directory)) == NULL) return 0;
    } else if (!read_dirfd_path(dirfd, directory, sizeof(directory))) {
        return 0;
    }

    return path_is_physical_app_path(directory);
}

static int should_emulate_hardlink(
    int error,
    int source_dirfd,
    const char* source,
    int destination_dirfd,
    const char* destination
) {
    int saved_errno = errno;

    int source_external =
        path_reference_is_android_external_storage(source_dirfd, source);

    int destination_external =
        path_reference_is_android_external_storage(
            destination_dirfd,
            destination
        );

    int source_app_storage =
        path_reference_is_physical_app_storage(source_dirfd, source);

    int destination_app_storage =
        path_reference_is_physical_app_storage(
            destination_dirfd,
            destination
        );

    /*
     * Android may deny link/linkat with EACCES or EPERM even inside an app's
     * private files directory. This is a platform restriction rather than an
     * extraction-path failure, so emulate such hard links by copying regular
     * files when both operands are within the app-owned storage tree.
     *
     * External/shared storage also commonly rejects hard links, but only use
     * the copy fallback when both operands are on the same supported class of
     * Android storage. Never turn arbitrary permission failures elsewhere into
     * successful copies.
     */
    int unsupported_error =
        error == EACCES ||
        error == EPERM ||
        error == EXDEV ||
        error == EOPNOTSUPP;

    int both_app_storage =
        source_app_storage && destination_app_storage;

    int both_external_storage =
        source_external && destination_external;

    int should_emulate =
        unsupported_error &&
        (both_app_storage || both_external_storage);

    errno = saved_errno;
    return should_emulate;
}

static int copy_regular_file_at(
    int source_dirfd,
    const char* source,
    int destination_dirfd,
    const char* destination,
    int follow_source_symlink
) {
    int (*real_openat_fn)(int, const char*, int, ...) =
        REAL(openat, int (*)(int, const char*, int, ...));

    int (*real_unlinkat_fn)(int, const char*, int) =
        REAL(unlinkat, int (*)(int, const char*, int));

    int source_flags = O_RDONLY | O_CLOEXEC;
#ifdef O_NOFOLLOW
    if (!follow_source_symlink) source_flags |= O_NOFOLLOW;
#endif

    int source_fd = real_openat_fn(
        source_dirfd,
        source,
        source_flags
    );

    if (source_fd < 0) {
        return -1;
    }

    struct stat source_stat;

    if (fstat(source_fd, &source_stat) < 0) {
        int saved_errno = errno;
        close(source_fd);
        errno = saved_errno;
        return -1;
    }

    if (!S_ISREG(source_stat.st_mode)) {
        close(source_fd);
        errno = EOPNOTSUPP;
        return -1;
    }

    int destination_fd = real_openat_fn(
        destination_dirfd,
        destination,
        O_WRONLY | O_CREAT | O_EXCL | O_CLOEXEC,
        source_stat.st_mode & 07777
    );

    if (destination_fd < 0) {
        int saved_errno = errno;
        close(source_fd);
        errno = saved_errno;
        return -1;
    }

    int result = 0;

    /*
     * Prefer kernel-space copy_file_range(2) first to avoid user-space buffer
     * copies and stack pressure. Fall back to a small 8 KB stack buffer if the
     * kernel/filesystem rejects copy_file_range.
     */
    off_t remaining = source_stat.st_size;
    int use_read_write_fallback = 0;
#ifdef SYS_copy_file_range
    while (remaining > 0) {
        size_t chunk = (size_t)remaining > (1u << 24) ? (1u << 24) : (size_t)remaining;
        ssize_t copied = (ssize_t)real_syscall_call(
            SYS_copy_file_range,
            source_fd,
            0,
            destination_fd,
            0,
            (long)chunk,
            0
        );
        if (copied < 0) {
            if (errno == EINTR) continue;
            use_read_write_fallback = 1;
            break;
        }
        if (copied == 0) break;
        remaining -= copied;
    }
#else
    use_read_write_fallback = 1;
#endif

    if (use_read_write_fallback) {
        char buffer[8192];

        for (;;) {
            ssize_t count = read(source_fd, buffer, sizeof(buffer));

            if (count == 0) {
                break;
            }

            if (count < 0) {
                if (errno == EINTR) {
                    continue;
                }

                result = -1;
                break;
            }

            ssize_t offset = 0;

            while (offset < count) {
                ssize_t written = write(
                    destination_fd,
                    buffer + offset,
                    (size_t)(count - offset)
                );

                if (written < 0) {
                    if (errno == EINTR) {
                        continue;
                    }

                    result = -1;
                    break;
                }

                if (written == 0) {
                    errno = EIO;
                    result = -1;
                    break;
                }

                offset += written;
            }

            if (result < 0) {
                break;
            }
        }
    }

    int saved_errno = errno;

    if (result == 0) {
        /*
         * Android may reject some mode bits, so do not fail extraction merely
         * because setuid/setgid bits cannot be restored.
         */
        (void)fchmod(destination_fd, source_stat.st_mode & 07777);

#if defined(__linux__)
        const struct timespec source_times[2] = {
            source_stat.st_atim,
            source_stat.st_mtim
        };
        (void)futimens(destination_fd, source_times);
#endif
    }

    if (close(destination_fd) < 0 && result == 0) {
        result = -1;
        saved_errno = errno;
    }

    close(source_fd);

    if (result < 0) {
        real_unlinkat_fn(destination_dirfd, destination, 0);
        errno = saved_errno;
    }

    return result;
}

static int emulate_hardlink_at(
    int source_dirfd,
    const char* source,
    int destination_dirfd,
    const char* destination,
    int follow_source_symlink
) {
    int result = copy_regular_file_at(
        source_dirfd,
        source,
        destination_dirfd,
        destination,
        follow_source_symlink
    );

    if (result == 0 && path_redirect_debug_enabled()) {
        fprintf(
            stderr,
            "path_redirect: emulated hardlink by copying %s -> %s\n",
            source,
            destination
        );
    }

    return result;
}

int link(const char* oldpath, const char* newpath) {
    int caller_errno = errno;
    int (*fn)(const char*, const char*) =
        REAL(link, int (*)(const char*, const char*));

    char old_buffer[REDIR_BUF_SIZE];
    char new_buffer[REDIR_BUF_SIZE];

    const char* old_redirected =
        redirect_path(oldpath, old_buffer, sizeof(old_buffer));

    const char* new_redirected =
        redirect_path(newpath, new_buffer, sizeof(new_buffer));

    if (old_redirected == NULL || new_redirected == NULL) {
        return -1;
    }

    int result = fn(old_redirected, new_redirected);

    int operation_errno = result == -1 ? errno : 0;

    debug_hardlink_operation(
        "link",
        AT_FDCWD,
        oldpath,
        old_redirected,
        AT_FDCWD,
        newpath,
        new_redirected,
        0,
        result,
        operation_errno
    );

    if (result == -1) {
        errno = operation_errno;
    }

    if (result == 0) {
        return 0;
    }

    int link_errno = errno;

    if (!should_emulate_hardlink(
            link_errno,
            AT_FDCWD,
            old_redirected,
            AT_FDCWD,
            new_redirected
        )) {
        return -1;
    }

    if (emulate_hardlink_at(
            AT_FDCWD,
            old_redirected,
            AT_FDCWD,
            new_redirected,
            0
        ) == 0) {
        errno = caller_errno;
        return 0;
    }

    /*
     * Prefer the emulation error when it describes a real copy failure.
     * Otherwise preserve the original link failure.
     */
    if (errno == EOPNOTSUPP) {
        errno = link_errno;
    }

    return -1;
}

int linkat(
    int olddirfd,
    const char* oldpath,
    int newdirfd,
    const char* newpath,
    int flags
) {
    int caller_errno = errno;
    int (*fn)(int, const char*, int, const char*, int) =
        REAL(linkat, int (*)(int, const char*, int, const char*, int));

    char old_buffer[REDIR_BUF_SIZE];
    char new_buffer[REDIR_BUF_SIZE];

    const char* old_redirected = redirect_at_path(
        olddirfd,
        oldpath,
        old_buffer,
        sizeof(old_buffer)
    );

    const char* new_redirected = redirect_at_path(
        newdirfd,
        newpath,
        new_buffer,
        sizeof(new_buffer)
    );

    if (old_redirected == NULL || new_redirected == NULL) {
        return -1;
    }

    int result = fn(
        olddirfd,
        old_redirected,
        newdirfd,
        new_redirected,
        flags
    );

    int operation_errno = result == -1 ? errno : 0;

    debug_hardlink_operation(
        "linkat",
        olddirfd,
        oldpath,
        old_redirected,
        newdirfd,
        newpath,
        new_redirected,
        flags,
        result,
        operation_errno
    );

    if (result == -1) {
        errno = operation_errno;
    }

    if (result == 0) {
        return 0;
    }

    int link_errno = errno;

    if (!should_emulate_hardlink(
            link_errno,
            olddirfd,
            old_redirected,
            newdirfd,
            new_redirected
        )) {
        return -1;
    }

    /*
     * Tar's normal hard-link extraction uses path-based linkat without
     * AT_EMPTY_PATH. Leave unusual fd-only operations untouched.
     */
    if ((flags & AT_EMPTY_PATH) != 0 || oldpath[0] == '\0') {
        errno = link_errno;
        return -1;
    }

    if (emulate_hardlink_at(
            olddirfd,
            old_redirected,
            newdirfd,
            new_redirected,
            (flags & AT_SYMLINK_FOLLOW) != 0
        ) == 0) {
        errno = caller_errno;
        return 0;
    }

    if (errno == EOPNOTSUPP) {
        errno = link_errno;
    }

    return -1;
}

static const char* redirect_creation_path(
    const char* path,
    char* buffer,
    size_t buffer_size
) {
    if (path == NULL || path[0] == '\0' || path[0] != '/') {
        return path;
    }

    const char* check_path = canonicalize_android_user_path(path, buffer, buffer_size);
    if (check_path == NULL) return NULL;

    if (path_is_physical_app_path(check_path)) {
        return check_path;
    }

    /*
     * Creation below /bin must stay below the physical /bin path.
     * Never use the /usr/bin lookup fallback here.
     */
    if (path_starts_with_component(check_path, "/bin")) {
        const char* redirected = redirect_virtual_root(
            check_path,
            "/bin",
            "/bin",
            buffer,
            buffer_size
        );
        debug_redirect("bin-create", path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/sbin")) {
        const char* redirected = redirect_virtual_root(
            check_path,
            "/sbin",
            "/sbin",
            buffer,
            buffer_size
        );
        debug_redirect("sbin-create", path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/lib64")) {
        const char* redirected = redirect_virtual_root(
            check_path,
            "/lib64",
            "/lib64",
            buffer,
            buffer_size
        );
        debug_redirect("lib64-create", path, redirected);
        return redirected;
    }

    if (path_starts_with_component(check_path, "/lib")) {
        const char* redirected = redirect_virtual_root(
            check_path,
            "/lib",
            "/lib",
            buffer,
            buffer_size
        );
        debug_redirect("lib-create", path, redirected);
        return redirected;
    }

    return redirect_path(check_path, buffer, buffer_size);
}

int symlink(const char* target, const char* linkpath) {
    int (*fn)(const char*, const char*) =
        REAL(symlink, int (*)(const char*, const char*));

    char target_buffer[REDIR_BUF_SIZE];
    char link_buffer[REDIR_BUF_SIZE];

    const char* redirected_link =
        redirect_creation_path(
            linkpath,
            link_buffer,
            sizeof(link_buffer)
        );
    if (redirected_link == NULL) return -1;

    const char* redirected_target =
        redirect_symlink_target_for_link(
            target,
            AT_FDCWD,
            redirected_link,
            target_buffer,
            sizeof(target_buffer)
        );

    if (redirected_target == NULL) return -1;

    int result = fn(redirected_target, redirected_link);
    int operation_errno = errno;

    if (path_redirect_debug_enabled()) {
        fprintf(
            stderr,
            "path_redirect: symlink "
            "target=%s redirected_target=%s "
            "link=%s redirected_link=%s "
            "result=%d errno=%d (%s)\n",
            target,
            redirected_target,
            linkpath,
            redirected_link,
            result,
            operation_errno,
            strerror(operation_errno)
        );
    }

    errno = operation_errno;
    return result;
}

int symlinkat(const char* target, int newdirfd, const char* linkpath) {
    int (*fn)(const char*, int, const char*) =
        REAL(symlinkat, int (*)(const char*, int, const char*));

    char target_buffer[REDIR_BUF_SIZE];
    char link_buffer[REDIR_BUF_SIZE];

    const char* redirected_link;

    if (linkpath != NULL && linkpath[0] == '/') {
        redirected_link = redirect_creation_path(
            linkpath,
            link_buffer,
            sizeof(link_buffer)
        );
    } else {
        redirected_link = redirect_at_path(
            newdirfd,
            linkpath,
            link_buffer,
            sizeof(link_buffer)
        );
    }

    if (redirected_link == NULL) return -1;

    const char* redirected_target =
        redirect_symlink_target_for_link(
            target,
            newdirfd,
            redirected_link,
            target_buffer,
            sizeof(target_buffer)
        );

    if (redirected_target == NULL) return -1;

    int result = fn(
        redirected_target,
        newdirfd,
        redirected_link
    );

    int operation_errno = errno;

    if (path_redirect_debug_enabled()) {
        char directory[REDIR_BUF_SIZE];
        const char* directory_text = "(unresolved)";

        if (newdirfd == AT_FDCWD) {
            if (getcwd(directory, sizeof(directory)) != NULL) {
                directory_text = directory;
            }
        } else if (read_dirfd_path(
                       newdirfd,
                       directory,
                       sizeof(directory)
                   )) {
            directory_text = directory;
        }

        fprintf(
            stderr,
            "path_redirect: symlinkat "
            "dirfd=%d directory=%s "
            "target=%s redirected_target=%s "
            "link=%s redirected_link=%s "
            "result=%d errno=%d (%s)\n",
            newdirfd,
            directory_text,
            target,
            redirected_target,
            linkpath,
            redirected_link,
            result,
            operation_errno,
            strerror(operation_errno)
        );
    }

    errno = operation_errno;
    return result;
}

int rename(const char* oldpath, const char* newpath) {
    int (*fn)(const char*, const char*) =
        REAL(rename, int (*)(const char*, const char*));
    char old_buffer[REDIR_BUF_SIZE];
    char new_buffer[REDIR_BUF_SIZE];
    const char* old_redirected = redirect_path(oldpath, old_buffer, sizeof(old_buffer));
    const char* new_redirected = redirect_path(newpath, new_buffer, sizeof(new_buffer));
    if (old_redirected == NULL || new_redirected == NULL) return -1;
    return fn(old_redirected, new_redirected);
}

int renameat(int olddirfd, const char* oldpath, int newdirfd, const char* newpath) {
    int (*fn)(int, const char*, int, const char*) =
        REAL(renameat, int (*)(int, const char*, int, const char*));
    char old_buffer[REDIR_BUF_SIZE];
    char new_buffer[REDIR_BUF_SIZE];
    const char* old_redirected = redirect_at_path(olddirfd, oldpath, old_buffer, sizeof(old_buffer));
    const char* new_redirected = redirect_at_path(newdirfd, newpath, new_buffer, sizeof(new_buffer));
    if (old_redirected == NULL || new_redirected == NULL) return -1;
    return fn(olddirfd, old_redirected, newdirfd, new_redirected);
}

static int renameat2_can_fall_back(int error, unsigned int flags) {
    if (flags != 0) return 0;

    return error == ENOSYS ||
           error == EINVAL ||
           error == EOPNOTSUPP;
}

static int call_renameat2_compat(
    int olddirfd,
    const char* oldpath,
    int newdirfd,
    const char* newpath,
    unsigned int flags
) {
    int caller_errno = errno;
    int result;
    int (*fn)(int, const char*, int, const char*, unsigned int) =
        OPT_REAL(renameat2, int (*)(int, const char*, int, const char*, unsigned int));

    if (fn != NULL) {
        result = fn(olddirfd, oldpath, newdirfd, newpath, flags);
    } else {
#ifdef SYS_renameat2
        result = (int)real_syscall_call(
            SYS_renameat2,
            olddirfd,
            (long)oldpath,
            newdirfd,
            (long)newpath,
            flags,
            0
        );
#else
        errno = ENOSYS;
        result = -1;
#endif
    }

    if (result != -1 || !renameat2_can_fall_back(errno, flags)) {
        return result;
    }

    /* renameat2(..., flags = 0) is exactly renameat(). */
    int original_errno = errno;
    int (*fallback)(int, const char*, int, const char*) =
        REAL(renameat, int (*)(int, const char*, int, const char*));

    result = fallback(olddirfd, oldpath, newdirfd, newpath);
    if (result == 0) {
        if (path_redirect_debug_enabled()) {
            fprintf(
                stderr,
                "path_redirect: renameat2(flags=0) fell back to renameat after errno=%d\n",
                original_errno
            );
        }
        errno = caller_errno;
    }
    return result;
}

int renameat2(
    int olddirfd,
    const char* oldpath,
    int newdirfd,
    const char* newpath,
    unsigned int flags
) {
    char old_buffer[REDIR_BUF_SIZE];
    char new_buffer[REDIR_BUF_SIZE];
    const char* old_redirected =
        redirect_at_path(olddirfd, oldpath, old_buffer, sizeof(old_buffer));
    const char* new_redirected =
        redirect_at_path(newdirfd, newpath, new_buffer, sizeof(new_buffer));
    if (old_redirected == NULL || new_redirected == NULL) return -1;

    return call_renameat2_compat(
        olddirfd,
        old_redirected,
        newdirfd,
        new_redirected,
        flags
    );
}


/* ------------------------------------------------------------------------- */
/* Direct syscall wrapper                                                     */
/*                                                                           */
/* Keep this in addition to the public libc interposers above. Some programs  */
/* call syscall(2) directly and would otherwise bypass path redirection.      */
/* ------------------------------------------------------------------------- */

__attribute__((visibility("hidden"), noinline, used))
long path_redirect_syscall_dispatch(
    long number,
    long argument1,
    long argument2,
    long argument3,
    long argument4,
    long argument5,
    long argument6
) {
    char path_buffer[REDIR_BUF_SIZE];
    char second_path_buffer[REDIR_BUF_SIZE];

#ifdef SYS_readlink
    if (number == SYS_readlink) {
        const char* original = (const char*)argument1;
        const char* identity = executable_identity_for_path(original);
        if (identity != NULL) {
            return copy_readlink_result(
                identity,
                (char*)argument2,
                (size_t)argument3
            );
        }

        const char* path = redirect_path(
            original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (path == NULL) return -1;
        ssize_t synthetic_result;
        if (copy_physical_canonical_target(
                original, path, (char*)argument2, (size_t)argument3, &synthetic_result
            )) {
            return synthetic_result;
        }
        debug_path_operation("syscall(SYS_readlink)", original, path);
        return real_syscall_call(
            number,
            (long)path,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_readlinkat
    if (number == SYS_readlinkat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;

        if (original != NULL && original[0] == '/') {
            const char* identity = executable_identity_for_path(original);
            if (identity != NULL) {
                return copy_readlink_result(
                    identity,
                    (char*)argument3,
                    (size_t)argument4
                );
            }
        }

        const char* path = redirect_at_path(
            dirfd,
            original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (path == NULL) return -1;
        ssize_t synthetic_result;
        if (copy_physical_canonical_target(
                original, path, (char*)argument3, (size_t)argument4, &synthetic_result
            )) {
            return synthetic_result;
        }
        debug_path_operation("syscall(SYS_readlinkat)", original, path);
        return real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_statx
    if (number == SYS_statx) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(
            dirfd,
            original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (path == NULL) return -1;

        debug_path_operation("syscall(SYS_statx)", original, path);
        long result = real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );

        if (result == 0) {
            fill_statx_mnt_id_if_missing(
                (struct statx*)argument5,
                (unsigned int)argument4
            );
        }
        if (result == 0 && is_perf_path_either(original, path)) {
            spoof_statx_if_perf_data((struct statx*)argument5);
        }
        if (result == 0 && is_sudo_configuration_path_either(original, path)) {
            spoof_statx_if_sudo_configuration((struct statx*)argument5);
        }
        if (result == 0 && (((int)argument3) & AT_SYMLINK_NOFOLLOW) != 0 &&
            should_synthesize_physical_root_symlink(original, path)) {
            debug_path_operation("canonical-syscall-statx", original, path);
            spoof_statx_as_symlink((struct statx*)argument5, path);
        }
        return result;
    }
#endif

#ifdef SYS_newfstatat
    if (number == SYS_newfstatat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(
            dirfd,
            original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (path == NULL) return -1;

        debug_path_operation("syscall(SYS_newfstatat)", original, path);
        long result = real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (result == 0 && is_perf_path_either(original, path)) {
            spoof_stat_if_perf_data((struct stat*)argument3);
        }
        if (result == 0 && is_sudo_configuration_path_either(original, path)) {
            spoof_stat_if_sudo_configuration((struct stat*)argument3);
        }
        if (result == 0 && (((int)argument4) & AT_SYMLINK_NOFOLLOW) != 0 &&
            should_synthesize_physical_root_symlink(original, path)) {
            debug_path_operation("canonical-syscall-newfstatat", original, path);
            spoof_stat_as_symlink((struct stat*)argument3, path);
        }
        return result;
    }
#endif

#if defined(SYS_fstatat64) && (!defined(SYS_newfstatat) || SYS_fstatat64 != SYS_newfstatat)
    if (number == SYS_fstatat64) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(
            dirfd,
            original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (path == NULL) return -1;

        debug_path_operation("syscall(SYS_fstatat64)", original, path);
        long result = real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (result == 0 && is_perf_path_either(original, path)) {
            spoof_stat64_if_perf_data((struct stat64*)argument3);
        }
        if (result == 0 && is_sudo_configuration_path_either(original, path)) {
            spoof_stat64_if_sudo_configuration((struct stat64*)argument3);
        }
        if (result == 0 && (((int)argument4) & AT_SYMLINK_NOFOLLOW) != 0 &&
            should_synthesize_physical_root_symlink(original, path)) {
            debug_path_operation("canonical-syscall-fstatat64", original, path);
            spoof_stat64_as_symlink((struct stat64*)argument3, path);
        }
        return result;
    }
#endif

#ifdef SYS_stat
    if (number == SYS_stat) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_stat)", original, path);
        long result = real_syscall_call(
            number,
            (long)path,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (result == 0 && is_perf_path_either(original, path)) {
            spoof_stat_if_perf_data((struct stat*)argument2);
        }
        if (result == 0 && is_sudo_configuration_path_either(original, path)) {
            spoof_stat_if_sudo_configuration((struct stat*)argument2);
        }
        return result;
    }
#endif

#ifdef SYS_lstat
    if (number == SYS_lstat) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_lstat)", original, path);
        long result = real_syscall_call(
            number,
            (long)path,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (result == 0 && is_perf_path_either(original, path)) {
            spoof_stat_if_perf_data((struct stat*)argument2);
        }
        if (result == 0 && is_sudo_configuration_path_either(original, path)) {
            spoof_stat_if_sudo_configuration((struct stat*)argument2);
        }
        if (result == 0 && should_synthesize_physical_root_symlink(original, path)) {
            debug_path_operation("canonical-syscall-lstat", original, path);
            spoof_stat_as_symlink((struct stat*)argument2, path);
        }
        return result;
    }
#endif

#ifdef SYS_access
    if (number == SYS_access) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_access)", original, path);
        return real_syscall_call(
            number,
            (long)path,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_faccessat
    if (number == SYS_faccessat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_faccessat)", original, path);
        return real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_faccessat2
    if (number == SYS_faccessat2) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        int mode = (int)argument3;
        int flags = (int)argument4;
        char path_buffer[REDIR_BUF_SIZE];
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_faccessat2) -> fallback faccessat", original, path);
        int (*fallback)(int, const char*, int, int) =
            REAL(faccessat, int (*)(int, const char*, int, int));
        if (fallback != NULL) {
            return fallback(dirfd, path, mode, flags);
        }
        errno = ENOSYS;
        return -1;
    }
#endif

#ifdef SYS_chdir
    if (number == SYS_chdir) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_chdir)", original, path);
        long rc = real_syscall_call(
            number,
            (long)path,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (rc == 0) invalidate_cwd_cache();
        return rc;
    }
#endif

#ifdef SYS_fchdir
    if (number == SYS_fchdir) {
        long rc = real_syscall_call(
            number,
            argument1,
            argument2,
            argument3,
            argument4,
            argument5,
            argument6
        );
        if (rc == 0) invalidate_cwd_cache();
        return rc;
    }
#endif

#ifdef SYS_mkdir
    if (number == SYS_mkdir) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_mkdir)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_mkdirat
    if (number == SYS_mkdirat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_mkdirat)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_mknod
    if (number == SYS_mknod) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_mknod)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_mknodat
    if (number == SYS_mknodat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_mknodat)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_rmdir
    if (number == SYS_rmdir) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_rmdir)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_unlink
    if (number == SYS_unlink) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_unlink)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_unlinkat
    if (number == SYS_unlinkat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_unlinkat)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_open
    if (number == SYS_open) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_open)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_openat
    if (number == SYS_openat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_openat)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_openat2
    if (number == SYS_openat2) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_openat2)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_link
    if (number == SYS_link) {
        int caller_errno = errno;
        const char* old_original = (const char*)argument1;
        const char* new_original = (const char*)argument2;

        const char* old_path = redirect_path(
            old_original,
            path_buffer,
            sizeof(path_buffer)
        );

        const char* new_path = redirect_path(
            new_original,
            second_path_buffer,
            sizeof(second_path_buffer)
        );

        if (old_path == NULL || new_path == NULL) {
            return -1;
        }

        long result = real_syscall_call(
            number,
            (long)old_path,
            (long)new_path,
            argument3,
            argument4,
            argument5,
            argument6
        );

        int operation_errno = result == -1 ? errno : 0;

        debug_hardlink_operation(
            "syscall(SYS_link)",
            AT_FDCWD,
            old_original,
            old_path,
            AT_FDCWD,
            new_original,
            new_path,
            0,
            (int)result,
            operation_errno
        );

        if (result == -1) {
            errno = operation_errno;
        }

        if (result == 0) {
            return 0;
        }

        int link_errno = errno;

        if (should_emulate_hardlink(
                link_errno,
                AT_FDCWD,
                old_path,
                AT_FDCWD,
                new_path
            ) &&
            emulate_hardlink_at(
                AT_FDCWD,
                old_path,
                AT_FDCWD,
                new_path,
                0
            ) == 0) {
            errno = caller_errno;
            return 0;
        }

        if (errno == EOPNOTSUPP) {
            errno = link_errno;
        }

        return -1;
    }
#endif

#ifdef SYS_linkat
    if (number == SYS_linkat) {
        int caller_errno = errno;
        int olddirfd = (int)argument1;
        const char* old_original = (const char*)argument2;
        int newdirfd = (int)argument3;
        const char* new_original = (const char*)argument4;
        int flags = (int)argument5;

        const char* old_path = redirect_at_path(
            olddirfd,
            old_original,
            path_buffer,
            sizeof(path_buffer)
        );

        const char* new_path = redirect_at_path(
            newdirfd,
            new_original,
            second_path_buffer,
            sizeof(second_path_buffer)
        );

        if (old_path == NULL || new_path == NULL) {
            return -1;
        }

        long result = real_syscall_call(
            number,
            argument1,
            (long)old_path,
            argument3,
            (long)new_path,
            argument5,
            argument6
        );

        int operation_errno = result == -1 ? errno : 0;

        debug_hardlink_operation(
            "syscall(SYS_linkat)",
            olddirfd,
            old_original,
            old_path,
            newdirfd,
            new_original,
            new_path,
            flags,
            (int)result,
            operation_errno
        );

        if (result == -1) {
            errno = operation_errno;
        }

        if (result == 0) {
            return 0;
        }

        int link_errno = errno;

        if ((flags & AT_EMPTY_PATH) == 0 &&
            old_original != NULL &&
            old_original[0] != '\0' &&
            should_emulate_hardlink(
                link_errno,
                olddirfd,
                old_path,
                newdirfd,
                new_path
            ) &&
            emulate_hardlink_at(
                olddirfd,
                old_path,
                newdirfd,
                new_path,
                (flags & AT_SYMLINK_FOLLOW) != 0
            ) == 0) {
            errno = caller_errno;
            return 0;
        }

        if (errno == EOPNOTSUPP) {
            errno = link_errno;
        }

        return -1;
    }
#endif

#ifdef SYS_symlink
    if (number == SYS_symlink) {
        const char* target_original = (const char*)argument1;
        const char* link_original = (const char*)argument2;

        const char* link_path = redirect_creation_path(
            link_original,
            path_buffer,
            sizeof(path_buffer)
        );
        if (link_path == NULL) return -1;

        const char* target_path = redirect_symlink_target_for_link(
            target_original,
            AT_FDCWD,
            link_path,
            second_path_buffer,
            sizeof(second_path_buffer)
        );

        if (target_path == NULL) return -1;
        debug_path_operation("syscall(SYS_symlink target)", target_original, target_path);
        debug_path_operation("syscall(SYS_symlink link)", link_original, link_path);
        return real_syscall_call(
            number,
            (long)target_path,
            (long)link_path,
            argument3,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_symlinkat
    if (number == SYS_symlinkat) {
        const char* target_original = (const char*)argument1;
        int newdirfd = (int)argument2;
        const char* link_original = (const char*)argument3;

        const char* link_path;

        if (link_original != NULL && link_original[0] == '/') {
            link_path = redirect_creation_path(
                link_original,
                path_buffer,
                sizeof(path_buffer)
            );
        } else {
            link_path = redirect_at_path(
                newdirfd,
                link_original,
                path_buffer,
                sizeof(path_buffer)
            );
        }

        if (link_path == NULL) return -1;

        const char* target_path = redirect_symlink_target_for_link(
            target_original,
            newdirfd,
            link_path,
            second_path_buffer,
            sizeof(second_path_buffer)
        );

        if (target_path == NULL) return -1;
        debug_path_operation("syscall(SYS_symlinkat target)", target_original, target_path);
        debug_path_operation("syscall(SYS_symlinkat link)", link_original, link_path);
        return real_syscall_call(
            number,
            (long)target_path,
            argument2,
            (long)link_path,
            argument4,
            argument5,
            argument6
        );
    }
#endif

#ifdef SYS_rename
    if (number == SYS_rename) {
        const char* old_original = (const char*)argument1;
        const char* new_original = (const char*)argument2;
        const char* old_path = redirect_path(old_original, path_buffer, sizeof(path_buffer));
        const char* new_path = redirect_path(new_original, second_path_buffer, sizeof(second_path_buffer));
        if (old_path == NULL || new_path == NULL) return -1;
        debug_path_operation("syscall(SYS_rename old)", old_original, old_path);
        debug_path_operation("syscall(SYS_rename new)", new_original, new_path);
        return real_syscall_call(number, (long)old_path, (long)new_path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_renameat
    if (number == SYS_renameat) {
        int olddirfd = (int)argument1;
        const char* old_original = (const char*)argument2;
        int newdirfd = (int)argument3;
        const char* new_original = (const char*)argument4;
        const char* old_path = redirect_at_path(olddirfd, old_original, path_buffer, sizeof(path_buffer));
        const char* new_path = redirect_at_path(newdirfd, new_original, second_path_buffer, sizeof(second_path_buffer));
        if (old_path == NULL || new_path == NULL) return -1;
        debug_path_operation("syscall(SYS_renameat old)", old_original, old_path);
        debug_path_operation("syscall(SYS_renameat new)", new_original, new_path);
        return real_syscall_call(number, argument1, (long)old_path, argument3, (long)new_path, argument5, argument6);
    }
#endif

#ifdef SYS_renameat2
    if (number == SYS_renameat2) {
        int olddirfd = (int)argument1;
        const char* old_original = (const char*)argument2;
        int newdirfd = (int)argument3;
        const char* new_original = (const char*)argument4;
        const char* old_path = redirect_at_path(olddirfd, old_original, path_buffer, sizeof(path_buffer));
        const char* new_path = redirect_at_path(newdirfd, new_original, second_path_buffer, sizeof(second_path_buffer));
        if (old_path == NULL || new_path == NULL) return -1;
        debug_path_operation("syscall(SYS_renameat2 old)", old_original, old_path);
        debug_path_operation("syscall(SYS_renameat2 new)", new_original, new_path);
        return call_renameat2_compat(
            olddirfd,
            old_path,
            newdirfd,
            new_path,
            (unsigned int)argument5
        );
    }
#endif

#ifdef SYS_chmod
    if (number == SYS_chmod) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_chmod)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_fchmodat
    if (number == SYS_fchmodat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        mode_t mode = (mode_t)argument3;
        int flags = (int)argument4;
        int empty_path = (flags & AT_EMPTY_PATH) != 0 && (original == NULL || original[0] == '\0');
        const char* path = "";
        if (!empty_path) {
            path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
            if (path == NULL) return -1;
        }
        debug_path_operation("syscall(SYS_fchmodat)", original, path);
        long rc = real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
        if (rc != 0 && empty_path &&
            (errno == EINVAL || errno == ENOSYS || errno == EOPNOTSUPP || errno == EBADF)) {
            return emulate_fchmodat_empty_path(dirfd, mode);
        }
        return rc;
    }
#endif

#ifndef SYS_fchmodat2
#if defined(__aarch64__) || defined(__x86_64__)
#define SYS_fchmodat2 452
#endif
#endif

#ifdef SYS_fchmodat2
    if (number == SYS_fchmodat2) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        mode_t mode = (mode_t)argument3;
        int flags = (int)argument4;
        int empty_path = (flags & AT_EMPTY_PATH) != 0 && (original == NULL || original[0] == '\0');
        const char* path = "";
        if (!empty_path) {
            path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
            if (path == NULL) return -1;
        }
        debug_path_operation("syscall(SYS_fchmodat2)", original, path);
        long rc = real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
        if (rc != 0 && empty_path &&
            (errno == EINVAL || errno == ENOSYS || errno == EOPNOTSUPP || errno == EBADF)) {
            return emulate_fchmodat_empty_path(dirfd, mode);
        }
        if (rc != 0 && errno == ENOSYS && flags == 0) {
            int (*real_fchmodat_fn)(int, const char*, mode_t, int) =
                REAL(fchmodat, int (*)(int, const char*, mode_t, int));
            return real_fchmodat_fn(dirfd, path, mode, 0);
        }
        return rc;
    }
#endif

#ifdef SYS_chown
    if (number == SYS_chown) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_chown)", original, path);
        uid_t app_uid = cached_app_uid();
        gid_t app_gid = cached_app_gid();
        uid_t owner = (uid_t)argument2;
        gid_t group = (gid_t)argument3;
        return real_syscall_call(number, (long)path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_lchown
    if (number == SYS_lchown) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_lchown)", original, path);
        uid_t app_uid = cached_app_uid();
        gid_t app_gid = cached_app_gid();
        uid_t owner = (uid_t)argument2;
        gid_t group = (gid_t)argument3;
        return real_syscall_call(number, (long)path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_fchownat
    if (number == SYS_fchownat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_fchownat)", original, path);
        uid_t app_uid = cached_app_uid();
        gid_t app_gid = cached_app_gid();
        uid_t owner = (uid_t)argument3;
        gid_t group = (gid_t)argument4;
        return real_syscall_call(number, argument1, (long)path, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, argument5, argument6);
    }
#endif

#ifdef SYS_fchown
    if (number == SYS_fchown) {
        uid_t app_uid = cached_app_uid();
        gid_t app_gid = cached_app_gid();
        uid_t owner = (uid_t)argument2;
        gid_t group = (gid_t)argument3;
        return real_syscall_call(number, argument1, owner != (uid_t)-1 ? app_uid : owner, group != (gid_t)-1 ? app_gid : group, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_chroot
    if (number == SYS_chroot) {
        return chroot((const char*)argument1);
    }
#endif

#ifdef SYS_execve
    if (number == SYS_execve) {
        const char* pathname = (const char*)argument1;
        char* const* argv = (char* const*)argument2;
        char* const* envp = (char* const*)argument3;
        debug_path_operation("syscall(SYS_execve)", pathname, pathname);
        return execve(pathname, argv, envp);
    }
#endif

#ifdef SYS_execveat
    if (number == SYS_execveat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        char* const* argv = (char* const*)argument3;
        char* const* envp = (char* const*)argument4;
        int flags = (int)argument5;

        if ((flags & AT_EMPTY_PATH) != 0 && (original == NULL || original[0] == '\0')) {
            return fexecve(dirfd, argv, envp);
        }

        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_execveat)", original, path);
        if (path[0] == '/') {
            return execve(path, argv, envp);
        }
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_truncate
    if (number == SYS_truncate) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_truncate)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_truncate64
    if (number == SYS_truncate64) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_truncate64)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_utimensat
    if (number == SYS_utimensat) {
        int dirfd = (int)argument1;
        const char* original = (const char*)argument2;
        if (original == NULL) {
            return real_syscall_call(number, argument1, argument2, argument3, argument4, argument5, argument6);
        }
        const char* path = redirect_at_path(dirfd, original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_utimensat)", original, path);
        return real_syscall_call(number, argument1, (long)path, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_statfs
    if (number == SYS_statfs) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_statfs)", original, path);
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_inotify_add_watch
    if (number == SYS_inotify_add_watch) {
        int caller_errno = errno;
        const char* original = (const char*)argument2;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        debug_path_operation("syscall(SYS_inotify_add_watch)", original, path);

        long result = real_syscall_call(
            number,
            argument1,
            (long)path,
            argument3,
            argument4,
            argument5,
            argument6
        );

        if (result == -1 && errno == EACCES && original != NULL && strcmp(original, "/") == 0) {
            int saved_errno = errno;
            result = real_syscall_call(
                number,
                argument1,
                (long)app_files_dir(),
                argument3,
                argument4,
                argument5,
                argument6
            );
            if (result != -1) {
                errno = caller_errno;
                return result;
            }
            errno = saved_errno;
        }
        return result;
    }
#endif

#ifdef SYS_connect
    if (number == SYS_connect) {
        struct sockaddr_un redirected_address;
        socklen_t redirected_length = (socklen_t)argument3;
        const struct sockaddr* redirected = redirect_unix_socket_address(
            (const struct sockaddr*)argument2,
            (socklen_t)argument3,
            &redirected_address,
            &redirected_length,
            path_buffer,
            sizeof(path_buffer)
        );
        if (redirected == NULL) return -1;
        return real_syscall_call(number, argument1, (long)redirected, redirected_length, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_bind
    if (number == SYS_bind) {
        struct sockaddr_un redirected_address;
        socklen_t redirected_length = (socklen_t)argument3;
        const struct sockaddr* redirected = redirect_unix_socket_address(
            (const struct sockaddr*)argument2,
            (socklen_t)argument3,
            &redirected_address,
            &redirected_length,
            path_buffer,
            sizeof(path_buffer)
        );
        if (redirected == NULL) return -1;
        return real_syscall_call(number, argument1, (long)redirected, redirected_length, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_sendto
    if (number == SYS_sendto) {
        struct sockaddr_un redirected_address;
        socklen_t redirected_length = (socklen_t)argument6;
        const struct sockaddr* redirected = redirect_unix_socket_address(
            (const struct sockaddr*)argument5,
            (socklen_t)argument6,
            &redirected_address,
            &redirected_length,
            path_buffer,
            sizeof(path_buffer)
        );
        if (redirected == NULL) return -1;
        return real_syscall_call(number, argument1, argument2, argument3, argument4, (long)redirected, redirected_length);
    }
#endif

#ifdef SYS_sendmsg
    if (number == SYS_sendmsg) {
        const struct msghdr* message = (const struct msghdr*)argument2;
        if (message == NULL || message->msg_name == NULL) {
            return real_syscall_call(number, argument1, argument2, argument3, argument4, argument5, argument6);
        }
        struct sockaddr_un redirected_address;
        socklen_t redirected_length = (socklen_t)message->msg_namelen;
        const struct sockaddr* redirected = redirect_unix_socket_address(
            (const struct sockaddr*)message->msg_name,
            (socklen_t)message->msg_namelen,
            &redirected_address,
            &redirected_length,
            path_buffer,
            sizeof(path_buffer)
        );
        if (redirected == NULL) return -1;
        if (redirected == (const struct sockaddr*)message->msg_name) {
            return real_syscall_call(number, argument1, argument2, argument3, argument4, argument5, argument6);
        }
        struct msghdr redirected_message = *message;
        redirected_message.msg_name = (void*)redirected;
        redirected_message.msg_namelen = redirected_length;
        return real_syscall_call(number, argument1, (long)&redirected_message, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_getxattr
    if (number == SYS_getxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_lgetxattr
    if (number == SYS_lgetxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_setxattr
    if (number == SYS_setxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_lsetxattr
    if (number == SYS_lsetxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_listxattr
    if (number == SYS_listxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_llistxattr
    if (number == SYS_llistxattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_removexattr
    if (number == SYS_removexattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

#ifdef SYS_lremovexattr
    if (number == SYS_lremovexattr) {
        const char* original = (const char*)argument1;
        const char* path = redirect_path(original, path_buffer, sizeof(path_buffer));
        if (path == NULL) return -1;
        return real_syscall_call(number, (long)path, argument2, argument3, argument4, argument5, argument6);
    }
#endif

    return real_syscall_call(
        number,
        argument1,
        argument2,
        argument3,
        argument4,
        argument5,
        argument6
    );
}

/*
 * On AArch64 the syscall number and six possible arguments arrive in x0-x6,
 * exactly matching path_redirect_syscall_dispatch(). A naked tail branch keeps
 * those registers intact and avoids reading varargs that the caller did not
 * provide. The old implementation unconditionally consumed six va_args, which
 * is undefined behaviour for common calls such as syscall(SYS_gettid).
 */
#if defined(__aarch64__)
/*
 * Define the public variadic symbol in assembly. Clang still emits a variadic
 * register-save sequence for a C "naked" function, which would write below the
 * caller's stack pointer before our branch and corrupt memory.
 */
__asm__(
    ".text\n"
    ".global syscall\n"
    ".type syscall, %function\n"
    "syscall:\n"
    "b path_redirect_syscall_dispatch\n"
    ".size syscall, .-syscall\n"
);
#elif defined(__x86_64__)
__asm__(
    ".text\n"
    ".global syscall\n"
    ".type syscall, @function\n"
    "syscall:\n"
    "jmp path_redirect_syscall_dispatch\n"
    ".size syscall, .-syscall\n"
);
#else
long syscall(long number, ...) {
    va_list arguments;
    va_start(arguments, number);

    long argument1 = va_arg(arguments, long);
    long argument2 = va_arg(arguments, long);
    long argument3 = va_arg(arguments, long);
    long argument4 = va_arg(arguments, long);
    long argument5 = va_arg(arguments, long);
    long argument6 = va_arg(arguments, long);

    va_end(arguments);

    return path_redirect_syscall_dispatch(
        number,
        argument1,
        argument2,
        argument3,
        argument4,
        argument5,
        argument6
    );
}
#endif

/* ------------------------------------------------------------------------- */
/* Timestamps, sizes and filesystem metadata                                  */
/* ------------------------------------------------------------------------- */

int utime(const char* pathname, const struct utimbuf* times) {
    int (*fn)(const char*, const struct utimbuf*) =
        REAL(utime, int (*)(const char*, const struct utimbuf*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, times);
}

int utimes(const char* pathname, const struct timeval times[2]) {
    int (*fn)(const char*, const struct timeval[2]) =
        REAL(utimes, int (*)(const char*, const struct timeval[2]));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, times);
}

int lutimes(const char* pathname, const struct timeval times[2]) {
    int (*fn)(const char*, const struct timeval[2]) =
        REAL(lutimes, int (*)(const char*, const struct timeval[2]));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, times);
}

int futimesat(int dirfd, const char* pathname, const struct timeval times[2]) {
    int (*fn)(int, const char*, const struct timeval[2]) =
        REAL(futimesat, int (*)(int, const char*, const struct timeval[2]));
    if (pathname == NULL) return fn(dirfd, NULL, times);
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, times);
}

int utimensat(int dirfd, const char* pathname, const struct timespec times[2], int flags) {
    int (*fn)(int, const char*, const struct timespec[2], int) =
        REAL(utimensat, int (*)(int, const char*, const struct timespec[2], int));
    if (pathname == NULL) return fn(dirfd, NULL, times, flags);
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_at_path(dirfd, pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(dirfd, path, times, flags);
}

int truncate(const char* pathname, off_t length) {
    int (*fn)(const char*, off_t) = REAL(truncate, int (*)(const char*, off_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, length);
}

int truncate64(const char* pathname, off64_t length) {
    int (*fn)(const char*, off64_t) =
        OPT_REAL(truncate64, int (*)(const char*, off64_t));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, length);
}

int statfs(const char* pathname, struct statfs* buffer) {
    int (*fn)(const char*, struct statfs*) =
        REAL(statfs, int (*)(const char*, struct statfs*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, buffer);
}

int statfs64(const char* pathname, struct statfs64* buffer) {
    int (*fn)(const char*, struct statfs64*) =
        OPT_REAL(statfs64, int (*)(const char*, struct statfs64*));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, buffer);
}

int statvfs(const char* pathname, struct statvfs* buffer) {
    int (*fn)(const char*, struct statvfs*) =
        REAL(statvfs, int (*)(const char*, struct statvfs*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, buffer);
}

int statvfs64(const char* pathname, struct statvfs64* buffer) {
    int (*fn)(const char*, struct statvfs64*) =
        OPT_REAL(statvfs64, int (*)(const char*, struct statvfs64*));
    if (fn == NULL) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, buffer);
}

/* ------------------------------------------------------------------------- */
/* Extended-attribute path wrappers                                           */
/* ------------------------------------------------------------------------- */

ssize_t getxattr(const char* pathname, const char* name, void* value, size_t size) {
    ssize_t (*fn)(const char*, const char*, void*, size_t) =
        REAL(getxattr, ssize_t (*)(const char*, const char*, void*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name, value, size);
}

ssize_t lgetxattr(const char* pathname, const char* name, void* value, size_t size) {
    ssize_t (*fn)(const char*, const char*, void*, size_t) =
        REAL(lgetxattr, ssize_t (*)(const char*, const char*, void*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name, value, size);
}

int setxattr(
    const char* pathname,
    const char* name,
    const void* value,
    size_t size,
    int flags
) {
    int (*fn)(const char*, const char*, const void*, size_t, int) =
        REAL(setxattr, int (*)(const char*, const char*, const void*, size_t, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name, value, size, flags);
}

int lsetxattr(
    const char* pathname,
    const char* name,
    const void* value,
    size_t size,
    int flags
) {
    int (*fn)(const char*, const char*, const void*, size_t, int) =
        REAL(lsetxattr, int (*)(const char*, const char*, const void*, size_t, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name, value, size, flags);
}

ssize_t listxattr(const char* pathname, char* list, size_t size) {
    ssize_t (*fn)(const char*, char*, size_t) =
        REAL(listxattr, ssize_t (*)(const char*, char*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, list, size);
}

ssize_t llistxattr(const char* pathname, char* list, size_t size) {
    ssize_t (*fn)(const char*, char*, size_t) =
        REAL(llistxattr, ssize_t (*)(const char*, char*, size_t));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, list, size);
}

int removexattr(const char* pathname, const char* name) {
    int (*fn)(const char*, const char*) =
        REAL(removexattr, int (*)(const char*, const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name);
}

int lremovexattr(const char* pathname, const char* name) {
    int (*fn)(const char*, const char*) =
        REAL(lremovexattr, int (*)(const char*, const char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name);
}

/* ------------------------------------------------------------------------- */
/* Canonical path wrappers                                                    */
/* ------------------------------------------------------------------------- */

char* realpath(const char* pathname, char* resolved_path) {
    char* (*fn)(const char*, char*) = REAL(realpath, char* (*)(const char*, char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path, resolved_path);
}

/*
 * With _FORTIFY_SOURCE enabled, calls such as
 *
 *     char resolved[PATH_MAX];
 *     realpath(path, resolved);
 *
 * are compiled as __realpath_chk(path, resolved, sizeof(resolved)).  Pacman
 * and libalpm are built with fortification, so intercepting realpath() alone
 * is not sufficient.  Route the fortified entry point through the same
 * virtual-root mapping while still using libc's real implementation.
 */
char* __realpath_chk(
    const char* pathname,
    char* resolved_path,
    size_t resolved_path_size
) {
    if (resolved_path != NULL && resolved_path_size < PATH_MAX) {
        errno = ENAMETOOLONG;
        return NULL;
    }

    char* (*fn)(const char*, char*) = REAL(realpath, char* (*)(const char*, char*));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;

    debug_path_operation("__realpath_chk", pathname, path);
    return fn(path, resolved_path);
}

char* canonicalize_file_name(const char* pathname) {
    char* (*fn)(const char*) =
        OPT_REAL(canonicalize_file_name, char* (*)(const char*));
    if (fn == NULL) {
        char *(*rp)(const char *, char *) = REAL(realpath, char *(*)(const char *, char *));
        if (!rp) {
            errno = ENOSYS;
            return NULL;
        }

        return rp(pathname, NULL);   // GNU extension: allocates the buffer
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return NULL;
    return fn(path);
}

/* ------------------------------------------------------------------------- */
/* inotify                                                                    */
/* ------------------------------------------------------------------------- */

int inotify_add_watch(int fd, const char* pathname, uint32_t mask) {
    int caller_errno = errno;
    int (*fn)(int, const char*, uint32_t) =
        REAL(inotify_add_watch, int (*)(int, const char*, uint32_t));

    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;

    int watch = fn(fd, path, mask);

    /* Android rejects a watch on the real filesystem root. */
    if (watch == -1 && errno == EACCES && pathname != NULL &&
        strcmp(pathname, "/") == 0) {
        int saved_errno = errno;
        watch = fn(fd, app_files_dir(), mask);
        if (watch != -1) {
            errno = caller_errno;
            return watch;
        }
        errno = saved_errno;
    }

    return watch;
}

int eaccess(const char* pathname, int mode) {
    int (*fn)(const char*, int) = OPT_REAL(eaccess, int (*)(const char*, int));
    if (!fn) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

int euidaccess(const char* pathname, int mode) {
    int (*fn)(const char*, int) = OPT_REAL(euidaccess, int (*)(const char*, int));
    if (!fn) {
        errno = ENOSYS;
        return -1;
    }
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, mode);
}

static void chroot_prepend_env_path(const char* var_name, const char* dir) {
    if (var_name == NULL || dir == NULL || dir[0] == '\0') return;

    const char* current = getenv(var_name);
    if (current == NULL || current[0] == '\0') {
        (void)setenv(var_name, dir, 1);
        return;
    }

    size_t dir_len = strlen(dir);
    if (strncmp(current, dir, dir_len) == 0 &&
        (current[dir_len] == '\0' || current[dir_len] == ':')) {
        return;
    }

    size_t total = dir_len + 1 + strlen(current) + 1;
    char* combined = (char*)malloc(total);
    if (combined == NULL) return;
    snprintf(combined, total, "%s:%s", dir, current);
    (void)setenv(var_name, combined, 1);
    free(combined);
}

static void chroot_prepend_subdir_if_dir(
    const char* var_name,
    const char* root,
    const char* suffix
) {
    char candidate[REDIR_BUF_SIZE];
    int n = snprintf(candidate, sizeof(candidate), "%s%s", root, suffix);
    if (n <= 0 || (size_t)n >= sizeof(candidate)) return;

    int (*real_stat_fn)(const char*, struct stat*) =
        REAL(stat, int (*)(const char*, struct stat*));
    struct stat st;
    if (real_stat_fn(candidate, &st) == 0 && S_ISDIR(st.st_mode)) {
        chroot_prepend_env_path(var_name, candidate);
    }
}

int chroot(const char* pathname) {
    if (pathname == NULL) {
        errno = EFAULT;
        return -1;
    }
    if (pathname[0] == '\0') {
        errno = ENOENT;
        return -1;
    }

    char combined_buf[REDIR_BUF_SIZE];
    const char* input_path = pathname;
    if (pathname[0] != '/') {
        char cwd_buf[REDIR_BUF_SIZE];
        if (get_cached_cwd(cwd_buf, sizeof(cwd_buf))) {
            int n = snprintf(combined_buf, sizeof(combined_buf), "%s/%s", cwd_buf, pathname);
            if (n < 0 || (size_t)n >= sizeof(combined_buf)) {
                errno = ENAMETOOLONG;
                return -1;
            }
            input_path = combined_buf;
        }
    }

    char path_buffer[REDIR_BUF_SIZE];
    const char* target = redirect_path(input_path, path_buffer, sizeof(path_buffer));
    if (target == NULL) return -1;

    int (*real_stat_fn)(const char*, struct stat*) =
        REAL(stat, int (*)(const char*, struct stat*));
    struct stat st;
    if (real_stat_fn(target, &st) != 0) {
        return -1;
    }
    if (!S_ISDIR(st.st_mode)) {
        errno = ENOTDIR;
        return -1;
    }

    char resolved_buf[PATH_MAX];
    char* (*real_realpath_fn)(const char*, char*) =
        REAL(realpath, char* (*)(const char*, char*));
    const char* resolved = real_realpath_fn(target, resolved_buf);
    if (resolved == NULL) {
        resolved = target;
    }

    char canon_buf[REDIR_BUF_SIZE];
    const char* canonical = canonicalize_android_user_path(
        resolved,
        canon_buf,
        sizeof(canon_buf)
    );
    if (canonical == NULL) return -1;

    char new_root[REDIR_BUF_SIZE];
    size_t new_len = strlen(canonical);
    while (new_len > 1 && canonical[new_len - 1] == '/') {
        new_len--;
    }
    if (new_len + 1 > sizeof(new_root)) {
        errno = ENAMETOOLONG;
        return -1;
    }
    memcpy(new_root, canonical, new_len);
    new_root[new_len] = '\0';

    char old_root[REDIR_BUF_SIZE];
    const char* current_root = app_files_dir();
    size_t old_len = current_root != NULL ? strlen(current_root) : 0;
    while (old_len > 1 && current_root[old_len - 1] == '/') {
        old_len--;
    }
    if (old_len >= sizeof(old_root)) old_len = sizeof(old_root) - 1;
    if (old_len > 0) memcpy(old_root, current_root, old_len);
    old_root[old_len] = '\0';

    debug_path_operation("chroot", pathname, new_root);

    if (strcmp(new_root, old_root) == 0) {
        return 0;
    }

    /*
     * We run inside an Android app sandbox without CAP_SYS_CHROOT. Update the
     * virtual root environment for this process (typically a forked pacman
     * child running post-transaction hooks or scriptlets under --root) so
     * subsequent chdir("/"), open(), and execv() calls resolve inside the
     * chroot target rather than the bootstrap root.
     */
    if (setenv("APP_FILES_DIR", new_root, 1) != 0) {
        return -1;
    }

    int saved_errno = errno;

    /* Prepend in reverse priority so <new_root>/usr/lib precedes <new_root>/lib. */
    chroot_prepend_subdir_if_dir("LD_LIBRARY_PATH", new_root, "/lib");
    chroot_prepend_subdir_if_dir("LD_LIBRARY_PATH", new_root, "/usr/lib");

    /* Prepend in reverse priority so <new_root>/usr/bin precedes <new_root>/bin. */
    chroot_prepend_subdir_if_dir("PATH", new_root, "/bin");
    chroot_prepend_subdir_if_dir("PATH", new_root, "/usr/bin");

    static const char* const shell_candidates[] = {
        "/usr/bin/bash",
        "/bin/bash",
        "/usr/bin/sh",
        "/bin/sh",
    };
    for (size_t i = 0; i < ARRAY_LEN(shell_candidates); ++i) {
        char shell_path[REDIR_BUF_SIZE];
        int n = snprintf(shell_path, sizeof(shell_path), "%s%s", new_root, shell_candidates[i]);
        if (n > 0 && (size_t)n < sizeof(shell_path) &&
            real_stat_fn(shell_path, &st) == 0 && S_ISREG(st.st_mode)) {
            (void)setenv("SHELL", shell_path, 1);
            break;
        }
    }

    char tmp_path[REDIR_BUF_SIZE];
    int tmp_len = snprintf(tmp_path, sizeof(tmp_path), "%s/tmp", new_root);
    if (tmp_len > 0 && (size_t)tmp_len < sizeof(tmp_path) &&
        real_stat_fn(tmp_path, &st) == 0 && S_ISDIR(st.st_mode)) {
        (void)setenv("TMPDIR", tmp_path, 1);
        (void)setenv("TEMP", tmp_path, 1);
        (void)setenv("TMP", tmp_path, 1);
    }

    invalidate_cwd_cache();
    errno = saved_errno;
    return 0;
}

long pathconf(const char* pathname, int name) {
    long (*fn)(const char*, int) = REAL(pathconf, long (*)(const char*, int));
    char path_buffer[REDIR_BUF_SIZE];
    const char* path = redirect_path(pathname, path_buffer, sizeof(path_buffer));
    if (path == NULL) return -1;
    return fn(path, name);
}

/* ------------------------------------------------------------------------- */
/* POSIX shared memory (/dev/shm) interposers                                 */
/* ------------------------------------------------------------------------- */

static int build_shm_backing_path(const char* name, char* out, size_t out_size) {
    if (name == NULL || name[0] == '\0') {
        errno = EINVAL;
        return -1;
    }
    while (*name == '/') name++;
    if (*name == '\0' || strchr(name, '/') != NULL ||
        strcmp(name, ".") == 0 || strcmp(name, "..") == 0) {
        errno = EINVAL;
        return -1;
    }

    char virt_path[REDIR_BUF_SIZE];
    int n = snprintf(virt_path, sizeof(virt_path), "/dev/shm/%s", name);
    if (n < 0 || (size_t)n >= sizeof(virt_path)) {
        errno = ENAMETOOLONG;
        return -1;
    }

    const char* redirected = redirect_path(virt_path, out, out_size);
    return redirected != NULL ? 0 : -1;
}

int shm_open(const char* name, int oflag, mode_t mode) {
    char backing[REDIR_BUF_SIZE];
    if (build_shm_backing_path(name, backing, sizeof(backing)) != 0) {
        return -1;
    }

    /* Ensure parent directory exists */
    char dir_buf[REDIR_BUF_SIZE];
    const char* shm_dir = redirect_path("/dev/shm", dir_buf, sizeof(dir_buf));
    if (shm_dir != NULL) {
        int (*real_mkdir_fn)(const char*, mode_t) =
            REAL(mkdir, int (*)(const char*, mode_t));
        int saved_errno = errno;
        (void)real_mkdir_fn(shm_dir, 01777);
        errno = saved_errno;
    }

    int (*real_open_fn)(const char*, int, mode_t) =
        REAL(open, int (*)(const char*, int, mode_t));
    return real_open_fn(backing, oflag | O_CLOEXEC | O_NOFOLLOW, mode);
}

int shm_unlink(const char* name) {
    char backing[REDIR_BUF_SIZE];
    if (build_shm_backing_path(name, backing, sizeof(backing)) != 0) {
        return -1;
    }

    int (*real_unlink_fn)(const char*) =
        REAL(unlink, int (*)(const char*));
    return real_unlink_fn(backing);
}
