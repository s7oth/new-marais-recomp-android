package org.newmarais.recomp;

import android.app.ActivityManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.opengl.EGL14;
import android.opengl.EGLConfig;
import android.opengl.EGLContext;
import android.opengl.EGLDisplay;
import android.opengl.EGLSurface;
import android.opengl.GLES20;
import android.os.Build;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Automatic GPU & SoC hardware detector for Android devices.
 *
 * Probes the GPU renderer/vendor once (cached per OS build fingerprint), classifies
 * Adreno, ARM Mali/Immortalis, Samsung Xclipse (AMD RDNA), and PowerVR/other GPUs
 * into performance tiers, and selects optimal graphics/thermal/Vulkan settings.
 */
public final class DeviceProfile {

    private static final String PREFS_NAME = "infamous2_device_profile";
    private static final String KEY_CACHE_FP = "build_fp";
    private static final String KEY_CACHE_RENDERER = "gpu_renderer";
    private static final String KEY_CACHE_VENDOR = "gpu_vendor";
    private static final String KEY_CACHE_BC_EXT = "gpu_bc_ext";

    public enum GpuFamily {
        ADRENO("Adreno"),
        MALI("ARM Mali / Immortalis"),
        XCLIPSE("Samsung Xclipse"),
        POWERVR("PowerVR"),
        OTHER("Mobile GPU");

        public final String displayName;
        GpuFamily(String displayName) { this.displayName = displayName; }
    }

    public enum PerfTier {
        FLAGSHIP("Flagship"),
        HIGH("High-End"),
        MID("Mid-Range"),
        ENTRY("Entry");

        public final String displayName;
        PerfTier(String displayName) { this.displayName = displayName; }
    }

    public final String gpuRenderer;
    public final String gpuVendor;
    public final String socName;
    public final GpuFamily family;
    public final PerfTier tier;
    public final int gpuModelNumber;
    public final int cpuCores;
    public final int maxCpuMhz;
    public final int ramGb;
    public final boolean supportsHardwareBc;
    public final boolean supportsTurnip;
    public final String recommendedFbf;
    public final String recommendedTexCacheMb; // empty = engine default

    private static volatile DeviceProfile sCached;

    private DeviceProfile(String gpuRenderer, String gpuVendor, String socName,
                          GpuFamily family, PerfTier tier, int gpuModelNumber,
                          int cpuCores, int maxCpuMhz, int ramGb,
                          boolean supportsHardwareBc, boolean supportsTurnip,
                          String recommendedFbf, String recommendedTexCacheMb) {
        this.gpuRenderer = gpuRenderer;
        this.gpuVendor = gpuVendor;
        this.socName = socName;
        this.family = family;
        this.tier = tier;
        this.gpuModelNumber = gpuModelNumber;
        this.cpuCores = cpuCores;
        this.maxCpuMhz = maxCpuMhz;
        this.ramGb = ramGb;
        this.supportsHardwareBc = supportsHardwareBc;
        this.supportsTurnip = supportsTurnip;
        this.recommendedFbf = recommendedFbf;
        this.recommendedTexCacheMb = recommendedTexCacheMb;
    }

    public static DeviceProfile detect(Context ctx) {
        if (sCached != null) return sCached;
        synchronized (DeviceProfile.class) {
            if (sCached != null) return sCached;
            sCached = detectInternal(ctx.getApplicationContext());
            return sCached;
        }
    }

    private static DeviceProfile detectInternal(Context ctx) {
        SharedPreferences prefs = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        String fp = Build.FINGERPRINT != null ? Build.FINGERPRINT : "";
        String renderer = "";
        String vendor = "";
        boolean hasGlBcExt = false;

        if (fp.equals(prefs.getString(KEY_CACHE_FP, ""))
                && !prefs.getString(KEY_CACHE_RENDERER, "").isEmpty()) {
            renderer = prefs.getString(KEY_CACHE_RENDERER, "");
            vendor = prefs.getString(KEY_CACHE_VENDOR, "");
            hasGlBcExt = prefs.getBoolean(KEY_CACHE_BC_EXT, false);
        } else {
            String[] probed = probeGlStrings();
            renderer = probed[0];
            vendor = probed[1];
            hasGlBcExt = "1".equals(probed[2]);
            if (!renderer.isEmpty()) {
                prefs.edit()
                        .putString(KEY_CACHE_FP, fp)
                        .putString(KEY_CACHE_RENDERER, renderer)
                        .putString(KEY_CACHE_VENDOR, vendor)
                        .putBoolean(KEY_CACHE_BC_EXT, hasGlBcExt)
                        .apply();
            }
        }

        if (renderer.isEmpty()) renderer = "Unknown GPU";
        if (vendor.isEmpty()) vendor = "Unknown";

        String soc = detectSocName();
        int cores = Math.max(1, Runtime.getRuntime().availableProcessors());
        int maxMhz = detectMaxCpuMhz(cores);
        int ramGb = detectRamGb(ctx);

        String rl = renderer.toLowerCase(Locale.US);
        String vl = vendor.toLowerCase(Locale.US);

        GpuFamily family = GpuFamily.OTHER;
        if (rl.contains("adreno") || vl.contains("qualcomm")) {
            family = GpuFamily.ADRENO;
        } else if (rl.contains("mali") || rl.contains("immortalis") || vl.contains("arm")) {
            family = GpuFamily.MALI;
        } else if (rl.contains("xclipse") || rl.contains("radeon") || vl.contains("amd") || vl.contains("samsung")) {
            family = GpuFamily.XCLIPSE;
        } else if (rl.contains("powervr") || vl.contains("imagination")) {
            family = GpuFamily.POWERVR;
        }

        int modelNum = parseGpuModelNumber(renderer);
        PerfTier tier = classifyTier(family, rl, modelNum, maxMhz, ramGb);

        boolean hwBc;
        boolean turnip;
        String fbf;
        String texCacheMb = "";

        switch (family) {
            case ADRENO:
                hwBc = true;
                turnip = true;
                fbf = "input";
                break;
            case MALI:
                // ARM Mali / Immortalis lacks Vulkan textureCompressionBC in hardware;
                // rsx_vulkan_backend.c automatically decodes BC1/BC2/BC3 -> RGBA8.
                // Cap texture cache to avoid RAM pressure from 2-4x larger RGBA8 textures.
                hwBc = hasGlBcExt;
                turnip = false;
                fbf = "input";
                if (!hwBc) {
                    texCacheMb = (ramGb >= 10) ? "384" : "256";
                }
                break;
            case XCLIPSE:
                hwBc = true;
                turnip = false;
                fbf = "copy";
                break;
            case POWERVR:
            case OTHER:
            default:
                hwBc = hasGlBcExt;
                turnip = false;
                fbf = "copy";
                if (!hwBc) {
                    texCacheMb = "256";
                }
                break;
        }

        return new DeviceProfile(renderer, vendor, soc, family, tier, modelNum,
                cores, maxMhz, ramGb, hwBc, turnip, fbf, texCacheMb);
    }

    private static PerfTier classifyTier(GpuFamily family, String rl, int modelNum,
                                         int maxMhz, int ramGb) {
        switch (family) {
            case ADRENO:
                if (modelNum >= 820) return PerfTier.FLAGSHIP;   // Adreno 830 / 825 / future 8xx+
                if (modelNum >= 740) return PerfTier.HIGH;       // Adreno 750 / 740 (SD 8 Gen 3 / 2)
                if (modelNum >= 650) return PerfTier.MID;        // Adreno 735 / 730 / 660 / 650
                if (modelNum > 0)    return PerfTier.ENTRY;      // Adreno 640 / 630 / 619 / older
                return maxMhz >= 3200 ? PerfTier.FLAGSHIP : PerfTier.MID;

            case MALI:
                if (modelNum >= 920 || (rl.contains("immortalis") && modelNum >= 720)) {
                    return PerfTier.FLAGSHIP;                    // Immortalis-G925 / G720 (Dimensity 9400/9300)
                }
                if (rl.contains("immortalis") || modelNum >= 715) {
                    return PerfTier.HIGH;                        // Immortalis-G715 / Mali-G715 (Dimensity 9200 / Tensor G3-G4)
                }
                if (modelNum >= 77 || modelNum == 610 || modelNum == 615) {
                    return PerfTier.MID;                         // Mali-G710 / G615 / G610 / G78 / G77
                }
                return PerfTier.ENTRY;                           // Mali-G68 / G57 / G52 / older

            case XCLIPSE:
                if (modelNum >= 940) return PerfTier.HIGH;       // Exynos 2400 / 2500
                return PerfTier.MID;                             // Exynos 2200 / 1480

            case POWERVR:
            case OTHER:
            default:
                return (maxMhz >= 2900 && ramGb >= 8) ? PerfTier.MID : PerfTier.ENTRY;
        }
    }

    private static int parseGpuModelNumber(String renderer) {
        if (renderer == null) return 0;
        // Match numbers like "Adreno (TM) 830", "Immortalis-G925 MC12", "Mali-G715-Immortalis", "Xclipse 940"
        Matcher m = Pattern.compile("(?:adreno\\s*(?:\\(tm\\))?\\s*|g|xclipse\\s*)(\\d{2,4})", Pattern.CASE_INSENSITIVE)
                .matcher(renderer);
        if (m.find()) {
            try { return Integer.parseInt(m.group(1)); } catch (Exception ignored) {}
        }
        Matcher fallback = Pattern.compile("(\\d{3,4})").matcher(renderer);
        if (fallback.find()) {
            try { return Integer.parseInt(fallback.group(1)); } catch (Exception ignored) {}
        }
        return 0;
    }

    private static String detectSocName() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            String sm = Build.SOC_MODEL;
            if (sm != null && !sm.isEmpty() && !"unknown".equalsIgnoreCase(sm)) {
                return sm;
            }
        }
        return Build.HARDWARE != null ? Build.HARDWARE : "unknown";
    }

    private static int detectMaxCpuMhz(int cores) {
        int maxKhz = 0;
        for (int i = 0; i < Math.min(cores, 16); i++) {
            File f = new File("/sys/devices/system/cpu/cpu" + i + "/cpufreq/cpuinfo_max_freq");
            if (!f.isFile()) continue;
            try (BufferedReader br = new BufferedReader(new FileReader(f))) {
                String line = br.readLine();
                if (line != null) {
                    int khz = Integer.parseInt(line.trim());
                    if (khz > maxKhz) maxKhz = khz;
                }
            } catch (Exception ignored) {
            }
        }
        return maxKhz / 1000;
    }

    private static int detectRamGb(Context ctx) {
        try {
            ActivityManager am = (ActivityManager) ctx.getSystemService(Context.ACTIVITY_SERVICE);
            if (am != null) {
                ActivityManager.MemoryInfo mi = new ActivityManager.MemoryInfo();
                am.getMemoryInfo(mi);
                return (int) Math.max(1, Math.round(mi.totalMem / (1024.0 * 1024.0 * 1024.0)));
            }
        } catch (Exception ignored) {
        }
        return 8;
    }

    private static String[] probeGlStrings() {
        String[] res = new String[]{"", "", "0"};
        EGLDisplay dpy = EGL14.EGL_NO_DISPLAY;
        EGLSurface surf = EGL14.EGL_NO_SURFACE;
        EGLContext ctx = EGL14.EGL_NO_CONTEXT;
        try {
            dpy = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            if (dpy == EGL14.EGL_NO_DISPLAY) return res;
            int[] ver = new int[2];
            if (!EGL14.eglInitialize(dpy, ver, 0, ver, 1)) return res;

            int[] cfgAttrs = {
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_PBUFFER_BIT,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_NONE
            };
            EGLConfig[] cfgs = new EGLConfig[1];
            int[] numCfg = new int[1];
            if (!EGL14.eglChooseConfig(dpy, cfgAttrs, 0, cfgs, 0, 1, numCfg, 0) || numCfg[0] <= 0) {
                return res;
            }

            int[] pbufAttrs = { EGL14.EGL_WIDTH, 1, EGL14.EGL_HEIGHT, 1, EGL14.EGL_NONE };
            surf = EGL14.eglCreatePbufferSurface(dpy, cfgs[0], pbufAttrs, 0);
            if (surf == EGL14.EGL_NO_SURFACE) return res;

            int[] ctxAttrs = { EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE };
            ctx = EGL14.eglCreateContext(dpy, cfgs[0], EGL14.EGL_NO_CONTEXT, ctxAttrs, 0);
            if (ctx == EGL14.EGL_NO_CONTEXT) return res;

            if (!EGL14.eglMakeCurrent(dpy, surf, surf, ctx)) return res;

            String r = GLES20.glGetString(GLES20.GL_RENDERER);
            String v = GLES20.glGetString(GLES20.GL_VENDOR);
            String ext = GLES20.glGetString(GLES20.GL_EXTENSIONS);
            if (r != null) res[0] = r.trim();
            if (v != null) res[1] = v.trim();
            if (ext != null && (ext.contains("texture_compression_s3tc")
                    || ext.contains("texture_compression_dxt1"))) {
                res[2] = "1";
            }
        } catch (Throwable ignored) {
        } finally {
            try {
                if (dpy != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(dpy, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT);
                    if (surf != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(dpy, surf);
                    if (ctx != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(dpy, ctx);
                    EGL14.eglTerminate(dpy);
                }
            } catch (Throwable ignored) {
            }
        }
        return res;
    }

    /** Short human-readable badge line for the Launch Deck. */
    public String summaryBadge() {
        String bc = supportsHardwareBc ? "Hardware BCn" : "Software BC\u2192RGBA8";
        return String.format(Locale.US, "%s \u00B7 %s \u00B7 %s",
                gpuRenderer, tier.displayName, bc);
    }

    /** Applies non-negotiable GPU hardware safeguards (FBF, ZDirect, Mali texcache, Turnip guard). */
    public void applyHardwareSafeguards(Map<String, String> s) {
        s.put(PortConfig.KEY_VK_FBF, recommendedFbf);
        s.put(PortConfig.KEY_VK_ZDIRECT, "0");
        s.put(PortConfig.KEY_GCM_SPIN, "20");
        if (recommendedTexCacheMb != null && !recommendedTexCacheMb.isEmpty()) {
            s.put(PortConfig.KEY_TEXCACHE_MB, recommendedTexCacheMb);
        } else {
            s.put(PortConfig.KEY_TEXCACHE_MB, "");
        }
        if (!supportsTurnip) {
            s.put(PortConfig.KEY_DRIVER_PATH, "");
        }
    }

    /**
     * Auto-tunes all graphics, frame pacing, Vulkan, and thermal settings for this GPU & display.
     * Returns a short description of the chosen profile for toast/UI feedback.
     */
    public String applyAutoTune(Map<String, String> s, float maxRefreshHz) {
        boolean has120Hz = maxRefreshHz >= 110f;
        String desc;

        switch (family) {
            case ADRENO:
                if (tier == PerfTier.FLAGSHIP) {
                    PortConfig.applyPreset(s, "perf60");
                    desc = "Adreno Flagship \u2192 Locked 60 FPS (540p \u00B7 ADPF)";
                } else if (tier == PerfTier.HIGH) {
                    if (has120Hz) {
                        PortConfig.applyPreset(s, "smooth40");
                        desc = "Adreno High-End \u2192 Hero 40 FPS (720p \u00B7 120Hz)";
                    } else {
                        PortConfig.applyPreset(s, "cool30");
                        desc = "Adreno High-End \u2192 Guardian 30 FPS (720p)";
                    }
                } else if (tier == PerfTier.MID) {
                    PortConfig.applyPreset(s, "cool30");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "fxaa");
                    s.put(PortConfig.KEY_DOF, "0");
                    s.put(PortConfig.KEY_DETAIL_DIST, "low");
                    s.put(PortConfig.KEY_FAR_WORK, "1");
                    desc = "Adreno Mid-Range \u2192 Smooth 30 FPS (540p)";
                } else {
                    PortConfig.applyPreset(s, "cool30");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "off");
                    s.put(PortConfig.KEY_DOF, "0");
                    s.put(PortConfig.KEY_DETAIL_DIST, "low");
                    s.put(PortConfig.KEY_CROWD_DENSITY, "50");
                    s.put(PortConfig.KEY_FAR_WORK, "1");
                    s.put(PortConfig.KEY_FAR_WORK_M, "25,50");
                    desc = "Adreno Entry \u2192 Light 30 FPS (540p)";
                }
                break;

            case MALI:
                if (tier == PerfTier.FLAGSHIP && has120Hz) {
                    PortConfig.applyPreset(s, "smooth40");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "fxaa");
                    s.put(PortConfig.KEY_DOF, "0");
                    s.put(PortConfig.KEY_DETAIL_DIST, "low");
                    s.put(PortConfig.KEY_FAR_WORK, "1");
                    desc = "Immortalis Flagship \u2192 40 FPS (540p \u00B7 SW BCn)";
                } else if (tier == PerfTier.FLAGSHIP || tier == PerfTier.HIGH) {
                    PortConfig.applyPreset(s, "cool30");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "fxaa");
                    s.put(PortConfig.KEY_DOF, "0");
                    s.put(PortConfig.KEY_DETAIL_DIST, "low");
                    s.put(PortConfig.KEY_FAR_WORK, "1");
                    desc = "Mali High-End \u2192 30 FPS (540p \u00B7 SW BCn)";
                } else {
                    PortConfig.applyPreset(s, "cool30");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "off");
                    s.put(PortConfig.KEY_DOF, "0");
                    s.put(PortConfig.KEY_ANISO, "2");
                    s.put(PortConfig.KEY_DETAIL_DIST, "low");
                    s.put(PortConfig.KEY_CROWD_DENSITY, "50");
                    s.put(PortConfig.KEY_FAR_WORK, "1");
                    s.put(PortConfig.KEY_FAR_WORK_M, "25,50");
                    desc = "Mali Compat \u2192 30 FPS (540p \u00B7 SW BCn)";
                }
                break;

            case XCLIPSE:
                if (tier == PerfTier.HIGH && has120Hz) {
                    PortConfig.applyPreset(s, "smooth40");
                    desc = "Samsung Xclipse \u2192 40 FPS (720p \u00B7 FBF Copy)";
                } else {
                    PortConfig.applyPreset(s, "cool30");
                    s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                    s.put(PortConfig.KEY_AA, "fxaa");
                    s.put(PortConfig.KEY_DOF, "0");
                    desc = "Samsung Xclipse \u2192 30 FPS (540p \u00B7 FBF Copy)";
                }
                break;

            case POWERVR:
            case OTHER:
            default:
                PortConfig.applyPreset(s, "cool30");
                s.put(PortConfig.KEY_RENDER_SCALE, "0.75");
                s.put(PortConfig.KEY_AA, "off");
                s.put(PortConfig.KEY_DOF, "0");
                s.put(PortConfig.KEY_ANISO, "2");
                s.put(PortConfig.KEY_DETAIL_DIST, "low");
                s.put(PortConfig.KEY_CROWD_DENSITY, "50");
                s.put(PortConfig.KEY_FAR_WORK, "1");
                s.put(PortConfig.KEY_FAR_WORK_M, "25,50");
                desc = "Safe Mobile Profile \u2192 30 FPS (540p)";
                break;
        }

        applyHardwareSafeguards(s);
        return desc;
    }
}
