package org.gitapk.app;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import androidx.core.content.FileProvider;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

public class MainActivity extends Activity {
    private static final String CATALOG_URL = "https://raw.githubusercontent.com/carjam120443-netizen/Gitapk/main/catalog/catalog.json";
    private LinearLayout list;
    private JSONArray catalogApps;
    private File pendingApk;
    private EditText searchBox;
    private String selectedCategory = "All";
    private final Map<String, Bitmap> iconCache = new HashMap<>();
    private final Set<String> loadingIcons = new HashSet<>();

    @Override public void onCreate(Bundle state) {
        applyThemeMode();
        super.onCreate(state);
        showHome();
        loadCatalog();
    }

    private void applyThemeMode() {
        boolean dark = getPreferences(MODE_PRIVATE).getBoolean("dark_mode", true);
        setTheme(dark ? android.R.style.Theme_Material_NoActionBar : android.R.style.Theme_Material_Light_NoActionBar);
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingApk != null && pendingApk.exists() && canInstallPackages()) {
            File apk = pendingApk; pendingApk = null; installApk(apk);
        }
    }

    private int color(int id) { return getResources().getColor(id); }

    private GradientDrawable bg(int fill, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(radius);
        return d;
    }

    private TextView text(String s, float size, boolean bold) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextSize(size);
        v.setTextColor(color(R.color.gitapk_text));
        if (bold) v.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return v;
    }

    private void setupPage(String title, String subtitle) {
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(18, 16, 18, 28);
        list.setBackgroundColor(color(R.color.gitapk_surface));
        scroll.addView(list);
        setContentView(scroll);

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.VERTICAL);
        brand.addView(text(title, 27, true));
        TextView sub = text(subtitle, 14, false);
        sub.setTextColor(color(R.color.gitapk_secondary_text));
        brand.addView(sub);
        top.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));

        Button menu = new Button(this);
        menu.setText("☰");
        menu.setTextSize(21);
        menu.setAllCaps(false);
        menu.setMinWidth(0);
        menu.setPadding(0, 0, 0, 0);
        menu.setTextColor(color(R.color.gitapk_text));
        menu.setBackground(bg(color(R.color.gitapk_card), 1000));
        menu.setBackgroundTintList(null);
        menu.setContentDescription("Open GitAPK menu");
        menu.setOnClickListener(v -> showMenu());
        top.addView(menu, new LinearLayout.LayoutParams(48, 48));
        list.addView(top);
    }

    private void showHome() {
        setupPage("GitAPK", "Discover open-source Android apps");
        if (catalogApps == null) {
            list.addView(body("Loading catalog…"));
            return;
        }

        TextView hero = text("Your open-source app store", 22, true);
        hero.setPadding(2, 24, 2, 4);
        list.addView(hero);
        TextView hs = text("Browse apps from GitHub and F-Droid sources.", 14, false);
        hs.setTextColor(color(R.color.gitapk_secondary_text));
        hs.setPadding(2, 0, 2, 16);
        list.addView(hs);

        searchBox = new EditText(this);
        searchBox.setSingleLine(true);
        searchBox.setTextSize(15);
        searchBox.setTextColor(color(R.color.gitapk_text));
        searchBox.setHintTextColor(color(R.color.gitapk_secondary_text));
        searchBox.setHint("Search apps by name or description");
        searchBox.setPadding(16, 0, 16, 0);
        searchBox.setBackground(bg(color(R.color.gitapk_card), 16));
        searchBox.setBackgroundTintList(null);
        list.addView(searchBox, new LinearLayout.LayoutParams(-1, 50));

        TextView catTitle = text("Browse categories", 18, true);
        catTitle.setPadding(2, 22, 2, 9);
        list.addView(catTitle);
        addCategoryChips();

        TextView appsTitle = text(selectedCategory.equals("All") ? "All apps" : selectedCategory + " apps", 20, true);
        appsTitle.setPadding(2, 22, 2, 3);
        list.addView(appsTitle);

        searchBox.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int st, int c, int a) {}
            public void onTextChanged(CharSequence s, int st, int b, int c) { refreshAppList(); }
            public void afterTextChanged(android.text.Editable e) {}
        });
        refreshAppList();
    }

    private void addCategoryChips() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, 1, 0, 1);
        addChip(row, "All");
        Set<String> cats = new LinkedHashSet<>();
        for (int i = 0; i < catalogApps.length(); i++) {
            JSONObject a = catalogApps.optJSONObject(i);
            if (a != null) cats.add(a.optString("category", "Other"));
        }
        for (String c : cats) addChip(row, c);
        scroll.addView(row);
        list.addView(scroll);
    }

    private void addChip(LinearLayout row, String category) {
        Button chip = new Button(this);
        chip.setText(category);
        chip.setTextSize(13);
        chip.setAllCaps(false);
        chip.setMinHeight(0);
        chip.setMinWidth(0);
        chip.setPadding(17, 0, 17, 0);
        chip.setTextColor(color(R.color.gitapk_text));
        chip.setBackground(bg(category.equals(selectedCategory)
                ? color(R.color.gitapk_accent_soft) : color(R.color.gitapk_card), 1000));
        chip.setBackgroundTintList(null);
        chip.setOnClickListener(v -> {
            selectedCategory = category;
            showHome();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, 38);
        p.setMargins(0, 0, 8, 0);
        row.addView(chip, p);
    }

    private void refreshAppList() {
        if (catalogApps == null || list == null) return;
        int start = findAppSectionStart();
        if (start < 0) return;
        while (list.getChildCount() > start) list.removeViewAt(start);

        String q = searchBox == null ? "" : searchBox.getText().toString().trim().toLowerCase();
        int shown = 0;
        for (int i = 0; i < catalogApps.length(); i++) {
            JSONObject a = catalogApps.optJSONObject(i);
            if (a == null) continue;
            String cat = a.optString("category", "Other");
            String name = a.optString("name", "");
            String sum = a.optString("summary", "");
            boolean categoryMatch = "All".equals(selectedCategory) || selectedCategory.equals(cat);
            boolean searchMatch = q.isEmpty() || name.toLowerCase().contains(q) || sum.toLowerCase().contains(q);
            if (categoryMatch && searchMatch) {
                try { addAppCard(a); shown++; } catch (Exception ignored) {}
            }
        }
        if (shown == 0) list.addView(body("No apps found. Try another search or category."));
    }

    private int findAppSectionStart() {
        for (int i = 0; i < list.getChildCount(); i++) {
            View v = list.getChildAt(i);
            if (v instanceof TextView) {
                String s = ((TextView) v).getText().toString();
                if ("All apps".equals(s) || s.endsWith(" apps")) return i + 1;
            }
        }
        return -1;
    }

    private void showMenu() {
        setupPage("Menu", "Everything in GitAPK");
        Button apps = menuButton("All apps");
        apps.setOnClickListener(v -> { selectedCategory = "All"; showHome(); });
        list.addView(apps);
        Button cats = menuButton("Browse categories");
        cats.setOnClickListener(v -> showCategories());
        list.addView(cats);
        boolean dark = getPreferences(MODE_PRIVATE).getBoolean("dark_mode", true);
        Button theme = menuButton(dark ? "Switch to light mode" : "Switch to dark mode");
        theme.setOnClickListener(v -> {
            getPreferences(MODE_PRIVATE).edit().putBoolean("dark_mode", !dark).apply();
            recreate();
        });
        list.addView(theme);
    }

    private void showCategories() {
        setupPage("Categories", "Find apps by what they do");
        if (catalogApps == null) { list.addView(body("Loading categories…")); return; }
        Set<String> cats = new LinkedHashSet<>();
        for (int i = 0; i < catalogApps.length(); i++) {
            JSONObject a = catalogApps.optJSONObject(i);
            if (a != null) cats.add(a.optString("category", "Other"));
        }
        for (String c : cats) {
            Button b = menuButton(c);
            b.setOnClickListener(v -> showCategory(c));
            list.addView(b);
        }
    }

    private void showCategory(String category) { selectedCategory = category; showHome(); }

    private Button menuButton(String s) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(15);
        b.setAllCaps(false);
        b.setTextColor(color(R.color.gitapk_text));
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setPadding(18, 0, 18, 0);
        b.setBackground(bg(color(R.color.gitapk_card), 16));
        b.setBackgroundTintList(null);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, 52);
        p.setMargins(0, 6, 0, 6);
        b.setLayoutParams(p);
        return b;
    }

    private TextView body(String s) {
        TextView v = text(s, 15, false);
        v.setPadding(6, 18, 6, 18);
        return v;
    }

    private void addAppCard(JSONObject app) throws Exception {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(15, 15, 15, 14);
        card.setBackground(bg(color(R.color.gitapk_card), 18));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        FrameLayout iconFrame = new FrameLayout(this);
        iconFrame.setBackground(bg(color(R.color.gitapk_accent_soft), 14));

        String name = app.optString("name", "Unknown app");
        TextView fallback = text(name.isEmpty() ? "?" : name.substring(0, 1).toUpperCase(), 22, true);
        fallback.setGravity(Gravity.CENTER);
        fallback.setTextColor(color(R.color.gitapk_accent));
        iconFrame.addView(fallback, new FrameLayout.LayoutParams(-1, -1));

        ImageView icon = new ImageView(this);
        icon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        icon.setBackground(bg(color(R.color.gitapk_accent_soft), 14));
        icon.setClipToOutline(true);
        iconFrame.addView(icon, new FrameLayout.LayoutParams(-1, -1));
        top.addView(iconFrame, new LinearLayout.LayoutParams(54, 54));
        loadAppIcon(app.optString("iconUrl", ""), icon, fallback);

        LinearLayout info = new LinearLayout(this);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(13, 0, 0, 0);
        TextView title = text(name, 17, true);
        info.addView(title);
        TextView meta = text(app.optString("category", "Other") + "  ·  " + app.optString("version", "unknown"), 12, false);
        meta.setTextColor(color(R.color.gitapk_secondary_text));
        meta.setPadding(0, 3, 0, 0);
        info.addView(meta);
        top.addView(info, new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(top);

        TextView sum = text(app.optString("summary", "No description available."), 14, false);
        sum.setTextColor(color(R.color.gitapk_secondary_text));
        sum.setPadding(0, 12, 0, 12);
        card.addView(sum);

        Button install = new Button(this);
        install.setText("Install APK");
        install.setTextSize(13);
        install.setAllCaps(false);
        install.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        install.setTextColor(color(R.color.gitapk_button_text));
        install.setBackground(bg(color(R.color.gitapk_accent), 12));
        install.setBackgroundTintList(null);
        install.setMinHeight(0);
        install.setPadding(12, 0, 12, 0);
        install.setOnClickListener(v -> downloadAndInstall(app.optString("apk", ""), install));
        card.addView(install, new LinearLayout.LayoutParams(-1, 42));

        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, 8, 0, 0);
        list.addView(card, p);
    }

    private void loadAppIcon(String iconUrl, ImageView target, TextView fallback) {
        if (iconUrl == null || iconUrl.isEmpty()) return;
        Bitmap cached = iconCache.get(iconUrl);
        if (cached != null) {
            target.setImageBitmap(cached);
            fallback.setVisibility(View.GONE);
            return;
        }
        synchronized (loadingIcons) {
            if (!loadingIcons.add(iconUrl)) return;
        }
        new Thread(() -> {
            Bitmap bitmap = null;
            HttpURLConnection connection = null;
            try {
                connection = (HttpURLConnection) new URL(iconUrl).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setInstanceFollowRedirects(true);
                try (InputStream in = connection.getInputStream()) {
                    bitmap = BitmapFactory.decodeStream(in);
                }
            } catch (Exception ignored) {
            } finally {
                if (connection != null) connection.disconnect();
                synchronized (loadingIcons) { loadingIcons.remove(iconUrl); }
            }
            if (bitmap != null) {
                Bitmap result = bitmap;
                iconCache.put(iconUrl, result);
                runOnUiThread(() -> {
                    target.setImageBitmap(result);
                    fallback.setVisibility(View.GONE);
                });
            }
        }).start();
    }

    private boolean canInstallPackages() {
        return Build.VERSION.SDK_INT < Build.VERSION_CODES.O || getPackageManager().canRequestPackageInstalls();
    }

    private void requestInstallPermission(File apk) {
        pendingApk = apk;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + getPackageName())));
    }

    private void installApk(File apk) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", apk);
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(uri, "application/vnd.android.package-archive");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            Toast.makeText(this, "Could not open installer: " + e.getMessage(), Toast.LENGTH_LONG).show();
        }
    }

    private void downloadAndInstall(String apkUrl, Button button) {
        if (apkUrl == null || apkUrl.isEmpty()) {
            Toast.makeText(this, "This app has no APK download yet.", Toast.LENGTH_SHORT).show();
            return;
        }
        button.setEnabled(false);
        button.setText("Downloading…");
        new Thread(() -> {
            File apk = null;
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(apkUrl).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setInstanceFollowRedirects(true);
                c.connect();
                if (c.getResponseCode() < 200 || c.getResponseCode() >= 300) throw new Exception("HTTP " + c.getResponseCode());
                File dir = new File(getCacheDir(), "apk");
                if (!dir.exists() && !dir.mkdirs()) throw new Exception("Could not create APK cache");
                apk = new File(dir, "gitapk-download.apk");
                try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(apk)) {
                    byte[] buf = new byte[8192];
                    int n;
                    while ((n = in.read(buf)) != -1) out.write(buf, 0, n);
                }
                c.disconnect();
                File finalApk = apk;
                runOnUiThread(() -> {
                    button.setEnabled(true);
                    button.setText("Install APK");
                    if (canInstallPackages()) installApk(finalApk); else requestInstallPermission(finalApk);
                });
            } catch (Exception e) {
                if (apk != null) apk.delete();
                String message = e.getMessage() == null ? "Download failed" : e.getMessage();
                runOnUiThread(() -> {
                    button.setEnabled(true);
                    button.setText("Install APK");
                    Toast.makeText(this, "Download failed: " + message, Toast.LENGTH_LONG).show();
                });
            }
        }).start();
    }

    private void loadCatalog() {
        TextView loading = body("Loading catalog…");
        list.addView(loading);
        new Thread(() -> {
            try {
                HttpURLConnection c = (HttpURLConnection) new URL(CATALOG_URL).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                InputStream in = c.getInputStream();
                StringBuilder json = new StringBuilder();
                byte[] buf = new byte[4096];
                int n;
                while ((n = in.read(buf)) != -1) json.append(new String(buf, 0, n));
                in.close();
                c.disconnect();
                catalogApps = new JSONObject(json.toString()).getJSONArray("apps");
                runOnUiThread(this::showHome);
            } catch (Exception e) {
                runOnUiThread(() -> loading.setText("Could not load the catalog.\n" + e.getMessage()));
            }
        }).start();
    }
}
