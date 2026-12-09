/* Android ARM64 shim for <emmintrin.h> backed by vendored SIMDe 0.8.2 */
#ifndef PS3_ANDROID_SHIM_EMMINTRIN_H
#define PS3_ANDROID_SHIM_EMMINTRIN_H

#include "xmmintrin.h"
#include "simde/x86/sse2.h"
#include <limits.h>
#include <math.h>

/* Exact x86 cvtsd/cvttsd indefinite semantics for lifted ppu_f2i32 / ppu_f2i64:
 * NaN and out-of-range values MUST return INT32_MIN / INT64_MIN (0x80000000...),
 * so ppu_f2i32's `(i == INT32_MIN && v > 0.0) ? INT32_MAX : i` matches PPC Book I. */
static inline int32_t ps3_shim_cvttsd_si32(simde__m128d a)
{
    const double d = simde_mm_cvtsd_f64(a);
    if (!(d >= -2147483648.0 && d < 2147483648.0)) return INT32_MIN;
    return (int32_t)d;
}
static inline int32_t ps3_shim_cvtsd_si32(simde__m128d a)
{
    const double r = nearbyint(simde_mm_cvtsd_f64(a));
    if (!(r >= -2147483648.0 && r < 2147483648.0)) return INT32_MIN;
    return (int32_t)r;
}
static inline int64_t ps3_shim_cvttsd_si64(simde__m128d a)
{
    const double d = simde_mm_cvtsd_f64(a);
    if (!(d >= -9223372036854775808.0 && d < 9223372036854775808.0)) return INT64_MIN;
    return (int64_t)d;
}
static inline int64_t ps3_shim_cvtsd_si64(simde__m128d a)
{
    const double r = nearbyint(simde_mm_cvtsd_f64(a));
    if (!(r >= -9223372036854775808.0 && r < 9223372036854775808.0)) return INT64_MIN;
    return (int64_t)r;
}

#undef _mm_cvttsd_si32
#undef _mm_cvtsd_si32
#undef _mm_cvttsd_si64
#undef _mm_cvtsd_si64
#define _mm_cvttsd_si32(a) ps3_shim_cvttsd_si32(a)
#define _mm_cvtsd_si32(a)  ps3_shim_cvtsd_si32(a)
#define _mm_cvttsd_si64(a) ps3_shim_cvttsd_si64(a)
#define _mm_cvtsd_si64(a)  ps3_shim_cvtsd_si64(a)

#endif /* PS3_ANDROID_SHIM_EMMINTRIN_H */
