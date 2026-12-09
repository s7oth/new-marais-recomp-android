/*
 * (draw-merge) PS3RECOMP_ENG_MERGE_STATS=1: which of the game's draws could be
 * one host draw with the draw before them, seen from the guest's side (the
 * registers and index packets), before any host work. Measurement only.
 * Included by rsx_draw_engine.c after rsx_draw_fast.inc; one call at the top
 * of sink_end_body (after the delta engine's dl_begin).
 *
 * Every draw is compared with the engine draw before it in the same frame:
 *   whole     the delta engine did not reuse all state (programs, render state,
 *             targets, textures, pipeline): a new host pipeline / set anyway
 *   same-geo  all state AND the same index packets over the same buffers
 *             (DL_CONSTS: the same mesh again) -- split by whether the vertex
 *             constants changed in between (const_gen): changed = an instance
 *             of the mesh (instancing with constants by instance would merge
 *             it), unchanged = the same draw again
 *   vtx       all state, the vertex arrays changed (DLG_VTX: another mesh)
 *   idx       all state, same vertex arrays, the index array changed (DLG_IDX)
 *   range     all state, same vertex and index arrays, other packets: split
 *             by contiguous (its first packet starts where the previous
 *             draw's last packet ended, same base index) or not, and by
 *             whether the vertex constants changed
 * "contiguous, constants unchanged" is the exact merge at the source: one
 * engine draw over the joined index range, nothing else differs. Its runs
 * are counted by length. One line per 500 frames.
 */
static int s_mgs_on = -1;
static struct {
    u32 frame, prim, end, base, cgen, valid, idx;
    u32 run;                                   /* the open exact-merge run (draws) */
    u64 draws, cls[10], hist[6], runs;
    u32 f0;
} s_mgs;
enum { MGS_WHOLE, MGS_GEO_C, MGS_GEO_SAME, MGS_VTX, MGS_IDX, MGS_RNG_CONT_SAME, MGS_RNG_CONT_C,
       MGS_RNG_GAP_SAME, MGS_RNG_GAP_C, MGS_NONIDX };

static void mgs_close(void)
{
    const u32 r = s_mgs.run;
    if (!r) return;
    const int b = r >= 64 ? 5 : r >= 16 ? 4 : r >= 8 ? 3 : r >= 4 ? 2 : r >= 2 ? 1 : 0;
    s_mgs.hist[b] += r;
    s_mgs.runs++;
    s_mgs.run = 0;
}

static void mgs_report(void)
{
    mgs_close();
    const u32 nf = g.frames - s_mgs.f0;
    const double f = nf ? (double)nf : 1.0, d = s_mgs.draws ? (double)s_mgs.draws : 1.0;
#define MGS_P(k) (100.0 * (double)s_mgs.cls[k] / d)
    fprintf(stderr, "[mergestat] %u frames, %.0f draws/frame: whole %.1f%%; all state: same mesh again, constants changed %.1f%%"
                    " / unchanged %.1f%%; other vertex arrays %.1f%%; other index array %.1f%%; same arrays, other packets:"
                    " contiguous + constants unchanged %.1f%% / contiguous + constants changed %.1f%% / gap + unchanged %.1f%%"
                    " / gap + changed %.1f%%; non-indexed %.1f%%\n",
            nf, d / f, MGS_P(MGS_WHOLE), MGS_P(MGS_GEO_C), MGS_P(MGS_GEO_SAME), MGS_P(MGS_VTX), MGS_P(MGS_IDX),
            MGS_P(MGS_RNG_CONT_SAME), MGS_P(MGS_RNG_CONT_C), MGS_P(MGS_RNG_GAP_SAME), MGS_P(MGS_RNG_GAP_C), MGS_P(MGS_NONIDX));
#undef MGS_P
    fprintf(stderr, "[mergestat]   exact source merge: %.0f engine draws/frame would remain of %.0f; draws in runs of"
                    " 1 / 2-3 / 4-7 / 8-15 / 16-63 / 64+: %.1f/%.1f/%.1f/%.1f/%.1f/%.1f%%\n",
            (d - (double)(s_mgs.cls[MGS_RNG_CONT_SAME])) / f, d / f,
            100.0 * s_mgs.hist[0] / d, 100.0 * s_mgs.hist[1] / d, 100.0 * s_mgs.hist[2] / d,
            100.0 * s_mgs.hist[3] / d, 100.0 * s_mgs.hist[4] / d, 100.0 * s_mgs.hist[5] / d);
    memset(s_mgs.cls, 0, sizeof s_mgs.cls); memset(s_mgs.hist, 0, sizeof s_mgs.hist);
    s_mgs.draws = 0; s_mgs.runs = 0; s_mgs.f0 = g.frames;
}

static void mgs_note(u32 prim, u32 dl_use)
{
    if (__builtin_expect(s_mgs_on < 0, 0)) {
        const char* e = getenv("PS3RECOMP_ENG_MERGE_STATS");
        s_mgs_on = (e && *e && *e != '0') ? 1 : 0;
        if (s_mgs_on) fprintf(stderr, "[mergestat] counting draws that could join the draw before them (PS3RECOMP_ENG_MERGE_STATS)\n");
        s_mgs.f0 = g.frames;
    }
    if (!s_mgs_on) return;
    if (g.frames - s_mgs.f0 >= 500u) mgs_report();
    const int same_frame = s_mgs.valid && s_mgs.frame == g.frames;
    const int indexed = dc.n_idx > 0 && !dc.n_arr && !dc.inl;
    const u32 cgen = g.rsx.const_gen;
    int k;
    if (!indexed) k = MGS_NONIDX;
    else if (!same_frame || (dl_use & DL_STATE) != DL_STATE || !s_mgs.idx) k = MGS_WHOLE;
    else if (dl_use & DL_CONSTS) k = cgen != s_mgs.cgen ? MGS_GEO_C : MGS_GEO_SAME;
    else if (s_dl.acc & DLG_VTX) k = MGS_VTX;
    else if (s_dl.acc & DLG_IDX) k = MGS_IDX;
    else {
        const int cont = prim == s_mgs.prim && dc.idx[0].first == s_mgs.end && dc.idx[0].base == s_mgs.base && !dc.idx_mixed;
        const int cc = cgen != s_mgs.cgen;
        k = cont ? (cc ? MGS_RNG_CONT_C : MGS_RNG_CONT_SAME) : (cc ? MGS_RNG_GAP_C : MGS_RNG_GAP_SAME);
    }
    s_mgs.cls[k]++;
    s_mgs.draws++;
    if (k == MGS_RNG_CONT_SAME) s_mgs.run++;
    else { mgs_close(); s_mgs.run = 1; }
    s_mgs.valid = 1; s_mgs.frame = g.frames; s_mgs.prim = prim; s_mgs.cgen = cgen; s_mgs.idx = indexed;
    if (indexed) {
        const eng_batch* l = &dc.idx[dc.n_idx - 1];
        s_mgs.end = l->first + l->count; s_mgs.base = l->base;
    }
}
