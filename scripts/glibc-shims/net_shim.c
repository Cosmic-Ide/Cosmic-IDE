/*
 * net_shim.c - Intercepts getifaddrs to supply a mock loopback interface
 *              (both IPv4 127.0.0.1 and IPv6 ::1) when restricted by
 *              Android security sandboxing (EACCES/EPERM).
 *
 * Uses a static sentinel address in ifa_data to distinguish mock-allocated
 * structures from genuine glibc getifaddrs allocations, preventing heap
 * corruption in freeifaddrs when real getifaddrs succeeds.
 */

#define _GNU_SOURCE
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <errno.h>
#include <dlfcn.h>
#include <ifaddrs.h>
#include <net/if.h>
#include <sys/socket.h>
#include <netinet/in.h>
#include <arpa/inet.h>

typedef int (*getifaddrs_func_t)(struct ifaddrs **ifap);
typedef void (*freeifaddrs_func_t)(struct ifaddrs *ifa);

static getifaddrs_func_t cached_getifaddrs = NULL;
static freeifaddrs_func_t cached_freeifaddrs = NULL;

/* Unique address tag to identify mock-allocated ifaddrs nodes */
static const char mock_ifaddrs_cookie = 'C';

struct mock_ifaddrs_bundle {
    struct ifaddrs ifa_v4;
    struct ifaddrs ifa_v6;
    char name_v4[4];
    char name_v6[4];
    struct sockaddr_in addr_v4;
    struct sockaddr_in mask_v4;
    struct sockaddr_in6 addr_v6;
    struct sockaddr_in6 mask_v6;
};

int getifaddrs(struct ifaddrs **ifap) {
    if (ifap == NULL) {
        errno = EINVAL;
        return -1;
    }

    if (__builtin_expect(!cached_getifaddrs, 0)) {
        cached_getifaddrs = (getifaddrs_func_t)dlsym(RTLD_NEXT, "getifaddrs");
    }

    if (!cached_getifaddrs) {
        errno = ENOSYS;
        return -1;
    }

    /* Attempt to execute the system's real getifaddrs call */
    int result = cached_getifaddrs(ifap);
    if (result == 0) {
        return 0;
    }

    /*
     * If Android's netlink sandbox blocks interface enumeration, safely fall
     * back to a dual-stack (IPv4 + IPv6) mock loopback interface allocated in
     * a single contiguous block.
     */
    if (errno == EACCES || errno == EPERM) {
        struct mock_ifaddrs_bundle *bundle =
            (struct mock_ifaddrs_bundle *)calloc(1, sizeof(*bundle));
        if (!bundle) {
            errno = ENOMEM;
            return -1;
        }

        memcpy(bundle->name_v4, "lo", 3);
        memcpy(bundle->name_v6, "lo", 3);

        /* IPv4 127.0.0.1/8 */
        bundle->addr_v4.sin_family = AF_INET;
        bundle->addr_v4.sin_addr.s_addr = htonl(INADDR_LOOPBACK);
        bundle->mask_v4.sin_family = AF_INET;
        bundle->mask_v4.sin_addr.s_addr = htonl(0xFF000000U);

        bundle->ifa_v4.ifa_next = &bundle->ifa_v6;
        bundle->ifa_v4.ifa_name = bundle->name_v4;
        bundle->ifa_v4.ifa_flags = IFF_UP | IFF_LOOPBACK | IFF_RUNNING;
        bundle->ifa_v4.ifa_addr = (struct sockaddr *)&bundle->addr_v4;
        bundle->ifa_v4.ifa_netmask = (struct sockaddr *)&bundle->mask_v4;
        bundle->ifa_v4.ifa_data = (void *)&mock_ifaddrs_cookie;

        /* IPv6 ::1/128 */
        bundle->addr_v6.sin6_family = AF_INET6;
        bundle->addr_v6.sin6_addr = in6addr_loopback;
        bundle->mask_v6.sin6_family = AF_INET6;
        memset(&bundle->mask_v6.sin6_addr, 0xFF, sizeof(bundle->mask_v6.sin6_addr));

        bundle->ifa_v6.ifa_next = NULL;
        bundle->ifa_v6.ifa_name = bundle->name_v6;
        bundle->ifa_v6.ifa_flags = IFF_UP | IFF_LOOPBACK | IFF_RUNNING;
        bundle->ifa_v6.ifa_addr = (struct sockaddr *)&bundle->addr_v6;
        bundle->ifa_v6.ifa_netmask = (struct sockaddr *)&bundle->mask_v6;
        bundle->ifa_v6.ifa_data = (void *)&mock_ifaddrs_cookie;

        *ifap = &bundle->ifa_v4;
        errno = 0;
        return 0;
    }

    return result;
}

void freeifaddrs(struct ifaddrs *ifa) {
    if (!ifa) return;

    /*
     * Only free via our bundle if the exact sentinel cookie matches.
     * Real glibc getifaddrs results must NEVER be passed to free() directly
     * because glibc packs internal strings and structures into a single block.
     */
    if (ifa->ifa_data == (void *)&mock_ifaddrs_cookie) {
        free(ifa);
        return;
    }

    if (__builtin_expect(!cached_freeifaddrs, 0)) {
        cached_freeifaddrs = (freeifaddrs_func_t)dlsym(RTLD_NEXT, "freeifaddrs");
    }

    if (cached_freeifaddrs) {
        cached_freeifaddrs(ifa);
    }
}
