"""Cross-compile the lifted inFAMOUS 2 game module (work/port/{recompiled,lle,spu,lle_spu})
for Android arm64-v8a (API 34) into android/app/src/main/jniLibs/arm64-v8a/libInfamous2Game.so.

Uses the Android NDK r27c clang/lld toolchain directly with:
  - Vendored SIMDe 0.8.2 + android/include_shim/ for lifted <immintrin.h> calls
  - Native ARM NEON SPU helpers (skipping x86-AVX2 zz_native_* overrides)
  - Dynamic TLS (compatible with Android Bionic dlopen)
  - Direct DT_NEEDED link against libmain.so so Bionic resolves all engine imports
"""
import argparse
import concurrent.futures
import glob
import hashlib
import json
import os
import subprocess
import sys
import time

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))
DEFAULT_NDK = os.path.join(os.environ.get("LOCALAPPDATA", ""), "Android", "Sdk", "ndk", "27.2.12479018")
TARGET = "aarch64-linux-android29"
DEFAULT_MARCH = "armv8-a"


def die(msg):
    print("build_android_module: " + msg, file=sys.stderr, flush=True)
    sys.exit(1)


def find_ndk_clang(ndk_dir, cc_override=None, cxx_override=None):
    if cc_override and cxx_override:
        return cc_override, cxx_override, os.path.dirname(os.path.abspath(cc_override))
    # On-device native Android (Termux / companion clang): use clang directly if on aarch64
    import platform, shutil as _sh
    if platform.machine().lower() in ("aarch64", "arm64") and os.name != "nt":
        nc = _sh.which("clang")
        nx = _sh.which("clang++")
        if nc and nx:
            return nc, nx, os.path.dirname(nc)
    prebuilt = os.path.join(ndk_dir, "toolchains", "llvm", "prebuilt")
    if not os.path.isdir(prebuilt):
        die(f"NDK prebuilt dir not found: {prebuilt} (pass --ndk or --cc/--cxx)")
    hosts = os.listdir(prebuilt)
    if not hosts:
        die(f"No host toolchain inside {prebuilt}")
    bindir = os.path.join(prebuilt, hosts[0], "bin")
    cc = os.path.join(bindir, "clang.exe" if os.name == "nt" else "clang")
    cxx = os.path.join(bindir, "clang++.exe" if os.name == "nt" else "clang++")
    if not os.path.isfile(cc):
        die(f"NDK clang not found: {cc}")
    return cc, cxx, bindir


def collect_sources(port, engine, natives_dir=None):
    out = []
    for f in sorted(glob.glob(os.path.join(port, "recompiled", "*.cpp")) +
                    glob.glob(os.path.join(port, "recompiled", "*.c"))):
        out.append(("ppu", f))
    for f in sorted(glob.glob(os.path.join(port, "lle", "*", "*.cpp"))):
        out.append(("ppu", f))
    spu = os.path.join(port, "spu")
    for f in sorted(glob.glob(os.path.join(spu, "*", "spu_recomp.c"))):
        d = os.path.basename(os.path.dirname(f))
        if d == "zz_native_native_218":
            # job218_native.c handles all 218 hooks natively on ARM64 (J218_PICK_DEFAULT="ooo")
            continue
        out.append(("spu", f))
    # Also include Switch/ARM64 NEON native SPU overrides for jobs 201, 211, and 212/210 clear
    nat_spu = natives_dir or os.path.join(ROOT, "natives", "spu")
    for nx in ("nx_job201_native.c", "nx_job211_native.c", "nx_job212_native.c"):
        p = os.path.join(nat_spu, nx)
        if os.path.isfile(p):
            out.append(("spu", p))
    for g in ("spu_workloads.c", "spu_jobs.c", "jobmods_register.c", "datamods_register.c",
              "relocmods_register.c", "taskset_policy_bytes.c"):
        p = os.path.join(spu, g)
        if os.path.isfile(p):
            out.append(("spu", p))
    for f in sorted(glob.glob(os.path.join(port, "lle_spu", "*", "spu_recomp.c")) +
                    glob.glob(os.path.join(port, "lle_spu", "*_spu_register.c"))):
        out.append(("spu", f))
    out.append(("spu", os.path.join(engine, "runtime", "spu", "spu_dispatch_mt.c")))
    gm = os.path.join(engine, "runtime", "game_module")
    out.append(("mod", os.path.join(gm, "ps3_module_data.c")))
    out.append(("mod", os.path.join(gm, "ps3_module_layout.c")))
    if not any(g == "ppu" and "recompiled" in p for g, p in out):
        die(f"No lifted PPU sources in {port}/recompiled")
    return out


def make_flags(group, port, engine, kit, target=TARGET, march=DEFAULT_MARCH,
               opt="-O2", shim_dir=None, natives_dir=None, native_host=False):
    eng = lambda *p: os.path.join(engine, *p)
    nat_spu = natives_dir or os.path.join(ROOT, "natives", "spu")
    inc = [
        shim_dir or os.path.join(ROOT, "android", "include_shim"),
        os.path.join(nat_spu, "simde-0.8.2"),
        nat_spu,
        os.path.join(port, "recompiled"),
        eng("include"),
        eng("runtime", "ppu"),
        eng("runtime", "spu"),
        eng("runtime", "memory"),
        eng("runtime", "syscalls"),
        eng("runtime", "prx"),
        eng("runtime", "platform"),
        eng("libs", "video"),
        port,
    ]
    if group in ("spu", "mod"):
        inc = [eng("runtime", "spu")] + inc

    common = []
    if not native_host:
        common.append(f"--target={target}")
    common += [
        f"-march={march}",
        "-fPIC",
        "-fvisibility=hidden",
        "-fno-strict-aliasing",
        "-fwrapv",
        "-ffp-contract=off",
        "-fno-stack-protector",
        opt,
        "-DNDEBUG",
        "-w",
    ]
    defs = [
        "-DPS3RECOMP_RSX_VULKAN",
        "-DPS3_GAME_MODULE=1",
        "-DSIMDE_ENABLE_NATIVE_ALIASES",
    ]
    if group == "ppu":
        lang = ["-x", "c++", "-std=gnu++20"]
    else:
        lang = ["-x", "c", "-std=gnu17"]
        defs += ["-DSPU_USE_DISPATCH_MT", "-DSPU_LS_FASTPATH=1", "-DSPU_FLOAT_RZ_ONLY=1"]
        if group == "mod":
            defs += [f'-DPS3_MODULE_KIT="{kit}"']
    return lang + common + defs + ["-I" + d for d in inc]


def stamp(path):
    try:
        st = os.stat(path)
        return [st.st_mtime_ns, st.st_size]
    except OSError:
        return None


def read_deps(depfile):
    try:
        text = open(depfile, encoding="utf-8", errors="replace").read()
    except OSError:
        return None
    text = text.replace("\\\r\n", " ").replace("\\\n", " ")
    _, _, rest = text.partition(": ")
    files, cur, i = [], "", 0
    while i < len(rest):
        c = rest[i]
        if c == "\\" and i + 1 < len(rest) and rest[i + 1] == " ":
            cur += " "; i += 2; continue
        if c.isspace():
            if cur:
                files.append(cur); cur = ""
        else:
            cur += c
        i += 1
    if cur:
        files.append(cur)
    return files


def up_to_date(obj, key):
    meta = obj + ".dep.json"
    if not os.path.isfile(obj) or not os.path.isfile(meta):
        return False
    try:
        m = json.load(open(meta, encoding="utf-8"))
    except (OSError, ValueError):
        return False
    if m.get("key") != key:
        return False
    for p, s in m.get("deps", []):
        if stamp(p) != s:
            return False
    return True


def obj_path(out, port, engine, src):
    try:
        rel = os.path.relpath(src, port)
        if rel.startswith(".."):
            raise ValueError
    except ValueError:
        rel = "engine/" + os.path.relpath(src, engine)
    rel = rel.replace("\\", "/").replace("/", "~")
    return os.path.join(out, "obj", rel + ".o")


def compile_one(cc, flags, src, obj, key):
    os.makedirs(os.path.dirname(obj), exist_ok=True)
    dep = obj + ".d"
    cmd = [cc] + flags + ["-MD", "-MF", dep, "-c", "-o", obj, src]
    t0 = time.time()
    p = subprocess.run(cmd, capture_output=True, text=True, errors="replace")
    dt = time.time() - t0
    if p.returncode != 0:
        try:
            os.remove(obj)
        except OSError:
            pass
        return src, dt, p.returncode, (p.stdout + p.stderr)[-6000:]
    deps = read_deps(dep) or [src]
    with open(obj + ".dep.json", "w", encoding="utf-8") as f:
        json.dump({"key": key, "deps": [[d, stamp(d)] for d in deps if stamp(d)]}, f)
    return src, dt, 0, (p.stdout + p.stderr)[-2000:]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--ndk", default=os.environ.get("ANDROID_NDK_HOME") or DEFAULT_NDK)
    ap.add_argument("--cc", help="Explicit clang binary (e.g. Termux native clang)")
    ap.add_argument("--cxx", help="Explicit clang++ binary")
    ap.add_argument("--target", default=TARGET)
    ap.add_argument("--march", default=DEFAULT_MARCH)
    ap.add_argument("--opt", default="-O2")
    ap.add_argument("--shim-dir", help="Path to android/include_shim")
    ap.add_argument("--natives", help="Path to natives/spu")
    ap.add_argument("--port", default=os.path.join(ROOT, "work", "port"))
    ap.add_argument("--engine", default=os.path.join(ROOT, "engine"))
    ap.add_argument("--out", default=os.path.join(ROOT, "android", "build_module_arm64"))
    ap.add_argument("--so-out", default=os.path.join(ROOT, "android", "dist", "libInfamous2Game.so"))
    ap.add_argument("--libmain", help="Path to built arm64-v8a libmain.so (adds DT_NEEDED: libmain.so)")
    ap.add_argument("--jobs", type=int, default=max(1, (os.cpu_count() or 4)))
    ap.add_argument("--progress-json", help="Optional JSON file updated with live compile progress")
    ap.add_argument("--compile-only", action="store_true")
    ap.add_argument("--only", help="Comma-separated substring filter (implies --compile-only)")
    args = ap.parse_args()

    import platform
    native_host = (platform.machine().lower() in ("aarch64", "arm64") and os.name != "nt" and not os.path.isdir(args.ndk))
    cc, cxx, _ = find_ndk_clang(args.ndk, args.cc, args.cxx)
    kit = "android-arm64"
    tus = collect_sources(args.port, args.engine, args.natives)
    if args.only:
        keys = [k for k in args.only.split(",") if k]
        tus = [t for t in tus if any(k in t[1].replace("\\", "/") for k in keys)]
        args.compile_only = True

    ccstamp = stamp(cc)
    work = []
    for group, src in tus:
        flags = make_flags(group, args.port, args.engine, kit, target=args.target,
                           march=args.march, opt=args.opt, shim_dir=args.shim_dir,
                           natives_dir=args.natives, native_host=native_host)
        obj = obj_path(args.out, args.port, args.engine, src)
        key = hashlib.sha1(json.dumps([cc, ccstamp, flags]).encode()).hexdigest()
        work.append((group, src, obj, flags, key))

    todo = [w for w in work if not up_to_date(w[2], w[4])]
    todo.sort(key=lambda w: -os.path.getsize(w[1]))
    already = len(work) - len(todo)
    print(f"[android-module] {len(work)} TUs ({already} cached, {len(todo)} to compile), {args.jobs} jobs ({args.march})", flush=True)

    def write_prog(done_now, cur_name=""):
        if not args.progress_json:
            return
        try:
            pct = int(100 * (already + done_now) / max(1, len(work)))
            with open(args.progress_json + ".tmp", "w", encoding="utf-8") as pf:
                json.dump({"stage": "compile", "done": already + done_now,
                           "total": len(work), "percent": pct, "current": cur_name}, pf)
            os.replace(args.progress_json + ".tmp", args.progress_json)
        except OSError:
            pass

    write_prog(0, "starting")
    t0 = time.time()
    failed = []
    os.makedirs(args.out, exist_ok=True)
    with concurrent.futures.ThreadPoolExecutor(max_workers=args.jobs) as ex:
        futs = [ex.submit(compile_one, cc, w[3], w[1], w[2], w[4]) for w in todo]
        done = 0
        for fu in concurrent.futures.as_completed(futs):
            src, dt, rc, msg = fu.result()
            done += 1
            name = os.path.relpath(src, args.port) if src.startswith(args.port) else os.path.basename(src)
            if rc:
                failed.append(src)
                print(f"  FAILED {name} (exit {rc}):\n{msg}", flush=True)
                for f in futs:
                    f.cancel()
            else:
                write_prog(done, name)
                if done % 5 == 0 or dt > 10 or done == len(todo):
                    print(f"  [{already + done}/{len(work)}] {name} ({dt:.1f}s)", flush=True)

    tc = time.time() - t0
    if failed:
        die(f"{len(failed)} translation unit(s) failed")
    print(f"[android-module] compiled in {tc:.1f}s", flush=True)
    if args.compile_only:
        return

    objs = [w[2] for w in work]
    os.makedirs(os.path.dirname(os.path.abspath(args.so_out)), exist_ok=True)
    rsp = os.path.join(args.out, "link.rsp")
    with open(rsp, "w", encoding="utf-8") as f:
        for o in objs:
            f.write('"' + o.replace("\\", "/") + '"\n')

    link_cmd = [cxx]
    if not native_host:
        link_cmd.append(f"--target={args.target}")
    link_cmd += [
        "-shared",
        "-fuse-ld=lld",
        "-Wl,-soname,libInfamous2Game.so",
        "-Wl,--gc-sections",
        "-Wl,-z,noexecstack",
        "-Wl,-z,max-page-size=16384",
        "-o", args.so_out,
        "@" + rsp,
    ]
    if args.libmain:
        if not os.path.isfile(args.libmain):
            die(f"--libmain not found: {args.libmain}")
        link_cmd += [
            "-L" + os.path.dirname(os.path.abspath(args.libmain)),
            "-lmain",
        ]
    else:
        link_cmd += ["-Wl,--allow-shlib-undefined"]
    link_cmd += ["-lm", "-ldl", "-llog"]

    t1 = time.time()
    p = subprocess.run(link_cmd, capture_output=True, text=True, errors="replace")
    tl = time.time() - t1
    if p.returncode != 0:
        print((p.stdout + p.stderr)[-8000:], flush=True)
        die(f"link failed (exit {p.returncode})")
    mb = os.path.getsize(args.so_out) / 1048576.0
    print(f"[android-module] linked {args.so_out} ({mb:.1f} MB) in {tl:.1f}s; total {time.time() - t0:.1f}s", flush=True)


if __name__ == "__main__":
    main()
