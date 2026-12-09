@echo off
rem The offline bench of the native BSP clipper (natives/spu/job216_bsp_native.c), Windows, clang-cl.
rem   natives\spu\bench\build_bench.cmd [out.exe]          (default bench_j220.exe in this folder)
rem Then: bench_j220.exe <capture> [reps]   (FAST=0|1 in the environment picks the path; default the file's default)
rem A capture comes from the game: PS3_J220_CAPTURE=<file>:<skip>:<n> (about 0.5 MB a call; skip 450000 = m08 gameplay).
setlocal
set H=%~dp0
set R=%H%..\..\..
set OUT=%1
if "%OUT%"=="" set OUT=%H%bench_j220.exe
where clang-cl >nul 2>nul || set PATH=C:\Program Files\LLVM\bin;%PATH%
if not defined VCINSTALLDIR (
  set "PATH=C:\Program Files (x86)\Microsoft Visual Studio\Installer;%PATH%"
  call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat" >nul 2>nul
)
clang-cl /nologo /O2 /arch:AVX2 /GS- -DSPU_LS_FASTPATH=1 -DSPU_FLOAT_RZ_ONLY=1 /I"%R%\engine\runtime\spu" /I"%R%\engine\runtime" /I"%R%\engine\include" -DJFILE=\"../job216_bsp_native.c\" "%H%bench_j220.c" /Fe"%OUT%" /Fo"%TEMP%\\" -Wno-everything
