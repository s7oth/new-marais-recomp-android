/* input_probe.inc -- press-to-photon probe (PS3_INPUT_PROBE=1; off by default: every
 * entry point is one predictable branch on a cached flag). Included by cellPad.c,
 * which owns pad_now_us(); the other halves call the ilp_* entry points
 * (cellGcmSys.c: the flip the game writes; rsx_vulkan_backend.c: the flip walked,
 * queued, submitted, shown). Map: work/maps/input-latency.md section 5.
 *
 * Per frame (index = flips the game has written so far):
 *   read      the first pad read of the frame (cellPadGetData port 0, main thread)
 *   built     the frame's flip written into the FIFO (main thread, _cellGcmSetFlipCommand)
 *   walked    the draw engine reached that flip (B, top of the backend's flip)
 *   queued    B handed the present on (after the FPS cap's sleep)
 *   submitted vkQueuePresentKHR returned (the recording worker, or B on the sync path)
 *   shown     vkWaitForPresentKHR returned for its present id (the backend's waiter
 *             thread; VK_KHR_present_wait, enabled only while the probe is on)
 * Per event: host = when a host thread first saw a change (the controller thread's
 * pass, a virtual-pad step, a raw mouse message) -> the read whose packet changed.
 * Flips are matched in FIFO order (one walk per written flip; the buffer ids are
 * compared, a mismatch is counted). Every PS3_INPUT_PROBE_S seconds (10) and at the
 * end, one "[inprobe]" line per stage on stderr: n, p50 / p90 / p99 / max in us. */
#include <stdlib.h>

#define ILP_N 1024u                    /* frames kept in flight (a power of two) */
#define ILP_S 8192u                    /* samples per stage per report window */
enum { ILP_G, ILP_R, ILP_B, ILP_C, ILP_V1, ILP_V2, ILP_T, ILP_Ts, ILP_H, ILP_E, ILP_K, ILP_NST };
static const char* const ilp_names[ILP_NST] = {
    "G  read->built (main builds the frame)", "R  built->taken (the RSX loop takes the flip)",
    "B  taken->drawn (draw engine ends the frame)", "C  drawn->queued (FPS cap sleep)",
    "V1 queued->submitted (worker postfx+submit)",
    "V2 submitted->shown (GPU + present mode)", "T  read->shown", "Ts read->submitted",
    "H  host event->read", "E  host event->shown", "K  read->free camera step",
};
typedef struct {
    unsigned long long read, built, walked, drawn, queued, submitted, host;
    unsigned tag, id, io;              /* tag: the frame index + 1 (0 = empty); id: buffer id; io: the flip
                                          marker's FIFO offset (~0 = a flip outside the FIFO) */
} ilp_frame;
static ilp_frame          s_ilp[ILP_N];
static volatile unsigned  s_ilp_written, s_ilp_walked, s_ilp_subm;   /* main / B / submitter */
static volatile unsigned long long s_ilp_pending_host;               /* earliest unread host event */
static volatile unsigned  s_ilp_walk_idx = ~0u;                      /* B: the frame just walked */
static volatile unsigned  s_ilp_q[ILP_N];                            /* walked frames waiting for submit */
static volatile unsigned  s_ilp_qw, s_ilp_qr;
static volatile unsigned  s_ilp_mis, s_ilp_lost, s_ilp_drop;
static volatile unsigned  s_ilp_cam_in, s_ilp_cam_out, s_ilp_cam_late;   /* camera steps inside / outside the tick */
static volatile int       s_ilp_in_tick;
static unsigned           s_ilp_cam_idx = ~0u;
static volatile unsigned  s_ilp_last_read_idx = ~0u;   /* main: the frame of the latest pad read */
static unsigned long long s_ilp_last_read_t;
static volatile int       s_ilp_have_shown;
static unsigned           s_ilp_smp[ILP_NST][ILP_S];
static unsigned           s_ilp_ns[ILP_NST];
static volatile char      s_ilp_lock;
static unsigned long long s_ilp_t_report;
static int                s_ilp_on = -1;
static unsigned long long s_ilp_period_us = 10000000ull;

void ilp_report_final(void);
int ilp_on(void)
{
    if (s_ilp_on < 0) {
        const char* e = getenv("PS3_INPUT_PROBE");
        s_ilp_on = e && *e && *e != '0';
        const char* p = getenv("PS3_INPUT_PROBE_S");
        if (p && atof(p) > 0.5) s_ilp_period_us = (unsigned long long)(atof(p) * 1e6);
        if (s_ilp_on) atexit(ilp_report_final);
        if (s_ilp_on) fprintf(stderr, "[inprobe] on: press-to-photon stages every %.0f s (work/maps/input-latency.md)\n",
                              (double)s_ilp_period_us / 1e6);
    }
    return s_ilp_on;
}
unsigned long long ilp_now_us(void) { return pad_now_us(); }

static void ilp_lock(void)   { while (__atomic_test_and_set(&s_ilp_lock, __ATOMIC_ACQUIRE)) { } }
static void ilp_unlock(void) { __atomic_clear(&s_ilp_lock, __ATOMIC_RELEASE); }
static void ilp_add(int st, unsigned long long a, unsigned long long b)
{
    if (!a || !b || b < a) return;
    const unsigned long long d = b - a;
    if (d > 2000000ull) return;        /* > 2 s: a pause / a load, not latency */
    if (s_ilp_ns[st] < ILP_S) s_ilp_smp[st][s_ilp_ns[st]++] = (unsigned)d;
}
static int ilp_cmp(const void* a, const void* b)
{
    const unsigned x = *(const unsigned*)a, y = *(const unsigned*)b;
    return x < y ? -1 : x > y;
}
static void ilp_report_locked(unsigned long long now, int final)
{
    const double secs = s_ilp_t_report ? (double)(now - s_ilp_t_report) / 1e6 : 0.0;
    fprintf(stderr, "[inprobe] %s%.1f s: frames %u, flips written %u walked %u, built but never walked %u, "
                    "walked flips with no written match %u, walked but not presented %u, present wait %s\n",
            final ? "final " : "", secs, s_ilp_ns[ILP_Ts], s_ilp_written, s_ilp_walked, s_ilp_drop, s_ilp_mis, s_ilp_lost,
            s_ilp_have_shown ? "yes" : "no (V2/T/E empty)");
    if (s_ilp_cam_in + s_ilp_cam_out + s_ilp_cam_late)
        fprintf(stderr, "[inprobe]   free camera steps: %u inside the world tick (0x32E030) of the frame whose pad it read, "
                        "%u in that frame outside the tick, %u AFTER that frame's flip (its view is drawn one frame later)\n",
                s_ilp_cam_in, s_ilp_cam_out, s_ilp_cam_late);
    for (int st = 0; st < ILP_NST; st++) {
        const unsigned n = s_ilp_ns[st];
        if (!n) continue;
        qsort(s_ilp_smp[st], n, sizeof(unsigned), ilp_cmp);
        const unsigned* v = s_ilp_smp[st];
        fprintf(stderr, "[inprobe]   %-44s n %5u  p50 %7u  p90 %7u  p99 %7u  max %7u us\n", ilp_names[st], n,
                v[n / 2], v[n * 9 / 10], v[n * 99 / 100], v[n - 1]);
        s_ilp_ns[st] = 0;
    }
    s_ilp_t_report = now;
}
static void ilp_maybe_report(unsigned long long now)
{
    if (!s_ilp_t_report) { s_ilp_t_report = now; return; }
    if (now - s_ilp_t_report >= s_ilp_period_us) ilp_report_locked(now, 0);
}
void ilp_report_final(void)
{
    if (!ilp_on()) return;
    /* at exit: a thread ended inside the lock must not hang the exit, so try for ~1 ms only */
    for (int i = 0; i < 100000; i++)
        if (!__atomic_test_and_set(&s_ilp_lock, __ATOMIC_ACQUIRE)) { ilp_report_locked(ilp_now_us(), 1); ilp_unlock(); return; }
}

/* a host thread saw new input (keeps the earliest one not yet read) */
void ilp_host_event(unsigned long long t)
{
    if (!ilp_on()) return;
    unsigned long long cur = __atomic_load_n(&s_ilp_pending_host, __ATOMIC_RELAXED);
    /* an event no read took within 100 ms changed nothing the game sees (a stick inside the dead
     * zone, an input the map ignores): dropped, so it cannot stand in for this one */
    while ((!cur || t - cur > 100000ull) &&
           !__atomic_compare_exchange_n(&s_ilp_pending_host, &cur, t, 0, __ATOMIC_RELEASE, __ATOMIC_RELAXED)) { }
}
/* the game's pad read (port 0); changed = the packet differs from the last one */
static void ilp_pad_read(int changed)
{
    if (!ilp_on()) return;
    const unsigned idx = __atomic_load_n(&s_ilp_written, __ATOMIC_ACQUIRE);
    ilp_frame* f = &s_ilp[idx & (ILP_N - 1u)];
    const unsigned long long now = ilp_now_us();
    if (f->tag != idx + 1u) { memset(f, 0, sizeof *f); f->read = now; f->tag = idx + 1u; }
    if (s_ilp_last_read_idx != idx) { s_ilp_last_read_t = now; s_ilp_last_read_idx = idx; }
    if (changed && !f->host) {
        const unsigned long long h = __atomic_exchange_n(&s_ilp_pending_host, 0ull, __ATOMIC_ACQ_REL);
        if (h && h <= now && now - h < 100000ull) f->host = h;
    }
}
/* main: the world tick 0x32E030 (cheats.cpp hooks it while the probe is on) */
void ilp_tick(int enter) { if (ilp_on()) s_ilp_in_tick = enter; }
/* main: the free camera's input step 0x7E0A4 (cheats.cpp's hook_free_cam); K = read -> step */
void ilp_camera(void)
{
    if (!ilp_on()) return;
    const unsigned w = __atomic_load_n(&s_ilp_written, __ATOMIC_ACQUIRE);
    const unsigned ridx = s_ilp_last_read_idx;
    if (ridx == ~0u) return;
    if (w > ridx) s_ilp_cam_late++;          /* the frame that read the pad has already flipped */
    else if (s_ilp_in_tick) s_ilp_cam_in++;
    else s_ilp_cam_out++;
    if (s_ilp_cam_idx != ridx) {            /* K: that read -> the camera step */
        s_ilp_cam_idx = ridx;
        ilp_lock();
        ilp_add(ILP_K, s_ilp_last_read_t, ilp_now_us());
        ilp_unlock();
    }
}
/* main: the game's flip for the frame being built went into the FIFO */
void ilp_flip_written(unsigned buffer_id, unsigned io)
{
    if (!ilp_on()) return;
    const unsigned idx = __atomic_load_n(&s_ilp_written, __ATOMIC_RELAXED);
    ilp_frame* f = &s_ilp[idx & (ILP_N - 1u)];
    if (f->tag != idx + 1u) { memset(f, 0, sizeof *f); f->tag = idx + 1u; }   /* a frame with no pad read */
    f->id = buffer_id;
    f->io = io;
    f->built = ilp_now_us();
    __atomic_store_n(&s_ilp_written, idx + 1u, __ATOMIC_RELEASE);
}
/* the RSX side executes the flip marker at FIFO offset io (B with the split RSX, else the
 * walker): matched to the oldest written frame not yet walked whose marker sits there
 * (the FIFO runs in order, so frames before it that never match had no FIFO flip) */
void ilp_flip_walked_at(unsigned io)
{
    if (!ilp_on()) return;
    const unsigned w = __atomic_load_n(&s_ilp_written, __ATOMIC_ACQUIRE);
    unsigned idx = s_ilp_walked;
    if (w - idx > ILP_N / 2u) idx = w - ILP_N / 2u;   /* far behind: only the recent ones */
    for (; idx < w; idx++) {
        ilp_frame* f = &s_ilp[idx & (ILP_N - 1u)];
        if (f->tag == idx + 1u && f->io == io) break;
    }
    if (idx >= w) { s_ilp_mis++; return; }
    s_ilp_drop += idx - s_ilp_walked > ILP_N ? 0u : idx - s_ilp_walked;
    s_ilp_walked = idx + 1u;
    if (s_ilp_walk_idx != ~0u && s_ilp_walk_idx != idx) s_ilp_lost++;   /* walked, never presented */
    s_ilp[idx & (ILP_N - 1u)].walked = ilp_now_us();
    s_ilp_walk_idx = idx;
}
/* the RSX loop took a pending flip (cellGcm_take_flip_pending): the present of the newest
 * frame written so far starts. inFAMOUS 2's flips are import flips (the HLE sets the pending
 * flag at once, no FIFO marker), so this, not the FIFO walk, is where a frame meets its present. */
void ilp_flip_taken(void)
{
    if (!ilp_on()) return;
    const unsigned w = __atomic_load_n(&s_ilp_written, __ATOMIC_ACQUIRE);
    if (!w || w - 1u < s_ilp_walked) { s_ilp_mis++; return; }
    const unsigned idx = w - 1u;
    s_ilp_drop += idx - s_ilp_walked > ILP_N ? 0u : idx - s_ilp_walked;
    s_ilp_walked = w;
    s_ilp[idx & (ILP_N - 1u)].walked = ilp_now_us();
    const unsigned prev = __atomic_exchange_n(&s_ilp_walk_idx, idx, __ATOMIC_ACQ_REL);
    if (prev != ~0u) s_ilp_lost++;   /* taken, never presented */
}
/* B: the backend's present begins (the draw engine has run the frame's draws) */
void ilp_present_drawn(void)
{
    if (!ilp_on()) return;
    const unsigned idx = __atomic_load_n(&s_ilp_walk_idx, __ATOMIC_ACQUIRE);
    if (idx != ~0u) s_ilp[idx & (ILP_N - 1u)].drawn = ilp_now_us();
}
/* B: the present was handed on (after the cap's sleep); queues the frame for the submitter */
void ilp_present_queued(void)
{
    if (!ilp_on() || __atomic_load_n(&s_ilp_walk_idx, __ATOMIC_ACQUIRE) == ~0u) return;
    s_ilp[__atomic_load_n(&s_ilp_walk_idx, __ATOMIC_ACQUIRE) & (ILP_N - 1u)].queued = ilp_now_us();
    const unsigned w = s_ilp_qw;
    s_ilp_q[w & (ILP_N - 1u)] = __atomic_exchange_n(&s_ilp_walk_idx, ~0u, __ATOMIC_ACQ_REL);
    __atomic_store_n(&s_ilp_qw, w + 1u, __ATOMIC_RELEASE);
}
/* the submitter, before vkQueuePresentKHR: the id the next ilp_present_submitted returns
 * (0 = no frame queued / no present wait) -- for VkPresentIdKHR */
unsigned long long ilp_present_peek(void)
{
    if (!ilp_on() || !s_ilp_have_shown) return 0;
    const unsigned r = s_ilp_qr;
    if (r == __atomic_load_n(&s_ilp_qw, __ATOMIC_ACQUIRE)) return 0;
    return (unsigned long long)s_ilp_q[r & (ILP_N - 1u)] + 1ull;
}
/* the submitter (worker or B): vkQueuePresentKHR returned (shown_possible = it went to the
 * swapchain). Returns the present id to wait for (0 = none). */
unsigned long long ilp_present_submitted(int shown_possible)
{
    if (!ilp_on()) return 0;
    const unsigned r = s_ilp_qr;
    if (r == __atomic_load_n(&s_ilp_qw, __ATOMIC_ACQUIRE)) return 0;
    __atomic_store_n(&s_ilp_qr, r + 1u, __ATOMIC_RELEASE);
    const unsigned idx = s_ilp_q[r & (ILP_N - 1u)];
    ilp_frame* f = &s_ilp[idx & (ILP_N - 1u)];
    f->submitted = ilp_now_us();
    if (!shown_possible) s_ilp_lost++;
    if (!s_ilp_have_shown || !shown_possible) {   /* no present wait: the frame ends here */
        ilp_lock();
        ilp_add(ILP_G, f->read, f->built);  ilp_add(ILP_R, f->built, f->walked);
        ilp_add(ILP_B, f->walked, f->drawn); ilp_add(ILP_C, f->drawn, f->queued); ilp_add(ILP_V1, f->queued, f->submitted);
        ilp_add(ILP_Ts, f->read, f->submitted); ilp_add(ILP_H, f->host, f->read);
        ilp_maybe_report(f->submitted);
        ilp_unlock();
        return 0;
    }
    return (unsigned long long)idx + 1ull;   /* present ids start at 1 and only grow */
}
void ilp_set_present_wait(int on) { s_ilp_have_shown = on; }
/* the waiter thread: present id `pid` reached the display at t (0 = it never did) */
void ilp_present_shown(unsigned long long pid, unsigned long long t)
{
    if (!ilp_on() || !pid) return;
    const unsigned idx = (unsigned)(pid - 1ull);
    ilp_frame* f = &s_ilp[idx & (ILP_N - 1u)];
    if (f->tag != idx + 1u) { s_ilp_mis++; return; }
    ilp_lock();
    ilp_add(ILP_G, f->read, f->built);  ilp_add(ILP_R, f->built, f->walked);
    ilp_add(ILP_B, f->walked, f->drawn); ilp_add(ILP_C, f->drawn, f->queued); ilp_add(ILP_V1, f->queued, f->submitted);
    ilp_add(ILP_Ts, f->read, f->submitted); ilp_add(ILP_H, f->host, f->read);
    if (t) { ilp_add(ILP_V2, f->submitted, t); ilp_add(ILP_T, f->read, t); ilp_add(ILP_E, f->host, t); }
    else s_ilp_lost++;
    ilp_maybe_report(t ? t : f->submitted);
    ilp_unlock();
}
