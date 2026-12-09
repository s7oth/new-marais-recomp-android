/* Offline bench of the native BSP clipper (natives/spu/job216_bsp_native.c) on calls captured in the game
 * (PS3_J220_CAPTURE). Each record: "J22C", u32 ret, u32 why, u32 pad, u64 tsc, gpr[128] (in), ls_in, ls_out.
 *   bench_j220 <capture.bin> [reps]
 * Exact: ret equal and (ret ? ls == ls_out : ls == ls_in). Time: QPC per call, best of reps per record. */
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
#include JFILE

typedef struct { uint32_t ret, why; uint64_t tsc; u128 gpr[128]; uint8_t* in; uint8_t* out; } Rec;

int main(int argc, char** argv)
{
    if (argc < 2) { fprintf(stderr, "usage: bench_j220 <capture> [reps]\n"); return 2; }
    const int reps = argc > 2 ? atoi(argv[2]) : 20;
    { extern int g_j220_fast; const char* e = getenv("FAST"); if (e) g_j220_fast = atoi(e); }
    FILE* f = fopen(argv[1], "rb");
    if (!f) { perror(argv[1]); return 2; }
    Rec* r = NULL; int n = 0, cap = 0;
    for (;;) {
        char mg[4]; uint32_t ret, why, pad; uint64_t tsc;
        if (fread(mg, 1, 4, f) != 4) break;
        if (memcmp(mg, "J22C", 4)) { fprintf(stderr, "bad record %d\n", n); return 2; }
        fread(&ret, 4, 1, f); fread(&why, 4, 1, f); fread(&pad, 4, 1, f); fread(&tsc, 8, 1, f);
        if (n == cap) { cap = cap ? 2 * cap : 64; r = (Rec*)realloc(r, cap * sizeof *r); }
        Rec* x = &r[n];
        x->ret = ret; x->why = why; x->tsc = tsc;
        fread(x->gpr, sizeof x->gpr, 1, f);
        x->in = (uint8_t*)_aligned_malloc(SPU_LS_SIZE, 64); x->out = (uint8_t*)_aligned_malloc(SPU_LS_SIZE, 64);
        if (fread(x->in, 1, SPU_LS_SIZE, f) != SPU_LS_SIZE || fread(x->out, 1, SPU_LS_SIZE, f) != SPU_LS_SIZE) { fprintf(stderr, "short record %d\n", n); return 2; }
        n++;
    }
    fclose(f);
    uint8_t* ls = (uint8_t*)_aligned_malloc(SPU_LS_SIZE + 64, 64);
    long long fq; QueryPerformanceFrequency(&fq);
    SetThreadAffinityMask(GetCurrentThread(), 1ull << 2);   /* a P-core thread on the 13600K (0-11 = P) */
    SetThreadPriority(GetCurrentThread(), 2);
    int bad = 0, nret0 = 0, wrong_ret = 0;
    double tot = 0, game = 0, mx = 0;
    for (int i = 0; i < n; i++) {
        double best = 1e30;
        for (int k = 0; k < reps; k++) {
            memcpy(ls, r[i].in, SPU_LS_SIZE);
            u128 g[128]; memcpy(g, r[i].gpr, sizeof g);
            long long a, b; QueryPerformanceCounter(&a);
            const int ret = j220_bsp_run(g, ls);
            QueryPerformanceCounter(&b);
            const double us = (double)(b - a) * 1e6 / (double)fq;
            if (us < best) best = us;
            if (k == 0) {
                if ((uint32_t)ret != r[i].ret) { if (wrong_ret++ < 5) fprintf(stderr, "rec %d: ret %d, game %u (why %d / %u)\n", i, ret, r[i].ret, j220_bsp_why(), r[i].why); }
                const uint8_t* want = r[i].ret ? r[i].out : r[i].in;
                if (memcmp(ls, want, SPU_LS_SIZE)) {
                    uint32_t q = 0; while (ls[q] == want[q]) q++;
                    if (bad++ < 5) fprintf(stderr, "rec %d: LS differs, first byte 0x%05X\n", i, q);
                }
                if (!ret) nret0++;
            }
        }
        tot += best; if (best > mx) mx = best;
        game += (double)r[i].tsc;
    }
    printf("%d calls: %d declined, %d ret mismatch, %d LS mismatch; best-of-%d total %.1f us, mean %.2f us, max %.1f us\n",
           n, nret0, wrong_ret, bad, reps, tot, tot / (n ? n : 1), mx);
    return bad || wrong_ret;
}
