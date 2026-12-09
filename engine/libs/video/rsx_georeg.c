/* PC renderer layer 1: the content registry of SPU-written GPU data (rsx_georeg.h). */
#include "rsx_georeg.h"
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include "../../include/ps3emu/log_first.h"

extern uint8_t* vm_base;

rsx_pcr_eng_stats g_pcr_eng;

/* ---- switches -------------------------------------------------------------------------------------------------- */
static int s_mask = -1;
int rsx_pcr_mask(void)
{
    int m = __atomic_load_n(&s_mask, __ATOMIC_RELAXED);
    if (__builtin_expect(m < 0, 0)) {
        const char* e = getenv("PS3_PC_RENDER");
        /* default 0 (2026-11-28 m08 run): only ~5-10% of index runs are SPU-written, and those change every frame
         * (0 resident buffers made); the hashing cost ~0.6 ms of SPU time a frame for no hits. PS3_PC_RENDER=1: on. */
        m = e && *e ? (int)strtol(e, NULL, 0) : 44;   /* default: 4 lists, 8 executor, 32 GPU vertex conversion (ice-tower save 204 -> 212 fps); 1, 2, 16 off (16: 1.8% hits outside the lists, and red windows on the ice-tower save) */
        if (m < 0) m = 0;
        __atomic_store_n(&s_mask, m, __ATOMIC_RELAXED);
        fprintf(stderr, "[pcr] PC renderer: PS3_PC_RENDER=%d (bit 1 geometry by content: %s; bit 2 material objects: %s;"
                " bit 4 native draw lists: %s; bit 8 native executor: %s; bit 16 material objects outside lists: %s; bit 32 GPU vertex conversion: %s)\n", m, (m & 1) ? "on" : "off", (m & 2) ? "on" : "off", (m & 4) ? "on" : "off", (m & 8) ? "on" : "off", (m & 16) ? "on" : "off", (m & 32) ? "on" : "off");
    }
    return m;
}
static int s_age = -1;          /* PS3_PC_RENDER_GEO_AGE: frames a registration stays usable */
static int s_where = -1;        /* PS3_PC_RENDER_GEO_WHERE: 1 local memory, 2 the rest (IO-mapped), 3 both */
static void gr_cfg(void)
{
    const char* a = getenv("PS3_PC_RENDER_GEO_AGE");
    s_age = a && *a ? atoi(a) : 3;
    if (s_age < 1) s_age = 1;
    const char* w = getenv("PS3_PC_RENDER_GEO_WHERE");
    s_where = w && *w ? atoi(w) : 3;
    fprintf(stderr, "[pcr] geometry registry: age %d frames, regions %s\n", s_age,
            s_where == 1 ? "local" : s_where == 2 ? "io" : "local+io");
}

/* ---- the registry ---------------------------------------------------------------------------------------------- */
typedef struct {
    uint32_t id;        /* 0 while being (re)written */
    uint32_t ea, size, frame;
    uint64_t hash;
    uint32_t dead;      /* a later PUT wrote over part of it */
    uint32_t pad;
} gr_ent;                       /* 32 bytes */
#define GR_N    (1u << 20)
#define GR_MASK (GR_N - 1u)
static gr_ent* s_ent;
static uint32_t s_next = 1;
/* granules of 16 bytes: s_top[ea >> 16] -> 4096 ids (the registration covering each granule last) */
static uint32_t* s_top[65536];
static uint32_t s_frame;
static int s_init;      /* 0 not yet, 1 ready, -1 failed */

static int gr_ready(void)
{
    int v = __atomic_load_n(&s_init, __ATOMIC_ACQUIRE);
    if (__builtin_expect(v != 0, 1)) return v > 0;
    static int lock;
    while (__atomic_exchange_n(&lock, 1, __ATOMIC_ACQUIRE)) { }
    if (!__atomic_load_n(&s_init, __ATOMIC_RELAXED)) {
        if (s_age < 0) gr_cfg();
        s_ent = (gr_ent*)calloc(GR_N, sizeof(gr_ent));
        __atomic_store_n(&s_init, s_ent ? 1 : -1, __ATOMIC_RELEASE);
        fprintf(stderr, "[pcr] geometry registry: %s (%u entries, %.0f MB)\n", s_ent ? "ready" : "NO MEMORY: off",
                GR_N, GR_N * (double)sizeof(gr_ent) / 1e6);
    }
    __atomic_store_n(&lock, 0, __ATOMIC_RELEASE);
    return __atomic_load_n(&s_init, __ATOMIC_ACQUIRE) > 0;
}

static uint32_t* gr_page(uint32_t ea, int make)
{
    uint32_t* p = __atomic_load_n(&s_top[ea >> 16], __ATOMIC_ACQUIRE);
    if (p || !make) return p;
    uint32_t* n = (uint32_t*)calloc(4096, sizeof(uint32_t));
    if (!n) return NULL;
    uint32_t* exp = NULL;
    if (!__atomic_compare_exchange_n(&s_top[ea >> 16], &exp, n, 0, __ATOMIC_ACQ_REL, __ATOMIC_ACQUIRE)) { free(n); return exp; }
    return n;
}

/* 64-bit content hash, four independent lanes (the SPU threads run it on every registered PUT) */
static inline uint64_t gr_fold(uint64_t h)
{
    h ^= h >> 33; h *= 0xFF51AFD7ED558CCDull; h ^= h >> 33; h *= 0xC4CEB9FE1A85EC53ull; h ^= h >> 33;
    return h;
}
static uint64_t gr_hash(const uint8_t* p, uint32_t n)
{
    uint64_t a = 0x9E3779B97F4A7C15ull ^ n, b = 0xBF58476D1CE4E5B9ull, c = 0x94D049BB133111EBull, d = 0x2545F4914F6CDD1Dull;
    uint32_t i = 0;
    for (; i + 32 <= n; i += 32) {
        uint64_t w[4]; memcpy(w, p + i, 32);
        a = (a ^ w[0]) * 0x9FB21C651E98DF25ull; a ^= a >> 29;
        b = (b ^ w[1]) * 0x9FB21C651E98DF25ull; b ^= b >> 29;
        c = (c ^ w[2]) * 0x9FB21C651E98DF25ull; c ^= c >> 29;
        d = (d ^ w[3]) * 0x9FB21C651E98DF25ull; d ^= d >> 29;
    }
    for (; i + 8 <= n; i += 8) { uint64_t w; memcpy(&w, p + i, 8); a = (a ^ w) * 0x9FB21C651E98DF25ull; a ^= a >> 29; }
    for (; i < n; i++) { b = (b ^ p[i]) * 0x100000001B3ull; }
    return gr_fold(a ^ gr_fold(b + 0x632BE59BD9B4E019ull) ^ gr_fold(c ^ 0x8CB92BA72F3D8DD7ull) ^ gr_fold(d + n));
}

/* Thread-local counters, flushed into the globals every 512 PUTs (no shared cache line per PUT). */
static uint64_t s_puts, s_bytes, s_ns, s_kills, s_skipped;
static _Thread_local uint64_t t_puts, t_bytes, t_ns, t_kills;
static inline uint64_t gr_now(void)
{
    struct timespec ts; timespec_get(&ts, TIME_UTC);
    return (uint64_t)ts.tv_sec * 1000000000ull + (uint64_t)ts.tv_nsec;
}

void rsx_georeg_note_put(uint32_t ea, uint32_t size)
{
    if (__builtin_expect(!(rsx_pcr_mask() & 1), 0)) return;
    if (size < 16u || size > 0x40000u || (ea & 15u)) return;
    if (__builtin_expect(s_where < 0, 0)) gr_cfg();
    const int local = ea >= 0xC0000000u && ea < 0xD0000000u;
    if (!((local ? 1 : 2) & s_where)) { __atomic_fetch_add(&s_skipped, 1, __ATOMIC_RELAXED); return; }
    if (!gr_ready() || !vm_base) return;
    const int timed = (t_puts & 63u) == 0;       /* 1 PUT in 64 timed: the cost of the layer on the SPU threads */
    const uint64_t t0 = timed ? gr_now() : 0;
    const uint64_t h = gr_hash(vm_base + ea, size);
    uint32_t id = __atomic_fetch_add(&s_next, 1u, __ATOMIC_RELAXED);
    if (!id) id = __atomic_fetch_add(&s_next, 1u, __ATOMIC_RELAXED);
    gr_ent* e = &s_ent[id & GR_MASK];
    __atomic_store_n(&e->id, 0u, __ATOMIC_RELEASE);           /* readers of the old id see it change */
    e->ea = ea; e->size = size; e->hash = h;
    e->frame = __atomic_load_n(&s_frame, __ATOMIC_RELAXED);
    __atomic_store_n(&e->dead, 0u, __ATOMIC_RELAXED);
    __atomic_store_n(&e->id, id, __ATOMIC_RELEASE);
    /* the granules: this registration now, and whatever it covered part of is dead */
    uint32_t last_old = 0;
    const uint32_t g0 = ea >> 4, g1 = (ea + size - 1u) >> 4;
    for (uint32_t g = g0; g <= g1; ) {
        uint32_t* pg = gr_page(g << 4, 1);
        const uint32_t gend = ((g | 4095u) < g1) ? (g | 4095u) : g1;
        if (!pg) { g = gend + 1u; continue; }
        for (; g <= gend; g++) {
            /* a plain load and store (no locked exchange: ~650k granules a frame): two PUTs into the same bytes at
             * once would be a race in the game itself */
            const uint32_t old = __atomic_load_n(&pg[g & 4095u], __ATOMIC_RELAXED);
            __atomic_store_n(&pg[g & 4095u], id, __ATOMIC_RELAXED);
            if (old && old != last_old) {
                last_old = old;
                gr_ent* o = &s_ent[old & GR_MASK];
                if (__atomic_load_n(&o->id, __ATOMIC_ACQUIRE) == old) {
                    /* wholly covered or not: the older one no longer describes its bytes */
                    __atomic_store_n(&o->dead, 1u, __ATOMIC_RELAXED);
                    t_kills++;
                }
            }
        }
    }
    t_puts++; t_bytes += size;
    if (timed) t_ns += (gr_now() - t0) * 64u;
    if ((t_puts & 511u) == 0) {
        __atomic_fetch_add(&s_puts, 512u, __ATOMIC_RELAXED);
        __atomic_fetch_add(&s_bytes, t_bytes, __ATOMIC_RELAXED);
        __atomic_fetch_add(&s_ns, t_ns, __ATOMIC_RELAXED);
        __atomic_fetch_add(&s_kills, t_kills, __ATOMIC_RELAXED);
        t_bytes = t_ns = t_kills = 0;
    }
}

/* One registration covering ea, fresh and alive; *why = the failure (1 unregistered, 2 old, 3 dead). */
static const gr_ent* gr_find(uint32_t ea, uint32_t now, gr_ent* out, int* why)
{
    uint32_t* pg = gr_page(ea, 0);
    const uint32_t id = pg ? __atomic_load_n(&pg[(ea >> 4) & 4095u], __ATOMIC_ACQUIRE) : 0u;
    if (!id) { *why = 1; return NULL; }
    const gr_ent* e = &s_ent[id & GR_MASK];
    if (__atomic_load_n(&e->id, __ATOMIC_ACQUIRE) != id) { *why = 1; return NULL; }
    out->ea = e->ea; out->size = e->size; out->frame = e->frame; out->hash = e->hash;
    const uint32_t dead = __atomic_load_n(&e->dead, __ATOMIC_ACQUIRE);
    if (__atomic_load_n(&e->id, __ATOMIC_ACQUIRE) != id) { *why = 1; return NULL; }   /* rewritten meanwhile */
    if (dead) { *why = 3; return NULL; }
    if (now - out->frame > (uint32_t)s_age) { *why = 2; return NULL; }
    if (ea < out->ea || ea - out->ea >= out->size) { *why = 1; return NULL; }
    return e;
}

int rsx_georeg_span(uint32_t ea, uint32_t len, uint64_t* cid)
{
    if (!len || __atomic_load_n(&s_init, __ATOMIC_ACQUIRE) <= 0) return 0;
    if ((uint64_t)ea + len > 0x100000000ull) return 0;
    const uint32_t now = __atomic_load_n(&s_frame, __ATOMIC_RELAXED);
    gr_ent r; int why = 0;
    if (!gr_find(ea, now, &r, &why)) {
        if (why == 1) g_pcr_eng.span_unreg++; else if (why == 2) g_pcr_eng.span_old++; else g_pcr_eng.span_dead++;
        return 0;
    }
    uint64_t h = gr_fold(r.hash ^ ((uint64_t)r.size << 32) ^ (ea - r.ea)) ^ ((uint64_t)len * 0x9E3779B97F4A7C15ull);
    uint32_t end = r.ea + r.size;                 /* the bytes covered so far end here */
    const uint32_t want = ea + len;
    for (int step = 0; end < want; step++) {
        if (step >= 64) { g_pcr_eng.span_gap++; return 0; }
        if (!gr_find(end, now, &r, &why) || r.ea != end) {
            if (why == 2) g_pcr_eng.span_old++; else if (why == 3) g_pcr_eng.span_dead++; else g_pcr_eng.span_gap++;
            return 0;
        }
        h = gr_fold(h ^ r.hash ^ ((uint64_t)r.size << 40));
        end = r.ea + r.size;
    }
    g_pcr_eng.span_ok++;
    *cid = h ? h : 1u;
    return 1;
}

void rsx_georeg_frame(uint32_t frame)
{
    __atomic_store_n(&s_frame, frame, __ATOMIC_RELAXED);
    if (!(rsx_pcr_mask() & 1) || frame % 600u) return;
    static uint64_t p_puts, p_bytes, p_ns, p_kills, p_skip;
    const uint64_t puts = __atomic_load_n(&s_puts, __ATOMIC_RELAXED), bytes = __atomic_load_n(&s_bytes, __ATOMIC_RELAXED),
                   ns = __atomic_load_n(&s_ns, __ATOMIC_RELAXED), kills = __atomic_load_n(&s_kills, __ATOMIC_RELAXED),
                   skip = __atomic_load_n(&s_skipped, __ATOMIC_RELAXED);
    static rsx_pcr_eng_stats pe;
    const rsx_pcr_eng_stats c = g_pcr_eng;
    const double f = 600.0;
#define D(x) ((double)(c.x - pe.x) / f)
    const double lk = D(span_ok) + D(span_unreg) + D(span_old) + D(span_dead) + D(span_gap);
    fprintf(stderr, "[pcr] geo 600 frames (frame %u), per frame: SPU PUTs %.0f (%.2f MB, hashed in %.3f ms of SPU time, "
            "%.0f overwrote older, %.0f outside the regions) | span lookups %.0f: ok %.1f%%, unregistered %.0f, old %.0f, "
            "dead %.0f, gap %.0f | vertex cache: by content %.0f (hits %.0f, new resident %.0f), by address %.0f | "
            "index cache: by content %.0f (hits %.0f), by address %.0f | pair memo by content: hits %.0f, no way %.0f, "
            "stale %.0f, changed %.0f, noted %.0f\n",
            frame, (double)(puts - p_puts) / f, (double)(bytes - p_bytes) / f / 1e6, (double)(ns - p_ns) / f / 1e6,
            (double)(kills - p_kills) / f, (double)(skip - p_skip) / f,
            lk, lk ? 100.0 * D(span_ok) / lk : 0.0, D(span_unreg), D(span_old), D(span_dead), D(span_gap),
            D(vc_geo), D(vc_geo_hit), D(vc_geo_new), D(vc_addr), D(ic_geo), D(ic_geo_hit), D(ic_addr),
            D(pair_geo_hit), D(pair_geo_miss), D(pair_geo_stale), D(pair_geo_changed), D(pair_geo_noted));
#undef D
    pe = c; p_puts = puts; p_bytes = bytes; p_ns = ns; p_kills = kills; p_skip = skip;
}
