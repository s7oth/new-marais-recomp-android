/* ps3recomp - [up] vk_upscale.inc's diagnostic, included where the draw state is declared. */
/* PS3RECOMP_UP_LOG=<composite #> (diagnostic): every draw into a display buffer (and its texture units) from
 * that composite on, for two frames' worth of composites, at most 200 lines. */
static void vk_up_log_draw(const vk_eng_obj* rt0, const vk_eng_pipe* P, u32 draw_w, u32 draw_h)
{
    static int at = -2;
    static u32 lines;
    if (at == -2) { const char* e = getenv("PS3RECOMP_UP_LOG"); at = e && *e ? atoi(e) : -1; }
    if (at < 0 || s_up.n_comp < (u32)at || s_up.n_comp > (u32)at + 2u || lines >= 200u) return;
    lines++;
    char tx[256]; int n = 0; tx[0] = 0;
    for (u32 u = 0; u < 16u && n < 200; u++) {
        if (!((s_e2.tex_mask >> u) & 1u)) continue;
        const vk_eng_obj* t = vk_eng_get(s_e2.tex[u], VK_ENG_COLOR);
        if (!t) t = vk_eng_get(s_e2.tex[u], VK_ENG_TEXTURE);
        n += snprintf(tx + n, sizeof tx - (size_t)n, " u%u=%u:%ux%u/s%u", u, s_e2.tex[u], t ? t->w : 0u, t ? t->h : 0u, t ? (u32)t->scaled : 9u);
    }
    VK_LOG("[uplog] comp %u pend %u rt %u (%ux%u s%u) fb %ux%u depth %u fs %016llx vp %s %.0f,%.0f %.0fx%.0f sc %s %u,%u %ux%u wpos %u fbf 0x%X%s\n",
           s_up.n_comp, s_up.pending, s_eng_bound.rt[0], rt0->w, rt0->h, (u32)rt0->scaled, draw_w, draw_h, s_eng_bound.depth,
           (unsigned long long)P->key[1].a, s_e2.have_vp ? "on" : "off", (double)s_e2.vp[0], (double)s_e2.vp[1], (double)s_e2.vp[2], (double)s_e2.vp[3],
           s_e2.have_sc ? "on" : "off", s_e2.sc[0], s_e2.sc[1], s_e2.sc[2], s_e2.sc[3], (u32)P->res_wpos, P->fbf_mask, tx);
}
