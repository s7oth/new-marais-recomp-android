# ⚡ New Marais Recomp (Android)

> **Unofficial, open-source ARM64 / Vulkan static recompilation engine for Android.**  
> **Not affiliated with, endorsed by, or sponsored by Sony Interactive Entertainment LLC or Sucker Punch Productions.**

[![Platform](https://img.shields.io/badge/Platform-Android%2010%2B%20(API%2029%2B)-3DDC84?logo=android&logoColor=white)](#requirements)
[![Architecture](https://img.shields.io/badge/Arch-ARM64--v8a-blue)](#requirements)
[![Graphics](https://img.shields.io/badge/Graphics-Vulkan%201.1%2B-AC162C?logo=vulkan&logoColor=white)](#gpu-compatibility--auto-tuning)
[![License](https://img.shields.io/badge/License-MIT-yellow)](#license--credits)

**New Marais Recomp** brings native ARM64 static recompilation of the PS3 title *inFAMOUS 2* to Android phones and handhelds (such as the AYN Odin 3, Retroid Pocket, Samsung Galaxy, Google Pixel, and MediaTek Dimensity devices) using a custom Vulkan RSX backend, native multi-threaded SPU job runner, Android ADPF performance hints, and a controller-friendly Launch Deck.

> ⚠️ **Legal & Compliance Notice**  
> This repository and its release APK ship **ZERO** copyrighted game assets, **ZERO** game binaries, **ZERO** PS3 firmware files, and **ZERO** proprietary cryptographic keys. You must provide your own legally dumped game files and firmware modules from a console/copy you own.

---

## ✨ Key Features

* **Universal Android GPU Compatibility + Auto-Tuner**
  * **Qualcomm Adreno (6xx / 7xx / 8xx)**: Native Vulkan `textureCompressionBC`, GMEM input-attachment framebuffer fetch, plus optional custom **Mesa Turnip** (`.zip` / `.so`) driver loading with automatic safe fallback.
  * **ARM Mali / Immortalis (Dimensity / Tensor / Exynos)**: Automatic **software BC1 / BC2 / BC3 → RGBA8** texture decoding and smart texture cache sizing (`256–384 MB`) to prevent OOM.
  * **Samsung Xclipse (AMD RDNA mobile)**: Automatic safe `FBF=copy` configuration.
  * **Built-in Hardware Detector**: Automatically probes your GPU, SoC, RAM, and display refresh rate (`60 Hz` / `120 Hz`) on first launch and selects optimal settings—or re-apply anytime with **⚡ AUTO-TUNE FOR MY GPU**.
* **True Locked 60 FPS & Thermal Engineering**
  * **Android ADPF (`APerformanceHintSession`)** + **Choreographer Hardware VSync Phase-Locking** + `Surface.setFrameRate` seamless refresh cadence (`30 / 40 / 60 FPS`).
  * Low-heat idle backoff across SPU wait loops, GCM FIFO waits, and dlogic ticks—verified at **~58–60°C CPU / 46–48°C GPU** during live 60 FPS combat on Snapdragon 8 Elite (AYN Odin 3).
  * Live-switchable CPU affinity profiles (**Cool / No Prime**, **Surge / 1 Prime**, **Overdrive / All 8**).
* **Two Clean Setup Paths (No Copyrighted Code Bundled)**
  * **Fast Path (PC-Built)**: Compile your personal `libInfamous2Game.so` on PC in ~3–4 minutes, copy it over, and play immediately.
  * **Zero-PC Path (On-Device)**: Compile directly on your Android device via Termux (`clang` + `lld`) using resumable, low-RAM PPU chunks (`~350 MB/worker`).
* **Controller & Touch UX**
  * Landscape Launch Deck with full gamepad navigation (`L1`/`R1` tabs, `START` launch).
  * Unified slide-out **Quick Menu** mid-game (`L3 + R3`, `Back`, or `[⚡ MENU]` pill) with live video/FX/lighting sliders, cheats, trophies, touch HUD drag-repositioning, and configurable top-bar auto-fade.
  * One-tap **Save Data Backup & Restore (`.zip`)**.

---

## 📱 Requirements

| Component | Minimum | Recommended |
| :--- | :--- | :--- |
| **OS** | Android 10 (API 29) | Android 13–15 (enables ADPF hints) |
| **CPU** | 64-bit ARMv8-A (`arm64-v8a`) | Snapdragon 8 Gen 2 / 3 / Elite, Dimensity 9300/9400 |
| **GPU** | Vulkan 1.1+ (Adreno, Mali/Immortalis, Xclipse) | Adreno 740 / 750 / 830 or Immortalis-G720 / G925 |
| **RAM** | 8 GB | 12–16 GB |
| **Storage** | ~18 GB free (game dump + shader cache) | 25 GB free |
| **Your Own Files** | Legally dumped decrypted *inFAMOUS 2* v1.04 files + 3 PS3 firmware `.prx` modules | Same |

---

## 🎮 GPU Compatibility & Auto-Tuning

On first launch, **New Marais Recomp** detects your GPU and display refresh rate and applies a tuned profile:

| GPU Family & Tier | BC1–BC3 Textures | Turnip Drivers | Auto-Tuned Profile |
| :--- | :--- | :--- | :--- |
| **Adreno Flagship** (830 / 825+) | Hardware BCn | Supported | **Locked 60 FPS** (`540p`, ADPF, Mailbox) |
| **Adreno High-End** (750 / 740) | Hardware BCn | Supported | **Hero 40 FPS** (`720p` on 120 Hz) / **30 FPS** (60 Hz) |
| **Adreno Mid / Entry** (735 / 6xx) | Hardware BCn | Supported | **Smooth 30 FPS** (`540p`, FXAA/Off) |
| **Immortalis Flagship** (G925 / G720) | Software BC → RGBA8 | System Driver | **40 FPS** (`540p` on 120 Hz) / **30 FPS** (60 Hz), `384 MB` tex cache |
| **Mali High / Mid** (G715 / G710 / G78) | Software BC → RGBA8 | System Driver | **30 FPS** (`540p`), `256–384 MB` tex cache |
| **Samsung Xclipse** (940 / 920) | Hardware BCn | System Driver | **40 / 30 FPS**, `FBF=copy` |

---

## ⬇️ Download & Quick Install

1. Download the latest **`NewMaraisRecomp-vX.X.X-arm64.apk`** from the [**Releases**](../../releases) page.
2. Install the APK on your Android device (enable *Install unknown apps* if prompted).
3. Open **New Marais Recomp** and follow the full step-by-step setup in [**INSTALL_ANDROID.md**](INSTALL_ANDROID.md).

### Summary of Required User-Supplied Files
You will need files dumped from your own legally owned copy & console:
1. **Decrypted Game Folder** (`PS3_GAME/` containing `PARAM.SFO`, `USRDIR/`, etc.) or decrypted `.ISO` (Redump `.ISO` + matching `.dkey` sidecar also supported).
2. **Decrypted v1.04 `EBOOT.elf`** (verified against the v1.04 retail executable hash).
3. **3 Decrypted PS3 Firmware Modules**: `liblv2.prx`, `libsre.prx`, and `libsysmodule.prx` (from your own `dev_flash/sys/external/` dump).
4. **Compiled ARM64 Game Module (`libInfamous2Game.so`)** — built by you either on PC (Fast Path, ~3–4 min) or on-device via Termux (Zero-PC Path).

*(Optional: If you prefer unpacking your own local `PS3UPDAT.PUP`, local `.pkg` updates, or encrypted SELF files directly on-device, you may optionally import your own external `ps3_keys.txt` file in the Setup tab. No keys are included with or linked by this project.)*

---

## 🛠️ Building the APK From Source

### Prerequisites
* JDK 17
* Android SDK (API 34) + Android NDK `27.2.12479018`
* Gradle 8.9+

### Build Commands (Windows PowerShell)
```powershell
$env:JAVA_HOME = "$env:LOCALAPPDATA\Android\jdk-17"
$env:ANDROID_HOME = "$env:LOCALAPPDATA\Android\Sdk"
Set-Location android
gradle :app:assembleRelease --no-daemon
```
Output APK: `android/app/build/outputs/apk/release/app-release.apk` (public compliant build — automatically excludes `libInfamous2Game.so`).

---

## 🎛️ Controls & In-Game Quick Menu

* **Open Quick Menu**: Hold **`L3 + R3`**, press Android **Back**, or tap the top **`[⚡ MENU]`** pill.
* **Toggle On-Screen Touch Pad**: Tap **`[PAD]`** (auto-hides when a hardware controller is connected; top pills auto-fade after 5 seconds, configurable in **Quick Menu → TOUCH**).
* **Handheld Tip (Odin / Retroid / etc.)**: For **Locked 60 FPS**, set your handheld's system performance overlay to **Performance** (or disable 30 FPS AutoTDP) so the OS does not downclock the CPU/GPU mid-frame.

---

## 📜 License & Credits

This project is released under the **MIT License**. Full third-party license texts are bundled inside the APK (**Launch Deck → ABOUT & LICENSES**) and in [`NOTICE`](NOTICE):

* **Upstream Static Recompilation Port** — MIT License, Copyright © 2026 Sami Enazi
* **ps3recomp Runtime & Lifters** — MIT License, Copyright © 2026 Ned Heller / sp00nznet
* **SDL3** — zlib License
* **SPIRV-Tools** — Apache License 2.0 (Khronos Group)
* **Dear ImGui** — MIT License (Omar Cornut)
* **SIMDe** — MIT License (Evan Nemerson & Contributors)
