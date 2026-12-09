/* PC renderer, layer 1 (PS3_PC_RENDER bit 1): the content registry of SPU-written GPU data.
 *
 * On the PS3 the SPUs build most of a frame's geometry: the geometry job decompresses each mesh segment, skins and
 * culls it and writes the result into a ring in GPU-visible memory, at a new place every frame. The draw engine's
 * vertex and index caches are keyed by guest address, so those meshes missed every frame and were decoded, remapped,
 * converted and uploaded again although their bytes had not changed.
 *
 * This registry names each SPU PUT into GPU-visible memory by its content, hashed on the SPU thread right after the
 * copy (in parallel, off the RSX thread). The draw engine asks it for a draw's spans: when every byte of a span came
 * from PUTs made in the last few frames and not overwritten since, the span gets a content id, and the caches key on
 * that id instead of the address -- the same mesh hits its cache entry (and its resident GPU buffer) the next frame,
 * wherever the ring put it.
 *
 * Guarantees: a content id names the bytes exactly (64-bit hashes of every PUT the span covers, the offset into the
 * first and the length); a PUT over part of an older registration kills it; a registration older than
 * PS3_PC_RENDER_GEO_AGE frames (default 3) is not used, so memory the PPU rewrites later (streaming) falls back to the
 * address path. Not seen by the registry: PPU stores into a span that was SPU-written within those frames. */
#pragma once
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* PS3_PC_RENDER (bitmask, default 2): bit 1 = this layer (OFF by default since the first m08 run: SPU-written
 * geometry is a small, truly dynamic share of the draws, so it found nothing to reuse and cost SPU time);
 * bit 2 = material objects (rsx_draw_delta.inc, default on); 0 = every PC-renderer layer off. */
int rsx_pcr_mask(void);

/* An SPU PUT of [ea, ea+size) has completed (the bytes are in guest memory). Any thread. */
void rsx_georeg_note_put(uint32_t ea, uint32_t size);

/* [ea, ea+len) wholly SPU-written, fresh and intact: 1 and its content id; else 0. RSX thread. */
int rsx_georeg_span(uint32_t ea, uint32_t len, uint64_t* cid);

/* The engine's frame counter, at every present (ages and the log). */
void rsx_georeg_frame(uint32_t frame);

/* The draw engine's counters for the [pcr] line (added to the registry's own). */
typedef struct {
    uint64_t vc_geo, vc_geo_hit, vc_geo_new, vc_addr;      /* vertex-cache probes by content / their hits / new resident buffers / by address */
    uint64_t ic_geo, ic_geo_hit, ic_addr;                  /* index-cache probes by content / hits / by address */
    uint64_t span_ok, span_unreg, span_old, span_dead, span_gap;   /* lookups and why they failed */
    uint64_t pair_geo_hit, pair_geo_miss, pair_geo_stale, pair_geo_changed, pair_geo_noted;   /* the pair memo by content */
} rsx_pcr_eng_stats;
extern rsx_pcr_eng_stats g_pcr_eng;

#ifdef __cplusplus
}
#endif
