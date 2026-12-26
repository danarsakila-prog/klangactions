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
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.inputmethod.EditorInfo;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.zip.*;

public class MainActivity extends Activity {
    private EditText term;
    private int inputStart;          // text before this is read-only
    private boolean editing;         // true while the app changes the text
    private boolean busy;            // true while compiling
    private boolean ctrl;
    private Button ctrlKey;
    private final List<String> history = new ArrayList<>();
    private int historyPos;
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
        root.setBackgroundColor(Color.BLACK);
        root.setFitsSystemWindows(true);

        term = new EditText(this);
        term.setTypeface(font);
        term.setTextSize(14);
        term.setTextColor(Color.WHITE);
        term.setBackground(null);
        term.setGravity(Gravity.TOP | Gravity.START);
        term.setPadding(8, 8, 8, 8);
        term.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        term.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        term.setSingleLine(false);
        term.setHorizontallyScrolling(false);
        term.setFilters(new InputFilter[]{(src, start, end, dest, dstart, dend) ->
                !editing && (busy || dstart < inputStart) ? dest.subSequence(dstart, dend) : null});
        term.addTextChangedListener(new TextWatcher() {
            private int at, added;
            public void beforeTextChanged(CharSequence t, int st, int count, int after) { }
            public void onTextChanged(CharSequence t, int st, int before, int count) { at = st; added = count; }
            public void afterTextChanged(Editable e) {
                if (editing || at < inputStart) return;
                if (ctrl && added > 0) { control(e.charAt(at + added - 1)); return; }
                String typed = e.subSequence(inputStart, e.length()).toString();
                if (typed.indexOf('\n') < 0) return;
                boolean enter = added == 1 && e.charAt(at) == '\n';
                submit(enter ? typed.replace("\n", "") : typed);
            }
        });
        root.addView(term, new LinearLayout.LayoutParams(-1, 0, 1));

        addKeys(root, font, "ESC", "/", "-", "HOME", "\u2191", "END", "PGUP");
        addKeys(root, font, "TAB", "CTRL", "~", "\u2190", "\u2193", "\u2192", "PGDN");
        setContentView(root);
        term.requestFocus();
        print("Klang Actions\nKetik huh? untuk daftar command.\n");
        prompt();
    }

    private void addKeys(LinearLayout root, Typeface font, String... names) {
        LinearLayout row = new LinearLayout(this);
        for (String name : names) {
            Button k = new Button(this, null, android.R.attr.borderlessButtonStyle);
            k.setText(name);
            k.setTypeface(font);
            k.setTextSize(12);
            k.setTextColor(Color.WHITE);
            k.setAllCaps(false);
            k.setPadding(0, 0, 0, 0);
            k.setMinWidth(0);
            k.setMinimumWidth(0);
            k.setOnClickListener(v -> key(name));
            if (name.equals("CTRL")) ctrlKey = k;
            row.addView(k, new LinearLayout.LayoutParams(0, -2, 1));
        }
        root.addView(row);
    }

    private void key(String name) {
        int cur = Math.max(term.getSelectionStart(), inputStart);
        int len = term.length();
        switch (name) {
            case "ESC": setInput(""); break;
            case "HOME": term.setSelection(inputStart); break;
            case "END": term.setSelection(len); break;
            case "\u2190": term.setSelection(Math.max(cur - 1, inputStart)); break;
            case "\u2192": term.setSelection(Math.min(cur + 1, len)); break;
            case "\u2191":
                if (historyPos > 0) setInput(history.get(--historyPos));
                break;
            case "\u2193":
                if (historyPos < history.size()) historyPos++;
                setInput(historyPos < history.size() ? history.get(historyPos) : "");
                break;
            case "PGUP": page(-1); break;
            case "PGDN": page(1); break;
            case "TAB": complete(); break;
            case "CTRL": setCtrl(!ctrl); break;
            default: term.getText().insert(cur, name);
        }
    }

    private void page(int direction) {
        if (term.getLayout() == null) return;
        int max = Math.max(0, term.getLayout().getHeight() - term.getHeight()
                + term.getPaddingTop() + term.getPaddingBottom());
        int y = term.getScrollY() + direction * term.getHeight();
        term.scrollTo(0, Math.max(0, Math.min(y, max)));
    }

    private void setCtrl(boolean on) {
        ctrl = on;
        ctrlKey.setTextColor(on ? Color.GREEN : Color.WHITE);
    }

    // CTRL+C cancels the line or cpp-sim, CTRL+L clears the screen
    private void control(char c) {
        setCtrl(false);
        editing = true;
        Editable e = term.getText();
        int cur = term.getSelectionStart();
        if (cur > inputStart) e.delete(cur - 1, cur);
        editing = false;
        if (busy) return;
        if (c == 'c' || c == 'C') { cpp = null; print("^C"); prompt(); }
        else if (c == 'l' || c == 'L') {
            editing = true;
            term.setText("");
            editing = false;
            inputStart = 0;
            prompt();
        }
    }

    // TAB completes the last word with a file name, or a command for the first word
    private void complete() {
        if (busy) return;
        String typed = term.getText().subSequence(inputStart, term.length()).toString();
        int space = typed.lastIndexOf(' ');
        String word = typed.substring(space + 1);
        List<String> names = new ArrayList<>();
        if (space < 0) names.addAll(Arrays.asList("klang-act", "klang-pkg", "cpp-sim", "cd", "ls", "huh?", "-end"));
        else {
            String[] files = dir.list();
            if (files != null) names.addAll(Arrays.asList(files));
        }
        List<String> found = new ArrayList<>();
        for (String n : names) if (n.startsWith(word)) found.add(n);
        if (found.size() == 1) setInput(typed.substring(0, space + 1) + found.get(0) + " ");
    }

    private void setInput(String text) {
        if (busy) return;
        term.getText().replace(inputStart, term.length(), text);
        term.setSelection(term.length());
    }

    private void print(String s) {
        editing = true;
        term.append(s + "\n");
        editing = false;
        inputStart = term.length();
        term.setSelection(inputStart);
    }

    private void prompt() {
        String home = getFilesDir().getPath();
        String path = dir.getPath().equals(home) ? "~" : dir.getPath();
        editing = true;
        term.append(cpp != null ? "> " : path + " $ ");
        editing = false;
        inputStart = term.length();
        term.setSelection(inputStart);
    }

    private void submit(String text) {
        editing = true;
        term.getText().replace(inputStart, term.length(), text.replaceAll("\n+$", ""));
        editing = false;
        print("");
        for (String line : text.split("\n")) {
            if (cpp != null) cppLine(line);
            else if (!line.trim().isEmpty()) {
                history.add(line.trim());
                try { run(line.trim()); } catch (Exception e) { print("error: " + e.getMessage()); }
            }
        }
        historyPos = history.size();
        if (!busy) prompt();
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
        busy = true;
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
            runOnUiThread(() -> { busy = false; print(text); prompt(); });
        }).start();
    }
}
