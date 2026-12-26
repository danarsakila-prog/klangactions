package com.klang.actions;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputType;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    private TextView out;
    private EditText in;
    private ScrollView scroll;
    private File dir;
    private SharedPreferences prefs;
    private StringBuilder cpp; // not null = cpp-sim mode

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("klang", MODE_PRIVATE);
        dir = getFilesDir();
        Typeface font = Typeface.MONOSPACE;
        try { font = Typeface.createFromAsset(getAssets(), "font.ttf"); } catch (Exception ignored) { }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.rgb(30, 31, 34));
        root.setFitsSystemWindows(true);
        root.setPadding(20, 20, 20, 20);

        out = new TextView(this);
        out.setTypeface(font);
        out.setTextColor(Color.rgb(188, 190, 196));
        out.setTextIsSelectable(true);
        scroll = new ScrollView(this);
        scroll.addView(out);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout row = new LinearLayout(this);
        in = new EditText(this);
        in.setTypeface(font);
        in.setTextColor(Color.WHITE);
        in.setHintTextColor(Color.GRAY);
        in.setHint("$ ketik huh?");
        in.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        in.setMaxLines(5);
        row.addView(in, new LinearLayout.LayoutParams(0, -2, 1));
        Button send = new Button(this);
        send.setText(">");
        send.setTypeface(font);
        send.setOnClickListener(v -> submit());
        row.addView(send, new LinearLayout.LayoutParams(-2, -2));
        root.addView(row);
        setContentView(root);
        print("Klang Actions 1.0\nKetik huh? untuk daftar command.");
    }

    private void print(String s) {
        out.append(s + "\n");
        scroll.post(() -> scroll.fullScroll(ScrollView.FOCUS_DOWN));
    }

    private void submit() {
        String text = in.getText().toString();
        in.setText("");
        for (String line : text.split("\n")) {
            if (cpp != null) cppLine(line);
            else if (!line.trim().isEmpty()) {
                print("$ " + line.trim());
                try { run(line.trim()); } catch (Exception e) { print("error: " + e.getMessage()); }
            }
        }
    }

    // Splits by space, "quotes" keep names with spaces together
    private List<String> split(String line) {
        List<String> r = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\"([^\"]*)\"|(\\S+)").matcher(line);
        while (m.find()) r.add(m.group(1) != null ? m.group(1) : m.group(2));
        return r;
    }

    private File resolve(String p) {
        return p.startsWith("/") ? new File(p) : new File(dir, p);
    }

    private void run(String line) throws Exception {
        List<String> a = split(line);
        String c = a.get(0);
        if (c.equals("huh?")) {
            print("klang-act storage                   akses penyimpanan\n"
                + "klang-pkg install <package>         pasang package (cpp-sim)\n"
                + "klang-act ar <file...> -i <nama>    buat arsip zip\n"
                + "cd <jalur>                          ganti directory\n"
                + "ls                                  lihat isi directory\n"
                + "cpp-sim [file.cpp]                  jalankan C++ (butuh internet)\n"
                + "-end                                keluar\n"
                + "huh?                                daftar command");
        } else if (c.equals("-end")) {
            finishAndRemoveTask();
        } else if (c.equals("cd")) {
            File t = (a.size() > 1 ? resolve(a.get(1)) : getFilesDir()).getCanonicalFile();
            if (t.isDirectory() && t.canRead()) { dir = t; print(dir.getPath()); }
            else print("cd: tidak bisa membuka " + t);
        } else if (c.equals("ls")) {
            File[] files = dir.listFiles();
            if (files == null) { print("ls: tidak ada akses"); return; }
            Arrays.sort(files);
            for (File f : files) print(f.getName() + (f.isDirectory() ? "/" : ""));
        } else if (c.equals("klang-act") && a.size() == 2 && a.get(1).equals("storage")) {
            storage();
        } else if (c.equals("klang-act") && a.size() > 1 && a.get(1).equals("ar")) {
            archive(a);
        } else if (c.equals("klang-pkg") && a.size() == 3 && a.get(1).equals("install")) {
            if (a.get(2).equals("cpp-sim")) {
                prefs.edit().putBoolean("cpp", true).apply();
                print("cpp-sim terpasang. Ketik: cpp-sim");
            } else if (a.get(2).equals("openjdk-17")) {
                print("openjdk-17 belum tersedia di versi ini.");
            } else print("package tidak ditemukan: " + a.get(2));
        } else if (c.equals("cpp-sim")) {
            if (!prefs.getBoolean("cpp", false)) { print("Pasang dulu: klang-pkg install cpp-sim"); return; }
            if (a.size() > 1) compile(read(new FileInputStream(resolve(a.get(1)))));
            else {
                cpp = new StringBuilder();
                print("Tulis kode C++. :run untuk jalankan, :exit untuk keluar.");
            }
        } else print(c + ": command tidak ada. Coba huh?");
    }

    private void storage() {
        if (Build.VERSION.SDK_INT >= 30) {
            if (!Environment.isExternalStorageManager()) {
                startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                print("Aktifkan izinnya, kembali, lalu ketik command ini lagi.");
                return;
            }
        } else if (checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != 0) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 1);
            print("Izinkan, lalu ketik command ini lagi.");
            return;
        }
        dir = Environment.getExternalStorageDirectory();
        print("Akses aktif. Sekarang di " + dir);
    }

    private void archive(List<String> a) throws Exception {
        int i = a.indexOf("-i");
        if (i < 3 || i != a.size() - 2) { print("pakai: klang-act ar <file...> -i <nama>"); return; }
        String name = a.get(i + 1);
        File target = resolve(name.endsWith(".zip") ? name : name + ".zip");
        if (target.exists()) { print("sudah ada: " + target.getName()); return; }
        List<File> files = new ArrayList<>();
        for (String p : a.subList(2, i)) {
            File f = resolve(p);
            if (!f.isFile()) { print("bukan file: " + p); return; }
            files.add(f);
        }
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(target))) {
            byte[] buf = new byte[8192];
            for (File f : files) {
                z.putNextEntry(new ZipEntry(f.getName()));
                try (InputStream s = new FileInputStream(f)) {
                    int n;
                    while ((n = s.read(buf)) > 0) z.write(buf, 0, n);
                }
                z.closeEntry();
            }
        }
        print("arsip dibuat: " + target.getName());
    }

    private void cppLine(String line) {
        print("> " + line);
        if (line.trim().equals(":exit")) { cpp = null; print("keluar dari cpp-sim"); }
        else if (line.trim().equals(":run")) { compile(cpp.toString()); cpp.setLength(0); }
        else cpp.append(line).append('\n');
    }

    private String read(InputStream s) throws IOException {
        try (InputStream x = s) {
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = x.read(buf)) > 0) o.write(buf, 0, n);
            return o.toString("UTF-8");
        }
    }

    private void compile(String source) {
        final String code = source.contains("main(") ? source
                : "#include <bits/stdc++.h>\nusing namespace std;\nint main(){\n" + source + "\n}\n";
        print("compiling...");
        new Thread(() -> {
            String result;
            try {
                JSONObject body = new JSONObject().put("compiler", "gcc-head").put("code", code);
                HttpURLConnection h = (HttpURLConnection) new URL("https://wandbox.org/api/compile.json").openConnection();
                h.setConnectTimeout(15000);
                h.setReadTimeout(60000);
                h.setDoOutput(true);
                h.setRequestProperty("Content-Type", "application/json");
                try (OutputStream o = h.getOutputStream()) {
                    o.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
                JSONObject r = new JSONObject(read(h.getInputStream()));
                result = r.optString("compiler_error") + r.optString("program_output") + r.optString("program_error");
                result += "\n[exit " + r.optString("status") + "]";
            } catch (Exception e) {
                result = "cpp-sim gagal: " + e.getMessage();
            }
            final String text = result;
            runOnUiThread(() -> print(text));
        }).start();
    }
}
