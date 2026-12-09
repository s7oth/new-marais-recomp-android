@echo off
rem The offline bench of natives/spu/job216_lift_native.c (image 216's lifted-function natives), Windows, clang-cl.
rem   natives\spu\bench\build_bench_j216l.cmd [out.exe]        then: bench_j216l.exe <capture> [reps]
rem A capture: PS3_J216L_CAPTURE=<file>:<addr hex>:<skip>:<n> with J216L_CHECK=1 (about 0.5 MB a call).
setlocal
set H=%~dp0
set R=%H%..\..\..
set OUT=%1
if "%OUT%"=="" set OUT=%H%bench_j216l.exe
where clang-cl >nul 2>nul || set PATH=C:\Program Files\LLVM\bin;%PATH%
if not defined VCINSTALLDIR (
  set "PATH=C:\Program Files (x86)\Microsoft Visual Studio\Installer;%PATH%"
  call "C:\Program Files\Microsoft Visual Studio\2022\Community\VC\Auxiliary\Build\vcvars64.bat" >nul 2>nul
)
clang-cl /nologo /O2 /arch:AVX2 /GS- -DSPU_LS_FASTPATH=1 -DSPU_FLOAT_RZ_ONLY=1 /I"%R%\engine\runtime\spu" /I"%R%\engine\runtime" /I"%R%\engine\include" -DJFILE=\"../job216_lift_native.c\" "%H%bench_j216l.c" /Fe"%OUT%" /Fo"%TEMP%\\" -Wno-everything
