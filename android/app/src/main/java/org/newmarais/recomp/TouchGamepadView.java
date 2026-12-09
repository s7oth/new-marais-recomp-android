package org.newmarais.recomp;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

/**
 * Customizable multi-touch DualShock 3 overlay for inFAMOUS 2.
 * Features:
 *  - Compact top-center [MENU] and [PAD] floating pills
 *  - Configurable opacity, scale, and visibility mode (persisted in PortConfig)
 *  - Interactive drag-and-drop Layout Edit Mode mid-gameplay with Reset & Done bar
 *  - Passes unhandled touches through to SDL
 */
public class TouchGamepadView extends View {

    public interface Listener {
        void onStateChanged(int buttons, int lx, int ly, int rx, int ry, int l2, int r2);
    }

    public interface MenuCallback {
        void onOpenQuickMenu();
        void onEditModeChanged(boolean editing);
    }

    // Matches engine/libs/input/cellPad.h CELL_PAD_CTRL_*
    public static final int BTN_SELECT   = 1 << 0;
    public static final int BTN_L3       = 1 << 1;
    public static final int BTN_R3       = 1 << 2;
    public static final int BTN_START    = 1 << 3;
    public static final int BTN_UP       = 1 << 4;
    public static final int BTN_RIGHT    = 1 << 5;
    public static final int BTN_DOWN     = 1 << 6;
    public static final int BTN_LEFT     = 1 << 7;
    public static final int BTN_L2       = 1 << 8;
    public static final int BTN_R2       = 1 << 9;
    public static final int BTN_L1       = 1 << 10;
    public static final int BTN_R1       = 1 << 11;
    public static final int BTN_TRIANGLE = 1 << 12;
    public static final int BTN_CIRCLE   = 1 << 13;
    public static final int BTN_CROSS    = 1 << 14;
    public static final int BTN_SQUARE   = 1 << 15;

    private static class ButtonDef {
        final String label;
        final String groupKey;
        final int mask;
        final boolean isPill;
        final int accentColor;
        float cx, cy, r, w, h;
        final RectF rect = new RectF();
        boolean pressed;

        ButtonDef(String label, String groupKey, int mask, boolean isPill, int accentColor) {
            this.label = label;
            this.groupKey = groupKey;
            this.mask = mask;
            this.isPill = isPill;
            this.accentColor = accentColor;
        }

        boolean hit(float x, float y) {
            if (isPill) return rect.contains(x, y);
            float dx = x - cx, dy = y - cy;
            return dx * dx + dy * dy <= (r * 1.25f) * (r * 1.25f);
        }
    }

    private static class StickDef {
        final String groupKey;
        float baseCx, baseCy, radius;
        float knobX, knobY;
        int pointerId = -1;
        int axisX = 128, axisY = 128;

        StickDef(String groupKey) {
            this.groupKey = groupKey;
        }
    }

    private final Context appCtx;
    private final Listener listener;
    private MenuCallback menuCallback;
    private final ButtonDef[] buttons;
    private final StickDef leftStick = new StickDef("lstick");
    private final StickDef rightStick = new StickDef("rstick");
    private final RectF menuPillRect = new RectF();
    private final RectF padPillRect = new RectF();
    private final RectF topPillWakeRect = new RectF();
    private final RectF editResetRect = new RectF();
    private final RectF editDoneRect = new RectF();
    private final SparseArray<ButtonDef> pointerButtons = new SparseArray<>();

    private boolean overlayVisible = true;
    private boolean editMode = false;
    private int opacityPct = 75;
    private float controlScale = 1.0f;
    private int viewW = 0, viewH = 0;

    // Auto-fade state for top [MENU] and [PAD] pills
    private int pillFadeSeconds = 5;
    private float topPillAlpha = 1.0f;
    private final Handler fadeHandler = new Handler(Looper.getMainLooper());
    private ValueAnimator fadeAnimator = null;
    private final Runnable fadeOutRunnable = () -> animateTopPillsTo(0.0f, 450);

    // Drag state for Layout Edit Mode
    private String dragGroup = null;
    private int dragPointerId = -1;
    private float dragStartX, dragStartY;
    private float dragOrigNx, dragOrigNy;

    private int lastButtons = -1, lastLx = -1, lastLy = -1, lastRx = -1, lastRy = -1, lastL2 = -1, lastR2 = -1;

    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activeFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subtleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subtleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint subtleTextPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint editBannerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint editStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint editBtnFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private static boolean hasHardwareGamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice dev = InputDevice.getDevice(id);
            if (dev == null || dev.isVirtual()) continue;
            int src = dev.getSources();
            if ((src & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (src & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) {
                return true;
            }
        }
        return false;
    }

    public TouchGamepadView(Context context, Listener listener) {
        super(context);
        this.appCtx = context.getApplicationContext();
        this.listener = listener;
        setClickable(false);
        setFocusable(false);

        buttons = new ButtonDef[] {
            new ButtonDef("L2",    "l2",    BTN_L2, true,  0x33CCFF),
            new ButtonDef("L1",    "l1",    BTN_L1, true,  0x33CCFF),
            new ButtonDef("R2",    "r2",    BTN_R2, true,  0x33CCFF),
            new ButtonDef("R1",    "r1",    BTN_R1, true,  0x33CCFF),
            new ButtonDef("SEL",   "sel",   BTN_SELECT, true, 0xFFB833),
            new ButtonDef("START", "start", BTN_START, true,  0xFFB833),
            new ButtonDef("L3",    "l3",    BTN_L3, true,  0x88CCFF),
            new ButtonDef("R3",    "r3",    BTN_R3, true,  0x88CCFF),
            new ButtonDef("\u25B2", "dpad", BTN_UP, false,    0x88CCFF),
            new ButtonDef("\u25BC", "dpad", BTN_DOWN, false,  0x88CCFF),
            new ButtonDef("\u25C0", "dpad", BTN_LEFT, false,  0x88CCFF),
            new ButtonDef("\u25B6", "dpad", BTN_RIGHT, false, 0x88CCFF),
            new ButtonDef("\u25B3", "face", BTN_TRIANGLE, false, 0x3CE8A8),
            new ButtonDef("\u25CB", "face", BTN_CIRCLE, false,   0xFF5A52),
            new ButtonDef("\u2715", "face", BTN_CROSS, false,    0x33CCFF),
            new ButtonDef("\u25A1", "face", BTN_SQUARE, false,   0xD87AFF),
        };

        fillPaint.setStyle(Paint.Style.FILL);
        activeFillPaint.setStyle(Paint.Style.FILL);
        strokePaint.setStyle(Paint.Style.STROKE);
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setFakeBoldText(true);

        subtleFillPaint.setColor(0x550A1322);
        subtleFillPaint.setStyle(Paint.Style.FILL);
        subtleStrokePaint.setColor(0x7733CCFF);
        subtleStrokePaint.setStyle(Paint.Style.STROKE);
        subtleStrokePaint.setStrokeWidth(2f);
        subtleTextPaint.setColor(0xCCBDF2FF);
        subtleTextPaint.setTextAlign(Paint.Align.CENTER);
        subtleTextPaint.setFakeBoldText(true);

        editBannerPaint.setColor(0xE80A1322);
        editBannerPaint.setStyle(Paint.Style.FILL);
        editStrokePaint.setColor(0xFF33CCFF);
        editStrokePaint.setStyle(Paint.Style.STROKE);
        editStrokePaint.setStrokeWidth(4f);
        editBtnFillPaint.setColor(0xFF103554);
        editBtnFillPaint.setStyle(Paint.Style.FILL);

        reloadPreferences();
        wakeTopPills();
    }

    @Override
    protected void onDetachedFromWindow() {
        fadeHandler.removeCallbacks(fadeOutRunnable);
        if (fadeAnimator != null) {
            fadeAnimator.cancel();
            fadeAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    private void animateTopPillsTo(float target, long durationMs) {
        if (fadeAnimator != null) {
            fadeAnimator.cancel();
            fadeAnimator = null;
        }
        if (Math.abs(topPillAlpha - target) < 0.01f) {
            topPillAlpha = target;
            invalidate();
            return;
        }
        fadeAnimator = ValueAnimator.ofFloat(topPillAlpha, target);
        fadeAnimator.setDuration(durationMs);
        fadeAnimator.addUpdateListener(anim -> {
            topPillAlpha = (Float) anim.getAnimatedValue();
            invalidate();
        });
        fadeAnimator.start();
    }

    public void wakeTopPills() {
        fadeHandler.removeCallbacks(fadeOutRunnable);
        animateTopPillsTo(1.0f, 160);
        scheduleTopPillFade();
    }

    public void scheduleTopPillFade() {
        fadeHandler.removeCallbacks(fadeOutRunnable);
        if (pillFadeSeconds > 0 && !editMode) {
            fadeHandler.postDelayed(fadeOutRunnable, pillFadeSeconds * 1000L);
        }
    }

    public int getPillFadeSeconds() {
        return pillFadeSeconds;
    }

    public void setPillFadeSeconds(int secs) {
        pillFadeSeconds = Math.max(0, Math.min(60, secs));
        PortConfig.setPillFadeSeconds(appCtx, pillFadeSeconds);
        wakeTopPills();
    }

    public void setMenuCallback(MenuCallback cb) {
        this.menuCallback = cb;
    }

    public boolean isOverlayVisible() {
        return overlayVisible;
    }

    public void setOverlayVisible(boolean visible) {
        this.overlayVisible = visible;
        if (!visible) resetAll();
        invalidate();
    }

    public boolean isEditMode() {
        return editMode;
    }

    public void setEditMode(boolean enabled) {
        if (this.editMode == enabled) return;
        this.editMode = enabled;
        this.dragGroup = null;
        this.dragPointerId = -1;
        resetAll();
        if (enabled) this.overlayVisible = true;
        if (menuCallback != null) menuCallback.onEditModeChanged(enabled);
        wakeTopPills();
        invalidate();
    }

    public void reloadPreferences() {
        String mode = PortConfig.getTouchMode(appCtx);
        if ("show".equals(mode)) overlayVisible = true;
        else if ("hide".equals(mode)) overlayVisible = false;
        else overlayVisible = !hasHardwareGamepad();

        opacityPct = PortConfig.getTouchOpacity(appCtx);
        controlScale = PortConfig.getTouchScale(appCtx) / 100f;
        pillFadeSeconds = PortConfig.getPillFadeSeconds(appCtx);
        updatePaints();
        if (viewW > 0 && viewH > 0) layoutControls(viewW, viewH);
        scheduleTopPillFade();
        invalidate();
    }

    public void setOpacityPct(int pct) {
        opacityPct = Math.max(20, Math.min(100, pct));
        PortConfig.setTouchOpacity(appCtx, opacityPct);
        updatePaints();
        invalidate();
    }

    public void setScalePct(int pct) {
        int clamped = Math.max(70, Math.min(140, pct));
        controlScale = clamped / 100f;
        PortConfig.setTouchScale(appCtx, clamped);
        if (viewW > 0 && viewH > 0) layoutControls(viewW, viewH);
        invalidate();
    }

    public void resetLayout() {
        PortConfig.resetTouchLayout(appCtx);
        opacityPct = PortConfig.getTouchOpacity(appCtx);
        controlScale = PortConfig.getTouchScale(appCtx) / 100f;
        updatePaints();
        if (viewW > 0 && viewH > 0) layoutControls(viewW, viewH);
        invalidate();
    }

    private void updatePaints() {
        float f = opacityPct / 100f;
        int fillA   = Math.round(0x60 * f);
        int activeA = Math.round(0xB8 * f);
        int strokeA = Math.round(0xCC * f);
        int textA   = Math.round(0xF5 * f);
        fillPaint.setColor((fillA << 24) | 0x101A28);
        activeFillPaint.setColor((activeA << 24) | 0x3898FF);
        strokePaint.setColor((strokeA << 24) | 0x88CCFF);
        textPaint.setColor((textA << 24) | 0xFFFFFF);
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        viewW = w;
        viewH = h;
        layoutControls(w, h);
    }

    private float groupCx(String key, float defX, int w) {
        return PortConfig.getControlPosX(appCtx, key, defX / (float) w) * w;
    }

    private float groupCy(String key, float defY, int h) {
        return PortConfig.getControlPosY(appCtx, key, defY / (float) h) * h;
    }

    private void layoutControls(int w, int h) {
        float u = Math.min(w, h);
        float s = controlScale;
        float btnR = u * 0.068f * s;
        float pillW = u * 0.145f * s;
        float pillH = u * 0.072f * s;
        float pad = u * 0.035f;

        strokePaint.setStrokeWidth(Math.max(2f, u * 0.004f));
        subtleStrokePaint.setStrokeWidth(Math.max(1.5f, u * 0.003f));
        textPaint.setTextSize(u * 0.040f * s);
        subtleTextPaint.setTextSize(u * 0.026f);

        // Top-center floating quick bar: [MENU] [PAD]
        float tw = u * 0.115f, th = u * 0.046f, gap = u * 0.014f;
        float topY = pad * 0.35f;
        menuPillRect.set(w * 0.5f - tw - gap * 0.5f, topY, w * 0.5f - gap * 0.5f, topY + th);
        padPillRect.set(w * 0.5f + gap * 0.5f, topY, w * 0.5f + tw + gap * 0.5f, topY + th);
        float wakeMargin = u * 0.03f;
        topPillWakeRect.set(menuPillRect.left - wakeMargin, 0f, padPillRect.right + wakeMargin, padPillRect.bottom + wakeMargin);

        // Edit-mode action buttons (Reset & Done)
        float ew = u * 0.15f, eh = u * 0.056f;
        editResetRect.set(w * 0.5f - ew - gap, topY + th + pad * 0.3f, w * 0.5f - gap, topY + th + pad * 0.3f + eh);
        editDoneRect.set(w * 0.5f + gap, topY + th + pad * 0.3f, w * 0.5f + ew + gap, topY + th + pad * 0.3f + eh);

        // Shoulders & triggers (center-based for easy dragging)
        setPillCenter(buttons[0], groupCx("l2", pad + pillW * 0.5f, w), groupCy("l2", pad + pillH * 0.5f, h), pillW, pillH);
        setPillCenter(buttons[1], groupCx("l1", pad + pillW * 0.5f, w), groupCy("l1", pad + pillH * 1.5f + pad * 0.45f, h), pillW, pillH);
        setPillCenter(buttons[2], groupCx("r2", w - pad - pillW * 0.5f, w), groupCy("r2", pad + pillH * 0.5f, h), pillW, pillH);
        setPillCenter(buttons[3], groupCx("r1", w - pad - pillW * 0.5f, w), groupCy("r1", pad + pillH * 1.5f + pad * 0.45f, h), pillW, pillH);

        // Select / Start
        float midY = h - pad - pillH * 0.45f;
        setPillCenter(buttons[4], groupCx("sel", w * 0.5f - pillW * 0.5f - pad * 0.6f, w), groupCy("sel", midY, h), pillW, pillH * 0.85f);
        setPillCenter(buttons[5], groupCx("start", w * 0.5f + pillW * 0.5f + pad * 0.6f, w), groupCy("start", midY, h), pillW, pillH * 0.85f);

        // L3 / R3
        setPillCenter(buttons[6], groupCx("l3", w * 0.28f, w), groupCy("l3", h - pad - pillH * 0.4f, h), pillW * 0.72f, pillH * 0.75f);
        setPillCenter(buttons[7], groupCx("r3", w * 0.72f, w), groupCy("r3", h - pad - pillH * 0.4f, h), pillW * 0.72f, pillH * 0.75f);

        // D-pad cluster
        float dCx = groupCx("dpad", pad + btnR * 2.15f, w);
        float dCy = groupCy("dpad", h * 0.46f, h);
        float dOff = btnR * 1.35f;
        setCircle(buttons[8],  dCx, dCy - dOff, btnR * 0.85f);
        setCircle(buttons[9],  dCx, dCy + dOff, btnR * 0.85f);
        setCircle(buttons[10], dCx - dOff, dCy, btnR * 0.85f);
        setCircle(buttons[11], dCx + dOff, dCy, btnR * 0.85f);

        // Face buttons cluster
        float fCx = groupCx("face", w - pad - btnR * 2.15f, w);
        float fCy = groupCy("face", h * 0.48f, h);
        float fOff = btnR * 1.48f;
        setCircle(buttons[12], fCx, fCy - fOff, btnR);
        setCircle(buttons[13], fCx + fOff, fCy, btnR);
        setCircle(buttons[14], fCx, fCy + fOff, btnR);
        setCircle(buttons[15], fCx - fOff, fCy, btnR);

        // Analog sticks
        float sR = u * 0.145f * s;
        leftStick.baseCx = groupCx("lstick", pad + sR * 1.15f, w);
        leftStick.baseCy = groupCy("lstick", h - pad - sR * 1.05f, h);
        leftStick.radius = sR;
        if (leftStick.pointerId < 0) { leftStick.knobX = leftStick.baseCx; leftStick.knobY = leftStick.baseCy; }

        rightStick.baseCx = groupCx("rstick", w - pad - sR * 1.15f, w);
        rightStick.baseCy = groupCy("rstick", h - pad - sR * 1.05f, h);
        rightStick.radius = sR;
        if (rightStick.pointerId < 0) { rightStick.knobX = rightStick.baseCx; rightStick.knobY = rightStick.baseCy; }
    }

    private void setPillCenter(ButtonDef b, float cx, float cy, float w, float h) {
        b.cx = cx;
        b.cy = cy;
        b.w = w;
        b.h = h;
        b.rect.set(cx - w * 0.5f, cy - h * 0.5f, cx + w * 0.5f, cy + h * 0.5f);
    }

    private void setCircle(ButtonDef b, float cx, float cy, float r) {
        b.cx = cx;
        b.cy = cy;
        b.r = r;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        // Draw auto-fading top-center [⚡ MENU] and [PAD] Conduit pills
        float pa = editMode ? 1.0f : topPillAlpha;
        if (pa > 0.01f) {
            int sfA = Math.round(0x55 * pa);
            int ssA = Math.round(0x77 * pa);
            int stA = Math.round(0xCC * pa);
            subtleFillPaint.setColor((sfA << 24) | 0x0A1322);
            subtleStrokePaint.setColor((ssA << 24) | 0x33CCFF);
            subtleTextPaint.setColor((stA << 24) | 0xBDF2FF);

            canvas.drawRoundRect(menuPillRect, 8f, 8f, subtleFillPaint);
            canvas.drawRoundRect(menuPillRect, 8f, 8f, subtleStrokePaint);
            drawCenteredText(canvas, "\u26A1 MENU", menuPillRect.centerX(), menuPillRect.centerY(), subtleTextPaint);

            if (overlayVisible) {
                int afA = Math.round(0x78 * pa);
                int asA = Math.round(0xCC * pa);
                subtleFillPaint.setColor((afA << 24) | 0x102840);
                subtleStrokePaint.setColor((asA << 24) | 0x33CCFF);
            }
            canvas.drawRoundRect(padPillRect, 8f, 8f, subtleFillPaint);
            canvas.drawRoundRect(padPillRect, 8f, 8f, subtleStrokePaint);
            drawCenteredText(canvas, "PAD", padPillRect.centerX(), padPillRect.centerY(), subtleTextPaint);

            // Restore edit-mode text alpha
            subtleTextPaint.setColor(0xCCBDF2FF);
        }

        if (!overlayVisible && !editMode) return;

        // Draw sticks
        drawStick(canvas, leftStick);
        drawStick(canvas, rightStick);

        // Draw buttons with subtle DualShock / Conduit accent rims
        float f = opacityPct / 100f;
        int strokeA = Math.round(0xD8 * f);
        int textA = Math.round(0xF5 * f);
        for (ButtonDef b : buttons) {
            boolean draggingThis = editMode && b.groupKey.equals(dragGroup);
            Paint fp = (b.pressed || draggingThis) ? activeFillPaint : fillPaint;
            Paint sp = editMode ? editStrokePaint : strokePaint;
            if (!editMode) sp.setColor((strokeA << 24) | b.accentColor);
            textPaint.setColor((textA << 24) | (b.isPill ? 0xF4F8FF : b.accentColor));
            if (b.isPill) {
                canvas.drawRoundRect(b.rect, 10f, 10f, fp);
                canvas.drawRoundRect(b.rect, 10f, 10f, sp);
            } else {
                canvas.drawCircle(b.cx, b.cy, b.r, fp);
                canvas.drawCircle(b.cx, b.cy, b.r, sp);
            }
            drawCenteredText(canvas, b.label, b.cx, b.cy);
        }
        updatePaints();

        if (editMode) {
            // Draw floating Reset / Done bar
            canvas.drawRoundRect(editResetRect, 12f, 12f, editBannerPaint);
            canvas.drawRoundRect(editResetRect, 12f, 12f, editStrokePaint);
            drawCenteredText(canvas, "RESET", editResetRect.centerX(), editResetRect.centerY(), subtleTextPaint);

            canvas.drawRoundRect(editDoneRect, 12f, 12f, editBtnFillPaint);
            canvas.drawRoundRect(editDoneRect, 12f, 12f, editStrokePaint);
            drawCenteredText(canvas, "DONE", editDoneRect.centerX(), editDoneRect.centerY(), subtleTextPaint);
        }
    }

    private void drawStick(Canvas canvas, StickDef s) {
        boolean draggingThis = editMode && s.groupKey.equals(dragGroup);
        Paint sp = editMode ? editStrokePaint : strokePaint;
        canvas.drawCircle(s.baseCx, s.baseCy, s.radius, draggingThis ? activeFillPaint : fillPaint);
        canvas.drawCircle(s.baseCx, s.baseCy, s.radius, sp);
        float kr = s.radius * 0.42f;
        canvas.drawCircle(s.knobX, s.knobY, kr, s.pointerId >= 0 ? activeFillPaint : fillPaint);
        canvas.drawCircle(s.knobX, s.knobY, kr, sp);
    }

    private void drawCenteredText(Canvas canvas, String text, float cx, float cy) {
        drawCenteredText(canvas, text, cx, cy, textPaint);
    }

    private void drawCenteredText(Canvas canvas, String text, float cx, float cy, Paint paint) {
        Paint.FontMetrics fm = paint.getFontMetrics();
        float y = cy - (fm.ascent + fm.descent) * 0.5f;
        canvas.drawText(text, cx, y, paint);
    }

    private String findGroupAt(float x, float y) {
        for (ButtonDef b : buttons) {
            if (b.hit(x, y)) return b.groupKey;
        }
        float ldx = x - leftStick.baseCx, ldy = y - leftStick.baseCy;
        if (ldx * ldx + ldy * ldy <= leftStick.radius * leftStick.radius * 1.4f) return leftStick.groupKey;
        float rdx = x - rightStick.baseCx, rdy = y - rightStick.baseCy;
        if (rdx * rdx + rdy * rdy <= rightStick.radius * rightStick.radius * 1.4f) return rightStick.groupKey;
        return null;
    }

    private float[] currentGroupCenter(String key) {
        if ("lstick".equals(key)) return new float[]{leftStick.baseCx, leftStick.baseCy};
        if ("rstick".equals(key)) return new float[]{rightStick.baseCx, rightStick.baseCy};
        if ("dpad".equals(key)) return new float[]{buttons[8].cx, (buttons[8].cy + buttons[9].cy) * 0.5f};
        if ("face".equals(key)) return new float[]{buttons[12].cx, (buttons[12].cy + buttons[14].cy) * 0.5f};
        for (ButtonDef b : buttons) {
            if (b.groupKey.equals(key)) return new float[]{b.cx, b.cy};
        }
        return new float[]{viewW * 0.5f, viewH * 0.5f};
    }

    private boolean handleEditTouch(MotionEvent event) {
        int action = event.getActionMasked();
        int idx = event.getActionIndex();
        int pid = event.getPointerId(idx);
        float x = event.getX(idx);
        float y = event.getY(idx);

        if (action == MotionEvent.ACTION_DOWN) {
            if (editResetRect.contains(x, y)) {
                resetLayout();
                return true;
            }
            if (editDoneRect.contains(x, y) || menuPillRect.contains(x, y)) {
                setEditMode(false);
                return true;
            }
            String grp = findGroupAt(x, y);
            if (grp != null && viewW > 0 && viewH > 0) {
                dragGroup = grp;
                dragPointerId = pid;
                dragStartX = x;
                dragStartY = y;
                float[] c = currentGroupCenter(grp);
                dragOrigNx = c[0] / viewW;
                dragOrigNy = c[1] / viewH;
                invalidate();
                return true;
            }
            return true; // consume all touches while editing layout
        }

        if (action == MotionEvent.ACTION_MOVE && dragGroup != null && viewW > 0 && viewH > 0) {
            int pIdx = event.findPointerIndex(dragPointerId);
            if (pIdx >= 0) {
                float dx = (event.getX(pIdx) - dragStartX) / viewW;
                float dy = (event.getY(pIdx) - dragStartY) / viewH;
                PortConfig.setControlPos(appCtx, dragGroup, dragOrigNx + dx, dragOrigNy + dy);
                layoutControls(viewW, viewH);
                invalidate();
            }
            return true;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            dragGroup = null;
            dragPointerId = -1;
            invalidate();
            return true;
        }
        return true;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (editMode) return handleEditTouch(event);

        int action = event.getActionMasked();
        int idx = event.getActionIndex();
        int pid = event.getPointerId(idx);
        float x = event.getX(idx);
        float y = event.getY(idx);

        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            if (topPillAlpha < 0.25f && topPillWakeRect.contains(x, y)) {
                // First tap on the top-center zone while faded wakes the pills without blind clicks
                wakeTopPills();
                return true;
            }
            if (menuPillRect.contains(x, y)) {
                wakeTopPills();
                resetAll();
                if (menuCallback != null) menuCallback.onOpenQuickMenu();
                return true;
            }
            if (padPillRect.contains(x, y)) {
                wakeTopPills();
                overlayVisible = !overlayVisible;
                if (!overlayVisible) resetAll();
                invalidate();
                return true;
            }
            if (!overlayVisible) return false;

            for (ButtonDef b : buttons) {
                if (b.hit(x, y)) {
                    pointerButtons.put(pid, b);
                    recomputeAndEmit();
                    invalidate();
                    return true;
                }
            }
            if (tryGrabStick(leftStick, pid, x, y) || tryGrabStick(rightStick, pid, x, y)) {
                recomputeAndEmit();
                invalidate();
                return true;
            }
            return false;
        }

        if (!overlayVisible) return false;

        if (action == MotionEvent.ACTION_MOVE) {
            boolean handled = false;
            for (int i = 0; i < event.getPointerCount(); i++) {
                int p = event.getPointerId(i);
                float px = event.getX(i), py = event.getY(i);
                if (p == leftStick.pointerId) {
                    updateStick(leftStick, px, py);
                    handled = true;
                } else if (p == rightStick.pointerId) {
                    updateStick(rightStick, px, py);
                    handled = true;
                } else if (pointerButtons.get(p) != null) {
                    ButtonDef hit = null;
                    for (ButtonDef b : buttons) {
                        if (b.hit(px, py)) { hit = b; break; }
                    }
                    if (hit != null) pointerButtons.put(p, hit);
                    handled = true;
                }
            }
            if (handled) {
                recomputeAndEmit();
                invalidate();
            }
            return handled;
        }

        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_POINTER_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean handled = false;
            if (action == MotionEvent.ACTION_CANCEL) {
                resetAll();
                invalidate();
                return true;
            }
            if (pid == leftStick.pointerId) {
                releaseStick(leftStick);
                handled = true;
            }
            if (pid == rightStick.pointerId) {
                releaseStick(rightStick);
                handled = true;
            }
            if (pointerButtons.get(pid) != null) {
                pointerButtons.remove(pid);
                handled = true;
            }
            if (handled) {
                recomputeAndEmit();
                invalidate();
            }
            return handled;
        }
        return false;
    }

    private boolean tryGrabStick(StickDef s, int pid, float x, float y) {
        if (s.pointerId >= 0) return false;
        float dx = x - s.baseCx, dy = y - s.baseCy;
        if (dx * dx + dy * dy <= (s.radius * 1.35f) * (s.radius * 1.35f)) {
            s.pointerId = pid;
            updateStick(s, x, y);
            return true;
        }
        return false;
    }

    private void updateStick(StickDef s, float x, float y) {
        float dx = x - s.baseCx;
        float dy = y - s.baseCy;
        float dist = (float) Math.hypot(dx, dy);
        if (dist > s.radius && dist > 0.001f) {
            dx = dx * s.radius / dist;
            dy = dy * s.radius / dist;
        }
        s.knobX = s.baseCx + dx;
        s.knobY = s.baseCy + dy;
        s.axisX = clampAxis(128 + Math.round((dx / s.radius) * 127f));
        s.axisY = clampAxis(128 + Math.round((dy / s.radius) * 127f));
    }

    private void releaseStick(StickDef s) {
        s.pointerId = -1;
        s.knobX = s.baseCx;
        s.knobY = s.baseCy;
        s.axisX = 128;
        s.axisY = 128;
    }

    private void resetAll() {
        pointerButtons.clear();
        releaseStick(leftStick);
        releaseStick(rightStick);
        recomputeAndEmit();
    }

    private static int clampAxis(int v) {
        return Math.max(0, Math.min(255, v));
    }

    private void recomputeAndEmit() {
        for (ButtonDef b : buttons) b.pressed = false;
        int mask = 0;
        for (int i = 0; i < pointerButtons.size(); i++) {
            ButtonDef b = pointerButtons.valueAt(i);
            if (b != null) {
                b.pressed = true;
                mask |= b.mask;
            }
        }
        int l2 = (mask & BTN_L2) != 0 ? 255 : 0;
        int r2 = (mask & BTN_R2) != 0 ? 255 : 0;
        if (mask != lastButtons || leftStick.axisX != lastLx || leftStick.axisY != lastLy ||
            rightStick.axisX != lastRx || rightStick.axisY != lastRy || l2 != lastL2 || r2 != lastR2) {
            lastButtons = mask;
            lastLx = leftStick.axisX;
            lastLy = leftStick.axisY;
            lastRx = rightStick.axisX;
            lastRy = rightStick.axisY;
            lastL2 = l2;
            lastR2 = r2;
            if (listener != null) {
                listener.onStateChanged(mask, lastLx, lastLy, lastRx, lastRy, l2, r2);
            }
        }
    }
}
