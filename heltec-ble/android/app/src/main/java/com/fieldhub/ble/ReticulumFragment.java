package com.fieldhub.ble;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Bundle;
import android.text.InputType;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.*;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Reticulum 915 MHz US Band LoRa + optional Wi-Fi UDP tab:
 * live node status/hash, peer discovery, message delivery receipts, and SX1262/KCT8103L radio config.
 */
public class ReticulumFragment extends Fragment implements FieldhubBleManager.Listener {

    private FieldhubBleManager ble;
    private TextView tvNodeSummary;
    private TextView tvNodeHash;
    private LinearLayout peersBox;
    private LinearLayout msgsBox;
    private EditText etTo;
    private EditText etMsg;

    private Switch swRadioOn;
    private Switch swWifiUdp;
    private EditText etFreq;
    private Spinner spBw;
    private Spinner spSf;
    private Spinner spCr;
    private EditText etPower;
    private boolean radioFormPopulated = false;

    private static final String[] BW_OPTS = {"125", "250", "500"};
    private static final String[] SF_OPTS = {"7", "8", "9", "10", "11", "12"};
    private static final String[] CR_OPTS = {"5", "6", "7", "8"};

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container, @Nullable Bundle savedInstanceState) {
        Context ctx = requireContext();
        ble = FieldhubBleManager.get(ctx);

        ScrollView scroll = new ScrollView(ctx);
        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(12), dp(10), dp(12), dp(16));
        scroll.addView(root);

        // Node summary card
        LinearLayout nodeCard = card(ctx);
        nodeCard.addView(sectionTitle(ctx, "Reticulum Node (915 MHz US LoRa)"));
        tvNodeSummary = bodyText(ctx, "Waiting for Heltec Reticulum state...");
        nodeCard.addView(tvNodeSummary);

        tvNodeHash = bodyText(ctx, "Hash: --");
        tvNodeHash.setTypeface(Typeface.MONOSPACE);
        tvNodeHash.setTextColor(ContextCompat.getColor(ctx, R.color.fh_primary));
        tvNodeHash.setOnClickListener(v -> {
            String h = ble.getLatestNet().hash;
            if (!h.isEmpty()) {
                ClipboardManager cm = (ClipboardManager) ctx.getSystemService(Context.CLIPBOARD_SERVICE);
                if (cm != null) {
                    cm.setPrimaryClip(ClipData.newPlainText("RNS Hash", h));
                    Toast.makeText(ctx, "Copied node hash", Toast.LENGTH_SHORT).show();
                }
            }
        });
        nodeCard.addView(tvNodeHash);

        LinearLayout nodeBtns = new LinearLayout(ctx);
        nodeBtns.setOrientation(LinearLayout.HORIZONTAL);
        MaterialButton btnAnnounce = actionBtn(ctx, "Announce", R.color.fh_primary);
        btnAnnounce.setOnClickListener(v -> ble.sendControl("fh announce"));
        MaterialButton btnRefresh = actionBtn(ctx, "Refresh", R.color.fh_surface_alt);
        btnRefresh.setOnClickListener(v -> ble.sendControl("fh net"));
        nodeBtns.addView(btnAnnounce);
        nodeBtns.addView(btnRefresh);
        nodeCard.addView(nodeBtns);
        root.addView(nodeCard);

        // Peers & Messaging card
        LinearLayout msgCard = card(ctx);
        msgCard.addView(sectionTitle(ctx, "Peers (tap to select)"));
        peersBox = new LinearLayout(ctx);
        peersBox.setOrientation(LinearLayout.VERTICAL);
        msgCard.addView(peersBox);

        etTo = darkEdit(ctx, "Destination hash (32 hex chars)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        etTo.setTypeface(Typeface.MONOSPACE);
        msgCard.addView(etTo);

        etMsg = darkEdit(ctx, "Message (1-200 chars)", InputType.TYPE_CLASS_TEXT);
        msgCard.addView(etMsg);

        MaterialButton btnSend = actionBtn(ctx, "Send Message", R.color.fh_green);
        btnSend.setOnClickListener(v -> {
            String to = etTo.getText().toString().trim();
            String msg = etMsg.getText().toString().trim();
            if (to.length() != 32) {
                Toast.makeText(ctx, "Select a peer or enter 32-char hex hash", Toast.LENGTH_SHORT).show();
                return;
            }
            if (msg.isEmpty()) return;
            ble.sendControl("fh send " + to + " " + msg);
            etMsg.setText("");
        });
        msgCard.addView(btnSend);

        msgCard.addView(sectionTitle(ctx, "Recent Messages"));
        msgsBox = new LinearLayout(ctx);
        msgsBox.setOrientation(LinearLayout.VERTICAL);
        msgCard.addView(msgsBox);
        root.addView(msgCard);

        // Radio Settings card
        LinearLayout radioCard = card(ctx);
        radioCard.addView(sectionTitle(ctx, "915 MHz US Band Radio Settings (SX1262 + KCT8103L)"));

        TextView warn = bodyText(ctx, "ATTACH 915 MHz ANTENNA BEFORE TURNING RADIO ON. Transmitting without an antenna can damage the PA.");
        warn.setTextColor(ContextCompat.getColor(ctx, R.color.fh_amber));
        radioCard.addView(warn);

        swRadioOn = new Switch(ctx);
        swRadioOn.setText("LoRa Radio Enabled");
        swRadioOn.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swRadioOn.setPadding(0, dp(6), 0, dp(6));
        radioCard.addView(swRadioOn);

        swWifiUdp = new Switch(ctx);
        swWifiUdp.setText("Optional Wi-Fi UDP (when Wi-Fi idle)");
        swWifiUdp.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        swWifiUdp.setPadding(0, dp(4), 0, dp(6));
        radioCard.addView(swWifiUdp);

        radioCard.addView(fieldLabel(ctx, "Frequency MHz (US ISM: 902.0 - 928.0)"));
        etFreq = darkEdit(ctx, "915.0", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        etFreq.setText("915.0");
        radioCard.addView(etFreq);

        radioCard.addView(fieldLabel(ctx, "Bandwidth (kHz)"));
        spBw = darkSpinner(ctx, BW_OPTS);
        radioCard.addView(spBw);

        radioCard.addView(fieldLabel(ctx, "Spreading Factor (7 - 12)"));
        spSf = darkSpinner(ctx, SF_OPTS);
        spSf.setSelection(1); // SF8 default
        radioCard.addView(spSf);

        radioCard.addView(fieldLabel(ctx, "Coding Rate (5 - 8)"));
        spCr = darkSpinner(ctx, CR_OPTS);
        radioCard.addView(spCr);

        radioCard.addView(fieldLabel(ctx, "SX1262 Drive Power dBm (-9 to 10; KCT8103L PA adds gain)"));
        etPower = darkEdit(ctx, "2", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_SIGNED);
        etPower.setText("2");
        radioCard.addView(etPower);

        MaterialButton btnSaveRadio = actionBtn(ctx, "Save Radio Settings & Restart Heltec", R.color.fh_primary);
        btnSaveRadio.setOnClickListener(v -> saveRadioSettings());
        radioCard.addView(btnSaveRadio);
        root.addView(radioCard);

        return scroll;
    }

    private void saveRadioSettings() {
        int on = swRadioOn.isChecked() ? 1 : 0;
        int udp = swWifiUdp.isChecked() ? 1 : 0;
        String freq = etFreq.getText().toString().trim();
        String bw = BW_OPTS[spBw.getSelectedItemPosition()];
        String sf = SF_OPTS[spSf.getSelectedItemPosition()];
        String cr = CR_OPTS[spCr.getSelectedItemPosition()];
        String pwr = etPower.getText().toString().trim();
        if (freq.isEmpty() || pwr.isEmpty()) {
            Toast.makeText(requireContext(), "Enter frequency and power", Toast.LENGTH_SHORT).show();
            return;
        }
        ble.sendControl(String.format(Locale.US, "fh radio %d %s %s %s %s %s %d",
                on, freq, bw, sf, cr, pwr, udp));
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
    public void onNetUpdated(FieldhubModels.ReticulumState n) {
        if (tvNodeSummary == null || getContext() == null) return;
        Context ctx = getContext();

        StringBuilder sum = new StringBuilder();
        sum.append("Stack: ").append(n.state)
                .append(" · LoRa: ").append(n.lora.toUpperCase(Locale.US))
                .append("\nRX: ").append(n.rx)
                .append(" · TX: ").append(n.tx)
                .append(" (err ").append(n.txerr).append(")");
        if (n.rx > 0) {
            sum.append(String.format(Locale.US, " · RSSI %.1f · SNR %.1f", n.rssi, n.snr));
        }
        if (!n.error.isEmpty()) sum.append("\nError: ").append(n.error);
        tvNodeSummary.setText(sum.toString());
        tvNodeHash.setText("Hash (tap copy): " + (n.hash.isEmpty() ? "--" : n.hash));

        // Peers
        peersBox.removeAllViews();
        if (n.peers.isEmpty()) {
            peersBox.addView(bodyText(ctx, "No peers heard yet. Press Announce on both nodes."));
        } else {
            for (FieldhubModels.Peer p : n.peers) {
                MaterialButton b = actionBtn(ctx,
                        p.name + " · " + p.hash.substring(0, Math.min(8, p.hash.length())) + " (" + p.age + "s ago)",
                        R.color.fh_surface_alt);
                b.setOnClickListener(v -> {
                    etTo.setText(p.hash);
                    ble.sendUiToast("Peer: " + p.name);
                    Toast.makeText(ctx, "Selected " + p.name, Toast.LENGTH_SHORT).show();
                });
                peersBox.addView(b);
            }
        }

        // Messages (newest first)
        msgsBox.removeAllViews();
        if (n.msgs.isEmpty()) {
            msgsBox.addView(bodyText(ctx, "No messages yet."));
        } else {
            List<FieldhubModels.NetMessage> sorted = new ArrayList<>(n.msgs);
            Collections.sort(sorted, (a, b) -> Long.compare(b.id, a.id));
            for (FieldhubModels.NetMessage m : sorted) {
                TextView tv = bodyText(ctx, ("in".equals(m.dir) ? "<- " : "-> ") + m.text + "   [" + m.status + "]");
                tv.setTypeface(Typeface.MONOSPACE);
                int col = "delivered".equals(m.status) || "received".equals(m.status)
                        ? R.color.fh_green : R.color.fh_text;
                tv.setTextColor(ContextCompat.getColor(ctx, col));
                msgsBox.addView(tv);
            }
        }

        if (!radioFormPopulated && !n.state.equals("unknown")) {
            radioFormPopulated = true;
            swRadioOn.setChecked(n.cfg.on);
            swWifiUdp.setChecked(n.cfg.udp);
            etFreq.setText(String.format(Locale.US, "%.3f", n.cfg.freq));
            etPower.setText(String.valueOf(n.cfg.power));
            selectSpinner(spBw, BW_OPTS, String.valueOf((int) Math.round(n.cfg.bw)));
            selectSpinner(spSf, SF_OPTS, String.valueOf(n.cfg.sf));
            selectSpinner(spCr, CR_OPTS, String.valueOf(n.cfg.cr));
        }
    }

    private void selectSpinner(Spinner sp, String[] opts, String val) {
        for (int i = 0; i < opts.length; i++) {
            if (opts[i].equals(val)) { sp.setSelection(i); return; }
        }
    }

    private LinearLayout card(Context ctx) {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));
        l.setPadding(dp(12), dp(10), dp(12), dp(12));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        l.setLayoutParams(lp);
        return l;
    }

    private TextView sectionTitle(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(14);
        tv.setTypeface(null, Typeface.BOLD);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setPadding(0, dp(2), 0, dp(6));
        return tv;
    }

    private TextView fieldLabel(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(12);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        tv.setPadding(0, dp(6), 0, dp(2));
        return tv;
    }

    private TextView bodyText(Context ctx, String text) {
        TextView tv = new TextView(ctx);
        tv.setText(text);
        tv.setTextSize(13);
        tv.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        tv.setPadding(0, dp(2), 0, dp(4));
        return tv;
    }

    private EditText darkEdit(Context ctx, String hint, int inputType) {
        EditText et = new EditText(ctx);
        et.setHint(hint);
        et.setInputType(inputType);
        et.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        et.setHintTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        et.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_bg));
        et.setPadding(dp(10), dp(8), dp(10), dp(8));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(4);
        lp.bottomMargin = dp(4);
        et.setLayoutParams(lp);
        return et;
    }

    private Spinner darkSpinner(Context ctx, String[] items) {
        Spinner sp = new Spinner(ctx);
        ArrayAdapter<String> ad = new ArrayAdapter<>(ctx, android.R.layout.simple_spinner_item, items);
        ad.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        sp.setAdapter(ad);
        return sp;
    }

    private MaterialButton actionBtn(Context ctx, String text, int bgColorRes) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(6);
        lp.topMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private int dp(int v) {
        return Math.round(v * requireContext().getResources().getDisplayMetrics().density);
    }
}
