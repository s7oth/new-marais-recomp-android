/* inFAMOUS 2: the BSP polygon clipper of the immediate-mode geometry job, natively.
 *
 * Ported (cpu agent, 2026-11-09) from ThiagoFraga761/infamous2-pc work/port/job220_native.c
 * (MIT, Copyright (c) 2026 the infamous2-recomp contributors; see the LICENSE note below),
 * written there for the US disc's module jobmod_d7096a8ffc1c_e60C0 (image 220). Our EU 1.04
 * module jobmod_9cb47b0cc0eb_e60c0 (image 216) has the same entry offset and the same
 * functions at 0x68D8 / 0x60A0 / 0x5A98 / 0x4A88 (the lift has all four; the BSP state
 * layout S+0x30/0x34/0x40/0x48/0x50/0x5C reads the same in our lifted 0x68D8). Game-derived:
 * lives in natives/spu of the port (published 2026-11-13), never in the engine.
 *
 * 0x68D8 pushes a list of polygons through a BSP tree in local store; 0x60A0 splits a
 * polygon list by a plane, 0x5A98 keeps only the positive side, 0x4A88 appends the planes
 * of a list as nodes. This replaces 0x68D8 and the three it calls: everything they store,
 * in the same places (the stack frames included), and the registers a caller can see as
 * they leave them (r0, r1, r80..r127; no caller reads r3). SPU single precision = host SSE
 * at MXCSR round-toward-zero + FTZ + DAZ (the SPU threads' own mode), every zero made +0;
 * an exponent-255 operand or an overflow abandons the run, which is undone (journal) and
 * the lifted code runs. Changes from the original: our image id, SPU_THREAD_LOCAL, the
 * compare/dump mode and the stats line left out, registration through the toolkit's
 * spu_native_register (runtime/spu/spu_channels.c).
 *
 * PS3_NATIVE_J220=0: off (the lifted code). PS3_SPU_NATIVE=0: every rewrite off. (jw, 2026-11-26)
 * PS3_J220_FAST=0|1: the reference port or the exact fast path (default 1; "the fast path" below); J220_CHECK,
 * J220_STATS, PS3_J220_CAPTURE: check / stats / capture modes (at j220_entry); natives/spu/bench: the offline bench.
 *
 * Thiago's LICENSE (MIT): Permission is hereby granted, free of charge, to any person
 * obtaining a copy of this software and associated documentation files (the "Software"),
 * to deal in the Software without restriction, including without limitation the rights to
 * use, copy, modify, merge, publish, distribute, sublicense, and/or sell copies of the
 * Software, and to permit persons to whom the Software is furnished to do so, subject to
 * the following conditions: The above copyright notice and this permission notice shall be
 * included in all copies or substantial portions of the Software. THE SOFTWARE IS PROVIDED
 * "AS IS", WITHOUT WARRANTY OF ANY KIND. */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <immintrin.h>

#include "spu_context.h"
#include "spu_helpers.h"

#if !defined(__aarch64__) && (!defined(__SSE4_1__) || !(defined(__FMA__) || SPU_X86_SIMD))
#error "job216_bsp_native.c needs SSE4.1 and FMA (the SPU sources' /arch:AVX2), or spu_helpers.h's x86-64-v2 forms"
#endif
#if !defined(__AVX2__)   /* (cpu-compat) the dword blend as SSE4.1's word blend: each mask bit doubled */
#define _mm_blend_epi32(a, b, m) _mm_blend_epi16((a), (b), (((m) & 1) ? 0x03 : 0) | (((m) & 2) ? 0x0C : 0) | \
                                                           (((m) & 4) ? 0x30 : 0) | (((m) & 8) ? 0xC0 : 0))
#endif
#if defined(__clang__)
#pragma STDC FP_CONTRACT OFF
#elif defined(__GNUC__)
#pragma GCC optimize("fp-contract=off")
#endif

#define J220_IMAGE 216   /* our image id of jobmod_9cb47b0cc0eb_e60c0 (Thiago: 220) */
#define J220_BSP   0x68D8u
#define LSQ        0x3FFF0u
#define CSR_FAST   0xFFC0u               /* RZ | FZ | DAZ, all exceptions masked */
#define NOINL      __attribute__((noinline))

typedef __m128i V;                       /* a quad: lane i = SPU word i */

/* Copy-on-first-write journal of local-store quads, to undo an abandoned run */
typedef struct {
    uint64_t bm[SPU_LS_SIZE / 16 / 64];
    uint32_t n;
    uint16_t list[SPU_LS_SIZE / 16];
    uint8_t save[SPU_LS_SIZE];
} Journal;

struct J2;
typedef struct {
    uint8_t* ls;
    Journal* j;
    int bad;                             /* abandon: 1 float, 2 layout, 3 runaway */
    struct J2* j2;                       /* (jw) the fast path's journal (PS3_J220_FAST) */
    uint32_t glo;                        /* (jw) the fast split's deferred stack slots start here (below) */
} B;

#define BSW _mm_setr_epi8(3, 2, 1, 0, 7, 6, 5, 4, 11, 10, 9, 8, 15, 14, 13, 12)
static inline V LQ(const B* b, uint32_t a) { return _mm_shuffle_epi8(_mm_loadu_si128((const __m128i*)(b->ls + (a & LSQ))), BSW); }
static inline void SQ(B* b, uint32_t a, V v)
{
    const uint32_t q = a & LSQ, i = q >> 4;
    Journal* j = b->j;
    if (!(j->bm[i >> 6] >> (i & 63) & 1)) {
        j->bm[i >> 6] |= 1ull << (i & 63);
        j->list[j->n++] = (uint16_t)i;
        memcpy(j->save + q, b->ls + q, 16);
    }
    _mm_storeu_si128((__m128i*)(b->ls + q), _mm_shuffle_epi8(v, BSW));
}
static void j_undo(Journal* j, uint8_t* ls)
{
    for (uint32_t k = j->n; k-- > 0;) {
        const uint32_t i = j->list[k];
        memcpy(ls + 16 * i, j->save + 16 * i, 16);
        j->bm[i >> 6] = 0;
    }
    j->n = 0;
}
static void j_clear(Journal* j)
{
    for (uint32_t k = 0; k < j->n; k++) j->bm[j->list[k] >> 6] = 0;
    j->n = 0;
}

#define W(v, i)      ((uint32_t)_mm_extract_epi32((v), (i)))
#define SETW(v, i, x) _mm_insert_epi32((v), (int)(x), (i))
#define ROT1(v)      _mm_shuffle_epi32((v), _MM_SHUFFLE(0, 3, 2, 1))   /* rotqbyi 4 */
#define ROT2(v)      _mm_shuffle_epi32((v), _MM_SHUFFLE(1, 0, 3, 2))   /* rotqbyi 8 */
#define ROT3(v)      _mm_shuffle_epi32((v), _MM_SHUFFLE(2, 1, 0, 3))   /* rotqbyi 12 */
#define SPLAT(v, i)  _mm_shuffle_epi32((v), _MM_SHUFFLE(i, i, i, i))
#define ADDI(v, k)   _mm_add_epi32((v), _mm_set1_epi32((int)(k)))
static inline V splat(uint32_t x) { return _mm_set1_epi32((int)x); }

/* replace word i of the quad at a (cwd + shufb + stqd) */
static inline void SW(B* b, uint32_t a, int i, uint32_t x)
{
    V q = LQ(b, a);
    switch (i) { case 0: q = SETW(q, 0, x); break; case 1: q = SETW(q, 1, x); break;
                 case 2: q = SETW(q, 2, x); break; default: q = SETW(q, 3, x); break; }
    SQ(b, a, q);
}

/* ------------------------------------------------------------------ SPU single precision */
#define FV(v) _mm_castsi128_ps(v)
#define IV(v) _mm_castps_si128(v)
/* The arithmetic is plain SSE: with MXCSR at CSR_FAST, x86 gives the SPU's
 * result unless an operand has exponent 255 (a number to the SPU, Inf or NaN
 * to x86) or the result overflows (the SPU goes on into exponent 255). Loads
 * that feed arithmetic are checked for exponent 255 (e255), and the run is
 * abandoned on the overflow flag (j220_bsp_run). A zero may come out -0,
 * which the SPU never gives: canon() where a sign could be seen. */
static inline __m128 fs(V x, V y) { return _mm_sub_ps(FV(x), FV(y)); }
static inline __m128 fm(V x, V y) { return _mm_mul_ps(FV(x), FV(y)); }
#if defined(__FMA__)
static inline __m128 fma_(V x, V y, V z) { return _mm_fmadd_ps(FV(x), FV(y), FV(z)); }
static inline __m128 fnms(V x, V y, V z) { return _mm_fnmadd_ps(FV(x), FV(y), FV(z)); }
#elif defined(__aarch64__)
#include <arm_neon.h>
static inline __m128 fma_(V x, V y, V z) {
    float32x4_t fx, fy, fz, fr;
    __m128 ax = FV(x), ay = FV(y), az = FV(z), ar;
    __builtin_memcpy(&fx, &ax, 16); __builtin_memcpy(&fy, &ay, 16); __builtin_memcpy(&fz, &az, 16);
    fr = vfmaq_f32(fz, fx, fy);
    __builtin_memcpy(&ar, &fr, 16);
    return ar;
}
static inline __m128 fnms(V x, V y, V z) {
    return fma_(_mm_xor_si128(x, _mm_set1_epi32((int)0x80000000u)), y, z);
}
#else
/* (cpu-compat, 2026-11-30) the x86-64-v2 module: spu_helpers.h's fused multiply-add in double, exact
 * under CSR_FAST (round toward zero, FTZ, DAZ), with the same overflow / invalid flags (cvtpd2ps
 * signals the overflow, Inf*0 is invalid in double too; an extra invalid for Inf*0 with a NaN addend only
 * abandons a run, and e255 operands are refused first); fnms = fma with x's sign flipped. */
static inline __m128 fma_(V x, V y, V z) { return spu__xfma_rz(FV(x), FV(y), FV(z)); }
static inline __m128 fnms(V x, V y, V z) {
    return spu__xfma_rz(FV(_mm_xor_si128(x, _mm_set1_epi32((int)0x80000000u))), FV(y), FV(z)); }
#endif
static inline V canon(__m128 r)
{
    const V v = IV(r);
    return _mm_andnot_si128(_mm_cmpeq_epi32(_mm_and_si128(v, splat(0x7F800000u)), _mm_setzero_si128()), v);
}
/* exponent 255 in a lane of lm */
static inline void e255(B* b, V v, int lm)
{
    const V e = _mm_cmpeq_epi32(_mm_and_si128(v, splat(0x7F800000u)), splat(0x7F800000u));
    if (__builtin_expect(_mm_movemask_ps(FV(e)) & lm, 0)) b->bad = 1;
}
#define XYZ 7
#define ALL 15
/* fcgt on two values that are results or constants (no exponent 0 but +0, no 255) */
static inline int fgt0(V x, V y) { return _mm_comigt_ss(FV(x), FV(y)); }
static inline V vabs(V x) { return _mm_and_si128(x, splat(0x7FFFFFFFu)); }
static inline V frest_fi(V x)
{
    u128 a, e; memcpy(&a, &x, 16);
    e = spu_frest(a);
    const u128 r = spu_fi(a, e);
    V o; memcpy(&o, &r, 16); return o;
}
/* cuflt(cfltu(x, 141), 123): x scaled to 32-bit fixed point and back */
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
static inline V vfix32(V x)
{
    return _mm_setr_epi32((int)fix32(W(x, 0)), (int)fix32(W(x, 1)), (int)fix32(W(x, 2)), (int)fix32(W(x, 3)));
}

/* (x*a + y*b) + z*c of two quads, as the SPU sums the products (lane 0; the
 * w lanes are left out, so they raise nothing) */
static inline V dot3(V x, V y)
{
    const __m128 p = fm(_mm_blend_epi32(x, _mm_setzero_si128(), 8), _mm_blend_epi32(y, _mm_setzero_si128(), 8));
    return IV(_mm_add_ss(_mm_add_ss(p, _mm_movehdup_ps(p)), _mm_movehl_ps(p, p)));
}
/* the plane's signed distance of v (lane 0); v's x, y, z checked */
static inline V pdist(B* b, V pl, V v, V dsp)
{
    e255(b, v, XYZ);
    return IV(_mm_sub_ss(FV(dot3(pl, v)), FV(dsp)));
}

/* ------------------------------------------------------------------ the four functions */
/* append entry quad e to the list at l (word 0 = count) */
static inline void l_append(B* b, uint32_t l, V e)
{
    const V h = LQ(b, l);
    const uint32_t c = W(h, 0);
    SQ(b, l, SETW(h, 0, c + 1));
    SQ(b, c * 16 + l + 16, e);
}

/* the bytes of a polygon of c vertices, lane-wise (the SPU takes c from the
 * polygon's header quad, whose other words go along in the other lanes) */
static inline V PSIZE(V c) { return ADDI(_mm_slli_epi32(ADDI(c, 2), 4), 32); }

/* copy n vertex-pointer quads */
static inline void qcopy(B* b, uint32_t dst, uint32_t src, int32_t n)
{
    for (int32_t k = 0; k < n; k++) SQ(b, dst + 16 * k, LQ(b, src + 16 * k));
}

/* Where the edges A -> C and B -> D cross the plane: the SPU computes the
 * four distances (C, A, D, B) in one quad, both parameters with one
 * reciprocal, and quantizes them to 32-bit fixed point (cfltu/cuflt). */
static inline void crossings(B* b, V pl, V A, V Bv, V C, V D, V* nv1, V* nv2)
{
    const V nx = SPLAT(pl, 0), ny = SPLAT(pl, 1), nz = SPLAT(pl, 2), dsp = SPLAT(pl, 3), one = splat(0x3F800000u);
    e255(b, A, ALL); e255(b, Bv, ALL); e255(b, C, ALL); e255(b, D, ALL);
    const V CA = IV(fs(C, A)), DB = IV(fs(D, Bv));
    const V X = _mm_setr_epi32((int)W(C, 0), (int)W(A, 0), (int)W(D, 0), (int)W(Bv, 0));
    const V Y = _mm_setr_epi32((int)W(C, 1), (int)W(A, 1), (int)W(D, 1), (int)W(Bv, 1));
    const V Z = _mm_setr_epi32((int)W(C, 2), (int)W(A, 2), (int)W(D, 2), (int)W(Bv, 2));
    const V dd = canon(fs(IV(fma_(Z, nz, IV(fma_(X, nx, IV(fm(Y, ny)))))), dsp));
    const V dr = ROT1(dd);
    /* lanes 1 and 3 are not used: 1.0 there, so they raise nothing */
    const V den = _mm_blend_epi32(canon(fs(dr, dd)), one, 0xA);
    const V e = frest_fi(den);
    e255(b, e, ALL);
    const V rcp = IV(fma_(IV(fnms(e, den, one)), e, e));
    const V t = vfix32(IV(fm(rcp, dr)));
    *nv1 = canon(fma_(SPLAT(t, 0), CA, A));
    *nv2 = canon(fma_(SPLAT(t, 2), DB, Bv));
}

/* 0x60A0 (both = 1: negative side to list ln, positive to lp) and 0x5A98
 * (both = 0: positive side only). sp, r1: 0x68D8's stack pointer and r1. */
static void split(B* b, int both, uint32_t S, V pl, uint32_t L, uint32_t ln, uint32_t lp, V r1)
{
    const uint32_t sp = W(r1, 0);
    SQ(b, sp - 0x50, r1);
    const int32_t cnt = (int32_t)W(LQ(b, L), 0);
    if (cnt <= 0) return;
    const V dsp = SPLAT(pl, 3);
    e255(b, pl, ALL);
    const V c99 = splat(0x3F7FBE76u), c01 = splat(0x3DCCCCCCu);
    uint32_t ea = L + 16;
    for (int32_t k = 0; k < cnt && !b->bad; k++, ea += 16) {
        const V E = LQ(b, ea);
        const uint32_t p = W(E, 0);
        if (p & 15) { b->bad = 2; return; }
        /* coplanar: parallel planes and vertex 0 within 0.1 */
        const V pp = LQ(b, p);
        const V v0 = LQ(b, W(LQ(b, p + 0x20), 0));
        e255(b, pp, XYZ);
        const V dn = dot3(pl, pp);
        const V d0 = pdist(b, pl, v0, dsp);
        if (fgt0(vabs(dn), c99) && fgt0(c01, vabs(d0))) {
            l_append(b, lp, E);
            if (both) l_append(b, ln, E);
            continue;
        }
        const int32_t n = (int32_t)W(LQ(b, p + 0x10), 1);
        if (n <= 0 || n > 4096) { b->bad = 2; return; }
        const uint32_t vb = p + 0x20;
        int32_t slot[3] = { -1, -1, -1 };
        int prev = fgt0(_mm_setzero_si128(), pdist(b, pl, LQ(b, W(LQ(b, vb + 16 * (n - 1)), 0)), dsp));
        int cur = prev;
        for (int32_t i = 0; i < n; i++) {
            cur = fgt0(_mm_setzero_si128(), pdist(b, pl, LQ(b, W(LQ(b, vb + 16 * i), 0)), dsp));
            slot[cur + (prev ^ 1)] = i;
            prev = cur;
        }
        SQ(b, sp - 0x30, splat((uint32_t)slot[0]));
        SQ(b, sp - 0x20, splat((uint32_t)slot[1]));
        SQ(b, sp - 0x10, splat((uint32_t)slot[2]));
        if (b->bad) return;
        const int32_t s0 = slot[0], s2 = slot[2];
        if (s0 < 0) {                                    /* all on one side */
            if (!cur) l_append(b, lp, E);
            else if (both) l_append(b, ln, E);
            continue;
        }
        /* the two crossing edges: A -> C enters the positive side at s0, B -> D leaves it at s2 */
        const int32_t a0 = (s0 + n - 1) % n, a2 = (s2 + n - 1) % n;
        const V sq = LQ(b, S + 0x50);
        const V t32 = ADDI(ROT3(sq), -32), t16 = ADDI(ROT3(sq), -16);
        if (W(t32, 0) & 15) { b->bad = 2; return; }
        SQ(b, S + 0x50, SETW(sq, 3, W(t32, 0)));
        const uint32_t ea0 = W(LQ(b, vb + 16 * a0), 0), ea2 = W(LQ(b, vb + 16 * a2), 0);
        const uint32_t ec = W(LQ(b, vb + 16 * s0), 0), ed = W(LQ(b, vb + 16 * s2), 0);
        const V A = LQ(b, ea0), Bv = LQ(b, ea2), C = LQ(b, ec), D = LQ(b, ed);
        V nv1, nv2;
        crossings(b, pl, A, Bv, C, D, &nv1, &nv2);
        if (b->bad) return;
        SQ(b, W(t32, 0), nv1);
        SQ(b, W(t16, 0), nv2);
        V P1, P2 = _mm_setzero_si128();
        if (s2 > s0) {                                   /* positive run s0..s2-1 */
            const int32_t c1 = s2 - s0;
            P1 = ADDI(t32, -(32 + 16 * (c1 + 2)));
            const uint32_t q1 = W(P1, 0);
            const V h = LQ(b, p + 0x10);
            SQ(b, S + 0x50, SETW(LQ(b, S + 0x50), 3, q1));
            SW(b, q1 + 0x10, 0, W(h, 0));
            SW(b, q1 + 0x10, 1, (uint32_t)(c1 + 2));
            qcopy(b, q1 + 0x20, vb + 16 * s0, c1);
            SQ(b, q1 + 16 * c1 + 0x30, t32);
            SQ(b, q1 + 16 * c1 + 0x20, t16);
            if (both) {                                  /* negative: 0..s0-1, new1, new2, s2..n-1 */
                const int32_t c2 = n - c1;
                const V h2 = LQ(b, p + 0x10), sq3 = LQ(b, S + 0x50);
                P2 = _mm_sub_epi32(ROT3(sq3), PSIZE(ADDI(ROT1(h2), -c1)));
                const uint32_t q2 = W(P2, 0);
                SQ(b, S + 0x50, SETW(sq3, 3, q2));
                SW(b, q2 + 0x10, 0, W(h2, 0));
                SW(b, q2 + 0x10, 1, (uint32_t)(c2 + 2));
                qcopy(b, q2 + 0x20, vb, s0);
                qcopy(b, q2 + 0x20 + 16 * (s0 + 2), vb + 16 * s2, n - s2);
                SQ(b, q2 + 16 * s0 + 0x30, t16);
                SQ(b, q2 + 16 * s0 + 0x20, t32);
            }
        } else {                                         /* positive run s0..n-1, 0..s2-1 */
            const int32_t c1 = n - (s0 - s2);
            const V h = LQ(b, p + 0x10);
            P1 = _mm_sub_epi32(t32, PSIZE(ADDI(ROT1(h), -(s0 - s2))));
            const uint32_t q1 = W(P1, 0);
            SQ(b, S + 0x50, SETW(LQ(b, S + 0x50), 3, q1));
            SW(b, q1 + 0x10, 0, W(h, 0));
            SW(b, q1 + 0x10, 1, (uint32_t)(c1 + 2));
            qcopy(b, q1 + 0x20, vb, s2);
            qcopy(b, q1 + 0x20 + 16 * (s2 + 2), vb + 16 * s0, n - s0);
            if (both) {
                SQ(b, q1 + 16 * s2 + 0x30, t32);
                SQ(b, q1 + 16 * s2 + 0x20, t16);
                const int32_t c2 = s0 - s2;              /* negative: s2..s0-1, new1, new2 */
                const V sq3 = LQ(b, S + 0x50), h2 = LQ(b, p + 0x10);
                P2 = ADDI(ROT3(sq3), -(32 + 16 * (c2 + 2)));
                const uint32_t q2 = W(P2, 0);
                SQ(b, S + 0x50, SETW(sq3, 3, q2));
                SW(b, q2 + 0x10, 0, W(h2, 0));
                SW(b, q2 + 0x10, 1, (uint32_t)(c2 + 2));
                qcopy(b, q2 + 0x20, vb + 16 * s2, c2);
                SQ(b, q2 + 16 * c2 + 0x30, t16);
                SQ(b, q2 + 16 * c2 + 0x20, t32);
            } else {
                SQ(b, q1 + 16 * s2 + 0x20, t16);
                SQ(b, q1 + 16 * s2 + 0x30, t32);
            }
        }
        SQ(b, W(P1, 0), LQ(b, p));
        l_append(b, lp, P1);
        if (both) {
            SQ(b, W(P2, 0), LQ(b, p));
            l_append(b, ln, P2);
        }
    }
}

/* 0x4A88: the planes of list l as nodes, last entry first; word 0 of each
 * node's second quad is 0 for the last one. 0: the table is full (the
 * overflow flag is set) */
static int add_nodes(B* b, uint32_t S, uint32_t l)
{
    int32_t i = (int32_t)W(LQ(b, l), 0) - 1;
    if (i < 0) return 1;
    const uint32_t base = W(LQ(b, S + 0x30), 1);
    if (base & 15) { b->bad = 2; return 0; }
    for (;; i--) {
        const uint32_t cap = W(LQ(b, S + 0x40), 1);
        const V s30 = LQ(b, S + 0x30);
        const V e = LQ(b, l + 16 + 16 * (uint32_t)i);
        if (!((int32_t)cap > (int32_t)W(s30, 2))) {        /* full: the overflow flag, byte 0 of S+0x30 */
            const V q = LQ(b, S + 0x30);
            SQ(b, S + 0x30, SETW(q, 0, (W(q, 0) & 0x00FFFFFFu) | 0x01000000u));
            return 0;
        }
        const uint32_t c = W(s30, 2);
        SQ(b, S + 0x30, SETW(s30, 2, c + 1));
        const uint32_t rec = c * 32 + base;
        SQ(b, rec, LQ(b, W(e, 0)));
        SW(b, rec + 0x10, 0, i != 0);
        SW(b, rec + 0x10, 1, 0);
        if (i == 0) return 1;
    }
}

/* 0x68D8 */
static NOINL void bsp(B* b, const u128* g)
{
    V r[128];
    memcpy(r, g, sizeof r);
    const uint32_t sp = W(r[1], 0);
    const uint32_t S = W(r[3], 0);
    SQ(b, sp - 0x30, r[82]); SQ(b, sp + 0x10, r[0]); SQ(b, sp - 0x10, r[80]); SQ(b, sp - 0x20, r[81]);
    SQ(b, sp - 0x40, r[83]); SQ(b, sp - 0x50, r[84]); SQ(b, sp - 0x60, r[85]); SQ(b, sp - 0x70, r[86]);
    SQ(b, sp - 0x80, r[87]); SQ(b, sp - 0xA0, r[1]);
    const V r1 = ADDI(r[1], -160);
    if (S & 15) { b->bad = 2; return; }
    V N = r[4], L = r[5];
    if (!W(N, 0)) return;
    unsigned steps = 0;
    while (!(W(LQ(b, S + 0x30), 0) >> 24)) {             /* until the overflow flag */
        if (++steps > 1u << 20) { b->bad = 3; return; }
        const uint32_t n = W(N, 0);
        if (n & 15) { b->bad = 2; return; }
        /* the positive-side list */
        const V lh = LQ(b, W(L, 0)), s50 = LQ(b, S + 0x50);
        const V Lp = _mm_sub_epi32(ROT3(s50), ADDI(_mm_slli_epi32(lh, 4), 16));
        SQ(b, S + 0x50, SETW(s50, 3, W(Lp, 0)));
        if (W(Lp, 0) & 15) { b->bad = 2; return; }
        SW(b, W(Lp, 0), 0, 0);
        const V kids = LQ(b, n + 0x10);
        if (!W(kids, 0)) {
            split(b, 0, S, LQ(b, n), W(L, 0), 0, W(Lp, 0), r1);
        } else {
            const V lh2 = LQ(b, W(L, 0)), s50b = LQ(b, S + 0x50);
            const V Ln = _mm_sub_epi32(Lp, ADDI(_mm_slli_epi32(lh2, 4), 16));
            SQ(b, S + 0x50, SETW(s50b, 3, W(Ln, 0)));
            if (W(Ln, 0) & 15) { b->bad = 2; return; }
            SW(b, W(Ln, 0), 0, 0);
            split(b, 1, S, LQ(b, n), W(L, 0), W(Ln, 0), W(Lp, 0), r1);
            if (b->bad) return;
            if ((int32_t)W(LQ(b, W(Ln, 0)), 0) > 0) {   /* push (child 0, negative list) */
                const V s40 = LQ(b, S + 0x40);
                const uint32_t c = W(s40, 3);
                SQ(b, S + 0x40, SETW(s40, 3, c + 1));
                const uint32_t rec = c * 32 + W(s40, 2);
                SQ(b, rec + 0x10, Ln);
                const V k = LQ(b, n + 0x10);
                const V z = _mm_cmpeq_epi32(k, _mm_setzero_si128());
                SQ(b, rec, _mm_andnot_si128(z, _mm_add_epi32(N, _mm_slli_epi32(k, 5))));
            }
        }
        if (b->bad) return;
        V next = _mm_setzero_si128();
        if ((int32_t)W(LQ(b, W(Lp, 0)), 0) > 0) {
            const V k = LQ(b, n + 0x10);
            if (!W(k, 1)) {                              /* no child 1: the list becomes nodes */
                const uint32_t before = W(LQ(b, S + 0x30), 2);
                if (add_nodes(b, S, W(Lp, 0))) {          /* the node now links to them */
                    const uint32_t base = W(LQ(b, S + 0x30), 1);
                    const V k2 = LQ(b, n + 0x10);
                    SQ(b, n + 0x10, SETW(k2, 1, before - (uint32_t)((int32_t)(n - base) >> 5)));
                }
            } else {
                next = _mm_add_epi32(N, _mm_slli_epi32(ROT1(k), 5));
                if (W(next, 0)) { N = next; L = Lp; continue; }
            }
        }
        /* pop, or stop */
        const V s40 = LQ(b, S + 0x40);
        if ((int32_t)W(s40, 3) > 0) {
            const uint32_t c = W(s40, 3);
            SQ(b, S + 0x40, SETW(s40, 3, c - 1));
            const uint32_t rec = c * 32 + W(s40, 2);
            L = LQ(b, rec - 0x10);
            N = LQ(b, rec - 0x20);
        } else N = next;
        if (!W(N, 0)) return;
    }
}

/* ------------------------------------------------------------------ (jw) the fast path
 * PS3_J220_FAST=1 (default; 0 = the reference above). The same function: every load and store of the reference,
 * in the same order and with the same values, with three exceptions that leave the final LS identical (below);
 * the float operations are the reference's, in its order (the same SSE ops, so the same results and MXCSR flags).
 * Cheaper by: (1) a word the reference extracts from a loaded quad (W(LQ(a), k)) is one big-endian 32-bit load
 * (the pointer chases polygon -> vertex pointer -> vertex get shorter); a word stored into a quad (SW, and the
 * SETW + SQ of a quad just loaded) is a 32-bit store; (2) the undo journal keeps the old quads in first-write
 * order (a sequential array; the reference's copy at the quad's own offset touched a second 256 KB per thread);
 * (3) split's vertex classification takes 4 vertices per step (the same products and sums per vertex, so the same
 * signs; the slots then come from the sign masks) for polygons of up to 64 vertices; (4) split's stack slots
 * sp-0x30/-0x20/-0x10 (the reference stores them for every polygon that is not coplanar; each store overwrites
 * the last) are stored once, at split's end, with the last polygon's values. (4) is exact unless split reads or
 * writes those slots itself, which a well-formed state never does (the polygons and lists are below S+0x50's
 * allocation top, far from the stack); every LS access of the fast path checks it (b->glo) and abandons the run
 * if so (the lifted function then runs: exact either way). Measured (work/maps/job-waits.md §3, §5): exact on 350
 * captured calls offline and 600,001 calls in game (J220_CHECK=1); 5.4-5.5% fewer TSC ticks a call in game at m08 and
 * m07 (the clipper is bound by its per-polygon load chains and mispredicts, which this does not remove); fps neutral.
 * (round 2) + crossings' scalar helpers as vector code (fcrossings, below): in game -9.5% a call at m08 / -5.5% at
 * m07 against the reference, m08 fps / 1% low +2.6% / +2.7% (3 clean A/B pairs); J220_CHECK 600,001 calls, 0 differ. */
typedef struct J2 {
    uint64_t bm[SPU_LS_SIZE / 16 / 64];
    uint32_t n;
    uint16_t list[SPU_LS_SIZE / 16];
    V save[SPU_LS_SIZE / 16];            /* the old quads, in first-write order */
} J2;
#define NOGUARD 0x80000000u              /* b->glo outside split: (q - glo) is never < 0x30 */
static inline void fg(B* b, uint32_t q) { if (__builtin_expect(q - b->glo < 0x30u, 0)) b->bad = 2; }
static inline V FLQ(B* b, uint32_t a) { const uint32_t q = a & LSQ; fg(b, q); return _mm_shuffle_epi8(_mm_loadu_si128((const __m128i*)(b->ls + q)), BSW); }
/* word k of the quad at a: W(LQ(b, a), k) */
static inline uint32_t FW(B* b, uint32_t a, int k)
{
    const uint32_t q = a & LSQ; fg(b, q);
    uint32_t x; memcpy(&x, b->ls + q + 4 * k, 4); return __builtin_bswap32(x);
}
static inline void fj(B* b, uint32_t q)
{
    fg(b, q);
    J2* j = b->j2;
    const uint32_t i = q >> 4;
    uint64_t* w = &j->bm[i >> 6];
    const uint64_t bit = 1ull << (i & 63);
    if (!(*w & bit)) {
        *w |= bit;
        j->save[j->n] = _mm_loadu_si128((const __m128i*)(b->ls + q));
        j->list[j->n++] = (uint16_t)i;
    }
}
static inline void FSQ(B* b, uint32_t a, V v) { const uint32_t q = a & LSQ; fj(b, q); _mm_storeu_si128((__m128i*)(b->ls + q), _mm_shuffle_epi8(v, BSW)); }
/* word k of the quad at a := x: SW(b, a, k, x), and SQ(b, a, SETW(LQ(b, a), k, x)) */
static inline void FSW(B* b, uint32_t a, int k, uint32_t x)
{
    const uint32_t q = a & LSQ; fj(b, q);
    const uint32_t y = __builtin_bswap32(x); memcpy(b->ls + q + 4 * k, &y, 4);
}
static void j2_undo(J2* j, uint8_t* ls)
{
    for (uint32_t k = j->n; k-- > 0;) _mm_storeu_si128((__m128i*)(ls + 16u * j->list[k]), j->save[k]);
    memset(j->bm, 0, sizeof j->bm);
    j->n = 0;
}
static void j2_clear(J2* j)
{
    if (j->n > 128) memset(j->bm, 0, sizeof j->bm);
    else for (uint32_t k = 0; k < j->n; k++) j->bm[j->list[k] >> 6] = 0;
    j->n = 0;
}
static inline void fl_append(B* b, uint32_t l, V e)
{
    const uint32_t c = FW(b, l, 0);
    FSW(b, l, 0, c + 1);
    FSQ(b, c * 16 + l + 16, e);
}
static inline void fqcopy(B* b, uint32_t dst, uint32_t src, int32_t n)
{
    for (int32_t k = 0; k < n; k++) {
        const uint32_t s = (src + 16 * k) & LSQ, d = (dst + 16 * k) & LSQ;
        fg(b, s);
        const __m128i raw = _mm_loadu_si128((const __m128i*)(b->ls + s));
        fj(b, d);
        _mm_storeu_si128((__m128i*)(b->ls + d), raw);
    }
}
/* (jw, round 2) crossings' two per-lane scalar helpers as vector code (crossings was 19% of the clipper in the
 * offline bench's line profile). Both compared with the scalar ones on all 2^32 inputs, 0 differ (scratchpad vtest.c). */
/* fix32: cuflt(cfltu(x, 141), 123) = 0 for a negative x or an exponent below 95, 0x3F7FFFFF for an exponent of 127
 * or more, else x with its low (118 - e) fraction bits cleared (e >= 118: x itself) */
static inline V vfix32_v(V x)
{
    const V e = _mm_and_si128(_mm_srli_epi32(x, 23), splat(0xFF));
    const V cnt = _mm_max_epi32(_mm_sub_epi32(splat(118), e), _mm_setzero_si128());
    V r = _mm_and_si128(x, _mm_sllv_epi32(splat(0xFFFFFFFFu), cnt));
    r = _mm_blendv_epi8(r, splat(0x3F7FFFFFu), _mm_cmpgt_epi32(e, splat(126)));
    const V zero = _mm_or_si128(_mm_srai_epi32(x, 31), _mm_cmpgt_epi32(splat(95), e));
    return _mm_andnot_si128(zero, r);
}
/* spu_frest: sign | (exponent 0 -> 255, >= 253 -> 0, else 253 - exponent) << 23 | the hardware table's fraction */
static inline V vfrest_v(V x)
{
    const V e = _mm_and_si128(_mm_srli_epi32(x, 23), splat(0xFF));
    V re = _mm_andnot_si128(_mm_cmpgt_epi32(e, splat(252)), _mm_sub_epi32(splat(253), e));
    re = _mm_blendv_epi8(re, splat(255), _mm_cmpeq_epi32(e, _mm_setzero_si128()));
    const V idx = _mm_and_si128(_mm_srli_epi32(x, 18), splat(31));
    const V fr = _mm_and_si128(_mm_i32gather_epi32((const int*)spu_frest_fraction_lut, idx, 4), splat(0x7FFFFF));
    return _mm_or_si128(_mm_and_si128(x, splat(0x80000000u)), _mm_or_si128(_mm_slli_epi32(re, 23), fr));
}
/* crossings with those two: the same operations in the same order otherwise */
static inline void fcrossings(B* b, V pl, V A, V Bv, V C, V D, V* nv1, V* nv2)
{
    const V nx = SPLAT(pl, 0), ny = SPLAT(pl, 1), nz = SPLAT(pl, 2), dsp = SPLAT(pl, 3), one = splat(0x3F800000u);
    e255(b, A, ALL); e255(b, Bv, ALL); e255(b, C, ALL); e255(b, D, ALL);
    const V CA = IV(fs(C, A)), DB = IV(fs(D, Bv));
    const V X = _mm_setr_epi32((int)W(C, 0), (int)W(A, 0), (int)W(D, 0), (int)W(Bv, 0));
    const V Y = _mm_setr_epi32((int)W(C, 1), (int)W(A, 1), (int)W(D, 1), (int)W(Bv, 1));
    const V Z = _mm_setr_epi32((int)W(C, 2), (int)W(A, 2), (int)W(D, 2), (int)W(Bv, 2));
    const V dd = canon(fs(IV(fma_(Z, nz, IV(fma_(X, nx, IV(fm(Y, ny)))))), dsp));
    const V dr = ROT1(dd);
    const V den = _mm_blend_epi32(canon(fs(dr, dd)), one, 0xA);
    V e;
    { u128 a, es; memcpy(&a, &den, 16); const V ev = vfrest_v(den); memcpy(&es, &ev, 16);
      const u128 r = spu_fi(a, es); memcpy(&e, &r, 16); }
    e255(b, e, ALL);
    const V rcp = IV(fma_(IV(fnms(e, den, one)), e, e));
    const V t = vfix32_v(IV(fm(rcp, dr)));
    *nv1 = canon(fma_(SPLAT(t, 0), CA, A));
    *nv2 = canon(fma_(SPLAT(t, 2), DB, Bv));
}
/* the signs of the plane distances of vertices i..i+3 of the polygon at vb (lanes past n repeat vertex 0, whose
 * distance is computed anyway: no other values, no other flags); bit k = vertex i+k is on the negative side */
static inline int fsigns4(B* b, uint32_t vb, int32_t i, int32_t n, V pl, V dsp)
{
    V q[4];
    for (int k = 0; k < 4; k++) q[k] = FLQ(b, FW(b, vb + 16 * (i + k < n ? i + k : 0), 0));
    __m128 r0 = FV(q[0]), r1 = FV(q[1]), r2 = FV(q[2]), r3 = FV(q[3]);
    _MM_TRANSPOSE4_PS(r0, r1, r2, r3);           /* r0 = the x of the four, r1 = y, r2 = z */
    e255(b, IV(r0), ALL); e255(b, IV(r1), ALL); e255(b, IV(r2), ALL);
    /* dot3 per lane: (x*a + y*b) + z*c, then minus the plane's d (pdist) */
    const __m128 d = _mm_sub_ps(_mm_add_ps(_mm_add_ps(_mm_mul_ps(r0, FV(SPLAT(pl, 0))), _mm_mul_ps(r1, FV(SPLAT(pl, 1)))),
                                           _mm_mul_ps(r2, FV(SPLAT(pl, 2)))), FV(dsp));
    return _mm_movemask_ps(_mm_cmplt_ps(d, _mm_setzero_ps()));   /* fgt0(0, d): 0 > d (COMISS and CMPLTPS both signal on NaN) */
}

static void fsplit(B* b, int both, uint32_t S, V pl, uint32_t L, uint32_t ln, uint32_t lp, V r1)
{
    const uint32_t sp = W(r1, 0);
    FSQ(b, sp - 0x50, r1);
    const int32_t cnt = (int32_t)FW(b, L, 0);
    if (cnt <= 0) return;
    const V dsp = SPLAT(pl, 3);
    e255(b, pl, ALL);
    const V c99 = splat(0x3F7FBE76u), c01 = splat(0x3DCCCCCCu);
    int32_t ls0 = 0, ls1 = 0, ls2 = 0, wrote = 0;   /* the stack slots, stored at the end (4) */
    b->glo = (sp - 0x30) & LSQ;
    uint32_t ea = L + 16;
    for (int32_t k = 0; k < cnt && !b->bad; k++, ea += 16) {
        const V E = FLQ(b, ea);
        const uint32_t p = FW(b, ea, 0);
        if (p & 15) { b->bad = 2; break; }
        /* coplanar: parallel planes and vertex 0 within 0.1 */
        const V pp = FLQ(b, p);
        const V v0 = FLQ(b, FW(b, p + 0x20, 0));
        e255(b, pp, XYZ);
        const V dn = dot3(pl, pp);
        const V d0 = pdist(b, pl, v0, dsp);
        if (fgt0(vabs(dn), c99) && fgt0(c01, vabs(d0))) {
            fl_append(b, lp, E);
            if (both) fl_append(b, ln, E);
            continue;
        }
        const int32_t n = (int32_t)FW(b, p + 0x10, 1);
        if (n <= 0 || n > 4096) { b->bad = 2; break; }
        const uint32_t vb = p + 0x20;
        int32_t slot[3] = { -1, -1, -1 };
        int cur;
        if (n <= 64) {
            uint64_t m = 0;
            for (int32_t i = 0; i < n; i += 4) m |= (uint64_t)fsigns4(b, vb, i, n, pl, dsp) << i;
            const uint64_t all = n == 64 ? ~0ull : (1ull << n) - 1;
            m &= all;
            cur = (int)(m >> (n - 1) & 1);
            const uint64_t pm = ((m << 1) | (uint64_t)cur) & all;   /* prev of vertex i: vertex i-1 (0: the last) */
            const uint64_t k0 = ~m & pm & all, k1 = ~(m ^ pm) & all, k2 = m & ~pm & all;   /* slot cur + (prev ^ 1) */
            if (k0) slot[0] = 63 - __builtin_clzll(k0);
            if (k1) slot[1] = 63 - __builtin_clzll(k1);
            if (k2) slot[2] = 63 - __builtin_clzll(k2);
        } else {
            int prev = fgt0(_mm_setzero_si128(), pdist(b, pl, FLQ(b, FW(b, vb + 16 * (n - 1), 0)), dsp));
            cur = prev;
            for (int32_t i = 0; i < n; i++) {
                cur = fgt0(_mm_setzero_si128(), pdist(b, pl, FLQ(b, FW(b, vb + 16 * i, 0)), dsp));
                slot[cur + (prev ^ 1)] = i;
                prev = cur;
            }
        }
        ls0 = slot[0]; ls1 = slot[1]; ls2 = slot[2]; wrote = 1;
        if (b->bad) break;
        const int32_t s0 = slot[0], s2 = slot[2];
        if (s0 < 0) {                                    /* all on one side */
            if (!cur) fl_append(b, lp, E);
            else if (both) fl_append(b, ln, E);
            continue;
        }
        const int32_t a0 = (s0 + n - 1) % n, a2 = (s2 + n - 1) % n;
        const V sq = FLQ(b, S + 0x50);
        const V t32 = ADDI(ROT3(sq), -32), t16 = ADDI(ROT3(sq), -16);
        if (W(t32, 0) & 15) { b->bad = 2; break; }
        FSW(b, S + 0x50, 3, W(t32, 0));
        const uint32_t ea0 = FW(b, vb + 16 * a0, 0), ea2 = FW(b, vb + 16 * a2, 0);
        const uint32_t ec = FW(b, vb + 16 * s0, 0), ed = FW(b, vb + 16 * s2, 0);
        const V A = FLQ(b, ea0), Bv = FLQ(b, ea2), C = FLQ(b, ec), D = FLQ(b, ed);
        V nv1, nv2;
        fcrossings(b, pl, A, Bv, C, D, &nv1, &nv2);
        if (b->bad) break;
        FSQ(b, W(t32, 0), nv1);
        FSQ(b, W(t16, 0), nv2);
        V P1, P2 = _mm_setzero_si128();
        if (s2 > s0) {                                   /* positive run s0..s2-1 */
            const int32_t c1 = s2 - s0;
            P1 = ADDI(t32, -(32 + 16 * (c1 + 2)));
            const uint32_t q1 = W(P1, 0);
            const uint32_t h0 = FW(b, p + 0x10, 0);
            FSW(b, S + 0x50, 3, q1);
            FSW(b, q1 + 0x10, 0, h0);
            FSW(b, q1 + 0x10, 1, (uint32_t)(c1 + 2));
            fqcopy(b, q1 + 0x20, vb + 16 * s0, c1);
            FSQ(b, q1 + 16 * c1 + 0x30, t32);
            FSQ(b, q1 + 16 * c1 + 0x20, t16);
            if (both) {                                  /* negative: 0..s0-1, new1, new2, s2..n-1 */
                const int32_t c2 = n - c1;
                const V h2 = FLQ(b, p + 0x10), sq3 = FLQ(b, S + 0x50);
                P2 = _mm_sub_epi32(ROT3(sq3), PSIZE(ADDI(ROT1(h2), -c1)));
                const uint32_t q2 = W(P2, 0);
                FSW(b, S + 0x50, 3, q2);
                FSW(b, q2 + 0x10, 0, W(h2, 0));
                FSW(b, q2 + 0x10, 1, (uint32_t)(c2 + 2));
                fqcopy(b, q2 + 0x20, vb, s0);
                fqcopy(b, q2 + 0x20 + 16 * (s0 + 2), vb + 16 * s2, n - s2);
                FSQ(b, q2 + 16 * s0 + 0x30, t16);
                FSQ(b, q2 + 16 * s0 + 0x20, t32);
            }
        } else {                                         /* positive run s0..n-1, 0..s2-1 */
            const int32_t c1 = n - (s0 - s2);
            const V h = FLQ(b, p + 0x10);
            P1 = _mm_sub_epi32(t32, PSIZE(ADDI(ROT1(h), -(s0 - s2))));
            const uint32_t q1 = W(P1, 0);
            FSW(b, S + 0x50, 3, q1);
            FSW(b, q1 + 0x10, 0, W(h, 0));
            FSW(b, q1 + 0x10, 1, (uint32_t)(c1 + 2));
            fqcopy(b, q1 + 0x20, vb, s2);
            fqcopy(b, q1 + 0x20 + 16 * (s2 + 2), vb + 16 * s0, n - s0);
            if (both) {
                FSQ(b, q1 + 16 * s2 + 0x30, t32);
                FSQ(b, q1 + 16 * s2 + 0x20, t16);
                const int32_t c2 = s0 - s2;              /* negative: s2..s0-1, new1, new2 */
                const V sq3 = FLQ(b, S + 0x50), h2 = FLQ(b, p + 0x10);
                P2 = ADDI(ROT3(sq3), -(32 + 16 * (c2 + 2)));
                const uint32_t q2 = W(P2, 0);
                FSW(b, S + 0x50, 3, q2);
                FSW(b, q2 + 0x10, 0, W(h2, 0));
                FSW(b, q2 + 0x10, 1, (uint32_t)(c2 + 2));
                fqcopy(b, q2 + 0x20, vb + 16 * s2, c2);
                FSQ(b, q2 + 16 * c2 + 0x30, t16);
                FSQ(b, q2 + 16 * c2 + 0x20, t32);
            } else {
                FSQ(b, q1 + 16 * s2 + 0x20, t16);
                FSQ(b, q1 + 16 * s2 + 0x30, t32);
            }
        }
        FSQ(b, W(P1, 0), FLQ(b, p));
        fl_append(b, lp, P1);
        if (both) {
            FSQ(b, W(P2, 0), FLQ(b, p));
            fl_append(b, ln, P2);
        }
    }
    b->glo = NOGUARD;
    if (wrote && !b->bad) {
        FSQ(b, sp - 0x30, splat((uint32_t)ls0));
        FSQ(b, sp - 0x20, splat((uint32_t)ls1));
        FSQ(b, sp - 0x10, splat((uint32_t)ls2));
    }
}

static int fadd_nodes(B* b, uint32_t S, uint32_t l)
{
    int32_t i = (int32_t)FW(b, l, 0) - 1;
    if (i < 0) return 1;
    const uint32_t base = FW(b, S + 0x30, 1);
    if (base & 15) { b->bad = 2; return 0; }
    for (;; i--) {
        const uint32_t cap = FW(b, S + 0x40, 1);
        const uint32_t c = FW(b, S + 0x30, 2);
        const uint32_t e0 = FW(b, l + 16 + 16 * (uint32_t)i, 0);
        if (!((int32_t)cap > (int32_t)c)) {               /* full: the overflow flag, byte 0 of S+0x30 */
            FSW(b, S + 0x30, 0, (FW(b, S + 0x30, 0) & 0x00FFFFFFu) | 0x01000000u);
            return 0;
        }
        FSW(b, S + 0x30, 2, c + 1);
        const uint32_t rec = c * 32 + base;
        FSQ(b, rec, FLQ(b, e0));
        FSW(b, rec + 0x10, 0, i != 0);
        FSW(b, rec + 0x10, 1, 0);
        if (i == 0) return 1;
    }
}

static NOINL void fbsp(B* b, const u128* g)
{
    V r[128];
    memcpy(r, g, sizeof r);
    const uint32_t sp = W(r[1], 0);
    const uint32_t S = W(r[3], 0);
    FSQ(b, sp - 0x30, r[82]); FSQ(b, sp + 0x10, r[0]); FSQ(b, sp - 0x10, r[80]); FSQ(b, sp - 0x20, r[81]);
    FSQ(b, sp - 0x40, r[83]); FSQ(b, sp - 0x50, r[84]); FSQ(b, sp - 0x60, r[85]); FSQ(b, sp - 0x70, r[86]);
    FSQ(b, sp - 0x80, r[87]); FSQ(b, sp - 0xA0, r[1]);
    const V r1 = ADDI(r[1], -160);
    if (S & 15) { b->bad = 2; return; }
    V N = r[4], L = r[5];
    if (!W(N, 0)) return;
    unsigned steps = 0;
    while (!(FW(b, S + 0x30, 0) >> 24)) {               /* until the overflow flag */
        if (++steps > 1u << 20) { b->bad = 3; return; }
        const uint32_t n = W(N, 0);
        if (n & 15) { b->bad = 2; return; }
        /* the positive-side list */
        const V lh = FLQ(b, W(L, 0)), s50 = FLQ(b, S + 0x50);
        const V Lp = _mm_sub_epi32(ROT3(s50), ADDI(_mm_slli_epi32(lh, 4), 16));
        FSW(b, S + 0x50, 3, W(Lp, 0));
        if (W(Lp, 0) & 15) { b->bad = 2; return; }
        FSW(b, W(Lp, 0), 0, 0);
        if (!FW(b, n + 0x10, 0)) {
            fsplit(b, 0, S, FLQ(b, n), W(L, 0), 0, W(Lp, 0), r1);
        } else {
            const V lh2 = FLQ(b, W(L, 0));
            const V Ln = _mm_sub_epi32(Lp, ADDI(_mm_slli_epi32(lh2, 4), 16));
            FSW(b, S + 0x50, 3, W(Ln, 0));
            if (W(Ln, 0) & 15) { b->bad = 2; return; }
            FSW(b, W(Ln, 0), 0, 0);
            fsplit(b, 1, S, FLQ(b, n), W(L, 0), W(Ln, 0), W(Lp, 0), r1);
            if (b->bad) return;
            if ((int32_t)FW(b, W(Ln, 0), 0) > 0) {        /* push (child 0, negative list) */
                const V s40 = FLQ(b, S + 0x40);
                const uint32_t c = W(s40, 3);
                FSW(b, S + 0x40, 3, c + 1);
                const uint32_t rec = c * 32 + W(s40, 2);
                FSQ(b, rec + 0x10, Ln);
                const V k = FLQ(b, n + 0x10);
                const V z = _mm_cmpeq_epi32(k, _mm_setzero_si128());
                FSQ(b, rec, _mm_andnot_si128(z, _mm_add_epi32(N, _mm_slli_epi32(k, 5))));
            }
        }
        if (b->bad) return;
        V next = _mm_setzero_si128();
        if ((int32_t)FW(b, W(Lp, 0), 0) > 0) {
            const V k = FLQ(b, n + 0x10);
            if (!W(k, 1)) {                              /* no child 1: the list becomes nodes */
                const uint32_t before = FW(b, S + 0x30, 2);
                if (fadd_nodes(b, S, W(Lp, 0))) {          /* the node now links to them */
                    const uint32_t base = FW(b, S + 0x30, 1);
                    FSW(b, n + 0x10, 1, before - (uint32_t)((int32_t)(n - base) >> 5));
                }
            } else {
                next = _mm_add_epi32(N, _mm_slli_epi32(ROT1(k), 5));
                if (W(next, 0)) { N = next; L = Lp; continue; }
            }
        }
        /* pop, or stop */
        const V s40 = FLQ(b, S + 0x40);
        if ((int32_t)W(s40, 3) > 0) {
            const uint32_t c = W(s40, 3);
            FSW(b, S + 0x40, 3, c - 1);
            const uint32_t rec = c * 32 + W(s40, 2);
            L = FLQ(b, rec - 0x10);
            N = FLQ(b, rec - 0x20);
        } else N = next;
        if (!W(N, 0)) return;
    }
}

/* Run 0x68D8 on (gpr, ls). 1: done, the state is the function's result; 0:
 * nothing changed (the lifted function must run). */
static SPU_THREAD_LOCAL Journal* t_j;
static SPU_THREAD_LOCAL J2* t_j2;
static SPU_THREAD_LOCAL int t_why;
int g_j220_fast = 1;                    /* (jw) PS3_J220_FAST (read at the first call; the offline bench sets it) */
static int bsp_run(u128* gpr, uint8_t* ls, int fast)
{
    if (fast) { if (!t_j2) { t_j2 = (J2*)calloc(1, sizeof *t_j2); if (!t_j2) return 0; } }
    else if (!t_j) { t_j = (Journal*)calloc(1, sizeof *t_j); if (!t_j) return 0; }
    B b = { ls, t_j, 0, t_j2, NOGUARD };
    const unsigned csr = _mm_getcsr();
    _mm_setcsr(CSR_FAST);
    if (fast) fbsp(&b, gpr); else bsp(&b, gpr);
    if (_mm_getcsr() & 0x9) b.bad = 1;          /* overflow or invalid */
    _mm_setcsr(csr);
    t_why = b.bad;
    if (fast) {
        if (b.bad) { j2_undo(t_j2, ls); return 0; }
        j2_clear(t_j2);
        return 1;
    }
    if (b.bad) { j_undo(t_j, ls); return 0; }
    j_clear(t_j);
    return 1;
}
int j220_bsp_run(u128* gpr, uint8_t* ls) { return bsp_run(gpr, ls, g_j220_fast); }
int j220_bsp_why(void) { return t_why; }


int spu_native_register(int image_id, uint32_t addr, int (*fn)(spu_context*));
static int s_mode = -1;                 /* PS3_NATIVE_J220 */
/* (jw, bench only) PS3_J220_CAPTURE=<file>:<skip>:<n>: calls skip .. skip+n-1 (in call order, every thread) are
 * written to <file> as the offline bench reads them: "J22C", u32 result, u32 why, u32 0, u64 TSC ticks of the
 * call, the 128 registers, the LS before, the LS after the native. J220_STATS=<n>: a line every n calls (calls,
 * declined by reason, mean TSC ticks per call). J220_CHECK=1: every call runs the fast path on a copy of the LS and
 * the reference on the real one; the results and the whole LS are compared ("[j220] CHECK" lines; the reference's
 * result is kept). Off: one compare per call. */
static int s_cap_on, s_stats_every, s_check;
static volatile long long s_chk_n, s_chk_bad;
static SPU_THREAD_LOCAL uint8_t* t_chk_ls;
static FILE* s_cap;
static long long s_cap_skip, s_cap_n;
static volatile long long s_calls, s_tsc, s_decl[4];
static volatile long s_cap_lock;
static SPU_THREAD_LOCAL uint8_t* t_cap_in;
static NOINL int j220_entry_diag(spu_context* ctx)
{
    const long long i = __atomic_fetch_add(&s_calls, 1, __ATOMIC_RELAXED);
    const int cap = s_cap && i >= s_cap_skip && i < s_cap_skip + s_cap_n;
    u128 g[128];
    if (cap) {
        if (!t_cap_in && !(t_cap_in = (uint8_t*)malloc(SPU_LS_SIZE))) return j220_bsp_run(ctx->gpr, ctx->ls);
        memcpy(t_cap_in, ctx->ls, SPU_LS_SIZE);
        memcpy(g, ctx->gpr, sizeof g);
    }
    int rf = -1;
    if (s_check && (t_chk_ls || (t_chk_ls = (uint8_t*)malloc(SPU_LS_SIZE)))) {
        memcpy(t_chk_ls, ctx->ls, SPU_LS_SIZE);
        rf = bsp_run(ctx->gpr, t_chk_ls, 1);
    }
    const unsigned long long t0 = __rdtsc();
    const int r = rf >= 0 ? bsp_run(ctx->gpr, ctx->ls, 0) : j220_bsp_run(ctx->gpr, ctx->ls);
    const unsigned long long dt = __rdtsc() - t0;
    if (rf >= 0) {
        __atomic_add_fetch(&s_chk_n, 1, __ATOMIC_RELAXED);
        if (rf != r || memcmp(t_chk_ls, ctx->ls, SPU_LS_SIZE)) {
            uint32_t a = 0; while (a < SPU_LS_SIZE && t_chk_ls[a] == ctx->ls[a]) a++;
            if (__atomic_add_fetch(&s_chk_bad, 1, __ATOMIC_RELAXED) <= 8)
                fprintf(stderr, "[j220] CHECK: call %lld differs: fast %d, reference %d, first LS byte 0x%05X\n", i, rf, r, a);
        }
    }
    __atomic_add_fetch(&s_tsc, (long long)dt, __ATOMIC_RELAXED);
    if (!r) __atomic_add_fetch(&s_decl[t_why & 3], 1, __ATOMIC_RELAXED);
    if (cap) {
        while (__atomic_exchange_n(&s_cap_lock, 1, __ATOMIC_ACQUIRE)) _mm_pause();
        const uint32_t h[3] = { (uint32_t)r, (uint32_t)t_why, 0 };
        fwrite("J22C", 1, 4, s_cap); fwrite(h, 4, 3, s_cap); fwrite(&dt, 8, 1, s_cap);
        fwrite(g, sizeof g, 1, s_cap); fwrite(t_cap_in, 1, SPU_LS_SIZE, s_cap); fwrite(ctx->ls, 1, SPU_LS_SIZE, s_cap);
        if (i == s_cap_skip + s_cap_n - 1) { fflush(s_cap); fprintf(stderr, "[j220] capture: %lld calls written\n", s_cap_n); }
        __atomic_store_n(&s_cap_lock, 0, __ATOMIC_RELEASE);
    }
    if (s_stats_every && (i + 1) % s_stats_every == 0)
        fprintf(stderr, "[j220] %lld calls, declined float/layout/runaway %lld/%lld/%lld, mean %.0f TSC ticks a call%s\n", i + 1,
                s_decl[1], s_decl[2], s_decl[3], (double)s_tsc / (double)(i + 1), s_check ? " (CHECK: the reference's time)" : "");
    if (s_check && (i + 1) % 100000 == 0)
        fprintf(stderr, "[j220] CHECK: %lld calls compared, %lld differ\n", s_chk_n, s_chk_bad);
    return r;
}
static int j220_entry(spu_context* ctx)
{
    static volatile long once;
    if (__builtin_expect(__atomic_load_n(&s_mode, __ATOMIC_ACQUIRE) < 0, 0) && __atomic_exchange_n(&once, 1, __ATOMIC_ACQ_REL))
        while (__atomic_load_n(&s_mode, __ATOMIC_ACQUIRE) < 0) _mm_pause();   /* another thread reads the switches */
    if (__builtin_expect(__atomic_load_n(&s_mode, __ATOMIC_ACQUIRE) < 0, 0)) {
        const char* e = getenv("PS3_NATIVE_J220");
        const int m = !(e && e[0] == '0');
        const char* c = getenv("PS3_J220_CAPTURE");
        if (m && c && *c) {
            char path[512]; long long sk = 0, n = 100;
            const char* k = strchr(c + 2, ':');   /* (c + 2: past a drive letter's colon) */
            const size_t pl = k ? (size_t)(k - c) : strlen(c);
            if (pl < sizeof path) { memcpy(path, c, pl); path[pl] = 0; if (k) { sk = (long long)strtoull(k + 1, NULL, 10); const char* k2 = strchr(k + 1, ':'); if (k2) n = (long long)strtoull(k2 + 1, NULL, 10); } s_cap = fopen(path, "wb"); }
            s_cap_skip = sk; s_cap_n = n;
            fprintf(stderr, "[j220] capture of calls %lld..%lld to %s: %s\n", sk, sk + n - 1, c, s_cap ? "open" : "FAILED");
        }
        e = getenv("PS3_J220_FAST");
        g_j220_fast = e ? atoi(e) : 1;
        e = getenv("J220_STATS");
        s_stats_every = e ? atoi(e) : 0;
        s_check = getenv("J220_CHECK") != NULL;
        s_cap_on = s_cap || s_stats_every > 0 || s_check;
        fprintf(stderr, "[j220] native BSP clipper (image %d, 0x68D8): %s%s\n", J220_IMAGE, m ? "on" : "off",
                m ? (g_j220_fast ? ", fast path (PS3_J220_FAST=1)" : ", reference path (PS3_J220_FAST=0)") : "");
        __atomic_store_n(&s_mode, m, __ATOMIC_RELEASE);
    }
    if (!s_mode) return 0;
    if (__builtin_expect(s_cap_on, 0)) return j220_entry_diag(ctx);
    return j220_bsp_run(ctx->gpr, ctx->ls);
}
__attribute__((constructor)) static void j220_register(void)
{
    spu_native_register(J220_IMAGE, J220_BSP, j220_entry);
}
