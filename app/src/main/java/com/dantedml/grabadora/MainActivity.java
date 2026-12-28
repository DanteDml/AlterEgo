package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Size;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int BG = 0xFF07121C, CARD = 0xFF0E2233, GRAY = 0xFF8FA9BC;

    private SharedPreferences prefs;
    private LinearLayout content;
    private Button collectionTab, settingsTab;
    private boolean showingSettings;
    private ScrollView scroll;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Config.of(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        LinearLayout header = row();
        header.setPadding(dp(16), dp(12), dp(16), dp(8));
        ImageView logo = new ImageView(this);
        logo.setImageResource(R.drawable.logo);
        header.addView(logo, dp(56), dp(56));
        TextView title = text("AlterEgo", 26, 0xFFFFFFFF);
        title.setPadding(dp(12), 0, 0, 0);
        header.addView(title);
        root.addView(header);

        LinearLayout tabs = row();
        collectionTab = tab("Colección", false);
        settingsTab = tab("Ajustes", true);
        tabs.addView(collectionTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabs.addView(settingsTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(tabs);

        content = column();
        content.setPadding(dp(14), dp(10), dp(14), dp(24));
        scroll = new ScrollView(this);
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        Button record = new Button(this);
        record.setText("● Grabar");
        record.setOnClickListener(v -> startActivity(new Intent(this, CaptureActivity.class)));
        root.addView(record);
        setContentView(root);
    }

    @Override protected void onResume() {
        super.onResume();
        if (prefs.getBoolean("bubble", false) && Settings.canDrawOverlays(this) && hasMic()) startOverlay(null);
        show(showingSettings);
    }

    private void show(boolean settings) {
        int y = settings == showingSettings ? scroll.getScrollY() : 0;
        showingSettings = settings;
        collectionTab.setTextColor(settings ? GRAY : Icon.CYAN);
        settingsTab.setTextColor(settings ? Icon.CYAN : GRAY);
        content.removeAllViews();
        if (settings) buildSettings(); else buildCollection();
        scroll.post(() -> scroll.scrollTo(0, y));
    }

    private Button tab(String name, boolean settings) {
        Button b = new Button(this);
        b.setText(name);
        b.setBackgroundColor(BG);
        b.setOnClickListener(v -> show(settings));
        return b;
    }

    // ---------- Colección ----------

    private void buildCollection() {
        String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE};
        String where = MediaStore.Video.Media.RELATIVE_PATH + " LIKE 'Movies/AlterEgo%' OR "
                + MediaStore.Video.Media.RELATIVE_PATH + " LIKE 'Movies/MiGrabadora%'";
        try (Cursor c = getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, where, null,
                MediaStore.Video.Media.DATE_ADDED + " DESC")) {
            if (c == null || c.getCount() == 0) {
                content.addView(text("Todavía no hay grabaciones.", 16, GRAY));
                return;
            }
            SimpleDateFormat date = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault());
            while (c.moveToNext()) {
                Uri uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, c.getLong(0));
                String name = c.getString(1);
                long seconds = c.getLong(3) / 1000;
                String info = date.format(new Date(c.getLong(2) * 1000)) + "\nDuración "
                        + String.format(Locale.US, "%d:%02d", seconds / 60, seconds % 60) + " · "
                        + android.text.format.Formatter.formatFileSize(this, c.getLong(4));

                LinearLayout item = row();
                item.setBackground(card());
                item.setPadding(dp(10), dp(10), dp(10), dp(10));
                ImageView thumb = new ImageView(this);
                thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
                new Thread(() -> {
                    try {
                        Bitmap b = getContentResolver().loadThumbnail(uri, new Size(320, 320), null);
                        thumb.post(() -> thumb.setImageBitmap(b));
                    } catch (Exception ignored) { }
                }).start();
                item.addView(thumb, dp(72), dp(72));
                LinearLayout words = column();
                words.setPadding(dp(12), 0, 0, 0);
                words.addView(text(name, 14, 0xFFFFFFFF));
                words.addView(text(info, 13, GRAY));
                item.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
                item.setOnClickListener(v -> open(uri));
                item.setOnLongClickListener(v -> {
                    options(uri, name);
                    return true;
                });
                addCard(content, item);
            }
        }
    }

    private void open(Uri uri) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException e) {
            toast("No hay reproductor de video");
        }
    }

    private void options(Uri uri, String name) {
        new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Compartir", "Eliminar"}, (d, which) -> {
            if (which == 0) {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("video/mp4")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir"));
            } else {
                new AlertDialog.Builder(this).setMessage("¿Eliminar " + name + "?")
                        .setPositiveButton("Eliminar", (a, b) -> {
                            try {
                                getContentResolver().delete(uri, null, null);
                            } catch (SecurityException e) {
                                toast("Elimínalo desde tu galería");
                            }
                            show(false);
                        })
                        .setNegativeButton("Cancelar", null).show();
            }
        }).show();
    }

    // ---------- Ajustes ----------

    private void buildSettings() {
        LinearLayout audio = section("Fuente de audio", Icon.MIC);
        choice(audio, "source", Config.BOTH, new String[]{"Ambos", "Micrófono", "Audio interno"},
                new int[]{Config.BOTH, Config.MIC_ONLY, Config.INTERNAL_ONLY});
        slider(audio, "Volumen del micrófono", "mic", 0, 200, 100, "%");
        slider(audio, "Volumen del audio interno", "internal", 0, 200, 100, "%");
        toggle(audio, "Reducción de ruido", -1, "noise", true);

        LinearLayout video = section("Video", Icon.VIDEO);
        title(video, "Resolución", Icon.HD);
        choice(video, "res", 1080, new String[]{"240p", "360p", "480p", "720p", "1080p", "1440p", "2160p"},
                new int[]{240, 360, 480, 720, 1080, 1440, 2160});
        title(video, "FPS", Icon.FPS);
        choice(video, "fps", 60, new String[]{"15", "24", "30", "45", "60", "90", "120"},
                new int[]{15, 24, 30, 45, 60, 90, 120});
        title(video, "Calidad", Icon.HQ);
        slider(video, "Bitrate", "bitrate", 1, 16, 12, " Mbps");
        title(video, "Orientación", Icon.ROTATE);
        choice(video, "orientation", Config.ADAPTIVE, new String[]{"Horizontal", "Vertical", "Adaptable"},
                new int[]{Config.HORIZONTAL, Config.VERTICAL, Config.ADAPTIVE});

        LinearLayout control = section("Control", -1);
        title(control, "Conteo antes de grabar", Icon.TIMER);
        choice(control, "countdown", 3, new String[]{"No", "3 s", "5 s", "10 s"}, new int[]{0, 3, 5, 10});
        toggle(control, "Agitar para detener", Icon.SHAKE, "shake", true);
        toggle(control, "Ocultar burbuja al grabar", Icon.HIDE, "hide", false);
        toggle(control, "Aviso al terminar de grabar", Icon.POPUP, "popup", true);
        toggle(control, "Grabar una sola app", Icon.SINGLE, "single", false);
        control.addView(text("Con una sola app, Android deja fuera del video la burbuja, el pincel y tu personaje.",
                12, GRAY));
        toggle(control, "Burbuja flotante", Icon.BUBBLE, "bubble", false);

        LinearLayout avatar = section("Personaje", Icon.USER);
        slider(avatar, "Tamaño", "avatarSize", 80, 300, 150, "");
        slider(avatar, "Sensibilidad de la boca", "sensitivity", 1, 100, 60, "%");
    }

    private LinearLayout section(String name, int icon) {
        LinearLayout box = column();
        box.setBackground(card());
        box.setPadding(dp(14), dp(10), dp(14), dp(14));
        title(box, name, icon);
        ((TextView) ((LinearLayout) box.getChildAt(0)).getChildAt(icon < 0 ? 0 : 1)).setTextSize(20);
        addCard(content, box);
        return box;
    }

    private LinearLayout title(LinearLayout parent, String name, int icon) {
        LinearLayout r = row();
        r.setPadding(0, dp(10), 0, dp(6));
        if (icon >= 0) r.addView(new Icon(this, icon), dp(28), dp(28));
        TextView t = text(name, 16, 0xFFFFFFFF);
        t.setPadding(icon >= 0 ? dp(10) : 0, 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(r);
        return r;
    }

    private void choice(LinearLayout parent, String key, int def, String[] names, int[] values) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        LinearLayout r = row();
        TextView[] chips = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int value = values[i];
            TextView chip = text(names[i], 14, 0xFFFFFFFF);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setOnClickListener(v -> {
                prefs.edit().putInt(key, value).apply();
                paint(chips, values, value);
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            r.addView(chip, lp);
            chips[i] = chip;
        }
        paint(chips, values, prefs.getInt(key, def));
        h.addView(r);
        parent.addView(h);
    }

    private void paint(TextView[] chips, int[] values, int selected) {
        for (int i = 0; i < chips.length; i++) {
            boolean on = values[i] == selected;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(20));
            g.setColor(on ? Icon.CYAN : 0xFF17344A);
            chips[i].setBackground(g);
            chips[i].setTextColor(on ? BG : 0xFFFFFFFF);
        }
    }

    private void slider(LinearLayout parent, String name, String key, int min, int max, int def, String unit) {
        int start = prefs.getInt(key, def);
        TextView label = text(name + ": " + start + unit, 14, GRAY);
        label.setPadding(0, dp(8), 0, 0);
        parent.addView(label);
        LinearLayout r = row();
        SeekBar bar = new SeekBar(this);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(start);
        bar.setProgressTintList(ColorStateList.valueOf(Icon.CYAN));
        bar.setThumbTintList(ColorStateList.valueOf(Icon.CYAN));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int value, boolean user) {
                prefs.edit().putInt(key, value).apply();
                label.setText(name + ": " + value + unit);
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        r.addView(step("−", v -> bar.setProgress(bar.getProgress() - 1)), dp(40), dp(40));
        r.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(step("+", v -> bar.setProgress(bar.getProgress() + 1)), dp(40), dp(40));
        parent.addView(r);
    }

    private TextView step(String s, View.OnClickListener action) {
        TextView t = text(s, 24, Icon.CYAN);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(action);
        return t;
    }

    private void toggle(LinearLayout parent, String name, int icon, String key, boolean def) {
        LinearLayout r = title(parent, name, icon);
        Switch s = new Switch(this);
        s.setChecked(prefs.getBoolean(key, def));
        s.setOnCheckedChangeListener((v, on) -> {
            prefs.edit().putBoolean(key, on).apply();
            if (key.equals("bubble")) bubble(on);
        });
        r.addView(s);
    }

    private void bubble(boolean on) {
        if (!on) {
            startOverlay(OverlayService.HIDE);
        } else if (!Settings.canDrawOverlays(this)) {
            toast("Activa el permiso para AlterEgo y regresa");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:" + getPackageName())));
        } else if (!hasMic()) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, 1);
        } else {
            startOverlay(null);
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (hasMic() && Settings.canDrawOverlays(this) && prefs.getBoolean("bubble", false)) startOverlay(null);
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void startOverlay(String action) {
        if (action != null) {
            if (OverlayService.running) startService(new Intent(this, OverlayService.class).setAction(action));
        } else {
            startForegroundService(new Intent(this, OverlayService.class));
        }
    }

    // ---------- Utilidades ----------

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(this);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private LinearLayout row() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    private GradientDrawable card() {
        GradientDrawable g = new GradientDrawable();
        g.setColor(CARD);
        g.setCornerRadius(dp(16));
        g.setStroke(dp(1), 0xFF1E5570);
        return g;
    }

    private void addCard(LinearLayout parent, View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.bottomMargin = dp(12);
        parent.addView(v, lp);
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }
}
