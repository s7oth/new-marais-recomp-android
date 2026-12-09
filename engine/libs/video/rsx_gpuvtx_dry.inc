/* (gpuvtx) PS3RECOMP_GPUVTX_DRY -- the CPU half of a GPU vertex path, run beside the CPU path (bench only).
 *
 * The question it answers (work/maps/gpu-vertex-decode.md): if the GPU fetched, byte-swapped and converted the
 * guest's vertex and index bytes itself (vertex pulling from a raw mirror of guest memory), what would rsx_exec
 * still have to do per draw, and what would that cost? Everything below is that per-draw work, done for real
 * and thrown away; the draw then goes through dc_fetch as always, so the picture cannot change.
 *
 * The design it models:
 *   - A raw mirror of guest memory in 64 KB blocks (RSX_WT_BLK_SHIFT), uploaded on first use with the block's
 *     pages armed (rsx_wt_arm). The write tracker bumps g_rsx_wt_blkgen[block] at every write fault / kernel
 *     write in it, so a block is current while its generation is the one read at upload: one load per block
 *     instead of the caches' per-page walk, and no hash or key of the draw's registers.
 *   - The GPU sees one block table per frame (block -> mirror slot), so a block that changes is uploaded again
 *     into a new slot at its next use in a LATER frame; within the frame it changed, and for blocks whose pages
 *     cannot be protected (hot pages resting in the tracker), the draw's own byte range is copied raw into a
 *     per-frame arena instead (the snapshot the CPU path takes today by converting).
 *   - An index run is drawn from the mirror as it is: Vulkan's index fetch hands the vertex shader the
 *     big-endian value, which it swaps (a bijection, so the GPU's vertex reuse is unchanged); restart works for
 *     the all-ones value, the same in both byte orders. The draw needs its vertex range [lo, hi] only to know
 *     which attribute blocks to check: a direct-mapped cache keyed by the run's address, length and width,
 *     valid while the run's block keeps its generation, scans the run on a miss.
 *   - Per attribute the shader gets (guest address, stride, type, size) -- packed here as the push constants
 *     would be -- or the current value for a disabled array.
 * Not covered (the CPU path stays): several index runs, DRAW_ARRAYS, inline arrays, topologies Vulkan lacks
 * (quads, polygons, fans), another restart value, frequency dividers, index runs across a block edge.
 *
 * Switch: PS3RECOMP_DRAWFAST bit 16 (PS3RECOMP_DRAWFAST_AB flips it in-run) or PS3RECOMP_GPUVTX_DRY=1. Every
 * 600 frames a [gpuvtx] line (per-frame averages). */
#define GV_BLKS     (1u << (32u - RSX_WT_BLK_SHIFT))
#define GV_BLK      (1u << RSX_WT_BLK_SHIFT)
#define GV_SLOTS    4096u              /* 256 MB of mirror at most */
#define GV_IRC      16384u
#define GV_SNAP     (4u << 20)         /* the per-frame snapshot arena (wraps) */
typedef struct { u32 gen, slot, up_frame; u8 st; } gv_blk_t;   /* st: 0 none, 1 mirrored, 2 cannot be armed */
typedef struct { u32 ea, count, lo, hi, gen; u8 esz, valid, restart; } gv_irc_t;
static gv_blk_t* s_gv_blk;
static u8* s_gv_slot[GV_SLOTS];
static u32 s_gv_nslots;
static gv_irc_t* s_gv_irc;
static u8* s_gv_snap;
static u32 s_gv_snap_off, s_gv_frame, s_gv_frames;
static int s_gv_env = -1;
static u8 s_gv_desc[16 * 16 + 32];     /* the draw's packed descriptors (what the push constants would carry) */
static volatile u64 s_gv_sink;
enum { GVN_SEEN, GVN_OK, GVN_SHAPE, GVN_PRIM, GVN_RESTART, GVN_IEDGE, GVN_DIV, GVN_FMT, GVN_MAP, GVN_FULL,
       GVN_IRC_HIT, GVN_IRC_MISS, GVN_IBYTES, GVN_UP, GVN_UPBYTES, GVN_REUP, GVN_DYN, GVN_MIDF, GVN_SNAPB,
       GVN_SNAPD, GVN_MAIN, GVN_ATTRS, GVN_BLKCHK, GVN_N };
static u64 s_gvn[GVN_N];
static inline int gv_on(void)
{
    const int lab = g_ps3_lab[PS3_LAB_DRAWFAST];
    if (__builtin_expect(lab >= 0, 0)) return (lab & 16) != 0;
    if (__builtin_expect(s_gv_env < 0, 0)) { const char* e = getenv("PS3RECOMP_GPUVTX_DRY"); s_gv_env = e && *e == '1'; }
    return s_gv_env;
}
static void gv_report(void)
{
    const double f = s_gv_frames ? (double)s_gv_frames : 1.0, seen = s_gvn[GVN_SEEN] ? (double)s_gvn[GVN_SEEN] : 1.0;
    fprintf(stderr, "[gpuvtx] %u frames: %.0f fetches/frame, %.1f%% covered (shape %.1f prim %.1f restart %.1f iedge %.1f "
            "div %.1f fmt %.1f map %.1f full %.1f%%); index range cache %.1f%% hits, %.0f KB/frame scanned; blocks %u (%.0f MB), "
            "uploads %.1f/frame (%.0f KB), again %.2f/frame; unarmable %.1f%% of covered, changed in-frame %.2f/frame, "
            "snapshots %.0f KB/frame in %.0f draws; main memory %.1f%% of attrs, %.2f attrs and %.2f block checks a draw\n",
            s_gv_frames, s_gvn[GVN_SEEN] / f, 100.0 * s_gvn[GVN_OK] / seen,
            100.0 * s_gvn[GVN_SHAPE] / seen, 100.0 * s_gvn[GVN_PRIM] / seen, 100.0 * s_gvn[GVN_RESTART] / seen,
            100.0 * s_gvn[GVN_IEDGE] / seen, 100.0 * s_gvn[GVN_DIV] / seen, 100.0 * s_gvn[GVN_FMT] / seen,
            100.0 * s_gvn[GVN_MAP] / seen, 100.0 * s_gvn[GVN_FULL] / seen,
            100.0 * s_gvn[GVN_IRC_HIT] / (double)(s_gvn[GVN_IRC_HIT] + s_gvn[GVN_IRC_MISS] + 1u), s_gvn[GVN_IBYTES] / f / 1024.0,
            s_gv_nslots, s_gv_nslots * (double)GV_BLK / 1048576.0, s_gvn[GVN_UP] / f, s_gvn[GVN_UPBYTES] / f / 1024.0,
            s_gvn[GVN_REUP] / f, 100.0 * s_gvn[GVN_DYN] / (double)(s_gvn[GVN_OK] + 1u), s_gvn[GVN_MIDF] / f,
            s_gvn[GVN_SNAPB] / f / 1024.0, s_gvn[GVN_SNAPD] / f,
            100.0 * s_gvn[GVN_MAIN] / (double)(s_gvn[GVN_ATTRS] + 1u), s_gvn[GVN_ATTRS] / (double)(s_gvn[GVN_OK] + 1u),
            s_gvn[GVN_BLKCHK] / (double)(s_gvn[GVN_OK] + 1u));
    memset(s_gvn, 0, sizeof s_gvn); s_gv_frames = 0;
}
/* 1 = block b is in the mirror and current (uploaded now if it was not), 2 = the draw must snapshot its bytes,
 * 0 = no room. */
static int gv_block(u32 b)
{
    gv_blk_t* k = &s_gv_blk[b];
    s_gvn[GVN_BLKCHK]++;
    const u32 gen = __atomic_load_n(&g_rsx_wt_blkgen[b], __ATOMIC_ACQUIRE);
    if (__builtin_expect(k->st == 1 && k->gen == gen, 1)) return 1;
    if (k->st == 2 && k->up_frame + 60u > s_gv_frame) return 2;          /* unarmable: try again a second later */
    if (k->st == 1 && k->up_frame == s_gv_frame) { s_gvn[GVN_MIDF]++; return 2; }   /* the GPU's table is fixed for the frame */
    if (!k->st || k->st == 2) {
        if (s_gv_nslots == GV_SLOTS) return 0;
        u8* m = (u8*)malloc(GV_BLK);
        if (!m) return 0;
        k->slot = s_gv_nslots; s_gv_slot[s_gv_nslots++] = m;
    } else s_gvn[GVN_REUP]++;
    u64 st = 0;
    if (!rsx_wt_arm(vm_base + ((size_t)b << RSX_WT_BLK_SHIFT), GV_BLK, &st)) { k->st = 2; k->up_frame = s_gv_frame; return 2; }
    k->gen = __atomic_load_n(&g_rsx_wt_blkgen[b], __ATOMIC_ACQUIRE);      /* after the protect: a later write bumps it */
    memcpy(s_gv_slot[k->slot], vm_base + ((size_t)b << RSX_WT_BLK_SHIFT), GV_BLK);
    k->st = 1; k->up_frame = s_gv_frame;
    s_gvn[GVN_UP]++; s_gvn[GVN_UPBYTES] += GV_BLK;
    return 1;
}
/* [ea, ea + n): every block current (1), some must be snapshot (2: the range is copied), no room (0). */
static int gv_range(u32 ea, u32 n)
{
    const u32 b0 = ea >> RSX_WT_BLK_SHIFT, b1 = (u32)(((u64)ea + n - 1u) >> RSX_WT_BLK_SHIFT);
    int r = 1;
    for (u32 b = b0; b <= b1; b++) {
        const int k = gv_block(b);
        if (!k) return 0;
        if (k == 2) r = 2;
    }
    if (r == 2) {
        if (n > GV_SNAP) return 0;
        if (s_gv_snap_off + n > GV_SNAP) s_gv_snap_off = 0;
        memcpy(s_gv_snap + s_gv_snap_off, vm_base + ea, n);
        s_gv_snap_off += (n + 15u) & ~15u;
        s_gvn[GVN_SNAPB] += n; s_gvn[GVN_SNAPD]++;
    }
    return r;
}
static __attribute__((noinline)) void gv_dry(const rsx_vertex_layout_plan* layout)
{
    if (__builtin_expect(!s_gv_blk, 0)) {
        s_gv_blk = (gv_blk_t*)calloc(GV_BLKS, sizeof *s_gv_blk);
        s_gv_irc = (gv_irc_t*)calloc(GV_IRC, sizeof *s_gv_irc);
        s_gv_snap = (u8*)malloc(GV_SNAP);
        if (!s_gv_blk || !s_gv_irc || !s_gv_snap || rsx_wt_mode_fast() != 1) { s_gv_env = 0; return; }
        fprintf(stderr, "[gpuvtx] dry run of the GPU vertex path's CPU side: on\n");
    }
    if (g.frames != s_gv_frame) { s_gv_frame = g.frames; if (++s_gv_frames >= 600u) gv_report(); }
    s_gvn[GVN_SEEN]++;
    if (dc.n_idx != 1u || dc.n_arr || dc.inl || !layout->stride || dc.idx_mixed) { s_gvn[GVN_SHAPE]++; return; }
    const u32 prim = g.rsx.current_primitive;   /* points, lines, line strip, triangles, triangle strip */
    if (!(prim == 1u || prim == 2u || prim == 4u || prim == 5u || prim == 6u)) { s_gvn[GVN_PRIM]++; return; }
    rsx_dsp_index_array ia;
    rsx_dsp_get_index_array(&g.rsx, &ia);
    const u32 esz = ia.is_u32 ? 4u : 2u, ia_loc = ia.location ? RSX_LOCATION_MAIN : RSX_LOCATION_LOCAL;
    const int restart_en = rsx_dsp_restart_index_enabled(&g.rsx, ia.is_u32);
    if (restart_en && rsx_dsp_restart_index(&g.rsx) != (ia.is_u32 ? 0xFFFFFFFFu : 0xFFFFu)) { s_gvn[GVN_RESTART]++; return; }
    const u32 first = dc.idx[0].first, count = dc.idx[0].count;
    const u64 istart = (u64)ia.offset + (u64)first * esz, ibytes = (u64)count * esz;
    if (!count || istart + ibytes > 0x100000000ull) { s_gvn[GVN_MAP]++; return; }
    const u8* ip = eng_guest_ptr(NULL, ia_loc, (u32)istart, (u32)ibytes);
    if (!ip) { s_gvn[GVN_MAP]++; return; }
    const u32 ea_i = (u32)(ip - vm_base);
    if ((ea_i >> RSX_WT_BLK_SHIFT) != (u32)(((u64)ea_i + ibytes - 1u) >> RSX_WT_BLK_SHIFT)) { s_gvn[GVN_IEDGE]++; return; }
    const int ir = gv_range(ea_i, (u32)ibytes);
    if (!ir) { s_gvn[GVN_FULL]++; return; }
    /* the run's vertex range */
    gv_irc_t* c = &s_gv_irc[(ea_i ^ (ea_i >> 13) ^ (count * 0x9E3779B1u)) & (GV_IRC - 1u)];
    const u32 igen = s_gv_blk[ea_i >> RSX_WT_BLK_SHIFT].gen;
    u32 lo, hi;
    if (ir == 1 && c->valid && c->ea == ea_i && c->count == count && c->esz == esz && c->gen == igen) {
        lo = c->lo; hi = c->hi; s_gvn[GVN_IRC_HIT]++;
    } else {
        lo = ~0u; hi = 0; u8 rs = 0;
        if (esz == 2u) {
            for (u32 i = 0; i < count; i++) {
                const u32 v = (u32)((ip[2 * i] << 8) | ip[2 * i + 1]);
                if (restart_en && v == 0xFFFFu) { rs = 1; continue; }
                lo = v < lo ? v : lo; hi = v > hi ? v : hi;
            }
        } else {
            for (u32 i = 0; i < count; i++) {
                const u32 v = ((u32)ip[4 * i] << 24) | ((u32)ip[4 * i + 1] << 16) | ((u32)ip[4 * i + 2] << 8) | ip[4 * i + 3];
                if (restart_en && v == 0xFFFFFFFFu) { rs = 1; continue; }
                lo = v < lo ? v : lo; hi = v > hi ? v : hi;
            }
        }
        s_gvn[GVN_IRC_MISS]++; s_gvn[GVN_IBYTES] += ibytes;
        if (lo > hi) { s_gvn[GVN_SHAPE]++; return; }
        if (ir == 1) { c->ea = ea_i; c->count = count; c->esz = (u8)esz; c->lo = lo; c->hi = hi; c->gen = igen; c->restart = rs; c->valid = 1; }
    }
    /* the attributes: what the vertex shader would be told */
    const u32* R = g.rsx.regs;
    const u32 base_index = eng_idx_base(), base_off = R[0x1738u >> 2];
    u8* d = s_gv_desc;
    u32 w0 = ea_i; memcpy(d, &w0, 4); w0 = base_index | (esz << 24) | ((u32)restart_en << 28); memcpy(d + 4, &w0, 4); d += 8;
    const u32 e_lo = (lo + base_index) & 0x000FFFFFu, e_hi = (hi + base_index) & 0x000FFFFFu;
    if (e_hi < e_lo) { s_gvn[GVN_SHAPE]++; return; }   /* the 20-bit element index wraps inside the run */
    int any_snap = ir == 2;
    for (u32 slot = 0; slot < layout->count; slot++) {
        const u32 a = layout->attrs[slot] & 15u;
        const u32 fmt = R[(0x1740u >> 2) + a], off = R[(0x1680u >> 2) + a];
        const u32 type = fmt & 7u, size = (fmt >> 4) & 15u, stride = (fmt >> 8) & 255u;
        if (!type || !size) {                    /* a disabled array: the current value */
            memcpy(d, &R[(0x1C00u >> 2) + a * 4u], 16); d += 16;
            continue;
        }
        if ((fmt >> 16) > 1u) { s_gvn[GVN_DIV]++; return; }
        if (size > 4u || (type == RSX_VTX_TYPE_CMP32 && size != 1u)) { s_gvn[GVN_FMT]++; return; }
        const u32 elem = rsx_vertex_attrib_size(type, size), st = stride ? stride : elem;
        const u64 o = (u64)(off & 0x7FFFFFFFu) + base_off + (u64)e_lo * st, n = (u64)(e_hi - e_lo) * st + elem;
        if (o + n > 0x100000000ull || n > (256u << 20)) { s_gvn[GVN_MAP]++; return; }
        const u8* ap = eng_guest_ptr(NULL, off >> 31 ? RSX_LOCATION_MAIN : RSX_LOCATION_LOCAL, (u32)o, (u32)n);
        if (!ap) { s_gvn[GVN_MAP]++; return; }
        const u32 ea_a = (u32)(ap - vm_base);
        const int r = gv_range(ea_a, (u32)n);
        if (!r) { s_gvn[GVN_FULL]++; return; }
        any_snap |= r == 2;
        s_gvn[GVN_ATTRS]++; if (off >> 31) s_gvn[GVN_MAIN]++;
        const u32 dw[2] = { ea_a - e_lo * st, st | (type << 8) | (size << 12) | (a << 16) };
        memcpy(d, dw, 8); d += 8;
    }
    s_gvn[GVN_OK]++;
    if (any_snap) s_gvn[GVN_DYN]++;
    u64 h = 0;                                   /* keep the packing alive */
    for (const u8* q = s_gv_desc; q + 8 <= d; q += 8) { u64 v; memcpy(&v, q, 8); h += v; }
    s_gv_sink += h;
}
