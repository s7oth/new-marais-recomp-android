package org.newmarais.recomp;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Outline;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.Display;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * inFAMOUS 2 Conduit-themed landscape Launch Menu.
 * Supports touch and hardware gamepad navigation (D-pad / A / B / L1 / R1 / START).
 */
public class LauncherActivity extends Activity {

    private static final int REQ_IMPORT_DRIVER = 4021;
    private static final int REQ_BACKUP_SAVES  = 4022;
    private static final int REQ_RESTORE_SAVES = 4023;
    private static final int REQ_IMPORT_MODULE = 4024;
    private static final int REQ_IMPORT_EBOOT  = 4025;
    private static final int REQ_IMPORT_FW     = 4026;
    private static final int REQ_IMPORT_PKG    = 4027;
    private static final int REQ_IMPORT_KEYS   = 4028;

    private static final String[] TAB_NAMES = {
        "PLAY", "SETUP", "GRAPHICS", "GPU & DRIVERS", "CPU & THERMAL", "CONTROLS"
    };

    private Map<String, String> settings;
    private int currentTab = 0;
    private final List<Button> tabButtons = new ArrayList<>();
    private LinearLayout contentPane;
    private ScrollView contentScroll;
    private volatile boolean setupBusy = false;
    private volatile int setupProgressPct = 0;
    private volatile String setupProgressMsg = "";
    private ProgressBar setupProgressBar;
    private TextView setupProgressText;
    private Ps3RomTools.RomInfo detectedRom;
    private DeviceProfile deviceProfile;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        enterImmersiveMode();

        deviceProfile = DeviceProfile.detect(this);
        boolean firstRun = !PortConfig.getSettingsFile(this).isFile();
        settings = PortConfig.loadSettings(this);
        if (firstRun) {
            String tuned = deviceProfile.applyAutoTune(settings, getMaxRefreshRate());
            PortConfig.saveSettings(this, settings);
            Toast.makeText(this, "Auto-tuned: " + tuned, Toast.LENGTH_LONG).show();
        }
        RecompManager.tryAutoImportBuiltModule(this, settings);
        setContentView(buildRootUi());
        selectTab(PortConfig.isFullyReadyToPlay(this, settings) ? 0 : 1);
        if (!PortConfig.hasAcceptedDisclaimer(this)) {
            showFirstLaunchDisclaimer();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        enterImmersiveMode();
        settings = PortConfig.loadSettings(this);
        if (!PortConfig.hasGameModule(this) && RecompManager.tryAutoImportBuiltModule(this, settings)) {
            Toast.makeText(this, "Auto-imported compiled libInfamous2Game.so!", Toast.LENGTH_LONG).show();
        }
        renderCurrentTab();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) enterImmersiveMode();
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) {
            int kc = event.getKeyCode();
            if (kc == KeyEvent.KEYCODE_BUTTON_L1) {
                selectTab((currentTab + TAB_NAMES.length - 1) % TAB_NAMES.length);
                return true;
            }
            if (kc == KeyEvent.KEYCODE_BUTTON_R1) {
                selectTab((currentTab + 1) % TAB_NAMES.length);
                return true;
            }
            if (kc == KeyEvent.KEYCODE_BUTTON_START) {
                launchGame();
                return true;
            }
        }
        return super.dispatchKeyEvent(event);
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

    private int dp(int v) {
        return InfamousTheme.dp(this, v);
    }

    private View buildRootUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.HORIZONTAL);
        root.setBackground(InfamousTheme.createConduitBackdrop(this, true));

        // ---- Left Conduit Sidebar ----
        LinearLayout sidebar = new LinearLayout(this);
        sidebar.setOrientation(LinearLayout.VERTICAL);
        sidebar.setBackgroundColor(InfamousTheme.SIDEBAR_BG);
        sidebar.setPadding(dp(14), dp(14), dp(14), dp(14));
        sidebar.setLayoutParams(new LinearLayout.LayoutParams(dp(220), ViewGroup.LayoutParams.MATCH_PARENT));

        // Brand header: Conduit app emblem + stylized "inFAMOUS 2" wordmark
        LinearLayout brandRow = new LinearLayout(this);
        brandRow.setOrientation(LinearLayout.HORIZONTAL);
        brandRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams brlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        brlp.bottomMargin = dp(10);
        brandRow.setLayoutParams(brlp);

        ImageView badge = new ImageView(this);
        badge.setImageResource(R.drawable.ic_infamous2_badge);
        badge.setScaleType(ImageView.ScaleType.CENTER_CROP);
        badge.setClipToOutline(true);
        badge.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View view, Outline outline) {
                outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(8));
            }
        });
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(42), dp(42));
        blp.rightMargin = dp(10);
        badge.setLayoutParams(blp);
        brandRow.addView(badge);

        LinearLayout brandText = new LinearLayout(this);
        brandText.setOrientation(LinearLayout.VERTICAL);
        brandText.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView title = new TextView(this);
        SpannableString logo = new SpannableString("NEW MARAIS");
        logo.setSpan(new ForegroundColorSpan(InfamousTheme.TEXT_PRIMARY), 0, 4, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        logo.setSpan(new ForegroundColorSpan(InfamousTheme.HERO_CYAN), 4, 10, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        title.setText(logo);
        title.setTextSize(17);
        title.setLetterSpacing(0.04f);
        title.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        brandText.addView(title);

        TextView sub = new TextView(this);
        sub.setText("RECOMP \u00B7 v0.6.4");
        sub.setTextColor(InfamousTheme.AMP_GOLD);
        sub.setTextSize(9.5f);
        sub.setLetterSpacing(0.07f);
        sub.setTypeface(Typeface.DEFAULT_BOLD);
        sub.setPadding(0, dp(1), 0, 0);
        brandText.addView(sub);

        brandRow.addView(brandText);
        sidebar.addView(brandRow);

        View topRule = new View(this);
        topRule.setBackground(InfamousTheme.createElectricDivider(this));
        LinearLayout.LayoutParams trlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2));
        trlp.bottomMargin = dp(12);
        topRule.setLayoutParams(trlp);
        sidebar.addView(topRule);

        tabButtons.clear();
        for (int i = 0; i < TAB_NAMES.length; i++) {
            final int idx = i;
            Button b = new Button(this);
            b.setAllCaps(true);
            b.setText(TAB_NAMES[i]);
            b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            b.setPadding(dp(14), dp(10), dp(10), dp(10));
            b.setTextSize(12);
            b.setLetterSpacing(0.07f);
            b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
            b.setFocusable(true);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            b.setLayoutParams(lp);
            b.setOnClickListener(v -> selectTab(idx));
            sidebar.addView(b);
            tabButtons.add(b);
        }

        View spacer = new View(this);
        spacer.setLayoutParams(new LinearLayout.LayoutParams(1, 0, 1f));
        sidebar.addView(spacer);

        TextView hint = new TextView(this);
        hint.setText("L1 / R1: Switch Tabs\nSTART: Launch Engine");
        hint.setTextColor(InfamousTheme.TEXT_SECONDARY);
        hint.setTextSize(10.5f);
        hint.setPadding(dp(4), 0, 0, dp(8));
        sidebar.addView(hint);

        Button aboutBtn = makeActionButton("ABOUT & LICENSES", InfamousTheme.TEXT_SECONDARY, InfamousTheme.CHIP_OFF);
        aboutBtn.setTextSize(10f);
        aboutBtn.setPadding(dp(8), dp(7), dp(8), dp(7));
        LinearLayout.LayoutParams ablp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        ablp.bottomMargin = dp(8);
        aboutBtn.setLayoutParams(ablp);
        aboutBtn.setOnClickListener(v -> showOpenSourceLicensesDialog());
        sidebar.addView(aboutBtn);

        Button playBtn = new Button(this);
        playBtn.setText("\u26A1 LAUNCH ENGINE");
        playBtn.setTextColor(InfamousTheme.TEXT_DARK);
        playBtn.setTextSize(13.5f);
        playBtn.setLetterSpacing(0.06f);
        playBtn.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        playBtn.setBackground(InfamousTheme.heroActionButton(this, 8));
        playBtn.setPadding(dp(12), dp(12), dp(12), dp(12));
        playBtn.setFocusable(true);
        playBtn.setOnClickListener(v -> launchGame());
        sidebar.addView(playBtn);

        root.addView(sidebar);

        // Glowing electric vertical conduit seam
        View div = new View(this);
        div.setBackgroundColor(0x5533CCFF);
        div.setLayoutParams(new LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(div);

        // ---- Right Content Area ----
        contentScroll = new ScrollView(this);
        contentScroll.setFillViewport(true);
        contentScroll.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        contentPane = new LinearLayout(this);
        contentPane.setOrientation(LinearLayout.VERTICAL);
        contentPane.setPadding(dp(22), dp(16), dp(22), dp(20));
        contentScroll.addView(contentPane);
        root.addView(contentScroll);

        return root;
    }

    private void selectTab(int idx) {
        currentTab = idx;
        for (int i = 0; i < tabButtons.size(); i++) {
            Button b = tabButtons.get(i);
            boolean sel = (i == idx);
            b.setTextColor(sel ? InfamousTheme.HERO_PLASMA : InfamousTheme.TEXT_PRIMARY);
            if (sel) {
                b.setBackground(InfamousTheme.chamferBox(this, InfamousTheme.HERO_BG, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_CYAN, 7));
            } else {
                b.setBackground(InfamousTheme.focusableChamfer(this, 0x00000000, 0x00000000, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 7));
            }
        }
        renderCurrentTab();
        if (contentScroll != null) contentScroll.scrollTo(0, 0);
    }

    private void renderCurrentTab() {
        if (contentPane == null) return;
        contentPane.removeAllViews();
        setupProgressBar = null;
        setupProgressText = null;
        switch (currentTab) {
            case 0: buildPlayTab(); break;
            case 1: buildSetupTab(); break;
            case 2: buildGraphicsTab(); break;
            case 3: buildGpuDriversTab(); break;
            case 4: buildThermalTab(); break;
            case 5: buildControlsTab(); break;
        }
    }

    // ---- TAB 0: PLAY ------------------------------------------------------

    private void buildPlayTab() {
        addSectionHeader("NEW MARAIS  \u00B7  LAUNCH DECK",
                "Tune resolution, frame pacing, Turnip Vulkan drivers, thermals, and touch controls before entering the city.");

        boolean hasEboot = PortConfig.findEbootElf(this, settings) != null;
        boolean hasMod   = PortConfig.hasGameModule(this);
        boolean ready    = hasEboot && hasMod;
        LinearLayout statusCard = addCard(ready ? InfamousTheme.STATUS_OK : InfamousTheme.INFAMOUS_RED);
        TextView stTitle = new TextView(this);
        stTitle.setText(ready ? "\u26A1 CONDUIT LINK: READY TO PLAY"
                : "\u26A0 CONDUIT LINK: FIRST-TIME SETUP REQUIRED");
        stTitle.setTextColor(ready ? InfamousTheme.STATUS_OK : InfamousTheme.INFAMOUS_RED);
        stTitle.setTextSize(12.5f);
        stTitle.setLetterSpacing(0.05f);
        stTitle.setTypeface(Typeface.DEFAULT_BOLD);
        statusCard.addView(stTitle);

        TextView stSub = new TextView(this);
        if (ready) {
            stSub.setText("Game ROM, v1.04 EBOOT.elf, and " + PortConfig.getGameModuleStatus(this) + " verified.");
        } else {
            stSub.setText("Open the SETUP tab to select your own local decrypted ROM folder/.ISO, v1.04 EBOOT.elf, and firmware, "
                    + "then either recompile on-device or import your PC-built libInfamous2Game.so.");
        }
        stSub.setTextColor(InfamousTheme.TEXT_SECONDARY);
        stSub.setTextSize(11.5f);
        stSub.setPadding(0, dp(4), 0, 0);
        statusCard.addView(stSub);

        if (!ready) {
            Button goSetup = makeActionButton("\u26A1 OPEN SETUP WIZARD", InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
            LinearLayout.LayoutParams gslp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            gslp.topMargin = dp(8);
            goSetup.setLayoutParams(gslp);
            goSetup.setOnClickListener(v -> selectTab(1));
            statusCard.addView(goSetup);
        }

        // Active configuration summary card
        LinearLayout sumCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(sumCard, "ACTIVE CONDUIT CONFIGURATION");
        String resLabel = labelForScale(val(PortConfig.KEY_RENDER_SCALE, "1"));
        String fpsVal = val(PortConfig.KEY_FPS_CAP, "40");
        String fpsLabel = "0".equals(fpsVal) ? "Uncapped" : fpsVal + " FPS";
        String presentLabel = "fifo".equals(val(PortConfig.KEY_PRESENT, "fifo")) ? "VSync FIFO" :
                ("immediate".equals(val(PortConfig.KEY_PRESENT, "fifo")) ? "Immediate" : "Mailbox");
        String affLabel = labelForAffinity(val(PortConfig.KEY_HOST_AFFINITY, "noprime"));
        String drvPath = val(PortConfig.KEY_DRIVER_PATH, "");
        String drvName = "System GPU Driver (" + deviceProfile.family.displayName + ")";
        for (PortConfig.DriverInfo d : PortConfig.listDrivers(this)) {
            if (d.soPath.equals(drvPath)) { drvName = d.displayLabel(); break; }
        }
        float maxHz = getMaxRefreshRate();
        String summary = String.format(Locale.US,
                "Device: %s (%s \u00B7 %d GB RAM)  \u00B7  Display: %.0f Hz\n" +
                "GPU: %s\n" +
                "Resolution: %s  \u00B7  Target: %s (%s)  \u00B7  Thermal: %s\n" +
                "Vulkan Driver: %s  \u00B7  Shader Cache: %s",
                Build.MODEL, deviceProfile.socName, deviceProfile.ramGb, maxHz,
                deviceProfile.summaryBadge(),
                resLabel, fpsLabel, presentLabel, affLabel,
                drvName, PortConfig.getShaderCacheSummary(this));
        TextView sumTv = new TextView(this);
        sumTv.setText(summary);
        sumTv.setTextColor(InfamousTheme.TEXT_PRIMARY);
        sumTv.setTextSize(12);
        sumTv.setLineSpacing(dp(3), 1f);
        sumCard.addView(sumTv);

        // Karmic Performance Presets
        LinearLayout presetCard = addCard(InfamousTheme.AMP_GOLD);
        addCardTitle(presetCard, "KARMIC PERFORMANCE PRESETS");
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        addPresetButton(row, "HERO  40 FPS\n120Hz Smooth \u00B7 Cool", "smooth40", InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
        addPresetButton(row, "LOCKED  60 FPS\n540p \u00B7 ADPF \u00B7 Flatline", "perf60", InfamousTheme.AMP_GOLD, InfamousTheme.AMP_BG);
        addPresetButton(row, "GUARDIAN  30 FPS\nCoolest \u00B7 Max Battery", "cool30", InfamousTheme.STATUS_OK, 0xFF0E2A26);
        addPresetButton(row, "INFAMOUS  MAX\n900p \u00B7 High FX \u00B7 All Cores", "max", InfamousTheme.INFAMOUS_RED, InfamousTheme.INFAMOUS_BG);
        presetCard.addView(row);

        Button autoTuneBtn = makeActionButton(
                "\u26A1 AUTO-TUNE FOR MY GPU (" + deviceProfile.gpuRenderer + " \u00B7 " + deviceProfile.tier.displayName + ")",
                InfamousTheme.HERO_PLASMA, InfamousTheme.HERO_BG);
        LinearLayout.LayoutParams atlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        atlp.topMargin = dp(8);
        autoTuneBtn.setLayoutParams(atlp);
        autoTuneBtn.setOnClickListener(v -> {
            String tuned = deviceProfile.applyAutoTune(settings, getMaxRefreshRate());
            PortConfig.saveSettings(this, settings);
            Toast.makeText(this, "Auto-tuned: " + tuned, Toast.LENGTH_LONG).show();
            renderCurrentTab();
        });
        presetCard.addView(autoTuneBtn);

        TextView tdpNote = new TextView(this);
        tdpNote.setText("Tip for 60 FPS on Odin / handhelds: set system performance mode to Performance (disable 30 FPS AutoTDP) so the GPU isn't downclocked.");
        tdpNote.setTextColor(InfamousTheme.TEXT_SECONDARY);
        tdpNote.setTextSize(10.5f);
        tdpNote.setPadding(0, dp(6), 0, 0);
        presetCard.addView(tdpNote);

        // Save Data Backup / Restore Card
        LinearLayout saveCard = addCard(InfamousTheme.STATUS_OK);
        addCardTitle(saveCard, "SAVE DATA PROTECTION  \u00B7  " + PortConfig.getSavesSummary(this));
        LinearLayout saveRow = new LinearLayout(this);
        saveRow.setOrientation(LinearLayout.HORIZONTAL);

        Button bakBtn = new Button(this);
        bakBtn.setAllCaps(false);
        bakBtn.setText("Backup Saves (.zip)");
        bakBtn.setTextColor(InfamousTheme.STATUS_OK);
        bakBtn.setTextSize(12);
        bakBtn.setTypeface(Typeface.DEFAULT_BOLD);
        bakBtn.setBackground(InfamousTheme.focusableChamfer(this, 0xFF0E2A26, InfamousTheme.STATUS_OK, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_PLASMA, 7));
        bakBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        blp.rightMargin = dp(8);
        bakBtn.setLayoutParams(blp);
        bakBtn.setOnClickListener(v -> openSaveBackupPicker());
        saveRow.addView(bakBtn);

        Button rstBtn = new Button(this);
        rstBtn.setAllCaps(false);
        rstBtn.setText("Restore Saves (.zip)");
        rstBtn.setTextColor(InfamousTheme.AMP_GOLD);
        rstBtn.setTextSize(12);
        rstBtn.setTypeface(Typeface.DEFAULT_BOLD);
        rstBtn.setBackground(InfamousTheme.focusableChamfer(this, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 7));
        rstBtn.setPadding(dp(12), dp(9), dp(12), dp(9));
        rstBtn.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        rstBtn.setOnClickListener(v -> openSaveRestorePicker());
        saveRow.addView(rstBtn);
        saveCard.addView(saveRow);

        // Hero Electric Launch CTA
        Button heroPlay = new Button(this);
        heroPlay.setText("\u26A1  LAUNCH NEW MARAIS RECOMP");
        heroPlay.setTextColor(InfamousTheme.TEXT_DARK);
        heroPlay.setTextSize(15);
        heroPlay.setLetterSpacing(0.06f);
        heroPlay.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        heroPlay.setBackground(InfamousTheme.heroActionButton(this, 10));
        heroPlay.setPadding(dp(20), dp(14), dp(20), dp(14));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        heroPlay.setLayoutParams(hlp);
        heroPlay.setOnClickListener(v -> launchGame());
        contentPane.addView(heroPlay);
    }

    private void addPresetButton(LinearLayout parent, String text, String presetId, int accent, int tintBg) {
        Button b = new Button(this);
        b.setAllCaps(false);
        b.setText(text);
        b.setTextColor(InfamousTheme.TEXT_PRIMARY);
        b.setTextSize(11);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(InfamousTheme.focusableChamfer(this, tintBg, accent, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_PLASMA, 7));
        b.setPadding(dp(8), dp(10), dp(8), dp(10));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(6);
        b.setLayoutParams(lp);
        b.setOnClickListener(v -> {
            PortConfig.applyPreset(settings, presetId, deviceProfile);
            PortConfig.saveSettings(this, settings);
            Toast.makeText(this, "Preset active: " + text.replace("\n", " — "), Toast.LENGTH_SHORT).show();
            renderCurrentTab();
        });
        parent.addView(b);
    }

    // ---- TAB 1: SETUP (PS3 ROM + ON-DEVICE RECOMP / PC IMPORT) ------------

    private Button makeActionButton(String label, int borderAndText, int bg) {
        Button b = new Button(this);
        b.setAllCaps(true);
        b.setText(label);
        b.setTextColor(borderAndText);
        b.setTextSize(11f);
        b.setLetterSpacing(0.04f);
        b.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        b.setPadding(dp(12), dp(8), dp(12), dp(8));
        b.setBackground(InfamousTheme.focusableChamfer(this, bg, borderAndText, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 6));
        b.setFocusable(true);
        return b;
    }

    private void buildSetupTab() {
        addSectionHeader("ENGINE SETUP  \u00B7  LOCAL GAME FILES & RECOMPILATION",
                "Unofficial open-source runtime. Ships zero game assets, firmware, or keys\u2014point at your own legally dumped local files.");

        boolean hasRom   = PortConfig.hasRomDisc(this, settings);
        boolean hasEboot = PortConfig.findEbootElf(this, settings) != null;
        boolean hasFw    = PortConfig.hasFirmwareSprx(this);
        boolean hasMod   = PortConfig.hasGameModule(this);
        boolean allFiles = hasAllFilesPermission();
        Ps3RomTools.ExternalKeyStore userKeys = Ps3RomTools.loadUserKeys(PortConfig.getDataDir(this));

        // Status Checklist Card
        LinearLayout stCard = addCard(hasEboot && hasMod ? InfamousTheme.STATUS_OK : InfamousTheme.AMP_GOLD);
        addCardTitle(stCard, "LOCAL FILE CHECKLIST");
        StringBuilder sb = new StringBuilder();
        sb.append(hasRom   ? "\u2705" : "\u26A0").append(" Decrypted Disc / ROM Data: ")
          .append(hasRom ? (val(PortConfig.KEY_VFS_ROOT, "").isEmpty() ? "game/disc/ (Ready)" : val(PortConfig.KEY_VFS_ROOT, "")) : "Not selected yet").append("\n");
        sb.append(hasEboot ? "\u2705" : "\u26A0").append(" v1.04 Decrypted EBOOT.elf: ")
          .append(hasEboot ? "Verified & ready" : "Missing").append("\n");
        sb.append(hasFw    ? "\u2705" : "\u26A0").append(" PS3 Firmware (3 .prx/.sprx): ")
          .append(hasFw ? "Ready (liblv2, libsre, libsysmodule)" : "Missing (import local .prx/.sprx or .PUP)").append("\n");
        sb.append(hasMod   ? "\u2705" : "\u26A0").append(" Compiled Module (libInfamous2Game.so): ")
          .append(PortConfig.getGameModuleStatus(this)).append("\n");
        sb.append(userKeys.isEmpty() ? "\u2139" : "\u2705").append(" External Keyfile (Optional): ")
          .append(userKeys.isEmpty() ? "Not loaded (not needed for decrypted files)" : (userKeys.totalKeyCount() + " user keys loaded"));
        TextView chkTv = new TextView(this);
        chkTv.setText(sb.toString());
        chkTv.setTextColor(InfamousTheme.TEXT_PRIMARY);
        chkTv.setTextSize(11.5f);
        chkTv.setLineSpacing(dp(3), 1f);
        stCard.addView(chkTv);

        RecompManager.BuildProgress bp = RecompManager.readBuildProgress(this);
        if (setupBusy || (bp != null && bp.active)) {
            setupProgressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
            setupProgressBar.setMax(100);
            setupProgressBar.setProgress(setupBusy ? setupProgressPct : bp.percent);
            LinearLayout.LayoutParams pblp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
            pblp.topMargin = dp(10);
            setupProgressBar.setLayoutParams(pblp);
            stCard.addView(setupProgressBar);

            setupProgressText = new TextView(this);
            setupProgressText.setText(setupBusy ? setupProgressMsg
                    : ("On-Device Build [" + bp.stage + " " + bp.percent + "%]: " + bp.detail));
            setupProgressText.setTextColor(InfamousTheme.HERO_PLASMA);
            setupProgressText.setTextSize(11f);
            setupProgressText.setPadding(0, dp(4), 0, 0);
            stCard.addView(setupProgressText);
        }

        if (!allFiles) {
            Button permBtn = makeActionButton("GRANT STORAGE ACCESS (FOR ROM FOLDERS & .ISO)",
                    InfamousTheme.AMP_GOLD, InfamousTheme.AMP_BG);
            LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            plp.topMargin = dp(10);
            permBtn.setLayoutParams(plp);
            permBtn.setOnClickListener(v -> requestAllFilesAccess());
            stCard.addView(permBtn);
        }

        // ---- FAST PATH: PC-BUILT IMPORT (Skip the Wait!) ----
        LinearLayout pcCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(pcCard, "FAST PATH  \u00B7  IMPORT DECRYPTED / PC-BUILT FILES (ZERO KEYS NEEDED)");
        TextView pcDesc = new TextView(this);
        pcDesc.setText("Built libInfamous2Game.so on PC (via android/tools/build_for_android.ps1) or already have decrypted files? "
                + "Import them directly and play in seconds.");
        pcDesc.setTextColor(InfamousTheme.TEXT_SECONDARY);
        pcDesc.setTextSize(11f);
        pcDesc.setPadding(0, 0, 0, dp(8));
        pcCard.addView(pcDesc);

        LinearLayout pcRow = new LinearLayout(this);
        pcRow.setOrientation(LinearLayout.HORIZONTAL);
        Button impModBtn = makeActionButton("IMPORT libInfamous2Game.so", InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
        impModBtn.setOnClickListener(v -> openFilePicker(REQ_IMPORT_MODULE));
        pcRow.addView(impModBtn);

        Button impEbootBtn = makeActionButton("IMPORT EBOOT.elf / .BIN", InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
        LinearLayout.LayoutParams eblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        eblp.leftMargin = dp(8);
        impEbootBtn.setLayoutParams(eblp);
        impEbootBtn.setOnClickListener(v -> openFilePicker(REQ_IMPORT_EBOOT));
        pcRow.addView(impEbootBtn);

        Button pickGameDirBtn = makeActionButton("SELECT game/ FOLDER", InfamousTheme.AMP_GOLD, InfamousTheme.AMP_BG);
        LinearLayout.LayoutParams gdlp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        gdlp.leftMargin = dp(8);
        pickGameDirBtn.setLayoutParams(gdlp);
        pickGameDirBtn.setOnClickListener(v -> openRomStorageBrowser(true));
        pcRow.addView(pickGameDirBtn);
        pcCard.addView(pcRow);

        // ---- ON-DEVICE BUILD PATH: 100% LOCAL FILES ----
        LinearLayout romCard = addCard(InfamousTheme.AMP_GOLD);
        addCardTitle(romCard, "ON-DEVICE BUILD PATH  \u00B7  100% LOCAL FILES (NO NETWORK / NO BUNDLED KEYS)");
        TextView romDesc = new TextView(this);
        romDesc.setText("Import your own decrypted disc folder/.ISO, decrypted v1.04 EBOOT.elf, and 3 firmware .prx modules\u2014"
                + "or optionally load your own ps3_keys.txt to unpack local .PUP / .pkg / SELF files on-device.");
        romDesc.setTextColor(InfamousTheme.TEXT_SECONDARY);
        romDesc.setTextSize(11f);
        romDesc.setPadding(0, 0, 0, dp(8));
        romCard.addView(romDesc);

        LinearLayout s1Row = new LinearLayout(this);
        s1Row.setOrientation(LinearLayout.HORIZONTAL);
        Button pickIsoBtn = makeActionButton("1. PICK ROM FOLDER OR .ISO",
                InfamousTheme.AMP_GOLD, InfamousTheme.AMP_BG);
        pickIsoBtn.setOnClickListener(v -> openRomStorageBrowser(false));
        s1Row.addView(pickIsoBtn);

        Button impFwBtn = makeActionButton("2A. IMPORT FIRMWARE (.prx / .zip / .PUP)",
                InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
        LinearLayout.LayoutParams fblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fblp.leftMargin = dp(8);
        impFwBtn.setLayoutParams(fblp);
        impFwBtn.setOnClickListener(v -> openFilePicker(REQ_IMPORT_FW));
        s1Row.addView(impFwBtn);
        romCard.addView(s1Row);

        LinearLayout s2Row = new LinearLayout(this);
        s2Row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams s2lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        s2lp.topMargin = dp(8);
        s2Row.setLayoutParams(s2lp);

        Button impPkgBtn = makeActionButton("2B. UNPACK LOCAL UPDATE .PKG",
                InfamousTheme.HERO_CYAN, InfamousTheme.HERO_BG);
        impPkgBtn.setOnClickListener(v -> openFilePicker(REQ_IMPORT_PKG));
        s2Row.addView(impPkgBtn);

        Button impKeysBtn = makeActionButton("OPTIONAL: IMPORT ps3_keys.txt",
                InfamousTheme.TEXT_SECONDARY, InfamousTheme.CHIP_OFF);
        LinearLayout.LayoutParams kblp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        kblp.leftMargin = dp(8);
        impKeysBtn.setLayoutParams(kblp);
        impKeysBtn.setOnClickListener(v -> openFilePicker(REQ_IMPORT_KEYS));
        s2Row.addView(impKeysBtn);
        romCard.addView(s2Row);

        LinearLayout s3Row = new LinearLayout(this);
        s3Row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams s3lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        s3lp.topMargin = dp(8);
        s3Row.setLayoutParams(s3lp);

        Button recompBtn = makeActionButton("3. RECOMPILE EBOOT.elf ON THIS DEVICE",
                InfamousTheme.INFAMOUS_RED, InfamousTheme.INFAMOUS_BG);
        recompBtn.setOnClickListener(v -> startOnDeviceRecompile());
        s3Row.addView(recompBtn);

        Button scanBtn = makeActionButton("CHECK / IMPORT FINISHED BUILD",
                InfamousTheme.STATUS_OK, 0x33114422);
        LinearLayout.LayoutParams sclp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sclp.leftMargin = dp(8);
        scanBtn.setLayoutParams(sclp);
        scanBtn.setOnClickListener(v -> {
            if (RecompManager.tryAutoImportBuiltModule(this, settings)) {
                Toast.makeText(this, "Imported libInfamous2Game.so! Ready to play!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } else {
                Toast.makeText(this, "No completed libInfamous2Game.so found yet in /sdcard/NewMarais_Build/ or Downloads.", Toast.LENGTH_LONG).show();
            }
        });
        s3Row.addView(scanBtn);
        romCard.addView(s3Row);

        TextView recompNote = new TextView(this);
        recompNote.setText("Tip: On-device recompilation splits PPU code into low-RAM chunks (~350 MB/worker) and caches "
                + "every compiled file so you can pause/resume anytime. Keep your device plugged in (uses Termux clang+lld).");
        recompNote.setTextColor(InfamousTheme.TEXT_SECONDARY);
        recompNote.setTextSize(10.5f);
        recompNote.setPadding(0, dp(6), 0, 0);
        romCard.addView(recompNote);
    }

    private boolean hasAllFilesPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            return Environment.isExternalStorageManager();
        }
        return true;
    }

    private void requestAllFilesAccess() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            try {
                Intent i = new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName()));
                startActivity(i);
            } catch (Exception e) {
                startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
            }
        }
    }

    private void openFilePicker(int reqCode) {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            startActivityForResult(intent, reqCode);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openRomStorageBrowser(boolean foldersOnly) {
        if (!hasAllFilesPermission()) {
            Toast.makeText(this, "Please grant All Files Access first so the app can read your PS3 ROM folder or .ISO.", Toast.LENGTH_LONG).show();
            requestAllFilesAccess();
            return;
        }
        File start = Environment.getExternalStorageDirectory();
        if (start == null || !start.isDirectory()) start = new File("/sdcard");
        showDirectoryBrowserDialog(start, foldersOnly);
    }

    private void showDirectoryBrowserDialog(File dir, boolean foldersOnly) {
        File[] list = dir.listFiles();
        List<File> items = new ArrayList<>();
        List<String> labels = new ArrayList<>();
        if (dir.getParentFile() != null) {
            items.add(dir.getParentFile());
            labels.add("\u2B06  ..  (Parent Folder)");
        }
        if (list != null) {
            Arrays.sort(list, (a, b) -> {
                if (a.isDirectory() != b.isDirectory()) return a.isDirectory() ? -1 : 1;
                return a.getName().compareToIgnoreCase(b.getName());
            });
            for (File f : list) {
                if (f.getName().startsWith(".")) continue;
                if (f.isDirectory()) {
                    items.add(f);
                    labels.add("\uD83D\uDCC1  " + f.getName() + "/");
                } else if (!foldersOnly && f.getName().toLowerCase(Locale.US).endsWith(".iso")) {
                    items.add(f);
                    labels.add(String.format(Locale.US, "\uD83D\uDCBF  %s (%.1f GB)",
                            f.getName(), f.length() / 1073741824.0));
                }
            }
        }
        AlertDialog.Builder b = new AlertDialog.Builder(this);
        b.setTitle(dir.getAbsolutePath());
        b.setItems(labels.toArray(new String[0]), (d, which) -> {
            File picked = items.get(which);
            if (picked.isDirectory()) {
                showDirectoryBrowserDialog(picked, foldersOnly);
            } else {
                handleSelectedRomFileOrFolder(picked);
            }
        });
        b.setPositiveButton("USE THIS FOLDER", (d, w) -> handleSelectedRomFileOrFolder(dir));
        b.setNegativeButton("CANCEL", null);
        b.show();
    }

    private void handleSelectedRomFileOrFolder(File target) {
        if (setupBusy) {
            Toast.makeText(this, "A setup task is already running...", Toast.LENGTH_SHORT).show();
            return;
        }
        if (target.isDirectory()) {
            try {
                Ps3RomTools.RomInfo info = Ps3RomTools.inspectRomFolder(target);
                detectedRom = info;
                settings.put(PortConfig.KEY_VFS_ROOT, info.path);
                File hdd0 = new File(target, "dev_hdd0");
                File flash = new File(target, "dev_flash");
                if (hdd0.isDirectory()) settings.put("PS3_HDD0_ROOT", hdd0.getAbsolutePath());
                if (flash.isDirectory()) settings.put("PS3_DEV_FLASH", flash.getAbsolutePath());
                PortConfig.saveSettings(this, settings);
                Toast.makeText(this, "Detected " + info.titleName + " (" + info.titleId + " " + info.region + ")!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "Not a recognized supported disc folder: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
            return;
        }
        setupBusy = true;
        updateSetupProgress(1, "Inspecting " + target.getName() + "...");
        renderCurrentTab();
        new Thread(() -> {
            try {
                Ps3RomTools.ExternalKeyStore keys = Ps3RomTools.loadUserKeys(PortConfig.getDataDir(this));
                Ps3RomTools.RomInfo info = Ps3RomTools.inspectIso(target, null, keys);
                if (info.encryptedIso) {
                    throw new Exception("Encrypted ISO detected: place its matching .dkey file next to " + target.getName() + " and try again.");
                }
                detectedRom = info;
                File outDisc = new File(PortConfig.getDataDir(this), "game/disc");
                Ps3RomTools.extractIso(target, null, keys, outDisc, (pct, msg) -> updateSetupProgress(pct, msg));
                settings.put(PortConfig.KEY_VFS_ROOT, outDisc.getAbsolutePath());
                PortConfig.saveSettings(this, settings);
                runOnUiThread(() -> {
                    setupBusy = false;
                    Toast.makeText(this, "Extracted " + info.titleName + " (" + info.titleId + ")! Now import firmware & EBOOT.elf.", Toast.LENGTH_LONG).show();
                    renderCurrentTab();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setupBusy = false;
                    Toast.makeText(this, "ISO setup failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    renderCurrentTab();
                });
            }
        }, "iso-extract").start();
    }

    private void showFirstLaunchDisclaimer() {
        new AlertDialog.Builder(this)
                .setTitle("New Marais Recomp \u2014 Unofficial Engine Notice")
                .setMessage("New Marais Recomp is an independent, unofficial, open-source static recompilation runtime for Android.\n\n"
                        + "\u2022 Not affiliated with or endorsed by Sony Interactive Entertainment or Sucker Punch Productions.\n"
                        + "\u2022 Ships ZERO copyrighted game assets, firmware files, game binaries, or cryptographic keys.\n"
                        + "\u2022 You must supply your own legally dumped local game and firmware files.")
                .setCancelable(false)
                .setPositiveButton("I UNDERSTAND", (d, w) -> PortConfig.setAcceptedDisclaimer(this, true))
                .setNeutralButton("VIEW LICENSES", (d, w) -> {
                    PortConfig.setAcceptedDisclaimer(this, true);
                    showOpenSourceLicensesDialog();
                })
                .show();
    }

    private void showOpenSourceLicensesDialog() {
        String text = "Open-source license file not found.";
        try (java.io.InputStream is = getAssets().open("OPEN_SOURCE_LICENSES.txt");
             java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream()) {
            byte[] buf = new byte[8192];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            text = new String(bos.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        } catch (Exception ignored) {
        }
        ScrollView sv = new ScrollView(this);
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(11.5f);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(dp(18), dp(14), dp(18), dp(14));
        sv.addView(tv);
        new AlertDialog.Builder(this)
                .setTitle("About & Open Source Licenses")
                .setView(sv)
                .setPositiveButton("CLOSE", null)
                .show();
    }

    private void startOnDeviceRecompile() {
        if (setupBusy) return;
        setupBusy = true;
        updateSetupProgress(5, "Unpacking open-source recompilation SDK...");
        renderCurrentTab();
        new Thread(() -> {
            try {
                File script = RecompManager.prepareOnDeviceBuildScript(this, settings);
                runOnUiThread(() -> {
                    setupBusy = false;
                    boolean launched = RecompManager.launchInTermuxOrCopy(this, script);
                    if (launched) {
                        Toast.makeText(this, "Launched on-device build in Termux! Return here when done.", Toast.LENGTH_LONG).show();
                    } else {
                        new AlertDialog.Builder(this)
                                .setTitle("On-Device Recompiler Ready")
                                .setMessage("Build script created & command copied to clipboard!\n\n"
                                        + "1. Install Termux (from F-Droid) if not installed.\n"
                                        + "2. Run 'termux-setup-storage' once if needed.\n"
                                        + "3. Paste and run:\n\n"
                                        + "bash \"" + script.getAbsolutePath() + "\"\n\n"
                                        + "When finished, return to this Launch Deck and libInfamous2Game.so will auto-import!")
                                .setPositiveButton("OK", null)
                                .show();
                    }
                    renderCurrentTab();
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    setupBusy = false;
                    Toast.makeText(this, "Prepare build failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    renderCurrentTab();
                });
            }
        }, "recomp-prep").start();
    }

    private void updateSetupProgress(int pct, String msg) {
        setupProgressPct = pct;
        setupProgressMsg = msg;
        runOnUiThread(() -> {
            if (setupProgressBar != null) setupProgressBar.setProgress(pct);
            if (setupProgressText != null) setupProgressText.setText(pct + "%  \u00B7  " + msg);
        });
    }

    // ---- TAB 2: GRAPHICS & DISPLAY ----------------------------------------

    private void buildGraphicsTab() {
        addSectionHeader("GRAPHICS & FRAME PACING",
                "Fine-tune internal resolution, target frame rate, VSync cadence, and New Marais visual effects.");

        LinearLayout dispCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(dispCard, "DISPLAY & FRAME PACING");
        addChoiceRow(dispCard, "Internal Resolution", PortConfig.KEY_RENDER_SCALE,
                new String[]{"540p (0.75x)", "720p (1.0x)", "900p (1.25x)", "1080p (1.5x)", "1440p (2.0x)"},
                new String[]{"0.75", "1", "1.25", "1.5", "2"});
        addChoiceRow(dispCard, "Target Frame Rate", PortConfig.KEY_FPS_CAP,
                new String[]{"30 FPS", "40 FPS (120Hz)", "45 FPS", "60 FPS", "Uncapped"},
                new String[]{"30", "40", "45", "60", "0"});
        addChoiceRow(dispCard, "Present Mode (VSync)", PortConfig.KEY_PRESENT,
                new String[]{"VSync FIFO (Even Pacing)", "Mailbox (Low Lag)", "Immediate"},
                new String[]{"fifo", "mailbox", "immediate"});
        addChoiceRow(dispCard, "Frame Cap Smoothing", PortConfig.KEY_CAP_SMOOTH,
                new String[]{"On (Smooth Beat)", "Off (Raw)"},
                new String[]{"1", "0"});
        addChoiceRow(dispCard, "Performance HUD Overlay", PortConfig.KEY_HUD,
                new String[]{"Show FPS & Graph", "Hidden"},
                new String[]{"1", "0"});

        LinearLayout qualCard = addCard(InfamousTheme.AMP_GOLD);
        addCardTitle(qualCard, "NEW MARAIS VISUAL QUALITY");
        addChoiceRow(qualCard, "Anti-Aliasing", PortConfig.KEY_AA,
                new String[]{"Off", "FXAA (Fast)", "SMAA 1x"},
                new String[]{"off", "fxaa", "smaa"});
        addSharpenSlider(qualCard);
        addChoiceRow(qualCard, "Sun Shadow Resolution", PortConfig.KEY_SHADOW_RES,
                new String[]{"1x (PS3 Native)", "2x (Crisp)"},
                new String[]{"1", "2"});
        addChoiceRow(qualCard, "Detail Distance (LOD)", PortConfig.KEY_DETAIL_DIST,
                new String[]{"Low", "Normal", "High", "Ultra"},
                new String[]{"low", "normal", "high", "ultra"});
        addChoiceRow(qualCard, "Street Crowd Density", PortConfig.KEY_CROWD_DENSITY,
                new String[]{"25%", "50%", "75%", "100%"},
                new String[]{"25", "50", "75", "100"});
        addChoiceRow(qualCard, "Ambient Occlusion (SSAO)", PortConfig.KEY_SSAO,
                new String[]{"Off (PS3)", "Low", "High"},
                new String[]{"0", "1", "2"});
        addChoiceRow(qualCard, "Soft Shadows", PortConfig.KEY_SOFT_SHADOWS,
                new String[]{"Off (PS3)", "On"},
                new String[]{"0", "2"});
        addChoiceRow(qualCard, "Depth of Field", PortConfig.KEY_DOF,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
        addChoiceRow(qualCard, "Anisotropic Filtering", PortConfig.KEY_ANISO,
                new String[]{"1x", "4x", "8x", "16x"},
                new String[]{"1", "4", "8", "16"});
    }

    private void addSharpenSlider(LinearLayout card) {
        float cur = 0.30f;
        try { cur = Float.parseFloat(val(PortConfig.KEY_SHARPEN, "0.30")); } catch (Exception ignored) {}
        int pct = Math.max(0, Math.min(100, Math.round(cur * 100f)));

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(6), 0, dp(6));

        TextView lbl = new TextView(this);
        lbl.setText(String.format(Locale.US, "CAS Sharpening: %d%%", pct));
        lbl.setTextColor(InfamousTheme.TEXT_PRIMARY);
        lbl.setTextSize(12.5f);
        row.addView(lbl);

        SeekBar sb = styledSeekBar(100, pct);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                lbl.setText(String.format(Locale.US, "CAS Sharpening: %d%%", p));
                if (fromUser) {
                    settings.put(PortConfig.KEY_SHARPEN, String.format(Locale.US, "%.2f", p / 100f));
                    PortConfig.saveSettings(LauncherActivity.this, settings);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(sb);
        card.addView(row);
    }

    // ---- TAB 2: GPU & TURNIP DRIVERS --------------------------------------

    private void buildGpuDriversTab() {
        addSectionHeader("GPU & TURNIP DRIVERS",
                "Switch between System Adreno and custom Mesa Turnip (.zip / .so) Vulkan drivers, or tune RSX Vulkan paths.");

        LinearLayout drvCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(drvCard, "VULKAN DRIVER CORE");

        TextView note = new TextView(this);
        if (deviceProfile.supportsTurnip) {
            note.setText("Detected: " + deviceProfile.summaryBadge() + "\n" +
                    "Import standard AdrenoTools Turnip .zip packages (meta.json + .so) or raw Vulkan .so drivers. " +
                    "Automatic safe fallback restores System Vulkan if a custom driver fails to initialize.");
        } else {
            note.setText("Detected: " + deviceProfile.summaryBadge() + "\n" +
                    "Mesa Turnip drivers are Qualcomm Adreno-only. Stay on the System GPU Driver — " +
                    (deviceProfile.supportsHardwareBc
                            ? "your GPU uses native Vulkan BCn textures."
                            : "automatic software BC1/BC2/BC3 \u2192 RGBA8 texture decoding is enabled for ARM Mali/mobile compatibility."));
        }
        note.setTextColor(InfamousTheme.TEXT_SECONDARY);
        note.setTextSize(11.5f);
        note.setPadding(0, 0, 0, dp(10));
        drvCard.addView(note);

        String activePath = val(PortConfig.KEY_DRIVER_PATH, "");
        List<PortConfig.DriverInfo> drivers = PortConfig.listDrivers(this);
        for (PortConfig.DriverInfo d : drivers) {
            boolean selected = d.soPath.equals(activePath);
            LinearLayout itemRow = new LinearLayout(this);
            itemRow.setOrientation(LinearLayout.HORIZONTAL);
            itemRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(6);
            itemRow.setLayoutParams(rlp);

            Button pick = new Button(this);
            pick.setAllCaps(false);
            pick.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            pick.setText((selected ? "\u26A1 ACTIVE  \u00B7  " : "") + d.displayLabel());
            pick.setTextColor(selected ? InfamousTheme.HERO_PLASMA : InfamousTheme.TEXT_PRIMARY);
            pick.setTextSize(12);
            pick.setTypeface(selected ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            pick.setBackground(selected
                    ? InfamousTheme.chamferBox(this, InfamousTheme.HERO_BG, InfamousTheme.HERO_CYAN, InfamousTheme.HERO_CYAN, 7)
                    : InfamousTheme.focusableChamfer(this, InfamousTheme.CHIP_OFF, InfamousTheme.CARD_BORDER, InfamousTheme.CHIP_FOCUS, InfamousTheme.HERO_CYAN, 7));
            pick.setPadding(dp(12), dp(10), dp(12), dp(10));
            pick.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            pick.setOnClickListener(v -> {
                settings.put(PortConfig.KEY_DRIVER_PATH, d.soPath);
                PortConfig.saveSettings(this, settings);
                Toast.makeText(this, "Driver selected: " + d.name, Toast.LENGTH_SHORT).show();
                renderCurrentTab();
            });
            itemRow.addView(pick);

            if (!d.isSystem()) {
                Button del = new Button(this);
                del.setAllCaps(false);
                del.setText("Remove");
                del.setTextColor(InfamousTheme.INFAMOUS_RED);
                del.setTextSize(11.5f);
                del.setBackground(InfamousTheme.focusableChamfer(this, InfamousTheme.INFAMOUS_BG, InfamousTheme.INFAMOUS_RED, 0xFF471C23, InfamousTheme.INFAMOUS_RED, 7));
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                dlp.leftMargin = dp(6);
                del.setLayoutParams(dlp);
                del.setOnClickListener(v -> {
                    PortConfig.deleteDriver(this, d);
                    settings = PortConfig.loadSettings(this);
                    Toast.makeText(this, "Removed driver: " + d.name, Toast.LENGTH_SHORT).show();
                    renderCurrentTab();
                });
                itemRow.addView(del);
            }
            drvCard.addView(itemRow);
        }

        LinearLayout actionRow = new LinearLayout(this);
        actionRow.setOrientation(LinearLayout.HORIZONTAL);
        actionRow.setPadding(0, dp(6), 0, 0);

        Button importBtn = new Button(this);
        importBtn.setAllCaps(false);
        importBtn.setText("+ Import Turnip Driver (.zip / .so)");
        importBtn.setTextColor(InfamousTheme.TEXT_DARK);
        importBtn.setTextSize(12.5f);
        importBtn.setTypeface(Typeface.DEFAULT_BOLD);
        importBtn.setBackground(InfamousTheme.heroActionButton(this, 7));
        importBtn.setPadding(dp(14), dp(10), dp(14), dp(10));
        LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        ilp.rightMargin = dp(8);
        importBtn.setLayoutParams(ilp);
        importBtn.setOnClickListener(v -> openDriverPicker());
        actionRow.addView(importBtn);

        Button clearCacheBtn = new Button(this);
        clearCacheBtn.setAllCaps(false);
        clearCacheBtn.setText("Clear Shader Cache (" + PortConfig.getShaderCacheSummary(this) + ")");
        clearCacheBtn.setTextColor(InfamousTheme.AMP_GOLD);
        clearCacheBtn.setTextSize(11.5f);
        clearCacheBtn.setBackground(InfamousTheme.focusableChamfer(this, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 7));
        clearCacheBtn.setPadding(dp(12), dp(10), dp(12), dp(10));
        clearCacheBtn.setOnClickListener(v -> {
            PortConfig.clearShaderCache(this);
            Toast.makeText(this, "Shader cache cleared", Toast.LENGTH_SHORT).show();
            renderCurrentTab();
        });
        actionRow.addView(clearCacheBtn);
        drvCard.addView(actionRow);

        LinearLayout gpuCard = addCard(InfamousTheme.AMP_GOLD);
        addCardTitle(gpuCard, "RSX VULKAN HARDWARE PATHS");
        addChoiceRow(gpuCard, "Vulkan Physical Device", PortConfig.KEY_VK_DEVICE,
                new String[]{"Auto", "Device 0", "Device 1"},
                new String[]{"", "0", "1"});
        addChoiceRow(gpuCard, "Framebuffer Fetch (FBF)", PortConfig.KEY_VK_FBF,
                new String[]{"Input Attach (Adreno GMEM)", "Copy (Safe)", "Auto"},
                new String[]{"input", "copy", "auto"});
        addChoiceRow(gpuCard, "Direct Depth Read (ZDirect)", PortConfig.KEY_VK_ZDIRECT,
                new String[]{"Off (Adreno Safe)", "On (Turnip / Desktop)"},
                new String[]{"0", "1"});
        addChoiceRow(gpuCard, "Indirect Draw Merging", PortConfig.KEY_DMERGE,
                new String[]{"On (Fast Multi-Draw)", "Off (Compat)"},
                new String[]{"3", "0"});
    }

    private void openDriverPicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{
            "application/zip", "application/octet-stream", "*/*"
        });
        try {
            startActivityForResult(intent, REQ_IMPORT_DRIVER);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openSaveBackupPicker() {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        intent.putExtra(Intent.EXTRA_TITLE, "newmarais_saves_backup.zip");
        try {
            startActivityForResult(intent, REQ_BACKUP_SAVES);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void openSaveRestorePicker() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("application/zip");
        try {
            startActivityForResult(intent, REQ_RESTORE_SAVES);
        } catch (Exception e) {
            Toast.makeText(this, "No file picker available: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        if (requestCode == REQ_IMPORT_DRIVER) {
            try {
                PortConfig.DriverInfo info = PortConfig.importDriver(this, uri);
                settings.put(PortConfig.KEY_DRIVER_PATH, info.soPath);
                PortConfig.saveSettings(this, settings);
                Toast.makeText(this, "Imported & activated: " + info.displayLabel(), Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "Driver import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_BACKUP_SAVES) {
            try {
                int n = PortConfig.backupSavesToZip(this, uri);
                Toast.makeText(this, "Backed up " + n + " save files!", Toast.LENGTH_LONG).show();
            } catch (Exception e) {
                Toast.makeText(this, "Save backup failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_RESTORE_SAVES) {
            try {
                int n = PortConfig.restoreSavesFromZip(this, uri);
                Toast.makeText(this, "Restored " + n + " save files!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "Save restore failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_MODULE) {
            try {
                File mod = PortConfig.importGameModule(this, uri);
                settings.put(PortConfig.KEY_GAME_MODULE, mod.getAbsolutePath());
                PortConfig.saveSettings(this, settings);
                Toast.makeText(this, "Imported libInfamous2Game.so cleanly! Ready to play.", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "Module import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_EBOOT) {
            try {
                File elf = PortConfig.importEbootElf(this, uri);
                settings.put(PortConfig.KEY_EBOOT_PATH, elf.getAbsolutePath());
                PortConfig.saveSettings(this, settings);
                Toast.makeText(this, "Imported & verified EBOOT.elf!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "EBOOT import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_KEYS) {
            try {
                int count = PortConfig.importExternalKeys(this, uri);
                Toast.makeText(this, "Loaded " + count + " external user keys cleanly!", Toast.LENGTH_LONG).show();
                renderCurrentTab();
            } catch (Exception e) {
                Toast.makeText(this, "Keyfile import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
            }
        } else if (requestCode == REQ_IMPORT_FW) {
            if (setupBusy) return;
            setupBusy = true;
            updateSetupProgress(5, "Importing local firmware...");
            renderCurrentTab();
            new Thread(() -> {
                try {
                    String msg = PortConfig.importLocalFirmware(this, uri, (p, st) -> updateSetupProgress(p, st));
                    runOnUiThread(() -> {
                        setupBusy = false;
                        Toast.makeText(this, msg, Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        setupBusy = false;
                        Toast.makeText(this, "Firmware import failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                    });
                }
            }, "fw-import").start();
        } else if (requestCode == REQ_IMPORT_PKG) {
            if (setupBusy) return;
            setupBusy = true;
            updateSetupProgress(5, "Unpacking local update .pkg...");
            renderCurrentTab();
            final String titleId = detectedRom != null ? detectedRom.titleId : "BCUS98125";
            new Thread(() -> {
                try {
                    int n = PortConfig.importLocalUpdatePkg(this, uri, titleId, (p, st) -> updateSetupProgress(p, st));
                    runOnUiThread(() -> {
                        setupBusy = false;
                        Toast.makeText(this, "Unpacked " + n + " files from local .pkg!", Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        setupBusy = false;
                        Toast.makeText(this, "Local .pkg unpack failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                        renderCurrentTab();
                    });
                }
            }, "pkg-unpack").start();
        }
    }

    // ---- TAB 3: CPU & THERMAL ---------------------------------------------

    private void buildThermalTab() {
        addSectionHeader("CONDUIT POWER & THERMALS",
                "Control Snapdragon Prime-core usage to keep handheld temperatures cool during long New Marais sessions.");

        LinearLayout cpuCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(cpuCard, "CPU THERMAL PROFILE  (LIVE SWITCHABLE MID-GAME)");
        addColoredChoiceRow(cpuCard, "Core Scheduling Profile", val(PortConfig.KEY_HOST_AFFINITY, "noprime"),
                new String[]{"Cool (No Prime: cpu0-5)", "Surge (1 Prime: Main)", "Overdrive (All 8 Cores)"},
                new String[]{"noprime", "oneprime", "0"},
                new int[]{InfamousTheme.HERO_CYAN, InfamousTheme.AMP_GOLD, InfamousTheme.INFAMOUS_RED},
                new int[]{InfamousTheme.HERO_BG, InfamousTheme.AMP_BG, InfamousTheme.INFAMOUS_BG},
                picked -> {
                    settings.put(PortConfig.KEY_HOST_AFFINITY, picked);
                    PortConfig.saveSettings(this, settings);
                    renderCurrentTab();
                });

        addChoiceRow(cpuCard, "SPU Job Worker Threads", PortConfig.KEY_JOB_THREADS,
                new String[]{"Auto", "2", "3", "4", "5", "6"},
                new String[]{"0", "2", "3", "4", "5", "6"});

        TextView guide = new TextView(this);
        guide.setText(
                "\u2022 Cool (No Prime): Runs on the 6 cooler Performance cores (~55-64C CPU, ~48-54C GPU). Ideal with 40 FPS (120Hz) or 30 FPS.\n" +
                "\u2022 Surge (1 Prime): Gives ps3-main one Prime core while keeping SPU workers on cpu0-5 (higher 60 FPS headroom, warmer Prime rail).\n" +
                "\u2022 Overdrive (All 8): Unlocks every core for max uncapped performance (best with Odin fan on Max/Sport).");
        guide.setTextColor(InfamousTheme.TEXT_SECONDARY);
        guide.setTextSize(11.5f);
        guide.setLineSpacing(dp(3), 1f);
        guide.setPadding(0, dp(8), 0, 0);
        cpuCard.addView(guide);
    }

    // ---- TAB 4: CONTROLS & TOUCH ------------------------------------------

    private void buildControlsTab() {
        addSectionHeader("CONTROLS & CONDUIT TOUCH HUD",
                "Adjust on-screen DualShock controls, opacity, and scale. You can also drag-reposition controls live mid-game from the Quick Menu.");

        LinearLayout touchCard = addCard(InfamousTheme.HERO_CYAN);
        addCardTitle(touchCard, "ON-SCREEN TOUCH GAMEPAD");

        addCustomChoiceRow(touchCard, "Touch Overlay Visibility", PortConfig.getTouchMode(this),
                new String[]{"Auto (Hide w/ Gamepad)", "Always Show", "Always Hide"},
                new String[]{"auto", "show", "hide"},
                v -> {
                    PortConfig.setTouchMode(this, v);
                    renderCurrentTab();
                });

        addIntSlider(touchCard, "Touch Control Opacity", PortConfig.getTouchOpacity(this), 20, 100, "%",
                v -> PortConfig.setTouchOpacity(this, v));

        addIntSlider(touchCard, "Touch Control Size", PortConfig.getTouchScale(this), 70, 140, "%",
                v -> PortConfig.setTouchScale(this, v));

        addCustomChoiceRow(touchCard, "Top Bar Auto-Fade (MENU & PAD)", String.valueOf(PortConfig.getPillFadeSeconds(this)),
                new String[]{"Off", "3s", "5s", "10s", "15s"},
                new String[]{"0", "3", "5", "10", "15"},
                v -> {
                    int sec = 5;
                    try { sec = Integer.parseInt(v); } catch (Exception ignored) {}
                    PortConfig.setPillFadeSeconds(this, sec);
                    renderCurrentTab();
                });

        Button resetTouch = new Button(this);
        resetTouch.setAllCaps(false);
        resetTouch.setText("Reset Touch Control Positions & Size");
        resetTouch.setTextColor(InfamousTheme.AMP_GOLD);
        resetTouch.setTextSize(12);
        resetTouch.setBackground(InfamousTheme.focusableChamfer(this, InfamousTheme.AMP_BG, InfamousTheme.AMP_GOLD, 0xFF3E2E14, InfamousTheme.AMP_GOLD, 7));
        resetTouch.setPadding(dp(12), dp(8), dp(12), dp(8));
        resetTouch.setOnClickListener(v -> {
            PortConfig.resetTouchLayout(this);
            Toast.makeText(this, "Touch layout reset to default", Toast.LENGTH_SHORT).show();
            renderCurrentTab();
        });
        touchCard.addView(resetTouch);

        LinearLayout padCard = addCard(InfamousTheme.AMP_GOLD);
        addCardTitle(padCard, "CONTROLLER & PROMPTS");
        addChoiceRow(padCard, "On-Screen Button Icons", PortConfig.KEY_BUTTON_ICONS,
                new String[]{"Auto", "PlayStation", "Xbox", "Switch"},
                new String[]{"auto", "ps3", "xbox", "switch"});
        addChoiceRow(padCard, "Controller Rumble", PortConfig.KEY_RUMBLE,
                new String[]{"On", "Off"},
                new String[]{"1", "0"});
    }

    // ---- UI Builders ------------------------------------------------------

    private void addSectionHeader(String title, String subtitle) {
        TextView t = new TextView(this);
        t.setText(title);
        t.setTextColor(InfamousTheme.TEXT_PRIMARY);
        t.setTextSize(19);
        t.setLetterSpacing(0.06f);
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        contentPane.addView(t);

        View bar = new View(this);
        bar.setBackground(InfamousTheme.createElectricDivider(this));
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(dp(220), dp(2));
        blp.topMargin = dp(4);
        blp.bottomMargin = dp(6);
        bar.setLayoutParams(blp);
        contentPane.addView(bar);

        TextView s = new TextView(this);
        s.setText(subtitle);
        s.setTextColor(InfamousTheme.TEXT_SECONDARY);
        s.setTextSize(12);
        s.setPadding(0, 0, 0, dp(12));
        contentPane.addView(s);
    }

    private LinearLayout addCard(int stripeColor) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(InfamousTheme.chamferBox(this, InfamousTheme.CARD_BG, InfamousTheme.CARD_BORDER, stripeColor, 10));
        card.setPadding(dp(16), dp(12), dp(14), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(12);
        card.setLayoutParams(lp);
        contentPane.addView(card);
        return card;
    }

    private void addCardTitle(LinearLayout card, String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(InfamousTheme.HERO_CYAN);
        t.setTextSize(11.5f);
        t.setLetterSpacing(0.08f);
        t.setTypeface(Typeface.create("sans-serif-condensed", Typeface.BOLD));
        t.setPadding(0, 0, 0, dp(8));
        card.addView(t);
    }

    private void addChoiceRow(LinearLayout card, String label, String key, String[] labels, String[] values) {
        String current = val(key, values[0]);
        addCustomChoiceRow(card, label, current, labels, values, picked -> {
            settings.put(key, picked);
            PortConfig.saveSettings(this, settings);
            renderCurrentTab();
        });
    }

    private interface StringConsumer { void accept(String value); }
    private interface IntConsumer { void accept(int value); }

    private void addCustomChoiceRow(LinearLayout card, String label, String current,
                                    String[] labels, String[] values, StringConsumer onPick) {
        int[] accents = new int[labels.length];
        int[] bgs = new int[labels.length];
        for (int i = 0; i < labels.length; i++) {
            accents[i] = InfamousTheme.HERO_CYAN;
            bgs[i] = InfamousTheme.HERO_BG;
        }
        addColoredChoiceRow(card, label, current, labels, values, accents, bgs, onPick);
    }

    private void addColoredChoiceRow(LinearLayout card, String label, String current,
                                     String[] labels, String[] values, int[] accents, int[] activeBgs,
                                     StringConsumer onPick) {
        LinearLayout wrap = new LinearLayout(this);
        wrap.setOrientation(LinearLayout.VERTICAL);
        wrap.setPadding(0, dp(4), 0, dp(8));

        TextView lbl = new TextView(this);
        lbl.setText(label);
        lbl.setTextColor(InfamousTheme.TEXT_PRIMARY);
        lbl.setTextSize(12.5f);
        lbl.setPadding(0, 0, 0, dp(5));
        wrap.addView(lbl);

        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (int i = 0; i < labels.length; i++) {
            final String v = values[i];
            boolean sel = v.equalsIgnoreCase(current);
            Button chip = new Button(this);
            chip.setAllCaps(false);
            chip.setText(labels[i]);
            chip.setTextSize(11.5f);
            chip.setTextColor(sel ? accents[i] : InfamousTheme.TEXT_PRIMARY);
            chip.setTypeface(sel ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            chip.setBackground(InfamousTheme.focusableChamfer(
                    this,
                    sel ? activeBgs[i] : InfamousTheme.CHIP_OFF,
                    sel ? accents[i] : InfamousTheme.CARD_BORDER,
                    InfamousTheme.CHIP_FOCUS,
                    InfamousTheme.HERO_PLASMA,
                    6));
            chip.setPadding(dp(8), dp(7), dp(8), dp(7));
            chip.setMinHeight(0);
            chip.setMinimumHeight(0);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
            if (i + 1 < labels.length) lp.rightMargin = dp(6);
            chip.setLayoutParams(lp);
            chip.setOnClickListener(view -> onPick.accept(v));
            row.addView(chip);
        }
        wrap.addView(row);
        card.addView(wrap);
    }

    private SeekBar styledSeekBar(int max, int progress) {
        SeekBar sb = new SeekBar(this);
        sb.setMax(max);
        sb.setProgress(progress);
        sb.setProgressTintList(ColorStateList.valueOf(InfamousTheme.HERO_CYAN));
        sb.setThumbTintList(ColorStateList.valueOf(InfamousTheme.HERO_PLASMA));
        sb.setProgressBackgroundTintList(ColorStateList.valueOf(InfamousTheme.CARD_BORDER));
        return sb;
    }

    private void addIntSlider(LinearLayout card, String label, int current, int min, int max, String suffix, IntConsumer onChange) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(0, dp(4), 0, dp(8));

        TextView lbl = new TextView(this);
        lbl.setText(label + ": " + current + suffix);
        lbl.setTextColor(InfamousTheme.TEXT_PRIMARY);
        lbl.setTextSize(12.5f);
        row.addView(lbl);

        SeekBar sb = styledSeekBar(max - min, Math.max(0, Math.min(max - min, current - min)));
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar seekBar, int p, boolean fromUser) {
                int val = min + p;
                lbl.setText(label + ": " + val + suffix);
                if (fromUser) onChange.accept(val);
            }
            @Override public void onStartTrackingTouch(SeekBar seekBar) {}
            @Override public void onStopTrackingTouch(SeekBar seekBar) {}
        });
        row.addView(sb);
        card.addView(row);
    }

    private String val(String key, String def) {
        String v = settings.get(key);
        return v != null ? v : def;
    }

    @SuppressWarnings("deprecation")
    private float getMaxRefreshRate() {
        float max = 60f;
        try {
            Display d = (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
                    ? getDisplay() : getWindowManager().getDefaultDisplay();
            if (d != null) {
                for (Display.Mode m : d.getSupportedModes()) {
                    if (m.getRefreshRate() > max) max = m.getRefreshRate();
                }
            }
        } catch (Exception ignored) {}
        return max;
    }

    private String labelForScale(String s) {
        if ("0.75".equals(s)) return "540p (0.75x)";
        if ("1.25".equals(s)) return "900p (1.25x)";
        if ("1.5".equals(s))  return "1080p (1.5x)";
        if ("2".equals(s))    return "1440p (2.0x)";
        return "720p (1.0x)";
    }

    private String labelForAffinity(String a) {
        if ("noprime".equals(a)) return "Cool (No Prime)";
        if ("oneprime".equals(a)) return "Surge (1 Prime)";
        return "Overdrive (All 8)";
    }

    private void launchGame() {
        if (!PortConfig.isFullyReadyToPlay(this, settings)) {
            Toast.makeText(this, "Complete Setup first (PS3 ROM + libInfamous2Game.so required).", Toast.LENGTH_LONG).show();
            selectTab(1);
            return;
        }
        PortConfig.saveSettings(this, settings);
        Intent intent = new Intent(this, Infamous2Activity.class);
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        startActivity(intent);
        finish();
    }
}
