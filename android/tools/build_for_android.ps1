<#
.SYNOPSIS
    Fast-Path PC Builder for New Marais Recomp (Android ARM64).
    Compiles your personal arm64-v8a libInfamous2Game.so on PC (~3-4 min at -O2)
    so you can skip the on-device compile wait!

.EXAMPLE
    .\android\tools\build_for_android.ps1
    .\android\tools\build_for_android.ps1 -PushToDevice
#>
param(
    [string]$Eboot = "",
    [string]$DevFlash = "",
    [string]$Ndk = "",
    [string]$March = "armv8-a",
    [int]$Jobs = 0,
    [switch]$PushToDevice
)

$ErrorActionPreference = "Stop"
$root = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)

if (-not $Ndk) {
    $Ndk = $env:ANDROID_NDK_HOME
    if (-not $Ndk) { $Ndk = Join-Path $env:LOCALAPPDATA "Android\Sdk\ndk\27.2.12479018" }
}
$py = Join-Path $Ndk "toolchains\llvm\prebuilt\windows-x86_64\python3\python.exe"
if (-not (Test-Path $py)) { $py = (Get-Command python -ErrorAction SilentlyContinue).Source }
if (-not $py) { throw "Python 3 not found (expected NDK bundled Python at $py)" }

if (-not $Eboot) {
    foreach ($cand in @("eboot\EBOOT_upd104.elf", "work\EBOOT.elf")) {
        $p = Join-Path $root $cand
        if (Test-Path $p) { $Eboot = $p; break }
    }
}
if (-not $Eboot -or -not (Test-Path $Eboot)) {
    throw "Decrypted v1.04 EBOOT.elf not found. Pass -Eboot <path> or run Windows Setup first."
}
if (-not $DevFlash) { $DevFlash = Join-Path $root "game\dev_flash" }

$libmain = Get-ChildItem -Path (Join-Path $root "android\app\build\intermediates\cxx\Release") `
           -Filter "libmain.so" -Recurse -ErrorAction SilentlyContinue | Select-Object -First 1 -ExpandProperty FullName

$outSo = Join-Path $root "android\dist\libInfamous2Game.so"
$workDir = Join-Path $root "android\build_module_arm64"

Write-Host "=== New Marais Recomp Android Fast-Path PC Builder ===" -ForegroundColor Cyan
Write-Host "  EBOOT:   $Eboot"
Write-Host "  Arch:    $March (Android API 29+ arm64-v8a)"
Write-Host "  Output:  $outSo"

# If work/port is already lifted, reuse build_android_module.py directly for maximum speed!
$liftedDir = Join-Path $root "work\port\recompiled"
if (Test-Path $liftedDir) {
    Write-Host "  Using existing lifted sources in work\port..." -ForegroundColor Green
    $cmdArgs = @(
        (Join-Path $root "android\tools\build_android_module.py"),
        "--ndk", $Ndk,
        "--march", $March,
        "--so-out", $outSo
    )
    if ($libmain) { $cmdArgs += @("--libmain", $libmain) }
    if ($Jobs -gt 0) { $cmdArgs += @("--jobs", "$Jobs") }
    & $py @cmdArgs
} else {
    $cmdArgs = @(
        (Join-Path $root "android\tools\ondevice_recomp.py"),
        "--sdk", $root,
        "--eboot", $Eboot,
        "--dev-flash", $DevFlash,
        "--work", $workDir,
        "--out", $outSo,
        "--ndk", $Ndk,
        "--march", $March,
        "--max-chunk-lines", "150000"
    )
    if ($libmain) { $cmdArgs += @("--libmain", $libmain) }
    if ($Jobs -gt 0) { $cmdArgs += @("--jobs", "$Jobs") }
    & $py @cmdArgs
}

if ($LASTEXITCODE -ne 0) { exit $LASTEXITCODE }
Write-Host "`nBuilt successfully: $outSo" -ForegroundColor Green
Write-Host "Copy this file to your Android device and import it in the Launch Deck -> SETUP tab!" -ForegroundColor Yellow

if ($PushToDevice) {
    $adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
    if (-not (Test-Path $adb)) { throw "adb.exe not found at $adb" }
    & $adb push $outSo "/sdcard/Download/libInfamous2Game.so"
    Write-Host "Pushed to /sdcard/Download/libInfamous2Game.so — import it in the Launch Deck!" -ForegroundColor Cyan
}
