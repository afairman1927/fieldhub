package com.fieldhub.ble;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.core.content.ContextCompat;

import com.google.android.material.button.MaterialButton;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Post-Scan Last-10 Paged Results viewer (5 items per page) across SSID/AP, MAC/STA, BLE, and IP.
 * Tapping any enumerated target lets the operator focus exclusively on that target, filter the
 * live console to it, inspect OUI/info, launch Foxhunt / CSI Motion / Port Scan, or toggle Watch/Protect.
 */
public final class ScanResultsDialog {
    private ScanResultsDialog() {}

    public interface ConsoleFilterCallback {
        void onSetConsoleFilter(String filterToken, String label);
    }

    public static void show(Context ctx, FieldhubBleManager ble,
                            FieldhubModels.ScanResults results,
                            ConsoleFilterCallback filterCb) {
        float d = ctx.getResources().getDisplayMetrics().density;
        int pad = Math.round(10 * d);

        LinearLayout root = new LinearLayout(ctx);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(pad, Math.round(8 * d), pad, Math.round(8 * d));
        root.setBackgroundColor(ContextCompat.getColor(ctx, R.color.fh_surface));

        TextView tvHdr = new TextView(ctx);
        tvHdr.setTextSize(11.5f);
        tvHdr.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
        root.addView(tvHdr);

        // Filter strip: All | SSID/AP | MAC/STA | BLE | IP
        LinearLayout filterRow = new LinearLayout(ctx);
        filterRow.setOrientation(LinearLayout.HORIZONTAL);
        filterRow.setPadding(0, Math.round(6 * d), 0, Math.round(6 * d));
        root.addView(filterRow);

        ScrollView sv = new ScrollView(ctx);
        LinearLayout listBox = new LinearLayout(ctx);
        listBox.setOrientation(LinearLayout.VERTICAL);
        sv.addView(listBox);
        root.addView(sv, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(310 * d)));

        // Pagination footer (5 per page)
        LinearLayout pageBar = new LinearLayout(ctx);
        pageBar.setOrientation(LinearLayout.HORIZONTAL);
        pageBar.setGravity(Gravity.CENTER_VERTICAL);
        pageBar.setPadding(0, Math.round(6 * d), 0, 0);

        MaterialButton btnPrev = smallBtn(ctx, "< Prev 5", R.color.fh_surface_alt, d);
        TextView tvPage = new TextView(ctx);
        tvPage.setGravity(Gravity.CENTER);
        tvPage.setTextSize(11.5f);
        tvPage.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        tvPage.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text));
        MaterialButton btnNext = smallBtn(ctx, "Next 5 >", R.color.fh_surface_alt, d);
        MaterialButton btnRefresh = smallBtn(ctx, "Refresh", R.color.fh_primary, d);

        pageBar.addView(btnPrev);
        pageBar.addView(tvPage, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        pageBar.addView(btnNext);
        pageBar.addView(btnRefresh);
        root.addView(pageBar);

        AlertDialog dialog = new AlertDialog.Builder(ctx)
                .setTitle("Post-Scan Results (Last 10 · 5/Page)")
                .setView(root)
                .setNegativeButton("Close", null)
                .setNeutralButton("Clear Focus", (dg, w) -> {
                    ble.sendControl("fh focus clear");
                    if (filterCb != null) filterCb.onSetConsoleFilter("", "");
                })
                .create();

        final String[] activeFilter = {"all"};
        final int[] pageIdx = {0};

        final String[][] filterDefs = {
                {"all", "All"},
                {"ap", "SSID (" + results.aps.size() + ")"},
                {"sta", "MAC (" + results.stas.size() + ")"},
                {"ble", "BLE (" + results.ble.size() + ")"},
                {"ip", "IP (" + results.ips.size() + ")"}
        };

        final Runnable[] renderRef = new Runnable[1];

        Runnable rebuildFilterBar = () -> {
            filterRow.removeAllViews();
            for (String[] fd : filterDefs) {
                boolean sel = fd[0].equals(activeFilter[0]);
                MaterialButton b = smallBtn(ctx, fd[1], sel ? R.color.fh_primary : R.color.fh_surface_alt, d);
                b.setOnClickListener(v -> {
                    activeFilter[0] = fd[0];
                    pageIdx[0] = 0;
                    if (renderRef[0] != null) renderRef[0].run();
                });
                filterRow.addView(b);
            }
        };

        renderRef[0] = () -> {
            rebuildFilterBar.run();
            List<FieldhubModels.TargetDevice> pool = new ArrayList<>();
            if ("all".equals(activeFilter[0]) || "ap".equals(activeFilter[0])) pool.addAll(results.aps);
            if ("all".equals(activeFilter[0]) || "sta".equals(activeFilter[0])) pool.addAll(results.stas);
            if ("all".equals(activeFilter[0]) || "ble".equals(activeFilter[0])) pool.addAll(results.ble);
            if ("all".equals(activeFilter[0]) || "ip".equals(activeFilter[0])) pool.addAll(results.ips);

            // Cap to last 10 in current filter
            if (pool.size() > 10) pool = pool.subList(0, 10);

            int total = pool.size();
            int pageCount = Math.max(1, (total + 4) / 5);
            if (pageIdx[0] >= pageCount) pageIdx[0] = pageCount - 1;
            if (pageIdx[0] < 0) pageIdx[0] = 0;

            int start = pageIdx[0] * 5;
            int end = Math.min(total, start + 5);

            tvHdr.setText((results.focus.isEmpty() ? "Tap any entry to inspect or focus only on that target"
                    : ("Focused Target: " + results.focus))
                    + "  ·  Showing " + (total == 0 ? 0 : (start + 1)) + "-" + end + " of " + total);
            tvPage.setText("Page " + (pageIdx[0] + 1) + "/" + pageCount);
            btnPrev.setEnabled(pageIdx[0] > 0);
            btnNext.setEnabled(pageIdx[0] < pageCount - 1);

            listBox.removeAllViews();
            if (total == 0) {
                TextView empty = new TextView(ctx);
                empty.setText("No enumerated targets yet.\nRun scanall, sniffbt, pingscan, or arpscan first, then tap Refresh.");
                empty.setTextSize(12);
                empty.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
                empty.setPadding(pad, pad, pad, pad);
                listBox.addView(empty);
                return;
            }

            for (int idx = start; idx < end; idx++) {
                final FieldhubModels.TargetDevice t = pool.get(idx);
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.VERTICAL);
                row.setBackgroundColor(ContextCompat.getColor(ctx,
                        t.selected ? R.color.fh_primary_dark : R.color.fh_bg));
                row.setPadding(Math.round(8 * d), Math.round(6 * d), Math.round(8 * d), Math.round(6 * d));
                LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rlp.bottomMargin = Math.round(4 * d);
                row.setLayoutParams(rlp);

                String prefix;
                if ("ap".equals(t.kind)) prefix = "[AP #" + t.index + " ch" + t.channel + "] ";
                else if ("sta".equals(t.kind)) prefix = "[STA #" + t.index + "] ";
                else if ("ble".equals(t.kind)) prefix = "[BLE #" + t.index + "] ";
                else prefix = "[IP #" + t.index + "] ";

                StringBuilder title = new StringBuilder(prefix)
                        .append(t.name.isEmpty() ? "<hidden>" : t.name);
                if ("ap".equals(t.kind) || "ble".equals(t.kind)) {
                    title.append("  (").append(t.rssi).append(" dBm)");
                } else if ("sta".equals(t.kind)) {
                    title.append("  (").append(t.packets).append(" pkts)");
                }
                if (t.authCount >= 4) title.append("  [4/4 AUTH!]");
                if (t.isProtected) title.append("  [PROT]");
                if (t.isWatched) title.append("  [WATCH]");

                TextView t1 = new TextView(ctx);
                t1.setText(title.toString());
                t1.setTextSize(12);
                t1.setTypeface(null, Typeface.BOLD);
                int col = t.authCount >= 4 || t.isProtected ? R.color.fh_green
                        : (t.isWatched ? R.color.fh_amber : R.color.fh_text);
                t1.setTextColor(ContextCompat.getColor(ctx, col));
                row.addView(t1);

                String sub = t.mac + (t.vendor.isEmpty() ? "" : (" · " + t.vendor + " · " + t.model + " [" + t.category + "]"));
                TextView t2 = new TextView(ctx);
                t2.setText(sub);
                t2.setTextSize(10.5f);
                t2.setTypeface(Typeface.MONOSPACE);
                t2.setTextColor(ContextCompat.getColor(ctx, R.color.fh_text_muted));
                row.addView(t2);

                row.setOnClickListener(v -> showTargetActions(ctx, ble, t, filterCb, dialog));
                listBox.addView(row);
            }
        };

        btnPrev.setOnClickListener(v -> {
            if (pageIdx[0] > 0) {
                pageIdx[0]--;
                renderRef[0].run();
            }
        });
        btnNext.setOnClickListener(v -> {
            pageIdx[0]++;
            renderRef[0].run();
        });
        btnRefresh.setOnClickListener(v -> {
            ble.sendControl("fh results");
            Toast.makeText(ctx, "Refreshing last 10 scan results...", Toast.LENGTH_SHORT).show();
            dialog.dismiss();
        });

        renderRef[0].run();
        dialog.show();
    }

    private static void showTargetActions(Context ctx, FieldhubBleManager ble,
                                          FieldhubModels.TargetDevice t,
                                          ConsoleFilterCallback filterCb,
                                          AlertDialog parentDialog) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();

        String targetLabel = t.name.isEmpty() ? t.mac : t.name;

        labels.add("Focus ONLY this target on Heltec (fh focus)");
        actions.add(() -> {
            String arg = "ip".equals(t.kind) ? t.mac : String.valueOf(t.index);
            ble.sendControl("fh focus " + t.kind + " " + arg);
            if (filterCb != null) filterCb.onSetConsoleFilter(t.mac, targetLabel);
            parentDialog.dismiss();
        });

        labels.add("Filter Live Console to this MAC / IP only");
        actions.add(() -> {
            if (filterCb != null) filterCb.onSetConsoleFilter(t.mac, targetLabel);
            parentDialog.dismiss();
        });

        if ("ap".equals(t.kind)) {
            labels.add("Inspect AP Info (info -a " + t.index + ")");
            actions.add(() -> {
                ble.sendCliCommand("info -a " + t.index, true);
                parentDialog.dismiss();
            });
            labels.add("Start Haptic Foxhunt (foxhunt -w " + t.index + ")");
            actions.add(() -> {
                ble.sendCliCommand("foxhunt -w " + t.index, true);
                parentDialog.dismiss();
            });
            labels.add("Start CSI Motion Monitor (csimotion start " + t.index + ")");
            actions.add(() -> {
                ble.sendCliCommand("csimotion start " + t.index, true);
                parentDialog.dismiss();
            });
        } else if ("ble".equals(t.kind)) {
            labels.add("Start BLE Foxhunt (foxhunt -b " + t.index + ")");
            actions.add(() -> {
                ble.sendCliCommand("foxhunt -b " + t.index, true);
                parentDialog.dismiss();
            });
        } else if ("ip".equals(t.kind)) {
            labels.add("Port Scan Host (portscan -a -t " + t.index + ")");
            actions.add(() -> {
                ble.sendCliCommand("portscan -a -t " + t.index, true);
                parentDialog.dismiss();
            });
        }

        if (!"ip".equals(t.kind)) {
            labels.add("OUI Vendor/Model Lookup (fh oui " + t.mac + ")");
            actions.add(() -> {
                ble.sendControl("fh oui " + t.mac);
                parentDialog.dismiss();
            });
            labels.add(t.isWatched ? "Remove from Watchlist Alerts" : "Add to Watchlist + LoRa Sentry Alerts");
            actions.add(() -> {
                ble.sendControl("fh watch " + t.mac + " " + (t.isWatched ? "0" : "1") + " " + targetLabel);
                parentDialog.dismiss();
            });
            labels.add(t.isProtected ? "Remove Protected IoT Guardrail" : "Protect IoT Sensor MAC");
            actions.add(() -> {
                ble.sendControl("fh protect " + t.mac + " " + (t.isProtected ? "0" : "1") + " " + targetLabel);
                parentDialog.dismiss();
            });
        }

        new AlertDialog.Builder(ctx)
                .setTitle(targetLabel + "\n" + t.mac)
                .setItems(labels.toArray(new String[0]), (d, which) -> actions.get(which).run())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private static MaterialButton smallBtn(Context ctx, String text, int bgColorRes, float d) {
        MaterialButton b = new MaterialButton(ctx);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(10.5f);
        b.setTextColor(0xFFFFFFFF);
        b.setBackgroundTintList(ContextCompat.getColorStateList(ctx, bgColorRes));
        b.setMinHeight(0);
        b.setMinWidth(0);
        b.setMinimumHeight(Math.round(28 * d));
        b.setMinimumWidth(0);
        b.setInsetTop(0);
        b.setInsetBottom(0);
        b.setPadding(Math.round(8 * d), Math.round(2 * d), Math.round(8 * d), Math.round(2 * d));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = Math.round(4 * d);
        b.setLayoutParams(lp);
        return b;
    }
}
