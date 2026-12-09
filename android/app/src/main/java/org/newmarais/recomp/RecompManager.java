package org.newmarais.recomp;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Environment;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * Manages the copyright-compliant on-device recompilation workflow (recomp_sdk.zip extraction,
 * resumable low-RAM ARM64 build script generation, Termux RUN_COMMAND launching, live progress
 * polling, and automatic import of the built libInfamous2Game.so).
 */
public final class RecompManager {

    public static final class BuildProgress {
        public final String stage;
        public final int percent;
        public final String detail;
        public final boolean active;

        public BuildProgress(String stage, int percent, String detail, boolean active) {
            this.stage = stage;
            this.percent = percent;
            this.detail = detail;
            this.active = active;
        }
    }

    private RecompManager() {}

    public static File getSdkDir(Context ctx) {
        return new File(PortConfig.getDataDir(ctx), "recomp_sdk");
    }

    public static File getWorkDir(Context ctx) {
        return new File(PortConfig.getDataDir(ctx), "recomp_work");
    }

    public static File getBuiltModuleOutput(Context ctx) {
        return new File(getWorkDir(ctx), "libInfamous2Game.so");
    }

    public static File getProgressJsonFile(Context ctx) {
        return new File(getWorkDir(ctx), "progress.json");
    }

    public static File getBuildScriptFile(Context ctx) {
        File sd = Environment.getExternalStorageDirectory();
        if (sd != null && sd.canWrite()) {
            File dir = new File(sd, "NewMarais_Build");
            if (!dir.exists()) dir.mkdirs();
            if (dir.isDirectory() && dir.canWrite()) {
                return new File(dir, "build_newmarais.sh");
            }
        }
        return new File(getWorkDir(ctx), "build_newmarais.sh");
    }

    public static File getPublicBuildDir(Context ctx) {
        File sd = Environment.getExternalStorageDirectory();
        if (sd != null && sd.canWrite()) {
            File dir = new File(sd, "NewMarais_Build");
            if (!dir.exists()) dir.mkdirs();
            if (dir.isDirectory() && dir.canWrite()) return dir;
        }
        return getWorkDir(ctx);
    }

    public static boolean isTermuxInstalled(Context ctx) {
        try {
            ctx.getPackageManager().getPackageInfo("com.termux", 0);
            return true;
        } catch (PackageManager.NameNotFoundException e) {
            return false;
        }
    }

    /** Extract assets/recomp_sdk.zip into the shared build folder so Termux or native clang can use it. */
    public static File extractRecompSdk(Context ctx) throws IOException {
        File sdkDir = new File(getPublicBuildDir(ctx), "recomp_sdk");
        File marker = new File(sdkDir, ".sdk_v3_clean_ready");
        if (marker.isFile() && new File(sdkDir, "android/tools/ondevice_recomp.py").isFile()) {
            return sdkDir;
        }
        if (!sdkDir.exists() && !sdkDir.mkdirs()) {
            throw new IOException("Cannot create SDK directory: " + sdkDir.getAbsolutePath());
        }
        byte[] buf = new byte[65536];
        try (InputStream is = ctx.getAssets().open("recomp_sdk.zip");
             ZipInputStream zis = new ZipInputStream(is)) {
            ZipEntry ze;
            while ((ze = zis.getNextEntry()) != null) {
                if (ze.isDirectory()) continue;
                String name = ze.getName().replace('\\', '/');
                if (name.contains("..")) continue;
                File out = new File(sdkDir, name);
                File parent = out.getParentFile();
                if (parent != null && !parent.exists()) parent.mkdirs();
                try (FileOutputStream fos = new FileOutputStream(out)) {
                    int n;
                    while ((n = zis.read(buf)) != -1) fos.write(buf, 0, n);
                }
            }
        }
        try (FileOutputStream fos = new FileOutputStream(marker)) {
            fos.write("ready\n".getBytes(StandardCharsets.UTF_8));
        }
        return sdkDir;
    }

    /** Copy EBOOT.elf, 3 firmware .sprx, and libmain.so into the shared build workspace and write build_infamous2.sh. */
    public static File prepareOnDeviceBuildScript(Context ctx, Map<String, String> settings) throws IOException {
        File eboot = PortConfig.findEbootElf(ctx, settings);
        if (eboot == null || !eboot.isFile()) {
            throw new IOException("Decrypted v1.04 EBOOT.elf not found yet (complete Step 2 first).");
        }
        File flash = new File(PortConfig.getDataDir(ctx), "game/dev_flash");
        if (!PortConfig.hasFirmwareSprx(ctx)) {
            throw new IOException("PS3 firmware modules (liblv2/libsre/libsysmodule.sprx) missing (complete Step 2 first).");
        }

        File pubDir = getPublicBuildDir(ctx);
        File sdkDir = extractRecompSdk(ctx);
        File inputsDir = new File(pubDir, "inputs");
        File inFlash = new File(inputsDir, "dev_flash/sys/external");
        if (!inFlash.exists()) inFlash.mkdirs();

        // Mirror inputs to /sdcard/NewMarais_Build/inputs so Termux can read them even on Android 13-15
        File inEboot = new File(inputsDir, "EBOOT.elf");
        copyFileIfChanged(eboot, inEboot);
        Ps3RomTools.ExternalKeyStore userKeys = Ps3RomTools.loadUserKeys(PortConfig.getDataDir(ctx));
        for (String base : new String[]{"liblv2", "libsre", "libsysmodule"}) {
            File prxSrc = new File(flash, "sys/external/" + base + ".prx");
            File sprxSrc = new File(flash, "sys/external/" + base + ".sprx");
            File prxDst = new File(inFlash, base + ".prx");
            if (prxSrc.isFile()) {
                copyFileIfChanged(prxSrc, prxDst);
            } else if (sprxSrc.isFile()) {
                if (Ps3RomTools.isDecryptedElf(sprxSrc)) {
                    copyFileIfChanged(sprxSrc, prxDst);
                } else {
                    Ps3RomTools.decryptSelf(sprxSrc, prxDst, userKeys);
                }
            }
        }
        String natDir = ctx.getApplicationInfo().nativeLibraryDir;
        File inLibMain = new File(inputsDir, "libmain.so");
        if (natDir != null) {
            File libMainSrc = new File(natDir, "libmain.so");
            if (libMainSrc.isFile()) copyFileIfChanged(libMainSrc, inLibMain);
        }

        File outSo = new File(pubDir, "libInfamous2Game.so");
        File progJson = new File(pubDir, "progress.json");
        File scriptFile = new File(pubDir, "build_newmarais.sh");

        StringBuilder sh = new StringBuilder();
        sh.append("#!/data/data/com.termux/files/usr/bin/bash\n");
        sh.append("set -e\n");
        sh.append("echo '=== New Marais Recomp On-Device ARM64 Builder ==='\n");
        sh.append("echo 'Installing clang, lld, and python if needed...'\n");
        sh.append("if ! command -v clang >/dev/null 2>&1 || ! command -v python3 >/dev/null 2>&1; then\n");
        sh.append("  pkg update -y && pkg install -y clang lld python\n");
        sh.append("fi\n");
        sh.append("WORK_HOME=\"$HOME/newmarais_work\"\n");
        sh.append("mkdir -p \"$WORK_HOME\"\n");
        sh.append("python3 \"").append(sdkDir.getAbsolutePath()).append("/android/tools/ondevice_recomp.py\" \\\n");
        sh.append("  --sdk \"").append(sdkDir.getAbsolutePath()).append("\" \\\n");
        sh.append("  --eboot \"").append(inEboot.getAbsolutePath()).append("\" \\\n");
        sh.append("  --dev-flash \"").append(new File(inputsDir, "dev_flash").getAbsolutePath()).append("\" \\\n");
        sh.append("  --work \"$WORK_HOME\" \\\n");
        sh.append("  --out \"").append(outSo.getAbsolutePath()).append("\" \\\n");
        if (inLibMain.isFile()) {
            sh.append("  --libmain \"").append(inLibMain.getAbsolutePath()).append("\" \\\n");
        }
        sh.append("  --march armv8-a \\\n");
        sh.append("  --max-chunk-lines 50000 \\\n");
        sh.append("  --progress-json \"").append(progJson.getAbsolutePath()).append("\"\n");
        sh.append("echo ''\n");
        sh.append("echo '=== DONE! Return to New Marais Recomp Launch Deck to auto-import and play! ==='\n");

        try (FileOutputStream fos = new FileOutputStream(scriptFile)) {
            fos.write(sh.toString().getBytes(StandardCharsets.UTF_8));
        }
        scriptFile.setReadable(true, false);
        scriptFile.setExecutable(true, false);
        return scriptFile;
    }

    /** Copy the 1-line Termux build command to clipboard and attempt Termux RUN_COMMAND launch. */
    public static boolean launchInTermuxOrCopy(Context ctx, File scriptFile) {
        String cmd = "bash \"" + scriptFile.getAbsolutePath() + "\"";
        ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("New Marais Recomp Build Command", cmd));
        }
        if (!isTermuxInstalled(ctx)) return false;
        try {
            Intent intent = new Intent("com.termux.RUN_COMMAND");
            intent.setClassName("com.termux", "com.termux.app.RunCommandService");
            intent.putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash");
            intent.putExtra("com.termux.RUN_COMMAND_ARGUMENTS", new String[]{scriptFile.getAbsolutePath()});
            intent.putExtra("com.termux.RUN_COMMAND_BACKGROUND", false);
            ctx.startService(intent);
            return true;
        } catch (Exception e) {
            // Fallback: open Termux app so the user can just paste the copied 1-line command
            try {
                Intent launch = ctx.getPackageManager().getLaunchIntentForPackage("com.termux");
                if (launch != null) {
                    launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    ctx.startActivity(launch);
                }
            } catch (Exception ignored) {}
            return false;
        }
    }

    /** Auto-detect and import libInfamous2Game.so if on-device build or PC push completed. */
    public static boolean tryAutoImportBuiltModule(Context ctx, Map<String, String> settings) {
        File[] candidates = {
            new File(getPublicBuildDir(ctx), "libInfamous2Game.so"),
            new File(Environment.getExternalStorageDirectory(), "inFAMOUS2_Build/libInfamous2Game.so"),
            new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "libInfamous2Game.so"),
            getBuiltModuleOutput(ctx)
        };
        for (File c : candidates) {
            if (c != null && c.isFile() && c.length() > 10 * 1024 * 1024) {
                try {
                    File dst = PortConfig.importGameModuleFromFile(ctx, c);
                    settings.put(PortConfig.KEY_GAME_MODULE, dst.getAbsolutePath());
                    PortConfig.saveSettings(ctx, settings);
                    return true;
                } catch (IOException ignored) {
                }
            }
        }
        return false;
    }

    public static BuildProgress readBuildProgress(Context ctx) {
        File f = new File(getPublicBuildDir(ctx), "progress.json");
        if (!f.isFile()) return null;
        try (FileInputStream fis = new FileInputStream(f)) {
            byte[] buf = new byte[(int) Math.min(f.length(), 16384)];
            int n = fis.read(buf);
            if (n <= 0) return null;
            JSONObject j = new JSONObject(new String(buf, 0, n, StandardCharsets.UTF_8));
            String stage = j.optString("stage", "");
            int pct = j.optInt("percent", 0);
            String detail = j.optString("detail", j.optString("current", ""));
            boolean active = !"done".equals(stage) && (System.currentTimeMillis() / 1000L - j.optLong("ts", 0)) < 600;
            return new BuildProgress(stage, pct, detail, active);
        } catch (Exception e) {
            return null;
        }
    }

    private static void copyFileIfChanged(File src, File dst) throws IOException {
        if (dst.isFile() && dst.length() == src.length() && dst.lastModified() >= src.lastModified()) {
            return;
        }
        File parent = dst.getParentFile();
        if (parent != null && !parent.exists()) parent.mkdirs();
        byte[] buf = new byte[65536];
        try (FileInputStream fis = new FileInputStream(src);
             FileOutputStream fos = new FileOutputStream(dst)) {
            int n;
            while ((n = fis.read(buf)) != -1) fos.write(buf, 0, n);
        }
    }
}
