/* Android ARM64 shim for <xmmintrin.h> backed by vendored SIMDe 0.8.2 */
#ifndef PS3_ANDROID_SHIM_XMMINTRIN_H
#define PS3_ANDROID_SHIM_XMMINTRIN_H

#ifndef SIMDE_ENABLE_NATIVE_ALIASES
#define SIMDE_ENABLE_NATIVE_ALIASES
#endif
#include "simde/x86/sse.h"

#include <stdint.h>
#include <stdlib.h>

#if defined(__aarch64__)
#ifndef _aligned_malloc
static inline void* ps3_shim_aligned_malloc(size_t size, size_t align)
{
    void* p = NULL;
    if (align < sizeof(void*)) align = sizeof(void*);
    if (posix_memalign(&p, align, size ? size : 1) != 0) return NULL;
    return p;
}
#define _aligned_malloc(sz, al) ps3_shim_aligned_malloc((sz), (al))
#define _aligned_free(p)        free((p))
#endif
#ifndef _mm_malloc
#define _mm_malloc(sz, al)      ps3_shim_aligned_malloc((sz), (al))
#define _mm_free(p)             free((p))
#endif
#ifndef PS3_SHIM_HAVE_RDTSC
#define PS3_SHIM_HAVE_RDTSC 1
static inline uint64_t __rdtsc(void)
{
    uint64_t v = 0;
    __asm__ __volatile__("mrs %0, cntvct_el0" : "=r"(v));
    return v;
}
#endif
#endif

#ifndef _mm_pause
static inline void ps3_shim_mm_pause(void)
{
#if defined(__aarch64__)
    __asm__ __volatile__("yield" ::: "memory");
#endif
}
#define _mm_pause() ps3_shim_mm_pause()
#endif

#ifndef _mm_sfence
#define _mm_sfence() __atomic_thread_fence(__ATOMIC_RELEASE)
#endif
#ifndef _mm_lfence
#define _mm_lfence() __atomic_thread_fence(__ATOMIC_ACQUIRE)
#endif
#ifndef _mm_mfence
#define _mm_mfence() __atomic_thread_fence(__ATOMIC_SEQ_CST)
#endif

/* Map x86 MXCSR (_mm_getcsr / _mm_setcsr) onto AArch64 FPCR + FPSR so native
 * SPU rewrites (natives/spu/) get exact RZ + FTZ/DAZ and sticky OE/IE flags. */
#if defined(__aarch64__)
static inline unsigned int ps3_shim_mm_getcsr(void)
{
    uint64_t fpcr = 0, fpsr = 0;
    __asm__ __volatile__("mrs %0, fpcr" : "=r"(fpcr));
    __asm__ __volatile__("mrs %0, fpsr" : "=r"(fpsr));
    unsigned int mx = 0x1F80u; /* all exceptions masked */
    if (fpsr & 0x01u) mx |= 0x0001u; /* IOC -> IE */
    if (fpsr & 0x02u) mx |= 0x0004u; /* DZC -> ZE */
    if (fpsr & 0x04u) mx |= 0x0008u; /* OFC -> OE */
    if (fpsr & 0x08u) mx |= 0x0010u; /* UFC -> UE */
    if (fpsr & 0x10u) mx |= 0x0020u; /* IXC -> PE */
    if (fpcr & (1ull << 24)) mx |= 0x8040u; /* FZ -> FTZ | DAZ */
    unsigned int rm = (unsigned int)((fpcr >> 22) & 3u);
    if (rm == 1u) mx |= 0x4000u;      /* RP */
    else if (rm == 2u) mx |= 0x2000u; /* RM */
    else if (rm == 3u) mx |= 0x6000u; /* RZ */
    return mx;
}

static inline void ps3_shim_mm_setcsr(unsigned int mx)
{
    uint64_t fpcr = 0, fpsr = 0;
    __asm__ __volatile__("mrs %0, fpcr" : "=r"(fpcr));
    __asm__ __volatile__("mrs %0, fpsr" : "=r"(fpsr));
    fpcr &= ~((3ull << 22) | (1ull << 24));
    if (mx & 0x8040u) fpcr |= (1ull << 24); /* FTZ or DAZ -> FZ */
    unsigned int xrm = (mx >> 13) & 3u;
    if (xrm == 1u) fpcr |= (2ull << 22);      /* RM */
    else if (xrm == 2u) fpcr |= (1ull << 22); /* RP */
    else if (xrm == 3u) fpcr |= (3ull << 22); /* RZ */
    fpsr &= ~0x1Full;
    if (mx & 0x0001u) fpsr |= 0x01u;
    if (mx & 0x0004u) fpsr |= 0x02u;
    if (mx & 0x0008u) fpsr |= 0x04u;
    if (mx & 0x0010u) fpsr |= 0x08u;
    if (mx & 0x0020u) fpsr |= 0x10u;
    __asm__ __volatile__("msr fpcr, %0" :: "r"(fpcr) : "memory");
    __asm__ __volatile__("msr fpsr, %0" :: "r"(fpsr) : "memory");
}
#undef _mm_getcsr
#undef _mm_setcsr
#define _mm_getcsr()  ps3_shim_mm_getcsr()
#define _mm_setcsr(x) ps3_shim_mm_setcsr((unsigned int)(x))
#endif

#endif /* PS3_ANDROID_SHIM_XMMINTRIN_H */
