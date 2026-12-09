package org.newmarais.recomp;

import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.FileReader;
import java.io.FileWriter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/**
 * Unified configuration, Turnip/custom Vulkan driver manager, and touch-layout store
 * shared by LauncherActivity, Infamous2Activity, QuickMenuOverlay, and TouchGamepadView.
 */
public final class PortConfig {

    private static final String PREFS_TOUCH = "infamous2_touch_prefs";

    public static final String KEY_FPS_CAP          = "PS3RECOMP_FPS_CAP";
    public static final String KEY_PRESENT          = "PS3RECOMP_VK_PRESENT";
    public static final String KEY_CAP_SMOOTH       = "PS3_CAP_SMOOTH";
    public static final String KEY_INPUT_PACE       = "PS3_INPUT_PACE";
    public static final String KEY_CPU_PLACE        = "PS3_CPU_PLACE";
    public static final String KEY_CPU_PLACE_MAIN   = "PS3_CPU_PLACE_MAIN";
    public static final String KEY_CORE_SCARCE      = "PS3_CORE_SCARCE";
    public static final String KEY_JOBS_PRIO        = "PS3_NATIVE_JOBS_PRIO";
    public static final String KEY_FAR_WORK         = "PS3_FAR_WORK";
    public static final String KEY_FAR_WORK_M       = "PS3_FAR_WORK_M";
    public static final String KEY_SPU_WAIT_SPIN    = "PS3_SPU_WAIT_SPIN";
    public static final String KEY_VK_TQ_SPIN       = "PS3RECOMP_VK_TQ_SPIN_US";
    public static final String KEY_GCM_SPIN         = "PS3RECOMP_GCM_SPIN_US";
    public static final String KEY_TEXCACHE_MB      = "PS3RECOMP_ENG_TEXCACHE_MB";
    public static final String KEY_RENDER_SCALE     = "PS3RECOMP_RENDER_SCALE";
    public static final String KEY_AA               = "PS3RECOMP_AA";
    public static final String KEY_SHARPEN          = "PS3RECOMP_SHARPEN";
    public static final String KEY_SHADOW_RES       = "PS3RECOMP_SHADOW_RES";
    public static final String KEY_DETAIL_DIST      = "PS3RECOMP_DETAIL_DISTANCE";
    public static final String KEY_CROWD_DENSITY    = "PS3_CROWD_DENSITY";
    public static final String KEY_SSAO             = "PS3RECOMP_SSAO";
    public static final String KEY_SOFT_SHADOWS     = "PS3RECOMP_SOFT_SHADOWS";
    public static final String KEY_DOF              = "PS3RECOMP_DOF";
    public static final String KEY_EDGE_BLUR        = "PS3RECOMP_EDGE_BLUR";
    public static final String KEY_FX_RES           = "PS3RECOMP_FX_RES";
    public static final String KEY_FX_GLOW          = "PS3RECOMP_FX_GLOW";
    public static final String KEY_SHADOW_LOD       = "PS3RECOMP_SHADOW_LOD";
    public static final String KEY_SSAO_STRENGTH    = "PS3RECOMP_SSAO_STRENGTH";
    public static final String KEY_LIGHT_DITHER     = "PS3RECOMP_LIGHT_DITHER";
    public static final String KEY_TONE_SHADOWS     = "PS3RECOMP_TONE_SHADOWS";
    public static final String KEY_TONE_MIDTONES    = "PS3RECOMP_TONE_MIDTONES";
    public static final String KEY_TONE_HIGHLIGHTS  = "PS3RECOMP_TONE_HIGHLIGHTS";
    public static final String KEY_CLARITY          = "PS3RECOMP_CLARITY";
    public static final String KEY_FOV              = "PS3_FOV";
    public static final String KEY_HUD_SCALE        = "PS3RECOMP_HUD_SCALE";
    public static final String KEY_ANISO            = "PS3RECOMP_ANISO";
    public static final String KEY_HUD              = "PS3_OVERLAY_HUD";
    public static final String KEY_HUD_CORNER       = "PS3_OVERLAY_HUD_CORNER";
    public static final String KEY_HUD_GRAPH        = "PS3_OVERLAY_HUD_GRAPH";
    public static final String KEY_HUD_CPU          = "PS3_OVERLAY_HUD_CPU";
    public static final String KEY_AUDIO_VOL        = "PS3_AUDIO_VOLUME";
    public static final String KEY_MUSIC_VOL        = "PS3_MUSIC_VOLUME";
    public static final String KEY_BUTTON_ICONS     = "PS3_BUTTON_ICONS";
    public static final String KEY_RUMBLE           = "PS3_RUMBLE";
    public static final String KEY_RUMBLE_STRENGTH  = "PS3_RUMBLE_STRENGTH";
    public static final String KEY_DRIVER_PATH      = "PS3RECOMP_VK_DRIVER_PATH";
    public static final String KEY_VK_DEVICE        = "PS3RECOMP_VK_DEVICE";
    public static final String KEY_VK_FBF           = "PS3RECOMP_VK_FBF";
    public static final String KEY_VK_ZDIRECT       = "PS3RECOMP_VK_ZDIRECT";
    public static final String KEY_DMERGE           = "PS3_PC_DMERGE";
    public static final String KEY_HOST_AFFINITY    = "PS3_HOST_AFFINITY";
    public static final String KEY_JOB_THREADS      = "PS3_NATIVE_JOBS_THREADS";
    public static final String KEY_GAME_MODULE      = "PS3_GAME_MODULE";
    public static final String KEY_VFS_ROOT         = "PS3_VFS_ROOT";
    public static final String KEY_EBOOT_PATH       = "PS3_EBOOT_PATH";

    public static final class DriverInfo {
        public final String id;
        public final String name;
        public final String version;
        public final String author;
        public final String soPath; // empty for system driver

        public DriverInfo(String id, String name, String version, String author, String soPath) {
            this.id = id;
            this.name = name;
            this.version = version;
            this.author = author;
            this.soPath = soPath;
        }

        public boolean isSystem() {
            return soPath == null || soPath.isEmpty();
        }

        public String displayLabel() {
            if (isSystem()) return name;
            StringBuilder sb = new StringBuilder(name);
            if (version != null && !version.isEmpty()) sb.append(" ").append(version);
            if (author != null && !author.isEmpty()) sb.append(" (").append(author).append(")");
            return sb.toString();
        }
    }

    private PortConfig() {}

    public static File getDataDir(Context ctx) {
        File ext = ctx.getExternalFilesDir(null);
        if (ext == null) ext = ctx.getFilesDir();
        if (!ext.exists()) ext.mkdirs();
        return ext;
    }

    public static File getSettingsFile(Context ctx) {
        return new File(getDataDir(ctx), "settings.ini");
    }

    public static File getShaderCacheDir(Context ctx) {
        return new File(getDataDir(ctx), "shader_cache");
    }

    public static File getDriversRoot(Context ctx) {
        // Store executable custom Vulkan .so drivers in app-private internal storage (exec-allowed).
        File dir = new File(ctx.getFilesDir(), "drivers");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getModulesDir(Context ctx) {
        // App-private internal storage where Android allows dlopen() of user-built/imported libInfamous2Game.so.
        File dir = new File(ctx.getFilesDir(), "modules");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    public static File getImportedModuleFile(Context ctx) {
        return new File(getModulesDir(ctx), "libInfamous2Game.so");
    }

    public static boolean hasGameModule(Context ctx) {
        File imp = getImportedModuleFile(ctx);
        if (imp.isFile() && imp.length() > 1024 * 1024) return true;
        String nat = ctx.getApplicationInfo().nativeLibraryDir;
        if (nat != null) {
            File bundled = new File(nat, "libInfamous2Game.so");
            if (bundled.isFile() && bundled.length() > 1024 * 1024) return true;
        }
        return false;
    }

    public static String getGameModuleStatus(Context ctx) {
        File imp = getImportedModuleFile(ctx);
        if (imp.isFile() && imp.length() > 1024 * 1024) {
            return String.format(Locale.US, "Ready (User-built, %.1f MB)", imp.length() / 1048576.0);
        }
        String nat = ctx.getApplicationInfo().nativeLibraryDir;
        if (nat != null) {
            File bundled = new File(nat, "libInfamous2Game.so");
            if (bundled.isFile() && bundled.length() > 1024 * 1024) {
                return String.format(Locale.US, "Ready (Bundled dev, %.1f MB)", bundled.length() / 1048576.0);
            }
        }
        return "Missing (Build on-device or import PC-built .so)";
    }

    public static File importGameModule(Context ctx, Uri uri) throws IOException {
        String name = queryDisplayName(ctx, uri);
        if (name == null) name = "libInfamous2Game.so";
        File dst = getImportedModuleFile(ctx);
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("Cannot open selected module file");
            if (name.toLowerCase(Locale.US).endsWith(".zip")) {
                boolean found = false;
                try (ZipInputStream zis = new ZipInputStream(is)) {
                    ZipEntry ze;
                    while ((ze = zis.getNextEntry()) != null) {
                        if (!ze.isDirectory() && ze.getName().endsWith("libInfamous2Game.so")) {
                            copyStream(zis, tmp);
                            found = true;
                            break;
                        }
                    }
                }
                if (!found) throw new IOException("Zip does not contain libInfamous2Game.so");
            } else {
                copyStream(is, tmp);
            }
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        validateArm64Elf(tmp);
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            throw new IOException("Could not save imported libInfamous2Game.so");
        }
        dst.setReadable(true, false);
        dst.setExecutable(true, false);
        return dst;
    }

    public static File importGameModuleFromFile(Context ctx, File src) throws IOException {
        if (src == null || !src.isFile()) throw new IOException("Module file not found");
        validateArm64Elf(src);
        File dst = getImportedModuleFile(ctx);
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (FileInputStream fis = new FileInputStream(src)) {
            copyStream(fis, tmp);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) {
            tmp.delete();
            throw new IOException("Could not install libInfamous2Game.so");
        }
        dst.setReadable(true, false);
        dst.setExecutable(true, false);
        return dst;
    }

    private static void validateArm64Elf(File f) throws IOException {
        if (f.length() < 1024 * 1024) {
            throw new IOException("File is too small to be libInfamous2Game.so");
        }
        byte[] hdr = new byte[20];
        try (FileInputStream fis = new FileInputStream(f)) {
            if (fis.read(hdr) < 20) throw new IOException("Truncated ELF header");
        }
        if (hdr[0] != 0x7F || hdr[1] != 'E' || hdr[2] != 'L' || hdr[3] != 'F') {
            throw new IOException("Selected file is not an ELF shared library");
        }
        if (hdr[4] != 2 || hdr[5] != 1) {
            throw new IOException("Expected 64-bit little-endian ELF (arm64-v8a)");
        }
        int eMachine = (hdr[18] & 0xFF) | ((hdr[19] & 0xFF) << 8);
        if (eMachine != 183) { // EM_AARCH64
            throw new IOException("Expected ARM64 library (EM_AARCH64=183), got machine " + eMachine);
        }
    }

    public static File importEbootElf(Context ctx, Uri uri) throws IOException {
        File ebootDir = new File(getDataDir(ctx), "eboot");
        if (!ebootDir.exists()) ebootDir.mkdirs();
        File dst = new File(ebootDir, "EBOOT_upd104.elf");
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("Cannot open selected EBOOT file");
            copyStream(is, tmp);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        byte[] hdr = new byte[20];
        try (FileInputStream fis = new FileInputStream(tmp)) {
            if (fis.read(hdr) < 20) { tmp.delete(); throw new IOException("Truncated EBOOT file"); }
        }
        if (hdr[0] == 'S' && hdr[1] == 'C' && hdr[2] == 'E' && hdr[3] == 0) {
            // Encrypted SELF (EBOOT.BIN): only decryptable if user imported their own external ps3_keys.txt.
            try {
                Ps3RomTools.ExternalKeyStore keys = Ps3RomTools.loadUserKeys(getDataDir(ctx));
                Ps3RomTools.decryptSelf(tmp, dst, keys);
                tmp.delete();
                return dst;
            } catch (IOException e) {
                tmp.delete();
                throw e;
            }
        }
        if (hdr[0] != 0x7F || hdr[1] != 'E' || hdr[2] != 'L' || hdr[3] != 'F') {
            tmp.delete();
            throw new IOException("Selected file is not a valid EBOOT.elf or EBOOT.BIN");
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) { tmp.delete(); throw new IOException("Could not save EBOOT.elf"); }
        return dst;
    }

    /** Import an optional user-supplied external ps3_keys.txt file (zero keys ship in the APK). */
    public static int importExternalKeys(Context ctx, Uri uri) throws IOException {
        File dst = Ps3RomTools.getKeysFile(getDataDir(ctx));
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        File tmp = new File(dst.getAbsolutePath() + ".tmp");
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("Cannot open selected key file");
            copyStream(is, tmp);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        Ps3RomTools.ExternalKeyStore ks = Ps3RomTools.ExternalKeyStore.loadFromFile(tmp);
        if (ks.isEmpty()) {
            tmp.delete();
            throw new IOException("No valid KEY=HEX entries found in selected file");
        }
        if (dst.exists()) dst.delete();
        if (!tmp.renameTo(dst)) { tmp.delete(); throw new IOException("Could not save ps3_keys.txt"); }
        return ks.totalKeyCount();
    }

    /**
     * Import local firmware files with zero network downloads:
     *   - Accepts already-extracted liblv2 / libsre / libsysmodule (.prx or .sprx)
     *   - Accepts a .zip containing those modules
     *   - Accepts a local user-supplied PS3UPDAT.PUP (if user imported ps3_keys.txt)
     */
    public static String importLocalFirmware(Context ctx, Uri uri, Ps3RomTools.ProgressCallback cb) throws IOException {
        String name = queryDisplayName(ctx, uri);
        if (name == null) name = "firmware";
        String lower = name.toLowerCase(Locale.US);
        File flashDir = new File(getDataDir(ctx), "game/dev_flash");
        File extDir = new File(flashDir, "sys/external");
        if (!extDir.exists()) extDir.mkdirs();

        if (lower.endsWith(".pup")) {
            File tmp = new File(getDataDir(ctx), "tmp_local.pup");
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) throw new IOException("Cannot open PS3UPDAT.PUP");
                copyStream(is, tmp);
            } catch (IOException e) {
                tmp.delete();
                throw e;
            }
            try {
                Ps3RomTools.ExternalKeyStore keys = Ps3RomTools.loadUserKeys(getDataDir(ctx));
                int n = Ps3RomTools.extractLocalPupFirmware(tmp, flashDir, keys, cb);
                return "Extracted " + n + "/3 firmware modules from local PS3UPDAT.PUP";
            } finally {
                tmp.delete();
            }
        }

        if (lower.endsWith(".zip")) {
            int found = 0;
            try (InputStream is = ctx.getContentResolver().openInputStream(uri);
                 ZipInputStream zis = new ZipInputStream(is)) {
                if (is == null) throw new IOException("Cannot open firmware .zip");
                ZipEntry ze;
                while ((ze = zis.getNextEntry()) != null) {
                    if (ze.isDirectory()) continue;
                    String base = new File(ze.getName()).getName().toLowerCase(Locale.US);
                    if (isNeededFirmwareName(base)) {
                        File dst = new File(extDir, base);
                        copyStream(zis, dst);
                        found++;
                    }
                }
            }
            if (found == 0) throw new IOException("Zip did not contain liblv2, libsre, or libsysmodule (.prx/.sprx)");
            return "Imported " + found + " firmware module(s) from zip";
        }

        if (isNeededFirmwareName(lower)) {
            File dst = new File(extDir, lower);
            try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
                if (is == null) throw new IOException("Cannot open " + name);
                copyStream(is, dst);
            }
            return "Imported " + lower;
        }
        throw new IOException("Select liblv2 / libsre / libsysmodule (.prx or .sprx), a .zip of them, or a local PS3UPDAT.PUP");
    }

    private static boolean isNeededFirmwareName(String lowerName) {
        return lowerName.equals("liblv2.prx") || lowerName.equals("liblv2.sprx")
                || lowerName.equals("libsre.prx") || lowerName.equals("libsre.sprx")
                || lowerName.equals("libsysmodule.prx") || lowerName.equals("libsysmodule.sprx");
    }

    /** Unpack a user-supplied local update .pkg into game/dev_hdd0/game/<titleId>. */
    public static int importLocalUpdatePkg(Context ctx, Uri uri, String titleId,
                                           Ps3RomTools.ProgressCallback cb) throws IOException {
        if (titleId == null || titleId.isEmpty()) titleId = "BCUS98125";
        File tmp = new File(getDataDir(ctx), "tmp_local_upd.pkg");
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("Cannot open selected .pkg file");
            copyStream(is, tmp);
        } catch (IOException e) {
            tmp.delete();
            throw e;
        }
        try {
            File hdd0Dir = new File(getDataDir(ctx), "game/dev_hdd0/game/" + titleId);
            Ps3RomTools.ExternalKeyStore keys = Ps3RomTools.loadUserKeys(getDataDir(ctx));
            int count = Ps3RomTools.extractLocalPkg(tmp, hdd0Dir, keys, cb);
            File updEboot = new File(hdd0Dir, "USRDIR/EBOOT.BIN");
            if (updEboot.isFile() && !keys.isEmpty()) {
                File outElf = new File(new File(getDataDir(ctx), "eboot"), "EBOOT_upd104.elf");
                try {
                    Ps3RomTools.decryptSelf(updEboot, outElf, keys);
                } catch (IOException ignored) {
                }
            }
            return count;
        } finally {
            tmp.delete();
        }
    }

    public static Map<String, String> loadSettings(Context ctx) {
        Map<String, String> map = new LinkedHashMap<>();
        // Recommended Android defaults (matching main.cpp PS3_OVERLAY_DEFAULTS)
        map.put(KEY_FPS_CAP, "40");
        map.put(KEY_PRESENT, "fifo");
        map.put(KEY_CAP_SMOOTH, "1");
        map.put(KEY_RENDER_SCALE, "1");
        map.put(KEY_AA, "smaa");
        map.put(KEY_SHARPEN, "0.30");
        map.put(KEY_SHADOW_RES, "1");
        map.put(KEY_DETAIL_DIST, "low");
        map.put(KEY_CROWD_DENSITY, "100");
        map.put(KEY_SSAO, "0");
        map.put(KEY_SOFT_SHADOWS, "0");
        map.put(KEY_DOF, "1");
        map.put(KEY_ANISO, "16");
        map.put(KEY_HUD, "1");
        map.put(KEY_AUDIO_VOL, "100");
        map.put(KEY_MUSIC_VOL, "100");
        map.put(KEY_BUTTON_ICONS, "ps3");
        map.put(KEY_RUMBLE, "1");
        map.put(KEY_DRIVER_PATH, "");
        map.put(KEY_VK_DEVICE, "");
        map.put(KEY_VK_FBF, "input");
        map.put(KEY_VK_ZDIRECT, "0");
        map.put(KEY_DMERGE, "3");
        map.put(KEY_HOST_AFFINITY, "noprime");
        map.put(KEY_JOB_THREADS, "0");
        map.put(KEY_GCM_SPIN, "20");

        File ini = getSettingsFile(ctx);
        if (!ini.isFile()) return map;

        try (BufferedReader br = new BufferedReader(new FileReader(ini))) {
            String line;
            while ((line = br.readLine()) != null) {
                String t = line.trim();
                if (t.isEmpty() || t.startsWith("#") || t.startsWith(";") || t.startsWith("[")) continue;
                int eq = t.indexOf('=');
                if (eq <= 0) continue;
                String k = t.substring(0, eq).trim();
                String v = t.substring(eq + 1).trim();
                if (!k.isEmpty()) map.put(k, v);
            }
        } catch (IOException ignored) {
        }
        return map;
    }

    public static void saveSettings(Context ctx, Map<String, String> values) {
        File ini = getSettingsFile(ctx);
        // Preserve any extra keys (such as cheats) already written to settings.ini by the engine.
        Map<String, String> merged = new LinkedHashMap<>();
        if (ini.isFile()) {
            try (BufferedReader br = new BufferedReader(new FileReader(ini))) {
                String line;
                while ((line = br.readLine()) != null) {
                    String t = line.trim();
                    if (t.isEmpty() || t.startsWith("#") || t.startsWith(";") || t.startsWith("[")) continue;
                    int eq = t.indexOf('=');
                    if (eq <= 0) continue;
                    merged.put(t.substring(0, eq).trim(), t.substring(eq + 1).trim());
                }
            } catch (IOException ignored) {
            }
        }
        for (Map.Entry<String, String> e : values.entrySet()) {
            String v = e.getValue();
            if (v == null || v.isEmpty()) {
                merged.remove(e.getKey());
            } else {
                merged.put(e.getKey(), v);
            }
        }
        try (BufferedWriter bw = new BufferedWriter(new FileWriter(ini, false))) {
            bw.write("# New Marais Recomp Android settings (managed by Launch Deck and Quick Menu)\n");
            for (Map.Entry<String, String> e : merged.entrySet()) {
                bw.write(e.getKey());
                bw.write('=');
                bw.write(e.getValue());
                bw.write('\n');
            }
        } catch (IOException ignored) {
        }
    }

    public static void updateSingleSetting(Context ctx, String key, String value) {
        Map<String, String> cur = loadSettings(ctx);
        if (value == null || value.isEmpty()) cur.remove(key);
        else cur.put(key, value);
        saveSettings(ctx, cur);
    }

    public static void applyPreset(Map<String, String> s, String preset, DeviceProfile profile) {
        applyPreset(s, preset);
        if (profile != null) {
            profile.applyHardwareSafeguards(s);
        }
    }

    public static void applyPreset(Map<String, String> s, String preset) {
        if ("smooth40".equals(preset)) {
            s.put(KEY_RENDER_SCALE, "1");
            s.put(KEY_FPS_CAP, "40");
            s.put(KEY_PRESENT, "fifo");
            s.put(KEY_CAP_SMOOTH, "1");
            s.put(KEY_INPUT_PACE, "0");
            s.put(KEY_HOST_AFFINITY, "noprime");
            s.put(KEY_CPU_PLACE, "0");
            s.put(KEY_CPU_PLACE_MAIN, "0");
            s.put(KEY_CORE_SCARCE, "1");
            s.put(KEY_JOB_THREADS, "0");
            s.put(KEY_JOBS_PRIO, "1");
            s.put(KEY_FAR_WORK, "0");
            s.put(KEY_FAR_WORK_M, "");
            s.put(KEY_SPU_WAIT_SPIN, "0");
            s.put(KEY_VK_TQ_SPIN, "4");
            s.put(KEY_GCM_SPIN, "20");
            s.put(KEY_SHADOW_RES, "1");
            s.put(KEY_SOFT_SHADOWS, "0");
            s.put(KEY_SSAO, "0");
            s.put(KEY_DOF, "1");
            s.put(KEY_FX_RES, "0");
            s.put(KEY_ANISO, "4");
            s.put(KEY_DETAIL_DIST, "normal");
            s.put(KEY_AA, "smaa");
            s.put(KEY_CROWD_DENSITY, "100");
        } else if ("perf60".equals(preset)) {
            // True Locked 60 FPS: all 8 cores (6 SPU workers spilling onto both Prime cores), ADPF hints,
            // hardware VSync phase-lock, Edge low-priority ring, far-walker CPU cuts, and low-heat idle spins.
            s.put(KEY_RENDER_SCALE, "0.75");
            s.put(KEY_FPS_CAP, "60");
            s.put(KEY_PRESENT, "mailbox");
            s.put(KEY_CAP_SMOOTH, "1");
            s.put(KEY_INPUT_PACE, "0");
            s.put(KEY_HOST_AFFINITY, "0");
            s.put(KEY_CPU_PLACE, "0");
            s.put(KEY_CPU_PLACE_MAIN, "0");
            s.put(KEY_CORE_SCARCE, "0");
            s.put(KEY_JOB_THREADS, "6");
            s.put(KEY_JOBS_PRIO, "1");
            s.put(KEY_FAR_WORK, "1");
            s.put(KEY_FAR_WORK_M, "25,50");
            s.put(KEY_SPU_WAIT_SPIN, "0");
            s.put(KEY_VK_TQ_SPIN, "4");
            s.put(KEY_GCM_SPIN, "20");
            s.put(KEY_SHADOW_RES, "1");
            s.put(KEY_SOFT_SHADOWS, "0");
            s.put(KEY_SSAO, "0");
            s.put(KEY_DOF, "0");
            s.put(KEY_FX_RES, "0");
            s.put(KEY_ANISO, "2");
            s.put(KEY_DETAIL_DIST, "low");
            s.put(KEY_AA, "fxaa");
            s.put(KEY_SHARPEN, "0.40");
            s.put(KEY_CROWD_DENSITY, "50");
        } else if ("cool30".equals(preset)) {
            s.put(KEY_RENDER_SCALE, "1");
            s.put(KEY_FPS_CAP, "30");
            s.put(KEY_PRESENT, "fifo");
            s.put(KEY_CAP_SMOOTH, "1");
            s.put(KEY_INPUT_PACE, "0");
            s.put(KEY_HOST_AFFINITY, "noprime");
            s.put(KEY_CPU_PLACE, "0");
            s.put(KEY_CPU_PLACE_MAIN, "0");
            s.put(KEY_CORE_SCARCE, "1");
            s.put(KEY_JOB_THREADS, "0");
            s.put(KEY_JOBS_PRIO, "1");
            s.put(KEY_FAR_WORK, "0");
            s.put(KEY_FAR_WORK_M, "");
            s.put(KEY_SPU_WAIT_SPIN, "0");
            s.put(KEY_VK_TQ_SPIN, "2");
            s.put(KEY_GCM_SPIN, "20");
            s.put(KEY_SHADOW_RES, "1");
            s.put(KEY_SOFT_SHADOWS, "0");
            s.put(KEY_SSAO, "0");
            s.put(KEY_DOF, "1");
            s.put(KEY_FX_RES, "0");
            s.put(KEY_ANISO, "4");
            s.put(KEY_DETAIL_DIST, "normal");
            s.put(KEY_AA, "smaa");
            s.put(KEY_CROWD_DENSITY, "75");
        } else if ("max".equals(preset)) {
            s.put(KEY_RENDER_SCALE, "1.25");
            s.put(KEY_FPS_CAP, "60");
            s.put(KEY_PRESENT, "mailbox");
            s.put(KEY_CAP_SMOOTH, "1");
            s.put(KEY_INPUT_PACE, "0");
            s.put(KEY_HOST_AFFINITY, "0");
            s.put(KEY_CPU_PLACE, "0");
            s.put(KEY_CPU_PLACE_MAIN, "0");
            s.put(KEY_CORE_SCARCE, "0");
            s.put(KEY_JOB_THREADS, "6");
            s.put(KEY_JOBS_PRIO, "1");
            s.put(KEY_FAR_WORK, "0");
            s.put(KEY_FAR_WORK_M, "");
            s.put(KEY_SPU_WAIT_SPIN, "0");
            s.put(KEY_VK_TQ_SPIN, "4");
            s.put(KEY_GCM_SPIN, "20");
            s.put(KEY_SHADOW_RES, "2");
            s.put(KEY_SOFT_SHADOWS, "1");
            s.put(KEY_SSAO, "1");
            s.put(KEY_DOF, "1");
            s.put(KEY_FX_RES, "1");
            s.put(KEY_ANISO, "8");
            s.put(KEY_DETAIL_DIST, "high");
            s.put(KEY_AA, "smaa");
            s.put(KEY_CROWD_DENSITY, "100");
        }
    }

    // ---- Game files check --------------------------------------------------

    public static File findEbootElf(Context ctx, Map<String, String> settings) {
        if (settings != null) {
            String custom = settings.get(KEY_EBOOT_PATH);
            if (custom != null && !custom.isEmpty()) {
                File f = new File(custom);
                if (f.isFile()) return f;
            }
        }
        File ext = getDataDir(ctx);
        String[] candidates = {
            "eboot/EBOOT_upd104.elf",
            "work/EBOOT.elf",
            "EBOOT.elf",
            "game/EBOOT.elf",
            "game/disc/PS3_GAME/USRDIR/EBOOT.elf",
            "game/PS3_GAME/USRDIR/EBOOT.elf"
        };
        for (String c : candidates) {
            File f = new File(ext, c);
            if (f.isFile()) return f;
        }
        return null;
    }

    public static boolean hasFirmwareSprx(Context ctx) {
        File flash = new File(getDataDir(ctx), "game/dev_flash/sys/external");
        return hasOneFw(flash, "liblv2") && hasOneFw(flash, "libsre") && hasOneFw(flash, "libsysmodule");
    }

    private static boolean hasOneFw(File extDir, String base) {
        return new File(extDir, base + ".prx").isFile() || new File(extDir, base + ".sprx").isFile();
    }

    public static boolean hasRomDisc(Context ctx, Map<String, String> settings) {
        if (settings != null) {
            String vfs = settings.get(KEY_VFS_ROOT);
            if (vfs != null && !vfs.isEmpty()) {
                File f = new File(vfs);
                if (new File(f, "PS3_GAME/PARAM.SFO").isFile() || new File(f, "PARAM.SFO").isFile()) {
                    return true;
                }
            }
        }
        File ext = getDataDir(ctx);
        return new File(ext, "game/disc/PS3_GAME/PARAM.SFO").isFile()
                || new File(ext, "game/PS3_GAME/PARAM.SFO").isFile();
    }

    public static boolean hasGameFiles(Context ctx) {
        return findEbootElf(ctx, loadSettings(ctx)) != null;
    }

    public static boolean isFullyReadyToPlay(Context ctx, Map<String, String> settings) {
        return findEbootElf(ctx, settings) != null && hasGameModule(ctx);
    }

    // ---- Shader cache management ------------------------------------------

    public static String getShaderCacheSummary(Context ctx) {
        File dir = getShaderCacheDir(ctx);
        if (!dir.isDirectory()) return "0.0 MB (empty)";
        long[] stats = new long[2]; // bytes, count
        sumFiles(dir, stats);
        return String.format(Locale.US, "%.1f MB (%d files)", stats[0] / (1024.0 * 1024.0), stats[1]);
    }

    public static void clearShaderCache(Context ctx) {
        File dir = getShaderCacheDir(ctx);
        if (dir.isDirectory()) {
            File[] list = dir.listFiles();
            if (list != null) {
                for (File f : list) deleteRecursive(f);
            }
        }
    }

    // ---- Save Data Backup / Restore (.zip) --------------------------------

    public static File getSavesDir(Context ctx) {
        File gd = new File(new File(getDataDir(ctx), "game"), "gamedata");
        if (gd.isDirectory()) return gd;
        File saves = new File(getDataDir(ctx), "saves");
        if (!saves.exists()) saves.mkdirs();
        return saves;
    }

    public static String getSavesSummary(Context ctx) {
        File dir = getSavesDir(ctx);
        if (!dir.isDirectory()) return "No save files yet";
        long[] stats = new long[2];
        sumFiles(dir, stats);
        if (stats[1] == 0) return "No save files yet";
        return String.format(Locale.US, "%d files (%.2f MB)", stats[1], stats[0] / (1024.0 * 1024.0));
    }

    public static int backupSavesToZip(Context ctx, Uri destUri) throws IOException {
        File root = getSavesDir(ctx);
        if (!root.isDirectory()) throw new IOException("No saves directory found");
        int[] count = new int[1];
        try (java.io.OutputStream os = ctx.getContentResolver().openOutputStream(destUri);
             ZipOutputStream zos = new ZipOutputStream(os)) {
            if (os == null) throw new IOException("Could not open backup destination");
            zipDirRecursive(root, root, zos, count);
        }
        return count[0];
    }

    private static void zipDirRecursive(File base, File cur, ZipOutputStream zos, int[] count) throws IOException {
        File[] list = cur.listFiles();
        if (list == null) return;
        byte[] buf = new byte[16384];
        String basePath = base.getCanonicalPath();
        for (File f : list) {
            if (f.isDirectory()) {
                zipDirRecursive(base, f, zos, count);
            } else if (f.isFile()) {
                String rel = f.getCanonicalPath().substring(basePath.length() + 1).replace('\\', '/');
                zos.putNextEntry(new ZipEntry(rel));
                try (FileInputStream fis = new FileInputStream(f)) {
                    int n;
                    while ((n = fis.read(buf)) > 0) zos.write(buf, 0, n);
                }
                zos.closeEntry();
                count[0]++;
            }
        }
    }

    public static int restoreSavesFromZip(Context ctx, Uri srcUri) throws IOException {
        File root = getSavesDir(ctx);
        if (!root.exists()) root.mkdirs();
        String rootCanon = root.getCanonicalPath() + File.separator;
        int restored = 0;
        byte[] buf = new byte[16384];
        try (InputStream is = ctx.getContentResolver().openInputStream(srcUri);
             ZipInputStream zis = new ZipInputStream(is)) {
            if (is == null) throw new IOException("Could not open backup zip");
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                if (e.isDirectory()) { zis.closeEntry(); continue; }
                String name = e.getName().replace('\\', '/');
                if (name.startsWith("/") || name.contains("..")) { zis.closeEntry(); continue; }
                File out = new File(root, name);
                if (!out.getCanonicalPath().startsWith(rootCanon)) { zis.closeEntry(); continue; }
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                }
                restored++;
                zis.closeEntry();
            }
        }
        return restored;
    }

    private static void sumFiles(File f, long[] stats) {
        if (f.isFile()) {
            stats[0] += f.length();
            stats[1]++;
        } else if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File c : ch) sumFiles(c, stats);
        }
    }

    private static void deleteRecursive(File f) {
        if (f.isDirectory()) {
            File[] ch = f.listFiles();
            if (ch != null) for (File c : ch) deleteRecursive(c);
        }
        f.delete();
    }

    // ---- Turnip / Custom Vulkan Driver Management -------------------------

    public static List<DriverInfo> listDrivers(Context ctx) {
        List<DriverInfo> list = new ArrayList<>();
        DeviceProfile prof = DeviceProfile.detect(ctx);
        list.add(new DriverInfo("system", "System GPU Driver (" + prof.family.displayName + ")", "", "Built-in", ""));
        File root = getDriversRoot(ctx);
        File[] dirs = root.listFiles();
        if (dirs == null) return list;
        for (File d : dirs) {
            if (!d.isDirectory()) continue;
            DriverInfo info = readDriverDir(d);
            if (info != null) list.add(info);
        }
        return list;
    }

    private static DriverInfo readDriverDir(File dir) {
        String name = dir.getName();
        String version = "";
        String author = "";
        String libName = "";

        File meta = new File(dir, "meta.json");
        if (meta.isFile()) {
            try {
                byte[] bytes = readAllBytes(meta);
                JSONObject j = new JSONObject(new String(bytes, StandardCharsets.UTF_8));
                name = j.optString("name", name);
                version = j.optString("driverVersion", "");
                author = j.optString("author", "");
                libName = j.optString("libraryName", "");
            } catch (Exception ignored) {
            }
        }

        File soFile = null;
        if (!libName.isEmpty()) {
            File cand = new File(dir, libName);
            if (cand.isFile()) soFile = cand;
        }
        if (soFile == null) {
            File[] files = dir.listFiles();
            if (files != null) {
                for (File f : files) {
                    if (f.isFile() && f.getName().endsWith(".so")) {
                        soFile = f;
                        break;
                    }
                }
            }
        }
        if (soFile == null) return null;
        return new DriverInfo(dir.getName(), name, version, author, soFile.getAbsolutePath());
    }

    public static DriverInfo importDriver(Context ctx, Uri uri) throws IOException {
        String origName = queryDisplayName(ctx, uri);
        if (origName == null || origName.isEmpty()) origName = "turnip_driver_" + System.currentTimeMillis();
        String baseSlug = origName.replaceAll("[^a-zA-Z0-9._-]", "_");
        if (baseSlug.endsWith(".zip") || baseSlug.endsWith(".so")) {
            baseSlug = baseSlug.substring(0, baseSlug.lastIndexOf('.'));
        }
        if (baseSlug.isEmpty()) baseSlug = "driver_" + System.currentTimeMillis();

        File destDir = new File(getDriversRoot(ctx), baseSlug);
        if (destDir.exists()) deleteRecursive(destDir);
        if (!destDir.mkdirs()) throw new IOException("Could not create driver directory");

        boolean isZip = origName.toLowerCase(Locale.US).endsWith(".zip");
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) throw new IOException("Cannot open selected driver file");
            if (isZip) {
                extractZipDriver(is, destDir);
            } else {
                String fileName = origName.endsWith(".so") ? origName : (baseSlug + ".so");
                File out = new File(destDir, fileName);
                copyStream(is, out);
                out.setReadable(true, false);
                out.setExecutable(true, false);
            }
        } catch (IOException e) {
            deleteRecursive(destDir);
            throw e;
        }

        DriverInfo info = readDriverDir(destDir);
        if (info == null) {
            deleteRecursive(destDir);
            throw new IOException("No Vulkan .so driver found inside " + origName);
        }
        return info;
    }

    private static void extractZipDriver(InputStream is, File destDir) throws IOException {
        byte[] buf = new byte[16384];
        try (ZipInputStream zis = new ZipInputStream(is)) {
            ZipEntry entry;
            while ((entry = zis.getNextEntry()) != null) {
                if (entry.isDirectory()) continue;
                String entryName = new File(entry.getName()).getName();
                if (entryName.isEmpty() || entryName.contains("..")) continue;
                if (!entryName.endsWith(".so") && !entryName.equals("meta.json")) continue;
                File out = new File(destDir, entryName);
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) > 0) fos.write(buf, 0, n);
                }
                if (entryName.endsWith(".so")) {
                    out.setReadable(true, false);
                    out.setExecutable(true, false);
                }
                zis.closeEntry();
            }
        }
    }

    public static void deleteDriver(Context ctx, DriverInfo info) {
        if (info == null || info.isSystem()) return;
        File dir = new File(getDriversRoot(ctx), info.id);
        deleteRecursive(dir);
        Map<String, String> s = loadSettings(ctx);
        if (info.soPath.equals(s.get(KEY_DRIVER_PATH))) {
            s.put(KEY_DRIVER_PATH, "");
            saveSettings(ctx, s);
        }
    }

    private static String queryDisplayName(Context ctx, Uri uri) {
        try (Cursor c = ctx.getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        }
        String last = uri.getLastPathSegment();
        return last != null ? new File(last).getName() : null;
    }

    private static void copyStream(InputStream is, File out) throws IOException {
        byte[] buf = new byte[16384];
        try (FileOutputStream fos = new FileOutputStream(out)) {
            int n;
            while ((n = is.read(buf)) > 0) fos.write(buf, 0, n);
        }
    }

    private static byte[] readAllBytes(File f) throws IOException {
        byte[] out = new byte[(int) f.length()];
        try (FileInputStream fis = new FileInputStream(f)) {
            int off = 0;
            while (off < out.length) {
                int r = fis.read(out, off, out.length - off);
                if (r < 0) break;
                off += r;
            }
        }
        return out;
    }

    // ---- Touch Controls Preferences ---------------------------------------

    public static SharedPreferences touchPrefs(Context ctx) {
        return ctx.getSharedPreferences(PREFS_TOUCH, Context.MODE_PRIVATE);
    }

    public static String getTouchMode(Context ctx) {
        return touchPrefs(ctx).getString("mode", "auto"); // auto | show | hide
    }

    public static void setTouchMode(Context ctx, String mode) {
        touchPrefs(ctx).edit().putString("mode", mode).apply();
    }

    public static int getTouchOpacity(Context ctx) {
        return touchPrefs(ctx).getInt("opacity", 75); // 20..100
    }

    public static void setTouchOpacity(Context ctx, int pct) {
        touchPrefs(ctx).edit().putInt("opacity", Math.max(20, Math.min(100, pct))).apply();
    }

    public static int getTouchScale(Context ctx) {
        return touchPrefs(ctx).getInt("scale", 100); // 70..140
    }

    public static void setTouchScale(Context ctx, int pct) {
        touchPrefs(ctx).edit().putInt("scale", Math.max(70, Math.min(140, pct))).apply();
    }

    /** Seconds before the top [MENU] and [PAD] pills fade out (0 = never fade). */
    public static int getPillFadeSeconds(Context ctx) {
        return touchPrefs(ctx).getInt("pill_fade_sec", 5);
    }

    public static void setPillFadeSeconds(Context ctx, int secs) {
        touchPrefs(ctx).edit().putInt("pill_fade_sec", Math.max(0, Math.min(60, secs))).apply();
    }

    public static boolean hasCustomControlPos(Context ctx, String key) {
        return touchPrefs(ctx).contains("pos_x_" + key) && touchPrefs(ctx).contains("pos_y_" + key);
    }

    public static float getControlPosX(Context ctx, String key, float def) {
        return touchPrefs(ctx).getFloat("pos_x_" + key, def);
    }

    public static float getControlPosY(Context ctx, String key, float def) {
        return touchPrefs(ctx).getFloat("pos_y_" + key, def);
    }

    public static void setControlPos(Context ctx, String key, float nx, float ny) {
        touchPrefs(ctx).edit()
                .putFloat("pos_x_" + key, Math.max(0.03f, Math.min(0.97f, nx)))
                .putFloat("pos_y_" + key, Math.max(0.05f, Math.min(0.95f, ny)))
                .apply();
    }

    public static boolean hasAcceptedDisclaimer(Context ctx) {
        return touchPrefs(ctx).getBoolean("accepted_legal_notice_v1", false);
    }

    public static void setAcceptedDisclaimer(Context ctx, boolean accepted) {
        touchPrefs(ctx).edit().putBoolean("accepted_legal_notice_v1", accepted).apply();
    }

    public static void resetTouchLayout(Context ctx) {
        SharedPreferences p = touchPrefs(ctx);
        SharedPreferences.Editor ed = p.edit();
        for (String k : p.getAll().keySet()) {
            if (k.startsWith("pos_x_") || k.startsWith("pos_y_")) ed.remove(k);
        }
        ed.putInt("opacity", 75).putInt("scale", 100).apply();
    }
}
