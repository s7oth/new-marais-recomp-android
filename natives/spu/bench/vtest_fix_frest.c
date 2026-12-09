/* Exhaustive check of the vector fix32 / frest against the scalar ones of job216_bsp_native.c / spu_helpers.h:
 * every 32-bit pattern. */
#include <stdint.h>
#include <stdio.h>
#include <string.h>
#include <immintrin.h>
#include "spu_context.h"
#include "spu_helpers.h"
static inline uint32_t fix32(uint32_t x)
{
    const uint32_t e = x >> 23 & 0xFF;
    if ((x & 0x80000000u) || e == 0) return 0;
    uint32_t u;
    if (e >= 127) u = 0xFFFFFFFFu;
    else {
        const uint32_t m = (x & 0x7FFFFF) | 0x800000;
        u = e >= 118 ? m << (e - 118) : (118 - e >= 32 ? 0 : m >> (118 - e));
    }
    if (!u) return 0;
    const int n = 31 - __builtin_clz(u);
    const uint32_t mant = n >= 23 ? u >> (n - 23) : u << (23 - n);
    return (uint32_t)(n + 127 - 32) << 23 | (mant & 0x7FFFFF);
}
#include "vfix_test.h"   /* the same two functions as job216_bsp_native.c vfix32_v / vfrest_v */
int main(void)
{
    unsigned long long bad1 = 0, bad2 = 0;
    for (uint64_t base = 0; base < (1ull << 32); base += 4) {
        __m128i x = _mm_add_epi32(_mm_set1_epi32((int)(uint32_t)base), _mm_setr_epi32(0, 1, 2, 3));
        uint32_t xs[4]; _mm_storeu_si128((__m128i*)xs, x);
        uint32_t f[4]; _mm_storeu_si128((__m128i*)f, vfix32_v(x));
        u128 a; memcpy(&a, xs, 16); const u128 r = spu_frest(a);
        uint32_t g[4]; _mm_storeu_si128((__m128i*)g, vfrest_v(x));
        for (int k = 0; k < 4; k++) {
            if (f[k] != fix32(xs[k]) && bad1++ < 5) printf("fix32 %08X: %08X vs %08X\n", xs[k], f[k], fix32(xs[k]));
            if (g[k] != r._u32[k] && bad2++ < 5) printf("frest %08X: %08X vs %08X\n", xs[k], g[k], r._u32[k]);
        }
    }
    printf("all 2^32 inputs: fix32 %llu differ, frest %llu differ\n", bad1, bad2);
    return (bad1 || bad2) != 0;
}
