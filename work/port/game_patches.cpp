/*
 * PS3_PATCHES="Skip Intro,Extended FOV": community patches, read from the
 * player's own RPCS3 patch file and applied to guest memory right after the
 * EBOOT is loaded, before the game runs. Nothing is shipped with the port:
 * the file is RPCS3's (its patch manager downloads it), the patches are their
 * authors' (credited in the log).
 *
 * Only the block of this EBOOT counts: RPCS3 keys patches by "PPU-<sha1>",
 * the SHA-1 of the ELF's program headers and LOAD segments (RPCS3's
 * ppu_load_exec), computed here the same way. A static recompilation runs the
 * game's code from the translation, so only patches to DATA take effect at
 * load time; inFAMOUS 2's three (Skip Intro: the splash movie's name string;
 * Extended FOV: a float; Disable Mesh Trimming: a table word) all are.
 *
 *   PS3_PATCHES=<name>[,<name>...]   patch names as in the file (case-insensitive)
 *   PS3_PATCH_YML=<path>             default: RPCS3's patches/patch.yml
 */
#if defined(__APPLE__)
#include <CommonCrypto/CommonDigest.h>
#else
#include "sha1_portable.h"   /* CC_SHA1_* on Windows/Linux */
#endif
#include <ctype.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <string>
#include <vector>

/* C linkage: the toolkit defines vm_base in C. Itanium (macOS) does not mangle
 * namespace-scope variables, so a plain C++ extern links there; the MSVC ABI
 * does (?vm_base@@3PEAEEA), so on Windows it must say extern "C". */
extern "C" uint8_t* vm_base;

namespace {

bool ppu_hash(const char* elf_path, char out[41])
{
    FILE* f = fopen(elf_path, "rb");
    if (!f) return false;
    std::vector<uint8_t> d;
    { uint8_t buf[1 << 16]; size_t n;
      while ((n = fread(buf, 1, sizeof buf, f)) > 0) d.insert(d.end(), buf, buf + n); }
    fclose(f);
    auto be16 = [&](size_t o) { return (uint32_t)d[o] << 8 | d[o + 1]; };
    auto be32 = [&](size_t o) { return (uint32_t)be16(o) << 16 | be16(o + 2); };
    auto be64 = [&](size_t o) { return (uint64_t)be32(o) << 32 | be32(o + 4); };
    if (d.size() < 0x40 || memcmp(d.data(), "\x7f" "ELF", 4)) return false;
    const uint64_t phoff = be64(0x20);
    const uint32_t phentsize = be16(0x36), phnum = be16(0x38);
    CC_SHA1_CTX c;
    CC_SHA1_Init(&c);
    for (uint32_t i = 0; i < phnum; i++) {
        const size_t o = phoff + (size_t)i * phentsize;
        if (o + 56 > d.size()) return false;
        CC_SHA1_Update(&c, &d[o], 4);       /* p_type, big-endian as stored */
        CC_SHA1_Update(&c, &d[o + 4], 4);   /* p_flags */
        const uint64_t off = be64(o + 8), vaddr = be64(o + 16), filesz = be64(o + 32), memsz = be64(o + 40);
        if (be32(o) == 1 && memsz) {
            if (off + filesz > d.size()) return false;
            CC_SHA1_Update(&c, &d[o + 16], 8);   /* p_vaddr */
            CC_SHA1_Update(&c, &d[o + 40], 8);   /* p_memsz */
            CC_SHA1_Update(&c, &d[off], (CC_LONG)filesz);
            (void)vaddr;
        }
    }
    unsigned char md[CC_SHA1_DIGEST_LENGTH];
    CC_SHA1_Final(md, &c);
    for (int i = 0; i < CC_SHA1_DIGEST_LENGTH; i++) snprintf(out + 2 * i, 3, "%02x", md[i]);
    return true;
}

std::string lower(std::string s) { for (auto& ch : s) ch = (char)tolower((unsigned char)ch); return s; }
std::string trim(std::string s)
{
    size_t a = s.find_first_not_of(" \t\r\""), b = s.find_last_not_of(" \t\r\"");
    return a == std::string::npos ? std::string() : s.substr(a, b - a + 1);
}

bool apply_one(const std::string& type, uint32_t addr, const std::string& value)
{
    if (!vm_base) return false;
    uint8_t* p = vm_base + addr;
    auto put = [&](uint64_t v, int n) { for (int i = 0; i < n; i++) p[i] = (uint8_t)(v >> (8 * (n - 1 - i))); };
    if (type == "byte")  { put(strtoull(value.c_str(), nullptr, 0), 1); return true; }
    if (type == "be16")  { put(strtoull(value.c_str(), nullptr, 0), 2); return true; }
    if (type == "be32")  { put(strtoull(value.c_str(), nullptr, 0), 4); return true; }
    if (type == "be64")  { put(strtoull(value.c_str(), nullptr, 0), 8); return true; }
    if (type == "bef32") { const float f = strtof(value.c_str(), nullptr); uint32_t u; memcpy(&u, &f, 4); put(u, 4); return true; }
    if (type == "bef64") { const double f = strtod(value.c_str(), nullptr); uint64_t u; memcpy(&u, &f, 8); put(u, 8); return true; }
    return false;
}

} // namespace

extern "C" void infamous2_apply_patches(const char* elf_path)
{
    const char* want_env = getenv("PS3_PATCHES");
    if (!want_env || !*want_env) return;
    std::vector<std::string> want;
    { std::string s = want_env; size_t a = 0;
      while (a <= s.size()) { size_t b = s.find(',', a); if (b == std::string::npos) b = s.size();
                              const std::string n = lower(trim(s.substr(a, b - a))); if (!n.empty()) want.push_back(n); a = b + 1; } }
    std::string yml;
    if (const char* e = getenv("PS3_PATCH_YML")) yml = e;
    else if (const char* h = getenv("HOME")) yml = std::string(h) + "/Library/Application Support/rpcs3/patches/patch.yml";
    char hash[41] = {0};
    if (!ppu_hash(elf_path, hash)) { fprintf(stderr, "[patch] cannot hash %s; no patches\n", elf_path); return; }
    FILE* f = fopen(yml.c_str(), "r");
    if (!f) { fprintf(stderr, "[patch] no patch file at %s (RPCS3's patch manager downloads it); no patches\n", yml.c_str()); return; }
    const std::string key = std::string("PPU-") + hash + ":";
    char line[1024];
    bool in_block = false;
    std::string name, author;
    std::vector<std::string> applied;
    int writes = 0, bad = 0;
    auto flush = [&]() {
        if (!name.empty() && writes) {
            fprintf(stderr, "[patch] \"%s\"%s%s%s: %d write(s)%s\n", name.c_str(),
                    author.empty() ? "" : " (", author.c_str(), author.empty() ? "" : ")", writes,
                    bad ? " (some entries of unsupported types skipped)" : "");
            applied.push_back(lower(name));
        }
        writes = bad = 0;
    };
    bool take = false;
    while (fgets(line, sizeof line, f)) {
        std::string l = line;
        while (!l.empty() && (l.back() == '\n' || l.back() == '\r')) l.pop_back();
        if (!l.empty() && l[0] != ' ' && l[0] != '#') {          /* a top-level key */
            if (in_block) { flush(); name.clear(); }
            in_block = l == key;
            continue;
        }
        if (!in_block) continue;
        if (l.size() > 3 && l.compare(0, 3, "  \"") == 0 && l.back() == ':') {   /* a patch's name */
            flush();
            name = trim(l.substr(2, l.size() - 3));
            author.clear();
            take = false;
            for (const auto& w : want) if (w == lower(name)) take = true;
            continue;
        }
        if (!take) continue;
        const size_t ap = l.find("Author:");
        if (ap != std::string::npos) { author = trim(l.substr(ap + 7)); continue; }
        const size_t lb = l.find("- ["), rb = l.find(']');
        if (lb == std::string::npos || rb == std::string::npos || rb < lb) continue;
        std::string body = l.substr(lb + 3, rb - lb - 3);
        std::vector<std::string> parts;
        { size_t a = 0; while (a <= body.size()) { size_t b = body.find(',', a); if (b == std::string::npos) b = body.size();
                                                    parts.push_back(trim(body.substr(a, b - a))); a = b + 1; } }
        if (parts.size() < 3) { bad++; continue; }
        const uint32_t addr = (uint32_t)strtoul(parts[1].c_str(), nullptr, 0);
        if (apply_one(parts[0], addr, parts[2])) writes++; else bad++;
    }
    if (in_block) flush();
    fclose(f);
    for (const auto& w : want) {
        bool done = false;
        for (const auto& a : applied) if (a == w) done = true;
        if (!done) fprintf(stderr, "[patch] \"%s\" not found for this EBOOT (PPU-%s) in %s\n", w.c_str(), hash, yml.c_str());
    }
}

/*
 * The picture's shape, hor+ (the vertical field of view kept, the horizontal
 * one wider -- or, below 16:9, narrower): the game's cameras built for it.
 * The toolkit decides the shape (PS3RECOMP_ASPECT=16:9|auto|21:9|32:9|16:10|
 * <w>:<h>, vk_postfx.c ps3_aspect_wanted; PS3_ASPECT, the Metal port's name,
 * when that is unset), renders every screen target that much wider
 * (anamorphic, rsx_vulkan_backend.c [wide]) and keeps the HUD 16:9; this is
 * the game's half. Everything here is written down in the toolkit's
 * docs/WIDESCREEN.md.
 *
 * Found 2026-10-23 (erikomis), checked again on this EBOOT 2026-11-10: the
 * camera constructor (func_0047F5F8, the store at 0x0047F85C) sets
 * cam+0x2A4 = (float)width / (float)height from two ints it reaches through
 * its module's pointer table (r30 = 0x009B72F0: lwz -0x7F04 / -0x7F00, entries
 * 0x009AF3EC -> 0x009D7218 = 1280 and 0x009AF3F0 -> 0x009D7214 = 720), and
 * SetFov (func_0047D820) keeps tany = tan(fov/2) at cam+0x2AC and
 * tanx = tany * cam+0x2A4 at cam+0x2A8; the projection, the frustum the
 * culling uses and the copies the renderer takes (func_00355290) all come
 * from those. No other code reads the two pointer entries (a scan of every
 * D-form access through every TOC-loaded base, and of lis/addi pairs), and
 * the 1280 itself is read by many others (render targets, the 2D layout),
 * so the patch repoints the width ENTRY at an int of its own:
 * round(720 * aspect), in the unused gap between the EBOOT's two segments
 * (0x00928168..0x0092FFFF: no segment, below the stacks and the 0x40000000
 * allocation window). Data only, like the community patches; checked
 * against this EBOOT's bytes first, so another build is left alone.
 *
 * The HUD: PS3_ASPECT_HUD_AFTER (the draw engine) = this game's final
 * composite into the display buffer, fragment program 136d0d1989147bd8
 * (erikomis; the same program in this port's [hudlog] runs hud1..hudg2):
 * the display-sized draws after it, and those of a frame without it (menus,
 * motion comics, Bink movies, loading screens), keep 16:9. Set here, for
 * this game, unless the environment already has it.
 */
extern "C" int  ps3_aspect_wanted(unsigned* num, unsigned* den);
extern "C" void ps3_aspect_game_set(unsigned w, unsigned h);
#if defined(_WIN32)
/* A toolkit without them (older than agent/wide) links these instead: the
 * old PS3_ASPECT reading (wider only), nothing reported back -- that
 * toolkit has no wide Vulkan targets, so the game is better left at 16:9. */
extern "C" int infamous2_aspect_wanted_old(unsigned* num, unsigned* den)
{
    (void)num; (void)den;
    if (getenv("PS3RECOMP_ASPECT") || getenv("PS3_ASPECT"))
        fprintf(stderr, "[patch] aspect: this toolkit cannot render a wide picture; the game keeps 16:9\n");
    return 0;
}
extern "C" void infamous2_aspect_game_set_old(unsigned w, unsigned h) { (void)w; (void)h; }
#pragma comment(linker, "/alternatename:ps3_aspect_wanted=infamous2_aspect_wanted_old")
#pragma comment(linker, "/alternatename:ps3_aspect_game_set=infamous2_aspect_game_set_old")
#endif
extern "C" void infamous2_apply_aspect(const char* elf_path)
{
    /* [up] this game's final composite (fp 136d0d1989147bd8) at any aspect: the
     * toolkit's PS3RECOMP_UPSCALE_MODE draws the HUD after it at the window's size
     * (vk_upscale.inc); the wide HUD pin reads it only when the picture is wide. */
    if (!getenv("PS3_ASPECT_HUD_AFTER")) {
#if defined(_WIN32)
        _putenv_s("PS3_ASPECT_HUD_AFTER", "136d0d1989147bd8");
#else
        setenv("PS3_ASPECT_HUD_AFTER", "136d0d1989147bd8", 0);
#endif
    }
    /* [up] the renderer's camera (sub_355290's two slots, upscale.md section 3): the
     * toolkit's camera motion vectors read it when asked (PS3RECOMP_UP_MV) */
    if (!getenv("PS3_UP_CAMERA")) {
#if defined(_WIN32)
        _putenv_s("PS3_UP_CAMERA", "0x00A94600");
#else
        setenv("PS3_UP_CAMERA", "0x00A94600", 0);
#endif
    }
    unsigned n = 16u, d = 9u;
    if (!vm_base || !ps3_aspect_wanted(&n, &d) || !n || !d) return;
    const double a = (double)n / (double)d;
    const double k = a / (16.0 / 9.0);
    if (!(k >= 0.6 && k <= 4.0) || (k > 0.999 && k < 1.001)) return;

    auto rd = [](uint32_t ea) { const uint8_t* p = vm_base + ea;
                                return (uint32_t)p[0] << 24 | (uint32_t)p[1] << 16 | (uint32_t)p[2] << 8 | p[3]; };
    auto wr = [](uint32_t ea, uint32_t v) { uint8_t* p = vm_base + ea;
                                            p[0] = (uint8_t)(v >> 24); p[1] = (uint8_t)(v >> 16); p[2] = (uint8_t)(v >> 8); p[3] = (uint8_t)v; };
    const uint32_t kWidthEntry = 0x009AF3ECu, kHeightEntry = 0x009AF3F0u;
    const uint32_t kWidth = 0x009D7218u, kHeight = 0x009D7214u, kSpare = 0x0092FFF0u;
    char hash[41] = {0};
    if (!ppu_hash(elf_path, hash) || strcmp(hash, "41a7d047c573c78c0307506c9d1b52d15a66e4f5") ||
        rd(kWidthEntry) != kWidth || rd(kHeightEntry) != kHeight || rd(kSpare) != 0 ||
        rd(kWidth) != 1280u || rd(kHeight) != 720u) {
        fprintf(stderr, "[patch] aspect %u:%u: not the EBOOT this was made for (PPU-%s); the game keeps 16:9 "
                        "(the backend stays 16:9 too)\n", n, d, hash);
        return;
    }
    const uint32_t height = rd(kHeight);
    const uint32_t width = (uint32_t)(((uint64_t)height * n * 2u / d + 1u) / 2u);   /* round(720 * n / d) */
    wr(kSpare, width);
    wr(kWidthEntry, kSpare);
    if (!getenv("PS3_ASPECT_HUD_AFTER")) {
#if defined(_WIN32)
        _putenv_s("PS3_ASPECT_HUD_AFTER", "136d0d1989147bd8");
#else
        setenv("PS3_ASPECT_HUD_AFTER", "136d0d1989147bd8", 0);
#endif
    }
    ps3_aspect_game_set(width, height);
    fprintf(stderr, "[patch] aspect %u:%u: cameras at %u:%u (aspect %.4f, hor+: the vertical view is the game's)\n",
            n, d, width, height, (double)width / (double)height);
}
