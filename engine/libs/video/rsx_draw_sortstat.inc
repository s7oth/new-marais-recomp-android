/* (sortstat) PS3RECOMP_ENG_SORT_STATS=1 -- measurement only, changes nothing drawn. Included by rsx_draw_engine.c
 * after rsx_draw_merge.inc; sst_note() runs after every completed draw (dl_end).
 *
 * The question: how much of rsx_exec's per-draw work could re-ordering or re-using draws remove?
 *  - Sorting: a draw that changes programs costs ~4.7 us on rsx_exec, one that changes textures ~1.7 us, one that
 *    keeps all state ~0.38 us (draw-fast-path map, DELTA_STATS=2 paths). Within each pass (same targets and depth
 *    slot), the program and program+texture changes as the game ordered them are counted against the changes left
 *    if the pass's opaque draws (no blend, depth test and write on) were moved first and sorted by program, then
 *    textures, the other draws keeping their order after them ("opaque first").
 *  - Instancing: draws in a pass with the same state AND the same mesh as an earlier draw of that pass.
 *  - Re-use across frames: draws whose state + mesh key was drawn in the previous frame too (a keyed cache of
 *    prepared draws), and whole passes whose draw-key sequence equals a pass of the previous frame (a recorded pass
 *    re-used; its constants are not compared -- the camera's change every frame).
 * One [sortstat] line every 600 frames, per-frame averages. */

/* Fences (a deferred pass must flush before them, so a sort works within the segments between them): the walker's
 * actions run between this pass's draws (rsx_split.c counts them by kind: semaphore release, back-end label
 * 0x1D6C-0x1D74, report 0x1800, other 3D-class word incl. SET_REFERENCE, flip, other subchannel = 2D / memory
 * copy), an engine event (s_dl_ev: clear, write-back, present, guest-memory reader), and a read of THIS pass's own
 * depth target as a texture (eng_zdepth_snapshot*: its content depends on which draws came before). Each fence
 * ends a segment; the counts below are per segment. */
unsigned g_sst_act[6];
static unsigned s_sst_lact[6]; static u32 s_sst_lev;
enum { SSTF_SEMA, SSTF_LABEL, SSTF_REPORT, SSTF_WORD, SSTF_FLIP, SSTF_COPY, SSTF_EV, SSTF_ZSELF, SSTF_N };
static u64 s_sstf[SSTF_N];
static int s_sst_on = -1;
typedef struct { u64 prog, tex, all; u8 opaque; } sst_d;
#define SST_PASS_MAX 8192u
#define SST_HT 131072u                     /* keys of a frame (two tables: this frame's, the last one's) */
static sst_d s_sst_p[SST_PASS_MAX], s_sst_tmp[SST_PASS_MAX];
static u32 s_sst_pn;                       /* draws in the current pass */
static u64 s_sst_pkey, s_sst_pseq;         /* the current pass's targets key, its draw-key sequence hash */
static u32 s_sst_frame = 0xFFFFFFFFu;
static struct { u64 k; u32 f; } s_sst_ht[2][SST_HT];   /* draw keys by frame parity, stamped with the frame */
static struct { u64 k; u32 f, n; } s_sst_pt[2][4096];  /* pass sequences */
enum { SST_DRAWS, SST_PASSES, SST_OPAQUE, SST_PT, SST_PTI, SST_TT, SST_TTI, SST_INST, SST_XF, SST_XPASS, SST_XPD,
       SST_FRAMES, SST_OVER, SST_XS, SST_XT, SST_XM, SST_SEG, SST_N };
static u64 s_sst[SST_N];

static int sst_cmp(const void* a, const void* b)
{
    const sst_d* x = (const sst_d*)a; const sst_d* y = (const sst_d*)b;
    if (x->prog != y->prog) return x->prog < y->prog ? -1 : 1;
    if (x->tex != y->tex) return x->tex < y->tex ? -1 : 1;
    return 0;
}
static int sst_ht_has(u32 t, u64 k, u32 f)
{
    u32 p = (u32)(k ^ (k >> 29)) & (SST_HT - 1u);
    for (u32 i = 0; i < 64u; i++, p = (p + 1u) & (SST_HT - 1u)) {
        if (s_sst_ht[t][p].f != f) return 0;
        if (s_sst_ht[t][p].k == k) return 1;
    }
    return 0;
}
static void sst_ht_add(u32 t, u64 k, u32 f)
{
    u32 p = (u32)(k ^ (k >> 29)) & (SST_HT - 1u);
    for (u32 i = 0; i < 64u; i++, p = (p + 1u) & (SST_HT - 1u)) {
        if (s_sst_ht[t][p].f != f) { s_sst_ht[t][p].f = f; s_sst_ht[t][p].k = k; return; }
        if (s_sst_ht[t][p].k == k) return;
    }
}
static void sst_pass_end(void)
{
    const u32 n = s_sst_pn;
    if (!n) return;
    s_sst[SST_PASSES]++;
    /* as ordered */
    for (u32 i = 1; i < n; i++) {
        if (s_sst_p[i].prog != s_sst_p[i - 1].prog) s_sst[SST_PT]++;
        if (s_sst_p[i].prog != s_sst_p[i - 1].prog || s_sst_p[i].tex != s_sst_p[i - 1].tex) s_sst[SST_TT]++;
    }
    /* opaque first, sorted; the rest after them in their order */
    u32 m = 0;
    for (u32 i = 0; i < n; i++) if (s_sst_p[i].opaque) s_sst_tmp[m++] = s_sst_p[i];
    qsort(s_sst_tmp, m, sizeof s_sst_tmp[0], sst_cmp);
    for (u32 i = 0; i < n; i++) if (!s_sst_p[i].opaque) s_sst_tmp[m++] = s_sst_p[i];
    for (u32 i = 1; i < n; i++) {
        if (s_sst_tmp[i].prog != s_sst_tmp[i - 1].prog) s_sst[SST_PTI]++;
        if (s_sst_tmp[i].prog != s_sst_tmp[i - 1].prog || s_sst_tmp[i].tex != s_sst_tmp[i - 1].tex) s_sst[SST_TTI]++;
    }
    /* instancing: same state + mesh as an earlier draw of the pass (sorted by the full key) */
    for (u32 i = 0; i < n; i++) s_sst_tmp[i] = s_sst_p[i], s_sst_tmp[i].prog = s_sst_p[i].all, s_sst_tmp[i].tex = 0;
    qsort(s_sst_tmp, n, sizeof s_sst_tmp[0], sst_cmp);
    for (u32 i = 1; i < n; i++) if (s_sst_tmp[i].prog == s_sst_tmp[i - 1].prog) s_sst[SST_INST]++;
    /* the whole pass in the last frame */
    const u64 seq = eng_vc_mix(s_sst_pseq, s_sst_pkey);
    const u32 t = s_sst_frame & 1u, pf = s_sst_frame - 1u;
    int hit = 0;
    for (u32 i = 0, p = (u32)seq & 4095u; i < 32u; i++, p = (p + 1u) & 4095u) {
        if (s_sst_pt[t ^ 1u][p].f != pf) break;
        if (s_sst_pt[t ^ 1u][p].k == seq) { hit = 1; break; }
    }
    if (hit) { s_sst[SST_XPASS]++; s_sst[SST_XPD] += n; }
    for (u32 i = 0, p = (u32)seq & 4095u; i < 32u; i++, p = (p + 1u) & 4095u)
        if (s_sst_pt[t][p].f != s_sst_frame || s_sst_pt[t][p].k == seq) { s_sst_pt[t][p].f = s_sst_frame; s_sst_pt[t][p].k = seq; s_sst_pt[t][p].n = n; break; }
    s_sst_pn = 0; s_sst_pseq = 0x9E3779B97F4A7C15ull;
}
static void sst_report(void)
{
    const double f = s_sst[SST_FRAMES] ? (double)s_sst[SST_FRAMES] : 1.0, d = s_sst[SST_DRAWS] ? (double)s_sst[SST_DRAWS] : 1.0;
    fprintf(stderr, "[sortstat] %llu frames: %.0f draws/frame in %.1f passes, opaque %.1f%% | program changes %.1f -> %.1f sorted"
            " | program+texture changes %.1f -> %.1f sorted | instanceable %.1f%% | in last frame: draws %.1f%% (programs %.1f%%, textures+pipeline %.1f%%, mesh %.1f%%), whole passes %.1f/frame"
            " with %.1f%% of draws | over %llu\n",
            (unsigned long long)s_sst[SST_FRAMES], d / f, (double)s_sst[SST_PASSES] / f, 100.0 * (double)s_sst[SST_OPAQUE] / d,
            (double)s_sst[SST_PT] / f, (double)s_sst[SST_PTI] / f, (double)s_sst[SST_TT] / f, (double)s_sst[SST_TTI] / f,
            100.0 * (double)s_sst[SST_INST] / d, 100.0 * (double)s_sst[SST_XF] / d, 100.0 * (double)s_sst[SST_XS] / d,
            100.0 * (double)s_sst[SST_XT] / d, 100.0 * (double)s_sst[SST_XM] / d, (double)s_sst[SST_XPASS] / f,
            100.0 * (double)s_sst[SST_XPD] / d, (unsigned long long)s_sst[SST_OVER]);
    fprintf(stderr, "[sortstat] fences inside passes, per frame: %.1f segment splits (semaphore %.1f, label %.1f, report %.1f,"
            " other word %.1f, flip %.1f, copy/2D %.1f, engine event %.1f, own depth read %.1f); the counts above are per segment\n",
            (double)s_sst[SST_SEG] / f, (double)s_sstf[SSTF_SEMA] / f, (double)s_sstf[SSTF_LABEL] / f, (double)s_sstf[SSTF_REPORT] / f,
            (double)s_sstf[SSTF_WORD] / f, (double)s_sstf[SSTF_FLIP] / f, (double)s_sstf[SSTF_COPY] / f, (double)s_sstf[SSTF_EV] / f,
            (double)s_sstf[SSTF_ZSELF] / f);
    memset(s_sst, 0, sizeof s_sst); memset(s_sstf, 0, sizeof s_sstf);
}
static void sst_note(void)
{
    if (__builtin_expect(s_sst_on < 0, 0)) { const char* e = getenv("PS3RECOMP_ENG_SORT_STATS"); s_sst_on = e && *e == '1'; }
    if (!s_sst_on) return;
    if (s_sst_frame != g.frames) {
        if (s_sst_frame != 0xFFFFFFFFu) {
            sst_pass_end();
            if (++s_sst[SST_FRAMES] >= 600u) sst_report();
        }
        s_sst_frame = g.frames; s_sst_pkey = 0; s_sst_pn = 0; s_sst_pseq = 0x9E3779B97F4A7C15ull;
    }
    const u32* R = g.rsx.regs;
    /* the pass: targets and depth slot */
    u64 pk = eng_vc_mix(0x243F6A8885A308D3ull, ((u64)s_dl.n_targets << 32) | s_dl.zslot);
    for (u32 i = 0; i < s_dl.n_targets && i < RSX_BE_MAX_COLOR_TARGETS; i++) pk = eng_vc_mix(pk, s_dl.targets[i]);
    if (pk != s_sst_pkey) { sst_pass_end(); s_sst_pkey = pk; }
    else if (s_sst_pn) {   /* a fence since this pass's previous draw: the segment ends there */
        int fence = 0;
        for (u32 k = 0; k < 6u; k++) if (g_sst_act[k] != s_sst_lact[k]) { s_sstf[k]++; fence = 1; }
        if (s_dl_ev != s_sst_lev) { s_sstf[SSTF_EV]++; fence = 1; }
        if (s_sst_zsnap >> (s_dl.zslot & 63u) & 1u) { s_sstf[SSTF_ZSELF]++; fence = 1; }
        if (fence) { const u64 sq = s_sst_pseq; sst_pass_end(); s_sst_pseq = sq; s_sst[SST_SEG]++; }
    }
    for (u32 k = 0; k < 6u; k++) s_sst_lact[k] = g_sst_act[k];
    s_sst_lev = s_dl_ev; s_sst_zsnap = 0;
    if (s_sst_pn >= SST_PASS_MAX) { s_sst[SST_OVER]++; sst_pass_end(); }
    sst_d* x = &s_sst_p[s_sst_pn++];
    x->prog = eng_vc_mix((u64)(uintptr_t)s_dl.vp, (u64)(uintptr_t)s_dl.fp);
    u64 th = eng_vc_mix(0x13198A2E03707344ull, ((u64)s_dl.tex_mask << 32) | s_dl.vtex_mask);
    for (u32 i = 0; i < RSX_BE_MAX_TEXTURES; i++) if (s_dl.tex_mask >> i & 1u) th = eng_vc_mix(th, ((u64)i << 32) | s_dl.textures[i]);
    for (u32 i = 0; i < RSX_BE_MAX_VERTEX_TEXTURES; i++) if (s_dl.vtex_mask >> i & 1u) th = eng_vc_mix(th, ((u64)(i + 32u) << 32) | s_dl.vtextures[i]);
    x->tex = th;
    const rsx_be_render_state* rs = &s_dl.rs;
    x->opaque = !rs->blend_enable && !rs->blend_mrt && rs->depth_test && rs->depth_write;
    /* state + mesh */
    u64 a = eng_vc_mix(eng_vc_mix(x->prog, x->tex), ((u64)s_dl.pipeline << 32) | g.rsx.current_primitive);
    rsx_dsp_index_array ia; rsx_dsp_get_index_array(&g.rsx, &ia);
    a = eng_vc_mix(a, ((u64)ia.offset << 32) | ((u64)ia.location << 1) | ia.is_u32);
    a = eng_vc_mix(a, dc.n_idx ? (((u64)dc.idx[0].first << 32) | dc.idx[0].count) : 0u);
    for (u32 i = 0; i < 16u; i++) a = eng_vc_mix(a, ((u64)R[(0x1740u >> 2) + i] << 32) | R[(0x1680u >> 2) + i]);
    x->all = a;
    s_sst[SST_DRAWS]++; s_sst[SST_OPAQUE] += x->opaque;
    s_sst_pseq = eng_vc_mix(s_sst_pseq, a);
    const u32 t = g.frames & 1u;
    if (sst_ht_has(t ^ 1u, a, g.frames - 1u)) s_sst[SST_XF]++;
    sst_ht_add(t, a, g.frames);
    /* which part moves between frames: programs (memo pointers) | guest texture registers + pipeline | the mesh
     * (index array + vertex array registers + range) -- each looked up in the last frame on its own */
    const u64 kp = ~x->prog ^ 0x1111111111111111ull;
    u64 kt = eng_vc_mix(0x2222222222222222ull, ((u64)s_dl.pipeline << 32) | g.rsx.current_primitive);
    for (u32 i = 0; i < 16u; i++) kt = eng_vc_mix(kt, ((u64)R[(0x1A00u >> 2) + i * 8u] << 32) | R[(0x1A04u >> 2) + i * 8u]);
    u64 km = eng_vc_mix(0x3333333333333333ull, ((u64)ia.offset << 32) | ((u64)ia.location << 1) | ia.is_u32);
    km = eng_vc_mix(km, dc.n_idx ? (((u64)dc.idx[0].first << 32) | dc.idx[0].count) : 0u);
    for (u32 i = 0; i < 16u; i++) km = eng_vc_mix(km, R[(0x1680u >> 2) + i]);
    if (sst_ht_has(t ^ 1u, kp, g.frames - 1u)) s_sst[SST_XS]++;
    if (sst_ht_has(t ^ 1u, kt, g.frames - 1u)) s_sst[SST_XT]++;
    if (sst_ht_has(t ^ 1u, km, g.frames - 1u)) s_sst[SST_XM]++;
    sst_ht_add(t, kp, g.frames); sst_ht_add(t, kt, g.frames); sst_ht_add(t, km, g.frames);
}
