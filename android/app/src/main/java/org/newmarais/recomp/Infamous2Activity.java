package org.newmarais.recomp;

import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Choreographer;
import android.view.Display;
import android.view.KeyEvent;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;

import org.libsdl.app.SDLActivity;

import java.util.Map;

public class Infamous2Activity extends SDLActivity implements QuickMenuOverlay.Host {

    public static native void nativeSetTouchPadState(
            int buttons, int lx, int ly, int rx, int ry, int l2, int r2);

    public static native int nativeApplySetting(String key, String value);

    public static native void nativeSetThermalProfile(String mode);

    public static native void nativeSetOverlayInputBlocked(boolean blocked);

    public static native String nativeGetGpuInfo();

    public static native void nativeSetAppPaused(boolean paused);

    public static native String nativeGetCheatsJson();

    public static native int nativeSetCheat(String id, double value);

    public static native String nativeGetTrophiesJson();

    public static native void nativeSetVsyncTimeNs(long vsyncNs, long refreshNs);

    private TouchGamepadView touchOverlay;
    private QuickMenuOverlay quickMenu;

    // Hardware VSync phase-lock reporter (posts every ~15 refreshes = ~8 Hz, near-zero overhead)
    private boolean vsyncRunning = false;
    private int vsyncTickCount = 0;
    private long cachedRefreshNs = 8333333L;
    private String currentFpsCap = "60";
    private final Choreographer.FrameCallback vsyncCallback = new Choreographer.FrameCallback() {
        @Override
        public void doFrame(long frameTimeNanos) {
            if (!vsyncRunning) return;
            if ((vsyncTickCount++ % 15) == 0) {
                try {
                    nativeSetVsyncTimeNs(frameTimeNanos, cachedRefreshNs);
                } catch (UnsatisfiedLinkError ignored) {
                }
            }
            Choreographer.getInstance().postFrameCallback(this);
        }
    };

    // Hold L3 + R3 (hardware gamepad or touch overlay) for 0.6s to toggle Conduit Quick Menu
    private final Handler chordHandler = new Handler(Looper.getMainLooper());
    private boolean hwL3Held = false, hwR3Held = false;
    private boolean touchL3R3Held = false;
    private boolean chordPending = false;
    private boolean chordFired = false;
    private final Runnable chordTriggerRunnable = () -> {
        chordPending = false;
        chordFired = true;
        toggleQuickMenu();
    };

    @Override
    protected String[] getLibraries() {
        return new String[] {
            "SDL3",
            "main"
        };
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enterImmersiveMode();

        Map<String, String> cfg = PortConfig.loadSettings(this);
        applyPreferredRefreshRate(cfg.get(PortConfig.KEY_FPS_CAP));

        touchOverlay = new TouchGamepadView(this, (buttons, lx, ly, rx, ry, l2, r2) -> {
            boolean bothTouch = (buttons & (TouchGamepadView.BTN_L3 | TouchGamepadView.BTN_R3))
                    == (TouchGamepadView.BTN_L3 | TouchGamepadView.BTN_R3);
            if (bothTouch != touchL3R3Held) {
                touchL3R3Held = bothTouch;
                updateL3R3Chord();
            }
            try {
                nativeSetTouchPadState(buttons, lx, ly, rx, ry, l2, r2);
            } catch (UnsatisfiedLinkError ignored) {
            }
        });

        quickMenu = new QuickMenuOverlay(this, this, touchOverlay);

        touchOverlay.setMenuCallback(new TouchGamepadView.MenuCallback() {
            @Override
            public void onOpenQuickMenu() {
                toggleQuickMenu();
            }

            @Override
            public void onEditModeChanged(boolean editing) {
                try {
                    nativeSetOverlayInputBlocked(editing);
                } catch (UnsatisfiedLinkError ignored) {
                }
            }
        });

        ViewGroup.LayoutParams lp = new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT);
        if (mLayout != null) {
            mLayout.addView(touchOverlay, lp);
            mLayout.addView(quickMenu, lp);
        } else {
            addContentView(touchOverlay, lp);
            addContentView(quickMenu, lp);
        }
    }

    private void toggleQuickMenu() {
        if (quickMenu == null) return;
        if (touchOverlay != null && touchOverlay.isEditMode()) {
            touchOverlay.setEditMode(false);
        }
        if (quickMenu.isShowing()) quickMenu.hideMenu();
        else quickMenu.showMenu();
    }

    private void updateL3R3Chord() {
        boolean both = (hwL3Held && hwR3Held) || touchL3R3Held;
        if (!both) {
            chordHandler.removeCallbacks(chordTriggerRunnable);
            chordPending = false;
            chordFired = false;
        } else if (!chordPending && !chordFired) {
            chordPending = true;
            chordHandler.postDelayed(chordTriggerRunnable, 600);
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        int action = event.getAction();
        int kc = event.getKeyCode();

        // Track hardware L3 + R3 hold chord (rolls over the original port's L3+R3 menu shortcut)
        if (kc == KeyEvent.KEYCODE_BUTTON_THUMBL) {
            if (action == KeyEvent.ACTION_DOWN) { hwL3Held = true; updateL3R3Chord(); }
            else if (action == KeyEvent.ACTION_UP) { hwL3Held = false; updateL3R3Chord(); }
        } else if (kc == KeyEvent.KEYCODE_BUTTON_THUMBR) {
            if (action == KeyEvent.ACTION_DOWN) { hwR3Held = true; updateL3R3Chord(); }
            else if (action == KeyEvent.ACTION_UP) { hwR3Held = false; updateL3R3Chord(); }
        }

        if (action == KeyEvent.ACTION_DOWN) {
            if (kc == KeyEvent.KEYCODE_BACK) {
                if (touchOverlay != null && touchOverlay.isEditMode()) {
                    touchOverlay.setEditMode(false);
                    return true;
                }
                if (quickMenu != null) {
                    toggleQuickMenu();
                    return true;
                }
            }
            if (quickMenu != null && quickMenu.isShowing()) {
                if (kc == KeyEvent.KEYCODE_BUTTON_L1) {
                    quickMenu.cycleTab(-1);
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_BUTTON_R1) {
                    quickMenu.cycleTab(1);
                    return true;
                }
                if (kc == KeyEvent.KEYCODE_BUTTON_B) {
                    quickMenu.hideMenu();
                    return true;
                }
            }
        }
        return super.dispatchKeyEvent(event);
    }

    @Override
    protected void onPause() {
        vsyncRunning = false;
        Choreographer.getInstance().removeFrameCallback(vsyncCallback);
        chordHandler.removeCallbacks(chordTriggerRunnable);
        hwL3Held = hwR3Held = touchL3R3Held = chordPending = chordFired = false;
        try {
            nativeSetAppPaused(true);
        } catch (UnsatisfiedLinkError ignored) {
        }
        super.onPause();
    }

    @Override
    protected void onResume() {
        super.onResume();
        enterImmersiveMode();
        Map<String, String> cfg = PortConfig.loadSettings(this);
        applyPreferredRefreshRate(cfg.get(PortConfig.KEY_FPS_CAP));
        if (!vsyncRunning) {
            vsyncRunning = true;
            vsyncTickCount = 0;
            Choreographer.getInstance().postFrameCallback(vsyncCallback);
        }
        if (touchOverlay != null) touchOverlay.wakeTopPills();
        try {
            nativeSetAppPaused(false);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) {
            enterImmersiveMode();
        }
    }

    @SuppressWarnings("deprecation")
    private void enterImmersiveMode() {
        View decor = getWindow().getDecorView();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            WindowInsetsController controller = decor.getWindowInsetsController();
            if (controller != null) {
                controller.hide(WindowInsets.Type.statusBars() | WindowInsets.Type.navigationBars());
                controller.setSystemBarsBehavior(
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            decor.setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                    | View.SYSTEM_UI_FLAG_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                    | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                    | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
        }
    }

    /**
     * Match Android's display refresh rate to the target FPS cap when a 120 Hz panel is available:
     * 120 Hz divides 40 FPS (3x) and 60 FPS (2x) evenly and halves missed-frame stalls vs 60 Hz;
     * 30 FPS drops to 60 Hz to save display power.
     */
    @SuppressWarnings("deprecation")
    private void applyPreferredRefreshRate(String fpsCap) {
        currentFpsCap = (fpsCap != null && !fpsCap.isEmpty()) ? fpsCap : "0";
        try {
            Display d = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (d == null) return;
            float wantHz = "30".equals(currentFpsCap) ? 60f : 120f;
            Display.Mode best = null;
            float bestDiff = Float.MAX_VALUE;
            for (Display.Mode m : d.getSupportedModes()) {
                float diff = Math.abs(m.getRefreshRate() - wantHz);
                if (diff < bestDiff) {
                    bestDiff = diff;
                    best = m;
                }
            }
            if (best != null) {
                WindowManager.LayoutParams lp = getWindow().getAttributes();
                lp.preferredDisplayModeId = best.getModeId();
                lp.preferredRefreshRate = best.getRefreshRate();
                getWindow().setAttributes(lp);
                if (best.getRefreshRate() > 1f) {
                    cachedRefreshNs = (long) (1_000_000_000.0 / best.getRefreshRate());
                }
            }
            applySurfaceFrameRateHint(currentFpsCap);
            // Re-apply once the SDL SurfaceView finishes creating its native Surface
            chordHandler.postDelayed(() -> applySurfaceFrameRateHint(currentFpsCap), 400);
        } catch (Exception ignored) {
        }
    }

    private void applySurfaceFrameRateHint(String fpsCap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return;
        try {
            Surface surf = SDLActivity.getNativeSurface();
            if (surf == null || !surf.isValid()) return;
            float targetFps = 0f;
            try {
                targetFps = Float.parseFloat(fpsCap);
            } catch (Exception ignored) {
            }
            if (targetFps < 24f) targetFps = 0f;
            int compat = targetFps > 0f
                    ? Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE
                    : Surface.FRAME_RATE_COMPATIBILITY_DEFAULT;
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                surf.setFrameRate(targetFps, compat, Surface.CHANGE_FRAME_RATE_ONLY_IF_SEAMLESS);
            } else {
                surf.setFrameRate(targetFps, compat);
            }
        } catch (Throwable ignored) {
        }
    }

    // ---- QuickMenuOverlay.Host --------------------------------------------

    @Override
    public void onLiveSettingChanged(String key, String value) {
        if (PortConfig.KEY_FPS_CAP.equals(key)) {
            applyPreferredRefreshRate(value);
        }
        try {
            nativeApplySetting(key, value);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    @Override
    public void onThermalProfileChanged(String mode) {
        try {
            nativeSetThermalProfile(mode);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }

    @Override
    public String getLiveGpuInfo() {
        try {
            String info = nativeGetGpuInfo();
            if (info != null && !info.isEmpty()) return info;
        } catch (UnsatisfiedLinkError ignored) {
        }
        return "Adreno Vulkan";
    }

    @Override
    public String getCheatsJson() {
        try {
            String j = nativeGetCheatsJson();
            if (j != null) return j;
        } catch (UnsatisfiedLinkError ignored) {
        }
        return "{\"remember\":true,\"note\":\"\",\"cheats\":[]}";
    }

    @Override
    public int setCheatValue(String id, double value) {
        try {
            return nativeSetCheat(id, value);
        } catch (UnsatisfiedLinkError ignored) {
            return 0;
        }
    }

    @Override
    public String getTrophiesJson() {
        try {
            String j = nativeGetTrophiesJson();
            if (j != null) return j;
        } catch (UnsatisfiedLinkError ignored) {
        }
        return "{\"title\":\"\",\"trophies\":[]}";
    }

    @Override
    public void onRequestEditTouchLayout() {
        if (touchOverlay != null) {
            touchOverlay.setEditMode(true);
        }
    }

    @Override
    public void onReturnToLauncher() {
        Intent i = new Intent(this, LauncherActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(i);
        finish();
        System.exit(0);
    }

    @Override
    public void onMenuVisibilityChanged(boolean visible) {
        if (!visible && touchOverlay != null) {
            touchOverlay.wakeTopPills();
        }
        try {
            nativeSetOverlayInputBlocked(visible);
        } catch (UnsatisfiedLinkError ignored) {
        }
    }
}
