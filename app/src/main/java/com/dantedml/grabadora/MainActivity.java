package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class MainActivity extends Activity {
    private static final int FOLDER = 50;
    private static final int BG = 0xFF07121C, CARD = 0xFF0E2233, GRAY = 0xFF8FA9BC;

    private SharedPreferences prefs;
    private LinearLayout content;
    // Las dos pestañas se quedan armadas; cambiar de una a otra solo las desliza
    private final LinearLayout[] pages = new LinearLayout[2];
    private final SwipeScroll[] scrolls = new SwipeScroll[2];
    private Button collectionTab, settingsTab;
    private boolean showingSettings;
    private final android.util.LruCache<String, Bitmap> thumbs = new android.util.LruCache<>(60);
    private final Mic mic = new Mic();
    private final java.util.Map<String, Long> durations = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.concurrent.ExecutorService covers = java.util.concurrent.Executors.newFixedThreadPool(2);
    private final android.os.Handler handler = new android.os.Handler(android.os.Looper.getMainLooper());
    private ProgressBar meter;
    private TextView meterText;
    private boolean visible, recovering, splashPending, ownTrip, wasRecording;
    private View record;
    private TextView headsetStatus;
    private int section; // 0 videos, 1 dañados, 2 papelera
    private long splashUntil;
    private boolean welcoming;
    private RecordButton button;
    private TextView recordLabel;
    private static final long AWAY = 10 * 60_000;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = Config.of(this);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);

        LinearLayout root = column();
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        LinearLayout tabs = row();
        tabs.setPadding(0, dp(6), 0, 0);
        collectionTab = tab("Colección", false);
        settingsTab = tab("Ajustes", true);
        tabs.addView(collectionTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        tabs.addView(settingsTab, new LinearLayout.LayoutParams(0, dp(48), 1));
        root.addView(tabs);

        // El botón flota sobre la colección, a la derecha y por encima del borde
        android.widget.FrameLayout body = new android.widget.FrameLayout(this);
        for (int i = 0; i < 2; i++) {
            pages[i] = column();
            pages[i].setPadding(dp(14), dp(10), dp(14), dp(i == 1 ? 24 : 200));
            scrolls[i] = new SwipeScroll(this, direction -> {
                if ((direction > 0) != showingSettings) show(direction > 0);
            });
            scrolls[i].addView(pages[i]);
            body.addView(scrolls[i], new android.widget.FrameLayout.LayoutParams(-1, -1));
        }
        root.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout recordBox = column();
        recordBox.setGravity(Gravity.CENTER_HORIZONTAL);
        button = new RecordButton(this);
        button.setOnClickListener(v -> {
            if (RecorderService.running) {
                startService(new Intent(this, RecorderService.class).setAction(RecorderService.STOP));
            } else {
                start(new Intent(this, CaptureActivity.class));
            }
        });
        recordBox.addView(button, dp(68), dp(68));
        TextView label = recordLabel = text("Grabar", 13, 0xFFFFFFFF);
        label.setGravity(Gravity.CENTER);
        label.setPadding(dp(12), dp(3), dp(12), dp(3));
        GradientDrawable pill = new GradientDrawable();
        pill.setColor(Icon.FILL);
        pill.setCornerRadius(dp(14));
        label.setBackground(pill);
        label.setOnClickListener(v -> button.performClick());
        recordBox.addView(label);
        record = recordBox;
        android.widget.FrameLayout.LayoutParams corner =
                new android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.RIGHT);
        corner.setMargins(0, 0, dp(18), dp(96));
        body.addView(record, corner);
        setContentView(root);
        splashPending = state == null;
        showingSettings = getIntent().getBooleanExtra("settings", false);
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        showingSettings = i.getBooleanExtra("settings", false);
    }

    @Override protected void onStart() {
        super.onStart();
        // La animación solo sale tras un buen rato sin entrar, no cada vez
        if (splashPending && System.currentTimeMillis() - prefs.getLong("seen", 0) >= AWAY) {
            Splash.show(this);
            splashUntil = android.os.SystemClock.uptimeMillis() + 4000;
        }
        splashPending = false;
    }

    @Override protected void onStop() {
        splashPending = !ownTrip && !isChangingConfigurations();
        ownTrip = false;
        prefs.edit().putLong("seen", System.currentTimeMillis()).apply();
        super.onStop();
    }

    /** Abre otra pantalla sin que al regresar salga la animación de entrada. */
    private void start(Intent i) {
        ownTrip = true;
        startActivity(i);
    }

    @Override protected void onResume() {
        super.onResume();
        visible = true;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            Trash.purge(app);
            Model.preload(app);
        }).start();
        welcome.run();
        makeFolder();
        wasRecording = RecorderService.running;
        // Primero la pestaña a la vista; la otra, cuando la pantalla ya está dibujada
        boolean first = showingSettings;
        rebuild(first);
        show(first);
        handler.postDelayed(() -> { if (visible) rebuild(!first); }, 350);
        handler.post(meterTick);
        handler.post(recordTick);
        hadHeadset = Bluetooth.connected(this);
        getSystemService(android.media.AudioManager.class).registerAudioDeviceCallback(devices, handler);
    }

    private boolean hadHeadset;
    /** Aviso si se desconectan los audífonos con la app abierta (grabando ya avisa el grabador). */
    private final android.media.AudioDeviceCallback devices = new android.media.AudioDeviceCallback() {
        private final Runnable check = () -> {
            boolean now = Bluetooth.connected(MainActivity.this);
            if (hadHeadset && !now && !RecorderService.running) {
                Bluetooth.warn(MainActivity.this, "Audífonos Bluetooth desconectados");
            }
            hadHeadset = now;
        };

        @Override public void onAudioDevicesAdded(android.media.AudioDeviceInfo[] added) {
            handler.postDelayed(check, 700);
        }

        @Override public void onAudioDevicesRemoved(android.media.AudioDeviceInfo[] removed) {
            handler.postDelayed(check, 700);
        }
    };

    @Override protected void onPause() {
        visible = false;
        handler.removeCallbacks(meterTick);
        handler.removeCallbacks(recordTick);
        mic.stop();
        getSystemService(android.media.AudioManager.class).unregisterAudioDeviceCallback(devices);
        super.onPause();
    }

    /** El botón pasa a "Detener" con el tiempo mientras se graba. */
    private final Runnable recordTick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            boolean rec = RecorderService.running;
            button.setStop(rec);
            long ms = RecorderService.elapsed();
            button.setTime(rec && ms >= 0 ? RecorderService.clock(ms) : null);
            recordLabel.setText(rec ? "Detener" : "Grabar");
            if (rec != wasRecording) {
                wasRecording = rec;
                rebuild(false);
            }
            handler.postDelayed(this, 300);
        }
    };

    /** Crea Movies/AlterEgo desde el principio, si no se eligió otra carpeta. */
    private void makeFolder() {
        if (prefs.getString("folder", null) != null) return;
        new java.io.File(android.os.Environment.getExternalStoragePublicDirectory(
                android.os.Environment.DIRECTORY_MOVIES), "AlterEgo").mkdirs();
    }

    /**
     * La primera vez ofrece el permiso de mostrar sobre otras apps (se puede decir que no) y
     * después pide notificaciones, micrófono y videos.
     */
    private final Runnable welcome = new Runnable() {
        @Override public void run() {
            if (!visible || welcoming) return;
            long wait = splashUntil - android.os.SystemClock.uptimeMillis();
            if (wait > 0) {
                handler.removeCallbacks(this);
                handler.postDelayed(this, wait);
                return;
            }
            if (!prefs.getBoolean("welcomed", false) && !Settings.canDrawOverlays(MainActivity.this)) {
                welcoming = true;
                new AlertDialog.Builder(MainActivity.this)
                        .setMessage("Da permiso para mostrar AlterEgo encima de otras apps si quieres "
                                + "habilitar la burbuja flotante y el modelo VTuber.")
                        .setPositiveButton("Dar permiso", (d, w) -> {
                            prefs.edit().putBoolean("wantBubble", true).apply();
                            askOverlay();
                        })
                        .setNegativeButton("Ahora no", null)
                        .setOnDismissListener(d -> {
                            welcoming = false;
                            prefs.edit().putBoolean("welcomed", true).apply();
                            // Si se fue a dar el permiso, lo demás se pide al regresar
                            if (!prefs.getBoolean("wantBubble", false)) run();
                        })
                        .show();
                return;
            }
            prefs.edit().putBoolean("welcomed", true).apply();
            if (prefs.getBoolean("wantBubble", false)) {
                prefs.edit().remove("wantBubble").putBoolean("bubble", Settings.canDrawOverlays(MainActivity.this))
                        .apply();
                rebuild(true);
            }
            if (!prefs.getBoolean("askedPerms", false)) {
                prefs.edit().putBoolean("askedPerms", true).apply();
                askAll();
            } else {
                overlay(null);
            }
        }
    };

    private void askAll() {
        java.util.ArrayList<String> wanted = new java.util.ArrayList<>();
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            wanted.add(Manifest.permission.POST_NOTIFICATIONS);
            wanted.add(Manifest.permission.RECORD_AUDIO);
            wanted.add(Manifest.permission.READ_MEDIA_VIDEO);
        } else {
            wanted.add(Manifest.permission.RECORD_AUDIO);
            wanted.add(Manifest.permission.READ_EXTERNAL_STORAGE);
        }
        ownTrip = true;
        requestPermissions(wanted.toArray(new String[0]), 1);
    }

    /**
     * Deja lista la notificación con los controles (y la burbuja, si la activaste). El permiso de
     * mostrar sobre otras apps ya no se pide solo: únicamente cuando tú enciendes algo que lo usa.
     */
    private void ensureBubble() {
        overlay(null);
    }

    private void askMic() {
        ownTrip = true;
        requestPermissions(android.os.Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO}, 1);
    }

    private void askOverlay() {
        toast("Activa el permiso para AlterEgo y regresa");
        start(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private final Runnable meterTick = new Runnable() {
        @Override public void run() {
            if (!visible) return;
            if (showingSettings) showHeadset();
            if (showingSettings && meter != null && hasMic()) {
                if (RecorderService.running) mic.stop(); else mic.start(MainActivity.this);
                int db = Mic.db(RecorderService.running ? mic.level() : mic.raw(), prefs);
                boolean voice = mic.level() > 0;
                // La barra y el umbral comparten la escala de -70 a -10 dB
                meter.setProgress(Math.max(0, Math.min(60, db + 70)));
                meter.setSecondaryProgress(prefs.getInt("threshold", -39) + 70);
                boolean talking = voice && db > prefs.getInt("threshold", -39);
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
        boolean changed = settings != showingSettings;
        showingSettings = settings;
        collectionTab.setTextColor(settings ? GRAY : Icon.CYAN);
        settingsTab.setTextColor(settings ? Icon.CYAN : GRAY);
        record.setVisibility(settings ? View.GONE : View.VISIBLE);
        int width = getResources().getDisplayMetrics().widthPixels;
        for (int i = 0; i < 2; i++) {
            float to = i == (settings ? 1 : 0) ? 0 : i == 1 ? width : -width;
            scrolls[i].animate().cancel();
            if (changed) {
                scrolls[i].setVisibility(View.VISIBLE);
                final int page = i;
                scrolls[i].animate().translationX(to).setDuration(240).withLayer()
                        .setInterpolator(new android.view.animation.DecelerateInterpolator())
                        .withEndAction(() -> {
                            if (page != (showingSettings ? 1 : 0)) scrolls[page].setVisibility(View.INVISIBLE);
                        }).start();
            } else {
                scrolls[i].setTranslationX(to);
                scrolls[i].setVisibility(to == 0 ? View.VISIBLE : View.INVISIBLE);
            }
        }
    }

    /** Vuelve a armar el contenido de una pestaña conservando su posición. */
    private void rebuild(boolean settings) {
        if (settings) {
            content = pages[1];
            content.removeAllViews();
            sections = 0;
            buildSettings();
            return;
        }
        // La lista se busca aparte para que la pantalla no se trabe; mientras, se queda la anterior
        int ticket = ++loads;
        android.content.Context app = getApplicationContext();
        new Thread(() -> {
            java.util.ArrayList<Videos.Entry> videos = Videos.list(app);
            int damaged = Journal.damaged(app).length, trashed = Trash.list(app).size();
            handler.post(() -> {
                if (ticket != loads || isDestroyed()) return;
                content = pages[0];
                content.removeAllViews();
                buildCollection(videos, damaged, trashed);
            });
        }).start();
    }

    private int loads;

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
            start(free_ ? new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, app)
                    : new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, app));
        });
        box.addView(battery);
        box.addView(text(free_ ? "Para volver al ahorro: entra en Ahorro de batería y elige la opción."
                : "Sin restricciones evita que el sistema cierre la burbuja.", 12, GRAY));
        addCard(content, box);
    }

    private TextView subTab(String name, int which) {
        TextView t = text(name, 14, which == section ? BG : 0xFFFFFFFF);
        t.setGravity(Gravity.CENTER);
        t.setPadding(0, dp(9), 0, dp(9));
        GradientDrawable g = new GradientDrawable();
        g.setCornerRadius(dp(20));
        g.setColor(which == section ? Icon.CYAN : CARD);
        t.setBackground(g);
        t.setOnClickListener(v -> {
            section = which;
            rebuild(false);
        });
        return t;
    }

    private void notice(String message) {
        TextView t = text(message, 13, 0xFFFFD9A0);
        t.setBackground(card());
        t.setPadding(dp(14), dp(10), dp(14), dp(10));
        addCard(content, t);
    }

    private void buildTrash() {
        notice("⏳ Cada video se elimina solo 5 días después de moverlo aquí.");
        notice("⚠ Lo que elimines desde la papelera se borra para siempre.");
        java.util.ArrayList<Trash.Item> items = Trash.list(this);
        if (items.isEmpty()) {
            content.addView(text("La papelera está vacía.", 16, GRAY));
            return;
        }
        for (Trash.Item item : items) {
            LinearLayout box = row();
            box.setBackground(card());
            box.setPadding(dp(10), dp(10), dp(4), dp(10));
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            box.addView(thumb, dp(64), dp(64));
            loadCover(item.uri, thumb, null);
            LinearLayout words = column();
            words.setPadding(dp(10), 0, 0, 0);
            words.addView(text(item.name, 13, 0xFFFFFFFF));
            int days = item.daysLeft();
            words.addView(text("Se eliminará en " + days + (days == 1 ? " día" : " días"), 12, 0xFFFFD9A0));
            TextView restore = text("↺ Restaurar", 14, Icon.CYAN);
            restore.setPadding(0, dp(6), dp(12), dp(2));
            restore.setOnClickListener(v -> {
                if (!Trash.restore(this, item)) toast("No se pudo restaurar");
                rebuild(false);
            });
            words.addView(restore);
            box.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            // Basurero rojo neón: borrar para siempre
            ImageView bin = new ImageView(this);
            bin.setImageResource(R.drawable.ic_trash);
            bin.setColorFilter(0xFFFF1F4B);
            bin.setPadding(dp(10), dp(10), dp(10), dp(10));
            bin.setContentDescription("Eliminar para siempre");
            bin.setOnClickListener(v -> Confirm.ask(this, "¿Deseas eliminar permanentemente el video?",
                    item.name, () -> {
                        Trash.delete(this, item);
                        rebuild(false);
                    }));
            box.addView(bin, dp(48), dp(48));
            addCard(content, box);
        }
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
                rebuild(false);
                new Thread(() -> {
                    boolean ok = Journal.recover(getApplicationContext(), file);
                    handler.post(() -> {
                        recovering = false;
                        toast(ok ? "Video recuperado" : "No se pudo recuperar. Revisa que haya espacio libre.");
                        if (ok) section = 0;
                        rebuild(false);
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
                        rebuild(false);
                    })
                    .setNegativeButton("Cancelar", null).show());
            buttons.addView(recover, new LinearLayout.LayoutParams(0, -2, 1));
            buttons.addView(delete, new LinearLayout.LayoutParams(0, -2, 1));
            box.addView(buttons);
            addCard(content, box);
        }
    }

    private void buildCollection(java.util.ArrayList<Videos.Entry> videos, int damaged, int trashed) {
        buildStatus();
        LinearLayout sub = row();
        sub.addView(subTab("Videos", 0), new LinearLayout.LayoutParams(0, -2, 1));
        sub.addView(subTab("Dañados (" + damaged + ")", 1),
                new LinearLayout.LayoutParams(0, -2, 1));
        sub.addView(subTab("Papelera (" + trashed + ")", 2), new LinearLayout.LayoutParams(0, -2, 1));
        addCard(content, sub);
        if (section == 1) {
            buildDamaged();
            return;
        }
        if (section == 2) {
            buildTrash();
            return;
        }
        if (videos.isEmpty()) {
            content.addView(text("Todavía no hay grabaciones.", 16, GRAY));
            return;
        }
        SimpleDateFormat date = new SimpleDateFormat("dd/MM/yyyy HH:mm", Locale.getDefault());
        for (Videos.Entry video : videos) {
            LinearLayout item = row();
            item.setBackground(card());
            item.setPadding(dp(10), dp(10), dp(10), dp(10));
            ImageView thumb = new ImageView(this);
            thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
            item.addView(thumb, dp(72), dp(72));
            LinearLayout words = column();
            words.setPadding(dp(12), 0, 0, 0);
            words.addView(text(video.name, 14, 0xFFFFFFFF));
            TextView info = text("", 13, GRAY);
            words.addView(info);
            item.addView(words, new LinearLayout.LayoutParams(0, -2, 1));
            String when = date.format(new Date(video.date));
            String size = android.text.format.Formatter.formatFileSize(this, video.size);
            java.util.function.LongConsumer describe = ms -> info.setText(when + "\nDuración "
                    + (ms < 0 ? "…" : String.format(Locale.US, "%d:%02d", ms / 60000, ms / 1000 % 60)) + " · " + size);
            Long known = durations.get(video.uri.toString());
            describe.accept(known != null ? known : video.duration);
            loadCover(video.uri, thumb, video.duration < 0 ? describe : null);
            item.setBackground(null);
            item.setPadding(0, 0, 0, 0);
            LinearLayout clip = column();
            clip.setBackground(card());
            clip.setPadding(dp(10), dp(10), dp(10), dp(6));
            clip.addView(item);
            LinearLayout actions = row();
            actions.addView(clipAction("▶ Reproducir", v -> open(video.uri)), new LinearLayout.LayoutParams(0, dp(40), 1));
            actions.addView(clipAction("✎ Renombrar", v -> start(new Intent(this, RenameActivity.class)
                    .setData(video.uri))), new LinearLayout.LayoutParams(0, dp(40), 1));
            actions.addView(clipAction("🗑 Papelera", v -> confirmTrash(video.uri, video.name)),
                    new LinearLayout.LayoutParams(0, dp(40), 1));
            clip.addView(actions);
            clip.setOnClickListener(v -> open(video.uri));
            clip.setOnLongClickListener(v -> {
                share(video.uri);
                return true;
            });
            addCard(content, clip);
        }
    }

    /** Portada: un cuadro de la mitad del video. */
    private void loadCover(Uri uri, ImageView view, java.util.function.LongConsumer duration) {
        Bitmap saved = thumbs.get(uri.toString());
        if (saved != null) {
            view.setImageBitmap(saved);
            return;
        }
        view.setBackgroundColor(0xFF17344A);
        covers.execute(() -> {
            long[] ms = {-1};
            Bitmap frame = Videos.cover(this, uri, ms);
            if (frame != null) thumbs.put(uri.toString(), frame);
            if (ms[0] >= 0) durations.put(uri.toString(), ms[0]);
            view.post(() -> {
                if (frame != null) view.setImageBitmap(frame);
                if (duration != null && ms[0] >= 0) duration.accept(ms[0]);
            });
        });
    }

    private void open(Uri uri) {
        start(new Intent(this, PlayerActivity.class).setData(uri));
    }

    private TextView clipAction(String name, View.OnClickListener action) {
        TextView t = text(name, 14, Icon.CYAN);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(action);
        return t;
    }

    private void share(Uri uri) {
        start(Intent.createChooser(new Intent(Intent.ACTION_SEND).setType("video/mp4")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION), "Compartir"));
    }

    private void confirmTrash(Uri uri, String name) {
        Confirm.ask(this, "¿Mover este video a la papelera de reciclaje?", name, () -> {
            if (!Trash.move(this, uri)) toast("No se pudo mover. Si es de una instalación anterior, bórralo desde tu galería.");
            rebuild(false);
        });
    }

    // ---------- Ajustes ----------

    private void buildSettings() {
        LinearLayout audio = section("Fuente de audio", Icon.MIC);
        TextView[] sources = choice(audio, "source", Config.BOTH, new String[]{"Ambos", "Micrófono", "Audio interno"},
                new int[]{Config.BOTH, Config.MIC_ONLY, Config.INTERNAL_ONLY});
        LinearLayout micVolume = column(), gameVolume = column();
        audio.addView(micVolume);
        audio.addView(gameVolume);
        slider(micVolume, "Volumen del micrófono", "mic", 0, 200, 100, "%", "Más de 100% amplifica.");
        slider(gameVolume, "Volumen del audio interno", "internal", 0, 200, 100, "%",
                "El sonido del juego o la app. Más de 100% amplifica.");
        LinearLayout stream = column();
        audio.addView(stream);
        toggle(stream, "Modo streaming", Icon.MIC, "stream", false);
        help(stream, "El audio interno baja mientras hablas y vuelve a la normalidad al dejar de hacerlo "
                + "(respeta los 2 porcentajes de sonido que estableciste en audio interno y micrófono). "
                + "Para activarse necesitas habilitar ambos.");
        slider(stream, "Cuánto baja al hablar", "duck", 10, 80, 50, "%",
                "Del volumen que pusiste al audio interno. Más = se oye menos el juego mientras hablas.");
        Runnable lockVolumes = () -> {
            int source = prefs.getInt("source", Config.BOTH);
            enable(micVolume, source == Config.BOTH || source == Config.MIC_ONLY);
            micVolume.setAlpha(source == Config.BOTH || source == Config.MIC_ONLY ? 1 : .35f);
            enable(gameVolume, source == Config.BOTH || source == Config.INTERNAL_ONLY);
            gameVolume.setAlpha(source == Config.BOTH || source == Config.INTERNAL_ONLY ? 1 : .35f);
            enable(stream, source == Config.BOTH);
            stream.setAlpha(source == Config.BOTH ? 1 : .35f);
        };
        lockVolumes.run();
        for (int i = 0; i < sources.length; i++) {
            int value = new int[]{Config.BOTH, Config.MIC_ONLY, Config.INTERNAL_ONLY}[i];
            sources[i].setOnClickListener(v -> {
                prefs.edit().putInt("source", value).apply();
                paint(sources, new int[]{Config.BOTH, Config.MIC_ONLY, Config.INTERNAL_ONLY}, value);
                lockVolumes.run();
            });
        }
        toggle(audio, "Reducción de ruido", -1, "noise", false);
        help(audio, "Siempre hay un filtro suave. Actívala para limpiar más tu voz (ventilador, estática).");
        slider(audio, "Fuerza de la reducción", "noiseStrength", 0, 100, 60, "%",
                "Cuánto limpia. Si tu voz suena rara o cortada, bájala.");
        toggle(audio, "Micrófono Bluetooth", Icon.MIC, "btMic", false);
        headsetStatus = text("", 13, GRAY);
        headsetStatus.setPadding(0, 0, 0, dp(4));
        audio.addView(headsetStatus);
        showHeadset();
        help(audio, "Graba con el micrófono de tus audífonos. Android lo pasa a modo llamada: baja la calidad, "
                + "llega con algo de retraso y el juego puede ir a tirones. Para la mejor calidad déjalo apagado.");
        String report = prefs.getString("audioReport", null);
        if (report != null) {
            title(audio, "Informe de la última grabación", -1);
            help(audio, report + "\nSi algo se oyó mal, mándame una captura de esto.");
        }
        slider(audio, "Sincronía de audífonos", "btSync", 0, 400, 200, " ms",
                "Solo con su micrófono. Si tu voz se oye tarde en el video, súbelo; si se adelanta, bájalo.");

        buildStorage();

        LinearLayout video = section("Video", Icon.VIDEO);
        title(video, "Resolución", Icon.HD);
        help(video, "Más resolución = imagen más nítida y archivos más pesados.");
        choice(video, "res", 1080, new String[]{"240p", "360p", "480p", "720p", "1080p", "1440p", "2160p"},
                new int[]{240, 360, 480, 720, 1080, 1440, 2160});
        title(video, "FPS", Icon.FPS);
        help(video, "Cuadros por segundo: más = movimiento más fluido.");
        choice(video, "fps", 60, new String[]{"15", "24", "30", "45", "60", "90", "120"},
                new int[]{15, 24, 30, 45, 60, 90, 120});
        title(video, "Calidad", Icon.HQ);
        slider(video, "Bitrate", "bitrate", 1, 16, 12, " Mbps", "Más Mbps = mejor imagen y archivos más pesados.");
        title(video, "Orientación", Icon.ROTATE);
        help(video, "Adaptable usa la posición del teléfono al empezar; la forma del video ya no cambia después.");
        choice(video, "orientation", Config.ADAPTIVE, new String[]{"Horizontal", "Vertical", "Adaptable"},
                new int[]{Config.HORIZONTAL, Config.VERTICAL, Config.ADAPTIVE});

        LinearLayout control = section("Control", -1);
        title(control, "Conteo antes de grabar", Icon.TIMER);
        help(control, "Puedes saltarlo con el botón Empezar.");
        choice(control, "countdown", 3, new String[]{"No", "3 s", "5 s", "10 s"}, new int[]{0, 3, 5, 10});
        toggle(control, "Agitar para detener", Icon.SHAKE, "shakeOn", false);
        slider(control, "Sensibilidad al agitar", "shakeSens", 1, 100, 50, "%",
                "Más sensibilidad = es más fácil detener el video. Menos = hay que agitar más fuerte.");
        toggle(control, "Ocultar burbuja al grabar", Icon.HIDE, "hide", false);
        toggle(control, "Ventana al terminar de grabar", Icon.POPUP, "popup", true);
        toggle(control, "Grabar una sola app", Icon.SINGLE, "single", false);
        control.addView(text("Con una sola app, Android deja fuera del video la burbuja, el pincel y tu personaje.",
                12, GRAY));
        toggle(control, "Burbuja flotante", Icon.BUBBLE, "bubble", false);
        control.addView(text("Es opcional y pide el permiso de mostrar sobre otras apps. Sin ella, grabas y "
                + "detienes desde la notificación. El modelo y el pincel también usan ese permiso.", 12, GRAY));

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
        stop.setOnClickListener(v -> {
            overlay(OverlayService.MODEL_OFF);
            // El bloqueo se quita junto con el modelo: se actualiza su interruptor
            handler.postDelayed(() -> rebuild(true), 200);
        });
        buttons.addView(start, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(stop, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(buttons);
        box.addView(text("Arrástralo para moverlo, pellízcalo para cambiar su tamaño y tócalo para las expresiones.",
                12, GRAY));

        TextView heading = text("Transparencia del modelo", 18, 0xFFFFFFFF);
        heading.setTypeface(null, android.graphics.Typeface.BOLD);
        heading.setPadding(0, dp(14), 0, 0);
        box.addView(heading);
        help(box, "0% se ve sólido. Entre más alto, más se ve el juego a través del personaje.");
        clearness(box, "Modelo en general", "opacity", 0, 80, 100, "Cuando no está bloqueado.");
        clearness(box, "Modelo bloqueado", "lockedIdle", 20, 80, 60,
                "Mientras estás callado. También es tu señal de que está bloqueado.");
        clearness(box, "Modelo bloqueado al hablar", "lockedTalk", 20, 80, 80, "Mientras hablas.");
        toggle(box, "Bloquear modelo", -1, "locked", false);
        help(box, "Los toques pasan al juego. Para abrir sus opciones deja presionado segundo y medio el centro "
                + "de su cabeza. Desde 20% de transparencia, porque Android no deja pasar toques con menos.");

        title(box, "Medidor del micrófono", Icon.MIC);
        meterText = text("", 13, GRAY);
        box.addView(meterText);
        meter = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        meter.setMax(60);
        meter.setSecondaryProgressTintList(ColorStateList.valueOf(0xAAFFFFFF));
        box.addView(meter, new LinearLayout.LayoutParams(-1, dp(28)));
        box.addView(text("La boca se abre cuando la barra de color pasa la marca blanca del umbral.", 12, GRAY));
        slider(box, "Umbral de voz", "threshold", -65, -15, -39, " dB",
                "Qué tan fuerte debes hablar para que abra la boca. -39 suele ir bien. Si se mueve con ruidos, "
                + "súbelo poco a poco (por ejemplo -33). Si no te capta, bájalo (por ejemplo -45).");
        slider(box, "Ganancia", "gain", 10, 40, 20, v -> v / 10f + "x",
                "Amplifica lo que el modelo oye. 1.0x es tal cual y 2.0x lo duplica (recomendado). Súbela si "
                + "hablas bajo y la boca casi no se mueve. No cambia el audio grabado.");
        slider(box, "Suavizado", "smooth", 0, 100, 50, "%",
                "Cuánto sigue moviendo la boca en tus pausas. Más alto = se corta menos.");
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
            rebuild(true);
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
            cell.setOnClickListener(v -> {
                ownTrip = true;
                startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                        .addCategory(Intent.CATEGORY_OPENABLE).setType("image/*"), 100 + index);
            });
            r.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        // Huecos para que la última fila no se estire
        for (int i = (to - from) % 3; i > 0 && i < 3; i++) {
            r.addView(new View(this), new LinearLayout.LayoutParams(0, 1, 1));
        }
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result != RESULT_OK || data == null) return;
        if (code == FOLDER) {
            // Permiso permanente para seguir guardando ahí
            getContentResolver().takePersistableUriPermission(data.getData(),
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            prefs.edit().putString("folder", data.getData().toString()).apply();
            return;
        }
        if (code < 100) return;
        if (!Model.replace(this, code - 100, data.getData())) toast("No se pudo leer esa imagen");
    }

    /** El azul del tache, un poco aclarado para que las letras se lean sobre el fondo oscuro. */
    private static final int NEON = 0xFF2F86FF;
    private int accent = Icon.CYAN, sections;

    private LinearLayout section(String name, int icon) {
        accent = sections++ % 2 == 0 ? Icon.CYAN : NEON;
        LinearLayout box = column();
        GradientDrawable frame = card();
        frame.setStroke(dp(accent == NEON ? 2 : 1), accent == NEON ? Icon.ELECTRIC : 0xFF1E5570);
        box.setBackground(frame);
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
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        t.setPadding(icon >= 0 ? dp(10) : 0, 0, 0, 0);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        parent.addView(r);
        return r;
    }

    private TextView[] choice(LinearLayout parent, String key, int def, String[] names, int[] values) {
        HorizontalScrollView h = new HorizontalScrollView(this);
        LinearLayout r = row();
        TextView[] chips = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int value = values[i];
            TextView chip = text(names[i], 14, 0xFFFFFFFF);
            chip.setTag(accent);
            chip.setPadding(dp(14), dp(8), dp(14), dp(8));
            chip.setOnClickListener(v -> {
                prefs.edit().putInt(key, value).apply();
                paint(chips, values, value);
                if (key.equals("res") && value > 1080 || key.equals("fps") && value > 60) warnHeavy();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
            lp.rightMargin = dp(8);
            r.addView(chip, lp);
            chips[i] = chip;
        }
        paint(chips, values, prefs.getInt(key, def));
        h.addView(r);
        parent.addView(h);
        return chips;
    }

    private void enable(View v, boolean on) {
        v.setEnabled(on);
        if (v instanceof android.view.ViewGroup) {
            android.view.ViewGroup group = (android.view.ViewGroup) v;
            for (int i = 0; i < group.getChildCount(); i++) enable(group.getChildAt(i), on);
        }
    }

    private void warnHeavy() {
        new AlertDialog.Builder(this)
                .setMessage("En algunos dispositivos, con una pantalla de calidad o FPS limitados, quizá no se "
                        + "note la diferencia y solo aumente el consumo de batería y almacenamiento.")
                .setPositiveButton("Entendido", null)
                .show();
    }

    private void showHeadset() {
        if (headsetStatus == null) return;
        android.media.AudioDeviceInfo found = Bluetooth.device(this);
        headsetStatus.setText(found == null ? "● Sin audífonos con micrófono detectados"
                : "● Detectados: " + found.getProductName());
        headsetStatus.setTextColor(found == null ? 0xFFFF6B7A : 0xFF4CE06A);
    }

    // ---------- Dónde se guarda ----------

    private void buildStorage() {
        LinearLayout box = section("Guardar videos en", -1);
        box.addView(text(Videos.folderName(this), 15, Icon.CYAN));
        LinearLayout buttons = row();
        Button choose = new Button(this);
        choose.setText("Elegir carpeta");
        choose.setOnClickListener(v -> {
            ownTrip = true;
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), FOLDER);
        });
        Button normal = new Button(this);
        normal.setText("Predeterminada");
        normal.setOnClickListener(v -> {
            prefs.edit().remove("folder").apply();
            makeFolder();
            rebuild(true);
        });
        buttons.addView(choose, new LinearLayout.LayoutParams(0, -2, 1));
        buttons.addView(normal, new LinearLayout.LayoutParams(0, -2, 1));
        box.addView(buttons);
        boolean card = false;
        for (java.io.File f : getExternalFilesDirs(null)) {
            card |= f != null && android.os.Environment.isExternalStorageRemovable(f);
        }
        box.addView(text(card ? "Hay una tarjeta SD: aparece en el menú ☰ del selector de carpetas."
                : "Si pones una tarjeta SD, también podrás elegir una carpeta en ella.", 12, GRAY));
    }

    private void paint(TextView[] chips, int[] values, int selected) {
        for (int i = 0; i < chips.length; i++) {
            boolean on = values[i] == selected;
            GradientDrawable g = new GradientDrawable();
            g.setCornerRadius(dp(20));
            g.setColor(on ? chips[i].getTag() instanceof Integer ? (Integer) chips[i].getTag() : Icon.CYAN : 0xFF17344A);
            chips[i].setBackground(g);
            chips[i].setTextColor(on ? BG : 0xFFFFFFFF);
        }
    }

    private void slider(LinearLayout parent, String name, String key, int min, int max, int def, String unit,
                        String help) {
        slider(parent, name, key, min, max, def, v -> v + unit, help);
    }

    private void slider(LinearLayout parent, String name, String key, int min, int max, int def,
                        java.util.function.IntFunction<String> format, String help) {
        bar(parent, name, min, max, prefs.getInt(key, def), format, help, v -> prefs.edit().putInt(key, v).apply());
    }

    /** Muestra transparencia aunque por dentro se guarde la opacidad. */
    private void clearness(LinearLayout parent, String name, String key, int min, int max, int opacity, String help) {
        int start = Math.max(min, Math.min(max, 100 - prefs.getInt(key, opacity)));
        bar(parent, name, min, max, start, v -> v + "%", help, v -> prefs.edit().putInt(key, 100 - v).apply());
    }

    private void bar(LinearLayout parent, String name, int min, int max, int start,
                     java.util.function.IntFunction<String> format, String help,
                     java.util.function.IntConsumer save) {
        TextView label = text(name + ": " + format.apply(start), 15, 0xFFFFFFFF);
        label.setTypeface(null, android.graphics.Typeface.BOLD);
        label.setPadding(0, dp(12), 0, dp(2));
        parent.addView(label);
        help(parent, help);
        LinearLayout r = row();
        SeekBar bar = new SeekBar(this);
        bar.setMin(min);
        bar.setMax(max);
        bar.setProgress(start);
        bar.setProgressTintList(ColorStateList.valueOf(accent));
        bar.setThumbTintList(ColorStateList.valueOf(accent));
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int value, boolean user) {
                save.accept(value);
                label.setText(name + ": " + format.apply(value));
                OverlayService.refresh();
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        r.addView(step("−", by -> bar.setProgress(bar.getProgress() - by), max - min), dp(40), dp(40));
        r.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        r.addView(step("+", by -> bar.setProgress(bar.getProgress() + by), max - min), dp(40), dp(40));
        parent.addView(r);
    }

    private void help(LinearLayout parent, String s) {
        TextView t = text(s, 12, GRAY);
        t.setPadding(0, 0, 0, dp(6));
        parent.addView(t);
    }

    /** Un toque cambia en 1; dejándolo apretado sigue solo, y más rápido en barras largas. */
    private TextView step(String s, java.util.function.IntConsumer change, int range) {
        TextView t = text(s, 24, accent);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(v -> change.accept(1));
        int[] times = {0};
        Runnable repeat = new Runnable() {
            @Override public void run() {
                if (!t.isAttachedToWindow()) return;
                change.accept(++times[0] > 15 ? Math.max(1, range / 80) : 1);
                handler.postDelayed(this, 60);
            }
        };
        t.setOnLongClickListener(v -> {
            v.getParent().requestDisallowInterceptTouchEvent(true);
            times[0] = 0;
            handler.post(repeat);
            return true;
        });
        t.setOnTouchListener((v, e) -> {
            int action = e.getActionMasked();
            if (action == android.view.MotionEvent.ACTION_UP || action == android.view.MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(repeat);
            }
            return false;
        });
        return t;
    }

    private void toggle(LinearLayout parent, String name, int icon, String key, boolean def) {
        LinearLayout r = title(parent, name, icon);
        Switch s = new Switch(this);
        Toggle.style(s);
        s.setChecked(prefs.getBoolean(key, def)
                && (!key.equals("bubble") || Settings.canDrawOverlays(this)));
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
        overlay(null);
        rebuild(false);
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
