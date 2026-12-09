/* Offline bench of the natives of image 216's lifted functions (natives/spu/job216_lift_native.c) on calls captured in
 * the game (PS3_J216L_CAPTURE, with J216L_CHECK=1 so the record's output is the lifted function's). Each record:
 * "J21L", u32 addr, u32 lifted r3 word 0, u32 0, u64 TSC of the lifted call, gpr[128] (in), r3 out, ls_in, ls_out.
 *   bench_j216l <capture.bin> [reps]
 * Exact: the native's LS equals ls_out and its r3 the lifted r3 (a declined call counts apart). Time: QPC per call,
 * best of reps, against the lifted call's TSC in the game (3.49 GHz on the 13600K; its median is printed). */
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <malloc.h>
__declspec(dllimport) int __stdcall QueryPerformanceCounter(long long*);
__declspec(dllimport) int __stdcall QueryPerformanceFrequency(long long*);
__declspec(dllimport) void* __stdcall GetCurrentThread(void);
__declspec(dllimport) unsigned long long __stdcall SetThreadAffinityMask(void*, unsigned long long);
__declspec(dllimport) int __stdcall SetThreadPriority(void*, int);
#include "spu_context.h"
int spu_native_register(int image_id, uint32_t addr, int (*fn)(spu_context*)) { (void)image_id; (void)addr; (void)fn; return 0; }
void jobmod_9cb47b0cc0eb_e60c0_spu_func_00004D80(spu_context* ctx) { (void)ctx; }
void jobmod_9cb47b0cc0eb_e60c0_spu_func_00009DF8(spu_context* ctx) { (void)ctx; }
void jobmod_8fd02a060da4_ef430_spu_func_0000FC80(spu_context* ctx) { (void)ctx; }
#include JFILE

typedef struct { uint32_t addr, r3w; uint64_t tsc; u128 gpr[128]; u128 r3; uint8_t* in; uint8_t* out; } Rec;
static int cmpd(const void* a, const void* b) { const double x = *(const double*)a, y = *(const double*)b; return x < y ? -1 : x > y; }

int main(int argc, char** argv)
{
    if (argc < 2) { fprintf(stderr, "usage: bench_j216l <capture> [reps]\n"); return 2; }
    const int reps = argc > 2 ? atoi(argv[2]) : 20;
    FILE* f = fopen(argv[1], "rb");
    if (!f) { perror(argv[1]); return 2; }
    Rec* r = NULL; int n = 0, cap = 0;
    for (;;) {
        char mg[4]; uint32_t h[3]; uint64_t tsc;
        if (fread(mg, 1, 4, f) != 4) break;
        if (memcmp(mg, "J21L", 4)) { fprintf(stderr, "bad record %d\n", n); return 2; }
        fread(h, 4, 3, f); fread(&tsc, 8, 1, f);
        if (n == cap) { cap = cap ? 2 * cap : 64; r = (Rec*)realloc(r, cap * sizeof *r); }
        Rec* x = &r[n];
        x->addr = h[0]; x->r3w = h[1]; x->tsc = tsc;
        fread(x->gpr, sizeof x->gpr, 1, f); fread(&x->r3, 16, 1, f);
        x->in = (uint8_t*)_aligned_malloc(SPU_LS_SIZE, 64); x->out = (uint8_t*)_aligned_malloc(SPU_LS_SIZE, 64);
        if (fread(x->in, 1, SPU_LS_SIZE, f) != SPU_LS_SIZE || fread(x->out, 1, SPU_LS_SIZE, f) != SPU_LS_SIZE) { fprintf(stderr, "short record %d\n", n); return 2; }
        n++;
    }
    fclose(f);
    uint8_t* ls = (uint8_t*)_aligned_malloc(SPU_LS_SIZE + 64, 64);
    long long fq; QueryPerformanceFrequency(&fq);
    SetThreadAffinityMask(GetCurrentThread(), 1ull << 2);
    SetThreadPriority(GetCurrentThread(), 2);
    _mm_setcsr(0xFFC0);                          /* the SPU threads' mode: RZ, FTZ, DAZ */
    int bad = 0, decl = 0;
    double tot = 0, game = 0;
    double* gt = (double*)malloc(sizeof(double) * (n ? n : 1));
    for (int i = 0; i < n; i++) {
        double best = 1e30;
        for (int k = 0; k < reps; k++) {
            memcpy(ls, r[i].in, SPU_LS_SIZE);
            u128 g[128]; memcpy(g, r[i].gpr, sizeof g);
            long long a, b; QueryPerformanceCounter(&a);
            const int ret = j216l_run(r[i].addr, g, ls);
            QueryPerformanceCounter(&b);
            const double us = (double)(b - a) * 1e6 / (double)fq;
            if (us < best) best = us;
            if (k == 0) {
                if (!ret) { if (decl++ < 5) fprintf(stderr, "rec %d (0x%X): declined, why %d\n", i, r[i].addr, j216l_why()); }
                else if (memcmp(ls, r[i].out, SPU_LS_SIZE) || memcmp(&g[3], &r[i].r3, 16)) {
                    uint32_t q = 0; while (q < SPU_LS_SIZE && ls[q] == r[i].out[q]) q++;
                    if (bad++ < 5) fprintf(stderr, "rec %d (0x%X): differs, first LS byte 0x%05X, r3 %08X vs %08X\n", i, r[i].addr, q, g[3]._u32[0], r[i].r3._u32[0]);
                }
            }
        }
        tot += best;
        gt[i] = (double)r[i].tsc / 3494.4;
        game += gt[i];
    }
    qsort(gt, n, sizeof *gt, cmpd);
    printf("%d calls: %d declined, %d differ; native best-of-%d mean %.3f us; lifted in game mean %.3f us, median %.3f us\n",
           n, decl, bad, reps, tot / (n ? n : 1), game / (n ? n : 1), n ? gt[n / 2] : 0.0);
    return bad != 0;
}
