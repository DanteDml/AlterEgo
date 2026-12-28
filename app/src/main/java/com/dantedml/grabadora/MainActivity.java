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
    private final android.util.LruCache<String, Bitmap> thumbs = new android.util.LruCache<>(60);
    private final Mic mic = new Mic();
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private ProgressBar meter;
    private TextView meterText;
    private boolean visible, showingDamaged, recovering;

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
        content.setPadding(dp(14), dp(10), dp(14), dp(120));
        scroll = new SwipeScroll(this, direction -> {
            if ((direction > 0) != showingSettings) show(direction > 0);
        });
        scroll.addView(content);
        // El botón flota sobre la lista, centrado y un poco arriba del borde inferior
        FrameLayout body = new FrameLayout(this);
        body.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView record = text("●  Grabar", 17, BG);
        record.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        record.setGravity(Gravity.CENTER);
        record.setPadding(dp(30), dp(15), dp(32), dp(15));
        record.setElevation(dp(8));
        GradientDrawable pill = new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Icon.CYAN, 0xFFFF3DD8});
        pill.setCornerRadius(dp(32));
        pill.setStroke(dp(2), 0xFFFFFFFF);
        record.setBackground(pill);
        record.setOnTouchListener((v, e) -> {
            if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                v.animate().scaleX(.85f).scaleY(.85f).setDuration(90).start();
            } else if (e.getActionMasked() == android.view.MotionEvent.ACTION_UP
                    || e.getActionMasked() == android.view.MotionEvent.ACTION_CANCEL) {
                v.animate().scaleX(1).scaleY(1).setDuration(260)
                        .setInterpolator(new android.view.animation.OvershootInterpolator(4)).start();
            }
            return false;
        });
        record.setOnClickListener(v -> startActivity(new Intent(this, CaptureActivity.class)));
        FrameLayout.LayoutParams corner = new FrameLayout.LayoutParams(-2, -2);
        corner.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        corner.setMargins(0, 0, 0, dp(72));
        body.addView(record, corner);
        setContentView(root);
        showingSettings = getIntent().getBooleanExtra("settings", false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        showingSettings = i.getBooleanExtra("settings", false);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        ensureBubble();
        show(showingSettings);
        handler.post(meterTick);
    }

    @Override protected void onPause() {
        visible = false;
        handler.removeCallbacks(meterTick);
        mic.stop();
        super.onPause();
    }

    /** Muestra la burbuja en cuanto haya permisos; la primera vez los va pidiendo. */
    private void ensureBubble() {
        if (!prefs.getBoolean("bubble", true)) return;
        if (!Settings.canDrawOverlays(this)) {
            if (prefs.getBoolean("askedOverlay", false)) return;
            prefs.edit().putBoolean("askedOverlay", true).apply();
            askOverlay();
        } else if (!hasMic()) {
            askMic();
        } else {
            overlay(null);
        }
    }

    private void askMic() {
        requestPermissions(android.os.Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private void askOverlay() {
        toast("Activa el permiso para AlterEgo y regresa");
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private final Runnable meterTick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (showingSettings && meter != null && hasMic()) {
                if (RecorderService.running) mic.stop(); else mic.start();
                int db = Mic.db(mic.level(), prefs);
                // La barra y el umbral comparten la escala de -70 a -10 dB
                meter.setProgress(Math.max(0, Math.min(60, db + 70)));
                meter.setSecondaryProgress(prefs.getInt("threshold", -39) + 70);
                boolean talking = db > prefs.getInt("threshold", -39);
                meterText.setText(Mic.deviceName(MainActivity.this) + " · " + db + " dB"
                        + (talking ? " · ¡Hablando!" : ""));
                meter.setProgressTintList(ColorStateList.valueOf(talking ? 0xFF4CE06A : Icon.CYAN));
            } else {
                mic.stop();
            }
            handler.postDelayed(this, 80);
        }
    };

    private void show(boolean settings) {
        int y = settings == showingSettings ? scroll.getScrollY() : 0;
        boolean changed = settings != showingSettings;
        showingSettings = settings;
        collectionTab.setTextColor(settings ? GRAY : Icon.CYAN);
        settingsTab.setTextColor(settings ? Icon.CYAN : GRAY);
        content.removeAllViews();
        if (settings) buildSettings(); else buildCollection();
        scroll.post(() -> scroll.scrollTo(0, y));
        if (changed) {
            // La pestaña nueva entra deslizándose desde su lado
            int width = getResources().getDisplayMetrics().widthPixels;
            content.setTranslationX(settings ? width : -width);
            content.animate().translationX(0).setDuration(260)
                    .setInterpolator(new android.view.animation.DecelerateInterpolator()).start();
        }
    }

    private Button tab(String name, boolean settings) {
        Button b = new Button(this);
        b.setText(name);
        b.setBackgroundColor(BG);
        b.setOnClickListener(v -> show(settings));
        return b;
    }

    // ---------- Colección ----------

    /** Almacenamiento usado y total, y el ajuste de batería de la app. */
    private void buildStatus() {
        LinearLayout box = column();
        box.setBackground(card());
        box.setPadding(dp(14), dp(12), dp(14), dp(12));
        long total = 0, free = 0;
        try {
            android.app.usage.StorageStatsManager stats = getSystemService(android.app.usage.StorageStatsManager.class);
            total = stats.getTotalBytes(android.os.storage.StorageManager.UUID_DEFAULT);
            free = stats.getFreeBytes(android.os.storage.StorageManager.UUID_DEFAULT);
        } catch (java.io.IOException ignored) { }
        box.addView(text("Almacenamiento: " + android.text.format.Formatter.formatShortFileSize(this, total - free)
                + " / " + android.text.format.Formatter.formatShortFileSize(this, total), 15, 0xFFFFFFFF));
        ProgressBar used = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        used.setMax(1000);
        used.setProgress(total > 0 ? (int) ((total - free) * 1000 / total) : 0);
        used.setProgressTintList(ColorStateList.valueOf(Icon.CYAN));
        box.addView(used, new LinearLayout.LayoutParams(-1, dp(18)));

        boolean free_ = getSystemService(android.os.PowerManager.class).isIgnoringBatteryOptimizations(getPackageName());
        TextView battery = text("Batería: " + (free_ ? "Sin restricciones" : "Con ahorro de batería")
                + "  ·  Cambiar", 14, Icon.CYAN);
        battery.setPadding(0, dp(10), 0, dp(4));
        battery.setOnClickListener(v -> {
            Uri app = Uri.parse("package:" + getPackageName());
            startActivity(free_ ? new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
                    : new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app));
        });
        box.addView(battery);
        box.addView(text(free_ ? "Para volver al ahorro: entra en Ahorro de batería y elige la opción."
                : "Sin restricciones evita que el sistema cierre la burbuja.", 12, GRAY));
        addCard(content, box);
    }

    private TextView subTab(String name, boolean damaged) {
        TextView t = text(name, 15, damaged == showingDamaged ? BG : 0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(9), 0, dp(9));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(damaged == showingDamaged ? Icon.CYAN : CARD);
        t.setBackground(g);
        t.setOnClickListener(v -> {
            showingDamaged = damaged;
            show(false);
        });
        return t;
    }

    /** Grabaciones que se cortaron porque el sistema cerró la app. */
    private void buildDamaged() {
        java.io.File[] files = Journal.damaged(this);
        if (files.length == 0) {
            content.addView(text("No hay videos dañados.", 16, GRAY));
            return;
        }
        SimpleDateFormat date = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault());
        for (java.io.File file : files) {
            LinearLayout box = column();
            box.setBackground(card());
            box.setPadding(dp(14), dp(12), dp(14), dp(8));
            box.addView(text("Grabación interrumpida\n" + date.format(new Date(file.lastModified())) + " · "
                    + android.text.format.Formatter.formatShortFileSize(this, file.length()), 14, 0xFFFFFFFF));
            LinearLayout buttons = row();
            Button recover = new Button(this);
            recover.setText(recovering ? "Recuperando…" : "Recuperar");
            recover.setEnabled(!recovering);
            recover.setOnClickListener(v -> {
                recovering = true;
                show(false);
                new Thread(() -> {
                    boolean ok = Journal.recover(getApplicationContext(), file);
                    handler.post(() -> {
                        recovering = false;
                        toast(ok ? "Video recuperado" : "No se pudo recuperar. Revisa que haya espacio libre.");
                        if (ok) showingDamaged = false;
                        if (!showingSettings) show(false);
                    });
                }).start();
            });
            Button delete = new Button(this);
            delete.setText("Eliminar");
            delete.setEnabled(!recovering);
            delete.setOnClickListener(v -> new AlertDialog.Builder(this)
                    .setMessage("¿Eliminar esta grabación interrumpida?")
                    .setPositiveButton("Eliminar", (d, w) -> {
                        Journal.discard(this, file);
                        show(false);
                    })
                    .setNegativeButton("Cancelar", null).show());
            buttons.addView(recover, new LinearLayout.LayoutParams(0, -2, 1));
            buttons.addView(delete, new LinearLayout.LayoutParams(0, -2, 1));
            box.addView(buttons);
            addCard(content, box);
        }
    }

    private void buildCollection() {
        buildStatus();
        LinearLayout sub = row();
        sub.addView(subTab("Videos", false), new LinearLayout.LayoutParams(0, -2, 1));
        sub.addView(subTab("Dañados (" + Journal.damaged(this).length + ")", true),
                new LinearLayout.LayoutParams(0, -2, 1));
        addCard(content, sub);
        if (showingDamaged) {
            buildDamaged();
            return;
        }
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
                loadCover(uri, thumb);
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

    /** Portada: un cuadro de la mitad del video. */
    private void loadCover(Uri uri, ImageView view) {
        Bitmap saved = thumbs.get(uri.toString());
        if (saved != null) {
            view.setImageBitmap(saved);
            return;
        }
        view.setBackgroundColor(0xFF17344A);
        new Thread(() -> {
            android.media.MediaMetadataRetriever video = new android.media.MediaMetadataRetriever();
            try {
                video.setDataSource(this, uri);
                String length = video.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION);
                long middle = length == null ? 0 : Long.parseLong(length) * 500;
                Bitmap frame = video.getScaledFrameAtTime(middle,
                        android.media.MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 320, 320);
                if (frame != null) {
                    thumbs.put(uri.toString(), frame);
                    view.post(() -> view.setImageBitmap(frame));
                }
            } catch (Exception ignored) {
            } finally {
                try { video.release(); } catch (Exception ignored) { }
            }
        }).start();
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
        new AlertDialog.Builder(this).setTitle(name).setItems(new String[]{"Compartir", "Cambiar nombre", "Eliminar"}, (d, which) -> {
            if (which == 0) {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("video/mp4")
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir"));
            } else if (which == 1) {
                startActivity(new Intent(this, RenameActivity.class).setData(uri));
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
        help(audio, "Súbelo si algo se oye muy bajo. Más de 100% amplifica y puede saturar.");
        toggle(audio, "Reducción de ruido", -1, "noise", true);
        help(audio, "Quita ventilador, estática y ruidos de fondo de tu voz. No toca el audio del juego.");
        slider(audio, "Fuerza de la reducción", "noiseStrength", 0, 100, 80, "%");
        help(audio, "Si tu voz suena rara, bájala. Si se cuela ruido, súbela.");

        LinearLayout video = section("Video", Icon.VIDEO);
        title(video, "Resolución", Icon.HD);
        choice(video, "res", 1080, new String[]{"240p", "360p", "480p", "720p", "1080p", "1440p", "2160p"},
                new int[]{240, 360, 480, 720, 1080, 1440, 2160});
        title(video, "FPS", Icon.FPS);
        choice(video, "fps", 60, new String[]{"15", "24", "30", "45", "60", "90", "120"},
                new int[]{15, 24, 30, 45, 60, 90, 120});
        title(video, "Calidad", Icon.HQ);
        slider(video, "Bitrate", "bitrate", 1, 16, 12, " Mbps");
        help(video, "Más Mbps = mejor imagen y archivos más pesados.");
        title(video, "Orientación", Icon.ROTATE);
        choice(video, "orientation", Config.ADAPTIVE, new String[]{"Horizontal", "Vertical", "Adaptable"},
                new int[]{Config.HORIZONTAL, Config.VERTICAL, Config.ADAPTIVE});
        help(video, "Adaptable usa la posición del teléfono al empezar; la forma del video ya no cambia después.");

        LinearLayout control = section("Control", -1);
        title(control, "Conteo antes de grabar", Icon.TIMER);
        choice(control, "countdown", 3, new String[]{"No", "3 s", "5 s", "10 s"}, new int[]{0, 3, 5, 10});
        toggle(control, "Agitar para detener", Icon.SHAKE, "shakeOn", false);
        slider(control, "Sensibilidad al agitar", "shakeSens", 1, 100, 50, "%");
        help(control, "Más alto = se detiene con una sacudida más suave.");
        toggle(control, "Ocultar burbuja al grabar", Icon.HIDE, "hide", false);
        toggle(control, "Aviso al terminar de grabar", Icon.POPUP, "popup", true);
        toggle(control, "Grabar una sola app", Icon.SINGLE, "single", false);
        control.addView(text("Con una sola app, Android deja fuera del video la burbuja, el pincel y tu personaje.",
                12, GRAY));
        toggle(control, "Burbuja flotante", Icon.BUBBLE, "bubble", true);

        buildModel();
    }

    private void buildModel() {
        LinearLayout box = section("Modelo VTuber 2D", Icon.USER);
        toggle(box, "Habilitar modelo", -1, "model", true);

        LinearLayout buttons = row();
        Button start = new Button(this);
        start.setText("Iniciar modelo");
        start.setOnClickListener(v -> {
            if (!prefs.getBoolean("model", true)) toast("Primero habilita el modelo");
            else if (!Settings.canDrawOverlays(this)) askOverlay();
            else if (!hasMic()) askMic();
            else overlay(OverlayService.MODEL_ON);
        });
        Button stop = new Button(this);
        stop.setText("Detener modelo");
        stop.setOnClickListener(v -> overlay(OverlayService.MODEL_OFF));
        buttons.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(stop, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(buttons);
        box.addView(text("Arrástralo para moverlo, pellízcalo para cambiar su tamaño y tócalo para las expresiones.",
                12, GRAY));

        slider(box, "Opacidad del modelo", "opacity", 20, 100, 100, "%");
        help(box, "Menos opacidad deja ver el juego a través del personaje.");
        toggle(box, "Bloquear modelo", -1, "locked", false);
        help(box, "Los toques pasan al juego (opacidad máxima 80%) y se ilumina cuando hablas. Las emociones se abren tocando el modelo; si ocultas la burbuja al grabar, tócalo para pausar, bloquear o detener.");

        title(box, "Medidor del micrófono", Icon.MIC);
        meterText = text("", 13, GRAY);
        box.addView(meterText);
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(60);
        meter.setSecondaryProgressTintList(ColorStateList.valueOf(0xAAFFFFFF));
        box.addView(meter, new LinearLayout.LayoutParams(-1, dp(28)));
        box.addView(text("La boca se abre cuando la barra de color pasa la marca blanca del umbral.", 12, GRAY));
        slider(box, "Umbral de voz", "threshold", -65, -15, -39, " dB");
        help(box, "Volumen mínimo para abrir la boca. Si se mueve con ruidos, acércalo a -15; si no te capta, a -65.");
        slider(box, "Ganancia (10 = 1x, 40 = 4x)", "gain", 10, 40, 20, "");
        help(box, "Amplifica un micrófono flojo, solo para mover el modelo; no cambia el audio grabado.");
        slider(box, "Suavizado", "smooth", 0, 100, 50, "%");
        help(box, "Cuánto sigue moviendo la boca en tus pausas. Más alto = se corta menos.");
        toggle(box, "Movimiento del avatar (saltitos)", -1, "jump", true);
        title(box, "Duración de las expresiones", -1);
        choice(box, "duration", 4, new String[]{"2 s", "4 s", "8 s", "15 s", "Fija"}, new int[]{2, 4, 8, 15, 0});

        title(box, "Estados base", -1);
        grid(box, 0, 4);
        title(box, "Expresiones rápidas", -1);
        grid(box, 4, Model.KEYS.length);
        box.addView(text("Toca una imagen para cambiarla por otra tuya (PNG con fondo transparente).", 12, GRAY));
        Button restore = new Button(this);
        restore.setText("Restaurar imágenes originales");
        restore.setOnClickListener(v -> {
            Model.restore(this);
            show(true);
        });
        box.addView(restore);
    }

    private void grid(LinearLayout parent, int from, int to) {
        LinearLayout r = null;
        for (int i = from; i < to; i++) {
            if ((i - from) % 3 == 0) {
                r = row();
                parent.addView(r);
            }
            final int index = i;
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER_HORIZONTAL);
            ImageView image = new ImageView(this);
            image.setImageBitmap(Model.get(this, i));
            image.setBackground(card());
            cell.addView(image, dp(84), dp(100));
            TextView name = text(Model.LABELS[i], 11, GRAY);
            name.setGravity(Gravity.CENTER);
            cell.addView(name);
            cell.setOnClickListener(v -> startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 100 + index));
            r.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        // Huecos para que la última fila no se estire
        for (int i = (to - from) % 3; i > 0 && i < 3; i++) {
            r.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code < 100 || result != RESULT_OK || data == null) return;
        if (!Model.replace(this, code - 100, data.getData())) toast("No se pudo leer esa imagen");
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
                OverlayService.refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        r.addView(step("−", v -> bar.setProgress(bar.getProgress() - 1)), dp(40), dp(40));
        r.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(step("+", v -> bar.setProgress(bar.getProgress() + 1)), dp(40), dp(40));
        parent.addView(r);
    }

    private void help(LinearLayout parent, String s) {
        TextView t = text(s, 12, GRAY);
        t.setPadding(0, 0, 0, dp(6));
        parent.addView(t);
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
            if (key.equals("bubble")) {
                if (!on) overlay(OverlayService.HIDE);
                else if (!Settings.canDrawOverlays(this)) askOverlay();
                else ensureBubble();
            }
            if (key.equals("model") && !on) overlay(OverlayService.MODEL_OFF);
            OverlayService.refresh();
        });
        r.addView(s);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (hasMic() && Settings.canDrawOverlays(this) && prefs.getBoolean("bubble", true)) overlay(null);
    }

    private boolean hasMic() {
        return checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
    }

    private void overlay(String action) {
        Intent i = new Intent(this, OverlayService.class).setAction(action);
        if (action == null || action.equals(OverlayService.MODEL_ON)) startForegroundService(i);
        else if (OverlayService.running) startService(i);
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
