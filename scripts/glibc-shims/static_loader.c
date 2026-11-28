/*
 * static_loader.c - libc-free ELF program loader for static Linux binaries
 *                   on Android arm64.
 *
 * Page size is detected at runtime from AT_PAGESZ in the auxiliary vector
 * rather than hardcoded to 4096, so this works on 16 KB-page devices
 * (Android 15+ optional, Android 16+ on new arm64 hardware) as well as on
 * classic 4 KB-page kernels.
 */

#include <stdint.h>

#ifndef NULL
#define NULL 0
#endif

#define SYS_GETCWD       17
#define SYS_MKDIRAT      34
#define SYS_UNLINKAT     35
#define SYS_SYMLINKAT    36
#define SYS_RENAMEAT     38
#define SYS_FACCESSAT    48
#define SYS_CHDIR        49
#define SYS_FCHMODAT     53
#define SYS_FCHOWNAT     54
#define SYS_OPENAT       56
#define SYS_CLOSE        57
#define SYS_READ         63
#define SYS_WRITE        64
#define SYS_PREAD64      67
#define SYS_READLINKAT   78
#define SYS_NEWFSTATAT   79
#define SYS_FSYNC        82
#define SYS_UTIMENSAT    88
#define SYS_EXIT_GROUP     94
#define SYS_RT_SIGACTION   134
#define SYS_RT_SIGPROCMASK 135
#define SYS_RT_SIGRETURN   139
#define SYS_PRCTL          167
#define SYS_GETUID         174
#define SYS_GETGID         176
#define SYS_MUNMAP         215
#define SYS_EXECVE         221
#define SYS_MMAP           222
#define SYS_MPROTECT       226
#define SYS_RENAMEAT2      276
#define SYS_SECCOMP        277
#define SYS_EXECVEAT       281
#define SYS_STATX          291
#define SYS_FACCESSAT2     439

/* Classic BPF / Seccomp defines */
#define BPF_LD   0x00
#define BPF_W    0x00
#define BPF_ABS  0x20
#define BPF_JMP  0x05
#define BPF_JEQ  0x10
#define BPF_JGT  0x20
#define BPF_JGE  0x30
#define BPF_K    0x00
#define BPF_RET  0x06

#define BPF_STMT(code, k) { (uint16_t)(code), 0, 0, (uint32_t)(k) }
#define BPF_JUMP(code, k, jt, jf) { (uint16_t)(code), (uint8_t)(jt), (uint8_t)(jf), (uint32_t)(k) }

#define SECCOMP_RET_TRAP  0x00030000U
#define SECCOMP_RET_ALLOW 0x7fff0000U
#define AUDIT_ARCH_AARCH64 0xC00000B7U

struct sock_filter {
    uint16_t code;
    uint8_t  jt;
    uint8_t  jf;
    uint32_t k;
};

struct sock_fprog {
    unsigned short len;
    struct sock_filter *filter;
};

#define SIGSYS 31
#define SA_SIGINFO 4
#define SA_NODEFER 0x40000000
#define SA_RESTORER 0x04000000

struct kernel_sigaction {
    void (*handler)(int, void*, void*);
    unsigned long flags;
    void (*restorer)(void);
    unsigned long mask;
};

struct sl_sigcontext {
    uint64_t fault_address;
    uint64_t regs[31];
    uint64_t sp;
    uint64_t pc;
    uint64_t pstate;
    uint8_t  reserved[4096] __attribute__((__aligned__(16)));
};

struct sl_ucontext {
    unsigned long uc_flags;
    struct sl_ucontext *uc_link;
    struct {
        void *ss_sp;
        int ss_flags;
        uint32_t ss_pad;
        uint64_t ss_size;
    } uc_stack;
    uint64_t uc_sigmask[16];
    uint8_t  __pad[8];
    struct sl_sigcontext uc_mcontext;
};

struct sl_siginfo {
    int signo;
    int errno_val;
    int code;
    int pad0;
    void *call_addr;
    int syscall_nr;
    uint32_t arch;
};

#define AT_FDCWD   (-100)
#define O_RDONLY   0
#define O_WRONLY   1
#define O_CREAT    0100
#define O_APPEND   02000
#define O_TRUNC    01000
#define O_CLOEXEC  02000000

#define PROT_READ   1
#define PROT_WRITE  2
#define PROT_EXEC   4
#define PROT_NONE   0
#define MAP_PRIVATE 2
#define MAP_FIXED   0x10
#define MAP_ANONYMOUS 0x20

#define PATH_MAX    4096

/*
 * Runtime page size, filled in from AT_PAGESZ during startup.
 * 4096 is only the fallback for the (unexpected) case where the kernel did
 * not hand us an AT_PAGESZ entry.
 *
 * NOTE: every page calculation below must go through these macros, never
 * through a literal 4096, or the loader will mis-align mmap/mprotect ranges
 * on a 16 KB kernel and fail with EINVAL.
 */
static unsigned long sl_page_size = 4096UL;

#define PG_START(x) ((x) & ~(sl_page_size - 1))
#define PG_ALIGN(x) (((x) + sl_page_size - 1) & ~(sl_page_size - 1))

typedef struct {
    uint8_t  e_ident[16];
    uint16_t e_type;
    uint16_t e_machine;
    uint32_t e_version;
    uint64_t e_entry;
    uint64_t e_phoff;
    uint64_t e_shoff;
    uint32_t e_flags;
    uint16_t e_ehsize;
    uint16_t e_phentsize;
    uint16_t e_phnum;
    uint16_t e_shentsize;
    uint16_t e_shnum;
    uint16_t e_shstrndx;
} Elf64_Ehdr_t;

typedef struct {
    uint32_t p_type;
    uint32_t p_flags;
    uint64_t p_offset;
    uint64_t p_vaddr;
    uint64_t p_paddr;
    uint64_t p_filesz;
    uint64_t p_memsz;
    uint64_t p_align;
} Elf64_Phdr_t;

typedef struct {
    uint64_t a_type;
    uint64_t a_val;
} Elf64_auxv_t;

typedef struct {
    int64_t  d_tag;
    uint64_t d_val;
} Elf64_Dyn_t;

typedef struct {
    uint64_t r_offset;
    uint64_t r_info;
    int64_t  r_addend;
} Elf64_Rela_t;

#define DT_NULL   0
#define DT_RELA   7
#define DT_RELASZ 8
#define DT_RELAENT 9
#define R_AARCH64_RELATIVE 1027

#define ELFMAG0 0x7f
#define ELFMAG1 'E'
#define ELFMAG2 'L'
#define ELFMAG3 'F'
#define ET_DYN    3
#define PT_LOAD   1
#define PT_DYNAMIC 2
#define PT_INTERP 3
#define PT_PHDR   6
#define PF_X      1
#define PF_W      2
#define PF_R      4

#define AT_NULL   0
#define AT_PHDR   3
#define AT_PHENT  4
#define AT_PHNUM  5
#define AT_PAGESZ 6
#define AT_BASE   7
#define AT_ENTRY  9
#define AT_EXECFN 31

/* ====================================================================== */
/* Syscall wrappers                                                        */
/* ====================================================================== */

static long svc_write(long fd, long data, long len) {
    register long x8 __asm__("x8") = SYS_WRITE;
    register long x0 __asm__("x0") = fd;
    register long x1 __asm__("x1") = data;
    register long x2 __asm__("x2") = len;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_read(long fd, long data, long len) {
    register long x8 __asm__("x8") = SYS_READ;
    register long x0 __asm__("x0") = fd;
    register long x1 __asm__("x1") = data;
    register long x2 __asm__("x2") = len;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_openat(long dirfd, long path, long flags, long mode) {
    register long x8 __asm__("x8") = SYS_OPENAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = flags;
    register long x3 __asm__("x3") = mode;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_close(long fd) {
    register long x8 __asm__("x8") = SYS_CLOSE;
    register long x0 __asm__("x0") = fd;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
    return x0;
}

static long svc_pread64(long fd, long data, long len, long off) {
    register long x8 __asm__("x8") = SYS_PREAD64;
    register long x0 __asm__("x0") = fd;
    register long x1 __asm__("x1") = data;
    register long x2 __asm__("x2") = len;
    register long x3 __asm__("x3") = off;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_pread64_all(long fd, long data, long len, long off) {
    long total = 0;
    while (total < len) {
        long r = svc_pread64(fd, data + total, len - total, off + total);
        if (r < 0) return r;
        if (r == 0) break;
        total += r;
    }
    return total;
}

static long svc_mmap(long a0, long a1, long a2, long a3, long a4, long a5) {
    register long x8 __asm__("x8") = SYS_MMAP;
    register long x0 __asm__("x0") = a0;
    register long x1 __asm__("x1") = a1;
    register long x2 __asm__("x2") = a2;
    register long x3 __asm__("x3") = a3;
    register long x4 __asm__("x4") = a4;
    register long x5 __asm__("x5") = a5;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4), "r"(x5) : "memory");
    return x0;
}

static long svc_munmap(long addr, long len) {
    register long x8 __asm__("x8") = SYS_MUNMAP;
    register long x0 __asm__("x0") = addr;
    register long x1 __asm__("x1") = len;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1) : "memory");
    return x0;
}

static long svc_mprotect(long addr, long len, long prot) {
    register long x8 __asm__("x8") = SYS_MPROTECT;
    register long x0 __asm__("x0") = addr;
    register long x1 __asm__("x1") = len;
    register long x2 __asm__("x2") = prot;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_fsync(long fd) {
    register long x8 __asm__("x8") = SYS_FSYNC;
    register long x0 __asm__("x0") = fd;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
    return x0;
}

static void svc_exit_group(long code) {
    register long x8 __asm__("x8") = SYS_EXIT_GROUP;
    register long x0 __asm__("x0") = code;
    __asm__ volatile("svc #0" : : "r"(x8), "r"(x0) : "memory");
}

static long svc_faccessat(long dirfd, long path, long mode) {
    register long x8 __asm__("x8") = SYS_FACCESSAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = mode;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_faccessat2(long dirfd, long path, long mode, long flags) {
    register long x8 __asm__("x8") = SYS_FACCESSAT2;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = mode;
    register long x3 __asm__("x3") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_newfstatat(long dirfd, long path, long statbuf, long flags) {
    register long x8 __asm__("x8") = SYS_NEWFSTATAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = statbuf;
    register long x3 __asm__("x3") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_readlinkat(long dirfd, long path, long buf, long bufsiz) {
    register long x8 __asm__("x8") = SYS_READLINKAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = buf;
    register long x3 __asm__("x3") = bufsiz;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_statx(long dirfd, long path, long flags, long mask, long statxbuf) {
    register long x8 __asm__("x8") = SYS_STATX;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = flags;
    register long x3 __asm__("x3") = mask;
    register long x4 __asm__("x4") = statxbuf;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory");
    return x0;
}

static long svc_mkdirat(long dirfd, long path, long mode) {
    register long x8 __asm__("x8") = SYS_MKDIRAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = mode;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_unlinkat(long dirfd, long path, long flags) {
    register long x8 __asm__("x8") = SYS_UNLINKAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_renameat(long olddir, long oldpath, long newdir, long newpath) {
    register long x8 __asm__("x8") = SYS_RENAMEAT;
    register long x0 __asm__("x0") = olddir;
    register long x1 __asm__("x1") = oldpath;
    register long x2 __asm__("x2") = newdir;
    register long x3 __asm__("x3") = newpath;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_renameat2(long olddir, long oldpath, long newdir, long newpath, long flags) {
    register long x8 __asm__("x8") = SYS_RENAMEAT2;
    register long x0 __asm__("x0") = olddir;
    register long x1 __asm__("x1") = oldpath;
    register long x2 __asm__("x2") = newdir;
    register long x3 __asm__("x3") = newpath;
    register long x4 __asm__("x4") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory");
    return x0;
}

static long svc_symlinkat(long target, long newdir, long linkpath) {
    register long x8 __asm__("x8") = SYS_SYMLINKAT;
    register long x0 __asm__("x0") = target;
    register long x1 __asm__("x1") = newdir;
    register long x2 __asm__("x2") = linkpath;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_chdir(long path) {
    register long x8 __asm__("x8") = SYS_CHDIR;
    register long x0 __asm__("x0") = path;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
    return x0;
}

static long svc_getcwd(long buf, long size) {
    register long x8 __asm__("x8") = SYS_GETCWD;
    register long x0 __asm__("x0") = buf;
    register long x1 __asm__("x1") = size;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1) : "memory");
    return x0;
}

static long svc_fchmodat(long dirfd, long path, long mode, long flags) {
    register long x8 __asm__("x8") = SYS_FCHMODAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = mode;
    register long x3 __asm__("x3") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_fchownat(long dirfd, long path, long owner, long group, long flags) {
    register long x8 __asm__("x8") = SYS_FCHOWNAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = owner;
    register long x3 __asm__("x3") = group;
    register long x4 __asm__("x4") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory");
    return x0;
}

static long svc_utimensat(long dirfd, long path, long times, long flags) {
    register long x8 __asm__("x8") = SYS_UTIMENSAT;
    register long x0 __asm__("x0") = dirfd;
    register long x1 __asm__("x1") = path;
    register long x2 __asm__("x2") = times;
    register long x3 __asm__("x3") = flags;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_rt_sigaction(long signum, long act, long oldact, long sigsetsize) {
    register long x8 __asm__("x8") = SYS_RT_SIGACTION;
    register long x0 __asm__("x0") = signum;
    register long x1 __asm__("x1") = act;
    register long x2 __asm__("x2") = oldact;
    register long x3 __asm__("x3") = sigsetsize;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_rt_sigprocmask(long how, long set, long oldset, long sigsetsize) {
    register long x8 __asm__("x8") = SYS_RT_SIGPROCMASK;
    register long x0 __asm__("x0") = how;
    register long x1 __asm__("x1") = set;
    register long x2 __asm__("x2") = oldset;
    register long x3 __asm__("x3") = sigsetsize;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3) : "memory");
    return x0;
}

static long svc_getuid(void) {
    register long x8 __asm__("x8") = SYS_GETUID;
    register long x0 __asm__("x0") = 0;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
    return x0;
}

static long svc_getgid(void) {
    register long x8 __asm__("x8") = SYS_GETGID;
    register long x0 __asm__("x0") = 0;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8) : "memory");
    return x0;
}

static long svc_prctl(long option, long arg2, long arg3, long arg4, long arg5) {
    register long x8 __asm__("x8") = SYS_PRCTL;
    register long x0 __asm__("x0") = option;
    register long x1 __asm__("x1") = arg2;
    register long x2 __asm__("x2") = arg3;
    register long x3 __asm__("x3") = arg4;
    register long x4 __asm__("x4") = arg5;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2), "r"(x3), "r"(x4) : "memory");
    return x0;
}

static long svc_seccomp(long operation, long flags, long args) {
    register long x8 __asm__("x8") = SYS_SECCOMP;
    register long x0 __asm__("x0") = operation;
    register long x1 __asm__("x1") = flags;
    register long x2 __asm__("x2") = args;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static long svc_execve(long path, long argv, long envp) {
    register long x8 __asm__("x8") = SYS_EXECVE;
    register long x0 __asm__("x0") = path;
    register long x1 __asm__("x1") = argv;
    register long x2 __asm__("x2") = envp;
    __asm__ volatile("svc #0" : "+r"(x0) : "r"(x8), "r"(x1), "r"(x2) : "memory");
    return x0;
}

static void __sigreturn_trampoline(void) {
    __asm__ volatile(
        "mov x8, #139\n" /* SYS_rt_sigreturn */
        "svc #0\n"
        : : : "memory");
}

/* ====================================================================== */
/* Output helpers                                                          */
/* ====================================================================== */

static long dbg_fd = -1;

static void put_s(const char* s) {
    if (!s) return;
    long i = 0;
    while (s[i]) i++;
    if (dbg_fd >= 0) svc_write(dbg_fd, (long)s, i);
}

static void err_s(const char* s) {
    if (!s) return;
    long i = 0;
    while (s[i]) i++;
    svc_write(2, (long)s, i);
}

static void put_hex(unsigned long v) {
    char tmp[20];
    int i = 18;
    tmp[i] = '0'; tmp[19] = '\0';
    if (v == 0) { put_s("0"); return; }
    while (v) {
        int d = (int)(v & 0xf);
        tmp[i--] = d < 10 ? (char)('0' + d) : (char)('a' + d - 10);
        v >>= 4;
    }
    put_s(&tmp[i + 1]);
}

static void put_dec(long v) {
    char tmp[24];
    int i = 23;
    if (v < 0) { put_s("-"); v = -v; }
    if (v == 0) { put_s("0"); return; }
    while (v > 0) {
        int d = (int)(v % 10);
        tmp[i--] = (char)('0' + d);
        v /= 10;
    }
    if (dbg_fd >= 0) svc_write(dbg_fd, (long)(tmp + i + 1), (long)(23 - i));
}

static void log_str(const char* tag, const char* v) {
    put_s("sl: "); put_s(tag); put_s(" = "); put_s(v); put_s("\n");
}

static void log_u64(const char* tag, unsigned long v) {
    put_s("sl: "); put_s(tag); put_s(" = 0x"); put_hex(v); put_s("\n");
}

static void log_int(const char* tag, long v) {
    put_s("sl: "); put_s(tag); put_s(" = "); put_dec(v); put_s("\n");
}

/* ====================================================================== */
/* Minimal string helpers                                                  */
/* ====================================================================== */

static long impl_strlen(const char* s) {
    long i = 0;
    while (s[i]) i++;
    return i;
}

static int impl_strcmp(const char* a, const char* b) {
    int i = 0;
    while (a[i] && a[i] == b[i]) i++;
    return (int)(unsigned char)a[i] - (int)(unsigned char)b[i];
}

static int impl_starts_with(const char* s, const char* prefix) {
    int i = 0;
    while (prefix[i]) {
        if (s[i] != prefix[i]) return 0;
        i++;
    }
    return 1;
}

/*
 * True when `path` starts with `prefix` at a component boundary:
 *   path == prefix  (exact match)
 *   path == prefix + "/"...
 */
static int impl_path_prefix(const char* path, const char* prefix) {
    long len = impl_strlen(prefix);
    if (!impl_starts_with(path, prefix)) return 0;
    return path[len] == '\0' || path[len] == '/';
}

/* Copy `src` into `dst`/`bufsz`, return number of bytes written (excl NUL),
   or -1 on overflow. */
static long impl_str_append(char* dst, long pos, long bufsz, const char* src) {
    while (*src) {
        if (pos >= bufsz - 1) return -1;
        dst[pos++] = *src++;
    }
    dst[pos] = '\0';
    return pos;
}

static void impl_memset(void* dst, int c, unsigned long n) {
    unsigned char* d = (unsigned char*)dst;
    unsigned char cc = (unsigned char)c;
    while (n--) *d++ = cc;
}

/* ====================================================================== */
/* Path redirection (libc-free mirror of libpath_redirect's core logic)   */
/* ====================================================================== */

/*
 * Populated from APP_FILES_DIR env during startup, e.g.:
 *   /data/data/org.cosmicide/files/arch
 * Used as the physical root for all virtual Linux path prefixes.
 */
static char sl_app_dir[PATH_MAX];
static char sl_target_exe[PATH_MAX];
static char sl_glibc_linker[PATH_MAX];
static char sl_static_loader[PATH_MAX];

/*
 * Build buffer = sl_app_dir + phys_suffix + (path + virt_prefix_len).
 * Returns buf on success, NULL on overflow.
 */
static const char* sl_redirect(
    const char* path,
    long virt_len,
    const char* phys_suffix,
    char* buf,
    long bufsz
) {
    long pos = 0;
    pos = impl_str_append(buf, pos, bufsz, sl_app_dir);
    if (pos < 0) return NULL;
    pos = impl_str_append(buf, pos, bufsz, phys_suffix);
    if (pos < 0) return NULL;
    pos = impl_str_append(buf, pos, bufsz, path + virt_len);
    if (pos < 0) return NULL;
    return buf;
}

/*
 * Redirect a virtual Linux path to its physical location under sl_app_dir.
 * Mirrors the prefix table in libpath_redirect's redirect_path(), minus the
 * config_redirects table (handled at runtime by the preloaded
 * libpath_redirect.so — we only need this for the initial open of the
 * target ELF while no libc is loaded yet).
 *
 * Returns: original `path` if no redirection applies,
 *          buf (filled) if redirected,
 *          NULL on overflow.
 */
static const char* sl_redirect_path(const char* path, char* buf, long bufsz) {
    if ((unsigned long)path < 4096UL || path[0] != '/') return path;

    /* If APP_FILES_DIR wasn't set, default to Cosmic's standard Arch path */
    if (sl_app_dir[0] == '\0') {
        const char* def = "/data/data/org.cosmicide/files/arch";
        long i = 0;
        while (def[i] && i < PATH_MAX - 1) {
            sl_app_dir[i] = def[i];
            i++;
        }
        sl_app_dir[i] = '\0';
    }

    /* Already under the physical app root — don't double-redirect. */
    if (impl_path_prefix(path, sl_app_dir)) return path;

    /* Also don't redirect genuine Android system paths. */
    if (impl_path_prefix(path, "/data") ||
        impl_path_prefix(path, "/system") ||
        impl_path_prefix(path, "/apex") ||
        impl_path_prefix(path, "/proc") ||
        impl_path_prefix(path, "/sys")) {
        return path;
    }

    /*
     * Prefix table: { virtual prefix, physical suffix under sl_app_dir }
     *
     * Order matters for overlapping prefixes: /var/run and /var/lock must
     * come before /var, and /lib64 before /lib, matching libpath_redirect.
     * Note: char arrays instead of pointers avoid emitting R_AARCH64_RELATIVE
     * relocations into .data.rel.ro, keeping static_loader completely reloc-free.
     */
    static const struct { char virt[16]; char phys[16]; } prefixes[] = {
        { "/var/run",  "/var/run"  },
        { "/var/lock", "/var/lock" },
        { "/var",      "/var"      },
        { "/usr",      "/usr"      },
        { "/etc",      "/etc"      },
        { "/run",      "/run"      },
        { "/home",     "/home"     },
        { "/sbin",     "/sbin"     },
        { "/lib64",    "/lib64"    },
        { "/lib",      "/lib"      },
        { "/dev/shm",  "/tmp"      },
        { "/tmp",      "/tmp"      },
        { "/boot",     "/boot"     },
        { "/opt",      "/opt"      },
        { "/srv",      "/srv"      },
        { "/root",     "/root"     },
        { "/mnt",      "/mnt"      },
    };

    for (long i = 0; i < (long)(sizeof(prefixes)/sizeof(prefixes[0])); i++) {
        if (!impl_path_prefix(path, prefixes[i].virt)) continue;
        const char* redirected = sl_redirect(
            path, impl_strlen(prefixes[i].virt), prefixes[i].phys, buf, bufsz);
        if (redirected) {
            put_s("sl: redirect "); put_s(path); put_s(" -> "); put_s(redirected); put_s("\n");
        }
        return redirected;
    }

    /*
     * /bin: prefer $APP_FILES_DIR/bin, fall back to $APP_FILES_DIR/usr/bin
     * (matches the merged-usr layout Arch Linux uses).
     * We probe existence via openat + close since we have no lstat here.
     */
    if (impl_path_prefix(path, "/bin")) {
        const char* primary = sl_redirect(path, 4, "/bin", buf, bufsz);
        if (primary) {
            long probe = svc_openat(AT_FDCWD, (long)primary, O_RDONLY, 0);
            if (probe >= 0) {
                svc_close(probe);
                put_s("sl: redirect "); put_s(path); put_s(" -> "); put_s(primary); put_s("\n");
                return primary;
            }
        }
        /* fallback to /usr/bin */
        const char* fallback = sl_redirect(path, 4, "/usr/bin", buf, bufsz);
        if (fallback) {
            put_s("sl: redirect(bin-fallback) "); put_s(path); put_s(" -> "); put_s(fallback); put_s("\n");
        }
        return fallback;
    }

    return path;
}

/* ====================================================================== */
/* Seccomp syscall interception for static binaries                       */
/* ====================================================================== */

static const uint32_t sl_trapped_syscalls[] = {
    SYS_MKDIRAT,        /* 34 */
    SYS_UNLINKAT,       /* 35 */
    SYS_SYMLINKAT,      /* 36 */
    SYS_RENAMEAT,       /* 38 */
    SYS_FACCESSAT,      /* 48 */
    SYS_CHDIR,          /* 49 */
    SYS_FCHMODAT,       /* 53 */
    SYS_FCHOWNAT,       /* 54 */
    SYS_OPENAT,         /* 56 */
    SYS_READLINKAT,     /* 78 */
    SYS_NEWFSTATAT,     /* 79 */
    SYS_UTIMENSAT,      /* 88 */
    SYS_RT_SIGACTION,   /* 134 */
    SYS_RT_SIGPROCMASK, /* 135 */
    SYS_EXECVE,         /* 221 */
    SYS_RENAMEAT2,      /* 276 */
    SYS_EXECVEAT,       /* 281 */
    SYS_STATX,          /* 291 */
    SYS_FACCESSAT2,     /* 439 */
};

/*
 * Inspect target binary for execve wrapping from a static parent process:
 *   0 = not an ELF (or unreadable)
 *   1 = dynamic glibc ELF (needs sl_glibc_linker)
 *   2 = Bionic ELF (/system/bin/linker... or /apex/... — execute directly)
 *   3 = static ELF (no PT_INTERP — needs sl_static_loader)
 */
static int sl_classify_elf(const char* path) {
    long fd = svc_openat(AT_FDCWD, (long)path, O_RDONLY | O_CLOEXEC, 0);
    if (fd < 0) return 0;

    Elf64_Ehdr_t ehdr;
    if (svc_pread64_all(fd, (long)&ehdr, sizeof(ehdr), 0) != (long)sizeof(ehdr)) {
        svc_close(fd);
        return 0;
    }
    if (ehdr.e_ident[0] != ELFMAG0 || ehdr.e_ident[1] != ELFMAG1 ||
        ehdr.e_ident[2] != ELFMAG2 || ehdr.e_ident[3] != ELFMAG3 ||
        ehdr.e_phentsize != sizeof(Elf64_Phdr_t) || ehdr.e_phnum == 0 || ehdr.e_phnum > 64) {
        svc_close(fd);
        return 0;
    }

    for (uint16_t i = 0; i < ehdr.e_phnum; i++) {
        Elf64_Phdr_t phdr;
        long off = (long)ehdr.e_phoff + (long)i * (long)sizeof(Elf64_Phdr_t);
        if (svc_pread64_all(fd, (long)&phdr, sizeof(phdr), off) != (long)sizeof(phdr)) {
            break;
        }
        if (phdr.p_type == PT_INTERP) {
            char interp[256];
            long rlen = phdr.p_filesz < sizeof(interp) - 1 ? (long)phdr.p_filesz : (long)sizeof(interp) - 1;
            impl_memset(interp, 0, sizeof(interp));
            if (rlen > 0 && svc_pread64_all(fd, (long)interp, rlen, (long)phdr.p_offset) == rlen) {
                interp[rlen] = '\0';
                if (impl_starts_with(interp, "/system/bin/linker") ||
                    impl_starts_with(interp, "/apex/")) {
                    svc_close(fd);
                    return 2;
                }
            }
            svc_close(fd);
            return 1;
        }
    }
    svc_close(fd);
    return 3;
}

static const char* sl_find_env(char** envp, const char* prefix) {
    if (!envp) return NULL;
    long plen = impl_strlen(prefix);
    for (long i = 0; envp[i] != NULL; i++) {
        if (impl_starts_with(envp[i], prefix)) {
            return envp[i] + plen;
        }
    }
    return NULL;
}

static long sl_execve_wrapped(const char* rpath, char** argv, char** envp) {
    int kind = sl_classify_elf(rpath);
    if ((kind == 1 && sl_glibc_linker[0] != '\0') ||
        (kind == 3 && sl_static_loader[0] != '\0')) {
        const char* loader = (kind == 1) ? sl_glibc_linker : sl_static_loader;
        const char* ld_lib = (kind == 1) ? sl_find_env(envp, "LD_LIBRARY_PATH=") : NULL;
        const char* ld_pre = (kind == 1) ? sl_find_env(envp, "LD_PRELOAD=") : NULL;

        long orig_argc = 0;
        if (argv) {
            while (argv[orig_argc] != NULL && orig_argc < 500) orig_argc++;
        }

        const char* new_argv[512];
        long idx = 0;
        new_argv[idx++] = loader;
        new_argv[idx++] = "--argv0";
        new_argv[idx++] = (orig_argc > 0 && argv[0]) ? argv[0] : rpath;
        if (ld_lib && ld_lib[0] != '\0') {
            new_argv[idx++] = "--library-path";
            new_argv[idx++] = ld_lib;
        }
        if (ld_pre && ld_pre[0] != '\0') {
            new_argv[idx++] = "--preload";
            new_argv[idx++] = ld_pre;
        }
        new_argv[idx++] = rpath;
        for (long i = 1; i < orig_argc && idx < 511; i++) {
            new_argv[idx++] = argv[i];
        }
        new_argv[idx] = NULL;
        return svc_execve((long)loader, (long)new_argv, (long)envp);
    }
    return svc_execve((long)rpath, (long)argv, (long)envp);
}

static void sl_sigsys_handler(int sig, struct sl_siginfo* info, void* uctx_raw) {
    if (sig != SIGSYS || info == NULL || info->code != 1 || uctx_raw == NULL) {
        return;
    }

    struct sl_ucontext* ctx = (struct sl_ucontext*)uctx_raw;
    long nr = (long)info->syscall_nr;

    switch (nr) {
        case SYS_OPENAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long flags = (long)ctx->uc_mcontext.regs[2];
            long mode = (long)ctx->uc_mcontext.regs[3];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_openat(dirfd, (long)rpath, flags, mode);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_NEWFSTATAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long statbuf = (long)ctx->uc_mcontext.regs[2];
            long flags = (long)ctx->uc_mcontext.regs[3];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_newfstatat(dirfd, (long)rpath, statbuf, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_FACCESSAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long mode = (long)ctx->uc_mcontext.regs[2];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_faccessat(dirfd, (long)rpath, mode);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_FACCESSAT2: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long mode = (long)ctx->uc_mcontext.regs[2];
            long flags = (long)ctx->uc_mcontext.regs[3];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_faccessat2(dirfd, (long)rpath, mode, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_READLINKAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            char* buf = (char*)ctx->uc_mcontext.regs[2];
            unsigned long bufsiz = (unsigned long)ctx->uc_mcontext.regs[3];
            if ((unsigned long)path >= 4096UL && impl_strcmp(path, "/proc/self/exe") == 0) {
                if (sl_target_exe[0] != '\0') {
                    long len = impl_strlen(sl_target_exe);
                    if (bufsiz > 0 && buf != NULL) {
                        long copy_len = len < (long)bufsiz ? len : (long)bufsiz;
                        for (long i = 0; i < copy_len; i++) buf[i] = sl_target_exe[i];
                        ctx->uc_mcontext.regs[0] = (uint64_t)copy_len;
                        return;
                    }
                }
            }
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_readlinkat(dirfd, (long)rpath, (long)buf, bufsiz);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_STATX: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long flags = (long)ctx->uc_mcontext.regs[2];
            long mask = (long)ctx->uc_mcontext.regs[3];
            long statxbuf = (long)ctx->uc_mcontext.regs[4];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_statx(dirfd, (long)rpath, flags, mask, statxbuf);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_MKDIRAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long mode = (long)ctx->uc_mcontext.regs[2];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_mkdirat(dirfd, (long)rpath, mode);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_UNLINKAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long flags = (long)ctx->uc_mcontext.regs[2];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_unlinkat(dirfd, (long)rpath, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_RENAMEAT: {
            long olddir = (long)ctx->uc_mcontext.regs[0];
            const char* oldpath = (const char*)ctx->uc_mcontext.regs[1];
            long newdir = (long)ctx->uc_mcontext.regs[2];
            const char* newpath = (const char*)ctx->uc_mcontext.regs[3];
            char r1[PATH_MAX], r2[PATH_MAX];
            const char* rold = sl_redirect_path(oldpath, r1, sizeof(r1));
            const char* rnew = sl_redirect_path(newpath, r2, sizeof(r2));
            long ret = svc_renameat(olddir, (long)rold, newdir, (long)rnew);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_RENAMEAT2: {
            long olddir = (long)ctx->uc_mcontext.regs[0];
            const char* oldpath = (const char*)ctx->uc_mcontext.regs[1];
            long newdir = (long)ctx->uc_mcontext.regs[2];
            const char* newpath = (const char*)ctx->uc_mcontext.regs[3];
            long flags = (long)ctx->uc_mcontext.regs[4];
            char r1[PATH_MAX], r2[PATH_MAX];
            const char* rold = sl_redirect_path(oldpath, r1, sizeof(r1));
            const char* rnew = sl_redirect_path(newpath, r2, sizeof(r2));
            long ret = svc_renameat2(olddir, (long)rold, newdir, (long)rnew, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_SYMLINKAT: {
            const char* target = (const char*)ctx->uc_mcontext.regs[0];
            long newdir = (long)ctx->uc_mcontext.regs[1];
            const char* linkpath = (const char*)ctx->uc_mcontext.regs[2];
            char rtarget_buf[PATH_MAX], rlink_buf[PATH_MAX];
            const char* rtarget = target;
            if ((unsigned long)target >= 4096UL && target[0] == '/') {
                rtarget = sl_redirect_path(target, rtarget_buf, sizeof(rtarget_buf));
            }
            const char* rlinkpath = sl_redirect_path(linkpath, rlink_buf, sizeof(rlink_buf));
            long ret = svc_symlinkat((long)rtarget, newdir, (long)rlinkpath);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_CHDIR: {
            const char* path = (const char*)ctx->uc_mcontext.regs[0];
            char rpath_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, rpath_buf, sizeof(rpath_buf));
            long ret = svc_chdir((long)rpath);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_FCHMODAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long mode = (long)ctx->uc_mcontext.regs[2];
            long flags = (long)ctx->uc_mcontext.regs[3];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_fchmodat(dirfd, (long)rpath, mode, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_FCHOWNAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long owner = (long)ctx->uc_mcontext.regs[2];
            long group = (long)ctx->uc_mcontext.regs[3];
            long flags = (long)ctx->uc_mcontext.regs[4];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            if (owner != -1) owner = svc_getuid();
            if (group != -1) group = svc_getgid();
            long ret = svc_fchownat(dirfd, (long)rpath, owner, group, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_UTIMENSAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            long times = (long)ctx->uc_mcontext.regs[2];
            long flags = (long)ctx->uc_mcontext.regs[3];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = svc_utimensat(dirfd, (long)rpath, times, flags);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_RT_SIGACTION: {
            long signum = (long)ctx->uc_mcontext.regs[0];
            long act = (long)ctx->uc_mcontext.regs[1];
            long oldact = (long)ctx->uc_mcontext.regs[2];
            long sigsetsize = (long)ctx->uc_mcontext.regs[3];
            if (signum == SIGSYS) {
                /* Prevent static runtime (Go/musl/Rust) from replacing our seccomp SIGSYS handler */
                if (oldact != 0) {
                    impl_memset((void*)oldact, 0, sizeof(struct kernel_sigaction));
                }
                ctx->uc_mcontext.regs[0] = 0;
                return;
            }
            long ret = svc_rt_sigaction(signum, act, oldact, sigsetsize);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_RT_SIGPROCMASK: {
            long how = (long)ctx->uc_mcontext.regs[0];
            const uint64_t* set = (const uint64_t*)ctx->uc_mcontext.regs[1];
            long oldset = (long)ctx->uc_mcontext.regs[2];
            long sigsetsize = (long)ctx->uc_mcontext.regs[3];
            if (set != NULL && sigsetsize >= 8 && (how == 0 /* SIG_BLOCK */ || how == 2 /* SIG_SETMASK */)) {
                uint64_t clean_set = *set & ~(1ULL << (SIGSYS - 1));
                long ret = svc_rt_sigprocmask(how, (long)&clean_set, oldset, sigsetsize);
                ctx->uc_mcontext.regs[0] = (uint64_t)ret;
                return;
            }
            long ret = svc_rt_sigprocmask(how, (long)set, oldset, sigsetsize);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_EXECVE: {
            const char* path = (const char*)ctx->uc_mcontext.regs[0];
            char** argv = (char**)ctx->uc_mcontext.regs[1];
            char** envp = (char**)ctx->uc_mcontext.regs[2];
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = sl_execve_wrapped(rpath, argv, envp);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        case SYS_EXECVEAT: {
            long dirfd = (long)ctx->uc_mcontext.regs[0];
            const char* path = (const char*)ctx->uc_mcontext.regs[1];
            char** argv = (char**)ctx->uc_mcontext.regs[2];
            char** envp = (char**)ctx->uc_mcontext.regs[3];
            (void)dirfd;
            char redir_buf[PATH_MAX];
            const char* rpath = sl_redirect_path(path, redir_buf, sizeof(redir_buf));
            long ret = sl_execve_wrapped(rpath, argv, envp);
            ctx->uc_mcontext.regs[0] = (uint64_t)ret;
            return;
        }
        default:
            ctx->uc_mcontext.regs[0] = (uint64_t)(-38); /* -ENOSYS */
            return;
    }
}

static void setup_seccomp(unsigned long self_min, unsigned long self_max) {
    struct kernel_sigaction sa;
    impl_memset(&sa, 0, sizeof(sa));
    sa.handler = (void (*)(int, void*, void*))sl_sigsys_handler;
    sa.flags = SA_SIGINFO | SA_NODEFER | SA_RESTORER;
    sa.restorer = __sigreturn_trampoline;
    sa.mask = 0;
    long r = svc_rt_sigaction(SIGSYS, (long)&sa, 0, 8);
    if (r < 0) {
        sa.flags = SA_SIGINFO | SA_NODEFER;
        sa.restorer = NULL;
        r = svc_rt_sigaction(SIGSYS, (long)&sa, 0, 8);
    }
    if (r < 0) {
        put_s("sl: warning: rt_sigaction failed: "); put_dec(r); put_s("\n");
        return;
    }

    /* PR_SET_NO_NEW_PRIVS = 38 */
    long pr = svc_prctl(38, 1, 0, 0, 0);
    if (pr < 0) {
        put_s("sl: warning: PR_SET_NO_NEW_PRIVS failed: "); put_dec(pr); put_s("\n");
        return;
    }

    struct sock_filter filter[64];
    unsigned short f_idx = 0;

    /* 1. Check arch == aarch64 */
    filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 4);
    filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, AUDIT_ARCH_AARCH64, 1, 0);
    filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);

    /* 2. Check if instruction_pointer in [self_min, self_max) */
    uint32_t min_hi = (uint32_t)(self_min >> 32);
    uint32_t min_lo = (uint32_t)(self_min & 0xFFFFFFFF);
    uint32_t max_hi = (uint32_t)(self_max >> 32);
    uint32_t max_lo = (uint32_t)(self_max & 0xFFFFFFFF);

    if (min_hi == max_hi) {
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 12);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, min_hi, 0, 4);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 8);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, min_lo, 0, 2);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, max_lo, 1, 0);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    } else {
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 12);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGT | BPF_K, max_hi, 9, 0);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, min_hi, 0, 8);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, min_hi, 0, 3);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 8);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, min_lo, 0, 5);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, max_hi, 0, 2);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 8);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JGE | BPF_K, max_lo, 1, 0);
        filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    }

    /* 3. Check syscall numbers */
    filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_LD | BPF_W | BPF_ABS, 0);
    uint16_t num_trapped = (uint16_t)(sizeof(sl_trapped_syscalls)/sizeof(sl_trapped_syscalls[0]));
    for (uint16_t i = 0; i < num_trapped; i++) {
        uint8_t jt = (uint8_t)(num_trapped - i);
        filter[f_idx++] = (struct sock_filter)BPF_JUMP(BPF_JMP | BPF_JEQ | BPF_K, sl_trapped_syscalls[i], jt, 0);
    }

    filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_ALLOW);
    filter[f_idx++] = (struct sock_filter)BPF_STMT(BPF_RET | BPF_K, SECCOMP_RET_TRAP);

    struct sock_fprog prog;
    prog.len = f_idx;
    prog.filter = filter;

    /* PR_SET_SECCOMP = 22, SECCOMP_MODE_FILTER = 2 */
    long sec = svc_prctl(22, 2, (long)&prog, 0, 0);
    if (sec < 0) {
        /* Fall back to SYS_seccomp (277) */
        sec = svc_seccomp(1, 0, (long)&prog);
    }
    if (sec < 0) {
        put_s("sl: warning: seccomp filter install failed: "); put_dec(sec); put_s("\n");
        return;
    }
    put_s("sl: seccomp path redirect filter installed\n");
}

/* ====================================================================== */
/* Entry point                                                             */
/* ====================================================================== */

void _start(void) {
    __asm__ volatile(
        "mov x0, sp\n"
        "b _load_entry\n"
        : : : "memory");
    for (;;) ;
}

__attribute__((visibility("hidden")))
void _load_entry(unsigned long sp) {
    unsigned long* st = (unsigned long*)sp;
    long argc = (long)st[0];
    char** argv = (char**)(st + 1);
    char** envp = argv + argc + 1;

    put_s("sl: _start ok\n");

    /* --- Parse environment --- */
    long envc = 0;
    while (envp[envc]) {
        const char* e = envp[envc];

        if (impl_starts_with(e, "STATIC_LOADER_DEBUG=1") ||
            impl_starts_with(e, "PATH_REDIRECT_DEBUG=1")) {
            dbg_fd = 2;
        }

        if (impl_starts_with(e, "GLIBC_LINKER=")) {
            const char* val = e + 13;
            long i = 0;
            while (val[i] && i < PATH_MAX - 1) {
                sl_glibc_linker[i] = val[i];
                i++;
            }
            sl_glibc_linker[i] = '\0';
            log_str("glibc_linker", sl_glibc_linker);
        }

        if (impl_starts_with(e, "STATIC_LOADER=")) {
            const char* val = e + 14;
            long i = 0;
            while (val[i] && i < PATH_MAX - 1) {
                sl_static_loader[i] = val[i];
                i++;
            }
            sl_static_loader[i] = '\0';
            log_str("static_loader", sl_static_loader);
        }

        /*
         * APP_FILES_DIR sets the physical root for virtual path redirection.
         * e.g. APP_FILES_DIR=/data/data/org.cosmicide/files/arch
         * This must be parsed before we open the target ELF.
         */
        if (impl_starts_with(e, "APP_FILES_DIR=")) {
            const char* val = e + 14; /* strlen("APP_FILES_DIR=") */
            long i = 0;
            while (val[i] && i < PATH_MAX - 1) {
                sl_app_dir[i] = val[i];
                i++;
            }
            sl_app_dir[i] = '\0';
            /* Strip trailing slashes */
            while (i > 1 && sl_app_dir[i - 1] == '/') {
                sl_app_dir[--i] = '\0';
            }
            log_str("app_files_dir", sl_app_dir);
        }

        envc++;
    }

    /*
     * --- Locate auxv and detect the kernel's page size ---
     *
     * This has to happen BEFORE any PG_START/PG_ALIGN use, i.e. before we
     * size or place a single mapping. On a 16 KB-page kernel, computing
     * min_page/max_page with a stale 4096 would hand mmap(MAP_FIXED) and
     * mprotect() unaligned addresses and lengths, which fail with EINVAL.
     */
    Elf64_auxv_t* auxv = (Elf64_auxv_t*)(envp + envc + 1);
    long auxc = 0;
    while (auxv[auxc].a_type != AT_NULL) auxc++;
    auxc++; /* include the AT_NULL terminator */

    Elf64_Phdr_t* self_phdrs = NULL;
    long self_phnum = 0;

    for (long i = 0; i + 1 < auxc; i++) {
        if (auxv[i].a_type == AT_PHDR) {
            self_phdrs = (Elf64_Phdr_t*)auxv[i].a_val;
        } else if (auxv[i].a_type == AT_PHNUM) {
            self_phnum = (long)auxv[i].a_val;
        } else if (auxv[i].a_type == AT_PAGESZ) {
            unsigned long ps = (unsigned long)auxv[i].a_val;
            /* Must be a power of two and sane: 4 KB .. 2 MB. */
            if (ps >= 4096UL && ps <= (2UL << 20) && (ps & (ps - 1)) == 0) {
                sl_page_size = ps;
            } else {
                put_s("sl: implausible AT_PAGESZ = 0x"); put_hex(ps);
                put_s(", keeping 4096\n");
            }
        }
    }
    log_u64("page_size", sl_page_size);
    log_int("auxc", auxc);

    unsigned long self_bias = 0;
    if (self_phdrs != NULL && self_phnum > 0) {
        for (long i = 0; i < self_phnum; i++) {
            if (self_phdrs[i].p_type == PT_PHDR) {
                self_bias = (unsigned long)self_phdrs - self_phdrs[i].p_vaddr;
                break;
            }
        }
    }

    /*
     * Self-relocation: the kernel executes an ET_DYN binary without a dynamic
     * linker, so R_AARCH64_RELATIVE relocations in our own image (e.g. static
     * pointer tables) are not processed. Apply them now using PT_DYNAMIC.
     */
    if (self_phdrs != NULL && self_bias != 0) {
        const Elf64_Phdr_t* dyn_phdr = NULL;
        for (long i = 0; i < self_phnum; i++) {
            if (self_phdrs[i].p_type == PT_DYNAMIC) {
                dyn_phdr = &self_phdrs[i];
                break;
            }
        }
        if (dyn_phdr != NULL) {
            const Elf64_Dyn_t* dyn = (const Elf64_Dyn_t*)(dyn_phdr->p_vaddr + self_bias);
            const Elf64_Rela_t* rela = NULL;
            unsigned long relasz = 0;
            unsigned long relaent = sizeof(Elf64_Rela_t);
            for (; dyn->d_tag != DT_NULL; dyn++) {
                if (dyn->d_tag == DT_RELA) {
                    rela = (const Elf64_Rela_t*)(dyn->d_val + self_bias);
                } else if (dyn->d_tag == DT_RELASZ) {
                    relasz = (unsigned long)dyn->d_val;
                } else if (dyn->d_tag == DT_RELAENT) {
                    relaent = (unsigned long)dyn->d_val;
                }
            }
            if (rela != NULL && relasz > 0 && relaent > 0) {
                unsigned long count = relasz / relaent;
                for (unsigned long i = 0; i < count; i++) {
                    const Elf64_Rela_t* r = (const Elf64_Rela_t*)((const char*)rela + i * relaent);
                    uint32_t type = (uint32_t)(r->r_info & 0xffffffff);
                    if (type == R_AARCH64_RELATIVE) {
                        uint64_t* target = (uint64_t*)(r->r_offset + self_bias);
                        *target = (uint64_t)(self_bias + r->r_addend);
                    }
                }
            }
        }
    }

    unsigned long self_min = ~0UL;
    unsigned long self_max = 0;
    if (self_phdrs != NULL && self_phnum > 0) {
        for (long i = 0; i < self_phnum; i++) {
            if (self_phdrs[i].p_type == PT_LOAD) {
                unsigned long start = self_phdrs[i].p_vaddr + self_bias;
                unsigned long end = start + self_phdrs[i].p_memsz;
                if (start < self_min) self_min = start;
                if (end > self_max) self_max = end;
            }
        }
    }
    if (self_min == ~0UL || self_max == 0) {
        unsigned long approx = (unsigned long)&_start;
        self_min = PG_START(approx > (1UL << 20) ? approx - (1UL << 20) : 0);
        self_max = PG_ALIGN(approx + (1UL << 20));
    } else {
        self_min = PG_START(self_min);
        self_max = PG_ALIGN(self_max);
    }
    log_u64("self_min", self_min);
    log_u64("self_max", self_max);

    put_s("sl: entry argc="); put_dec(argc); put_s("\n");
    for (long i = 0; i < argc; i++) {
        put_s("sl:   argv["); put_dec(i); put_s("] = ");
        put_s(argv[i]); put_s("\n");
    }

    /* --- Parse ld-linux-style flags --- */
    long arg_idx = 1;
    char* target_argv0 = NULL;

    while (arg_idx < argc) {
        if (impl_strcmp(argv[arg_idx], "--argv0") == 0 && arg_idx + 1 < argc) {
            target_argv0 = argv[arg_idx + 1];
            arg_idx += 2;
        } else if (impl_strcmp(argv[arg_idx], "--library-path") == 0 && arg_idx + 1 < argc) {
            arg_idx += 2;
        } else if (impl_strcmp(argv[arg_idx], "--preload") == 0 && arg_idx + 1 < argc) {
            arg_idx += 2;
        } else {
            break;
        }
    }

    if (arg_idx >= argc || argv[arg_idx] == NULL) {
        err_s("sl: no executable specified\n");
        svc_exit_group(1);
        for (;;) ;
    }

    const char* filename = argv[arg_idx];
    if (!target_argv0) target_argv0 = (char*)filename;
    log_str("executable (raw)", filename);

    /* Store canonical/absolute target exe for /proc/self/exe emulation */
    if (filename[0] == '/') {
        long p = 0;
        impl_str_append(sl_target_exe, p, PATH_MAX, filename);
    } else {
        char cwd[PATH_MAX];
        long r = svc_getcwd((long)cwd, sizeof(cwd));
        if (r > 0) {
            long p = 0;
            p = impl_str_append(sl_target_exe, p, PATH_MAX, cwd);
            p = impl_str_append(sl_target_exe, p, PATH_MAX, "/");
            impl_str_append(sl_target_exe, p, PATH_MAX, filename);
        } else {
            long p = 0;
            impl_str_append(sl_target_exe, p, PATH_MAX, filename);
        }
    }
    log_str("target_exe", sl_target_exe);

    /* --- Redirect virtual path to physical location --- */
    char redir_buf[PATH_MAX];
    const char* phys_filename = sl_redirect_path(filename, redir_buf, PATH_MAX);
    if (phys_filename == NULL) {
        err_s("sl: path redirect overflow for: "); err_s(filename); err_s("\n");
        svc_exit_group(1);
        for (;;) ;
    }
    if (phys_filename != filename) {
        log_str("executable (redirected)", phys_filename);
    }

    /* --- Open target ELF --- */
    long fd = svc_openat(AT_FDCWD, (long)phys_filename, O_RDONLY, 0);
    if (fd < 0) {
        err_s("sl: open failed for: "); err_s(phys_filename); err_s("\n");
        svc_exit_group(1);
        for (;;) ;
    }

    Elf64_Ehdr_t ehdr;
    long rd = svc_read(fd, (long)(&ehdr), 64);
    if (rd != 64) {
        err_s("sl: read ehdr failed\n");
        svc_exit_group(1);
        for (;;) ;
    }

    if (!(ehdr.e_ident[0] == ELFMAG0 && ehdr.e_ident[1] == ELFMAG1 &&
          ehdr.e_ident[2] == ELFMAG2 && ehdr.e_ident[3] == ELFMAG3)) {
        err_s("sl: not an ELF file (bad magic)\n");
        svc_exit_group(1);
        for (;;) ;
    }

    if (ehdr.e_machine != 183) { /* EM_AARCH64 */
        err_s("sl: loaded binary is not arm64\n");
        svc_exit_group(1);
        for (;;) ;
    }

    log_u64("e_entry", (unsigned long)ehdr.e_entry);
    log_int("e_phnum", (long)ehdr.e_phnum);
    log_int("e_phentsize", (long)ehdr.e_phentsize);
    log_int("e_type", (long)ehdr.e_type);

    long ph_buf_len = (long)ehdr.e_phnum * (long)ehdr.e_phentsize;
    if (ph_buf_len <= 0 || ph_buf_len > 65536) {
        err_s("sl: bad phnum\n");
        svc_exit_group(1);
        for (;;) ;
    }

    /*
     * Scratch mapping for the raw phdr table, sized to what we actually
     * need and rounded to the real page size.
     */
    unsigned long ph_map_len = PG_ALIGN((unsigned long)ph_buf_len);
    unsigned long ph_map = (unsigned long)svc_mmap(
        0, (long)ph_map_len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if ((long)ph_map < 0) {
        err_s("sl: scratch mmap failed\n");
        svc_exit_group(1);
        for (;;) ;
    }
    Elf64_Phdr_t* phdrs = (Elf64_Phdr_t*)ph_map;

    long pr = svc_pread64(fd, (long)phdrs, ph_buf_len, (long)ehdr.e_phoff);
    if (pr != ph_buf_len) {
        err_s("sl: pread phdrs failed\n");
        svc_exit_group(1);
        for (;;) ;
    }

    unsigned long min_vaddr = ~0UL;
    unsigned long max_vaddr = 0;
    for (long i = 0; i < (long)ehdr.e_phnum; i++) {
        if (phdrs[i].p_type == PT_LOAD) {
            if (phdrs[i].p_vaddr < min_vaddr) min_vaddr = (unsigned long)phdrs[i].p_vaddr;
            unsigned long seg_end = (unsigned long)phdrs[i].p_vaddr + (unsigned long)phdrs[i].p_memsz;
            if (seg_end > max_vaddr) max_vaddr = seg_end;
        }
    }

    /*
     * Warn when the binary was linked for a smaller page size than the
     * kernel's. It still loads (we use anonymous mappings + pread rather
     * than file-backed mmap, so nothing has to be file-offset aligned), but
     * adjacent segments can share one physical page, and the per-page
     * protection merge below will OR their flags together — so a page
     * holding the tail of .text and the head of .data ends up RWX.
     */
    for (long i = 0; i < (long)ehdr.e_phnum; i++) {
        if (phdrs[i].p_type == PT_LOAD && phdrs[i].p_align < sl_page_size) {
            put_s("sl: warning: PT_LOAD p_align=0x"); put_hex(phdrs[i].p_align);
            put_s(" < page size 0x"); put_hex(sl_page_size);
            put_s(" (segment protections will be merged)\n");
            break;
        }
    }

    unsigned long load_bias = 0;
    unsigned long min_page = PG_START(min_vaddr);
    unsigned long max_page = PG_ALIGN(max_vaddr);
    unsigned long total_size = max_page - min_page;

    log_u64("min_page", min_page);
    log_u64("max_page", max_page);

    unsigned long base_mmap;
    if (ehdr.e_type == ET_DYN) {
        base_mmap = (unsigned long)svc_mmap(
            0, (long)total_size, PROT_READ | PROT_WRITE | PROT_EXEC, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if ((long)base_mmap < 0) {
            err_s("sl: PIE base mmap failed\n");
            svc_exit_group(1);
            for (;;) ;
        }
        load_bias = base_mmap - min_page;
    } else {
        base_mmap = (unsigned long)svc_mmap(
            (long)min_page, (long)total_size, PROT_READ | PROT_WRITE | PROT_EXEC,
            MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
        if ((long)base_mmap < 0) {
            err_s("sl: EXEC base mmap failed\n");
            svc_exit_group(1);
            for (;;) ;
        }
        load_bias = 0;
    }
    log_u64("load_bias", load_bias);

    /* --- STEP 1: Load all PT_LOAD segments (pages are RWX here) --- */
    for (long i = 0; i < (long)ehdr.e_phnum; i++) {
        if (phdrs[i].p_type != PT_LOAD) continue;

        unsigned long vaddr  = (unsigned long)phdrs[i].p_vaddr + load_bias;
        unsigned long filesz = (unsigned long)phdrs[i].p_filesz;
        unsigned long offset = (unsigned long)phdrs[i].p_offset;

        if (filesz > 0) {
            long r = svc_pread64_all(fd, (long)vaddr, (long)filesz, (long)offset);
            if (r != (long)filesz) {
                err_s("sl: pread64 failed\n");
                svc_exit_group(1);
                for (;;) ;
            }
        }
        /* .bss needs no explicit clear: anonymous mappings are zero-filled. */
    }

    /* --- STEP 2: Find phdr_addr while pages are still RWX --- */
    unsigned long phdr_addr = 0;
    for (long i = 0; i < (long)ehdr.e_phnum; i++) {
        if (phdrs[i].p_type == PT_PHDR) {
            phdr_addr = (unsigned long)phdrs[i].p_vaddr + load_bias;
            break;
        }
    }
    if (phdr_addr == 0) {
        for (long i = 0; i < (long)ehdr.e_phnum; i++) {
            if (phdrs[i].p_type == PT_LOAD &&
                ehdr.e_phoff >= phdrs[i].p_offset &&
                ehdr.e_phoff < phdrs[i].p_offset + phdrs[i].p_filesz) {
                phdr_addr = (unsigned long)phdrs[i].p_vaddr + load_bias + (ehdr.e_phoff - phdrs[i].p_offset);
                break;
            }
        }
    }
    log_u64("phdr_addr", phdr_addr);

    /* --- STEP 3: Wipe PT_GNU_RELRO before mprotect makes pages read-only --- */
    Elf64_Phdr_t* loaded_phdrs = (Elf64_Phdr_t*)phdr_addr;
    if (phdr_addr != 0) {
        for (long i = 0; i < (long)ehdr.e_phnum; i++) {
            if (loaded_phdrs[i].p_type == 0x6474e552) { /* PT_GNU_RELRO */
                loaded_phdrs[i].p_type = 0; /* PT_NULL */
                log_str("RELRO", "wiped PT_GNU_RELRO");
            }
        }
    }

    /* --- STEP 4: Apply memory protections --- */
    unsigned long num_pages = total_size / sl_page_size;
    log_int("num_pages", (long)num_pages);

    if (num_pages == 0 || num_pages > (1UL << 20)) {
        put_s("sl: implausible page count, skipping mprotect\n");
    } else {
        /*
         * page_prots gets its own mapping sized to the page count. The old
         * code parked this at a fixed offset inside the phdr scratch buffer,
         * which silently aliased the phdr table once the image was large
         * enough — and the page count itself now varies with sl_page_size.
         */
        unsigned long prots_len = PG_ALIGN(num_pages * sizeof(unsigned long));
        unsigned long prots_map = (unsigned long)svc_mmap(
            0, (long)prots_len, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
        if ((long)prots_map < 0) {
            err_s("sl: page_prots mmap failed\n");
            svc_exit_group(1);
            for (;;) ;
        }
        unsigned long* page_prots = (unsigned long*)prots_map;
        impl_memset(page_prots, 0, num_pages * sizeof(unsigned long));

        for (long i = 0; i < (long)ehdr.e_phnum; i++) {
            if (phdrs[i].p_type != PT_LOAD) continue;

            unsigned long vaddr  = (unsigned long)phdrs[i].p_vaddr + load_bias;
            unsigned long memsz  = (unsigned long)phdrs[i].p_memsz;
            unsigned long start  = PG_START(vaddr);
            unsigned long end    = PG_ALIGN(vaddr + memsz);

            unsigned long prot = 0;
            if (phdrs[i].p_flags & PF_R) prot |= PROT_READ;
            if (phdrs[i].p_flags & PF_W) prot |= PROT_WRITE;
            if (phdrs[i].p_flags & PF_X) prot |= PROT_EXEC;

            unsigned long p_start_idx = (start - (min_page + load_bias)) / sl_page_size;
            unsigned long p_end_idx   = (end   - (min_page + load_bias)) / sl_page_size;

            for (unsigned long p = p_start_idx; p < p_end_idx && p < num_pages; p++) {
                page_prots[p] |= prot;
            }
        }

        unsigned long p = 0;
        while (p < num_pages) {
            if (page_prots[p] == 0) { p++; continue; }
            unsigned long p_start = p;
            unsigned long cur_prot = page_prots[p];
            while (p < num_pages && page_prots[p] == cur_prot) p++;

            unsigned long range_addr = (min_page + load_bias) + p_start * sl_page_size;
            unsigned long range_len  = (p - p_start) * sl_page_size;

            if (svc_mprotect((long)range_addr, (long)range_len, (long)cur_prot) < 0) {
                put_s("sl: mprotect failed at 0x"); put_hex(range_addr);
                put_s(" len 0x"); put_hex(range_len); put_s("\n");
            }
        }

        svc_munmap((long)prots_map, (long)prots_len);
    }
    svc_close(fd);

    /* --- Log phdr table --- */
    for (long i = 0; i < (long)ehdr.e_phnum; i++) {
        put_s("sl: phdr["); put_dec(i); put_s("] type="); put_hex(phdrs[i].p_type);
        put_s(" vaddr="); put_hex(phdrs[i].p_vaddr);
        put_s(" memsz="); put_hex(phdrs[i].p_memsz);
        put_s(" align="); put_hex(phdrs[i].p_align);
        put_s(" flags="); put_hex(phdrs[i].p_flags);
        put_s("\n");
    }

    /* phdrs is dead from here on; hand the scratch pages back. */
    svc_munmap((long)ph_map, (long)ph_map_len);
    phdrs = NULL;

    /* --- Build a fresh clean stack --- */
    long target_argc = argc - arg_idx;
    log_int("target_argc", target_argc);

    unsigned long stack_size = PG_ALIGN(4UL * 1024UL * 1024UL);
    unsigned long stack_base = (unsigned long)svc_mmap(
        0, (long)stack_size, PROT_READ | PROT_WRITE, MAP_PRIVATE | MAP_ANONYMOUS, -1, 0);
    if ((long)stack_base < 0) {
        err_s("sl: stack mmap failed\n");
        svc_exit_group(1);
        for (;;) ;
    }
    log_u64("stack_base", stack_base);

    unsigned long* sp_u = (unsigned long*)(stack_base + stack_size);

    unsigned long auxv_slots = (unsigned long)auxc * 2;
    unsigned long total_slots = 1 + (unsigned long)target_argc + 1 + (unsigned long)envc + 1 + auxv_slots;
    sp_u -= total_slots;
    sp_u = (unsigned long*)((unsigned long)sp_u & ~15UL); /* AArch64 SP: 16-byte aligned */

    /* Save final_sp BEFORE advancing sp_u through the writes */
    unsigned long final_sp = (unsigned long)sp_u;

    *sp_u++ = (unsigned long)target_argc;
    *sp_u++ = (unsigned long)target_argv0;
    for (long i = arg_idx + 1; i < argc; i++) {
        *sp_u++ = (unsigned long)argv[i];
    }
    *sp_u++ = 0;
    for (long i = 0; i < envc; i++) {
        *sp_u++ = (unsigned long)envp[i];
    }
    *sp_u++ = 0;
    Elf64_auxv_t* t_auxv = (Elf64_auxv_t*)sp_u;
    for (long i = 0; i < auxc; i++) {
        t_auxv[i] = auxv[i];
        switch (t_auxv[i].a_type) {
            case AT_PHDR:   t_auxv[i].a_val = phdr_addr; log_u64("AT_PHDR", phdr_addr); break;
            case AT_PHENT:  t_auxv[i].a_val = ehdr.e_phentsize; break;
            case AT_PHNUM:  t_auxv[i].a_val = ehdr.e_phnum; break;
            /* AT_PAGESZ is passed through untouched — the target's libc
               reads it to size its own allocator and mmap rounding. */
            case AT_ENTRY:  t_auxv[i].a_val = ehdr.e_entry + load_bias; log_u64("AT_ENTRY", (unsigned long)(ehdr.e_entry + load_bias)); break;
            case AT_EXECFN: t_auxv[i].a_val = (uint64_t)(unsigned long)filename; log_str("AT_EXECFN", filename); break;
            case AT_BASE:   t_auxv[i].a_val = 0; break;
        }
    }

    unsigned long entry = ehdr.e_entry + load_bias;
    log_u64("final entry", entry);
    log_u64("final sp", final_sp);

    setup_seccomp(self_min, self_max);

    put_s("sl: jump\n");
    if (dbg_fd >= 0) svc_fsync(dbg_fd);

    __asm__ volatile(
        "mov sp, %0\n"
        "br %1\n"
        :
        : "r"(final_sp), "r"(entry)
        : "memory");
    for (;;) ;
}
