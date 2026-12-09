/*
 * ps3_trophy_ui.h -- the trophies as the in-game menu shows them (sceNpTrophy.c).
 *
 * Everything comes from the player's own game files at run time: the names, the
 * descriptions, the grades and the icons from the game's TROPHY.TRP, the unlocks
 * from the port's trophy file (gamedata/trophies/<commId>.json). Nothing of the
 * game is in the port.
 *
 * The list is there once the game has registered its trophies (shortly after the
 * start) and the pack was found; before that ps3_trophy_ui_count() is 0.
 * Any thread: the pack's text is read once and never changes; the unlock flags and
 * times are single bytes / aligned 64-bit words written by the game's thread.
 *
 * The popup: on Vulkan builds sceNpTrophyUnlockTrophy calls vk_overlay_trophy(id)
 * (libs/video/vk_overlay.cpp), which queues it and reads the rest from here.
 */
#ifndef PS3EMU_PS3_TROPHY_UI_H
#define PS3EMU_PS3_TROPHY_UI_H

#include <stddef.h>
#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

typedef struct ps3_trophy_info {
    int      id;
    char     grade;          /* 'P', 'G', 'S', 'B' */
    int      hidden;         /* a secret trophy: its text is a spoiler until unlocked */
    int      unlocked;
    uint64_t unix_time;      /* when it unlocked (0: unlocked, time unknown) */
    char     name[128];      /* UTF-8, in PS3_LANG's language */
    char     detail[256];
} ps3_trophy_info;

/* The trophies in the pack (0: not registered yet, or no pack). `title`: the game's name. */
int ps3_trophy_ui_count(char* title, size_t title_n);
/* The i-th trophy in the pack's order. 1 = filled. */
int ps3_trophy_ui_at(int i, ps3_trophy_info* out);
/* Trophy `id`. 1 = filled. */
int ps3_trophy_ui_get(int id, ps3_trophy_info* out);
/* Its icon (TROP<nnn>.PNG of the pack; id -1: the game's ICON0.PNG), malloc'd PNG bytes, NULL when
 * there is none. The caller frees it. Reads the file: not on a hot path. */
unsigned char* ps3_trophy_ui_icon_png(int id, size_t* size);
/* Bumped on every unlock: a cached view knows to refresh. */
unsigned ps3_trophy_ui_seq(void);

#ifdef __cplusplus
}
#endif

#endif
