package org.newmarais.recomp;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * inFAMOUS 2 Conduit-themed slide-out Quick Menu accessible mid-gameplay via
 * [⚡ MENU], Back, or holding L3 + R3.
 *
 * Consolidates all live performance/thermal controls, the original port's L3+R3
 * Video/Lighting/FX/Audio/Camera/HUD settings, live Cheats & Saved Spots,
 * Trophies viewer, and Touch HUD + auto-fade configuration in one unified UI.
 */
public class QuickMenuOverlay extends FrameLayout {

    public interface Host {
        void onLiveSettingChanged(String key, String value);
        void onThermalProfileChanged(String mode);
        String getLiveGpuInfo();
        String getCheatsJson();
        int setCheatValue(String id, double value);
        String getTrophiesJson();
        void onRequestEditTouchLayout();
        void onReturnToLauncher();
        void onMenuVisibilityChanged(boolean visible);
    }

    private static final int COL_BACKDROP = 0xA6030710;
    private static final String[] TAB_LABELS = { "VIDEO & FX", "CHEATS", "TROPHIES", "TOUCH" };

    // Matches engine/include/ps3emu/ps3_cheats.h
    private static final int CHEAT_TOGGLE = 0;
    private static final int CHEAT_CHOICE = 1;
    private static final int CHEAT_INT    = 2;
    private static final int CHEAT_FLOAT  = 3;
    private static final int CHEAT_ACTION = 4;

    private final Context ctx;
    private final Host host;
    private final TouchGamepadView touchView;
    private Map<String, String> settings;
    private int activeTab = 0;

    private TextView gpuHeaderTv;
    private final Button[] tabButtons = new Button[TAB_LABELS.length];
    private ScrollView bodyScroll;
    private LinearLayout bodyLayout;

    // Keeps user-selected action amounts (e.g. Add XP / Add Karma sliders) across refreshes
    private final Map<String, Double> actionAmounts = new LinkedHashMap<>();

    public QuickMenuOverlay(Context context, Host host, TouchGamepadView touchView) {
        super(context);
        this.ctx = context;
        this.host = host;
        this.touchView = touchView;
        this.settings = PortConfig.loadSettings(context);

        setVisibility(GONE);
        setBackgroundColor(COL_BACKDROP);
        setClickable(true);
        setFocusable(true);
        setOnClickListener(v -> hideMenu());

        buildDrawer();
    }

    private int dp(int v) {
        return InfamousTheme.dp(ctx, v);
    }

    private void buildDrawer() {
        LinearLayout drawer = new LinearLayout(ctx);
        drawer.setOrientation(LinearLayout.VERTICAL);
        drawer.setBackground(InfamousTheme.createDrawerBackground(ctx));
        drawer.setPadding(dp(16), dp(18), dp(14), dp(12));
        drawer.setClickable(true);

        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        int drawerW = Math.min(dp(440), Math.round(screenW * 0.74f));
        FrameLayout.LayoutParams dlp = new FrameLayout.LayoutParams(
                drawerW, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.END);
        drawer.setLayoutParams(dlp);

        // Header
        TextView title = new TextView(ctx);
        title.setText("\u26A1 CONDUIT QUICK MENU");
        title.setTextColor(InfamousTheme.HERO_CYAN);
        title.setTextSize(16f);
        title.setLetterSpacing(0.07f);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        drawer.addView(title);

        gpuHeaderTv = new TextView(ctx);
        gpuHeaderTv.setTextColor(InfamousTheme.TEXT_SECONDARY);
        gpuHeaderTv.setTextSize(10f);
        gpuHeaderTv.setPadding(0, dp(2), 0, dp(6));
        drawer.addView(gpuHeaderTv);

        View rule = new View(ctx);
        rule.setBackground(InfamousTheme.createElectricDivider(ctx));
        LinearLayout.LayoutParams rl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2));
        rl.bottomMargin = dp(8);
        rule.setLayoutParams(rl);
        drawer.addView(rule);

        // Tabs (4 tabs: VIDEO & FX | CHEATS | TROPHIES | TOUCH)
        LinearLayout tabs = new LinearLayout(ctx);
        tabs.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(8);
        tabs.setLayoutParams(tlp);

        for (int i = 0; i < TAB_LABELS.length; i++) {
            tabButtons[i] = makeTabButton(TAB_LABELS[i], i);
            tabs.addView(tabButtons[i]);
        }
        drawer.addView(tabs);

        // Scrollable Body
        bodyScroll = new ScrollView(ctx);
        bodyScroll.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        bodyLayout = new LinearLayout(ctx);
        bodyLayout.setOrientation(LinearLayout.VERTICAL);
        bodyScroll.addView(bodyLayout);
        drawer.addView(bodyScroll);

        // Footer
        LinearLayout footer = new LinearLayout(ctx);
        footer.setOrientation(LinearLayout.HORIZONTAL);
        footer.setPadding(0, dp(8), 0, 0);

        Button resumeBtn = new Button(ctx);
        resumeBtn.setAllCaps(true);
        resumeBtn.setText("\u26A1 Resume");
        resumeBtn.setTextColor(InfamousTheme.TEXT_DARK);
        resumeBtn.setTextSize(12f);
        resumeBtn.setLetterSpacing(0.05f);
        resumeBtn.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        resumeBtn.setBackground(InfamousTheme.heroActionButton(ctx, 7));
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        rlp.rightMargin = dp(6);
        resumeBtn.setLayoutParams(rlp);
        resumeBtn.setOnClickListener(v -> hideMenu());
        footer.addView(resumeBtn);

        Button launcherBtn = new Button(ctx);
        launcherBtn.setAllCaps(true);
        launcherBtn.setText("Launch Deck");
        launcherBtn.setTextColor(InfamousTheme.AMP_GOLD);
        launcherBtn.setTextSize(11.5f);
        launcherBtn.setLetterSpacing(0.04f);
        launcherBtn.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        launcherBtn.setBackground(InfamousTheme.focusableChamfer(
                ctx, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 7));
        launcherBtn.setOnClickListener(v -> {
            hideMenu();
            if (host != null) host.onReturnToLauncher();
        });
        footer.addView(launcherBtn);

        drawer.addView(footer);
        addView(drawer);
    }

    private Button makeTabButton(String text, final int idx) {
        Button b = new Button(ctx);
        b.setAllCaps(true);
        b.setText(text);
        b.setTextSize(10.5f);
        b.setLetterSpacing(0.04f);
        b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        b.setPadding(dp(4), dp(7), dp(4), dp(7));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (idx + 1 < TAB_LABELS.length) lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            activeTab = idx;
            refreshUi(true);
        });
        return b;
    }

    public void cycleTab(int delta) {
        activeTab = (activeTab + delta + TAB_LABELS.length) % TAB_LABELS.length;
        refreshUi(true);
    }

    public void showMenu() {
        settings = PortConfig.loadSettings(ctx);
        if (host != null) {
            gpuHeaderTv.setText(host.getLiveGpuInfo() + "  \u00B7  L1/R1: Tabs  \u00B7  L3+R3: Toggle");
            host.onMenuVisibilityChanged(true);
        }
        setVisibility(VISIBLE);
        refreshUi(false);
    }

    public void hideMenu() {
        if (getVisibility() == VISIBLE) {
            setVisibility(GONE);
            if (host != null) host.onMenuVisibilityChanged(false);
        }
    }

    public boolean isShowing() {
        return getVisibility() == VISIBLE;
    }

    private void refreshUi() {
        refreshUi(false);
    }

    private void refreshUi(boolean scrollTop) {
        int savedScrollY = (bodyScroll != null && !scrollTop) ? bodyScroll.getScrollY() : 0;
        for (int i = 0; i < tabButtons.length; i++) {
            styleTab(tabButtons[i], activeTab == i);
        }
        bodyLayout.removeAllViews();
        switch (activeTab) {
            case 0: buildVideoAndFxTab(); break;
            case 1: buildCheatsTab(); break;
            case 2: buildTrophiesTab(); break;
            case 3: buildTouchControlsTab(); break;
        }
        if (bodyScroll != null) {
            if (scrollTop) bodyScroll.scrollTo(0, 0);
            else bodyScroll.post(() -> bodyScroll.scrollTo(0, savedScrollY));
        }
    }

    private void styleTab(Button b, boolean sel) {
        b.setTextColor(sel ? InfamousTheme.HERO_PLASMA : InfamousTheme.TEXT_PRIMARY);
        b.setBackground(sel
                ? InfamousTheme.chamferBox(ctx, InfamousTheme.HERO_BG, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_CYAN, 6)
                : InfamousTheme.focusableChamfer(ctx, InfamousTheme.CHIP_OFF, InfamousTheme.CARD_BORDER, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 6));
    }

    // =========================================================================
    // TAB 0: VIDEO, LIGHTING, FX, CAMERA, HUD & AUDIO (Live)
    // =========================================================================

    private void buildVideoAndFxTab() {
        addSection("FRAME PACING & CONDUIT THERMALS");
        addLiveChoice("Target FPS", PortConfig.KEY_FPS_CAP,
                new String[]{"30", "40", "45", "60", "Max"},
                new String[]{"30", "40", "45", "60", "0"});
        addLiveChoice("Present Mode", PortConfig.KEY_PRESENT,
                new String[]{"VSync FIFO", "Mailbox"},
                new String[]{"fifo", "mailbox"});
        addLiveChoice("Cap Smoothing", PortConfig.KEY_CAP_SMOOTH,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});

        String curAff = val(PortConfig.KEY_HOST_AFFINITY, "noprime");
        addColoredChoice("CPU Thermal Profile", curAff,
                new String[]{"Cool", "Surge (1P)", "Overdrive"},
                new String[]{"noprime", "oneprime", "0"},
                new int[]{InfamousTheme.HERO_CYAN, InfamousTheme.AMP_GOLD, InfamousTheme.INFAMOUS_RED},
                new int[]{InfamousTheme.HERO_BG, InfamousTheme.AMP_BG, InfamousTheme.INFAMOUS_BG},
                picked -> {
                    settings.put(PortConfig.KEY_HOST_AFFINITY, picked);
                    PortConfig.updateSingleSetting(ctx, PortConfig.KEY_HOST_AFFINITY, picked);
                    if (host != null) host.onThermalProfileChanged(picked);
                    refreshUi();
                });

        addSection("CAMERA & HUD");
        addSlider("Field of View (FOV)", parseInt(PortConfig.KEY_FOV, 100), 70, 130, "%",
                p -> applyLive(PortConfig.KEY_FOV, String.valueOf(p)));
        addSlider("In-Game HUD Scale", parseInt(PortConfig.KEY_HUD_SCALE, 100), 50, 120, "%",
                p -> applyLive(PortConfig.KEY_HUD_SCALE, String.valueOf(p)));
        addLiveChoice("Perf HUD Overlay", PortConfig.KEY_HUD,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addLiveChoice("Perf HUD Corner", PortConfig.KEY_HUD_CORNER,
                new String[]{"Top-L", "Top-R", "Bot-L", "Bot-R"},
                new String[]{"0", "1", "2", "3"});
        addLiveChoice("Frame-Time Graph", PortConfig.KEY_HUD_GRAPH,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addLiveChoice("CPU Usage Line", PortConfig.KEY_HUD_CPU,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});

        addSection("GRAPHICS, LIGHTING & EFFECTS");
        addLiveChoice("Sun Shadow Quality", PortConfig.KEY_SHADOW_RES,
                new String[]{"PS3 (1x)", "High (2x)", "Ultra (4x)"},
                new String[]{"1", "2", "4"});
        addLiveChoice("Soft Shadows (PCF)", PortConfig.KEY_SOFT_SHADOWS,
                new String[]{"PS3", "4x4", "6x6", "8x8"},
                new String[]{"0", "1", "2", "3"});
        addLiveChoice("Detail Distance", PortConfig.KEY_DETAIL_DIST,
                new String[]{"Low", "Norm", "High", "Ultra"},
                new String[]{"low", "normal", "high", "ultra"});
        addLiveChoice("Crowd Density", PortConfig.KEY_CROWD_DENSITY,
                new String[]{"25%", "50%", "75%", "100%"},
                new String[]{"25", "50", "75", "100"});
        addLiveChoice("Anti-Aliasing", PortConfig.KEY_AA,
                new String[]{"Off", "SMAA"},
                new String[]{"off", "smaa"});
        addLiveChoice("SSAO", PortConfig.KEY_SSAO,
                new String[]{"PS3", "Low", "High"},
                new String[]{"0", "1", "2"});
        addSlider("SSAO Strength", parseInt(PortConfig.KEY_SSAO_STRENGTH, 100), 0, 200, "%",
                p -> applyLive(PortConfig.KEY_SSAO_STRENGTH, String.valueOf(p)));
        addLiveChoice("Light Dithering", PortConfig.KEY_LIGHT_DITHER,
                new String[]{"Off", "On"},
                new String[]{"0", "1"});
        addLiveChoice("Depth of Field", PortConfig.KEY_DOF,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addLiveChoice("Edge Blur", PortConfig.KEY_EDGE_BLUR,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addLiveChoice("Effects Resolution", PortConfig.KEY_FX_RES,
                new String[]{"PS3", "Half", "Full"},
                new String[]{"1", "2", "0"});

        float sh = 0.30f;
        try { sh = Float.parseFloat(val(PortConfig.KEY_SHARPEN, "0.30")); } catch (Exception ignored) {}
        addSlider("CAS Sharpen", Math.round(sh * 100f), 0, 100, "%", p -> {
            String sv = String.format(Locale.US, "%.2f", p / 100f);
            applyLive(PortConfig.KEY_SHARPEN, sv);
        });

        addSection("TONE & CLARITY (COLOR GRADING)");
        addSlider("Shadows", parseInt(PortConfig.KEY_TONE_SHADOWS, 0), -100, 100, "",
                p -> applyLive(PortConfig.KEY_TONE_SHADOWS, String.valueOf(p)));
        addSlider("Midtones", parseInt(PortConfig.KEY_TONE_MIDTONES, 0), -100, 100, "",
                p -> applyLive(PortConfig.KEY_TONE_MIDTONES, String.valueOf(p)));
        addSlider("Highlights", parseInt(PortConfig.KEY_TONE_HIGHLIGHTS, 0), -100, 100, "",
                p -> applyLive(PortConfig.KEY_TONE_HIGHLIGHTS, String.valueOf(p)));
        addSlider("Clarity", parseInt(PortConfig.KEY_CLARITY, 0), -100, 100, "",
                p -> applyLive(PortConfig.KEY_CLARITY, String.valueOf(p)));

        Button resetToneBtn = new Button(ctx);
        resetToneBtn.setAllCaps(false);
        resetToneBtn.setText("Reset Tone & Clarity to PS3 Default");
        resetToneBtn.setTextColor(InfamousTheme.AMP_GOLD);
        resetToneBtn.setTextSize(11.5f);
        resetToneBtn.setBackground(InfamousTheme.focusableChamfer(
                ctx, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 6));
        LinearLayout.LayoutParams rtlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        rtlp.bottomMargin = dp(6);
        resetToneBtn.setLayoutParams(rtlp);
        resetToneBtn.setOnClickListener(v -> {
            applyLive(PortConfig.KEY_TONE_SHADOWS, "0");
            applyLive(PortConfig.KEY_TONE_MIDTONES, "0");
            applyLive(PortConfig.KEY_TONE_HIGHLIGHTS, "0");
            applyLive(PortConfig.KEY_CLARITY, "0");
            refreshUi();
        });
        bodyLayout.addView(resetToneBtn);

        addSection("AUDIO & CONTROLLER");
        addSlider("Master Volume", parseInt(PortConfig.KEY_AUDIO_VOL, 100), 0, 100, "%",
                p -> applyLive(PortConfig.KEY_AUDIO_VOL, String.valueOf(p)));
        addSlider("Music Volume", parseInt(PortConfig.KEY_MUSIC_VOL, 100), 0, 100, "%",
                p -> applyLive(PortConfig.KEY_MUSIC_VOL, String.valueOf(p)));
        addLiveChoice("Controller Rumble", PortConfig.KEY_RUMBLE,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addSlider("Rumble Strength", parseInt(PortConfig.KEY_RUMBLE_STRENGTH, 100), 0, 200, "%",
                p -> applyLive(PortConfig.KEY_RUMBLE_STRENGTH, String.valueOf(p)));
        addLiveChoice("Button Prompts", PortConfig.KEY_BUTTON_ICONS,
                new String[]{"Auto", "PS3", "Xbox", "Switch"},
                new String[]{"auto", "ps3", "xbox", "switch"});
    }

    // =========================================================================
    // TAB 1: CHEATS & SAVED SPOTS (Dynamic rollover of cheats.cpp)
    // =========================================================================

    private void buildCheatsTab() {
        String raw = host != null ? host.getCheatsJson() : null;
        if (raw == null || raw.isEmpty()) {
            addInfoBanner("Cheats not available yet.", "Load into New Marais to enable cheats and saved spots.");
            return;
        }
        try {
            JSONObject root = new JSONObject(raw);
            boolean remember = root.optBoolean("remember", true);
            String note = root.optString("note", "");
            JSONArray arr = root.optJSONArray("cheats");

            if (arr == null || arr.length() == 0) {
                addInfoBanner("No cheats registered.", "Start gameplay to access cheats and saved teleport spots.");
                return;
            }

            if (note != null && !note.isEmpty()) {
                addInfoBanner("Save Notice", note);
            }

            addChoice("Remember Cheats Across Launches", remember ? "1" : "0",
                    new String[]{"On", "Off"},
                    new String[]{"1", "0"},
                    picked -> {
                        if (host != null) host.setCheatValue("remember", "1".equals(picked) ? 1.0 : 0.0);
                        refreshUi();
                    });

            // Group cheats preserving registration order
            Map<String, List<JSONObject>> groups = new LinkedHashMap<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject c = arr.optJSONObject(i);
                if (c == null) continue;
                String grp = c.optString("group", "General");
                List<JSONObject> list = groups.get(grp);
                if (list == null) {
                    list = new ArrayList<>();
                    groups.put(grp, list);
                }
                list.add(c);
            }

            for (Map.Entry<String, List<JSONObject>> entry : groups.entrySet()) {
                addSection(entry.getKey().toUpperCase(Locale.US));
                for (JSONObject c : entry.getValue()) {
                    addCheatWidget(c);
                }
            }
        } catch (Exception e) {
            addInfoBanner("Could not load cheats", e.getMessage());
        }
    }

    private void addCheatWidget(JSONObject c) {
        final String id = c.optString("id", "");
        final String name = c.optString("name", id);
        final String help = c.optString("help", "");
        final int kind = c.optInt("kind", CHEAT_TOGGLE);
        final double val = c.optDouble("value", 0.0);
        final double min = c.optDouble("min", 0.0);
        final double max = c.optDouble("max", 0.0);
        final String fmt = c.optString("fmt", "");
        final String btnLabel = c.optString("button", "");
        final String unavail = c.optString("unavail", "");
        final boolean enabled = (unavail == null || unavail.isEmpty());

        LinearLayout card = makeCard();
        TextView lbl = new TextView(ctx);
        lbl.setText(name);
        lbl.setTextColor(enabled ? InfamousTheme.TEXT_PRIMARY : InfamousTheme.TEXT_SECONDARY);
        lbl.setTextSize(12f);
        lbl.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(lbl);

        if (!enabled) {
            TextView uv = new TextView(ctx);
            uv.setText(unavail);
            uv.setTextColor(InfamousTheme.AMP_GOLD);
            uv.setTextSize(10f);
            uv.setPadding(0, dp(2), 0, 0);
            card.addView(uv);
            bodyLayout.addView(card);
            return;
        }

        if (help != null && !help.isEmpty()) {
            TextView hv = new TextView(ctx);
            hv.setText(help);
            hv.setTextColor(InfamousTheme.TEXT_SECONDARY);
            hv.setTextSize(10f);
            hv.setPadding(0, dp(1), 0, dp(5));
            card.addView(hv);
        }

        if (kind == CHEAT_TOGGLE) {
            boolean on = val != 0.0;
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.addView(makeCheatChip("Off", !on, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG, true, () -> {
                if (host != null) host.setCheatValue(id, 0.0);
                refreshUi();
            }));
            row.addView(makeCheatChip("On", on, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG, false, () -> {
                if (host != null) host.setCheatValue(id, 1.0);
                refreshUi();
            }));
            card.addView(row);
        } else if (kind == CHEAT_CHOICE) {
            JSONArray choices = c.optJSONArray("choices");
            int n = choices != null ? choices.length() : 0;
            int curIdx = Math.max(0, Math.min(Math.max(0, n - 1), (int) Math.round(val)));
            if (n <= 0) {
                TextView empty = new TextView(ctx);
                empty.setText("(none)");
                empty.setTextColor(InfamousTheme.TEXT_SECONDARY);
                empty.setTextSize(10.5f);
                card.addView(empty);
            } else if (n <= 4) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                for (int i = 0; i < n; i++) {
                    final int idx = i;
                    String ch = choices.optString(i, String.valueOf(i));
                    row.addView(makeCheatChip(ch, i == curIdx, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG, i + 1 < n, () -> {
                        if (host != null) host.setCheatValue(id, idx);
                        refreshUi();
                    }));
                }
                card.addView(row);
            } else {
                // Stepper (< Prev | Current Choice | Next >) for large choice lists (Karma Rank, Saved Spots, Lightning Colors)
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);

                Button prev = new Button(ctx);
                prev.setText("\u25C0");
                prev.setTextColor(InfamousTheme.HERO_CYAN);
                prev.setTextSize(12f);
                prev.setMinHeight(0); prev.setMinimumHeight(0);
                prev.setPadding(dp(12), dp(6), dp(12), dp(6));
                prev.setBackground(InfamousTheme.focusableChamfer(
                        ctx, InfamousTheme.CHIP_OFF, InfamousTheme.CARD_BORDER, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 5));
                prev.setOnClickListener(v -> {
                    int next = (curIdx - 1 + n) % n;
                    if (host != null) host.setCheatValue(id, next);
                    refreshUi();
                });

                TextView curTv = new TextView(ctx);
                curTv.setText(choices.optString(curIdx, "") + "  (" + (curIdx + 1) + "/" + n + ")");
                curTv.setTextColor(InfamousTheme.HERO_PLASMA);
                curTv.setTextSize(11.5f);
                curTv.setTypeface(Typeface.DEFAULT_BOLD);
                curTv.setGravity(Gravity.CENTER);
                curTv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                curTv.setPadding(dp(6), 0, dp(6), 0);

                Button nextBtn = new Button(ctx);
                nextBtn.setText("\u25B6");
                nextBtn.setTextColor(InfamousTheme.HERO_CYAN);
                nextBtn.setTextSize(12f);
                nextBtn.setMinHeight(0); nextBtn.setMinimumHeight(0);
                nextBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
                nextBtn.setBackground(InfamousTheme.focusableChamfer(
                        ctx, InfamousTheme.CHIP_OFF, InfamousTheme.CARD_BORDER, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 5));
                nextBtn.setOnClickListener(v -> {
                    int next = (curIdx + 1) % n;
                    if (host != null) host.setCheatValue(id, next);
                    refreshUi();
                });

                row.addView(prev);
                row.addView(curTv);
                row.addView(nextBtn);
                card.addView(row);
            }
        } else if (kind == CHEAT_INT || kind == CHEAT_FLOAT) {
            final boolean isFloat = (kind == CHEAT_FLOAT);
            final int scale = isFloat ? 10 : 1;
            final int iMin = (int) Math.round(min * scale);
            final int iMax = Math.max(iMin + 1, (int) Math.round(max * scale));
            final int iCur = Math.max(iMin, Math.min(iMax, (int) Math.round(val * scale)));

            TextView valTv = new TextView(ctx);
            valTv.setText(formatCheatVal(val, fmt, isFloat));
            valTv.setTextColor(InfamousTheme.HERO_CYAN);
            valTv.setTextSize(11f);
            card.addView(valTv);

            SeekBar sb = makeSeekBar(iMax - iMin, iCur - iMin);
            sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                    double nv = (iMin + p) / (double) scale;
                    valTv.setText(formatCheatVal(nv, fmt, isFloat));
                    if (fromUser && host != null) host.setCheatValue(id, nv);
                }
                @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                @Override public void onStopTrackingTouch(SeekBar seekBar) {}
            });
            card.addView(sb);
        } else if (kind == CHEAT_ACTION) {
            final double[] curAmount = new double[] {
                    actionAmounts.containsKey(id) ? actionAmounts.get(id) : val
            };
            if (max > min) {
                final int iMin = (int) Math.round(min);
                final int iMax = (int) Math.round(max);
                final int iCur = Math.max(iMin, Math.min(iMax, (int) Math.round(curAmount[0])));
                curAmount[0] = iCur;

                TextView amtTv = new TextView(ctx);
                amtTv.setText("Amount: " + formatCheatVal(iCur, fmt, false));
                amtTv.setTextColor(InfamousTheme.HERO_CYAN);
                amtTv.setTextSize(11f);
                card.addView(amtTv);

                SeekBar sb = makeSeekBar(iMax - iMin, iCur - iMin);
                sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
                    @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                        int nv = iMin + p;
                        curAmount[0] = nv;
                        actionAmounts.put(id, (double) nv);
                        amtTv.setText("Amount: " + formatCheatVal(nv, fmt, false));
                    }
                    @Override public void onStartTrackingTouch(SeekBar seekBar) {}
                    @Override public void onStopTrackingTouch(SeekBar seekBar) {}
                });
                card.addView(sb);
            }
            Button actBtn = new Button(ctx);
            actBtn.setAllCaps(true);
            actBtn.setText("\u26A1 " + (btnLabel != null && !btnLabel.isEmpty() ? btnLabel : name));
            actBtn.setTextColor(InfamousTheme.TEXT_DARK);
            actBtn.setTextSize(11.5f);
            actBtn.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            actBtn.setBackground(InfamousTheme.heroActionButton(ctx, 6));
            actBtn.setMinHeight(0); actBtn.setMinimumHeight(0);
            actBtn.setPadding(dp(8), dp(7), dp(8), dp(7));
            LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alp.topMargin = dp(4);
            actBtn.setLayoutParams(alp);
            actBtn.setOnClickListener(v -> {
                int ok = host != null ? host.setCheatValue(id, curAmount[0]) : 0;
                Toast.makeText(ctx,
                        ok != 0 ? ("Applied: " + name) : ("Not ready right now: " + name),
                        Toast.LENGTH_SHORT).show();
                refreshUi();
            });
            card.addView(actBtn);
        }

        bodyLayout.addView(card);
    }

    private String formatCheatVal(double v, String fmt, boolean isFloat) {
        if (fmt != null && !fmt.isEmpty()) {
            try {
                if (fmt.contains("%d") || fmt.contains("%i")) {
                    return String.format(Locale.US, fmt, Math.round(v));
                }
                if (fmt.contains("%f") || fmt.contains("%g")) {
                    return String.format(Locale.US, fmt, v);
                }
            } catch (Exception ignored) {
            }
        }
        return isFloat ? String.format(Locale.US, "%.1f", v) : String.valueOf(Math.round(v));
    }

    private Button makeCheatChip(String text, boolean sel, int accent, int activeBg, boolean rightGap, Runnable onClick) {
        Button chip = new Button(ctx);
        chip.setAllCaps(false);
        chip.setText(text);
        chip.setTextSize(10.5f);
        chip.setTextColor(sel ? accent : InfamousTheme.TEXT_PRIMARY);
        chip.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
        chip.setBackground(InfamousTheme.focusableChamfer(
                ctx,
                sel ? activeBg : InfamousTheme.CHIP_OFF,
                sel ? accent : InfamousTheme.CARD_BORDER,
                InfamousTheme.CHIP_FOCUS,
                InfamousTheme.HERO_PLASMA,
                5));
        chip.setPadding(dp(4), dp(5), dp(4), dp(5));
        chip.setMinHeight(0);
        chip.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        if (rightGap) lp.rightMargin = dp(4);
        chip.setLayoutParams(lp);
        chip.setOnClickListener(v -> onClick.run());
        return chip;
    }

    // =========================================================================
    // TAB 2: TROPHIES (Dynamic rollover of TROPHY.TRP viewer)
    // =========================================================================

    private void buildTrophiesTab() {
        String raw = host != null ? host.getTrophiesJson() : null;
        if (raw == null || raw.isEmpty()) {
            addInfoBanner("Trophies Not Loaded Yet", "Trophies populate automatically once the game finishes initializing.");
            return;
        }
        try {
            JSONObject root = new JSONObject(raw);
            String title = root.optString("title", "inFAMOUS 2");
            JSONArray arr = root.optJSONArray("trophies");
            int total = arr != null ? arr.length() : 0;
            if (total == 0) {
                addInfoBanner("Trophies Initializing", "Enter gameplay or wait a moment for the game to register TROPHY.TRP.");
                return;
            }
            int unlocked = 0, pU = 0, gU = 0, sU = 0, bU = 0;
            for (int i = 0; i < total; i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t != null && t.optBoolean("unlocked", false)) {
                    unlocked++;
                    String g = t.optString("grade", "B");
                    if ("P".equals(g)) pU++;
                    else if ("G".equals(g)) gU++;
                    else if ("S".equals(g)) sU++;
                    else bU++;
                }
            }
            int pct = Math.round(unlocked * 100f / total);
            addInfoBanner(
                    (title.isEmpty() ? "inFAMOUS 2" : title) + "  \u00B7  " + unlocked + " / " + total + " (" + pct + "%)",
                    "Platinum: " + pU + "  \u00B7  Gold: " + gU + "  \u00B7  Silver: " + sU + "  \u00B7  Bronze: " + bU);

            for (int i = 0; i < total; i++) {
                JSONObject t = arr.optJSONObject(i);
                if (t == null) continue;
                boolean isUnlocked = t.optBoolean("unlocked", false);
                String grade = t.optString("grade", "B");
                String tName = t.optString("name", "Trophy");
                String tDetail = t.optString("detail", "");

                int gradeCol = trophyGradeColor(grade);
                LinearLayout card = makeCard();
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);

                TextView badge = new TextView(ctx);
                badge.setText(isUnlocked ? "\u2713 " + grade : grade);
                badge.setTextColor(isUnlocked ? gradeCol : InfamousTheme.TEXT_SECONDARY);
                badge.setTextSize(10.5f);
                badge.setTypeface(Typeface.DEFAULT_BOLD);
                badge.setGravity(Gravity.CENTER);
                badge.setPadding(dp(7), dp(4), dp(7), dp(4));
                badge.setBackground(InfamousTheme.chamferBox(
                        ctx,
                        isUnlocked ? 0xFF13263A : InfamousTheme.CHIP_OFF,
                        isUnlocked ? gradeCol : InfamousTheme.CARD_BORDER,
                        gradeCol,
                        4));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.rightMargin = dp(8);
                badge.setLayoutParams(blp);
                row.addView(badge);

                LinearLayout txt = new LinearLayout(ctx);
                txt.setOrientation(LinearLayout.VERTICAL);
                txt.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

                TextView nt = new TextView(ctx);
                nt.setText(tName);
                nt.setTextColor(isUnlocked ? InfamousTheme.TEXT_PRIMARY : InfamousTheme.TEXT_SECONDARY);
                nt.setTextSize(11.5f);
                nt.setTypeface(isUnlocked ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
                txt.addView(nt);

                if (!tDetail.isEmpty()) {
                    TextView dt = new TextView(ctx);
                    dt.setText(tDetail);
                    dt.setTextColor(InfamousTheme.TEXT_SECONDARY);
                    dt.setTextSize(10f);
                    txt.addView(dt);
                }

                row.addView(txt);
                card.addView(row);
                bodyLayout.addView(card);
            }
        } catch (Exception e) {
            addInfoBanner("Could not load trophies", e.getMessage());
        }
    }

    private static int trophyGradeColor(String grade) {
        if ("P".equals(grade)) return 0xFFBFDFF5;
        if ("G".equals(grade)) return 0xFFF2C14E;
        if ("S".equals(grade)) return 0xFFC9D1DA;
        return 0xFFD08852;
    }

    // =========================================================================
    // TAB 3: TOUCH CONTROLS & TOP BAR AUTO-FADE
    // =========================================================================

    private void buildTouchControlsTab() {
        addSection("TOP BAR AUTO-FADE (MENU & PAD BUTTONS)");
        int curFade = touchView != null ? touchView.getPillFadeSeconds() : PortConfig.getPillFadeSeconds(ctx);
        addChoice("Auto-Fade Delay", String.valueOf(curFade),
                new String[]{"Off", "3s", "5s", "10s", "15s"},
                new String[]{"0", "3", "5", "10", "15"},
                picked -> {
                    int sec = 5;
                    try { sec = Integer.parseInt(picked); } catch (Exception ignored) {}
                    if (touchView != null) touchView.setPillFadeSeconds(sec);
                    else PortConfig.setPillFadeSeconds(ctx, sec);
                    refreshUi();
                });

        addInfoBanner("How to Wake or Open",
                "Tap the top-center edge to reveal [MENU] & [PAD], or hold L3+R3 / press Back anytime.");

        addSection("CONDUIT TOUCH HUD");
        boolean vis = touchView != null && touchView.isOverlayVisible();
        addChoice("Touch Controls", vis ? "1" : "0",
                new String[]{"Show", "Hide"},
                new String[]{"1", "0"},
                picked -> {
                    boolean show = "1".equals(picked);
                    if (touchView != null) touchView.setOverlayVisible(show);
                    PortConfig.setTouchMode(ctx, show ? "show" : "hide");
                    refreshUi();
                });

        addSlider("Opacity", PortConfig.getTouchOpacity(ctx), 20, 100, "%", p -> {
            if (touchView != null) touchView.setOpacityPct(p);
            else PortConfig.setTouchOpacity(ctx, p);
        });

        addSlider("Control Size", PortConfig.getTouchScale(ctx), 70, 140, "%", p -> {
            if (touchView != null) touchView.setScalePct(p);
            else PortConfig.setTouchScale(ctx, p);
        });

        Button editBtn = new Button(ctx);
        editBtn.setAllCaps(true);
        editBtn.setText("\u26A1 Edit Layout (Drag & Reposition)");
        editBtn.setTextColor(InfamousTheme.TEXT_DARK);
        editBtn.setTextSize(12);
        editBtn.setLetterSpacing(0.05f);
        editBtn.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        editBtn.setBackground(InfamousTheme.heroActionButton(ctx, 7));
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        elp.topMargin = dp(8);
        elp.bottomMargin = dp(8);
        editBtn.setLayoutParams(elp);
        editBtn.setOnClickListener(v -> {
            hideMenu();
            if (host != null) host.onRequestEditTouchLayout();
        });
        bodyLayout.addView(editBtn);

        Button resetBtn = new Button(ctx);
        resetBtn.setAllCaps(false);
        resetBtn.setText("Reset Touch Layout to Default");
        resetBtn.setTextColor(InfamousTheme.AMP_GOLD);
        resetBtn.setTextSize(12);
        resetBtn.setBackground(InfamousTheme.focusableChamfer(
                ctx, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 7));
        resetBtn.setOnClickListener(v -> {
            if (touchView != null) touchView.resetLayout();
            else PortConfig.resetTouchLayout(ctx);
            refreshUi();
        });
        bodyLayout.addView(resetBtn);
    }

    // =========================================================================
    // Shared Conduit UI Helpers
    // =========================================================================

    private void applyLive(String key, String value) {
        settings.put(key, value);
        PortConfig.updateSingleSetting(ctx, key, value);
        if (host != null) host.onLiveSettingChanged(key, value);
    }

    private LinearLayout makeCard() {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(InfamousTheme.chamferBox(ctx, InfamousTheme.CARD_BG, InfamousTheme.CARD_BORDER, InfamousTheme.HERO_CYAN, 7));
        card.setPadding(dp(12), dp(7), dp(10), dp(7));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(6);
        card.setLayoutParams(clp);
        return card;
    }

    private void addInfoBanner(String heading, String body) {
        LinearLayout card = makeCard();
        TextView h = new TextView(ctx);
        h.setText(heading);
        h.setTextColor(InfamousTheme.HERO_CYAN);
        h.setTextSize(11.5f);
        h.setTypeface(Typeface.DEFAULT_BOLD);
        card.addView(h);
        if (body != null && !body.isEmpty()) {
            TextView b = new TextView(ctx);
            b.setText(body);
            b.setTextColor(InfamousTheme.TEXT_SECONDARY);
            b.setTextSize(10.5f);
            b.setPadding(0, dp(2), 0, 0);
            card.addView(b);
        }
        bodyLayout.addView(card);
    }

    private void addSection(String title) {
        TextView tv = new TextView(ctx);
        tv.setText(title);
        tv.setTextColor(InfamousTheme.AMP_GOLD);
        tv.setTextSize(10.5f);
        tv.setLetterSpacing(0.08f);
        tv.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        tv.setPadding(0, dp(8), 0, dp(4));
        bodyLayout.addView(tv);
    }

    private void addLiveChoice(String label, String key, String[] labels, String[] values) {
        addChoice(label, val(key, values[0]), labels, values, picked -> {
            applyLive(key, picked);
            refreshUi();
        });
    }

    private interface StrCb { void run(String v); }
    private interface IntCb { void run(int v); }

    private void addChoice(String label, String cur, String[] labels, String[] values, StrCb cb) {
        int[] accents = new int[labels.length];
        int[] bgs = new int[labels.length];
        for (int i = 0; i < labels.length; i++) {
            accents[i] = InfamousTheme.HERO_CYAN;
            bgs[i] = InfamousTheme.HERO_BG;
        }
        addColoredChoice(label, cur, labels, values, accents, bgs, cb);
    }

    private void addColoredChoice(String label, String cur, String[] labels, String[] values,
                                  int[] accents, int[] activeBgs, StrCb cb) {
        LinearLayout card = makeCard();

        TextView lbl = new TextView(ctx);
        lbl.setText(label);
        lbl.setTextColor(InfamousTheme.TEXT_PRIMARY);
        lbl.setTextSize(11.5f);
        lbl.setPadding(0, 0, 0, dp(4));
        card.addView(lbl);

        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final String v = values[i];
            boolean sel = v.equalsIgnoreCase(cur);
            Button chip = new Button(ctx);
            chip.setAllCaps(false);
            chip.setText(labels[i]);
            chip.setTextSize(10.5f);
            chip.setTextColor(sel ? accents[i] : InfamousTheme.TEXT_PRIMARY);
            chip.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setBackground(InfamousTheme.focusableChamfer(
                    ctx,
                    sel ? activeBgs[i] : InfamousTheme.CHIP_OFF,
                    sel ? accents[i] : InfamousTheme.CARD_BORDER,
                    InfamousTheme.CHIP_FOCUS,
                    InfamousTheme.HERO_PLASMA,
                    5));
            chip.setPadding(dp(4), dp(5), dp(4), dp(5));
            chip.setMinHeight(0);
            chip.setMinimumHeight(0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i + 1 < labels.length) lp.rightMargin = dp(4);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(view -> cb.run(v));
            row.addView(chip);
        }
        card.addView(row);
        bodyLayout.addView(card);
    }

    private SeekBar makeSeekBar(int max, int progress) {
        SeekBar sb = new SeekBar(ctx);
        sb.setMax(Math.max(1, max));
        sb.setProgress(Math.max(0, Math.min(Math.max(1, max), progress)));
        sb.setProgressTintList(ColorStateList.valueOf(InfamousTheme.HERO_CYAN));
        sb.setThumbTintList(ColorStateList.valueOf(InfamousTheme.HERO_PLASMA));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(InfamousTheme.CARD_BORDER));
        return sb;
    }

    private void addSlider(String label, int current, int min, int max, String suffix, IntCb cb) {
        LinearLayout card = makeCard();
        int clamped = Math.max(min, Math.min(max, current));

        TextView lbl = new TextView(ctx);
        lbl.setText(label + ": " + clamped + suffix);
        lbl.setTextColor(InfamousTheme.TEXT_PRIMARY);
        lbl.setTextSize(11.5f);
        card.addView(lbl);

        SeekBar sb = makeSeekBar(max - min, clamped - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                int v = min + p;
                lbl.setText(label + ": " + v + suffix);
                if (fromUser) cb.run(v);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        card.addView(sb);
        bodyLayout.addView(card);
    }

    private int parseInt(String key, int def) {
        try {
            String s = settings.get(key);
            if (s != null && !s.isEmpty()) return Integer.parseInt(s.trim());
        } catch (Exception ignored) {
        }
        return def;
    }

    private String val(String key, String def) {
        String v = settings.get(key);
        return v != null ? v : def;
    }
}
