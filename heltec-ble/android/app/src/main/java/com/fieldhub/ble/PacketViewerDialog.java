package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Pure-Java Built-In .pcap Packet Viewer & Hex/ASCII Inspector for FIELDHUB v3.1.1.
 *
 * Parses standard libpcap files (raw IEEE 802.11, 802.11 RadioTap, and Ethernet) locally on-device
 * with zero external libraries:
 * - Decodes Beacons (SSID + Channel), Probe Req/Resp, Deauth/Disassoc reason codes, Auth/Assoc,
 *   and 802.1X EAPOL 4-Way Handshake frames (M1 / M2 / M3 / M4 + PMKID detection).
 * - Resolves Src / Dst / BSSID via the offline 46,521-entry IEEE OUI database.
 * - Filter chips (All, EAPOL, Beacon, Probe, Deauth, Data), search box, and tap-to-inspect Hex+ASCII view.
 */
public final class PacketViewerDialog {

    private static final int MAX_PACKETS = 5000;

    public static final class PacketRecord {
        public int index;
        public double relSec;
        public int length;
        public String category = "Other"; // EAPOL, Beacon, Probe, Deauth, Mgmt, Data, Eth
        public String tag = "";           // e.g. "EAPOL M2", "Beacon", "Deauth"
        public String src = "";
        public String dst = "";
        public String bssid = "";
        public String srcVendor = "";
        public String ssid = "";
        public int channel = 0;
        public String summary = "";
        public byte[] raw;
    }

    private static final class ParseReport {
        String linkName = "802.11";
        int totalPackets = 0;
        int eapolCount = 0;
        int beaconCount = 0;
        int probeCount = 0;
        int deauthCount = 0;
        int dataCount = 0;
        boolean truncated = false;
        final List<PacketRecord> packets = new ArrayList<>();
    }

    private PacketViewerDialog() {}

    public static void show(Context ctx, File pcapFile) {
        if (pcapFile == null || !pcapFile.exists()) {
            Toast.makeText(ctx, "PCAP file not found", Toast.LENGTH_SHORT).show();
            return;
        }
        float d = ctx.getResources().getDisplayMetrics().density;
        LocalOuiDatabase ouiDb = LocalOuiDatabase.get(ctx);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        root.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));

        TextView tvStats = new TextView(ctx);
        tvStats.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
        tvStats.setTextSize(11.5f);
        tvStats.setTextColor(ContextCompat.getColor(ctx, R.color.fh_oled_glow));
        tvStats.setBackgroundResource(R.drawable.bg_oled_panel);
        tvStats.setPadding(Math.round(8 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
        tvStats.setText("Parsing " + pcapFile.getName() + " (" + pcapFile.length() + " B)...");
        root.addView(tvStats);

        HorizontalScrollView chipScroll = new HorizontalScrollView(ctx);
        chipScroll.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(ctx);
        chipRow.setOrientation(LinearLayout.HORIZONTAL);
        chipRow.setPadding(0, Math.round(6 * d), 0, Math.round(4 * d));
        chipScroll.addView(chipRow);
        root.addView(chipScroll);

        EditText etFilter = new EditText(ctx);
        etFilter.setHint("Search MAC, SSID, Vendor, EAPOL...");
        etFilter.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        etFilter.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        etFilter.setTypeface(OledFonts.profont(ctx));
        etFilter.setTextSize(11.5f);
        etFilter.setSingleLine(true);
        etFilter.setBackgroundResource(R.drawable.bg_oled_badge);
        etFilter.setPadding(Math.round(8 * d), Math.round(5 * d), Math.round(8 * d), Math.round(5 * d));
        LinearLayout.LayoutParams etLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        etLp.bottomMargin = Math.round(6 * d);
        root.addView(etFilter, etLp);

        ListView listView = new ListView(ctx);
        listView.setBackgroundResource(R.drawable.bg_oled_panel);
        listView.setDividerHeight(Math.round(1 * d));
        LinearLayout.LayoutParams lvLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(380 * d));
        root.addView(listView, lvLp);

        final List<PacketRecord> visible = new ArrayList<>();
        final String[] activeCat = {"All"};
        final String[] query = {""};
        final ParseReport[] reportHolder = {null};

        ArrayAdapter<PacketRecord> adapter = new ArrayAdapter<PacketRecord>(ctx, 0, visible) {
            @NonNull
            @Override
            public View getView(int position, @Nullable View convertView, @NonNull ViewGroup parent) {
                LinearLayout row;
                TextView tvTop;
                TextView tvBot;
                if (convertView instanceof LinearLayout) {
                    row = (LinearLayout) convertView;
                    tvTop = (TextView) row.getChildAt(0);
                    tvBot = (TextView) row.getChildAt(1);
                } else {
                    row = new LinearLayout(ctx);
                    row.setOrientation(LinearLayout.VERTICAL);
                    row.setPadding(Math.round(8 * d), Math.round(5 * d), Math.round(8 * d), Math.round(5 * d));
                    tvTop = new TextView(ctx);
                    tvTop.setTypeface(OledFonts.profont(ctx), Typeface.BOLD);
                    tvTop.setTextSize(11.5f);
                    tvBot = new TextView(ctx);
                    tvBot.setTypeface(OledFonts.profont(ctx));
                    tvBot.setTextSize(10.5f);
                    tvBot.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
                    row.addView(tvTop);
                    row.addView(tvBot);
                }
                PacketRecord p = getItem(position);
                if (p != null) {
                    int colorRes = "EAPOL".equals(p.category) ? R.color.fh_green
                            : "Deauth".equals(p.category) ? R.color.fh_red
                            : "Beacon".equals(p.category) ? R.color.fh_primary
                            : "Probe".equals(p.category) ? R.color.fh_amber : R.color.fh_text;
                    tvTop.setTextColor(ContextCompat.getColor(ctx, colorRes));
                    tvTop.setText(String.format(Locale.US, "#%d  +%.3fs  [%s]  %dB",
                            p.index, p.relSec, p.tag, p.length));
                    String vnd = (p.srcVendor != null && !p.srcVendor.isEmpty()) ? (" (" + p.srcVendor + ")") : "";
                    tvBot.setText(p.src + vnd + " -> " + p.dst
                            + (p.summary.isEmpty() ? "" : ("\n" + p.summary)));
                }
                return row;
            }
        };
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < visible.size()) {
                showHexInspector(ctx, visible.get(position), ouiDb);
            }
        });

        Runnable applyFilter = () -> {
            visible.clear();
            ParseReport rep = reportHolder[0];
            if (rep != null) {
                for (PacketRecord p : rep.packets) {
                    if (!"All".equals(activeCat[0]) && !activeCat[0].equals(p.category)) continue;
                    if (!query[0].isEmpty()) {
                        String hay = (p.tag + " " + p.src + " " + p.dst + " " + p.bssid + " "
                                + p.srcVendor + " " + p.ssid + " " + p.summary).toLowerCase(Locale.US);
                        if (!hay.contains(query[0])) continue;
                    }
                    visible.add(p);
                }
            }
            adapter.notifyDataSetChanged();
        };

        String[] cats = {"All", "EAPOL", "Beacon", "Probe", "Deauth", "Data"};
        Runnable[] rebuildChips = {null};
        rebuildChips[0] = () -> {
            chipRow.removeAllViews();
            ParseReport rep = reportHolder[0];
            for (String c : cats) {
                int cnt = 0;
                if (rep != null) {
                    if ("All".equals(c)) cnt = rep.packets.size();
                    else if ("EAPOL".equals(c)) cnt = rep.eapolCount;
                    else if ("Beacon".equals(c)) cnt = rep.beaconCount;
                    else if ("Probe".equals(c)) cnt = rep.probeCount;
                    else if ("Deauth".equals(c)) cnt = rep.deauthCount;
                    else if ("Data".equals(c)) cnt = rep.dataCount;
                }
                boolean sel = c.equals(activeCat[0]);
                int col = sel ? R.color.fh_primary : R.color.fh_surface_alt;
                if (sel && "EAPOL".equals(c)) col = R.color.fh_green;
                else if (sel && "Deauth".equals(c)) col = R.color.fh_red;
                MaterialButton b = new MaterialButton(ctx);
                b.setText(c + " (" + cnt + ")");
                b.setAllCaps(false);
                b.setTextSize(10.5f);
                OledFonts.styleOledButton(b, ctx, col);
                b.setMinHeight(0);
                b.setMinimumHeight(Math.round(28 * d));
                b.setMinWidth(0);
                b.setMinimumWidth(0);
                b.setInsetTop(0);
                b.setInsetBottom(0);
                b.setPadding(Math.round(8 * d), Math.round(2 * d), Math.round(8 * d), Math.round(2 * d));
                LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                blp.rightMargin = Math.round(4 * d);
                b.setLayoutParams(blp);
                b.setOnClickListener(v -> {
                    activeCat[0] = c;
                    rebuildChips[0].run();
                    applyFilter.run();
                });
                chipRow.addView(b);
            }
        };

        etFilter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable s) {
                query[0] = s != null ? s.toString().trim().toLowerCase(Locale.US) : "";
                applyFilter.run();
            }
        });

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle("PCAP Viewer · " + pcapFile.getName())
                .setView(root)
                .setNegativeButton("Close", null)
                .create();
        dialog.show();

        // Parse asynchronously off the main thread
        Handler main = new Handler(Looper.getMainLooper());
        new Thread(() -> {
            try {
                ouiDb.ensureLoaded();
                ParseReport rep = parsePcap(pcapFile, ouiDb);
                main.post(() -> {
                    reportHolder[0] = rep;
                    tvStats.setText(String.format(Locale.US,
                            "%s · %d pkts%s · EAPOL:%d · Bcn:%d · Probe:%d · Deauth:%d · Data:%d\nTap any packet for Hex + ASCII payload",
                            rep.linkName, rep.totalPackets, rep.truncated ? "+" : "",
                            rep.eapolCount, rep.beaconCount, rep.probeCount, rep.deauthCount, rep.dataCount));
                    rebuildChips[0].run();
                    applyFilter.run();
                });
            } catch (Exception e) {
                main.post(() -> tvStats.setText("PCAP parse error: " + e.getMessage()));
            }
        }, "fieldhub-pcap-parse").start();
    }

    private static void showHexInspector(Context ctx, PacketRecord p, LocalOuiDatabase ouiDb) {
        float d = ctx.getResources().getDisplayMetrics().density;
        StringBuilder meta = new StringBuilder();
        meta.append(String.format(Locale.US, "Frame #%d · +%.4fs · %d bytes · [%s]\n",
                p.index, p.relSec, p.length, p.tag));
        meta.append("SRC   : ").append(p.src).append(vendorSuffix(ouiDb, p.src)).append('\n');
        meta.append("DST   : ").append(p.dst).append(vendorSuffix(ouiDb, p.dst)).append('\n');
        if (!p.bssid.isEmpty()) {
            meta.append("BSSID : ").append(p.bssid).append(vendorSuffix(ouiDb, p.bssid)).append('\n');
        }
        if (!p.ssid.isEmpty()) meta.append("SSID  : ").append(p.ssid).append('\n');
        if (p.channel > 0) meta.append("CH    : ").append(p.channel).append('\n');
        if (!p.summary.isEmpty()) meta.append("INFO  : ").append(p.summary).append('\n');

        String hexDump = formatHexDump(p.raw);

        ScrollView sv = new ScrollView(ctx);
        sv.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_terminal_bg));
        TextView tv = new TextView(ctx);
        tv.setTypeface(OledFonts.profont(ctx));
        tv.setTextSize(10.5f);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setTextIsSelectable(true);
        tv.setPadding(Math.round(10 * d), Math.round(8 * d), Math.round(10 * d), Math.round(8 * d));
        tv.setText(meta + "\n--- HEX + ASCII PAYLOAD ---\n" + hexDump);
        sv.addView(tv);

        new AlertDialog.Builder(ctx)
                .setTitle("Packet #" + p.index + " · " + p.tag)
                .setView(sv)
                .setPositiveButton("Copy Hex", (dg, w) -> {
                    ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                    if (cm != null) {
                        cm.setPrimaryClip(ClipData.newPlainText("FIELDHUB Packet Hex", hexDump));
                        Toast.makeText(ctx, "Hex dump copied", Toast.LENGTH_SHORT).show();
                    }
                })
                .setNegativeButton("Close", null)
                .show();
    }

    private static String vendorSuffix(LocalOuiDatabase ouiDb, String mac) {
        if (mac == null || mac.length() < 8 || "FF:FF:FF:FF:FF:FF".equalsIgnoreCase(mac)) {
            return "FF:FF:FF:FF:FF:FF".equalsIgnoreCase(mac) ? " (Broadcast)" : "";
        }
        FieldhubModels.OuiLookupResult r = ouiDb.lookup(mac);
        if (r != null && r.vendor != null && !r.vendor.startsWith("Unassigned") && !r.vendor.startsWith("Invalid")) {
            return " (" + r.vendor + ")";
        }
        return "";
    }

    private static ParseReport parsePcap(File f, LocalOuiDatabase ouiDb) throws Exception {
        ParseReport rep = new ParseReport();
        try (DataInputStream dis = new DataInputStream(new BufferedInputStream(new FileInputStream(f), 32768))) {
            byte[] gh = new byte[24];
            dis.readFully(gh);

            boolean littleEndian;
            int m0 = gh[0] & 0xFF, m1 = gh[1] & 0xFF, m2 = gh[2] & 0xFF, m3 = gh[3] & 0xFF;
            if ((m0 == 0xD4 && m1 == 0xC3 && m2 == 0xB2 && m3 == 0xA1)
                    || (m0 == 0x4D && m1 == 0x3C && m2 == 0xB2 && m3 == 0xA1)) {
                littleEndian = true;
            } else if ((m0 == 0xA1 && m1 == 0xB2 && m2 == 0xC3 && m3 == 0xD4)
                    || (m0 == 0xA1 && m1 == 0xB2 && m2 == 0x3C && m3 == 0x4D)) {
                littleEndian = false;
            } else {
                throw new IllegalArgumentException("Not a valid libpcap file (bad magic header)");
            }
            boolean nano = (m0 == 0x4D || m3 == 0x4D);
            int linkType = readU32(gh, 20, littleEndian);
            rep.linkName = (linkType == 105) ? "IEEE 802.11"
                    : (linkType == 127) ? "802.11 RadioTap"
                    : (linkType == 1) ? "Ethernet" : ("LinkType " + linkType);

            double firstTs = -1.0;
            byte[] ph = new byte[16];
            int idx = 0;

            while (true) {
                int r = readFullyOrEof(dis, ph);
                if (r < 16) break;
                long tsSec = readU32(ph, 0, littleEndian) & 0xFFFFFFFFL;
                long tsSub = readU32(ph, 4, littleEndian) & 0xFFFFFFFFL;
                int inclLen = readU32(ph, 8, littleEndian);
                if (inclLen < 0 || inclLen > 65535) break;

                byte[] payload = new byte[inclLen];
                if (readFullyOrEof(dis, payload) < inclLen) break;

                idx++;
                rep.totalPackets++;
                if (rep.packets.size() >= MAX_PACKETS) {
                    rep.truncated = true;
                    continue;
                }

                double ts = tsSec + tsSub / (nano ? 1e9 : 1e6);
                if (firstTs < 0) firstTs = ts;

                PacketRecord rec = new PacketRecord();
                rec.index = idx;
                rec.relSec = Math.max(0.0, ts - firstTs);
                rec.length = inclLen;
                rec.raw = payload;

                if (linkType == 105) {
                    decode80211(rec, payload, 0, ouiDb);
                } else if (linkType == 127 && payload.length >= 4) {
                    int rtLen = (payload[2] & 0xFF) | ((payload[3] & 0xFF) << 8);
                    if (rtLen >= 4 && rtLen < payload.length) {
                        decode80211(rec, payload, rtLen, ouiDb);
                    } else {
                        rec.tag = "RadioTap";
                        rec.summary = "Truncated RadioTap header";
                    }
                } else if (linkType == 1 && payload.length >= 14) {
                    decodeEthernet(rec, payload, ouiDb);
                } else {
                    rec.tag = "Raw";
                    rec.summary = inclLen + " bytes";
                }

                switch (rec.category) {
                    case "EAPOL":  rep.eapolCount++; break;
                    case "Beacon": rep.beaconCount++; break;
                    case "Probe":  rep.probeCount++; break;
                    case "Deauth": rep.deauthCount++; break;
                    case "Data":   rep.dataCount++; break;
                }
                rep.packets.add(rec);
            }
        }
        return rep;
    }

    private static void decodeEthernet(PacketRecord rec, byte[] b, LocalOuiDatabase ouiDb) {
        rec.dst = macAt(b, 0);
        rec.src = macAt(b, 6);
        int et = ((b[12] & 0xFF) << 8) | (b[13] & 0xFF);
        rec.category = (et == 0x888E) ? "EAPOL" : "Data";
        rec.tag = (et == 0x0800) ? "IPv4" : (et == 0x0806) ? "ARP" : (et == 0x86DD) ? "IPv6"
                : (et == 0x888E) ? "EAPOL" : String.format(Locale.US, "Eth 0x%04X", et);
        rec.srcVendor = shortVendor(ouiDb, rec.src);
    }

    private static void decode80211(PacketRecord rec, byte[] b, int off, LocalOuiDatabase ouiDb) {
        int len = b.length - off;
        if (len < 10) {
            rec.tag = "Short 802.11";
            return;
        }
        int fc0 = b[off] & 0xFF;
        int fc1 = b[off + 1] & 0xFF;
        int type = (fc0 >> 2) & 0x03;
        int subtype = (fc0 >> 4) & 0x0F;
        boolean toDs = (fc1 & 0x01) != 0;
        boolean fromDs = (fc1 & 0x02) != 0;

        String a1 = len >= 10 ? macAt(b, off + 4) : "";
        String a2 = len >= 16 ? macAt(b, off + 10) : "";
        String a3 = len >= 22 ? macAt(b, off + 16) : "";

        if (!toDs && !fromDs) {
            rec.dst = a1; rec.src = a2; rec.bssid = a3;
        } else if (!toDs) {
            rec.dst = a1; rec.bssid = a2; rec.src = a3;
        } else if (!fromDs) {
            rec.bssid = a1; rec.src = a2; rec.dst = a3;
        } else {
            rec.dst = a1; rec.src = a2; rec.bssid = a3;
        }
        rec.srcVendor = shortVendor(ouiDb, rec.src);

        if (type == 0) {
            // Management frames
            switch (subtype) {
                case 8:
                    rec.category = "Beacon";
                    rec.tag = "Beacon";
                    parseIes(rec, b, off + 36);
                    rec.summary = "SSID=\"" + (rec.ssid.isEmpty() ? "<hidden>" : rec.ssid) + "\""
                            + (rec.channel > 0 ? (" · Ch " + rec.channel) : "");
                    break;
                case 4:
                    rec.category = "Probe";
                    rec.tag = "Probe Req";
                    parseIes(rec, b, off + 24);
                    rec.summary = rec.ssid.isEmpty() ? "Wildcard Probe" : ("Probing \"" + rec.ssid + "\"");
                    break;
                case 5:
                    rec.category = "Probe";
                    rec.tag = "Probe Resp";
                    parseIes(rec, b, off + 36);
                    rec.summary = "SSID=\"" + (rec.ssid.isEmpty() ? "<hidden>" : rec.ssid) + "\""
                            + (rec.channel > 0 ? (" · Ch " + rec.channel) : "");
                    break;
                case 12:
                    rec.category = "Deauth";
                    rec.tag = "Deauth";
                    if (len >= 26) {
                        int reason = (b[off + 24] & 0xFF) | ((b[off + 25] & 0xFF) << 8);
                        rec.summary = "Reason code " + reason;
                    }
                    break;
                case 10:
                    rec.category = "Deauth";
                    rec.tag = "Disassoc";
                    if (len >= 26) {
                        int reason = (b[off + 24] & 0xFF) | ((b[off + 25] & 0xFF) << 8);
                        rec.summary = "Reason code " + reason;
                    }
                    break;
                case 11:
                    rec.category = "Mgmt";
                    rec.tag = "Auth";
                    break;
                case 0:
                case 1:
                    rec.category = "Mgmt";
                    rec.tag = (subtype == 0) ? "Assoc Req" : "Assoc Resp";
                    break;
                default:
                    rec.category = "Mgmt";
                    rec.tag = "Mgmt(" + subtype + ")";
                    break;
            }
        } else if (type == 1) {
            rec.category = "Other";
            rec.tag = (subtype == 13) ? "ACK" : (subtype == 11) ? "RTS" : (subtype == 12) ? "CTS" : "Ctrl(" + subtype + ")";
        } else if (type == 2) {
            rec.category = "Data";
            rec.tag = ((subtype & 0x08) != 0) ? "QoS Data" : "Data";
            int hdrLen = 24 + ((toDs && fromDs) ? 6 : 0) + ((subtype & 0x08) != 0 ? 2 : 0);
            int llc = off + hdrLen;
            // Detect LLC/SNAP + 0x888E (802.1X EAPOL Key Handshake)
            if (llc + 8 < b.length
                    && (b[llc] & 0xFF) == 0xAA && (b[llc + 1] & 0xFF) == 0xAA
                    && (b[llc + 2] & 0xFF) == 0x03
                    && (b[llc + 6] & 0xFF) == 0x88 && (b[llc + 7] & 0xFF) == 0x8E) {
                rec.category = "EAPOL";
                int eap = llc + 8;
                if (eap + 7 <= b.length) {
                    int keyInfo = ((b[eap + 5] & 0xFF) << 8) | (b[eap + 6] & 0xFF);
                    boolean ack = (keyInfo & 0x0080) != 0;
                    boolean mic = (keyInfo & 0x0100) != 0;
                    boolean secure = (keyInfo & 0x0200) != 0;
                    boolean install = (keyInfo & 0x0040) != 0;
                    String msg = (ack && !mic) ? "M1 (ANonce)"
                            : (!ack && mic && !secure) ? "M2 (SNonce+MIC)"
                            : (ack && mic && install) ? "M3 (GTK+MIC)"
                            : (!ack && mic && secure) ? "M4 (Confirm)" : "Key";
                    rec.tag = "EAPOL " + msg.split(" ")[0];
                    boolean hasPmkid = (ack && !mic && containsPmkidKde(b, eap));
                    rec.summary = "4-Way Handshake " + msg + (hasPmkid ? " + PMKID" : "")
                            + " · BSSID " + rec.bssid;
                } else {
                    rec.tag = "EAPOL";
                    rec.summary = "802.1X Authentication frame";
                }
            } else if ((fc1 & 0x40) != 0) {
                rec.summary = "Protected (WPA/WPA2/WPA3 encrypted)";
            }
        } else {
            rec.tag = "Type " + type;
        }
    }

    private static boolean containsPmkidKde(byte[] b, int start) {
        for (int i = start; i + 6 < b.length; i++) {
            if ((b[i] & 0xFF) == 0xDD && (b[i + 1] & 0xFF) >= 0x14
                    && (b[i + 2] & 0xFF) == 0x00 && (b[i + 3] & 0xFF) == 0x0F
                    && (b[i + 4] & 0xFF) == 0xAC && (b[i + 5] & 0xFF) == 0x04) {
                return true;
            }
        }
        return false;
    }

    private static void parseIes(PacketRecord rec, byte[] b, int pos) {
        while (pos + 2 <= b.length) {
            int tag = b[pos] & 0xFF;
            int tlen = b[pos + 1] & 0xFF;
            pos += 2;
            if (pos + tlen > b.length) break;
            if (tag == 0 && tlen > 0 && tlen <= 32 && rec.ssid.isEmpty()) {
                rec.ssid = sanitizeAscii(b, pos, tlen);
            } else if (tag == 3 && tlen == 1) {
                rec.channel = b[pos] & 0xFF;
            }
            pos += tlen;
        }
    }

    private static String sanitizeAscii(byte[] b, int off, int len) {
        String raw = new String(b, off, len, StandardCharsets.UTF_8);
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            sb.append((c >= 32 && c < 127) ? c : '.');
        }
        return sb.toString();
    }

    private static String shortVendor(LocalOuiDatabase ouiDb, String mac) {
        if (mac == null || mac.length() < 8 || "FF:FF:FF:FF:FF:FF".equalsIgnoreCase(mac)) return "";
        FieldhubModels.OuiLookupResult r = ouiDb.lookup(mac);
        if (r == null || r.vendor == null || r.vendor.startsWith("Unassigned")
                || r.vendor.startsWith("Invalid") || r.vendor.startsWith("Private")) return "";
        return r.vendor.length() > 18 ? r.vendor.substring(0, 18) : r.vendor;
    }

    private static String macAt(byte[] b, int off) {
        if (off + 6 > b.length) return "";
        return String.format(Locale.US, "%02X:%02X:%02X:%02X:%02X:%02X",
                b[off] & 0xFF, b[off + 1] & 0xFF, b[off + 2] & 0xFF,
                b[off + 3] & 0xFF, b[off + 4] & 0xFF, b[off + 5] & 0xFF);
    }

    private static String formatHexDump(byte[] data) {
        if (data == null || data.length == 0) return "(empty)";
        StringBuilder sb = new StringBuilder();
        int cap = Math.min(data.length, 1024);
        for (int i = 0; i < cap; i += 16) {
            sb.append(String.format(Locale.US, "%04X: ", i));
            StringBuilder ascii = new StringBuilder(16);
            for (int j = 0; j < 16; j++) {
                if (i + j < cap) {
                    int v = data[i + j] & 0xFF;
                    sb.append(String.format(Locale.US, "%02X ", v));
                    ascii.append((v >= 32 && v < 127) ? (char) v : '.');
                } else {
                    sb.append("   ");
                }
            }
            sb.append("| ").append(ascii).append('\n');
        }
        if (data.length > cap) {
            sb.append(String.format(Locale.US, "... (%d more bytes truncated)\n", data.length - cap));
        }
        return sb.toString();
    }

    private static int readU32(byte[] b, int off, boolean le) {
        if (le) {
            return (b[off] & 0xFF)
                    | ((b[off + 1] & 0xFF) << 8)
                    | ((b[off + 2] & 0xFF) << 16)
                    | ((b[off + 3] & 0xFF) << 24);
        }
        return ((b[off] & 0xFF) << 24)
                | ((b[off + 1] & 0xFF) << 16)
                | ((b[off + 2] & 0xFF) << 8)
                | (b[off + 3] & 0xFF);
    }

    private static int readFullyOrEof(DataInputStream dis, byte[] buf) throws Exception {
        int got = 0;
        while (got < buf.length) {
            int n = dis.read(buf, got, buf.length - got);
            if (n < 0) return got;
            got += n;
        }
        return got;
    }
}
