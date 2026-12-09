/* Force-included on Android ARM64 builds for ps3recomp_runtime & main.
 * Supplies portable ARM64 equivalents for x86 builtins used without <x86intrin.h>. */
#ifndef PS3_ANDROID_ARM64_COMPAT_H
#define PS3_ANDROID_ARM64_COMPAT_H

#if defined(__ANDROID__) && defined(__aarch64__)
static inline unsigned long long ps3_android_rdtsc(void)
{
    unsigned long long v;
    __asm__ __volatile__("mrs %0, cntvct_el0" : "=r"(v));
    return v;
}
static inline void ps3_android_pause(void)
{
    __asm__ __volatile__("yield" ::: "memory");
}
#define __builtin_ia32_rdtsc() ps3_android_rdtsc()
#define __builtin_ia32_pause() ps3_android_pause()
#ifndef _mm_pause
#define _mm_pause() ps3_android_pause()
#endif
#if !defined(__cplusplus) && defined(__ANDROID_API__) && (__ANDROID_API__ < 33)
static inline int backtrace(void** buf, int sz) { (void)buf; (void)sz; return 0; }
static inline void backtrace_symbols_fd(void* const* buf, int sz, int fd) { (void)buf; (void)sz; (void)fd; }
#endif
#endif

#endif /* PS3_ANDROID_ARM64_COMPAT_H */
