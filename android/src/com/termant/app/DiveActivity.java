package com.termant.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;
import com.termant.app.dive.DiveData;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** An isolated, offline viewer. Original XML files are copied into private app storage. */
public final class DiveActivity extends Activity {
    private static final int PICK = 711, MAX_DIVES = 100;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final List<Entry> entries = new ArrayList<>();
    private LinearLayout body;
    private TextView status, importButton;
    private File directory;
    private boolean busy;
    private int selected;
    private static final class Entry {
        final File file; final DiveData dive;
        Entry(File f, DiveData d) { file = f; dive = d; }
    }
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        Theme.apply(this);
        directory = new File(getFilesDir(), "dive-log");
        LinearLayout root = new LinearLayout(this); root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(Theme.bg());
        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        android.widget.ImageView back = Ui.iconButton(this, R.drawable.ic_back, "Back to chat", Theme.text(), 48, 22);
        back.setOnClickListener(v -> finish()); header.addView(back);
        TextView title = label("Dive log", Ui.TITLE, Theme.text()); title.setTypeface(Ui.medium());
        header.addView(title, new LinearLayout.LayoutParams(0, dp(56), 1)); root.addView(header);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        body = new LinearLayout(this); body.setOrientation(LinearLayout.VERTICAL); body.setPadding(dp(18), dp(8), dp(18), dp(24));
        scroll.addView(body); root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1)); setContentView(root);
        load("Loading dive log…");
    }
    private int dp(float n) { return Ui.dp(this, n); }
    private TextView label(String text, float size, int color) {
        TextView view = new TextView(this); view.setText(text); view.setTextSize(size); view.setTextColor(color); view.setGravity(Gravity.CENTER_VERTICAL); return view;
    }
    private void line(String text, float size, int color) {
        TextView v = label(text, size, color); v.setPadding(0, dp(8), 0, dp(8)); body.addView(v);
    }
    private void load(String message) {
        busy = true; render(message);
        worker.execute(() -> {
            List<Entry> loaded = new ArrayList<>(); int failed = 0;
            File[] files = directory.listFiles((dir, name) -> name.endsWith(".xml"));
            if (files != null) for (File file : files) {
                try (InputStream in = new FileInputStream(file)) { loaded.add(new Entry(file, DiveData.parse(read(in)))); }
                catch (Exception e) { failed++; }
            }
            Collections.sort(loaded, Comparator.comparing(a -> a.dive.start));
            final int bad = failed;
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                entries.clear(); entries.addAll(loaded); selected = Math.min(selected, Math.max(0, entries.size()-1)); busy = false;
                render(bad == 0 ? (message.endsWith("…") ? "" : message) : bad + " saved file(s) could not be read; originals were kept.");
            });
        });
    }
    private void render(String message) {
        body.removeAllViews();
        line("Your Suunto dives, on this device", Ui.BODY, Theme.muted());
        importButton = Ui.primaryButton(this, "Import Suunto XML");
        importButton.setEnabled(!busy); importButton.setAlpha(busy ? 0.5f : 1f); importButton.setOnClickListener(v -> pick());
        body.addView(importButton, new LinearLayout.LayoutParams(-1, dp(48)));
        status = label(message, Ui.SMALL, Theme.muted()); status.setPadding(0, dp(8), 0, dp(8)); body.addView(status);
        if (entries.isEmpty()) { line("Choose one or more Suunto XML files to see dive profiles and trends. Private copies stay on this device. No dives are filtered by mode or depth.", Ui.BODY, Theme.text()); return; }
        line(entries.size() + " dive" + (entries.size() == 1 ? "" : "s") + " · all modes and depths", Ui.TITLE, Theme.text());
        List<String> names = new ArrayList<>();
        for (Entry e : entries) names.add(e.dive.start.replace('T', ' ') + "  ·  " + fmt(e.dive.maxDepth) + " m");
        Spinner spinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, names);
        spinner.setAdapter(adapter); spinner.setSelection(selected); spinner.setEnabled(!busy); spinner.setContentDescription("Select a dive");
        spinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            boolean first = true;
            @Override public void onItemSelected(AdapterView<?> p, View v, int pos, long id) { if (first) { first = false; return; } selected = pos; render(""); }
            @Override public void onNothingSelected(AdapterView<?> p) { }
        });
        body.addView(spinner, new LinearLayout.LayoutParams(-1, dp(48)));
        DiveData dive = entries.get(selected).dive;
        line("Mode " + (dive.mode.isEmpty() ? "unknown" : dive.mode) + "  ·  " + fmt(dive.duration) + " s  ·  " + fmt(dive.maxDepth) + " m max", Ui.BODY, Theme.text());
        chart("Depth profile", "Time (s) →   ·   depth (m) increases downward", DiveChart.profile(this, dive));
        List<DiveData> all = new ArrayList<>(); for (Entry entry : entries) all.add(entry.dive);
        chart("Maximum depth over time", "Dive order by recorded start →   ·   maximum depth (m)", DiveChart.trend(this, all));
        chart("Duration distribution", "Duration (s) →   ·   number of dives", DiveChart.histogram(this, all, 0));
        chart("Maximum depth distribution", "Maximum depth (m) →   ·   number of dives", DiveChart.histogram(this, all, 1));
        chart("Temperature distribution", "Sample temperature (°C) →   ·   number of samples", DiveChart.histogram(this, all, 2));
        TextView remove = label("Remove selected dive", Ui.LABEL, Theme.error()); remove.setGravity(Gravity.CENTER); remove.setBackground(Ui.cardButton(this, 14));
        remove.setEnabled(!busy); remove.setAlpha(busy ? 0.5f : 1f);
        remove.setOnClickListener(v -> new AlertDialog.Builder(this).setTitle("Remove dive?")
                .setMessage("Remove this imported copy from Termant? Your original file is not changed.")
                .setNegativeButton(android.R.string.cancel, null).setPositiveButton("Remove", (dialog, which) -> {
                    if (!entries.get(selected).file.delete()) Toast.makeText(this, "Could not remove dive", Toast.LENGTH_LONG).show();
                    load("Updating…");
                }).show());
        LinearLayout.LayoutParams r = new LinearLayout.LayoutParams(-1, dp(48)); r.topMargin=dp(18); body.addView(remove, r);
    }
    private void chart(String heading, String sub, View view) {
        line(heading, Ui.TITLE, Theme.text()); line(sub, Ui.SMALL, Theme.muted());
        view.setBackground(Ui.card(this, 14)); body.addView(view, new LinearLayout.LayoutParams(-1, dp(190)));
    }
    private void pick() {
        try {
            Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
            intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); startActivityForResult(intent, PICK);
        } catch (Exception e) { Toast.makeText(this, "No file picker available", Toast.LENGTH_LONG).show(); }
    }
    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request != PICK || result != RESULT_OK || data == null) return;
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null) for (int i=0; i<data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        if (uris.isEmpty()) return;
        busy = true; render("Importing " + uris.size() + " file(s)…");
        worker.execute(() -> {
            int imported = 0, duplicate = 0, failed = 0; String firstError = "";
            if (!directory.isDirectory() && !directory.mkdirs()) firstError = "Cannot create private storage";
            for (Uri uri : uris) {
                try (InputStream in = getContentResolver().openInputStream(uri)) {
                    if (in == null) throw new IOException("Cannot open file");
                    byte[] bytes = read(in); DiveData.parse(bytes);
                    StringBuilder hash = new StringBuilder(); for (byte b : MessageDigest.getInstance("SHA-256").digest(bytes)) hash.append(String.format(Locale.ROOT, "%02x", b & 255));
                    File dest = new File(directory, hash + ".xml");
                    if (dest.exists()) { duplicate++; continue; }
                    String[] saved = directory.list((dir, name) -> name.endsWith(".xml"));
                    if (saved != null && saved.length >= MAX_DIVES) throw new IOException("Limit of 100 dives reached");
                    File temp = File.createTempFile("import-", ".tmp", directory);
                    try { try (FileOutputStream out = new FileOutputStream(temp)) { out.write(bytes); out.getFD().sync(); }
                        if (!temp.renameTo(dest)) throw new IOException("Could not save file");
                    } finally { if (temp.exists()) temp.delete(); }
                    imported++;
                } catch (Exception e) { failed++; if (firstError.isEmpty()) firstError = e.getMessage() == null ? "Invalid or unreadable XML" : e.getMessage(); }
            }
            String report = imported + " imported, " + duplicate + " already present, " + failed + " failed" + (failed > 0 ? ": " + firstError : "") + ".";
            runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) { load(report); Toast.makeText(this, report, Toast.LENGTH_LONG).show(); } });
        });
    }
    private static byte[] read(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream(); byte[] buffer = new byte[8192]; int n, total = 0;
        while ((n = in.read(buffer)) != -1) { total += n; if (total > DiveData.MAX_BYTES) throw new IOException("File exceeds 8 MB"); out.write(buffer, 0, n); }
        return out.toByteArray();
    }
    private static String fmt(double n) { return String.format(Locale.getDefault(), "%.1f", n); }
    @Override protected void onDestroy() { worker.shutdown(); super.onDestroy(); }
}
