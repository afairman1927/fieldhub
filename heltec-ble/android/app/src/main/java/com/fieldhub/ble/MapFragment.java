package com.fieldhub.ble;

import android.annotation.SuppressLint;
import android.app.AlertDialog;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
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
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Interactive Wardrive Map Overlay tab for FIELDHUB v2.0.0:
 * - Load any local recorded WiGLE CSV or drop/pick an external CSV from phone storage.
 * - Plots OUI category color-coded pins on OpenStreetMap/Leaflet when online, with an
 *   automatic zero-network HTML5 Canvas Lat/Lon Radar Map fallback when offline in the field.
 * - Displays live Phone GPS dot and exports directly to KML (Google Earth / ATAK) or GPX.
 */
public class MapFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;
    private WebView webView;
    private TextView tvMapSummary;
    private LinearLayout filterRow;

    private final List<ExportHelper.MapPoint> loadedPoints = new ArrayList<>();
    private String loadedName = "wardrive";
    private String activeCategory = "All";
    private FieldhubModels.PhoneGpsState lastGps = new FieldhubModels.PhoneGpsState();
    private boolean pageReady = false;

    private ActivityResultLauncher<String[]> csvPicker;

    private static final String[] CATEGORIES = {"All", "IoT", "UAS", "Camera", "Router", "Other"};

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        csvPicker = registerForActivityResult(
                new ActivityResultContracts.OpenDocument(), this::handleExternalCsvPicked);
    }

    @SuppressLint("SetJavaScriptEnabled")
    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        root.setPadding(dp(8), dp(6), dp(8), dp(6));

        // Top Action Bar: Load Local CSV, Import Phone CSV, Export KML, Export GPX
        HorizontalScrollView btnScroll = new HorizontalScrollView(ctx);
        btnScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout topBtns = new LinearLayout(ctx);
        topBtns.setOrientation(LinearLayout.HORIZONTAL);

        MaterialButton btnLocal = smallBtn(ctx, "Load CSV", R.color.fh_primary);
        btnLocal.setOnClickListener(v -> showLocalCsvPicker());
        MaterialButton btnDrop = smallBtn(ctx, "Drop/Pick CSV", R.color.fh_primary_dark);
        btnDrop.setOnClickListener(v -> csvPicker.launch(new String[]{"text/csv", "text/comma-separated-values", "text/plain", "*/*"}));
        MaterialButton btnKml = smallBtn(ctx, "Export KML", R.color.fh_green);
        btnKml.setOnClickListener(v -> exportOverlay(true));
        MaterialButton btnGpx = smallBtn(ctx, "Export GPX", R.color.fh_amber);
        btnGpx.setOnClickListener(v -> exportOverlay(false));

        topBtns.addView(btnLocal);
        topBtns.addView(btnDrop);
        topBtns.addView(btnKml);
        topBtns.addView(btnGpx);
        btnScroll.addView(topBtns);
        root.addView(btnScroll);

        // Summary line
        tvMapSummary = new TextView(ctx);
        tvMapSummary.setText("Drop or load a Wardrive CSV to overlay detections & export KML/GPX");
        tvMapSummary.setTextSize(11.5f);
        tvMapSummary.setTypeface(Typeface.MONOSPACE);
        tvMapSummary.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tvMapSummary.setPadding(dp(2), dp(4), dp(2), dp(4));
        root.addView(tvMapSummary);

        // Category Filter Chips
        HorizontalScrollView fltScroll = new HorizontalScrollView(ctx);
        fltScroll.setHorizontalScrollBarEnabled(false);
        filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        fltScroll.addView(filterRow);
        LinearLayout.LayoutParams fltLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        fltLp.bottomMargin = dp(6);
        root.addView(fltScroll, fltLp);
        rebuildFilterChips();

        // Interactive Dual-Mode Map WebView (OSM/Leaflet online + Offline Canvas Radar fallback)
        webView = new WebView(ctx);
        webView.setBackgroundColor(Color.parseColor("#070A0E"));
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setAllowFileAccess(false);
        ws.setBuiltInZoomControls(false);
        webView.loadDataWithBaseURL("https://fieldhub.local/", buildMapHtml(), "text/html", "UTF-8", null);
        pageReady = true;

        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        // Auto-load the newest local wardrive CSV if present
        autoLoadNewestCsv();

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
            List<ExportHelper.MapPoint> pts = ExportHelper.parseWigleCsv(fis);
            loadedPoints.clear();
            loadedPoints.addAll(pts);
            loadedName = csvFile.getName();
            activeCategory = "All";
            rebuildFilterChips();
            pushPointsToMap();
            Toast.makeText(requireContext(), "Loaded " + pts.size() + " pins from " + loadedName, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(requireContext(), "CSV parse error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void autoLoadNewestCsv() {
        if (ble == null) return;
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if ("wardrive".equals(lf.kind) && lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                File f = new File(lf.path);
                if (f.exists() && f.length() > 160) {
                    try (FileInputStream fis = new FileInputStream(f)) {
                        loadedPoints.clear();
                        loadedPoints.addAll(ExportHelper.parseWigleCsv(fis));
                        loadedName = f.getName();
                        webView.postDelayed(this::pushPointsToMap, 500);
                    } catch (Exception ignored) {}
                }
                break;
            }
        }
    }

    private void showLocalCsvPicker() {
        Context ctx = requireContext();
        List<FieldhubModels.LocalLogFile> csvs = new ArrayList<>();
        for (FieldhubModels.LocalLogFile lf : ble.getLocalLogger().listLocalFiles()) {
            if (lf.name.toLowerCase(Locale.US).endsWith(".csv")) {
                csvs.add(lf);
            }
        }
        if (csvs.isEmpty()) {
            Toast.makeText(ctx, "No local wardrive CSVs yet — start Wardrive or tap Drop/Pick CSV", Toast.LENGTH_LONG).show();
            return;
        }
        String[] names = new String[csvs.size()];
        for (int i = 0; i < csvs.size(); i++) {
            names[i] = csvs.get(i).name + " (" + csvs.get(i).size + " B)";
        }
        new AlertDialog.Builder(ctx)
                .setTitle("Select Local Wardrive CSV")
                .setItems(names, (d, which) -> loadCsvFile(new File(csvs.get(which).path)))
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void handleExternalCsvPicked(@Nullable Uri uri) {
        if (uri == null || getContext() == null) return;
        Context ctx = getContext();
        try (InputStream is = ctx.getContentResolver().openInputStream(uri)) {
            if (is == null) return;
            List<ExportHelper.MapPoint> pts = ExportHelper.parseWigleCsv(is);
            loadedPoints.clear();
            loadedPoints.addAll(pts);
            loadedName = FileUploadHelper.getDisplayName(ctx, uri, "imported_wardrive.csv");
            activeCategory = "All";
            rebuildFilterChips();
            pushPointsToMap();
            Toast.makeText(ctx, "Overlay loaded: " + pts.size() + " geocoded points", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(ctx, "CSV import error: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private List<ExportHelper.MapPoint> filteredPoints() {
        if ("All".equals(activeCategory)) return loadedPoints;
        List<ExportHelper.MapPoint> out = new ArrayList<>();
        for (ExportHelper.MapPoint p : loadedPoints) {
            if (activeCategory.equals(p.category)) out.add(p);
        }
        return out;
    }

    private void exportOverlay(boolean asKml) {
        Context ctx = requireContext();
        List<ExportHelper.MapPoint> pts = filteredPoints();
        if (pts.isEmpty()) {
            Toast.makeText(ctx, "Load a CSV with GPS points first", Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            File dir = ble.getLocalLogger().getStorageDir();
            File exported = asKml
                    ? ExportHelper.exportKml(dir, loadedName, pts)
                    : ExportHelper.exportGpx(dir, loadedName, pts);
            String mime = asKml ? "application/vnd.google-earth.kml+xml" : "application/gpx+xml";
            ble.getLocalLogger().exportToDownloads(exported, mime);
            ble.refreshLocalFiles();

            new AlertDialog.Builder(ctx)
                    .setTitle((asKml ? "KML" : "GPX") + " Exported")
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
            if (sel && "IoT".equals(cat)) col = R.color.fh_green;
            else if (sel && "UAS".equals(cat)) col = R.color.fh_amber;
            else if (sel && "Camera".equals(cat)) col = R.color.fh_red;

            MaterialButton b = smallBtn(ctx, cat + " (" + cnt + ")", col);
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
            tvMapSummary.setText(String.format(Locale.US, "%s · %d/%d pins plotted [%s]",
                    loadedName, pts.size(), loadedPoints.size(), activeCategory));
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
                + "html,body{margin:0;padding:0;width:100%;height:100%;background:#070A0E;color:#E6EDF3;font-family:monospace;overflow:hidden}"
                + "#map,#radar{position:absolute;inset:0;width:100%;height:100%}"
                + "#radar{display:none}"
                + "#hud{position:absolute;left:8px;bottom:8px;z-index:999;background:rgba(13,17,23,0.88);border:1px solid #30363D;border-radius:6px;padding:6px 8px;font-size:11px;max-width:90%}"
                + "#badge{position:absolute;right:8px;top:8px;z-index:999;background:rgba(22,27,34,0.9);border:1px solid #30363D;border-radius:6px;padding:3px 7px;font-size:10px;color:#8B949E}"
                + "</style></head><body>"
                + "<div id='map'></div><canvas id='radar'></canvas>"
                + "<div id='badge'>Loading map...</div>"
                + "<div id='hud'>Tap any pin to inspect SSID, MAC, Ch & RSSI</div>"
                + "<script src='https://unpkg.com/leaflet@1.9.4/dist/leaflet.js' async onload='initLeaflet()' onerror='initOffline()'></script>"
                + "<script>"
                + "const COLORS={IoT:'#10B981',UAS:'#F59E0B',Camera:'#EF4444',Router:'#3B82F6',Other:'#8B949E'};"
                + "let pts=[],gps=null,mode='boot',lmap=null,layer=null,gpsDot=null;"
                + "function initLeaflet(){"
                + "  if(typeof L==='undefined'){initOffline();return;}"
                + "  mode='leaflet';document.getElementById('badge').textContent='OSM Online';"
                + "  lmap=L.map('map',{zoomControl:true}).setView([39.5,-98.35],4);"
                + "  L.tileLayer('https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png',{maxZoom:19,attribution:'OSM'}).addTo(lmap);"
                + "  layer=L.layerGroup().addTo(lmap);render();"
                + "}"
                + "function initOffline(){"
                + "  if(mode==='leaflet')return;mode='offline';"
                + "  document.getElementById('map').style.display='none';"
                + "  document.getElementById('radar').style.display='block';"
                + "  document.getElementById('badge').textContent='Offline Radar';"
                + "  render();"
                + "}"
                + "setTimeout(()=>{if(mode==='boot')initOffline();},2800);"
                + "window.fhLoadPoints=function(arr){pts=arr||[];render();};"
                + "window.fhSetGps=function(lat,lon,acc){gps={lat,lon,acc};render();};"
                + "function render(){"
                + "  if(mode==='leaflet'&&lmap&&layer){"
                + "    layer.clearLayers();const bounds=[];"
                + "    pts.forEach(p=>{"
                + "      const col=COLORS[p.cat]||COLORS.Other;"
                + "      const m=L.circleMarker([p.lat,p.lon],{radius:6,color:'#0D1117',weight:1.5,fillColor:col,fillOpacity:0.9});"
                + "      m.bindPopup('<b>'+(p.ssid||'(hidden)')+'</b><br>'+p.mac+'<br>'+p.cat+' · Ch '+p.ch+' · '+p.rssi+' dBm<br>'+p.lat.toFixed(6)+', '+p.lon.toFixed(6));"
                + "      m.on('click',()=>{document.getElementById('hud').textContent=(p.ssid||p.mac)+' | '+p.mac+' | Ch '+p.ch+' | '+p.rssi+' dBm ['+p.cat+']';});"
                + "      m.addTo(layer);bounds.push([p.lat,p.lon]);"
                + "    });"
                + "    if(gps){if(gpsDot)layer.removeLayer(gpsDot);gpsDot=L.circleMarker([gps.lat,gps.lon],{radius:7,color:'#FFFFFF',weight:2,fillColor:'#06B6D4',fillOpacity:1}).addTo(layer);bounds.push([gps.lat,gps.lon]);}"
                + "    if(bounds.length>0)lmap.fitBounds(bounds,{padding:[26,26],maxZoom:17});"
                + "  }else if(mode==='offline'){renderCanvas();}"
                + "}"
                + "const cv=document.getElementById('radar');const ctx=cv.getContext('2d');let screenPts=[];"
                + "function renderCanvas(){"
                + "  const w=cv.width=window.innerWidth,h=cv.height=window.innerHeight;"
                + "  ctx.fillStyle='#070A0E';ctx.fillRect(0,0,w,h);"
                + "  ctx.strokeStyle='#1B2430';ctx.lineWidth=1;"
                + "  for(let x=0;x<w;x+=40){ctx.beginPath();ctx.moveTo(x,0);ctx.lineTo(x,h);ctx.stroke();}"
                + "  for(let y=0;y<h;y+=40){ctx.beginPath();ctx.moveTo(0,y);ctx.lineTo(w,y);ctx.stroke();}"
                + "  screenPts=[];"
                + "  const all=pts.slice();if(gps)all.push({lat:gps.lat,lon:gps.lon,_gps:true});"
                + "  if(!all.length){ctx.fillStyle='#8B949E';ctx.font='13px monospace';ctx.fillText('Offline Radar ready — load a CSV or enable Phone GPS',18,h/2);return;}"
                + "  let minLat=90,maxLat=-90,minLon=180,maxLon=-180;"
                + "  all.forEach(p=>{if(p.lat<minLat)minLat=p.lat;if(p.lat>maxLat)maxLat=p.lat;if(p.lon<minLon)minLon=p.lon;if(p.lon>maxLon)maxLon=p.lon;});"
                + "  const dLat=Math.max(0.0005,maxLat-minLat),dLon=Math.max(0.0005,maxLon-minLon);const pad=34;"
                + "  pts.forEach(p=>{"
                + "    const x=pad+((p.lon-minLon)/dLon)*(w-pad*2),y=h-pad-((p.lat-minLat)/dLat)*(h-pad*2);"
                + "    ctx.beginPath();ctx.arc(x,y,5.5,0,Math.PI*2);ctx.fillStyle=COLORS[p.cat]||COLORS.Other;ctx.fill();"
                + "    ctx.strokeStyle='#0D1117';ctx.lineWidth=1.5;ctx.stroke();"
                + "    screenPts.push({x,y,p});"
                + "  });"
                + "  if(gps){const gx=pad+((gps.lon-minLon)/dLon)*(w-pad*2),gy=h-pad-((gps.lat-minLat)/dLat)*(h-pad*2);"
                + "    ctx.beginPath();ctx.arc(gx,gy,7,0,Math.PI*2);ctx.fillStyle='#06B6D4';ctx.fill();ctx.strokeStyle='#FFF';ctx.lineWidth=2;ctx.stroke();}"
                + "}"
                + "cv.addEventListener('click',e=>{"
                + "  const r=cv.getBoundingClientRect(),x=e.clientX-r.left,y=e.clientY-r.top;"
                + "  let best=null,bd=24;screenPts.forEach(s=>{const d=Math.hypot(s.x-x,s.y-y);if(d<bd){bd=d;best=s.p;}});"
                + "  if(best)document.getElementById('hud').textContent=(best.ssid||best.mac)+' | '+best.mac+' | Ch '+best.ch+' | '+best.rssi+' dBm ['+best.cat+']';"
                + "});"
                + "window.addEventListener('resize',()=>{if(mode==='offline')renderCanvas();});"
                + "</script></body></html>";
    }

    private MaterialButton smallBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(11);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(dp(30));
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

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
