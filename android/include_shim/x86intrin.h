/* Android ARM64 shim for <x86intrin.h> */
#ifndef PS3_ANDROID_SHIM_X86INTRIN_H
#define PS3_ANDROID_SHIM_X86INTRIN_H

#include "immintrin.h"
#include <stdint.h>

#ifndef PS3_SHIM_HAVE_RDTSC
#define PS3_SHIM_HAVE_RDTSC 1
static inline uint64_t __rdtsc(void)
{
#if defined(__aarch64__)
    uint64_t v;
    __asm__ __volatile__("mrs %0, cntvct_el0" : "=r"(v));
    return v;
#else
    return 0;
#endif
}
#endif

#endif /* PS3_ANDROID_SHIM_X86INTRIN_H */
