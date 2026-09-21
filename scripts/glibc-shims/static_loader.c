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

#define SYS_READ       63
#define SYS_WRITE      64
#define SYS_OPENAT     56
#define SYS_CLOSE      57
#define SYS_PREAD64    67
#define SYS_MMAP       222
#define SYS_MUNMAP     215
#define SYS_MPROTECT   226
#define SYS_FSYNC      82
#define SYS_EXIT_GROUP 94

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

#define ELFMAG0 0x7f
#define ELFMAG1 'E'
#define ELFMAG2 'L'
#define ELFMAG3 'F'
#define ET_DYN  3
#define PT_LOAD 1
#define PT_PHDR 6
#define PF_X    1
#define PF_W    2
#define PF_R    4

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
        if (r <= 0) break;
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
 * Termux compat and config_redirects table (those are handled at runtime by
 * the preloaded libpath_redirect.so — we only need this for the initial open
 * of the target ELF while no libc is loaded yet).
 *
 * Returns: original `path` if no redirection applies,
 *          buf (filled) if redirected,
 *          NULL on overflow.
 */
static const char* sl_redirect_path(const char* path, char* buf, long bufsz) {
    if (path == NULL || path[0] != '/') return path;

    /* If APP_FILES_DIR wasn't set, we have nothing to redirect to. */
    if (sl_app_dir[0] == '\0') return path;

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
     */
    static const struct { const char* virt; const char* phys; } prefixes[] = {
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
__attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) __attribute__((visibility("hidden"))) void _load_entry(unsigned long sp) {
    unsigned long* st = (unsigned long*)sp;
    long argc = (long)st[0];
    char** argv = (char**)(st + 1);
    char** envp = argv + argc + 1;

    put_s("sl: _start ok\n");

    /* --- Parse environment --- */
    long envc = 0;
    while (envp[envc]) {
        const char* e = envp[envc];

        if (impl_starts_with(e, "STATIC_LOADER_DEBUG=1")) {
            dbg_fd = 2;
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

    for (long i = 0; i + 1 < auxc; i++) {
        if (auxv[i].a_type != AT_PAGESZ) continue;

        unsigned long ps = (unsigned long)auxv[i].a_val;
        /* Must be a power of two and sane: 4 KB .. 2 MB. */
        if (ps >= 4096UL && ps <= (2UL << 20) && (ps & (ps - 1)) == 0) {
            sl_page_size = ps;
        } else {
            put_s("sl: implausible AT_PAGESZ = 0x"); put_hex(ps);
            put_s(", keeping 4096\n");
        }
        break;
    }
    log_u64("page_size", sl_page_size);
    log_int("auxc", auxc);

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
        put_s("sl: no executable specified\n");
        svc_exit_group(1);
        for (;;) ;
    }

    const char* filename = argv[arg_idx];
    if (!target_argv0) target_argv0 = (char*)filename;
    log_str("executable (raw)", filename);

    /* --- Redirect virtual path to physical location --- */
    char redir_buf[PATH_MAX];
    const char* phys_filename = sl_redirect_path(filename, redir_buf, PATH_MAX);
    if (phys_filename == NULL) {
        put_s("sl: path redirect overflow for: "); put_s(filename); put_s("\n");
        svc_exit_group(1);
        for (;;) ;
    }
    if (phys_filename != filename) {
        log_str("executable (redirected)", phys_filename);
    }

    /* --- Open target ELF --- */
    long fd = svc_openat(AT_FDCWD, (long)phys_filename, O_RDONLY, 0);
    if (fd < 0) {
        put_s("sl: open failed for: "); put_s(phys_filename); put_s("\n");
        svc_exit_group(1);
        for (;;) ;
    }

    Elf64_Ehdr_t ehdr;
    long rd = svc_read(fd, (long)(&ehdr), 64);
    if (rd != 64) {
        put_s("sl: read ehdr failed\n");
        svc_exit_group(1);
        for (;;) ;
    }

    if (!(ehdr.e_ident[0] == ELFMAG0 && ehdr.e_ident[1] == ELFMAG1 &&
          ehdr.e_ident[2] == ELFMAG2 && ehdr.e_ident[3] == ELFMAG3)) {
        put_s("sl: not an ELF file (bad magic)\n");
        svc_exit_group(1);
        for (;;) ;
    }

    if (ehdr.e_machine != 183) { /* EM_AARCH64 */
        put_s("sl: loaded binary is not arm64\n");
        svc_exit_group(1);
        for (;;) ;
    }

    log_u64("e_entry", (unsigned long)ehdr.e_entry);
    log_int("e_phnum", (long)ehdr.e_phnum);
    log_int("e_phentsize", (long)ehdr.e_phentsize);
    log_int("e_type", (long)ehdr.e_type);

    long ph_buf_len = (long)ehdr.e_phnum * (long)ehdr.e_phentsize;
    if (ph_buf_len <= 0 || ph_buf_len > 65536) {
        put_s("sl: bad phnum\n");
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
        put_s("sl: scratch mmap failed\n");
        svc_exit_group(1);
        for (;;) ;
    }
    Elf64_Phdr_t* phdrs = (Elf64_Phdr_t*)ph_map;

    long pr = svc_pread64(fd, (long)phdrs, ph_buf_len, (long)ehdr.e_phoff);
    if (pr != ph_buf_len) {
        put_s("sl: pread phdrs failed\n");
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
            put_s("sl: PIE base mmap failed\n");
            svc_exit_group(1);
            for (;;) ;
        }
        load_bias = base_mmap - min_page;
    } else {
        base_mmap = (unsigned long)svc_mmap(
            (long)min_page, (long)total_size, PROT_READ | PROT_WRITE | PROT_EXEC,
            MAP_PRIVATE | MAP_ANONYMOUS | MAP_FIXED, -1, 0);
        if ((long)base_mmap < 0) {
            put_s("sl: EXEC base mmap failed\n");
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
            long r = svc_pread64_all(fd, (long)vaddr, filesz, offset);
            if (r < 0) {
                put_s("sl: pread64 failed\n");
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
            put_s("sl: page_prots mmap failed\n");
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
        put_s("sl: stack mmap failed\n");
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
