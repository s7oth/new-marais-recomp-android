# 📲 New Marais Recomp — Android Installation & Setup Guide

Welcome! Because **New Marais Recomp** is a 100% legally clean engine APK, it does **not** include any copyrighted game data, firmware files, game binaries, or cryptographic keys. This guide walks you step-by-step from installing the APK to playing at a smooth 30 / 40 / 60 FPS on your Android device.

---

## Before You Start: What You Need

1. **Android Device**: Android 10+ (API 29+), 64-bit ARM64, Vulkan 1.1+, 8 GB+ RAM, ~18 GB free storage.
2. **New Marais Recomp APK**: Installed from GitHub Releases (`org.newmarais.recomp`).
3. **Your Own Legally Dumped Files**:
   * Decrypted *inFAMOUS 2* disc/ROM folder (`PS3_GAME/PARAM.SFO`, `PS3_GAME/USRDIR/...`) — or a decrypted `.ISO` (or Redump `.ISO` with its matching `.dkey` file in the same folder).
   * Decrypted **v1.04 `EBOOT.elf`**.
   * Decrypted PS3 firmware modules: `liblv2.prx`, `libsre.prx`, `libsysmodule.prx` (only needed if compiling `libInfamous2Game.so` yourself).
   * *(Optional)* If you want to unpack your own local `PS3UPDAT.PUP`, local `.pkg` updates, or encrypted `EBOOT.BIN`/`.sprx` files directly on Android, you can optionally load your own `ps3_keys.txt` file (see [Optional External Keyfile Format](#optional-external-keyfile-format-ps3_keystxt) below).

---

## Step 1 — Install the APK & Grant Storage Access

1. Copy **`app-release.apk`** to your Android device and tap it to install.
2. Open **New Marais Recomp** and read & accept the first-launch **Unofficial Engine Notice**.
   * On first run, the app automatically detects your GPU (Adreno, ARM Mali/Immortalis, or Samsung Xclipse) and screen refresh rate (`60 Hz` / `120 Hz`) and tunes your graphics/thermal settings automatically.
3. Open the **SETUP** tab and tap **GRANT STORAGE ACCESS** so the engine can read your local game folder or `.ISO`.

---

## Step 2 — Choose Your Setup Path

### Option A: Fast Path — Build on PC & Play in Seconds (Recommended, ~3–4 min)

If you have a Windows PC (or already built the PC recomp), compiling the ARM64 module on PC is much faster than compiling on your phone/handheld:

1. On your Windows PC, install **Android NDK r27** (`27.2.12479018`) or set `$env:ANDROID_NDK_HOME`.
2. Place your decrypted `EBOOT.elf` (v1.04) in `eboot\EBOOT_upd104.elf` (or `work\EBOOT.elf`) and your decrypted firmware `.prx` files in `game\dev_flash\sys\external\`.
3. Run the PC Fast-Path Builder in PowerShell:
   ```powershell
   .\android\tools\build_for_android.ps1
   ```
   *(Add `-PushToDevice` if your Android device is connected via USB ADB to push `libInfamous2Game.so` straight to `/sdcard/Download/`.)*
4. Copy these files to your Android device:
   * `android\dist\libInfamous2Game.so` (~120 MB)
   * Your decrypted `EBOOT.elf` (v1.04)
   * Your decrypted `game/` folder (containing `disc/PS3_GAME/...` and `dev_hdd0/` v1.04 update data)
5. In **New Marais Recomp → SETUP → Fast Path**:
   * Tap **IMPORT `libInfamous2Game.so`** and select your built `.so`.
   * Tap **IMPORT `EBOOT.elf` / `.BIN`** and select your decrypted `EBOOT.elf`.
   * Tap **SELECT `game/` FOLDER** and select your game folder.
6. Confirm all checklist items show green ✅, switch to the **PLAY** tab, and tap **⚡ LAUNCH NEW MARAIS RECOMP**!

---

### Option B: Zero-PC Path — Recompile Directly on Your Android Device

No PC? You can compile `libInfamous2Game.so` directly on your phone or handheld using **Termux** (from **F-Droid**, *not* the outdated Google Play version):

1. Install **Termux** from [F-Droid](https://f-droid.org/packages/com.termux/).
2. Open Termux once and run:
   ```bash
   termux-setup-storage
   ```
3. In **New Marais Recomp → SETUP → On-Device Build Path**:
   * **Step 1**: Tap **1. PICK ROM FOLDER OR .ISO** and choose your decrypted game folder (or `.ISO` with optional `.dkey` beside it).
   * **Step 2A**: Tap **2A. IMPORT FIRMWARE (`.prx` / `.zip` / `.PUP`)** and select your 3 decrypted firmware files (`liblv2.prx`, `libsre.prx`, `libsysmodule.prx` — individually or in a single `.zip`), **or** select a local `PS3UPDAT.PUP` if you loaded your own `ps3_keys.txt`.
   * **Step 2B (if needed)**: Tap **IMPORT `EBOOT.elf` / `.BIN`** (in the Fast Path card) to select your v1.04 `EBOOT.elf` (or tap **2B. UNPACK LOCAL UPDATE `.PKG`** if applying local v1.01/v1.03/v1.04 `.pkg` files with your own `ps3_keys.txt`).
   * **Step 3**: Plug your device into a charger and tap **3. RECOMPILE `EBOOT.elf` ON THIS DEVICE**.
4. The app prepares `/sdcard/NewMarais_Build/build_newmarais.sh` and copies the 1-line command to your clipboard (or launches Termux automatically).
   * In Termux, paste and run:
     ```bash
     bash "/sdcard/NewMarais_Build/build_newmarais.sh"
     ```
   * First compile takes ~15–35 minutes depending on your SoC. Every compiled chunk is cached, so if you pause or close Termux you can re-run the same command to resume right where it left off.
5. When Termux prints `=== DONE! ===`, return to **New Marais Recomp** (or tap **CHECK / IMPORT FINISHED BUILD**). The engine auto-imports `libInfamous2Game.so` and you're ready to play!

---

## Step 3 — Recommended Graphics & Thermal Settings

The built-in GPU detector auto-tunes on first launch, and you can switch presets anytime in **PLAY**:

* **⚡ AUTO-TUNE FOR MY GPU**: Automatically picks the best settings for your exact GPU & refresh rate.
* **HERO 40 FPS** *(120 Hz screens)*: Crisp `720p`, ultra-even 3-refresh cadence, cool temperatures (`No Prime`).
* **LOCKED 60 FPS** *(Snapdragon 8 Elite / Flagships)*: `540p` + CAS Sharpening, ADPF hints, hardware VSync phase-lock, low-heat idle waits (`~58–60°C CPU / 46–48°C GPU` on Odin 3).
* **GUARDIAN 30 FPS** *(Mid-range / Mali / Max Battery)*: Coolest temperatures and longest battery life.
* **GPU & DRIVERS Tab**:
  * **Qualcomm Adreno**: Works out of the box with System GPU Driver; optionally import AdrenoTools **Mesa Turnip** `.zip`/`.so` packages.
  * **ARM Mali / Immortalis & Samsung Xclipse**: Stay on **System GPU Driver** (Turnip is Adreno-only). Mali automatically uses built-in software BC1–BC3 → RGBA8 texture decoding.

---

## Optional External Keyfile Format (`ps3_keys.txt`)

**You do NOT need a keyfile** if you already supply decrypted `EBOOT.elf`, decrypted disc folder/`.ISO`, and decrypted `.prx` firmware modules.

If you choose to unpack your own local retail `PS3UPDAT.PUP`, local `.pkg` updates, or encrypted SELF files on-device, you can import your own plain-text `ps3_keys.txt` via **SETUP → OPTIONAL: IMPORT `ps3_keys.txt`** using this syntax (`#` lines are comments):

```ini
# Optional user-supplied local key file (never distributed with this app)
SCEPKG_ERK=<64-hex-chars>
SCEPKG_RIV=<32-hex-chars>
PS3_GPKG_KEY=<32-hex-chars>
PSP_PKG_KEY=<32-hex-chars>
NP_KLIC_FREE=<32-hex-chars>
NP_KLIC_KEY=<32-hex-chars>
D1_KEY=<32-hex-chars>
D1_IV=<32-hex-chars>
APP:0x0010=<64-hex-ERK>,<32-hex-RIV>
NPDRM:0x0010=<64-hex-ERK>,<32-hex-RIV>
```

---

## Troubleshooting

* **Game stuck below 60 FPS on Odin / Android Handhelds**: Switch your handheld's system performance profile from *AutoTDP / Standard* to **Performance** so the OS does not cap CPU/GPU clocks.
* **Black screen or crash after switching custom Turnip drivers**: Open **GPU & DRIVERS**, switch back to **System GPU Driver**, and tap **Clear Shader Cache**.
* **Upgrading from an earlier dev build (`io.github.erikomis.infamous2recomp`)**: The public release uses the clean package ID `org.newmarais.recomp`. Copy your existing `game/`, `eboot/`, `saves/`, and `settings.ini` from `/Android/data/io.github.erikomis.infamous2recomp/files/` to `/Android/data/org.newmarais.recomp/files/` (or use **Backup Saves (.zip)** / **Restore Saves (.zip)** in the Launch Deck).
