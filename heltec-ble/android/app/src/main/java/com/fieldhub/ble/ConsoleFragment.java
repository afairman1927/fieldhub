package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.view.inputmethod.EditorInfo;
import android.widget.*;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Categorized FIELDHUB Tools & Live Console mirroring the Heltec SSD1306 OLED carousel:
 * - Animated right-to-left icon+label category deck: WarDriver, WiFi, Bluetooth, Portals, MACs, Macros
 * - Conflict-free /portals/ HTML manager + phone-to-Heltec HTML uploader
 * - Local Heltec OUI/Model lookup, custom MAC definition, GitHub OUI CSV importer,
 *   and Protected IoT Sensor MAC guardrail toggles
 * - Live Marauder CLI console and raw command input bar
 */
public class ConsoleFragment extends Fragment implements FieldhubBleManager.Listener {

    private static final String[] CAT_IDS = {
            "wardriver", "wifi", "bluetooth", "portals", "macs", "macros", "canbus"
    };
    private static final String[] CAT_LABELS = {
            "WarDriver", "WiFi", "Bluetooth", "Portals", "MACs", "Macros", "CANBus"
    };
    private static final String[] CAT_ICONS = {
            "wardriver", "wifi", "bluetooth", "portal", "mac", "macro", "canbus"
    };

    private static final String[] WIFI_CMDS = {
            "scanall", "scanap", "sniffbeacon", "sniffprobe", "sniffpmkid", "sniffraw",
            "sniffpinescan", "sniffmultissid", "mactrack", "packetcount", "recon wifi"
    };
    private static final String[] BT_CMDS = {
            "sniffbt -t flock", "sniffbt -t airtag", "sniffbt -t flipper",
            "sniffbt -t meta", "sniffbt -t ibeacon", "sniffbt",
            "sniffskim", "remoteid scan", "recon ble"
    };
    private static final String[] INFO_CMDS = {
            "list -a", "list -c", "list -s", "list -b", "list -i", "list -t", "list -f",
            "remoteid list", "recon status", "csimotion status", "info", "help"
    };

    private FieldhubBleManager ble;
    private String activeCatId = "wardriver";

    // Category carousel & animated deck container
    private LinearLayout catCarouselRow;
    private final List<LinearLayout> catPills = new ArrayList<>();
    private FrameLayout deckContainer;

    // Live Haptic Foxhunt bar & Target-only console filter banner
    private LinearLayout foxBar;
    private TextView tvFoxTitle;
    private ProgressBar pbFoxRssi;
    private boolean foxHapticOn = true;
    private long lastFoxBuzzMs = 0;

    private LinearLayout filterBanner;
    private TextView tvFilterLabel;
    private String consoleFilterToken = "";
    private String lastRawConsoleText = "";
    private MaterialButton btnResults;

    // Shared console views
    private TextView tvLog;
    private ScrollView consoleScroll;
    private EditText etCmd;
    private boolean autoScroll = true;

    // Cached live state for reactive category panels
    private FieldhubModels.DeviceStatus latestStatus = new FieldhubModels.DeviceStatus();
    private FieldhubModels.LoggingState latestLogging = new FieldhubModels.LoggingState();
    private FieldhubModels.PhoneGpsState latestPhoneGps = new FieldhubModels.PhoneGpsState();
    private FieldhubModels.PortalState latestPortals = new FieldhubModels.PortalState();
    private FieldhubModels.TargetInventory latestTargets = new FieldhubModels.TargetInventory();
    private FieldhubModels.ScanResults latestScanResults = new FieldhubModels.ScanResults();
    private FieldhubModels.FoxHuntState latestFoxHunt = new FieldhubModels.FoxHuntState();
    private FieldhubModels.CanState latestCan = new FieldhubModels.CanState();
    private List<FieldhubModels.MacroSlot> latestMacros = new ArrayList<>();
    private FieldhubModels.OuiLookupResult lastOuiLookup = null;

    // Dynamic subviews inside active deck (rebuilt on category change or updated in-place)
    private TextView tvWardriveBanner;
    private MaterialButton btnWardriveToggle;
    private LinearLayout chChartBox;
    private TextView tvBtTimer;
    private TextView tvPortalStatus;
    private EditText etPortalAp;
    private MaterialButton btnPortalToggle;
    private LinearLayout portalListBox;
    private TextView tvOuiSummary;
    private TextView tvOuiResult;
    private LinearLayout macListBox;
    private LinearLayout macroListBox;
    private TextView tvCanStatus;
    private TextView tvCanObd;
    private LinearLayout canIdsBox;
    private TextView tvCanPage;
    private int canPageIdx = 0;

    private ActivityResultLauncher<String[]> portalHtmlPicker;
    private ActivityResultLauncher<String[]> ouiCsvPicker;

    public String getActiveCategoryId() {
        return activeCatId;
    }

    /** Called by MainActivity when the Heltec PRG button navigates to a console-hosted category. */
    public void selectCategoryFromBoard(String catId) {
        if (catId == null) return;
        for (String id : CAT_IDS) {
            if (id.equals(catId)) {
                if (!id.equals(activeCatId)) {
                    switchCategory(id, false);
                }
                return;
            }
        }
    }

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        portalHtmlPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handlePortalHtmlPicked);
        ouiCsvPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handleOuiCsvPicked);
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(8), dp(6), dp(8), dp(6));

        // 1. Category Icon+Word Carousel Strip (mirrors Heltec OLED categories)
        HorizontalScrollView catScroll = new HorizontalScrollView(ctx);
        catScroll.setHorizontalScrollBarEnabled(false);
        catCarouselRow = new LinearLayout(ctx);
        catCarouselRow.setOrientation(LinearLayout.HORIZONTAL);
        catPills.clear();
        for (int i = 0; i < CAT_IDS.length; i++) {
            final String id = CAT_IDS[i];
            LinearLayout pill = makeCategoryPill(ctx, CAT_LABELS[i], CAT_ICONS[i]);
            pill.setOnClickListener(v -> switchCategory(id, true));
            catPills.add(pill);
            catCarouselRow.addView(pill);
        }
        catScroll.addView(catCarouselRow);
        LinearLayout.LayoutParams catLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        catLp.bottomMargin = dp(6);
        root.addView(catScroll, catLp);

        // 2. Animated Category Panel Deck (slides right-to-left on switch)
        deckContainer = new FrameLayout(ctx);
        deckContainer.setClipChildren(true);
        deckContainer.setClipToPadding(true);
        LinearLayout.LayoutParams deckLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        deckLp.bottomMargin = dp(5);
        root.addView(deckContainer, deckLp);

        // 2b. Live Haptic Geiger-Counter Foxhunt Bar (auto-shown while Foxhunt runs)
        foxBar = new LinearLayout(ctx);
        foxBar.setOrientation(LinearLayout.VERTICAL);
        foxBar.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface_alt));
        foxBar.setPadding(dp(8), dp(5), dp(8), dp(5));
        foxBar.setVisibility(View.GONE);
        LinearLayout foxTop = new LinearLayout(ctx);
        foxTop.setOrientation(LinearLayout.HORIZONTAL);
        foxTop.setGravity(Gravity.CENTER_VERTICAL);
        tvFoxTitle = new TextView(ctx);
        tvFoxTitle.setTextSize(11.5f);
        tvFoxTitle.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvFoxTitle.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
        foxTop.addView(tvFoxTitle, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        CheckBox cbHaptic = new CheckBox(ctx);
        cbHaptic.setText("Haptic");
        cbHaptic.setChecked(true);
        cbHaptic.setTextSize(10.5f);
        cbHaptic.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        cbHaptic.setOnCheckedChangeListener((b, ch) -> foxHapticOn = ch);
        foxTop.addView(cbHaptic);
        foxBar.addView(foxTop);
        pbFoxRssi = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        pbFoxRssi.setMax(100);
        foxBar.addView(pbFoxRssi, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(8)));
        LinearLayout.LayoutParams foxLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        foxLp.bottomMargin = dp(4);
        root.addView(foxBar, foxLp);

        // 2c. Focused Target-Only Console Filter Banner
        filterBanner = new LinearLayout(ctx);
        filterBanner.setOrientation(LinearLayout.HORIZONTAL);
        filterBanner.setGravity(Gravity.CENTER_VERTICAL);
        filterBanner.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_primary_dark));
        filterBanner.setPadding(dp(8), dp(3), dp(6), dp(3));
        filterBanner.setVisibility(View.GONE);
        tvFilterLabel = new TextView(ctx);
        tvFilterLabel.setTextSize(11);
        tvFilterLabel.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvFilterLabel.setTextColor(0xFFFFFFFF);
        filterBanner.addView(tvFilterLabel, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        MaterialButton btnClearFlt = smallBtn(ctx, "Show All", R.color.fh_surface_alt);
        btnClearFlt.setOnClickListener(v -> applyConsoleFilter("", ""));
        filterBanner.addView(btnClearFlt);
        LinearLayout.LayoutParams fltLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fltLp.bottomMargin = dp(4);
        root.addView(filterBanner, fltLp);

        // 3. Compact Scrollable Console Toolbar (Results, Help, Profiles, Tools, Clear, Copy, Scroll)
        HorizontalScrollView barScroll = new HorizontalScrollView(ctx);
        barScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout bar = new LinearLayout(ctx);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(0, dp(2), 0, dp(3));

        btnResults = smallBtn(ctx, "Results", R.color.fh_green);
        btnResults.setOnClickListener(v -> {
            if (ble.isLinked()) ble.sendControl("fh results");
            ScanResultsDialog.show(requireContext(), ble, latestScanResults, this::applyConsoleFilter);
        });
        bar.addView(btnResults);

        MaterialButton btnHelp = smallBtn(ctx, "Help", R.color.fh_amber);
        btnHelp.setOnClickListener(v -> CliHelpDialog.show(requireContext(), tpl -> {
            if (etCmd != null) {
                etCmd.setText(tpl);
                etCmd.setSelection(tpl.length());
                etCmd.requestFocus();
            }
        }));
        bar.addView(btnHelp);

        MaterialButton btnProfiles = smallBtn(ctx, "Profiles", R.color.fh_primary);
        btnProfiles.setOnClickListener(v -> FieldProfilesManager.showPicker(
                requireContext(), ble, (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null));
        bar.addView(btnProfiles);

        MaterialButton btnTools = smallBtn(ctx, "Tools", R.color.fh_primary_dark);
        btnTools.setOnClickListener(v -> showToolsMenu());
        bar.addView(btnTools);

        MaterialButton btnClear = smallBtn(ctx, "Clear", R.color.fh_surface_alt);
        btnClear.setOnClickListener(v -> ble.clearConsole());
        bar.addView(btnClear);

        MaterialButton btnCopy = smallBtn(ctx, "Copy", R.color.fh_surface_alt);
        btnCopy.setOnClickListener(v -> {
            ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
            if (cm != null) {
                cm.setPrimaryClip(ClipData.newPlainText("FIELDHUB Log", ble.getConsoleText()));
                Toast.makeText(ctx, "Console copied", Toast.LENGTH_SHORT).show();
            }
        });
        bar.addView(btnCopy);

        CheckBox cbAuto = new CheckBox(ctx);
        cbAuto.setText("Scroll");
        cbAuto.setChecked(true);
        cbAuto.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        cbAuto.setTextSize(11);
        cbAuto.setOnCheckedChangeListener((b, checked) -> autoScroll = checked);
        bar.addView(cbAuto);
        barScroll.addView(bar);
        root.addView(barScroll);

        // 4. Live ProFont OLED Terminal Console
        consoleScroll = new ScrollView(ctx);
        consoleScroll.setBackgroundResource(R.drawable.bg_oled_screen);
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f);
        scrollLp.bottomMargin = dp(6);
        consoleScroll.setLayoutParams(scrollLp);

        tvLog = new TextView(ctx);
        tvLog.setTypeface(OledFonts.profont(ctx));
        tvLog.setTextSize(11.5f);
        tvLog.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tvLog.setPadding(dp(8), dp(6), dp(8), dp(6));
        tvLog.setTextIsSelectable(true);
        consoleScroll.addView(tvLog);
        root.addView(consoleScroll);

        // 5. Command Input Row
        LinearLayout inputRow = new LinearLayout(ctx);
        inputRow.setOrientation(LinearLayout.HORIZONTAL);

        etCmd = new EditText(ctx);
        etCmd.setHint("Marauder or fh command (tap Help for syntax)");
        etCmd.setTypeface(OledFonts.profont(ctx));
        etCmd.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        etCmd.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etCmd.setBackgroundResource(R.drawable.bg_oled_badge);
        etCmd.setPadding(dp(10), dp(7), dp(10), dp(7));
        etCmd.setSingleLine(true);
        etCmd.setTextSize(13);
        etCmd.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etCmd.setImeOptions(EditorInfo.IME_ACTION_SEND);
        etCmd.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                sendInput();
                return true;
            }
            return false;
        });
        LinearLayout.LayoutParams cmdLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        cmdLp.rightMargin = dp(4);
        inputRow.addView(etCmd, cmdLp);

        MaterialButton btnSend = smallBtn(ctx, "Send", R.color.fh_primary);
        btnSend.setOnClickListener(v -> sendInput());
        inputRow.addView(btnSend);
        root.addView(inputRow);

        switchCategory(activeCatId, false);
        return root;
    }

    private LinearLayout makeCategoryPill(Context ctx, String label, String iconId) {
        LinearLayout pill = new LinearLayout(ctx);
        pill.setOrientation(LinearLayout.VERTICAL);
        pill.setGravity(Gravity.CENTER_HORIZONTAL);
        pill.setPadding(dp(10), dp(6), dp(10), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(74), ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(5);
        pill.setLayoutParams(lp);

        ImageView iv = new ImageView(ctx);
        iv.setImageResource(OledIconMapper.resolve(iconId));
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(20), dp(20)));
        pill.addView(iv);

        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextSize(10.5f);
        tv.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tv.setSingleLine(true);
        tv.setGravity(Gravity.CENTER);
        tv.setPadding(0, dp(2), 0, 0);
        pill.addView(tv);

        return pill;
    }

    private void updateCategoryPillStyles() {
        if (getContext() == null) return;
        Context ctx = getContext();
        for (int i = 0; i < catPills.size() && i < CAT_IDS.length; i++) {
            boolean active = CAT_IDS[i].equals(activeCatId);
            LinearLayout pill = catPills.get(i);
            pill.setBackgroundResource(active ? R.drawable.bg_oled_badge : R.drawable.bg_oled_panel);
            ImageView iv = (ImageView) pill.getChildAt(0);
            TextView tv = (TextView) pill.getChildAt(1);
            int fg = ContextCompat.getColor(ctx, active ? R.color.fh_oled_glow : R.color.fh_text_muted);
            iv.setColorFilter(fg);
            tv.setTextColor(fg);
        }
    }

    private void switchCategory(String catId, boolean syncToHeltec) {
        activeCatId = catId;
        updateCategoryPillStyles();
        if (deckContainer == null || getContext() == null) return;

        // Clear panel refs before building fresh panel
        tvWardriveBanner = null;
        btnWardriveToggle = null;
        chChartBox = null;
        tvBtTimer = null;
        tvPortalStatus = null;
        etPortalAp = null;
        btnPortalToggle = null;
        portalListBox = null;
        tvOuiSummary = null;
        tvOuiResult = null;
        macListBox = null;
        macroListBox = null;
        tvCanStatus = null;
        tvCanObd = null;
        canIdsBox = null;
        tvCanPage = null;

        Context ctx = getContext();
        View panel;
        switch (catId) {
            case "wifi":      panel = buildWifiPanel(ctx); break;
            case "bluetooth": panel = buildBluetoothPanel(ctx); break;
            case "portals":   panel = buildPortalsPanel(ctx); break;
            case "macs":      panel = buildMacsPanel(ctx); break;
            case "macros":    panel = buildMacrosPanel(ctx); break;
            case "canbus":    panel = buildCanBusPanel(ctx); break;
            default:          panel = buildWarDriverPanel(ctx); break;
        }

        deckContainer.removeAllViews();
        deckContainer.addView(panel, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        // Right-to-left slide transition matching the Heltec OLED animation
        float startX = Math.max(220f, deckContainer.getWidth() * 0.55f);
        panel.setTranslationX(startX);
        panel.setAlpha(0.25f);
        panel.animate()
                .translationX(0f)
                .alpha(1f)
                .setDuration(190)
                .setInterpolator(new DecelerateInterpolator(2.0f))
                .start();

        if (syncToHeltec) {
            if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).syncBoardFromLocalCategory(catId);
            }
            if (ble.isLinked()) {
                ble.sendUiNav(catId, -1);
                if ("portals".equals(catId)) ble.sendControl("fh portals");
                else if ("macs".equals(catId)) ble.sendControl("fh targets");
                else if ("macros".equals(catId)) ble.sendControl("fh macros");
                else if ("canbus".equals(catId)) ble.sendControl("fh can status");
            }
        }
    }

    // ---------- Category 1: WarDriver ----------
    private View buildWarDriverPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);

        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        btnWardriveToggle = smallBtn(ctx, "Start Wardrive (Phone GPS)", R.color.fh_green);
        btnWardriveToggle.setOnClickListener(v -> {
            if (latestLogging.wardriveActive) {
                ble.stopAllScans();
            } else if (getActivity() instanceof MainActivity) {
                ((MainActivity) getActivity()).requestLocationAndStartWardrive();
            } else {
                ble.startPhoneWardrive();
            }
        });
        top.addView(btnWardriveToggle);

        tvWardriveBanner = new TextView(ctx);
        tvWardriveBanner.setTextSize(11);
        tvWardriveBanner.setTypeface(OledFonts.profont(ctx));
        tvWardriveBanner.setPadding(dp(6), dp(2), 0, dp(2));
        top.addView(tvWardriveBanner, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.addView(top);

        String[] wdQuick = {"scanall", "sniffbeacon", "sniffprobe", "list -a", "list -c"};
        card.addView(makeChipRow(ctx, "Quick", wdQuick, R.color.fh_primary));

        updateWardriveBanner();
        return card;
    }

    // ---------- Category 2: WiFi ----------
    private View buildWifiPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);
        card.addView(makeChipRow(ctx, "Wi-Fi", WIFI_CMDS, R.color.fh_primary));
        card.addView(makeChipRow(ctx, "Lists", INFO_CMDS, R.color.fh_surface_alt));

        // 2.4 GHz Channel Congestion 13-bar chart (Ch 1-13)
        TextView tvChHdr = new TextView(ctx);
        tvChHdr.setText("2.4 GHz Channel Congestion (Ch 1–13)");
        tvChHdr.setTextSize(10);
        tvChHdr.setTypeface(OledFonts.profont(ctx));
        tvChHdr.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tvChHdr.setPadding(0, dp(3), 0, dp(2));
        card.addView(tvChHdr);

        chChartBox = new LinearLayout(ctx);
        chChartBox.setOrientation(LinearLayout.HORIZONTAL);
        chChartBox.setGravity(Gravity.BOTTOM);
        chChartBox.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        chChartBox.setPadding(dp(4), dp(4), dp(4), dp(3));
        card.addView(chChartBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)));
        renderChannelChart();

        HorizontalScrollView mScroll = new HorizontalScrollView(ctx);
        mScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout macroStrip = new LinearLayout(ctx);
        macroStrip.setOrientation(LinearLayout.HORIZONTAL);
        macroStrip.setPadding(0, dp(4), 0, 0);
        MaterialButton mPcap = smallBtn(ctx, "PCAP Viewer", R.color.fh_primary);
        mPcap.setOnClickListener(v -> showPcapPickerDialog());
        MaterialButton mRecon = smallBtn(ctx, "Macro: Quick Recon", R.color.fh_green);
        mRecon.setOnClickListener(v -> ble.sendControl("fh macro_run 0"));
        MaterialButton mProbe = smallBtn(ctx, "Macro: Probe Sniff", R.color.fh_green);
        mProbe.setOnClickListener(v -> ble.sendControl("fh macro_run 2"));
        MaterialButton mCsi = smallBtn(ctx, "CSI Motion", R.color.fh_surface_alt);
        mCsi.setOnClickListener(v -> showCsiMotionDialog());
        macroStrip.addView(mPcap);
        macroStrip.addView(mRecon);
        macroStrip.addView(mProbe);
        macroStrip.addView(mCsi);
        mScroll.addView(macroStrip);
        card.addView(mScroll);
        return card;
    }

    private void renderChannelChart() {
        if (chChartBox == null || getContext() == null) return;
        Context ctx = getContext();
        int[] hist = latestStatus.chHist;
        int maxVal = 1;
        for (int v : hist) if (v > maxVal) maxVal = v;

        chChartBox.removeAllViews();
        for (int c = 0; c < 13; c++) {
            int val = hist[c];
            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f);
            clp.leftMargin = dp(1);
            clp.rightMargin = dp(1);
            col.setLayoutParams(clp);

            int barH = val == 0 ? dp(2) : Math.max(dp(4), Math.round((dp(22) * (float) val) / maxVal));
            View bar = new View(ctx);
            int barCol = val == 0 ? R.color.fh_surface_alt
                    : (val >= 5 ? R.color.fh_red : (val >= 3 ? R.color.fh_amber : R.color.fh_primary));
            bar.setBackgroundColor(ContextCompat.getColor(ctx, barCol));
            col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, barH));

            TextView lbl = new TextView(ctx);
            lbl.setText(String.valueOf(c + 1));
            lbl.setTextSize(8.5f);
            lbl.setGravity(Gravity.CENTER);
            lbl.setTextColor(ContextCompat.getColor(ctx, val > 0 ? R.color.fh_text : R.color.fh_text_muted));
            col.addView(lbl);

            chChartBox.addView(col);
        }
    }

    // ---------- Category 3: Bluetooth ----------
    private View buildBluetoothPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);
        card.addView(makeChipRow(ctx, "BT/Flock", BT_CMDS, R.color.fh_amber));

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(4), 0, 0);

        tvBtTimer = new TextView(ctx);
        tvBtTimer.setText(formatBtTimerLabel(latestStatus.btTimer));
        tvBtTimer.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
        tvBtTimer.setTextSize(11.5f);
        tvBtTimer.setTypeface(null, Typeface.BOLD);
        tvBtTimer.setPadding(0, dp(4), dp(8), dp(4));
        tvBtTimer.setOnClickListener(v -> showBtTimerPicker());
        row.addView(tvBtTimer);

        MaterialButton mWifiBt = smallBtn(ctx, "Sniff All BT (Live)", R.color.fh_primary);
        mWifiBt.setOnClickListener(v -> ble.sendCliCommand("sniffbt", true));
        MaterialButton mFlockTest = smallBtn(ctx, "Test Flock Alarm", R.color.fh_red);
        mFlockTest.setOnClickListener(v -> ble.sendControl("fh flock_test"));
        MaterialButton mFlockHold = smallBtn(ctx, "Hold: 10s", R.color.fh_amber);
        mFlockHold.setOnClickListener(v -> {
            final int[] opts = {5, 10, 15, 20, 30};
            String[] labels = {"5s auto-clear", "10s auto-clear (Default)", "15s auto-clear", "20s auto-clear", "30s auto-clear"};
            new AlertDialog.Builder(ctx)
                    .setTitle("Flock / LPRD Auto-Clear Window")
                    .setItems(labels, (d, which) -> {
                        int sec = opts[which];
                        mFlockHold.setText("Hold: " + sec + "s");
                        ble.sendControl("fh flock_hold " + sec);
                    })
                    .show();
        });
        MaterialButton mSweep = smallBtn(ctx, "Macro: Flock+Tag", R.color.fh_green);
        mSweep.setOnClickListener(v -> ble.sendControl("fh macro_run 3"));
        MaterialButton mRid = smallBtn(ctx, "RemoteID", R.color.fh_surface_alt);
        mRid.setOnClickListener(v -> showRemoteIdDialog());
        row.addView(mWifiBt);
        row.addView(mFlockTest);
        row.addView(mFlockHold);
        row.addView(mSweep);
        row.addView(mRid);
        hsv.addView(row);
        card.addView(hsv);
        return card;
    }

    private String formatBtTimerLabel(int sec) {
        if (sec == 0) return "BT Mode: Live BLE (Untimed)";
        return "BT Auto-Stop: " + sec + "s (Live BLE)";
    }

    // ---------- Category 4: Portals (/portals/ HTML Manager) ----------
    private View buildPortalsPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);

        tvPortalStatus = new TextView(ctx);
        tvPortalStatus.setTextSize(11.5f);
        tvPortalStatus.setTypeface(null, Typeface.BOLD);
        card.addView(tvPortalStatus);

        LinearLayout apRow = new LinearLayout(ctx);
        apRow.setOrientation(LinearLayout.HORIZONTAL);
        apRow.setGravity(Gravity.CENTER_VERTICAL);
        apRow.setPadding(0, dp(4), 0, dp(4));

        etPortalAp = new EditText(ctx);
        etPortalAp.setHint("Lab Portal SSID");
        etPortalAp.setText(latestPortals.ap);
        etPortalAp.setSingleLine(true);
        etPortalAp.setTextSize(12);
        etPortalAp.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        etPortalAp.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etPortalAp.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        etPortalAp.setPadding(dp(8), dp(5), dp(8), dp(5));
        apRow.addView(etPortalAp, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton btnSetAp = smallBtn(ctx, "Set AP", R.color.fh_surface_alt);
        btnSetAp.setOnClickListener(v -> {
            String ap = etPortalAp.getText().toString().trim();
            if (!ap.isEmpty()) ble.sendControl("fh portal_ap " + ap);
        });
        apRow.addView(btnSetAp);

        btnPortalToggle = smallBtn(ctx, "Start Portal", R.color.fh_green);
        btnPortalToggle.setOnClickListener(v -> {
            if (latestPortals.running) {
                ble.sendControl("fh portal_stop");
            } else {
                String ap = etPortalAp.getText().toString().trim();
                ble.sendControl(ap.isEmpty() ? "fh portal_start" : ("fh portal_start " + ap));
            }
        });
        apRow.addView(btnPortalToggle);
        card.addView(apRow);

        LinearLayout tools = new LinearLayout(ctx);
        tools.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnUpload = smallBtn(ctx, "Upload .html to /portals/", R.color.fh_primary);
        btnUpload.setOnClickListener(v -> portalHtmlPicker.launch(new String[]{"text/html", "text/*", "*/*"}));
        MaterialButton btnRefresh = smallBtn(ctx, "Refresh", R.color.fh_surface_alt);
        btnRefresh.setOnClickListener(v -> ble.sendControl("fh portals"));
        tools.addView(btnUpload);
        tools.addView(btnRefresh);
        card.addView(tools);

        ScrollView sv = new ScrollView(ctx);
        portalListBox = new LinearLayout(ctx);
        portalListBox.setOrientation(LinearLayout.VERTICAL);
        portalListBox.setPadding(0, dp(4), 0, 0);
        sv.addView(portalListBox);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(105)));

        renderPortalsPanel();
        return card;
    }

    private void renderPortalsPanel() {
        if (tvPortalStatus == null || portalListBox == null || getContext() == null) return;
        Context ctx = getContext();
        if (latestPortals.running) {
            tvPortalStatus.setText("PORTAL LIVE · SSID: " + latestPortals.ap + " · HTML: /portals/" + latestPortals.active);
            tvPortalStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            btnPortalToggle.setText("Stop Portal");
            OledFonts.styleOledButton(btnPortalToggle, ctx, R.color.fh_red);
        } else {
            tvPortalStatus.setText("Ready (conflict-free) · Selected: /portals/"
                    + (latestPortals.active.isEmpty() ? "--" : latestPortals.active));
            tvPortalStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            btnPortalToggle.setText("Start Portal");
            OledFonts.styleOledButton(btnPortalToggle, ctx, R.color.fh_green);
        }
        if (etPortalAp != null && !etPortalAp.hasFocus() && !latestPortals.ap.isEmpty()) {
            etPortalAp.setText(latestPortals.ap);
        }

        portalListBox.removeAllViews();
        if (latestPortals.files.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("No HTML files listed yet. Tap Refresh or Upload .html.");
            empty.setTextSize(11);
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            portalListBox.addView(empty);
            return;
        }
        for (FieldhubModels.PortalFile pf : latestPortals.files) {
            boolean selected = pf.name.equals(latestPortals.active);
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(4), dp(6), dp(4));
            row.setBackgroundColor(ContextCompat.getColor(ctx,
                    selected ? R.color.fh_primary_dark : R.color.fh_bg));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(3);
            row.setLayoutParams(rlp);

            TextView tv = new TextView(ctx);
            tv.setText((selected ? "* " : "") + pf.name + "  (" + pf.size + " B)");
            tv.setTextSize(11.5f);
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
            tv.setOnClickListener(v -> ble.sendControl("fh portal_sel " + pf.name));
            row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            MaterialButton btnUse = smallBtn(ctx, selected ? "Active" : "Select",
                    selected ? R.color.fh_green : R.color.fh_primary);
            btnUse.setOnClickListener(v -> ble.sendControl("fh portal_sel " + pf.name));
            row.addView(btnUse);

            MaterialButton btnDel = smallBtn(ctx, "Del", R.color.fh_red);
            btnDel.setOnClickListener(v -> new AlertDialog.Builder(ctx)
                    .setTitle("Delete /portals/" + pf.name + "?")
                    .setPositiveButton("Delete", (d, w) -> ble.sendControl("fh portal_rm " + pf.name))
                    .setNegativeButton("Cancel", null)
                    .show());
            row.addView(btnDel);

            portalListBox.addView(row);
        }
    }

    // ---------- Category 5: MAC Lookup & Protected IoT Guardrail ----------
    private View buildMacsPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);

        tvOuiSummary = new TextView(ctx);
        tvOuiSummary.setTextSize(11);
        tvOuiSummary.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
        card.addView(tvOuiSummary);

        // Quick lookup bar
        LinearLayout lookupRow = new LinearLayout(ctx);
        lookupRow.setOrientation(LinearLayout.HORIZONTAL);
        lookupRow.setPadding(0, dp(3), 0, dp(3));

        EditText etMac = new EditText(ctx);
        etMac.setHint("Lookup MAC/OUI (e.g. 60:60:1F or AA:BB:CC:11:22:33)");
        etMac.setSingleLine(true);
        etMac.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        etMac.setTextSize(12);
        etMac.setTypeface(Typeface.MONOSPACE);
        etMac.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        etMac.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etMac.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        etMac.setPadding(dp(8), dp(4), dp(8), dp(4));
        Runnable doLookup = () -> {
            String m = etMac.getText().toString().trim();
            if (!m.isEmpty()) {
                lastOuiLookup = ble.lookupMac(m);
                renderMacsPanel();
            }
        };
        etMac.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH
                    || actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                doLookup.run();
                return true;
            }
            return false;
        });
        lookupRow.addView(etMac, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        MaterialButton btnLookup = smallBtn(ctx, "Lookup", R.color.fh_primary);
        btnLookup.setOnClickListener(v -> doLookup.run());
        lookupRow.addView(btnLookup);
        card.addView(lookupRow);

        tvOuiResult = new TextView(ctx);
        tvOuiResult.setTextSize(11);
        tvOuiResult.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
        tvOuiResult.setVisibility(View.GONE);
        card.addView(tvOuiResult);

        LinearLayout actions = new LinearLayout(ctx);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnRefresh = smallBtn(ctx, "Refresh", R.color.fh_surface_alt);
        btnRefresh.setOnClickListener(v -> ble.sendControl("fh targets"));
        MaterialButton btnDefine = smallBtn(ctx, "Define MAC/Model", R.color.fh_primary);
        btnDefine.setOnClickListener(v -> showDefineOuiDialog("", "", "", ""));
        MaterialButton btnImportCsv = smallBtn(ctx, "Import OUI CSV", R.color.fh_green);
        btnImportCsv.setOnClickListener(v -> ouiCsvPicker.launch(new String[]{"text/csv", "text/plain", "*/*"}));
        actions.addView(btnRefresh);
        actions.addView(btnDefine);
        actions.addView(btnImportCsv);
        card.addView(actions);

        ScrollView sv = new ScrollView(ctx);
        macListBox = new LinearLayout(ctx);
        macListBox.setOrientation(LinearLayout.VERTICAL);
        macListBox.setPadding(0, dp(4), 0, 0);
        sv.addView(macListBox);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(128)));

        renderMacsPanel();
        return card;
    }

    private void renderMacsPanel() {
        if (tvOuiSummary == null || macListBox == null || getContext() == null) return;
        Context ctx = getContext();
        int ieeeCount = LocalOuiDatabase.get(ctx).entryCount();
        tvOuiSummary.setText(String.format(Locale.US,
                "Offline IEEE DB: %,d OUIs · Heltec: %d built-in + %d custom · %d Protected IoT",
                ieeeCount, latestTargets.ouiBuiltin, latestTargets.ouiCustom, latestTargets.protectedList.size()));

        if (tvOuiResult != null) {
            if (lastOuiLookup != null) {
                tvOuiResult.setVisibility(View.VISIBLE);
                tvOuiResult.setText(String.format(Locale.US, "%s -> %s · %s [%s]%s",
                        lastOuiLookup.mac, lastOuiLookup.vendor, lastOuiLookup.model,
                        lastOuiLookup.category, lastOuiLookup.isProtected ? " [PROTECTED]" : ""));
            } else {
                tvOuiResult.setVisibility(View.GONE);
            }
        }

        macListBox.removeAllViews();
        int total = latestTargets.aps.size() + latestTargets.ble.size();
        if (total == 0 && latestTargets.protectedList.isEmpty()) {
            TextView empty = new TextView(ctx);
            empty.setText("Run scanall or sniffbt first, then tap Refresh to inspect OUI Vendor/Model & protect IoT sensors.");
            empty.setTextSize(11);
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            macListBox.addView(empty);
            return;
        }

        List<FieldhubModels.TargetDevice> all = new ArrayList<>();
        all.addAll(latestTargets.aps);
        all.addAll(latestTargets.ble);
        for (FieldhubModels.TargetDevice d : all) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(4), dp(6), dp(4));
            row.setBackgroundColor(ContextCompat.getColor(ctx,
                    d.isProtected ? R.color.fh_surface_alt : R.color.fh_bg));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(3);
            row.setLayoutParams(rlp);

            LinearLayout info = new LinearLayout(ctx);
            info.setOrientation(LinearLayout.VERTICAL);
            String title = (d.isBle ? "[BLE] " : "[WiFi ch" + d.channel + "] ")
                    + (d.name.isEmpty() ? "<hidden>" : d.name) + " (" + d.rssi + "dBm)";
            TextView tv1 = new TextView(ctx);
            tv1.setText(title);
            tv1.setTextSize(11.5f);
            tv1.setTypeface(null, Typeface.BOLD);
            tv1.setTextColor(ContextCompat.getColor(ctx, d.isProtected ? R.color.fh_green : R.color.fh_text));
            info.addView(tv1);

            String sub = d.mac + " · " + d.vendor + " · " + d.model + " [" + d.category + "]";
            TextView tv2 = new TextView(ctx);
            tv2.setText(sub);
            tv2.setTextSize(10.5f);
            tv2.setTypeface(Typeface.MONOSPACE);
            tv2.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            info.addView(tv2);

            info.setOnClickListener(v -> showDefineOuiDialog(d.mac, d.vendor, d.model, d.category));
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            MaterialButton btnWatch = smallBtn(ctx, d.isWatched ? "WATCH" : "Watch",
                    d.isWatched ? R.color.fh_amber : R.color.fh_surface_alt);
            btnWatch.setOnClickListener(v -> {
                String lbl = d.name.isEmpty() ? d.vendor : d.name;
                ble.sendControl("fh watch " + d.mac + " " + (d.isWatched ? "0" : "1") + " " + lbl);
            });
            row.addView(btnWatch);

            MaterialButton btnProt = smallBtn(ctx, d.isProtected ? "PROT" : "Protect",
                    d.isProtected ? R.color.fh_green : R.color.fh_surface_alt);
            btnProt.setOnClickListener(v -> {
                String lbl = d.name.isEmpty() ? d.vendor : d.name;
                ble.sendControl("fh protect " + d.mac + " " + (d.isProtected ? "0" : "1") + " " + lbl);
            });
            row.addView(btnProt);

            macListBox.addView(row);
        }

        if (!latestTargets.protectedList.isEmpty()) {
            TextView hdr = new TextView(ctx);
            hdr.setText("Saved Protected IoT Sensor MACs:");
            hdr.setTextSize(11);
            hdr.setTypeface(null, Typeface.BOLD);
            hdr.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
            hdr.setPadding(0, dp(4), 0, dp(2));
            macListBox.addView(hdr);
            for (FieldhubModels.ProtectedEntry pe : latestTargets.protectedList) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(6), dp(3), dp(6), dp(3));
                row.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
                TextView tv = new TextView(ctx);
                tv.setText(pe.mac + (pe.label.isEmpty() ? "" : (" · " + pe.label)));
                tv.setTextSize(11);
                tv.setTypeface(Typeface.MONOSPACE);
                tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
                row.addView(tv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
                MaterialButton btnRm = smallBtn(ctx, "Remove", R.color.fh_surface_alt);
                btnRm.setOnClickListener(v -> ble.sendControl("fh protect " + pe.mac + " 0"));
                row.addView(btnRm);
                macListBox.addView(row);
            }
        }
    }

    // ---------- Category 6: Macros ----------
    private View buildMacrosPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);
        TextView hint = new TextView(ctx);
        hint.setText("Heltec NVS Macros (synced to OLED · tap Run or Edit)");
        hint.setTextSize(11);
        hint.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        hint.setPadding(0, 0, 0, dp(4));
        card.addView(hint);

        ScrollView sv = new ScrollView(ctx);
        macroListBox = new LinearLayout(ctx);
        macroListBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(macroListBox);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(130)));

        renderMacrosPanel();
        return card;
    }

    private void renderMacrosPanel() {
        if (macroListBox == null || getContext() == null) return;
        Context ctx = getContext();
        macroListBox.removeAllViews();
        if (latestMacros.isEmpty()) {
            TextView tv = new TextView(ctx);
            tv.setText("Connect to Heltec to load NVS macro slots.");
            tv.setTextSize(11);
            tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            macroListBox.addView(tv);
            return;
        }
        for (FieldhubModels.MacroSlot slot : latestMacros) {
            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(6), dp(4), dp(6), dp(4));
            row.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(3);
            row.setLayoutParams(rlp);

            LinearLayout info = new LinearLayout(ctx);
            info.setOrientation(LinearLayout.VERTICAL);
            TextView t1 = new TextView(ctx);
            t1.setText((slot.index + 1) + ". " + (slot.name.isEmpty() ? ("Macro " + (slot.index + 1)) : slot.name));
            t1.setTextSize(11.5f);
            t1.setTypeface(null, Typeface.BOLD);
            t1.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
            info.addView(t1);

            TextView t2 = new TextView(ctx);
            t2.setText(slot.cmds.replace("\n", " ; "));
            t2.setTextSize(10.5f);
            t2.setSingleLine(true);
            t2.setTypeface(Typeface.MONOSPACE);
            t2.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            info.addView(t2);
            row.addView(info, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

            MaterialButton btnRun = smallBtn(ctx, "Run", R.color.fh_green);
            btnRun.setOnClickListener(v -> ble.sendControl("fh macro_run " + slot.index));
            MaterialButton btnEdit = smallBtn(ctx, "Edit", R.color.fh_surface_alt);
            btnEdit.setOnClickListener(v -> showMacroEditor(slot));
            row.addView(btnRun);
            row.addView(btnEdit);
            macroListBox.addView(row);
        }
    }

    // ---------- Category 7: CANBus (ESP32-S3 TWAI on Header J3 Pin 4 & Pin 6) ----------
    private View buildCanBusPanel(Context ctx) {
        LinearLayout card = deckCard(ctx);

        TextView tvWire = new TextView(ctx);
        tvWire.setText("CANBus HEADER J3 WIRING (GNSS 38/39 UNTOUCHED):\n"
                + "  CANH -> 3.3V Transceiver -> Heltec Pin 4 (GPIO 4 / TX)\n"
                + "  CANL -> 3.3V Transceiver -> Heltec Pin 6 (GPIO 6 / RX)\n"
                + "Use SN65HVD230 or TJA1051T/3 between GPIO 4/6 & CANable 2.0 / OBD-II");
        tvWire.setTextSize(10.5f);
        tvWire.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tvWire.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
        tvWire.setBackgroundResource(R.drawable.bg_oled_badge);
        tvWire.setPadding(dp(7), dp(5), dp(7), dp(5));
        card.addView(tvWire);

        HorizontalScrollView btnScroll = new HorizontalScrollView(ctx);
        btnScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout ctrlRow = new LinearLayout(ctx);
        ctrlRow.setOrientation(LinearLayout.HORIZONTAL);
        ctrlRow.setPadding(0, dp(5), 0, dp(3));

        MaterialButton bMon = smallBtn(ctx, "Live CANBus Monitor", R.color.fh_primary);
        bMon.setOnClickListener(v -> CanBusMonitorDialog.show(requireContext(), ble, latestCan));
        MaterialButton bPin = smallBtn(ctx, "Show Pins on OLED", R.color.fh_amber);
        bPin.setOnClickListener(v -> ble.sendControl("fh can pinout"));
        MaterialButton b500 = smallBtn(ctx, "500k Listen", R.color.fh_green);
        b500.setOnClickListener(v -> ble.sendControl("fh can start 500 listen"));
        MaterialButton b250 = smallBtn(ctx, "250k", R.color.fh_surface_alt);
        b250.setOnClickListener(v -> ble.sendControl("fh can start 250 listen"));
        MaterialButton b125 = smallBtn(ctx, "125k", R.color.fh_surface_alt);
        b125.setOnClickListener(v -> ble.sendControl("fh can start 125 listen"));
        MaterialButton b1m = smallBtn(ctx, "1M", R.color.fh_surface_alt);
        b1m.setOnClickListener(v -> ble.sendControl("fh can start 1000 listen"));
        MaterialButton bObd = smallBtn(ctx, "OBD-II Read", R.color.fh_primary_dark);
        bObd.setOnClickListener(v -> ble.sendControl("fh can obd 500"));
        MaterialButton bStop = smallBtn(ctx, "Stop CANBus", R.color.fh_red);
        bStop.setOnClickListener(v -> ble.sendControl("fh can stop"));

        ctrlRow.addView(bMon);
        ctrlRow.addView(bPin);
        ctrlRow.addView(b500);
        ctrlRow.addView(b250);
        ctrlRow.addView(b125);
        ctrlRow.addView(b1m);
        ctrlRow.addView(bObd);
        ctrlRow.addView(bStop);
        btnScroll.addView(ctrlRow);
        card.addView(btnScroll);

        tvCanStatus = new TextView(ctx);
        tvCanStatus.setTextSize(11);
        tvCanStatus.setTypeface(OledFonts.profont(ctx));
        tvCanStatus.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        card.addView(tvCanStatus);

        tvCanObd = new TextView(ctx);
        tvCanObd.setTextSize(11);
        tvCanObd.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tvCanObd.setTextColor(ContextCompat.getColor(ctx, R.color.fh_green));
        tvCanObd.setVisibility(View.GONE);
        card.addView(tvCanObd);

        ScrollView sv = new ScrollView(ctx);
        canIdsBox = new LinearLayout(ctx);
        canIdsBox.setOrientation(LinearLayout.VERTICAL);
        canIdsBox.setPadding(0, dp(3), 0, 0);
        sv.addView(canIdsBox);
        card.addView(sv, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(100)));

        LinearLayout pageBar = new LinearLayout(ctx);
        pageBar.setOrientation(LinearLayout.HORIZONTAL);
        pageBar.setGravity(Gravity.CENTER_VERTICAL);
        MaterialButton bPrev = smallBtn(ctx, "< 5", R.color.fh_surface_alt);
        bPrev.setOnClickListener(v -> { if (canPageIdx > 0) { canPageIdx--; renderCanBusPanel(); } });
        tvCanPage = new TextView(ctx);
        tvCanPage.setTextSize(10.5f);
        tvCanPage.setGravity(Gravity.CENTER);
        tvCanPage.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        MaterialButton bNext = smallBtn(ctx, "5 >", R.color.fh_surface_alt);
        bNext.setOnClickListener(v -> { canPageIdx++; renderCanBusPanel(); });
        MaterialButton bClrFlt = smallBtn(ctx, "All IDs", R.color.fh_surface_alt);
        bClrFlt.setOnClickListener(v -> ble.sendControl("fh can filter clear"));
        pageBar.addView(bPrev);
        pageBar.addView(tvCanPage, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pageBar.addView(bNext);
        pageBar.addView(bClrFlt);
        card.addView(pageBar);

        renderCanBusPanel();
        return card;
    }

    private void renderCanBusPanel() {
        if (tvCanStatus == null || canIdsBox == null || getContext() == null) return;
        Context ctx = getContext();
        FieldhubModels.CanState c = latestCan;
        tvCanStatus.setText(String.format(Locale.US,
                "%s · %dkbps · Pin %d(TX)/%d(RX) · IDs:%d · %d fps · RX:%d%s",
                c.active ? ("obd".equals(c.mode) ? "OBD-II READ" : "LISTEN-ONLY") : "IDLE",
                c.kbps, c.txPin, c.rxPin, c.uniq, c.fps, c.rxTotal,
                c.filter.isEmpty() ? "" : (" · Filter:0x" + c.filter)));

        if (tvCanObd != null) {
            if (c.active && (c.obdRpm >= 0 || c.obdKph >= 0 || c.obdCoolant > -200)) {
                tvCanObd.setVisibility(View.VISIBLE);
                tvCanObd.setText(String.format(Locale.US,
                        "OBD-II: RPM:%s  Speed:%s km/h  Coolant:%s C  Throttle:%s%%",
                        c.obdRpm >= 0 ? String.valueOf(c.obdRpm) : "--",
                        c.obdKph >= 0 ? String.valueOf(c.obdKph) : "--",
                        c.obdCoolant > -200 ? String.valueOf(c.obdCoolant) : "--",
                        c.obdThrottle >= 0 ? String.valueOf(c.obdThrottle) : "--"));
            } else {
                tvCanObd.setVisibility(View.GONE);
            }
        }

        canIdsBox.removeAllViews();
        int total = Math.min(10, c.ids.size());
        int pageCount = Math.max(1, (total + 4) / 5);
        if (canPageIdx >= pageCount) canPageIdx = pageCount - 1;
        if (canPageIdx < 0) canPageIdx = 0;
        int start = canPageIdx * 5;
        int end = Math.min(total, start + 5);
        if (tvCanPage != null) {
            tvCanPage.setText("Last 10 CAN IDs · Page " + (canPageIdx + 1) + "/" + pageCount);
        }

        if (total == 0) {
            TextView empty = new TextView(ctx);
            empty.setText("No CAN frames yet. Wire 3.3V transceiver to Pin 4 (TX/CANH) & Pin 6 (RX/CANL), then tap 500k Listen.");
            empty.setTextSize(10.5f);
            empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
            canIdsBox.addView(empty);
            return;
        }
        for (int i = start; i < end; i++) {
            FieldhubModels.CanIdEntry e = c.ids.get(i);
            TextView tv = new TextView(ctx);
            tv.setText(String.format(Locale.US, "0x%s [%d] %s  (x%d)", e.id, e.dlc, e.data, e.count));
            tv.setTypeface(Typeface.MONOSPACE);
            tv.setTextSize(10.5f);
            tv.setTextColor(ContextCompat.getColor(ctx,
                    e.id.equalsIgnoreCase(c.filter) ? R.color.fh_amber : R.color.fh_text));
            tv.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
            tv.setPadding(dp(6), dp(3), dp(6), dp(3));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(2);
            tv.setLayoutParams(lp);
            tv.setOnClickListener(v -> ble.sendControl("fh can filter " + e.id));
            canIdsBox.addView(tv);
        }
    }

    // ---------- File Picker Upload Handlers ----------
    private void handlePortalHtmlPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) return;
        Context ctx = getContext();
        try {
            byte[] data = FileUploadHelper.readUriBytes(ctx, uri, 48 * 1024);
            String raw = FileUploadHelper.getDisplayName(ctx, uri, "custom_portal.html");
            String safe = FileUploadHelper.sanitizeHtmlName(raw);
            ble.uploadFileToHeltec("/portals/" + safe, data);
        } catch (Exception e) {
            Toast.makeText(ctx, "Upload error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void handleOuiCsvPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) return;
        Context ctx = getContext();
        try {
            byte[] data = FileUploadHelper.readUriBytes(ctx, uri, 250 * 1024);
            ble.uploadFileToHeltec("/oui_db.csv", data);
        } catch (Exception e) {
            Toast.makeText(ctx, "CSV import error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    // ---------- Interactive Dialogs ----------
    private void showDefineOuiDialog(String macPrefill, String vendorPrefill, String modelPrefill, String catPrefill) {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(8), dp(16), dp(8));

        EditText etKey = new EditText(ctx);
        etKey.setHint("MAC or 3-byte OUI (AA:BB:CC or AA:BB:CC:DD:EE:FF)");
        etKey.setText(macPrefill);
        box.addView(etKey);

        EditText etVendor = new EditText(ctx);
        etVendor.setHint("Vendor (e.g. Shelly / DJI / Espressif)");
        etVendor.setText(vendorPrefill);
        box.addView(etVendor);

        EditText etModel = new EditText(ctx);
        etModel.setHint("Exact Model (e.g. Temp Sensor v2 / Mini 4 Pro)");
        etModel.setText(modelPrefill);
        box.addView(etModel);

        EditText etCat = new EditText(ctx);
        etCat.setHint("Category (IoT / Drone / Camera / Network)");
        etCat.setText(catPrefill.isEmpty() ? "IoT" : catPrefill);
        box.addView(etCat);

        new AlertDialog.Builder(ctx)
                .setTitle("Save MAC / Model to Heltec OUI DB")
                .setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String k = etKey.getText().toString().trim().replace("|", "");
                    String v = etVendor.getText().toString().trim().replace("|", "");
                    String m = etModel.getText().toString().trim().replace("|", "");
                    String c = etCat.getText().toString().trim().replace("|", "");
                    if (k.isEmpty() || v.isEmpty()) {
                        Toast.makeText(ctx, "MAC/OUI and Vendor are required", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    ble.sendControl("fh oui_add " + k + "|" + v + "|" + m + "|" + c);
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showToolsMenu() {
        String[] items = {
                "Cell Guard (Non-Root IMSI-Catcher Monitor)",
                "PCAP Packet Viewer & Hex Inspector",
                "Live CANBus Monitor & OBD-II",
                "Foxhunt (Signal Strength)",
                "CSI Motion Monitor",
                "RemoteID Drone Receiver",
                "Recon Mission",
                "Channel, Lists & Geofence",
                "LAN Discovery (Ping / ARP / Ports)"
        };
        new AlertDialog.Builder(requireContext())
                .setTitle("FIELDHUB Power Tools")
                .setItems(items, (d, which) -> {
                    switch (which) {
                        case 0:
                            CellSentinelDialog.show(requireContext(),
                                    (getActivity() instanceof MainActivity) ? (MainActivity) getActivity() : null);
                            break;
                        case 1: showPcapPickerDialog(); break;
                        case 2: CanBusMonitorDialog.show(requireContext(), ble, latestCan); break;
                        case 3: showFoxhuntDialog(); break;
                        case 4: showCsiMotionDialog(); break;
                        case 5: showRemoteIdDialog(); break;
                        case 6: showReconDialog(); break;
                        case 7: showListsChannelDialog(); break;
                        case 8: showLanDiscoveryDialog(); break;
                    }
                })
                .show();
    }

    private void showPcapPickerDialog() {
        Context ctx = requireContext();
        List<FieldhubModels.LocalLogFile> pcaps = new ArrayList<>();
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if ("pcap".equals(lf.kind) || lf.name.toLowerCase(Locale.US).endsWith(".pcap")) {
                pcaps.add(lf);
            }
        }
        if (pcaps.isEmpty()) {
            Toast.makeText(ctx,
                    "No local .pcap files yet — run sniffpmkid / sniffraw and pull from Captures tab",
                    Toast.LENGTH_LONG).show();
            return;
        }
        if (pcaps.size() == 1) {
            PacketViewerDialog.show(ctx, new java.io.File(pcaps.get(0).path));
            return;
        }
        String[] names = new String[pcaps.size()];
        for (int i = 0; i < pcaps.size(); i++) {
            names[i] = pcaps.get(i).name + " (" + pcaps.get(i).size + " B)";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Select .pcap Capture to Inspect")
                .setItems(names, (d, which) ->
                        PacketViewerDialog.show(ctx, new java.io.File(pcaps.get(which).path)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showFoxhuntDialog() {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));
        String[] types = {"Wi-Fi AP (-w)", "Wi-Fi Station (-s)", "BLE Device (-b)",
                "FindMy / AirTag (-t)", "Flipper Zero (-f)", "PineScan (-p)", "MultiSSID (-m)"};
        String[] flags = {"-w", "-s", "-b", "-t", "-f", "-p", "-m"};
        Spinner sp = new Spinner(ctx);
        ArrayAdapter<String> ad = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_item, types);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        box.addView(sp);
        EditText et = new EditText(ctx);
        et.setHint("Index (or 'apIdx staIdx' for -s)");
        box.addView(et);
        new AlertDialog.Builder(ctx).setTitle("Foxhunt (RSSI Tracker)").setView(box)
                .setPositiveButton("Start", (d, w) -> {
                    String args = et.getText().toString().trim();
                    if (!args.isEmpty()) ble.sendCliCommand("foxhunt " + flags[sp.getSelectedItemPosition()] + " " + args, true);
                }).setNegativeButton("Cancel", null).show();
    }

    private void showCsiMotionDialog() {
        Context ctx = requireContext();
        EditText et = new EditText(ctx);
        et.setHint("AP index from 'list -a' (e.g. 0)");
        et.setInputType(InputType.TYPE_CLASS_NUMBER);
        et.setPadding(dp(16), dp(10), dp(16), dp(10));
        new AlertDialog.Builder(ctx)
                .setTitle("CSI Motion Monitor")
                .setMessage("Run scanall + stopscan + list -a first, then pick a nearby AP index.")
                .setView(et)
                .setPositiveButton("Start", (d, w) -> {
                    String idx = et.getText().toString().trim();
                    ble.sendCliCommand("csimotion start " + (idx.isEmpty() ? "0" : idx), true);
                })
                .setNeutralButton("Recalibrate", (d, w) -> ble.sendCliCommand("csimotion recalibrate", true))
                .setNegativeButton("Status", (d, w) -> ble.sendCliCommand("csimotion status", true))
                .show();
    }

    private void showRemoteIdDialog() {
        String[] labels = {"Scan RemoteID broadcasts (remoteid scan)", "List detected (remoteid list)",
                "Track index (remoteid track <idx>)", "Clear list (remoteid clear)"};
        new AlertDialog.Builder(requireContext()).setTitle("RemoteID Drone Receiver")
                .setItems(labels, (d, which) -> {
                    if (which == 0) ble.sendCliCommand("remoteid scan", true);
                    else if (which == 1) ble.sendCliCommand("remoteid list", true);
                    else if (which == 3) ble.sendCliCommand("remoteid clear", true);
                    else promptSingleArg("Track RemoteID Index", "Index from remoteid list",
                            InputType.TYPE_CLASS_NUMBER, idx -> ble.sendCliCommand("remoteid track " + idx, true));
                }).show();
    }

    private void showReconDialog() {
        String[] labels = {"Wi-Fi Recon (recon wifi)", "BLE Recon (recon ble)", "Status (recon status)", "Stop (recon stop)"};
        String[] cmds = {"recon wifi", "recon ble", "recon status", "recon stop"};
        new AlertDialog.Builder(requireContext()).setTitle("Recon Mission")
                .setItems(labels, (d, which) -> ble.sendCliCommand(cmds[which], true)).show();
    }

    private void showListsChannelDialog() {
        String[] labels = {"Set Channel (channel -s <1-14>)", "Show Channel (channel)",
                "AP Info (info -a <idx>)", "Clear APs (clearlist -a)", "Clear Stations (clearlist -c)", "Geofences (geofence list)"};
        new AlertDialog.Builder(requireContext()).setTitle("Channel, Lists & Geofence")
                .setItems(labels, (d, which) -> {
                    if (which == 0) promptSingleArg("Set Wi-Fi Channel", "1-14", InputType.TYPE_CLASS_NUMBER,
                            ch -> ble.sendCliCommand("channel -s " + ch, true));
                    else if (which == 1) ble.sendCliCommand("channel", true);
                    else if (which == 2) promptSingleArg("AP Info", "AP index", InputType.TYPE_CLASS_NUMBER,
                            idx -> ble.sendCliCommand("info -a " + idx, true));
                    else if (which == 3) ble.sendCliCommand("clearlist -a", true);
                    else if (which == 4) ble.sendCliCommand("clearlist -c", true);
                    else ble.sendCliCommand("geofence list", true);
                }).show();
    }

    private void showLanDiscoveryDialog() {
        String[] labels = {"Ping Scan (pingscan)", "ARP Scan (arpscan)", "List IPs (list -i)", "Port Scan Host"};
        new AlertDialog.Builder(requireContext()).setTitle("LAN Discovery (after join)")
                .setItems(labels, (d, which) -> {
                    if (which == 0) ble.sendCliCommand("pingscan", true);
                    else if (which == 1) ble.sendCliCommand("arpscan", true);
                    else if (which == 2) ble.sendCliCommand("list -i", true);
                    else promptSingleArg("Port Scan Host", "IP index from list -i", InputType.TYPE_CLASS_NUMBER,
                            idx -> ble.sendCliCommand("portscan -a -t " + idx, true));
                }).show();
    }

    private interface ArgCallback { void onSubmit(String value); }

    private void promptSingleArg(String title, String hint, int inputType, ArgCallback cb) {
        Context ctx = requireContext();
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setPadding(dp(16), dp(10), dp(16), dp(10));
        new AlertDialog.Builder(ctx).setTitle(title).setView(et)
                .setPositiveButton("Run", (d, w) -> {
                    String val = et.getText().toString().trim();
                    if (!val.isEmpty()) cb.onSubmit(val);
                }).setNegativeButton("Cancel", null).show();
    }

    private void showBtTimerPicker() {
        final int[] options = {0, 20, 30, 45, 60, 120, 300};
        String[] labels = {
                "Untimed — Live Concurrent BLE (Default · runs until STOP)",
                "20s — Auto-Stop Timer (BLE stays live)",
                "30s — Auto-Stop Timer (BLE stays live)",
                "45s — Auto-Stop Timer (BLE stays live)",
                "60s — Auto-Stop Timer (BLE stays live)",
                "120s — Auto-Stop Timer (BLE stays live)",
                "300s — Auto-Stop Timer (BLE stays live)"
        };
        new AlertDialog.Builder(requireContext()).setTitle("BT Scan Mode & Auto-Stop Timer")
                .setItems(labels, (d, which) -> ble.sendControl("fh bt_timer " + options[which])).show();
    }

    private void showMacroEditor(FieldhubModels.MacroSlot slot) {
        Context ctx = requireContext();
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(16), dp(10), dp(16), dp(10));
        EditText etName = new EditText(ctx);
        etName.setHint("Macro name (max 20 chars)");
        etName.setText(slot.name);
        box.addView(etName);
        EditText etCmds = new EditText(ctx);
        etCmds.setHint("One command per line\nscanall\nwait 15000\nstopscan");
        etCmds.setLines(5);
        etCmds.setGravity(Gravity.TOP);
        etCmds.setText(slot.cmds);
        box.addView(etCmds);
        new AlertDialog.Builder(ctx).setTitle("Edit Macro " + (slot.index + 1)).setView(box)
                .setPositiveButton("Save", (d, w) -> {
                    String name = etName.getText().toString().trim().replace("|", "");
                    String cmds = etCmds.getText().toString().replace("\r", "").replace("\n", "\\n");
                    ble.sendControl("fh macro_set " + slot.index + " " + name + "|" + cmds);
                })
                .setNeutralButton("Run", (d, w) -> ble.sendControl("fh macro_run " + slot.index))
                .setNegativeButton("Cancel", null).show();
    }

    // ---------- Shared UI Helpers ----------
    private LinearLayout deckCard(Context ctx) {
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_oled_panel);
        card.setPadding(dp(8), dp(7), dp(8), dp(7));
        return card;
    }

    private View makeChipRow(Context ctx, String label, String[] cmds, int bgColorRes) {
        LinearLayout wrap = new LinearLayout(ctx);
        wrap.setOrientation(LinearLayout.HORIZONTAL);
        wrap.setGravity(Gravity.CENTER_VERTICAL);
        wrap.setPadding(0, dp(2), 0, dp(2));

        TextView tv = new TextView(ctx);
        tv.setText(label + ": ");
        tv.setTextSize(10.5f);
        tv.setTypeface(OledFonts.profont(ctx));
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        wrap.addView(tv);

        HorizontalScrollView hsv = new HorizontalScrollView(ctx);
        hsv.setHorizontalScrollBarEnabled(false);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        for (String cmd : cmds) {
            MaterialButton b = smallBtn(ctx, cmd, bgColorRes);
            b.setOnClickListener(v -> {
                if ("help".equals(cmd)) {
                    CliHelpDialog.show(requireContext(), tpl -> {
                        if (etCmd != null) { etCmd.setText(tpl); etCmd.setSelection(tpl.length()); }
                    });
                } else {
                    ble.sendCliCommand(cmd, true);
                }
            });
            row.addView(b);
        }
        hsv.addView(row);
        wrap.addView(hsv, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        return wrap;
    }

    private MaterialButton smallBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        OledFonts.styleOledButton(b, ctx, bgColorRes);
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(28));
        b.setMinimumWidth(0);
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(dp(9), dp(3), dp(9), dp(3));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private void sendInput() {
        String text = etCmd.getText().toString().trim();
        if (text.isEmpty()) return;
        String low = text.toLowerCase(Locale.US);
        if ("help".equals(low)) {
            etCmd.setText("");
            CliHelpDialog.show(requireContext(), tpl -> {
                if (etCmd != null) { etCmd.setText(tpl); etCmd.setSelection(tpl.length()); }
            });
            ble.sendCliCommand("help", true);
            return;
        }
        if ("wardrive".equals(low) && getActivity() instanceof MainActivity) {
            etCmd.setText("");
            ((MainActivity) getActivity()).requestLocationAndStartWardrive();
            return;
        }
        ble.sendCliCommand(text, true);
        etCmd.setText("");
    }

    private void applyConsoleFilter(String token, String label) {
        consoleFilterToken = token != null ? token.trim().toLowerCase(Locale.US) : "";
        if (filterBanner != null && tvFilterLabel != null) {
            if (consoleFilterToken.isEmpty()) {
                filterBanner.setVisibility(View.GONE);
            } else {
                filterBanner.setVisibility(View.VISIBLE);
                String disp = (label != null && !label.isEmpty() && !label.equalsIgnoreCase(token))
                        ? (label + " (" + token + ")") : token;
                tvFilterLabel.setText("FILTERED: " + disp);
            }
        }
        renderConsoleText();
    }

    private void renderConsoleText() {
        if (tvLog == null) return;
        if (consoleFilterToken.isEmpty()) {
            tvLog.setText(lastRawConsoleText);
        } else {
            StringBuilder sb = new StringBuilder();
            String[] lines = lastRawConsoleText.split("\n");
            for (String ln : lines) {
                if (ln.toLowerCase(Locale.US).contains(consoleFilterToken) || ln.startsWith(">")) {
                    sb.append(ln).append('\n');
                }
            }
            if (sb.length() == 0) {
                sb.append("[Filter active for ").append(consoleFilterToken)
                        .append(" — waiting for matching lines...]\n");
            }
            tvLog.setText(sb.toString());
        }
        if (autoScroll && consoleScroll != null) {
            consoleScroll.post(() -> consoleScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    private void updateWardriveBanner() {
        if (tvWardriveBanner == null || btnWardriveToggle == null || getContext() == null) return;
        Context ctx = getContext();
        if (latestLogging.wardriveActive) {
            btnWardriveToggle.setText("Stop Wardrive");
            OledFonts.styleOledButton(btnWardriveToggle, ctx, R.color.fh_red);
            String gpsStr = latestPhoneGps.hasFix
                    ? String.format(Locale.US, "GPS ±%.0fm (%d sat)", latestPhoneGps.accuracy, latestPhoneGps.satsUsed)
                    : "Acquiring GPS...";
            tvWardriveBanner.setText(latestLogging.wardriveLoggedAps + " APs · " + gpsStr);
            tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx,
                    latestPhoneGps.hasFix ? R.color.fh_green : R.color.fh_amber));
        } else {
            btnWardriveToggle.setText("Start Wardrive (Phone GPS)");
            OledFonts.styleOledButton(btnWardriveToggle, ctx, R.color.fh_green);
            tvWardriveBanner.setText(latestLogging.phoneOnlyMode
                    ? "Phone-only WiGLE logging ON"
                    : "Heltec flash logging enabled");
            tvWardriveBanner.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        }
    }

    private void pulseFoxhuntHaptic(int pct) {
        if (!foxHapticOn || getContext() == null || pct <= 5) return;
        long now = System.currentTimeMillis();
        // Geiger-counter cadence: 900ms when weak, down to 110ms when right next to target
        long periodMs = Math.max(110L, 950L - (pct * 8L));
        if (now - lastFoxBuzzMs < periodMs) return;
        lastFoxBuzzMs = now;
        try {
            VibratorManager vm = getContext().getSystemService(VibratorManager.class);
            if (vm == null) return;
            Vibrator vib = vm.getDefaultVibrator();
            if (vib != null && vib.hasVibrator()) {
                int amp = Math.max(40, Math.min(255, 60 + pct * 2));
                vib.vibrate(VibrationEffect.createOneShot(28, amp));
            }
        } catch (Exception ignored) {}
    }

    // ---------- FieldhubBleManager.Listener ----------
    @Override
    public void onStart() {
        super.onStart();
        if (ble != null) ble.addListener(this);
    }

    @Override
    public void onStop() {
        if (ble != null) ble.removeListener(this);
        super.onStop();
    }

    @Override
    public void onConsoleUpdated(String fullText) {
        lastRawConsoleText = fullText != null ? fullText : "";
        renderConsoleText();
    }

    @Override
    public void onStatusUpdated(FieldhubModels.DeviceStatus status) {
        latestStatus = status;
        if (tvBtTimer != null) {
            tvBtTimer.setText(formatBtTimerLabel(status.btTimer));
        }
        renderChannelChart();
    }

    @Override
    public void onScanResultsUpdated(FieldhubModels.ScanResults results) {
        latestScanResults = results;
        if (btnResults != null) {
            int tot = results.aps.size() + results.stas.size() + results.ble.size() + results.ips.size();
            btnResults.setText(tot > 0 ? ("Results (" + tot + ")") : "Results");
        }
        if (chChartBox != null) {
            System.arraycopy(results.chHist, 0, latestStatus.chHist, 0, 13);
            renderChannelChart();
        }
    }

    @Override
    public void onFoxHuntUpdated(FieldhubModels.FoxHuntState fox) {
        latestFoxHunt = fox;
        if (foxBar == null || tvFoxTitle == null || pbFoxRssi == null) return;
        if (!fox.active) {
            foxBar.setVisibility(View.GONE);
            return;
        }
        foxBar.setVisibility(View.VISIBLE);
        String tgt = fox.name.isEmpty() ? fox.mac : fox.name;
        tvFoxTitle.setText(String.format(Locale.US, "FOXHUNT %s · %d dBm (%d%%) ch%d",
                tgt, fox.rssi, fox.pct, fox.ch));
        pbFoxRssi.setProgress(Math.max(0, Math.min(100, fox.pct)));
        pulseFoxhuntHaptic(fox.pct);
    }

    @Override
    public void onCanUpdated(FieldhubModels.CanState can) {
        latestCan = can;
        renderCanBusPanel();
    }

    @Override
    public void onLoggingUpdated(FieldhubModels.LoggingState logging) {
        latestLogging = logging;
        updateWardriveBanner();
    }

    @Override
    public void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {
        latestPhoneGps = gps;
        updateWardriveBanner();
    }

    @Override
    public void onPortalsUpdated(FieldhubModels.PortalState portals) {
        latestPortals = portals;
        renderPortalsPanel();
    }

    @Override
    public void onTargetsUpdated(FieldhubModels.TargetInventory targets) {
        latestTargets = targets;
        renderMacsPanel();
    }

    @Override
    public void onOuiLookupResult(FieldhubModels.OuiLookupResult result) {
        lastOuiLookup = result;
        renderMacsPanel();
    }

    @Override
    public void onMacrosUpdated(List<FieldhubModels.MacroSlot> macros) {
        latestMacros = macros;
        renderMacrosPanel();
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
