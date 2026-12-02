#define _GNU_SOURCE

#include <dlfcn.h>
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <signal.h>
#include <stdint.h>
#include <string.h>
#include <sys/stat.h>
#include <sys/syscall.h>
#include <sys/sysmacros.h>
#include <time.h>
#include <ucontext.h>

/*
 * Android's app seccomp policy traps a number of newer Linux system calls.
 * Returning ENOSYS lets well-behaved callers select their documented legacy
 * fallback instead of terminating on SIGSYS. In particular, Go's Faccessat
 * implementation retries with faccessat(2) after faccessat2(2) returns
 * ENOSYS.
 */

#if defined(__aarch64__)
#define REG_ARG0 uc_mcontext.regs[0]
#define REG_ARG1 uc_mcontext.regs[1]
#define REG_ARG2 uc_mcontext.regs[2]
#define REG_ARG3 uc_mcontext.regs[3]
#define REG_ARG4 uc_mcontext.regs[4]
#define REG_RET uc_mcontext.regs[0]
#elif defined(__x86_64__)
#define REG_ARG0 uc_mcontext.gregs[REG_RDI]
#define REG_ARG1 uc_mcontext.gregs[REG_RSI]
#define REG_ARG2 uc_mcontext.gregs[REG_RDX]
#define REG_ARG3 uc_mcontext.gregs[REG_R10]
#define REG_ARG4 uc_mcontext.gregs[REG_R8]
#define REG_RET uc_mcontext.gregs[REG_RAX]
#else
#error "Unsupported architecture for SIGSYS syscall trapping"
#endif

static int (*real_sigaction_fn)(int, const struct sigaction *, struct sigaction *) = NULL;
static struct sigaction saved_caller_sigsys_action;
static int has_saved_caller_sigsys = 0;

static int resolve_real_sigaction(void) {
    if (__builtin_expect(real_sigaction_fn != NULL, 1)) {
        return 0;
    }
    real_sigaction_fn = (int (*)(int, const struct sigaction *, struct sigaction *))
        dlsym(RTLD_NEXT, "sigaction");
    return real_sigaction_fn != NULL ? 0 : -1;
}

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

static long emulate_statx(
    int dirfd,
    const char *pathname,
    int flags,
    unsigned int mask,
    struct statx *result
) {
    if (result == NULL) return -EFAULT;

    const char *effective_path =
        (pathname == NULL && (flags & AT_EMPTY_PATH) != 0) ? "" : pathname;

    struct stat stat_result;
    int fstatat_flags = flags & (AT_SYMLINK_NOFOLLOW | AT_NO_AUTOMOUNT | AT_EMPTY_PATH);
    if (fstatat(dirfd, effective_path, &stat_result, fstatat_flags) != 0) {
        return -errno;
    }

    memset(result, 0, sizeof(*result));
    result->stx_mask = STATX_BASIC_STATS;
    result->stx_blksize = stat_result.st_blksize;
    result->stx_nlink = stat_result.st_nlink;
    result->stx_uid = stat_result.st_uid;
    result->stx_gid = stat_result.st_gid;
    result->stx_mode = stat_result.st_mode;
    result->stx_ino = stat_result.st_ino;
    result->stx_size = stat_result.st_size;
    result->stx_blocks = stat_result.st_blocks;
    result->stx_atime.tv_sec = stat_result.st_atim.tv_sec;
    result->stx_atime.tv_nsec = stat_result.st_atim.tv_nsec;
    result->stx_ctime.tv_sec = stat_result.st_ctim.tv_sec;
    result->stx_ctime.tv_nsec = stat_result.st_ctim.tv_nsec;
    result->stx_mtime.tv_sec = stat_result.st_mtim.tv_sec;
    result->stx_mtime.tv_nsec = stat_result.st_mtim.tv_nsec;
    result->stx_rdev_major = major(stat_result.st_rdev);
    result->stx_rdev_minor = minor(stat_result.st_rdev);
    result->stx_dev_major = major(stat_result.st_dev);
    result->stx_dev_minor = minor(stat_result.st_dev);

    /*
     * systemd v260+ requires STATX_MNT_ID (or STATX_MNT_ID_UNIQUE) during
     * chase() and fails with -EUNATCH ("Protocol driver not attached") when
     * omitted. Synthesize a stable positive 32-bit mount ID per device.
     */
    if ((mask & (STATX_MNT_ID | STATX_MNT_ID_UNIQUE)) != 0) {
        uint32_t dev_hash = (result->stx_dev_major << 20) ^ result->stx_dev_minor;
        uint32_t mnt_id_32 = dev_hash & 0x7fffffffU;
        uint64_t mnt_id = mnt_id_32 != 0U ? (uint64_t)mnt_id_32 : 1ULL;
        memcpy((unsigned char *)result + STATX_MNT_ID_OFFSET, &mnt_id, sizeof(mnt_id));
        result->stx_mask |= STATX_MNT_ID;
    }

    return 0;
}

static void sigsys_handler(int signal_number, siginfo_t *info, void *uctx_raw) {
    if (info == NULL || info->si_code != SYS_SECCOMP || uctx_raw == NULL) {
        /* Forward non-seccomp SIGSYS to any registered application handler. */
        if (has_saved_caller_sigsys) {
            if ((saved_caller_sigsys_action.sa_flags & SA_SIGINFO) != 0 &&
                saved_caller_sigsys_action.sa_sigaction != NULL) {
                saved_caller_sigsys_action.sa_sigaction(signal_number, info, uctx_raw);
            } else if (saved_caller_sigsys_action.sa_handler != SIG_DFL &&
                       saved_caller_sigsys_action.sa_handler != SIG_IGN &&
                       saved_caller_sigsys_action.sa_handler != NULL) {
                saved_caller_sigsys_action.sa_handler(signal_number);
            }
        }
        return;
    }

    /*
     * SECCOMP_RET_TRAP has already advanced the saved PC past the syscall.
     * Only replace its result; advancing the PC again would skip an instruction.
     */
    ucontext_t *ctx = (ucontext_t *)uctx_raw;

#ifdef SYS_statx
    if (info->si_syscall == SYS_statx) {
        ctx->REG_RET = emulate_statx(
            (int)ctx->REG_ARG0,
            (const char *)ctx->REG_ARG1,
            (int)ctx->REG_ARG2,
            (unsigned int)ctx->REG_ARG3,
            (struct statx *)ctx->REG_ARG4
        );
        return;
    }
#endif

    ctx->REG_RET = -ENOSYS;
}

static void install_sigsys_handler(void) {
    if (resolve_real_sigaction() != 0) return;

    struct sigaction current;
    if (real_sigaction_fn(SIGSYS, NULL, &current) != 0) return;

    if ((current.sa_flags & SA_SIGINFO) != 0 &&
        current.sa_sigaction == sigsys_handler) {
        return;
    }

    if (current.sa_handler != SIG_DFL && current.sa_handler != SIG_IGN) {
        saved_caller_sigsys_action = current;
        has_saved_caller_sigsys = 1;
    }

    struct sigaction action;
    memset(&action, 0, sizeof(action));
    action.sa_sigaction = sigsys_handler;
    action.sa_flags = SA_SIGINFO | SA_NODEFER;
    sigemptyset(&action.sa_mask);
    (void)real_sigaction_fn(SIGSYS, &action, NULL);
}

/*
 * Interpose sigaction so libc callers (or runtimes that use libc sigaction)
 * cannot accidentally overwrite our seccomp SIGSYS trap handler.
 */
int sigaction(int signum, const struct sigaction *act, struct sigaction *oldact) {
    if (resolve_real_sigaction() != 0) {
        errno = ENOSYS;
        return -1;
    }

    if (signum == SIGSYS) {
        if (oldact != NULL) {
            if (has_saved_caller_sigsys) {
                *oldact = saved_caller_sigsys_action;
            } else {
                memset(oldact, 0, sizeof(*oldact));
                oldact->sa_handler = SIG_DFL;
            }
        }
        if (act != NULL) {
            saved_caller_sigsys_action = *act;
            has_saved_caller_sigsys = 1;
        }
        install_sigsys_handler();
        return 0;
    }

    return real_sigaction_fn(signum, act, oldact);
}

/*
 * Go's runtime installs its own SIGSYS handler via direct rt_sigaction syscall
 * during runtime init (immediately after preload constructors run). A brief
 * 50ms handoff window catches direct-syscall overrides without keeping a 5-second
 * polling thread alive in every spawned process.
 */
#define SIGSYS_HANDOFF_ATTEMPTS 50U
#define SIGSYS_HANDOFF_INTERVAL_NS 1000000L

static void *maintain_sigsys_handler(void *unused) {
    (void)unused;

    const struct timespec interval = {
        .tv_sec = 0,
        .tv_nsec = SIGSYS_HANDOFF_INTERVAL_NS,
    };

    for (unsigned int attempt = 0; attempt < SIGSYS_HANDOFF_ATTEMPTS; ++attempt) {
        install_sigsys_handler();
        (void)nanosleep(&interval, NULL);
    }

    return NULL;
}

__attribute__((constructor))
static void init_syscall_interposer(void) {
    install_sigsys_handler();

    pthread_t thread;
    if (pthread_create(&thread, NULL, maintain_sigsys_handler, NULL) == 0) {
        (void)pthread_detach(thread);
    }
}
