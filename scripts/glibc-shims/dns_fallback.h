#ifndef COSMICIDE_DNS_FALLBACK_H
#define COSMICIDE_DNS_FALLBACK_H

#include <netdb.h>

/*
 * Exported by dns_fallback.c as LD_PRELOAD interposers.
 */
int getaddrinfo(
    const char* node,
    const char* service,
    const struct addrinfo* hints,
    struct addrinfo** res
);

void freeaddrinfo(struct addrinfo* res);

struct hostent* gethostbyname(const char* name);
struct hostent* gethostbyname2(const char* name, int af);

int gethostbyname_r(
    const char* name,
    struct hostent* ret,
    char* buf,
    size_t buflen,
    struct hostent** result,
    int* h_errnop
);

int gethostbyname2_r(
    const char* name,
    int af,
    struct hostent* ret,
    char* buf,
    size_t buflen,
    struct hostent** result,
    int* h_errnop
);

#endif
