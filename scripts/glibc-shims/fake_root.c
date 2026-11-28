#define _GNU_SOURCE

#include "fake_root.h"

#include <dlfcn.h>
#include <elf.h>
#include <errno.h>
#include <fcntl.h>
#include <grp.h>
#include <limits.h>
#include <stdbool.h>
#include <stdlib.h>
#include <string.h>
#include <sys/auxv.h>
#include <sys/types.h>
#include <unistd.h>

static int process = -1;

static bool is_fake_root_name(const char *path) {
    if (path == NULL || path[0] == '\0') {
        return false;
    }

    const char *name = strrchr(path, '/');
    name = name != NULL ? name + 1 : path;

    return strcmp(name, "sudo") == 0 ||
           strcmp(name, "sudoedit") == 0 ||
           strcmp(name, "visudo") == 0 ||
           strcmp(name, "pacman") == 0 ||
           strcmp(name, "archlinux-java") == 0 ||
           strcmp(name, "pacman-key") == 0;
}

static bool is_loader_name(const char *path) {
    if (path == NULL || path[0] == '\0') {
        return false;
    }

    const char *name = strrchr(path, '/');
    name = name != NULL ? name + 1 : path;

    return strcmp(name, "libld_linux.so") == 0 ||
           strncmp(name, "ld-linux", 8) == 0 ||
           strcmp(name, "libstatic_loader.so") == 0;
}

static bool is_shell_name(const char *path) {
    if (path == NULL || path[0] == '\0') {
        return false;
    }

    const char *name = strrchr(path, '/');
    name = name != NULL ? name + 1 : path;

    return strcmp(name, "sh") == 0 ||
           strcmp(name, "bash") == 0 ||
           strcmp(name, "dash") == 0 ||
           strcmp(name, "zsh") == 0 ||
           strcmp(name, "ash") == 0;
}

static bool shell_script_target_is_fake_root(const char *const *args, size_t argc, size_t shell_idx) {
    size_t sidx = shell_idx + 1;
    while (sidx < argc && args[sidx][0] == '-') {
        if (strcmp(args[sidx], "--") == 0) {
            sidx++;
            break;
        }
        if (strcmp(args[sidx], "-c") == 0) {
            return false;
        }
        sidx++;
    }
    if (sidx < argc && is_fake_root_name(args[sidx])) {
        return true;
    }
    return false;
}

/*
 * Inspect /proc/self/cmdline to find the logical executable name without
 * matching arbitrary user arguments (such as `git commit -m "fix sudo"`).
 * Only argv[0], target script invoked via shell (e.g. `bash pacman-key`),
 * or the target executable immediately following dynamic loader flags
 * (--library-path, --preload, --argv0, --inhibit-cache, --inhibit-rpath,
 * --audit) is inspected.
 */
static bool cmdline_target_is_fake_root(void) {
    int fd = open("/proc/self/cmdline", O_RDONLY | O_CLOEXEC);

    if (fd < 0) {
        return false;
    }

    char buffer[8192];
    ssize_t length = read(fd, buffer, sizeof(buffer) - 1);
    close(fd);

    if (length <= 0) {
        return false;
    }

    buffer[length] = '\0';

    const char *args[64];
    size_t argc = 0;
    size_t offset = 0;

    while (offset < (size_t)length && argc < 64) {
        const char *argument = buffer + offset;
        size_t remaining = (size_t)length - offset;
        size_t argument_length = strnlen(argument, remaining);

        if (argument_length == remaining) {
            break;
        }

        args[argc++] = argument;
        offset += argument_length + 1;
    }

    if (argc == 0) {
        return false;
    }

    if (is_fake_root_name(args[0])) {
        return true;
    }

    if (is_shell_name(args[0]) && shell_script_target_is_fake_root(args, argc, 0)) {
        return true;
    }

    if (!is_loader_name(args[0])) {
        return false;
    }

    size_t idx = 1;
    while (idx < argc) {
        const char *arg = args[idx];
        if ((strcmp(arg, "--library-path") == 0 ||
             strcmp(arg, "--preload") == 0 ||
             strcmp(arg, "--argv0") == 0 ||
             strcmp(arg, "--inhibit-rpath") == 0 ||
             strcmp(arg, "--audit") == 0) &&
            idx + 1 < argc) {
            if (strcmp(arg, "--argv0") == 0 && is_fake_root_name(args[idx + 1])) {
                return true;
            }
            idx += 2;
        } else if (strcmp(arg, "--inhibit-cache") == 0 ||
                   strcmp(arg, "--list") == 0 ||
                   strcmp(arg, "--verify") == 0) {
            idx += 1;
        } else {
            break;
        }
    }

    if (idx < argc) {
        if (is_fake_root_name(args[idx])) {
            return true;
        }
        if (is_shell_name(args[idx]) && shell_script_target_is_fake_root(args, argc, idx)) {
            return true;
        }
    }

    return false;
}

static bool fake_root_env(void) {
    const char *value = getenv("FAKE_ROOT");

    return value != NULL &&
           strcmp(value, "1") == 0;
}

bool fake_root_is_fake(void) {
    int cached = __atomic_load_n(&process, __ATOMIC_ACQUIRE);
    if (cached != -1) {
        return cached == 1;
    }

    if (fake_root_env()) {
        __atomic_store_n(&process, 1, __ATOMIC_RELEASE);
        return true;
    }

    const char *cosmic_exe = getenv("COSMIC_EXECUTABLE");
    if (cosmic_exe != NULL && is_fake_root_name(cosmic_exe)) {
        setenv("FAKE_ROOT", "1", 1);
        __atomic_store_n(&process, 1, __ATOMIC_RELEASE);
        return true;
    }

    int saved_errno = errno;

    const char *execfn =
        (const char *)(uintptr_t)getauxval(AT_EXECFN);

    if (execfn != NULL && is_fake_root_name(execfn)) {
        /* Make every child inherit fake-root. */
        setenv("FAKE_ROOT", "1", 1);
        errno = saved_errno;
        __atomic_store_n(&process, 1, __ATOMIC_RELEASE);
        return true;
    }

    if (cmdline_target_is_fake_root()) {
        setenv("FAKE_ROOT", "1", 1);
        errno = saved_errno;
        __atomic_store_n(&process, 1, __ATOMIC_RELEASE);
        return true;
    }

    char path[PATH_MAX];
    ssize_t length =
        readlink("/proc/self/exe", path, sizeof(path) - 1);

    if (length >= 0) {
        path[length] = '\0';

        if (is_fake_root_name(path)) {
            setenv("FAKE_ROOT", "1", 1);
            errno = saved_errno;
            __atomic_store_n(&process, 1, __ATOMIC_RELEASE);
            return true;
        }
    }

    errno = saved_errno;
    __atomic_store_n(&process, 0, __ATOMIC_RELEASE);
    return false;
}

uid_t getuid(void) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static uid_t (*real_getuid)(void);

    if (__builtin_expect(real_getuid == NULL, 0)) {
        real_getuid = dlsym(RTLD_NEXT, "getuid");
    }

    if (real_getuid == NULL) {
        errno = ENOSYS;
        return (uid_t)-1;
    }

    return real_getuid();
}

uid_t geteuid(void) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static uid_t (*real_geteuid)(void);

    if (__builtin_expect(real_geteuid == NULL, 0)) {
        real_geteuid = dlsym(RTLD_NEXT, "geteuid");
    }

    if (real_geteuid == NULL) {
        errno = ENOSYS;
        return (uid_t)-1;
    }

    return real_geteuid();
}

gid_t getgid(void) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static gid_t (*real_getgid)(void);

    if (__builtin_expect(real_getgid == NULL, 0)) {
        real_getgid = dlsym(RTLD_NEXT, "getgid");
    }

    if (real_getgid == NULL) {
        errno = ENOSYS;
        return (gid_t)-1;
    }

    return real_getgid();
}

gid_t getegid(void) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static gid_t (*real_getegid)(void);

    if (__builtin_expect(real_getegid == NULL, 0)) {
        real_getegid = dlsym(RTLD_NEXT, "getegid");
    }

    if (real_getegid == NULL) {
        errno = ENOSYS;
        return (gid_t)-1;
    }

    return real_getegid();
}

int getresuid(uid_t *ruid, uid_t *euid, uid_t *suid) {
    if (fake_root_is_fake()) {
        if (ruid != NULL) {
            *ruid = 0;
        }

        if (euid != NULL) {
            *euid = 0;
        }

        if (suid != NULL) {
            *suid = 0;
        }

        return 0;
    }

    static int (*real_getresuid)(uid_t *, uid_t *, uid_t *);

    if (__builtin_expect(real_getresuid == NULL, 0)) {
        real_getresuid = dlsym(RTLD_NEXT, "getresuid");
    }

    if (real_getresuid == NULL) {
        errno = ENOSYS;
        return -1;
    }

    return real_getresuid(ruid, euid, suid);
}

int getresgid(gid_t *rgid, gid_t *egid, gid_t *sgid) {
    if (fake_root_is_fake()) {
        if (rgid != NULL) {
            *rgid = 0;
        }

        if (egid != NULL) {
            *egid = 0;
        }

        if (sgid != NULL) {
            *sgid = 0;
        }

        return 0;
    }

    static int (*real_getresgid)(gid_t *, gid_t *, gid_t *);

    if (__builtin_expect(real_getresgid == NULL, 0)) {
        real_getresgid = dlsym(RTLD_NEXT, "getresgid");
    }

    if (real_getresgid == NULL) {
        errno = ENOSYS;
        return -1;
    }

    return real_getresgid(rgid, egid, sgid);
}

/*
 * Privilege modification stubs:
 * In Android's unprivileged app sandbox, changing UID/GID to 0 (or dropping
 * privileges during pacman/sudo/makepkg execution) fails with EPERM in the
 * kernel. Succeed silently in fake-root processes or when setting to 0 so
 * package managers and privilege wrappers proceed without aborting.
 */
int setuid(uid_t uid) {
    if (fake_root_is_fake() || uid == 0) {
        return 0;
    }

    static int (*real_setuid)(uid_t);
    if (__builtin_expect(real_setuid == NULL, 0)) {
        real_setuid = dlsym(RTLD_NEXT, "setuid");
    }
    if (real_setuid == NULL) return 0;

    int rc = real_setuid(uid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int seteuid(uid_t euid) {
    if (fake_root_is_fake() || euid == 0) {
        return 0;
    }

    static int (*real_seteuid)(uid_t);
    if (__builtin_expect(real_seteuid == NULL, 0)) {
        real_seteuid = dlsym(RTLD_NEXT, "seteuid");
    }
    if (real_seteuid == NULL) return 0;

    int rc = real_seteuid(euid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setreuid(uid_t ruid, uid_t euid) {
    if (fake_root_is_fake() || ruid == 0 || euid == 0) {
        return 0;
    }

    static int (*real_setreuid)(uid_t, uid_t);
    if (__builtin_expect(real_setreuid == NULL, 0)) {
        real_setreuid = dlsym(RTLD_NEXT, "setreuid");
    }
    if (real_setreuid == NULL) return 0;

    int rc = real_setreuid(ruid, euid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setresuid(uid_t ruid, uid_t euid, uid_t suid) {
    if (fake_root_is_fake() || ruid == 0 || euid == 0 || suid == 0) {
        return 0;
    }

    static int (*real_setresuid)(uid_t, uid_t, uid_t);
    if (__builtin_expect(real_setresuid == NULL, 0)) {
        real_setresuid = dlsym(RTLD_NEXT, "setresuid");
    }
    if (real_setresuid == NULL) return 0;

    int rc = real_setresuid(ruid, euid, suid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setgid(gid_t gid) {
    if (fake_root_is_fake() || gid == 0) {
        return 0;
    }

    static int (*real_setgid)(gid_t);
    if (__builtin_expect(real_setgid == NULL, 0)) {
        real_setgid = dlsym(RTLD_NEXT, "setgid");
    }
    if (real_setgid == NULL) return 0;

    int rc = real_setgid(gid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setegid(gid_t egid) {
    if (fake_root_is_fake() || egid == 0) {
        return 0;
    }

    static int (*real_setegid)(gid_t);
    if (__builtin_expect(real_setegid == NULL, 0)) {
        real_setegid = dlsym(RTLD_NEXT, "setegid");
    }
    if (real_setegid == NULL) return 0;

    int rc = real_setegid(egid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setregid(gid_t rgid, gid_t egid) {
    if (fake_root_is_fake() || rgid == 0 || egid == 0) {
        return 0;
    }

    static int (*real_setregid)(gid_t, gid_t);
    if (__builtin_expect(real_setregid == NULL, 0)) {
        real_setregid = dlsym(RTLD_NEXT, "setregid");
    }
    if (real_setregid == NULL) return 0;

    int rc = real_setregid(rgid, egid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setresgid(gid_t rgid, gid_t egid, gid_t sgid) {
    if (fake_root_is_fake() || rgid == 0 || egid == 0 || sgid == 0) {
        return 0;
    }

    static int (*real_setresgid)(gid_t, gid_t, gid_t);
    if (__builtin_expect(real_setresgid == NULL, 0)) {
        real_setresgid = dlsym(RTLD_NEXT, "setresgid");
    }
    if (real_setresgid == NULL) return 0;

    int rc = real_setresgid(rgid, egid, sgid);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int setgroups(size_t size, const gid_t *list) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static int (*real_setgroups)(size_t, const gid_t *);
    if (__builtin_expect(real_setgroups == NULL, 0)) {
        real_setgroups = dlsym(RTLD_NEXT, "setgroups");
    }
    if (real_setgroups == NULL) return 0;

    int rc = real_setgroups(size, list);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}

int initgroups(const char *user, gid_t group) {
    if (fake_root_is_fake()) {
        return 0;
    }

    static int (*real_initgroups)(const char *, gid_t);
    if (__builtin_expect(real_initgroups == NULL, 0)) {
        real_initgroups = dlsym(RTLD_NEXT, "initgroups");
    }
    if (real_initgroups == NULL) return 0;

    int rc = real_initgroups(user, group);
    if (rc != 0 && errno == EPERM) return 0;
    return rc;
}
