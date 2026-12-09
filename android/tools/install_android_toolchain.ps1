# Installs JDK 17 (Temurin), Android SDK + NDK r27c + CMake 3.22.1 + Gradle 8.9 into %LOCALAPPDATA%\Android,
# and fetches Vulkan-Headers v1.3.296, glslang 15.1.0, and SDL3 release-3.4.22 into android\third_party\.
$ErrorActionPreference = "Stop"
[Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
Add-Type -AssemblyName System.IO.Compression.FileSystem

$repoRoot = Split-Path -Parent (Split-Path -Parent $PSScriptRoot)
$androidRoot = Join-Path $env:LOCALAPPDATA "Android"
$sdkDir = Join-Path $androidRoot "Sdk"
$jdkDir = Join-Path $androidRoot "jdk-17"
$gradleDir = Join-Path $androidRoot "gradle-8.9"
$thirdParty = Join-Path $repoRoot "android\third_party"
$dlDir = Join-Path $androidRoot "downloads"

New-Item -ItemType Directory -Force $androidRoot, $sdkDir, $thirdParty, $dlDir | Out-Null

function Download-File([string]$Url, [string]$OutFile, [string]$Label) {
    if (Test-Path -LiteralPath $OutFile) {
        Write-Host "  [cached] $Label"
        return
    }
    Write-Host "  [download] $Label ..."
    $tmp = "$OutFile.part"
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Force }
    & curl.exe -fL --retry 3 --retry-delay 2 -o $tmp $Url
    if ($LASTEXITCODE -ne 0) { throw "Failed to download $Label from $Url" }
    Move-Item -LiteralPath $tmp -Destination $OutFile -Force
}

function Extract-TopDirZip([string]$ZipPath, [string]$DestDir, [string]$Label) {
    Write-Host "  [extract] $Label -> $DestDir"
    $tmp = "$DestDir.unpack"
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Recurse -Force }
    if (Test-Path -LiteralPath $DestDir) { Remove-Item -LiteralPath $DestDir -Recurse -Force }
    [IO.Compression.ZipFile]::ExtractToDirectory($ZipPath, $tmp)
    $top = Get-ChildItem -LiteralPath $tmp -Directory | Select-Object -First 1
    if ($top) {
        Move-Item -LiteralPath $top.FullName -Destination $DestDir
    } else {
        Move-Item -LiteralPath $tmp -Destination $DestDir
    }
    if (Test-Path -LiteralPath $tmp) { Remove-Item -LiteralPath $tmp -Recurse -Force }
}

Write-Host "=== 1. JDK 17 (Eclipse Temurin) ==="
if (-not (Test-Path -LiteralPath (Join-Path $jdkDir "bin\java.exe"))) {
    $jdkZip = Join-Path $dlDir "temurin-17-jdk-win-x64.zip"
    Download-File "https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk" $jdkZip "Temurin JDK 17"
    Extract-TopDirZip $jdkZip $jdkDir "Temurin JDK 17"
} else {
    Write-Host "  [ok] JDK 17 already present at $jdkDir"
}
$env:JAVA_HOME = $jdkDir
$env:PATH = "$(Join-Path $jdkDir 'bin');$env:PATH"
& (Join-Path $jdkDir "bin\java.exe") -version

Write-Host "=== 2. Android Command-Line Tools ==="
$cmdlineLatest = Join-Path $sdkDir "cmdline-tools\latest"
$sdkmanager = Join-Path $cmdlineLatest "bin\sdkmanager.bat"
if (-not (Test-Path -LiteralPath $sdkmanager)) {
    $cliZip = Join-Path $dlDir "commandlinetools-win-11076708_latest.zip"
    Download-File "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip" $cliZip "Android Command-Line Tools"
    New-Item -ItemType Directory -Force (Join-Path $sdkDir "cmdline-tools") | Out-Null
    Extract-TopDirZip $cliZip $cmdlineLatest "Android Command-Line Tools"
} else {
    Write-Host "  [ok] sdkmanager already present at $sdkmanager"
}
$env:ANDROID_HOME = $sdkDir
$env:ANDROID_SDK_ROOT = $sdkDir

Write-Host "=== 3. Android SDK Packages (API 34, Build-Tools 34.0.0, NDK 27.2.12479018, CMake 3.22.1) ==="
$yesStream = ("y`n" * 40)
$yesStream | & $sdkmanager "--sdk_root=$sdkDir" --licenses | Out-Null
$packages = @(
    "platform-tools",
    "platforms;android-34",
    "build-tools;34.0.0",
    "ndk;27.2.12479018",
    "cmake;3.31.6"
)
& $sdkmanager "--sdk_root=$sdkDir" @packages
if ($LASTEXITCODE -ne 0) { throw "sdkmanager failed with exit code $LASTEXITCODE" }

Write-Host "=== 4. Gradle 8.9 ==="
if (-not (Test-Path -LiteralPath (Join-Path $gradleDir "bin\gradle.bat"))) {
    $gradleZip = Join-Path $dlDir "gradle-8.9-bin.zip"
    Download-File "https://services.gradle.org/distributions/gradle-8.9-bin.zip" $gradleZip "Gradle 8.9"
    Extract-TopDirZip $gradleZip $gradleDir "Gradle 8.9"
} else {
    Write-Host "  [ok] Gradle 8.9 already present at $gradleDir"
}

Write-Host "=== 5. Third-party Android C/C++ Sources (Vulkan-Headers, glslang, SDL3) ==="
function Fetch-GitHubTag([string]$Repo, [string]$Tag, [string]$Name) {
    $dest = Join-Path $thirdParty $Name
    $marker = Join-Path $dest ".source"
    if ((Test-Path -LiteralPath $marker) -and ((Get-Content -LiteralPath $marker -Raw).Trim() -eq "$Repo $Tag")) {
        Write-Host "  [ok] $Name ($Repo $Tag) already present"
        return
    }
    $zip = Join-Path $dlDir "$Name-$Tag.zip"
    Download-File "https://codeload.github.com/$Repo/zip/refs/tags/$Tag" $zip "$Repo $Tag"
    Extract-TopDirZip $zip $dest "$Repo $Tag"
    Set-Content -LiteralPath $marker -Value "$Repo $Tag"
}

Fetch-GitHubTag "KhronosGroup/Vulkan-Headers" "v1.3.296" "Vulkan-Headers"
Fetch-GitHubTag "KhronosGroup/glslang" "15.1.0" "glslang"
Fetch-GitHubTag "libsdl-org/SDL" "release-3.4.22" "SDL3"

Write-Host "=== Toolchain & third-party sources ready ==="
Write-Host "  JAVA_HOME=$jdkDir"
Write-Host "  ANDROID_HOME=$sdkDir"
Write-Host "  NDK=$(Join-Path $sdkDir 'ndk\27.2.12479018')"
Write-Host "  CMAKE=$(Join-Path $sdkDir 'cmake\3.22.1\bin')"
Write-Host "  GRADLE=$gradleDir"
