package org.newmarais.recomp;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.StateListDrawable;

/**
 * Shared inFAMOUS 2 visual theme:
 *  - New Marais storm-night slate & weathered steel surfaces
 *  - Graphic-novel halftone dot shading + subtle electric Conduit arc accents
 *  - Hero Electric Cyan (#33CCFF), Amp Gold (#FFB833), and Infamous Crimson (#FF4D36)
 *  - Crisp chamfered panel geometry designed for high readability on handheld screens
 */
public final class InfamousTheme {

    // Core palette
    public static final int BG_TOP          = 0xFF070C14;
    public static final int BG_BOTTOM       = 0xFF0E1828;
    public static final int SIDEBAR_BG      = 0xF50A111D;
    public static final int DRAWER_BG       = 0xF209111E;
    public static final int CARD_BG         = 0xE6101B2D;
    public static final int CARD_BORDER     = 0xFF23395A;
    public static final int CHIP_OFF        = 0xFF152338;
    public static final int CHIP_FOCUS      = 0xFF1C3A5C;

    // Signature inFAMOUS 2 Conduit / Karma accents
    public static final int HERO_CYAN       = 0xFF33CCFF;
    public static final int HERO_PLASMA     = 0xFFBDF2FF;
    public static final int HERO_BG         = 0xFF0F3554;
    public static final int HERO_GLOW       = 0x4433CCFF;

    public static final int AMP_GOLD        = 0xFFFFB833;
    public static final int AMP_BG          = 0xFF2B2010;

    public static final int INFAMOUS_RED    = 0xFFFF4D36;
    public static final int INFAMOUS_BG     = 0xFF2E1318;

    public static final int STATUS_OK       = 0xFF34E8A5;

    public static final int TEXT_PRIMARY    = 0xFFF4F8FF;
    public static final int TEXT_SECONDARY  = 0xFF93ADC9;
    public static final int TEXT_DARK       = 0xFF04101C;

    private InfamousTheme() {}

    public static int dp(Context ctx, int v) {
        return Math.round(v * ctx.getResources().getDisplayMetrics().density);
    }

    /**
     * Storm-night gradient backdrop with subtle comic-book halftone dots
     * and faint branching electric arcs (kept low-alpha so foreground text stays crisp).
     */
    public static Drawable createConduitBackdrop(Context ctx, boolean includeArcs) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        return new Drawable() {
            private final Paint bgPaint = new Paint();
            private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint arcGlowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint arcCorePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
            private int lastW = -1, lastH = -1;

            {
                dotPaint.setColor(0x1633CCFF);
                dotPaint.setStyle(Paint.Style.FILL);

                arcGlowPaint.setColor(0x1E33CCFF);
                arcGlowPaint.setStyle(Paint.Style.STROKE);
                arcGlowPaint.setStrokeCap(Paint.Cap.ROUND);
                arcGlowPaint.setStrokeJoin(Paint.Join.MITER);
                arcGlowPaint.setStrokeWidth(5f * d);

                arcCorePaint.setColor(0x30BDF2FF);
                arcCorePaint.setStyle(Paint.Style.STROKE);
                arcCorePaint.setStrokeCap(Paint.Cap.ROUND);
                arcCorePaint.setStrokeJoin(Paint.Join.MITER);
                arcCorePaint.setStrokeWidth(1.4f * d);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                int w = b.width(), h = b.height();
                if (w <= 0 || h <= 0) return;
                if (w != lastW || h != lastH) {
                    lastW = w; lastH = h;
                    bgPaint.setShader(new LinearGradient(
                            0, 0, w * 0.85f, h,
                            new int[]{BG_TOP, 0xFF0B1424, BG_BOTTOM},
                            new float[]{0f, 0.55f, 1f},
                            Shader.TileMode.CLAMP));
                }
                canvas.drawRect(b, bgPaint);

                // Comic-book halftone gradient in top-right & bottom-left corners
                float step = 14f * d;
                for (float x = w * 0.55f; x < w; x += step) {
                    float fx = (x - w * 0.55f) / (w * 0.45f);
                    for (float y = 0; y < h * 0.55f; y += step) {
                        float fy = 1f - (y / (h * 0.55f));
                        float strength = fx * fy;
                        if (strength > 0.14f) {
                            canvas.drawCircle(x, y, Math.min(2.6f * d, strength * 3.1f * d), dotPaint);
                        }
                    }
                }
                for (float x = 0; x < w * 0.35f; x += step) {
                    float fx = 1f - (x / (w * 0.35f));
                    for (float y = h * 0.60f; y < h; y += step) {
                        float fy = (y - h * 0.60f) / (h * 0.40f);
                        float strength = fx * fy;
                        if (strength > 0.18f) {
                            canvas.drawCircle(x, y, Math.min(2.3f * d, strength * 2.8f * d), dotPaint);
                        }
                    }
                }

                if (includeArcs) {
                    // Subtle jagged Conduit lightning arcs along upper-right edge
                    Path arc = new Path();
                    arc.moveTo(w * 0.72f, 0);
                    arc.lineTo(w * 0.76f, h * 0.08f);
                    arc.lineTo(w * 0.74f, h * 0.13f);
                    arc.lineTo(w * 0.83f, h * 0.24f);
                    arc.lineTo(w * 0.81f, h * 0.29f);
                    arc.lineTo(w * 0.92f, h * 0.42f);
                    arc.lineTo(w, h * 0.47f);
                    canvas.drawPath(arc, arcGlowPaint);
                    canvas.drawPath(arc, arcCorePaint);

                    Path branch = new Path();
                    branch.moveTo(w * 0.83f, h * 0.24f);
                    branch.lineTo(w * 0.90f, h * 0.20f);
                    branch.lineTo(w * 0.96f, h * 0.23f);
                    branch.lineTo(w, h * 0.19f);
                    canvas.drawPath(branch, arcGlowPaint);
                    canvas.drawPath(branch, arcCorePaint);
                }
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.OPAQUE; }
        };
    }

    /**
     * Angled/chamfered inFAMOUS 2 HUD panel drawable with optional bright left Conduit stripe.
     */
    public static Drawable chamferBox(Context ctx, int fill, int stroke, int leftStripeColor, int cutDp) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        final float cut = cutDp * d;
        return new Drawable() {
            private final Paint fillP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint strokeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint stripeP = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path path = new Path();

            {
                fillP.setColor(fill);
                fillP.setStyle(Paint.Style.FILL);
                strokeP.setColor(stroke);
                strokeP.setStyle(Paint.Style.STROKE);
                strokeP.setStrokeWidth(Math.max(1.2f, 1.1f * d));
                stripeP.setColor(leftStripeColor);
                stripeP.setStyle(Paint.Style.FILL);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                float l = b.left + 1f, t = b.top + 1f, r = b.right - 1f, bm = b.bottom - 1f;
                if (r <= l || bm <= t) return;
                float c = Math.min(cut, Math.min((r - l) * 0.25f, (bm - t) * 0.35f));

                path.reset();
                path.moveTo(l + c, t);
                path.lineTo(r, t);
                path.lineTo(r, bm - c);
                path.lineTo(r - c, bm);
                path.lineTo(l, bm);
                path.lineTo(l, t + c);
                path.close();

                canvas.drawPath(path, fillP);
                if (leftStripeColor != 0) {
                    float sw = 3.2f * d;
                    canvas.drawRect(l, t + c, l + sw, bm, stripeP);
                }
                if (stroke != 0) {
                    canvas.drawPath(path, strokeP);
                }
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * Focusable/pressable angled button drawable for touch & controller focus.
     */
    public static StateListDrawable focusableChamfer(Context ctx, int fill, int stroke, int focusFill, int focusStroke, int cutDp) {
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, chamferBox(ctx, focusFill, focusStroke, 0, cutDp));
        sl.addState(new int[]{android.R.attr.state_pressed}, chamferBox(ctx, focusFill, focusStroke, 0, cutDp));
        sl.addState(new int[]{}, chamferBox(ctx, fill, stroke, 0, cutDp));
        return sl;
    }

    /**
     * Hero electric-cyan gradient CTA button with crisp lightning plasma border.
     */
    public static StateListDrawable heroActionButton(Context ctx, int cutDp) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        final float cut = cutDp * d;
        StateListDrawable sl = new StateListDrawable();
        sl.addState(new int[]{android.R.attr.state_focused}, makeElectricBtn(d, cut, 0xFF56D8FF, 0xFF1DA8F0, HERO_PLASMA));
        sl.addState(new int[]{android.R.attr.state_pressed}, makeElectricBtn(d, cut, 0xFF6CE0FF, 0xFF25B5FF, HERO_PLASMA));
        sl.addState(new int[]{}, makeElectricBtn(d, cut, 0xFF33CCFF, 0xFF148CE0, 0xFF9CE8FF));
        return sl;
    }

    private static Drawable makeElectricBtn(float d, float cut, int cTop, int cBot, int border) {
        return new Drawable() {
            private final Paint fp = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint sp = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Paint hl = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final Path p = new Path();
            private int lastH = -1;

            {
                sp.setColor(border);
                sp.setStyle(Paint.Style.STROKE);
                sp.setStrokeWidth(1.6f * d);
                hl.setColor(0x44FFFFFF);
                hl.setStyle(Paint.Style.FILL);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                float l = b.left + 1f, t = b.top + 1f, r = b.right - 1f, bm = b.bottom - 1f;
                if (r <= l || bm <= t) return;
                if (b.height() != lastH) {
                    lastH = b.height();
                    fp.setShader(new LinearGradient(0, t, 0, bm, cTop, cBot, Shader.TileMode.CLAMP));
                }
                float c = Math.min(cut, (bm - t) * 0.35f);
                p.reset();
                p.moveTo(l + c, t);
                p.lineTo(r, t);
                p.lineTo(r, bm - c);
                p.lineTo(r - c, bm);
                p.lineTo(l, bm);
                p.lineTo(l, t + c);
                p.close();
                canvas.drawPath(p, fp);
                canvas.drawRect(l + c, t + 1f, r - 2f, t + 3f * d, hl);
                canvas.drawPath(p, sp);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * Quick-Menu drawer background: dark New Marais glass with a glowing electric-blue Conduit rail on the left edge.
     */
    public static Drawable createDrawerBackground(Context ctx) {
        final float d = ctx.getResources().getDisplayMetrics().density;
        return new Drawable() {
            private final Paint bgP = new Paint();
            private final Paint glowP = new Paint();
            private final Paint railP = new Paint();
            private final Paint dotP = new Paint(Paint.ANTI_ALIAS_FLAG);

            {
                bgP.setColor(DRAWER_BG);
                glowP.setColor(0x3333CCFF);
                railP.setColor(HERO_CYAN);
                dotP.setColor(0x1433CCFF);
            }

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                int w = b.width(), h = b.height();
                if (w <= 0 || h <= 0) return;
                canvas.drawRect(b, bgP);
                // Subtle halftone in top-right corner
                float step = 12f * d;
                for (float x = w * 0.45f; x < w; x += step) {
                    float fx = (x - w * 0.45f) / (w * 0.55f);
                    for (float y = 0; y < h * 0.35f; y += step) {
                        float fy = 1f - (y / (h * 0.35f));
                        float st = fx * fy;
                        if (st > 0.16f) canvas.drawCircle(x, y, Math.min(2.2f * d, st * 2.6f * d), dotP);
                    }
                }
                // Electric Conduit left rail
                canvas.drawRect(0, 0, 7f * d, h, glowP);
                canvas.drawRect(0, 0, 2.2f * d, h, railP);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    /**
     * Horizontal glowing electric Conduit divider bar (used under headers).
     */
    public static Drawable createElectricDivider(Context ctx) {
        return new Drawable() {
            private final Paint p = new Paint();
            private int lastW = -1;

            @Override
            public void draw(Canvas canvas) {
                Rect b = getBounds();
                if (b.width() <= 0) return;
                if (b.width() != lastW) {
                    lastW = b.width();
                    p.setShader(new LinearGradient(
                            b.left, 0, b.right, 0,
                            new int[]{HERO_CYAN, 0x8833CCFF, 0x0033CCFF},
                            new float[]{0f, 0.35f, 1f},
                            Shader.TileMode.CLAMP));
                }
                canvas.drawRect(b, p);
            }

            @Override public void setAlpha(int alpha) {}
            @Override public void setColorFilter(ColorFilter cf) {}
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }
}
