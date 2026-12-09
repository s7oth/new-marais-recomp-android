#!/usr/bin/env python3
"""Self-contained, resumable, low-RAM on-device / PC recompilation driver for Android.

Takes a user's decrypted v1.04 EBOOT.elf and 3 PS3 firmware .sprx modules
(liblv2.sprx, libsysmodule.sprx, libsre.sprx), lifts them into small low-RAM
C/C++ chunks, and compiles + links libInfamous2Game.so for arm64-v8a.

Works both:
  - On Android directly (Termux or companion ARM64 Clang+LLD pack)
  - On desktop PC (Windows / Linux / macOS with Android NDK)
"""
import argparse
import hashlib
import json
import os
import platform
import shutil
import struct
import subprocess
import sys
import time

PPU_HASH = "PPU-41a7d047c573c78c0307506c9d1b52d15a66e4f5"
FIRMWARE = ("liblv2", "libsysmodule", "libsre")
SPU_IMAGE_EXTRA = ("0x9C84", "0x9DB8")
JOBMOD_EXTRA = (
    ("jobmod_ab654d30fd90_efe70", ("0x15280", "0x155EC")),
    ("jobmod_cbb4b5c85d75_e59f8", ("0x6C44", "0x6C64")),
)
LIBSRE_BODIES = (
    (0x21480, 0x2200, "0xA00:0xA00:0x2110", "fbe18b5448c86bda5545b387b55de37022d6992317d785a526f38a5b4c7cf81a"),
    (0x23680, 0x1E40, "0xA00:0xA00:0x1C80", "c514efddd5d2a9a5f4e5c206deda3698c7726fd564762da33f49738ca3592cf2"),
    (0x2A180, 0x3DA0, "0xA00:0xA00:0x3D00", "b4bc8e292ee05064e3edd7111d2aeb20bff4c76bde82a1e148d2efb7d0795539"),
)


def ppu_hash(path):
    with open(path, "rb") as f:
        b = f.read()
    phoff, = struct.unpack_from(">Q", b, 0x20)
    phentsize, phnum = struct.unpack_from(">HH", b, 0x36)
    sha = hashlib.sha1()
    for i in range(phnum):
        t, fl, off, va, pa, fs, ms, al = struct.unpack_from(">IIQQQQQQ", b, phoff + i * phentsize)
        sha.update(struct.pack(">II", t, fl))
        if t == 1 and ms:
            sha.update(struct.pack(">QQ", va, ms))
            sha.update(b[off:off + fs])
    return "PPU-" + sha.hexdigest()


def write_progress(path, stage, percent, detail):
    if not path:
        return
    try:
        with open(path + ".tmp", "w", encoding="utf-8") as f:
            json.dump({"stage": stage, "percent": percent, "detail": detail, "ts": int(time.time())}, f)
        os.replace(path + ".tmp", path)
    except OSError:
        pass


def run_cmd(cmd, cwd, env=None):
    print("  $", " ".join(cmd), flush=True)
    p = subprocess.run(cmd, cwd=cwd, env=env)
    if p.returncode != 0:
        raise RuntimeError(f"Command failed (exit {p.returncode}): {' '.join(cmd)}")


def detect_safe_jobs(explicit_jobs):
    if explicit_jobs and explicit_jobs > 0:
        return explicit_jobs
    cores = os.cpu_count() or 4
    # On Android ARM64, keep memory & thermals safe (~350-450 MB per clang++ worker with 50k line chunks)
    if platform.machine().lower() in ("aarch64", "arm64") and os.name != "nt":
        mem_gb = 8
        try:
            with open("/proc/meminfo", "r", encoding="utf-8") as f:
                for line in f:
                    if line.startswith("MemTotal:"):
                        mem_gb = max(2, int(line.split()[1]) // (1024 * 1024))
                        break
        except OSError:
            pass
        return max(1, min(cores // 2, max(1, (mem_gb - 2) // 2), 4))
    return max(1, cores)


def libsre_body_args(port_dir):
    img_path = os.path.join(port_dir, "lle", "libsre", "meta", "libsre_image.bin")
    with open(img_path, "rb") as f:
        img = f.read()
    args = []
    for off, size, rest, sha in LIBSRE_BODIES:
        found = None
        for k in range(0, len(img) // 0x10 + 1):
            for o in ((off,) if k == 0 else (off - k * 0x10, off + k * 0x10)):
                if 0 <= o <= len(img) - size and hashlib.sha256(img[o:o + size]).hexdigest() == sha:
                    found = o
                    break
            if found is not None or (off - k * 0x10 < 0 and off + k * 0x10 > len(img) - size):
                break
        if found is not None:
            args += ["--body", f"{found:#x}:{size:#x}:{rest}"]
    return args


def install_spu_rewrites(sdk_root, port_dir):
    spu_dir = os.path.join(port_dir, "spu")
    nat_src = os.path.join(sdk_root, "natives", "spu")
    if not os.path.isdir(nat_src):
        return
    # Skip x86-AVX2 native_218 (job218_native.c handles ARM64) and Windows-only overrides
    skip = {"job204_native_win.c", "native_218.c"}
    for fn in sorted(os.listdir(nat_src)):
        if not fn.endswith(".c") or fn in skip or fn.startswith("nx_"):
            continue
        wrap_dir = os.path.join(spu_dir, "zz_native_" + os.path.splitext(fn)[0])
        os.makedirs(wrap_dir, exist_ok=True)
        src_path = os.path.join(nat_src, fn).replace("\\", "/")
        body = (
            "/* native SPU rewrite for Android arm64 */\n"
            '#include "msvc_compat.h"\n'
            f'#include "{src_path}"\n'
        )
        dst = os.path.join(wrap_dir, "spu_recomp.c")
        if not os.path.isfile(dst) or open(dst, encoding="utf-8").read() != body:
            with open(dst, "w", encoding="utf-8") as fh:
                fh.write(body)


def main():
    ap = argparse.ArgumentParser(description="Lift & compile inFAMOUS 2 game module for Android arm64-v8a")
    ap.add_argument("--sdk", required=True, help="Root of extracted recomp_sdk (or repo root)")
    ap.add_argument("--eboot", required=True, help="Path to decrypted v1.04 EBOOT.elf")
    ap.add_argument("--dev-flash", required=True, help="Path to game/dev_flash (containing sys/external/*.sprx)")
    ap.add_argument("--work", required=True, help="Working directory for lifted code and object cache (resumable)")
    ap.add_argument("--out", required=True, help="Output path for libInfamous2Game.so")
    ap.add_argument("--libmain", help="Path to installed arm64-v8a libmain.so")
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME", ""))
    ap.add_argument("--cc", help="Explicit clang path")
    ap.add_argument("--cxx", help="Explicit clang++ path")
    ap.add_argument("--march", default="armv8-a")
    ap.add_argument("--opt", default="-O2")
    ap.add_argument("--max-chunk-lines", type=int, default=50000,
                    help="Lines per lifted PPU .cpp chunk (50000 keeps clang++ RAM ~350 MB on Android)")
    ap.add_argument("--jobs", type=int, default=0, help="Parallel compile workers (0 = auto RAM/thermal safe)")
    ap.add_argument("--progress-json", help="Status JSON path polled by the Android Launch Deck")
    args = ap.parse_args()

    t_start = time.time()
    sdk = os.path.abspath(args.sdk)
    eboot = os.path.abspath(args.eboot)
    dev_flash = os.path.abspath(args.dev_flash)
    work = os.path.abspath(args.work)
    port_dir = os.path.join(work, "port")
    fw_dir = os.path.join(work, "fw")
    obj_dir = os.path.join(work, "obj")
    os.makedirs(port_dir, exist_ok=True)
    os.makedirs(fw_dir, exist_ok=True)

    py = sys.executable
    tk = os.path.join(sdk, "engine")
    tk_tools = os.path.join(tk, "tools")
    port_tools = os.path.join(sdk, "base", "infamous2-lle", "tools")
    if not os.path.isdir(port_tools):
        port_tools = os.path.join(sdk, "port_tools")
    cheats_dir = os.path.join(sdk, "cheats")
    natives_spu = os.path.join(sdk, "natives", "spu")
    spu_patches = os.path.join(sdk, "tools", "spu_patches.txt")
    shim_dir = os.path.join(sdk, "android", "include_shim")
    builder = os.path.join(sdk, "android", "tools", "build_android_module.py")
    jobs = detect_safe_jobs(args.jobs)

    # 1. Verify EBOOT.elf
    write_progress(args.progress_json, "verify", 2, "Verifying v1.04 EBOOT.elf...")
    got_hash = ppu_hash(eboot)
    if got_hash != PPU_HASH:
        raise RuntimeError(f"EBOOT.elf hash mismatch ({got_hash} != {PPU_HASH}). Ensure v1.04 update is applied.")
    print(f"[1/5] EBOOT.elf verified ({got_hash})", flush=True)

    # 2. Lift decrypted PS3 firmware modules (.prx or decrypted ELF .sprx)
    fw_mark = os.path.join(port_dir, ".done_firmware")
    if not os.path.isfile(fw_mark):
        write_progress(args.progress_json, "firmware", 6, "Lifting PS3 firmware modules...")
        bases = {"liblv2": "0x30000000", "libsysmodule": "0x30180000", "libsre": "0x30100000"}
        for m in FIRMWARE:
            in_prx = os.path.join(dev_flash, "sys", "external", m + ".prx")
            in_sprx = os.path.join(dev_flash, "sys", "external", m + ".sprx")
            prx = os.path.join(fw_dir, m + ".prx")
            if not os.path.isfile(prx):
                src = in_prx if os.path.isfile(in_prx) else in_sprx
                if not os.path.isfile(src):
                    raise RuntimeError(f"Missing decrypted firmware module: {m}.prx / {m}.sprx in {dev_flash}/sys/external/")
                with open(src, "rb") as f:
                    magic = f.read(4)
                if magic != b"\x7fELF":
                    raise RuntimeError(
                        f"{os.path.basename(src)} is still encrypted (SELF). "
                        f"Please decrypt it to {m}.prx (ELF) using your own console/PC tools, "
                        f"or import your own ps3_keys.txt in Setup before starting the build."
                    )
                shutil.copy2(src, prx)
            run_cmd([py, os.path.join(tk_tools, "lift_firmware_module.py"), prx,
                     "--base", bases[m], "--out", os.path.join("lle", m)], port_dir)
        run_cmd([py, os.path.join(tk_tools, "lift_firmware_spu.py"),
                 "--module-dir", "lle/libsre", "--base", "0x30100000",
                 "--name", "libsre", "--first-image-id", "100"]
                + libsre_body_args(port_dir) + ["--out", "lle_spu"], port_dir)
        open(fw_mark, "w").write("ok\n")
    print("[2/5] Firmware lifted", flush=True)

    # 3. Lift PPU code into small low-RAM chunks
    ppu_mark = os.path.join(port_dir, f".done_ppu_{args.max_chunk_lines}")
    if not os.path.isfile(ppu_mark):
        write_progress(args.progress_json, "ppu", 12, "Lifting PPU game code (this takes ~2-4 min)...")
        os.makedirs(os.path.join(port_dir, "out"), exist_ok=True)
        run_cmd([py, os.path.join(tk_tools, "ppu_loader.py"), eboot, "-o", "out/"], port_dir)
        env = dict(os.environ, PYTHONUTF8="1",
                   PPU_NV_LOCALS="1", PPU_MM="1", PPU_DRAIN_ELIDE="1", PPU_SO_ZERO="1",
                   PPU_VMX_SSE="1", PPU_FP_ONE_NAN="1", PPU_VMX_FAST="1", PPU_ST_LEAN="1",
                   PPU_XTAIL="1", PPU_XINLINE="1", PPU_TLS_CONSTINIT="1",
                   PPU_VMX_CLEAN="1", PPU_VMX_INT="1", PPU_FP_SINGLE="1", PPU_FP_CVT="1",
                   PPU_ST_PMAP="1", PPU_MOVBE="1", PPU_TOC_FOLD="1",
                   PPU_ST_CMPB="1", PPU_ST_RUNS="1",
                   PPU_LEAN_MEM="1", PPU_DRAIN_NONE="1", PPU_ICALL_INLINE="1")
        for var, fn in (("PPU_HOOK_FILE", "hooks.txt"), ("PPU_PATCH_FILE", "patches.txt")):
            p = os.path.join(cheats_dir, fn)
            if os.path.isfile(p):
                env[var] = p
        run_cmd([py, os.path.join(tk_tools, "ppu_lifter.py"), eboot,
                 "--functions", "out/EBOOT.functions.json",
                 "--hle-stubs", "out/EBOOT.imports.json",
                 "--code-end", "0x742e18",
                 "--max-chunk-lines", str(args.max_chunk_lines),
                 "--jobs", str(max(1, min(jobs, 4))),
                 "--output", "recompiled/"], port_dir, env=env)
        open(ppu_mark, "w").write("ok\n")
    print("[3/5] PPU lifted", flush=True)

    # 4. Lift SPU workloads & job modules
    spu_mark = os.path.join(port_dir, ".done_spu")
    if not os.path.isfile(spu_mark):
        write_progress(args.progress_json, "spu", 28, "Lifting SPU jobs & physics modules...")
        spu_env = dict(os.environ, PYTHONUTF8="1", SPU_LIFT_MERGE_CHUNKS="1", SPU_LIFT_CONST_BI="1")
        nat_txt = os.path.join(natives_spu, "natives.txt")
        if os.path.isfile(nat_txt):
            spu_env["SPU_NATIVE_FILE"] = nat_txt
        if os.path.isfile(spu_patches):
            spu_env["SPU_PATCH_FILE"] = spu_patches

        os.makedirs(os.path.join(port_dir, "spu"), exist_ok=True)
        run_cmd([py, os.path.join(tk_tools, "extract_spu_images.py"), eboot, "-o", "spu/images"], port_dir, env=spu_env)
        with open(eboot, "rb") as f:
            f.seek(0x8D5B00)
            blob = f.read(11904)
        with open(os.path.join(port_dir, "out", "wwsjob_pm.bin"), "wb") as f:
            f.write(blob)
        run_cmd([py, os.path.join(tk_tools, "wrap_spu_elf.py"), "out/wwsjob_pm.bin",
                 "--base", "0xA00", "--entry", "0xA00",
                 "--out", "spu/images/wwsjob_pm_at_008E5B00.elf"], port_dir, env=spu_env)
        run_cmd([py, os.path.join(tk_tools, "build_spu_workloads.py"),
                 "--images", "spu/images", "--lifted", "spu",
                 "--out", "spu/spu_workloads.c", "--register-fn", "infamous2_spu_register_all",
                 "--constructor", "--title", "infamous2", "--eboot", eboot,
                 "--extra-funcs", "wwsjob_pm_at_008E5B00=0xA2C",
                 "--extra-funcs", "spu_0000_at_007FA100=" + ",".join(SPU_IMAGE_EXTRA)], port_dir, env=spu_env)
        run_cmd([py, os.path.join(port_tools, "extract_eboot_jobmods.py"), eboot,
                 "--out", "spu/jobmods"], port_dir, env=spu_env)
        run_cmd([py, os.path.join(tk_tools, "lift_jobmods.py"), "--jobmods", "spu/jobmods",
                 "--out", "spu", "--register", "spu/jobmods_register.c",
                 "--symbol-prefix", "infamous2"], port_dir, env=spu_env)
        for mod, extra in JOBMOD_EXTRA:
            run_cmd([py, os.path.join(port_tools, "relift_jobmod.py"), mod,
                     "--extra", ",".join(extra), "--jobmods", "spu/jobmods", "--out", "spu"],
                    port_dir, env=spu_env)
        run_cmd([py, os.path.join(port_tools, "lift_datamods.py"), eboot,
                 "--out", "spu", "--extra", "0x6C44,0x6C64"], port_dir, env=spu_env)
        run_cmd([py, os.path.join(port_tools, "lift_relocmods.py"), eboot,
                 "--out", "spu"], port_dir, env=spu_env)
        install_spu_rewrites(sdk, port_dir)
        open(spu_mark, "w").write("ok\n")
    print("[4/5] SPU jobs lifted", flush=True)

    # 5. Compile & link libInfamous2Game.so
    write_progress(args.progress_json, "compile", 35, f"Compiling arm64-v8a module ({jobs} worker(s))...")
    cmd = [py, builder,
           "--port", port_dir,
           "--engine", tk,
           "--shim-dir", shim_dir,
           "--natives", natives_spu,
           "--out", obj_dir,
           "--so-out", os.path.abspath(args.out),
           "--march", args.march,
           "--opt", args.opt,
           "--jobs", str(jobs)]
    if args.ndk:
        cmd += ["--ndk", args.ndk]
    if args.cc:
        cmd += ["--cc", args.cc]
    if args.cxx:
        cmd += ["--cxx", args.cxx]
    if args.libmain:
        cmd += ["--libmain", args.libmain]
    if args.progress_json:
        cmd += ["--progress-json", args.progress_json]
    run_cmd(cmd, work)
    write_progress(args.progress_json, "done", 100,
                   f"Built libInfamous2Game.so in {(time.time() - t_start) / 60:.1f} min")
    print(f"[5/5] SUCCESS: {args.out} ({(time.time() - t_start) / 60:.1f} min)", flush=True)


if __name__ == "__main__":
    main()
