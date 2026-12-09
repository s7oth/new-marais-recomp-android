#!/usr/bin/env python3
"""Package the 100% open-source Android Recompilation SDK into
android/app/src/main/assets/recomp_sdk.zip (~3-5 MB compressed).

Contains ZERO copyrighted game binaries or lifted game source code—only
the lifters, runtime headers, SIMDe shims, MIT SPU rewrites, and build scripts.
"""
import os
import sys
import zipfile

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
OUT = os.path.join(ROOT, "android", "app", "src", "main", "assets", "recomp_sdk.zip")

INCLUDE_TREES = [
    ("engine/tools", (".py",)),
    ("engine/include", (".h", ".hpp", ".inc")),
    ("engine/runtime/ppu", (".h", ".hpp", ".inc")),
    ("engine/runtime/spu", (".h", ".hpp", ".inc")),
    ("engine/runtime/memory", (".h", ".hpp", ".inc")),
    ("engine/runtime/syscalls", (".h", ".hpp", ".inc")),
    ("engine/runtime/prx", (".h", ".hpp", ".inc")),
    ("engine/runtime/platform", (".h", ".hpp", ".inc")),
    ("engine/runtime/module", (".h", ".hpp", ".inc")),
    ("engine/runtime/game_module", (".c", ".h")),
    ("engine/libs/video", (".h",)),
    ("android/include_shim", (".h",)),
    ("natives/spu", (".c", ".h", ".txt")),
    ("base/infamous2-lle/tools", (".py",)),
]

INCLUDE_FILES = [
    "engine/runtime/spu/spu_dispatch_mt.c",
    "tools/spu_patches.txt",
    "cheats/hooks.txt",
    "cheats/patches.txt",
    "android/tools/build_android_module.py",
    "android/tools/ondevice_recomp.py",
]

SKIP_DIRS = {"__pycache__", "tests", "scratch", ".git", "build"}
SKIP_FILES = {
    "pkg_extract.py",
    "test_pkg_extract.py",
    "test_edat_guest_klicensee.py",
    "unfself.py",
    "test_unfself.py",
    "decrypt_self.py",
    "pup_extract.py",
    "rap2rifkey.py",
}


def main():
    os.makedirs(os.path.dirname(OUT), exist_ok=True)
    added = set()
    with zipfile.ZipFile(OUT, "w", compression=zipfile.ZIP_DEFLATED, compresslevel=9) as zf:
        for rel_dir, exts in INCLUDE_TREES:
            abs_dir = os.path.join(ROOT, *rel_dir.split("/"))
            if not os.path.isdir(abs_dir):
                continue
            for dp, dn, fn in os.walk(abs_dir):
                dn[:] = [d for d in sorted(dn) if d not in SKIP_DIRS]
                for f in sorted(fn):
                    if not f.endswith(exts) or f in SKIP_FILES:
                        continue
                    p = os.path.join(dp, f)
                    arc = os.path.relpath(p, ROOT).replace("\\", "/")
                    if arc not in added:
                        zf.write(p, arc)
                        added.add(arc)
        for rel in INCLUDE_FILES:
            p = os.path.join(ROOT, *rel.split("/"))
            if os.path.isfile(p) and rel not in added:
                zf.write(p, rel)
                added.add(rel)

    mb = os.path.getsize(OUT) / 1048576.0
    print(f"[recomp_sdk] wrote {OUT} ({len(added)} files, {mb:.2f} MB)")


if __name__ == "__main__":
    main()
