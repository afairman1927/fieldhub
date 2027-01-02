package com.fieldhub.ble;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.core.content.FileProvider;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Multi-Session Regional Wardrive Atlas & Map Overlay for FIELDHUB v3.1.1:
 * - Combine unlimited wardrive CSV sessions into named persistent Regional Atlases (town/city/state)
 *   with automatic MAC deduplication, strongest-RSSI GPS selection, offline 46.5k IEEE OUI vendor
 *   resolution, and Flock/ALPR/LPRD pin highlighting.
 * - Uses free Leaflet map tiles (no Google Maps SDK): OLED Cyan Dark, Street OSM, Satellite Esri,
 *   and zero-network Offline HTML5 Canvas Radar fallback with high-performance L.canvas() rendering.
 * - Live search (SSID/MAC/Vendor), category chips, live Phone GPS marker, and KML / GPX / Merged WiGLE CSV export.
 */
public class MapFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;
    private AtlasManager atlasManager;
    private LocalOuiDatabase ouiDb;

    private WebView webView;
    private TextView tvMapSummary;
    private LinearLayout layerRow;
    private LinearLayout filterRow;
    private EditText etSearch;

    private final List<ExportHelper.MapPoint> loadedPoints = new ArrayList<>();
    private String loadedName = "wardrive";
    private int loadedSessionCount = 0;
    private boolean loadedIsAtlas = false;
    private String activeCategory = "All";
    private String activeLayer = "cyan"; // "cyan", "osm", "sat", "radar"
    private String searchQuery = "";
    private FieldhubModels.PhoneGpsState lastGps = new FieldhubModels.PhoneGpsState();
    private boolean pageReady = false;

    private ActivityResultLauncher<String[]> csvPicker;
    private ActivityResultLauncher<String[]> mergeExternalCsvPicker;

    private static final String[] CATEGORIES = {"All", "Flock", "CellAlert", "Cell", "IoT", "UAS", "Camera", "Router", "Other"};
    private static final String[][] LAYERS = {
            {"cyan", "OLED Cyan"},
            {"osm", "Street OSM"},
            {"sat", "Satellite"},
            {"radar", "Offline Radar"}
    };

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        csvPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handleExternalCsvPicked);
        mergeExternalCsvPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handleMergeExternalCsvPicked);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);
        atlasManager = new AtlasManager(ctx);
        ouiDb = LocalOuiDatabase.get(ctx);
        ouiDb.preloadAsync();

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        root.setPadding(dp(8), dp(6), dp(8), dp(6));

        // 1. Top Action Bar: Multi-Session Regional Atlas + Live Cells + CSV + KML / GPX / Merged CSV Export
        HorizontalScrollView btnScroll = new HorizontalScrollView(ctx);
        btnScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout topBtns = new LinearLayout(ctx);
        topBtns.setOrientation(LinearLayout.HORIZONTAL);

        MaterialButton btnMerge = smallBtn(ctx, "+ Merge Atlas", R.color.fh_primary);
        btnMerge.setOnClickListener(v -> showMergeAtlasDialog());
        MaterialButton btnAtlases = smallBtn(ctx, "Atlases", R.color.fh_surface_alt);
        btnAtlases.setOnClickListener(v -> showAtlasPickerDialog());
        MaterialButton btnCells = smallBtn(ctx, "Load Cells", R.color.fh_primary_dark);
        btnCells.setOnClickListener(v -> loadCellPoints(CellSentinelEngine.get(ctx).getObservedMapPoints()));
        MaterialButton btnLocal = smallBtn(ctx, "Load CSV", R.color.fh_surface_alt);
        btnLocal.setOnClickListener(v -> showLocalCsvPicker());
        MaterialButton btnDrop = smallBtn(ctx, "Drop CSV", R.color.fh_primary_dark);
        btnDrop.setOnClickListener(v -> csvPicker.launch(new String[]{"text/csv", "text/comma-separated-values", "text/plain", "*/*"}));
        MaterialButton btnKml = smallBtn(ctx, "KML", R.color.fh_green);
        btnKml.setOnClickListener(v -> exportOverlay("kml"));
        MaterialButton btnGpx = smallBtn(ctx, "GPX", R.color.fh_amber);
        btnGpx.setOnClickListener(v -> exportOverlay("gpx"));
        MaterialButton btnCsvOut = smallBtn(ctx, "CSV", R.color.fh_surface_alt);
        btnCsvOut.setOnClickListener(v -> exportOverlay("csv"));

        topBtns.addView(btnMerge);
        topBtns.addView(btnAtlases);
        topBtns.addView(btnCells);
        topBtns.addView(btnLocal);
        topBtns.addView(btnDrop);
        topBtns.addView(btnKml);
        topBtns.addView(btnGpx);
        topBtns.addView(btnCsvOut);
        btnScroll.addView(topBtns);
        root.addView(btnScroll);

        // 2. Map Tile Layer Switcher + Inline Search Row
        LinearLayout midRow = new LinearLayout(ctx);
        midRow.setOrientation(LinearLayout.HORIZONTAL);
        midRow.setPadding(0, dp(4), 0, dp(2));

        HorizontalScrollView layerScroll = new HorizontalScrollView(ctx);
        layerScroll.setHorizontalScrollBarEnabled(false);
        layerRow = new LinearLayout(ctx);
        layerRow.setOrientation(LinearLayout.HORIZONTAL);
        layerScroll.addView(layerRow);
        LinearLayout.LayoutParams lsLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.25f);
        lsLp.rightMargin = dp(4);
        midRow.addView(layerScroll, lsLp);

        etSearch = new EditText(ctx);
        etSearch.setHint("Filter SSID/MAC/Vendor");
        etSearch.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etSearch.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        etSearch.setTypeface(OledFonts.profont(ctx));
        etSearch.setTextSize(11);
        etSearch.setSingleLine(true);
        etSearch.setBackgroundResource(R.drawable.bg_oled_badge);
        etSearch.setPadding(dp(7), dp(4), dp(7), dp(4));
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                searchQuery = s != null ? s.toString().trim().toLowerCase(Locale.US) : "";
                pushPointsToMap();
            }
        });
        midRow.addView(etSearch, new LinearLayout.LayoutParams(0, dp(28), 1f));
        root.addView(midRow);
        rebuildLayerChips();

        // 3. Summary line
        tvMapSummary = new TextView(ctx);
        tvMapSummary.setText("Load a Wardrive CSV or tap + Merge Atlas to build a regional city/state map");
        tvMapSummary.setTextSize(11f);
        tvMapSummary.setTypeface(OledFonts.profont(ctx));
        tvMapSummary.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tvMapSummary.setPadding(dp(2), dp(3), dp(2), dp(3));
        root.addView(tvMapSummary);

        // 4. Category Filter Chips (with Flock/ALPR highlight)
        HorizontalScrollView fltScroll = new HorizontalScrollView(ctx);
        fltScroll.setHorizontalScrollBarEnabled(false);
        filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        fltScroll.addView(filterRow);
        LinearLayout.LayoutParams fltLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fltLp.bottomMargin = dp(5);
        root.addView(fltScroll, fltLp);
        rebuildFilterChips();

        // 5. Interactive Multi-Layer Leaflet Canvas + Offline Radar WebView
        webView = new WebView(ctx);
        webView.setBackgroundColor(Color.parseColor("#000507"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setBuiltInZoomControls(false);
        webView.loadDataWithBaseURL("https://fieldhub.local/", buildMapHtml(), "text/html", "UTF-8", null);
        pageReady = true;

        LinearLayout mapFrame = new LinearLayout(ctx);
        mapFrame.setBackgroundResource(R.drawable.bg_oled_panel);
        mapFrame.setPadding(dp(1), dp(1), dp(1), dp(1));
        mapFrame.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        root.addView(mapFrame, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Auto-load newest saved Atlas if present, otherwise newest local wardrive CSV
        autoLoadInitialMap();

        return root;
    }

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
    public void onPhoneGpsUpdated(FieldhubModels.PhoneGpsState gps) {
        lastGps = gps;
        if (pageReady && webView != null && gps.hasFix) {
            String js = String.format(Locale.US, "if(window.fhSetGps) fhSetGps(%.7f, %.7f, %.1f);",
                    gps.latitude, gps.longitude, gps.accuracy);
            webView.evaluateJavascript(js, null);
        }
    }

    /** Public hook called from CapturesFragment to immediately plot a saved CSV file. */
    public void loadCsvFile(File csvFile) {
        if (csvFile == null || !csvFile.exists()) return;
        try (FileInputStream fis = new FileInputStream(csvFile)) {
            List<ExportHelper.MapPoint> pts = ExportHelper.parseWigleCsv(fis, ouiDb);
            loadedPoints.clear();
            loadedPoints.addAll(pts);
            loadedName = csvFile.getName();
            loadedSessionCount = 1;
            loadedIsAtlas = false;
            activeCategory = "All";
            rebuildFilterChips();
            pushPointsToMap();
            Toast.makeText(requireContext(), "Loaded " + pts.size() + " pins from " + loadedName, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(requireContext(), "CSV parse error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    /** Plot GPS-tagged cellular towers & anomalies collected by Non-Root Cell Guard. */
    public void loadCellPoints(List<ExportHelper.MapPoint> pts) {
        if (getContext() == null) return;
        if (pts == null || pts.isEmpty()) {
            Toast.makeText(requireContext(),
                    "No GPS-tagged cell towers yet — enable Cell Guard + Location/Wardrive first",
                    Toast.LENGTH_LONG).show();
            return;
        }
        loadedPoints.clear();
        loadedPoints.addAll(pts);
        loadedName = "Cell Guard Towers";
        loadedSessionCount = 1;
        loadedIsAtlas = false;
        activeCategory = "All";
        rebuildFilterChips();
        pushPointsToMap();
        Toast.makeText(requireContext(), "Plotted " + pts.size() + " cell tower(s) & anomalies", Toast.LENGTH_SHORT).show();
    }

    private void loadAtlas(AtlasManager.AtlasData atlas) {
        if (atlas == null) return;
        loadedPoints.clear();
        loadedPoints.addAll(atlas.points);
        loadedName = atlas.name;
        loadedSessionCount = atlas.sessions.size();
        loadedIsAtlas = true;
        activeCategory = "All";
        rebuildFilterChips();
        pushPointsToMap();
    }

    private void autoLoadInitialMap() {
        if (ble == null) return;
        List<AtlasManager.AtlasSummary> atlases = atlasManager.listAtlases();
        if (!atlases.isEmpty()) {
            try {
                AtlasManager.AtlasData d = atlasManager.loadAtlasFile(atlases.get(0).file);
                loadedPoints.clear();
                loadedPoints.addAll(d.points);
                loadedName = d.name;
                loadedSessionCount = d.sessions.size();
                loadedIsAtlas = true;
                rebuildFilterChips();
                webView.postDelayed(this::pushPointsToMap, 600);
                return;
            } catch (Exception ignored) {}
        }
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if ("wardrive".equals(lf.kind) && lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                File f = new File(lf.path);
                if (f.exists() && f.length() > 160) {
                    try (FileInputStream fis = new FileInputStream(f)) {
                        loadedPoints.clear();
                        loadedPoints.addAll(ExportHelper.parseWigleCsv(fis, ouiDb));
                        loadedName = f.getName();
                        loadedSessionCount = 1;
                        loadedIsAtlas = false;
                        rebuildFilterChips();
                        webView.postDelayed(this::pushPointsToMap, 600);
                    } catch (Exception ignored) {}
                }
                break;
            }
        }
    }

    /** Multi-session Regional Wardrive Atlas builder: merge any selected CSVs into a persistent Atlas. */
    private void showMergeAtlasDialog() {
        Context ctx = requireContext();
        List<FieldhubModels.LocalLogFile> csvs = new ArrayList<>();
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if ("wardrive".equals(lf.kind) && lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                csvs.add(lf);
            }
        }
        if (csvs.isEmpty()) {
            new AlertDialog.Builder(ctx)
                    .setTitle("Create Regional Atlas")
                    .setMessage("No local wardrive CSVs found yet.\nYou can import an external CSV directly into a new Regional Atlas.")
                    .setPositiveButton("Pick External CSV", (d, w) ->
                            mergeExternalCsvPicker.launch(new String[]{"text/csv", "text/comma-separated-values", "text/plain", "*/*"}))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }

        String[] labels = new String[csvs.size()];
        boolean[] checked = new boolean[csvs.size()];
        for (int i = 0; i < csvs.size(); i++) {
            labels[i] = csvs.get(i).name + " (" + (csvs.get(i).size / 1024) + " KB)";
            checked[i] = true; // Select all sessions by default for 1-tap city/region merge
        }

        new AlertDialog.Builder(ctx)
                .setTitle("Select Wardrive Sessions to Merge")
                .setMultiChoiceItems(labels, checked, (d, which, isChecked) -> checked[which] = isChecked)
                .setPositiveButton("Next: Name Atlas", (d, w) -> {
                    List<File> selected = new ArrayList<>();
                    for (int i = 0; i < csvs.size(); i++) {
                        if (checked[i]) selected.add(new File(csvs.get(i).path));
                    }
                    if (selected.isEmpty()) {
                        Toast.makeText(ctx, "Select at least one CSV session", Toast.LENGTH_SHORT).show();
                        return;
                    }
                    promptAtlasNameAndMerge(selected, null, null);
                })
                .setNeutralButton("+ External CSV", (d, w) ->
                        mergeExternalCsvPicker.launch(new String[]{"text/csv", "text/comma-separated-values", "text/plain", "*/*"}))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void promptAtlasNameAndMerge(@Nullable List<File> localFiles,
                                         @Nullable Uri externalUri,
                                         @Nullable String externalLabel) {
        Context ctx = requireContext();
        EditText et = new EditText(ctx);
        et.setTypeface(OledFonts.profont(ctx));
        et.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        et.setHint("e.g. Downtown_Atlas or Home_County");
        et.setText(loadedIsAtlas ? loadedName : "Regional_Atlas");
        et.setPadding(dp(16), dp(12), dp(16), dp(12));

        new AlertDialog.Builder(ctx)
                .setTitle("Save / Append to Regional Atlas")
                .setMessage("Using an existing Atlas name appends new sessions and deduplicates MACs automatically.")
                .setView(et)
                .setPositiveButton("Merge & Plot", (d, w) -> {
                    String name = et.getText() != null ? et.getText().toString().trim() : "Regional_Atlas";
                    if (name.isEmpty()) name = "Regional_Atlas";
                    final String finalName = name;
                    Toast.makeText(ctx, "Merging sessions & resolving IEEE OUIs...", Toast.LENGTH_SHORT).show();
                    new Thread(() -> {
                        try {
                            AtlasManager.AtlasData merged;
                            if (externalUri != null) {
                                try (InputStream is = ctx.getContentResolver().openInputStream(externalUri)) {
                                    merged = atlasManager.mergeStream(finalName, externalLabel, is);
                                }
                            } else {
                                merged = atlasManager.mergeCsvFiles(finalName, localFiles);
                            }
                            if (getActivity() != null) {
                                getActivity().runOnUiThread(() -> {
                                    loadAtlas(merged);
                                    Toast.makeText(ctx, "Atlas '" + merged.name + "': "
                                            + merged.points.size() + " unique MACs across "
                                            + merged.sessions.size() + " session(s)", Toast.LENGTH_LONG).show();
                                });
                            }
                        } catch (Exception e) {
                            if (getActivity() != null) {
                                getActivity().runOnUiThread(() ->
                                        Toast.makeText(ctx, "Atlas merge error: " + e.getMessage(), Toast.LENGTH_LONG).show());
                            }
                        }
                    }, "fieldhub-atlas-merge").start();
                })
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void showAtlasPickerDialog() {
        Context ctx = requireContext();
        List<AtlasManager.AtlasSummary> list = atlasManager.listAtlases();
        if (list.isEmpty()) {
            Toast.makeText(ctx, "No saved Atlases yet — tap '+ Merge Atlas' to build one", Toast.LENGTH_LONG).show();
            return;
        }
        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.US);
        String[] rows = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            AtlasManager.AtlasSummary s = list.get(i);
            String flockTag = s.flockCount > 0 ? (" · " + s.flockCount + " FLOCK") : "";
            rows[i] = String.format(Locale.US, "%s\n%d unique MACs · %d sessions%s · %s",
                    s.name, s.pointCount, s.sessionCount, flockTag, fmt.format(new Date(s.updatedMs)));
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Saved Regional Atlases (" + list.size() + ")")
                .setItems(rows, (d, which) -> {
                    AtlasManager.AtlasSummary sel = list.get(which);
                    showAtlasActionsDialog(sel);
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private void showAtlasActionsDialog(AtlasManager.AtlasSummary sel) {
        Context ctx = requireContext();
        new AlertDialog.Builder(ctx)
                .setTitle("Atlas: " + sel.name)
                .setMessage(sel.pointCount + " unique MACs merged across " + sel.sessionCount + " wardrive session(s).")
                .setPositiveButton("Open on Map", (d, w) -> {
                    try {
                        loadAtlas(atlasManager.loadAtlasFile(sel.file));
                    } catch (Exception e) {
                        Toast.makeText(ctx, "Load failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Delete Atlas", (d, w) -> {
                    atlasManager.deleteAtlas(sel.name);
                    Toast.makeText(ctx, "Deleted Atlas " + sel.name, Toast.LENGTH_SHORT).show();
                })
                .setNeutralButton("Cancel", null)
                .show();
    }

    private void showLocalCsvPicker() {
        Context ctx = requireContext();
        List<FieldhubModels.LocalLogFile> csvs = new ArrayList<>();
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if ("wardrive".equals(lf.kind) && lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                csvs.add(lf);
            }
        }
        if (csvs.isEmpty()) {
            Toast.makeText(ctx, "No local wardrive CSVs yet — start Wardrive or tap Drop CSV", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[csvs.size()];
        for (int i = 0; i < csvs.size(); i++) {
            names[i] = csvs.get(i).name + " (" + csvs.get(i).size + " B)";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Select Single Wardrive CSV")
                .setItems(names, (d, which) -> loadCsvFile(new File(csvs.get(which).path)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handleExternalCsvPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) return;
        Context ctx = getContext();
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return;
            List<ExportHelper.MapPoint> pts = ExportHelper.parseWigleCsv(is, ouiDb);
            loadedPoints.clear();
            loadedPoints.addAll(pts);
            loadedName = FileUploadHelper.getDisplayName(ctx, uri, "imported_wardrive.csv");
            loadedSessionCount = 1;
            loadedIsAtlas = false;
            activeCategory = "All";
            rebuildFilterChips();
            pushPointsToMap();
            Toast.makeText(ctx, "Overlay loaded: " + pts.size() + " geocoded points", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(ctx, "CSV import error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void handleMergeExternalCsvPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) return;
        String label = FileUploadHelper.getDisplayName(getContext(), uri, "external_wardrive.csv");
        promptAtlasNameAndMerge(null, uri, label);
    }

    private List<ExportHelper.MapPoint> filteredPoints() {
        List<ExportHelper.MapPoint> out = new ArrayList<>();
        for (ExportHelper.MapPoint p : loadedPoints) {
            if (!"All".equals(activeCategory) && !activeCategory.equals(p.category)) continue;
            if (!searchQuery.isEmpty()) {
                boolean match = (p.ssid != null && p.ssid.toLowerCase(Locale.US).contains(searchQuery))
                        || (p.mac != null && p.mac.toLowerCase(Locale.US).contains(searchQuery))
                        || (p.vendor != null && p.vendor.toLowerCase(Locale.US).contains(searchQuery))
                        || (p.category != null && p.category.toLowerCase(Locale.US).contains(searchQuery));
                if (!match) continue;
            }
            out.add(p);
        }
        return out;
    }

    private void exportOverlay(String fmt) {
        Context ctx = requireContext();
        List<ExportHelper.MapPoint> pts = filteredPoints();
        if (pts.isEmpty()) {
            Toast.makeText(ctx, "Load a CSV or Atlas with GPS points first", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File dir = ble.getLocalLogger().getStorageDir();
            File exported;
            String mime;
            String title;
            if ("kml".equals(fmt)) {
                exported = ExportHelper.exportKml(dir, loadedName, pts);
                mime = "application/vnd.google-earth.kml+xml";
                title = "KML";
            } else if ("gpx".equals(fmt)) {
                exported = ExportHelper.exportGpx(dir, loadedName, pts);
                mime = "application/gpx+xml";
                title = "GPX";
            } else {
                exported = ExportHelper.exportWigleCsv(dir, loadedName, pts);
                mime = "text/csv";
                title = "Merged WiGLE CSV";
            }
            ble.getLocalLogger().exportToDownloads(exported, mime);
            ble.refreshLocalFiles();

            new AlertDialog.Builder(ctx)
                    .setTitle(title + " Exported")
                    .setMessage("Saved " + exported.getName() + " (" + pts.size()
                            + " waypoints) to Captures & Downloads/FIELDHUB.")
                    .setPositiveButton("Open / Share", (d, w) -> shareFile(ctx, exported, mime))
                    .setNegativeButton("Done", null)
                    .show();
        } catch (Exception e) {
            Toast.makeText(ctx, "Export failed: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void shareFile(Context ctx, File f, String mime) {
        try {
            Uri uri = FileProvider.getUriForFile(ctx, ctx.getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(mime);
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "Share " + f.getName()));
        } catch (Exception e) {
            Toast.makeText(ctx, "Share error: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void rebuildLayerChips() {
        if (layerRow == null || getContext() == null) return;
        Context ctx = getContext();
        layerRow.removeAllViews();
        for (String[] pair : LAYERS) {
            String id = pair[0];
            String label = pair[1];
            boolean sel = id.equals(activeLayer);
            MaterialButton b = smallBtn(ctx, label, sel ? R.color.fh_primary : R.color.fh_surface_alt);
            b.setOnClickListener(v -> {
                activeLayer = id;
                rebuildLayerChips();
                if (pageReady && webView != null) {
                    webView.evaluateJavascript("if(window.fhSetLayer) fhSetLayer('" + id + "');", null);
                }
            });
            layerRow.addView(b);
        }
    }

    private void rebuildFilterChips() {
        if (filterRow == null || getContext() == null) return;
        Context ctx = getContext();
        filterRow.removeAllViews();
        for (String cat : CATEGORIES) {
            int cnt = 0;
            if ("All".equals(cat)) cnt = loadedPoints.size();
            else {
                for (ExportHelper.MapPoint p : loadedPoints) if (cat.equals(p.category)) cnt++;
            }
            boolean sel = cat.equals(activeCategory);
            int col = sel ? R.color.fh_primary : R.color.fh_surface_alt;
            if (("Flock".equals(cat) || "CellAlert".equals(cat)) && (sel || cnt > 0)) col = R.color.fh_red;
            else if (sel && "Cell".equals(cat)) col = R.color.fh_primary;
            else if (sel && "IoT".equals(cat)) col = R.color.fh_green;
            else if (sel && "UAS".equals(cat)) col = R.color.fh_amber;
            else if (sel && "Camera".equals(cat)) col = R.color.fh_red;

            String prefix = "Flock".equals(cat) ? "FLOCK "
                    : ("CellAlert".equals(cat) ? "CELL ALERT " : (cat + " "));
            String label = prefix + "(" + cnt + ")";
            MaterialButton b = smallBtn(ctx, label, col);
            b.setOnClickListener(v -> {
                activeCategory = cat;
                rebuildFilterChips();
                pushPointsToMap();
            });
            filterRow.addView(b);
        }
    }

    private void pushPointsToMap() {
        List<ExportHelper.MapPoint> pts = filteredPoints();
        if (tvMapSummary != null) {
            String tag = loadedIsAtlas
                    ? String.format(Locale.US, "ATLAS [%s] (%d sessions)", loadedName, loadedSessionCount)
                    : loadedName;
            tvMapSummary.setText(String.format(Locale.US, "%s · %d/%d pins [%s]",
                    tag, pts.size(), loadedPoints.size(), activeCategory));
        }
        if (!pageReady || webView == null) return;
        try {
            JSONArray arr = new JSONArray();
            for (ExportHelper.MapPoint p : pts) {
                JSONObject o = new JSONObject();
                o.put("mac", p.mac);
                o.put("ssid", p.ssid);
                o.put("ch", p.channel);
                o.put("rssi", p.rssi);
                o.put("lat", p.lat);
                o.put("lon", p.lon);
                o.put("cat", p.category);
                o.put("vendor", p.vendor);
                o.put("seen", p.seen);
                o.put("auth", p.auth);
                arr.put(o);
            }
            String js = "if(window.fhLoadPoints) fhLoadPoints(" + arr.toString() + ");";
            webView.evaluateJavascript(js, null);
            if (lastGps.hasFix) {
                String gjs = String.format(Locale.US, "if(window.fhSetGps) fhSetGps(%.7f, %.7f, %.1f);",
                        lastGps.latitude, lastGps.longitude, lastGps.accuracy);
                webView.evaluateJavascript(gjs, null);
            }
        } catch (Exception ignored) {}
    }

    private String buildMapHtml() {
        return "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1,user-scalable=no'>"
                + "<link rel='stylesheet' href='https://unpkg.com/leaflet@1.9.4/dist/leaflet.css'/>"
                + "<style>"
                + "html,body{margin:0;padding:0;width:100%;height:100%;background:#000507;color:#9BF8FF;font-family:monospace;overflow:hidden}"
                + "#map,#radar{position:absolute;inset:0;width:100%;height:100%}"
                + "#radar{display:none}"
                + ".cyan-tiles .leaflet-tile-pane{filter:sepia(100%) hue-rotate(148deg) saturate(260%) brightness(0.86) contrast(1.18);}"
                + ".leaflet-popup-content-wrapper,.leaflet-popup-tip{background:#040D11;color:#9BF8FF;border:1px solid #00E5FF;font-family:monospace;font-size:11px;}"
                + "#hud{position:absolute;left:8px;bottom:8px;z-index:999;background:rgba(0,8,12,0.92);border:1px solid #0F5E72;border-radius:4px;padding:6px 8px;font-size:11px;color:#9BF8FF;max-width:92%}"
                + "#badge{position:absolute;right:8px;top:8px;z-index:999;background:rgba(4,13,17,0.92);border:1px solid #0F5E72;border-radius:4px;padding:3px 7px;font-size:10px;color:#00E5FF}"
                + "</style></head><body class='cyan-tiles'>"
                + "<div id='map'></div><canvas id='radar'></canvas>"
                + "<div id='badge'>OLED Cyan Map...</div>"
                + "<div id='hud'>Tap any pin to inspect SSID, MAC, IEEE Vendor, Cell Tower, RSSI & sightings</div>"
                + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js' async onload='initLeaflet()' onerror='initOffline()'></script>"
                + "<script>"
                + "const COLORS={Flock:'#FF2A3C',CellAlert:'#FF2A3C',Cell:'#18FFFF',IoT:'#00F5D4',UAS:'#FFB000',Camera:'#FF5E7E',Router:'#00E5FF',Other:'#3C9AB0'};"
                + "let pts=[],gps=null,mode='boot',lmap=null,canvasRenderer=null,layer=null,tileLayer=null,gpsDot=null,wantedLayer='cyan';"
                + "function tileUrl(id){"
                + "  if(id==='osm')return 'https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png';"
                + "  if(id==='sat')return 'https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}';"
                + "  return 'https://{s}.basemaps.cartocdn.com/dark_all/{z}/{x}/{y}{r}.png';"
                + "}"
                + "function applyTileLayer(id){"
                + "  wantedLayer=id;"
                + "  if(id==='radar'){initOffline(true);return;}"
                + "  if(typeof L==='undefined'){initOffline(true);return;}"
                + "  document.getElementById('radar').style.display='none';"
                + "  document.getElementById('map').style.display='block';"
                + "  document.body.className=(id==='cyan')?'cyan-tiles':'';"
                + "  if(!lmap){initLeaflet();return;}"
                + "  mode='leaflet';"
                + "  if(tileLayer)lmap.removeLayer(tileLayer);"
                + "  tileLayer=L.tileLayer(tileUrl(id),{maxZoom:19,attribution:''}).addTo(lmap);"
                + "  document.getElementById('badge').textContent=(id==='cyan'?'OLED Cyan':id==='sat'?'Satellite':'Street OSM');"
                + "  lmap.invalidateSize();render();"
                + "}"
                + "function initLeaflet(){"
                + "  if(typeof L==='undefined'){initOffline(false);return;}"
                + "  if(wantedLayer==='radar'){initOffline(true);return;}"
                + "  mode='leaflet';"
                + "  canvasRenderer=L.canvas({padding:0.5});"
                + "  lmap=L.map('map',{zoomControl:true,preferCanvas:true}).setView([39.5,-98.35],4);"
                + "  tileLayer=L.tileLayer(tileUrl(wantedLayer),{maxZoom:19,attribution:''}).addTo(lmap);"
                + "  layer=L.layerGroup().addTo(lmap);"
                + "  document.getElementById('badge').textContent=(wantedLayer==='cyan'?'OLED Cyan':wantedLayer==='sat'?'Satellite':'Street OSM');"
                + "  render();"
                + "}"
                + "function initOffline(forced){"
                + "  if(!forced && mode==='leaflet')return;mode='offline';"
                + "  document.getElementById('map').style.display='none';"
                + "  document.getElementById('radar').style.display='block';"
                + "  document.getElementById('badge').textContent='Offline Radar';"
                + "  render();"
                + "}"
                + "setTimeout(()=>{if(mode==='boot')initOffline(false);},2800);"
                + "window.fhSetLayer=function(id){applyTileLayer(id);};"
                + "window.fhLoadPoints=function(arr){pts=arr||[];render();};"
                + "window.fhSetGps=function(lat,lon,acc){gps={lat,lon,acc};render();};"
                + "function render(){"
                + "  if(mode==='leaflet'&&lmap&&layer){"
                + "    layer.clearLayers();const bounds=[];"
                + "    pts.forEach(p=>{"
                + "      const isAlert=(p.cat==='Flock'||p.cat==='CellAlert');"
                + "      const col=COLORS[p.cat]||COLORS.Other;"
                + "      const m=L.circleMarker([p.lat,p.lon],{renderer:canvasRenderer,radius:isAlert?7.5:(p.cat==='Cell'?6.2:5),color:isAlert?'#FFFFFF':(p.cat==='Cell'?'#FFFFFF':'#000507'),weight:isAlert?2:1.2,fillColor:col,fillOpacity:0.92});"
                + "      const vnd=p.vendor?(' · '+p.vendor):'';"
                + "      const sn=p.seen>1?(' · '+p.seen+'x'):'';"
                + "      m.bindPopup('<b>'+(p.ssid||'(hidden)')+'</b><br>'+p.mac+vnd+'<br>'+p.cat+' · '+p.rssi+' dBm'+sn+'<br>'+p.auth+'<br>'+p.lat.toFixed(6)+', '+p.lon.toFixed(6));"
                + "      m.on('click',()=>{document.getElementById('hud').textContent=(p.ssid||p.mac)+' | '+p.mac+vnd+' | '+p.rssi+' dBm'+sn+' ['+p.cat+']';});"
                + "      m.addTo(layer);bounds.push([p.lat,p.lon]);"
                + "    });"
                + "    if(gps){if(gpsDot)layer.removeLayer(gpsDot);gpsDot=L.circleMarker([gps.lat,gps.lon],{renderer:canvasRenderer,radius:7,color:'#FFFFFF',weight:2,fillColor:'#18FFFF',fillOpacity:1}).addTo(layer);bounds.push([gps.lat,gps.lon]);}"
                + "    if(bounds.length>0)lmap.fitBounds(bounds,{padding:[26,26],maxZoom:17});"
                + "  }else if(mode==='offline'){renderCanvas();}"
                + "}"
                + "const cv=document.getElementById('radar');const ctx=cv.getContext('2d');let screenPts=[];"
                + "function renderCanvas(){"
                + "  const w=cv.width=window.innerWidth,h=cv.height=window.innerHeight;"
                + "  ctx.fillStyle='#000507';ctx.fillRect(0,0,w,h);"
                + "  ctx.strokeStyle='#0B3948';ctx.lineWidth=1;"
                + "  for(let x=0;x<w;x+=40){ctx.beginPath();ctx.moveTo(x,0);ctx.lineTo(x,h);ctx.stroke();}"
                + "  for(let y=0;y<h;y+=40){ctx.beginPath();ctx.moveTo(0,y);ctx.lineTo(w,y);ctx.stroke();}"
                + "  screenPts=[];"
                + "  const all=pts.slice();if(gps)all.push({lat:gps.lat,lon:gps.lon,_gps:true});"
                + "  if(!all.length){ctx.fillStyle='#3C9AB0';ctx.font='13px monospace';ctx.fillText('OLED Offline Radar ready — load CSV, Cells, or + Merge Atlas',18,h/2);return;}"
                + "  let minLat=90,maxLat=-90,minLon=180,maxLon=-180;"
                + "  all.forEach(p=>{if(p.lat<minLat)minLat=p.lat;if(p.lat>maxLat)maxLat=p.lat;if(p.lon<minLon)minLon=p.lon;if(p.lon>maxLon)maxLon=p.lon;});"
                + "  const dLat=Math.max(0.0005,maxLat-minLat),dLon=Math.max(0.0005,maxLon-minLon);const pad=34;"
                + "  pts.forEach(p=>{"
                + "    const x=pad+((p.lon-minLon)/dLon)*(w-pad*2),y=h-pad-((p.lat-minLat)/dLat)*(h-pad*2);"
                + "    const isAlert=(p.cat==='Flock'||p.cat==='CellAlert');"
                + "    ctx.beginPath();ctx.arc(x,y,isAlert?6.8:(p.cat==='Cell'?5.8:4.8),0,Math.PI*2);ctx.fillStyle=COLORS[p.cat]||COLORS.Other;ctx.fill();"
                + "    ctx.strokeStyle=(isAlert||p.cat==='Cell')?'#FFF':'#000507';ctx.lineWidth=1.4;ctx.stroke();"
                + "    screenPts.push({x,y,p});"
                + "  });"
                + "  if(gps){const gx=pad+((gps.lon-minLon)/dLon)*(w-pad*2),gy=h-pad-((gps.lat-minLat)/dLat)*(h-pad*2);"
                + "    ctx.beginPath();ctx.arc(gx,gy,7,0,Math.PI*2);ctx.fillStyle='#18FFFF';ctx.fill();ctx.strokeStyle='#FFF';ctx.lineWidth=2;ctx.stroke();}"
                + "}"
                + "cv.addEventListener('click',e=>{"
                + "  const r=cv.getBoundingClientRect(),x=e.clientX-r.left,y=e.clientY-r.top;"
                + "  let best=null,bd=24;screenPts.forEach(s=>{const d=Math.hypot(s.x-x,s.y-y);if(d<bd){bd=d;best=s.p;}});"
                + "  if(best)document.getElementById('hud').textContent=(best.ssid||best.mac)+' | '+best.mac+(best.vendor?' · '+best.vendor:'')+' | Ch '+best.ch+' | '+best.rssi+' dBm ['+best.cat+']';"
                + "});"
                + "window.addEventListener('resize',()=>{if(mode==='offline')renderCanvas();});"
                + "</script></body></html>";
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
        b.setPadding(dp(8), dp(2), dp(8), dp(2));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
