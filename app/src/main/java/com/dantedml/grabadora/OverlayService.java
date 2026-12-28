package com.dantedml.grabadora;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.*;
import android.view.*;
import android.widget.*;

/** Burbuja flotante, su menú, el pincel y el personaje. */
public class OverlayService extends Service {
    static final String HIDE = "hide";
    static volatile boolean running;
    private static OverlayService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private ImageView bubble, target;
    private FrameLayout menu;
    private BrushView brush;
    private LinearLayout brushBar, faces;
    private Avatar avatar;
    private WindowManager.LayoutParams bubbleParams, avatarParams;
    private volatile int ownLevel;
    private volatile boolean listening;
    private Thread listener;

    static void refresh() {
        if (instance != null) instance.main.post(instance::update);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && HIDE.equals(i.getAction())) {
            close();
            return START_NOT_STICKY;
        }
        if (!running) {
            try {
                NotificationManager nm = getSystemService(NotificationManager.class);
                nm.createNotificationChannel(new NotificationChannel("bubble", "Burbuja",
                        NotificationManager.IMPORTANCE_MIN));
                startForeground(2, new Notification.Builder(this, "bubble")
                        .setSmallIcon(android.R.drawable.presence_video_online)
                        .setContentTitle("Burbuja de AlterEgo activa").build(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                                | (Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0));
            } catch (Exception e) {
                stopSelf();
                return START_NOT_STICKY;
            }
            running = true;
            instance = this;
            wm = getSystemService(WindowManager.class);
            showBubble();
        }
        update();
        return START_NOT_STICKY;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private int screenWidth() { return wm.getCurrentWindowMetrics().getBounds().width(); }
    private int screenHeight() { return wm.getCurrentWindowMetrics().getBounds().height(); }

    private WindowManager.LayoutParams params(int w, int h, int extraFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | extraFlags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        return p;
    }

    private void remove(View v) {
        if (v != null && v.isAttachedToWindow()) wm.removeView(v);
    }

    private void showBubble() {
        bubble = new ImageView(this);
        bubble.setImageResource(R.drawable.burbuja);
        bubbleParams = params(dp(64), dp(64), 0);
        bubbleParams.y = screenHeight() / 3;
        drag(bubble, bubbleParams, this::showMenu, true);
        wm.addView(bubble, bubbleParams);
    }

    /** Arrastrar y tocar. La burbuja se pega al borde y se quita sobre la X. */
    private void drag(View view, WindowManager.LayoutParams p, Runnable tap, boolean isBubble) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startX, startY;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        startX = p.x;
                        startY = p.y;
                        moved = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                        if (!moved) break;
                        p.x = startX + (int) dx;
                        p.y = startY + (int) dy;
                        wm.updateViewLayout(v, p);
                        if (isBubble) showTarget(overTarget(e));
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        remove(target);
                        target = null;
                        if (!moved) {
                            if (e.getActionMasked() == MotionEvent.ACTION_UP) tap.run();
                        } else if (isBubble) {
                            if (overTarget(e)) {
                                Config.of(OverlayService.this).edit().putBoolean("bubble", false).apply();
                                close();
                            } else {
                                p.x = p.x + p.width / 2 < screenWidth() / 2 ? 0 : screenWidth() - p.width;
                                wm.updateViewLayout(v, p);
                            }
                        }
                        break;
                }
                return true;
            }
        });
    }

    private boolean overTarget(MotionEvent e) {
        return Math.abs(e.getRawX() - screenWidth() / 2f) < dp(70) && e.getRawY() > screenHeight() - dp(200);
    }

    private void showTarget(boolean over) {
        if (target == null) {
            target = new ImageView(this);
            target.setImageResource(R.drawable.cerrar);
            WindowManager.LayoutParams p = params(dp(72), dp(72), WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            p.y = dp(80);
            wm.addView(target, p);
        }
        target.setScaleX(over ? 1.3f : 1);
        target.setScaleY(over ? 1.3f : 1);
    }

    private void showMenu() {
        closeMenu();
        int w = screenWidth(), h = screenHeight();
        menu = new FrameLayout(this);
        menu.setBackgroundColor(0x88000000);
        menu.setOnClickListener(v -> closeMenu());
        boolean left = bubbleParams.x < w / 2;
        int radius = dp(110);
        int cx = left ? dp(44) : w - dp(44);
        int cy = Math.max(radius + dp(50), Math.min(h - radius - dp(90), bubbleParams.y));
        boolean rec = RecorderService.running;

        int count = rec ? 5 : 4;
        for (int n = 0; n < count; n++) {
            double a = Math.toRadians(-90 + n * 180.0 / (count - 1));
            int x = cx + (int) (Math.cos(a) * radius) * (left ? 1 : -1);
            int y = cy + (int) (Math.sin(a) * radius);
            if (n == 0) {
                boolean paused = RecorderService.paused;
                option(x, y, rec && !paused ? Icon.PAUSE : Icon.RECORD,
                        !rec ? "Grabar" : paused ? "Seguir" : "Pausa", () -> {
                            if (rec) sendRecorder(RecorderService.PAUSE);
                            else startActivity(new Intent(this, CaptureActivity.class)
                                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                        });
            } else if (n == 1) {
                option(x, y, Icon.HOME, "Inicio", () -> startActivity(new Intent(this, MainActivity.class)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)));
            } else if (n == 2) {
                option(x, y, Icon.BRUSH, "Pincel", this::toggleBrush);
            } else if (n == 3) {
                option(x, y, Icon.USER, avatar == null ? "Personaje" : "Quitar", this::toggleAvatar);
            } else {
                option(x, y, Icon.STOP, "Detener", () -> sendRecorder(RecorderService.STOP));
            }
        }
        wm.addView(menu, params(-1, -1, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN));
    }

    private void option(int x, int y, int icon, String name, Runnable action) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        Icon i = new Icon(this, icon);
        i.ring = true;
        box.addView(i, dp(52), dp(52));
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        box.addView(t);
        box.setOnClickListener(v -> {
            closeMenu();
            action.run();
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(80), -2);
        lp.leftMargin = x - dp(40);
        lp.topMargin = y - dp(26);
        menu.addView(box, lp);
    }

    private void closeMenu() {
        remove(menu);
        menu = null;
    }

    private void sendRecorder(String action) {
        if (RecorderService.running) startService(new Intent(this, RecorderService.class).setAction(action));
    }

    private void toggleBrush() {
        if (brush != null) {
            remove(brush);
            remove(brushBar);
            brush = null;
            brushBar = null;
            return;
        }
        brush = new BrushView(this);
        wm.addView(brush, params(-1, -1, 0));
        brushBar = bar();
        for (int color : new int[]{0xFFFF2A3C, 0xFF1E8BFF, 0xFFFFE23D, 0xFFFFFFFF}) {
            View dot = new View(this);
            GradientDrawable g = new GradientDrawable();
            g.setShape(GradientDrawable.OVAL);
            g.setColor(color);
            dot.setBackground(g);
            dot.setOnClickListener(v -> brush.color = color);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(30), dp(30));
            lp.setMargins(dp(6), 0, dp(6), 0);
            brushBar.addView(dot, lp);
        }
        chip(brushBar, "Deshacer", () -> brush.undo());
        chip(brushBar, "Borrar", () -> brush.clear());
        chip(brushBar, "✕", this::toggleBrush);
        addBar(brushBar);
    }

    private LinearLayout bar() {
        LinearLayout l = new LinearLayout(this);
        l.setGravity(Gravity.CENTER);
        l.setPadding(dp(8), dp(6), dp(8), dp(6));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xEE0B2233);
        g.setCornerRadius(dp(24));
        l.setBackground(g);
        return l;
    }

    private void addBar(View v) {
        WindowManager.LayoutParams p = params(-2, -2, 0);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(24);
        wm.addView(v, p);
    }

    private void chip(LinearLayout parent, String name, Runnable action) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextColor(0xFFFFFFFF);
        t.setPadding(dp(8), dp(8), dp(8), dp(8));
        t.setOnClickListener(v -> action.run());
        parent.addView(t);
    }

    private void toggleAvatar() {
        if (avatar != null) {
            remove(avatar);
            closeFaces();
            avatar = null;
            update();
            return;
        }
        avatar = new Avatar(this, () -> RecorderService.running ? RecorderService.level : ownLevel);
        int size = dp(Config.of(this).getInt("avatarSize", 150));
        avatarParams = params(size, size * 568 / 451, 0);
        avatarParams.x = 0;
        avatarParams.y = screenHeight() - avatarParams.height;
        drag(avatar, avatarParams, this::showFaces, false);
        wm.addView(avatar, avatarParams);
        update();
    }

    /** Al tocar el personaje aparecen las expresiones. */
    private void showFaces() {
        if (faces != null) {
            closeFaces();
            return;
        }
        faces = bar();
        for (int i = 0; i < Avatar.NAMES.length; i++) {
            final int index = i;
            chip(faces, Avatar.NAMES[i], () -> {
                if (avatar != null) avatar.express(index);
                closeFaces();
            });
        }
        addBar(faces);
    }

    private void closeFaces() {
        remove(faces);
        faces = null;
    }

    /** Ajusta la visibilidad de la burbuja y el uso del micrófono propio. */
    private void update() {
        if (bubble == null) return;
        boolean hide = RecorderService.running && Config.of(this).getBoolean("hide", false);
        bubble.setVisibility(hide ? View.GONE : View.VISIBLE);
        closeMenu();
        if (avatar != null && !RecorderService.running) listen();
        else stopListening();
    }

    @SuppressWarnings("MissingPermission")
    private void listen() {
        if (listening) return;
        listening = true;
        listener = new Thread(() -> {
            AudioRecord record = null;
            try {
                int size = Math.max(4096, AudioRecord.getMinBufferSize(16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                record.startRecording();
                short[] data = new short[1024];
                while (listening) {
                    int n = record.read(data, 0, data.length);
                    if (n <= 0) break;
                    ownLevel = RecorderService.rms(data, n);
                }
            } catch (Exception ignored) {
            } finally {
                if (record != null) record.release();
            }
        });
        listener.start();
    }

    private void stopListening() {
        listening = false;
        ownLevel = 0;
        if (listener != null) {
            try { listener.join(500); } catch (InterruptedException ignored) { }
            listener = null;
        }
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (bubble == null) return;
        closeMenu();
        main.postDelayed(() -> {
            if (bubble == null) return;
            bubbleParams.x = bubbleParams.x == 0 ? 0 : screenWidth() - bubbleParams.width;
            bubbleParams.y = Math.min(bubbleParams.y, screenHeight() - bubbleParams.height);
            wm.updateViewLayout(bubble, bubbleParams);
        }, 200);
    }

    private void close() {
        stopSelf();
    }

    @Override public void onDestroy() {
        stopListening();
        if (wm != null) {
            closeMenu();
            closeFaces();
            remove(bubble);
            remove(target);
            remove(brush);
            remove(brushBar);
            remove(avatar);
        }
        bubble = null;
        running = false;
        instance = null;
        super.onDestroy();
    }
}
