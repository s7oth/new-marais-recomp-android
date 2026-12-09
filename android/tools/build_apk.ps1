# Full Android APK build driver:
#  1. Configures and builds libSDL3.so + libmain.so via Gradle externalNativeBuild (CMake + NDK r27c)
#  2. Cross-compiles the lifted game module (work/port) into libInfamous2Game.so linked against libmain.so
#  3. Assembles the signed debug APK with libSDL3.so, libmain.so, libInfamous2Game.so, and TouchGamepadView
$ErrorActionPreference = "Stop"

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$androidDir = Join-Path $repoRoot "android"
$androidRoot = Join-Path $env:LOCALAPPDATA "Android"
$jdkDir = Join-Path $androidRoot "jdk-17"
$sdkDir = Join-Path $androidRoot "Sdk"
$ndkDir = Join-Path $sdkDir "ndk\27.2.12479018"
$gradleBat = Join-Path $androidRoot "gradle-8.9\bin\gradle.bat"
$pythonExe = Join-Path $repoRoot "tools-cache\slim\python\python.exe"
if (-not (Test-Path -LiteralPath $pythonExe)) { $pythonExe = "python" }

$env:JAVA_HOME = $jdkDir
$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir
$env:ANDROID_NDK_HOME = $ndkDir
$env:PATH = "$(Join-Path $jdkDir 'bin');$(Join-Path $sdkDir 'platform-tools');$env:PATH"

Write-Host "=== Step A: Build libSDL3.so and libmain.so via Gradle CMake ==="
Push-Location $androidDir
try {
    & $gradleBat :app:externalNativeBuildDebug --no-daemon --stacktrace
    if ($LASTEXITCODE -ne 0) { throw "Gradle externalNativeBuildDebug failed ($LASTEXITCODE)" }
} finally {
    Pop-Location
}

$libmain = Get-ChildItem -Path (Join-Path $androidDir "app\build\intermediates\cxx") -Recurse -Filter "libmain.so" |
           Select-Object -First 1 -ExpandProperty FullName
if (-not $libmain) { throw "Could not find built libmain.so under android\app\build\intermediates\cxx" }
Write-Host "  Found libmain.so: $libmain"

Write-Host "=== Step B: Cross-compile libInfamous2Game.so for arm64-v8a ==="
& $pythonExe -I (Join-Path $androidDir "tools\build_android_module.py") --ndk $ndkDir --libmain $libmain
if ($LASTEXITCODE -ne 0) { throw "build_android_module.py failed ($LASTEXITCODE)" }

Write-Host "=== Step C: Assemble Android APK (assembleDebug) ==="
Push-Location $androidDir
try {
    & $gradleBat :app:assembleDebug --no-daemon --stacktrace
    if ($LASTEXITCODE -ne 0) { throw "Gradle assembleDebug failed ($LASTEXITCODE)" }
} finally {
    Pop-Location
}

$apk = Join-Path $androidDir "app\build\outputs\apk\debug\app-debug.apk"
if (-not (Test-Path -LiteralPath $apk)) { throw "APK not found at $apk" }
Write-Host "=== SUCCESS ==="
Write-Host "APK: $apk ($(([math]::Round((Get-Item $apk).Length / 1MB, 1))) MB)"
