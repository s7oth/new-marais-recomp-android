/* fix32 per lane, branch-free: cuflt(cfltu(x, 141), 123) = 0 for a negative x or an exponent below 95, 0x3F7FFFFF for
 * an exponent of 127 or more, else x with its low (118 - e) fraction bits cleared (e >= 118: x itself) */
static inline __m128i vfix32_v(__m128i x)
{
    const __m128i e = _mm_and_si128(_mm_srli_epi32(x, 23), _mm_set1_epi32(0xFF));
    const __m128i cnt = _mm_max_epi32(_mm_sub_epi32(_mm_set1_epi32(118), e), _mm_setzero_si128());
    __m128i r = _mm_and_si128(x, _mm_sllv_epi32(_mm_set1_epi32(-1), cnt));
    r = _mm_blendv_epi8(r, _mm_set1_epi32(0x3F7FFFFF), _mm_cmpgt_epi32(e, _mm_set1_epi32(126)));
    const __m128i zero = _mm_or_si128(_mm_srai_epi32(x, 31), _mm_cmpgt_epi32(_mm_set1_epi32(95), e));
    return _mm_andnot_si128(zero, r);
}
/* spu_frest per lane: sign | (exp 0 -> 255, exp >= 253 -> 0, else 253 - exp) << 23 | the table's fraction */
static inline __m128i vfrest_v(__m128i x)
{
    const __m128i e = _mm_and_si128(_mm_srli_epi32(x, 23), _mm_set1_epi32(0xFF));
    __m128i re = _mm_sub_epi32(_mm_set1_epi32(253), e);
    re = _mm_andnot_si128(_mm_cmpgt_epi32(e, _mm_set1_epi32(252)), re);
    re = _mm_blendv_epi8(re, _mm_set1_epi32(255), _mm_cmpeq_epi32(e, _mm_setzero_si128()));
    const __m128i idx = _mm_and_si128(_mm_srli_epi32(x, 18), _mm_set1_epi32(31));
    const __m128i fr = _mm_and_si128(_mm_i32gather_epi32((const int*)spu_frest_fraction_lut, idx, 4), _mm_set1_epi32(0x7FFFFF));
    return _mm_or_si128(_mm_and_si128(x, _mm_set1_epi32((int)0x80000000u)), _mm_or_si128(_mm_slli_epi32(re, 23), fr));
}
