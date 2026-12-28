package com.dantedml.grabadora;

import android.app.*;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.widget.*;

import java.util.ArrayList;

/** Burbuja flotante, su menú, el pincel y el personaje. */
public class OverlayService extends Service {
    static final String HIDE = "hide", MODEL_ON = "modelOn", MODEL_OFF = "modelOff";
    static volatile boolean running, bubbleShown;
    private static OverlayService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private ImageView bubble, target;
    private FrameLayout menu;
    private BrushView brush;
    private LinearLayout brushBar, faces;
    private Avatar avatar;
    private WindowManager.LayoutParams bubbleParams, avatarParams;
    private final Mic mic = new Mic();

    static void refresh() {
        if (instance != null) instance.main.post(instance::update);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? null : i.getAction();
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
        }
        if (HIDE.equals(action)) removeBubble();
        else if (MODEL_OFF.equals(action)) removeAvatar();
        else if (MODEL_ON.equals(action)) addAvatar();
        else if (bubble == null) showBubble();
        update();
        stopIfEmpty();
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
        drag(bubble, bubbleParams);
        wm.addView(bubble, bubbleParams);
        bubbleShown = true;
    }

    private void removeBubble() {
        closeMenu();
        remove(bubble);
        bubble = null;
        bubbleShown = false;
    }

    private void stopIfEmpty() {
        if (bubble == null && avatar == null && brush == null) stopSelf();
    }

    /** Arrastrar y tocar. La burbuja se pega al borde y se quita sobre la X. */
    private void drag(View view, WindowManager.LayoutParams p) {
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
                        showTarget(overTarget(e));
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        remove(target);
                        target = null;
                        if (!moved) {
                            if (e.getActionMasked() == MotionEvent.ACTION_UP) showMenu();
                        } else {
                            if (overTarget(e)) {
                                // Solo se quita por ahora; vuelve al abrir la app
                                removeBubble();
                                stopIfEmpty();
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
        int radius = dp(135);
        int cx = left ? dp(44) : w - dp(44);
        int cy = Math.max(radius + dp(50), Math.min(h - radius - dp(90), bubbleParams.y));
        boolean rec = RecorderService.running;

        ArrayList<Object[]> items = new ArrayList<>();
        boolean paused = RecorderService.paused;
        items.add(new Object[]{rec && !paused ? Icon.PAUSE : Icon.RECORD,
                !rec ? "Grabar" : paused ? "Seguir" : "Pausa", (Runnable) () -> {
            if (rec) sendRecorder(RecorderService.PAUSE);
            else startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }});
        items.add(new Object[]{Icon.HOME, "Inicio", (Runnable) () -> openApp(false)});
        items.add(new Object[]{Icon.GEAR, "Ajustes", (Runnable) () -> openApp(true)});
        items.add(new Object[]{Icon.BRUSH, "Pincel", (Runnable) this::toggleBrush});
        if (Config.of(this).getBoolean("model", true)) {
            items.add(new Object[]{Icon.USER, avatar == null ? "Modelo" : "Quitar", (Runnable) () -> {
                if (avatar == null) addAvatar(); else removeAvatar();
                update();
            }});
        }
        if (rec) items.add(new Object[]{Icon.STOP, "Detener", (Runnable) () -> sendRecorder(RecorderService.STOP)});
        for (int n = 0; n < items.size(); n++) {
            double a = Math.toRadians(-90 + n * 180.0 / (items.size() - 1));
            int x = cx + (int) (Math.cos(a) * radius) * (left ? 1 : -1);
            int y = cy + (int) (Math.sin(a) * radius);
            Object[] item = items.get(n);
            option(x, y, (Integer) item[0], (String) item[1], (Runnable) item[2]);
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

    private void openApp(boolean settings) {
        startActivity(new Intent(this, MainActivity.class).putExtra("settings", settings)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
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

    private void addAvatar() {
        if (avatar != null || !Config.of(this).getBoolean("model", true)) return;
        avatar = new Avatar(this, mic::level);
        int width = Config.of(this).getInt("modelWidth", dp(160));
        avatarParams = params(width, height(width), WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        avatarParams.x = Config.of(this).getInt("modelX", 0);
        avatarParams.y = Config.of(this).getInt("modelY", screenHeight() - avatarParams.height);
        keepOnScreen();
        gestures(avatar);
        wm.addView(avatar, avatarParams);
    }

    private void removeAvatar() {
        closeFaces();
        remove(avatar);
        avatar = null;
    }

    private int height(int width) {
        Bitmap b = Model.get(this, 0);
        return width * b.getHeight() / b.getWidth();
    }

    /** Siempre queda al menos la mitad del personaje a la vista. */
    private void keepOnScreen() {
        WindowManager.LayoutParams p = avatarParams;
        p.x = Math.max(-p.width / 2, Math.min(screenWidth() - p.width / 2, p.x));
        p.y = Math.max(-p.height / 2, Math.min(screenHeight() - p.height / 2, p.y));
    }

    /** Un dedo mueve, dos dedos cambian el tamaño y un toque abre las expresiones. */
    private void gestures(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float lastX, lastY, lastSpan, travelled;
            int fingers;

            @Override public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_UP) {
                    if (fingers == 1 && travelled < dp(8)) showFaces();
                    Config.of(OverlayService.this).edit().putInt("modelWidth", avatarParams.width)
                            .putInt("modelX", avatarParams.x).putInt("modelY", avatarParams.y).apply();
                    return true;
                }
                // Centro y separación en coordenadas de pantalla, sin contar el dedo que se levanta
                int skip = action == MotionEvent.ACTION_POINTER_UP ? e.getActionIndex() : -1;
                float x = 0, y = 0, span = 0;
                int n = 0;
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (i == skip) continue;
                    x += e.getRawX(i);
                    y += e.getRawY(i);
                    n++;
                }
                x /= n;
                y /= n;
                for (int i = 0; i < e.getPointerCount(); i++) {
                    if (i != skip) span += (float) Math.hypot(e.getRawX(i) - x, e.getRawY(i) - y);
                }
                span /= n;
                if (action == MotionEvent.ACTION_DOWN) {
                    fingers = 1;
                    travelled = 0;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    travelled += Math.abs(x - lastX) + Math.abs(y - lastY);
                    avatarParams.x += Math.round(x - lastX);
                    avatarParams.y += Math.round(y - lastY);
                    if (n > 1 && lastSpan > 0 && span > 0) {
                        int old = avatarParams.width, oldHeight = avatarParams.height;
                        int width = Math.max(dp(70), Math.min(screenWidth() * 3 / 2, Math.round(old * span / lastSpan)));
                        avatarParams.width = width;
                        avatarParams.height = height(width);
                        avatarParams.x -= (width - old) / 2;
                        avatarParams.y -= (avatarParams.height - oldHeight) / 2;
                    }
                    keepOnScreen();
                    wm.updateViewLayout(v, avatarParams);
                }
                fingers = Math.max(fingers, n);
                lastX = x;
                lastY = y;
                lastSpan = span;
                return true;
            }
        });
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
        boolean hide = RecorderService.running && Config.of(this).getBoolean("hide", false);
        if (bubble != null) bubble.setVisibility(hide ? View.GONE : View.VISIBLE);
        closeMenu();
        if (avatar != null && !RecorderService.running) mic.start();
        else mic.stop();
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

    @Override public void onDestroy() {
        mic.stop();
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
        bubbleShown = false;
        running = false;
        instance = null;
        super.onDestroy();
    }
}
