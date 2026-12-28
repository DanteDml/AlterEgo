package com.dantedml.grabadora;

import android.animation.ValueAnimator;
import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.display.DisplayManager;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.view.*;
import android.view.animation.OvershootInterpolator;
import android.widget.*;

import java.util.ArrayList;

/** Burbuja flotante, su menú, el pincel y el personaje. */
public class OverlayService extends Service {
    static final String HIDE = "hide", SHOW = "show", QUIT = "quit", MODEL_ON = "modelOn", MODEL_OFF = "modelOff";
    static volatile boolean running, bubbleShown;
    private static OverlayService instance;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Mic mic = new Mic();
    private WindowManager wm;
    private FrameLayout bubbleBox, target, menu;
    private ImageView targetImage;
    private BrushView brush;
    private LinearLayout brushBar;
    private Avatar avatar;
    private WindowManager.LayoutParams bubbleParams, avatarParams;
    private ValueAnimator snap;
    private boolean wasRecording;

    /** Al desbloquear la pantalla se vuelve a colocar la burbuja, por si el sistema la dejó congelada. */
    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override public void onReceive(Context c, Intent i) {
            closeMenu();
            removeTarget();
            if (Intent.ACTION_USER_PRESENT.equals(i.getAction()) && bubbleBox != null) {
                removeBubble();
                showBubble();
                update();
            }
        }
    };

    static void refresh() {
        if (instance != null) instance.main.post(instance::update);
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        String action = i == null ? null : i.getAction();
        if (!running) {
            if (HIDE.equals(action) || QUIT.equals(action) || MODEL_OFF.equals(action)) {
                stopSelf();
                return START_NOT_STICKY;
            }
            try {
                startForeground(2, notification(),
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                                | (Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0));
            } catch (Exception e) {
                stopSelf();
                return START_NOT_STICKY;
            }
            running = true;
            instance = this;
            wm = getSystemService(WindowManager.class);
            IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screen, filter);
        }
        if (QUIT.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (HIDE.equals(action)) removeBubble();
        else if (MODEL_OFF.equals(action)) removeAvatar();
        else if (MODEL_ON.equals(action)) addAvatar();
        else if (bubbleBox == null) showBubble();
        update();
        return START_NOT_STICKY;
    }

    /** La notificación permite recuperar la burbuja o cerrar todo. */
    private Notification notification() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("burbuja", "Burbuja", NotificationManager.IMPORTANCE_LOW));
        PendingIntent show = PendingIntent.getService(this, 1,
                new Intent(this, OverlayService.class).setAction(SHOW), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent quit = PendingIntent.getService(this, 2,
                new Intent(this, OverlayService.class).setAction(QUIT), PendingIntent.FLAG_IMMUTABLE);
        return new Notification.Builder(this, "burbuja")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("AlterEgo activo")
                .setContentText("Toca para mostrar la burbuja")
                .setContentIntent(show)
                .setOngoing(true)
                .addAction(new Notification.Action.Builder(null, "Mostrar burbuja", show).build())
                .addAction(new Notification.Action.Builder(null, "Cerrar", quit).build())
                .build();
    }

    /** Al deslizar la app fuera de recientes se cierra todo, salvo que se esté grabando. */
    @Override public void onTaskRemoved(Intent root) {
        ComponentName c = root == null ? null : root.getComponent();
        if (c != null && c.getClassName().equals(MainActivity.class.getName()) && !RecorderService.running) {
            stopSelf();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Point screenSize() {
        Point size = new Point();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        return size;
    }

    private int screenWidth() { return screenSize().x; }
    private int screenHeight() { return screenSize().y; }

    private WindowManager.LayoutParams params(int w, int h, int extraFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | extraFlags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        return p;
    }

    /** Quita la vista aunque todavía no haya terminado de aparecer, para que no quede huérfana. */
    private void remove(View v) {
        if (v == null) return;
        try {
            wm.removeViewImmediate(v);
        } catch (IllegalArgumentException ignored) {
            // no estaba en pantalla
        }
    }

    // ---------- Burbuja ----------

    private void showBubble() {
        bubbleBox = new FrameLayout(this);
        ImageView image = new ImageView(this);
        image.setImageResource(R.drawable.burbuja);
        // La ventana es algo mayor que la imagen para que las animaciones no se corten
        bubbleBox.addView(image, new FrameLayout.LayoutParams(dp(46), dp(46), Gravity.CENTER));
        bubbleParams = params(dp(60), dp(60), 0);
        SharedPreferences p = Config.of(this);
        bubbleParams.x = p.getBoolean("bubbleLeft", true) ? 0 : screenWidth() - dp(60);
        bubbleParams.y = Math.min(p.getInt("bubbleY", screenHeight() / 3), screenHeight() - dp(60));
        bubbleGestures(image);
        wm.addView(bubbleBox, bubbleParams);
        bubbleShown = true;
    }

    private void removeBubble() {
        closeMenu();
        removeTarget();
        if (snap != null) snap.cancel();
        remove(bubbleBox);
        bubbleBox = null;
        bubbleShown = false;
    }

    private void bubbleGestures(View image) {
        bubbleBox.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, lastX;
            int startX, startY;
            boolean moved;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (snap != null) snap.cancel();
                        downX = lastX = e.getRawX();
                        downY = e.getRawY();
                        startX = bubbleParams.x;
                        startY = bubbleParams.y;
                        moved = false;
                        image.animate().scaleX(.85f).scaleY(.85f).setDuration(90).start();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                        if (!moved) break;
                        bubbleParams.x = startX + (int) dx;
                        bubbleParams.y = startY + (int) dy;
                        wm.updateViewLayout(v, bubbleParams);
                        // Se inclina hacia donde la llevas
                        image.setRotation(Math.max(-20, Math.min(20, (e.getRawX() - lastX) * 1.5f)));
                        image.setScaleX(1.1f);
                        image.setScaleY(1.1f);
                        lastX = e.getRawX();
                        showTarget(overTarget(e));
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        boolean drop = moved && overTarget(e);
                        removeTarget();
                        image.animate().scaleX(1).scaleY(1).rotation(0).setDuration(260)
                                .setInterpolator(new OvershootInterpolator(4)).start();
                        if (!moved) {
                            if (e.getActionMasked() == MotionEvent.ACTION_UP) showMenu();
                        } else if (drop) {
                            removeBubble();
                        } else {
                            snapToEdge();
                        }
                        break;
                }
                return true;
            }
        });
    }

    private void snapToEdge() {
        boolean left = bubbleParams.x + bubbleParams.width / 2 < screenWidth() / 2;
        bubbleParams.y = Math.max(0, Math.min(screenHeight() - bubbleParams.height, bubbleParams.y));
        Config.of(this).edit().putBoolean("bubbleLeft", left).putInt("bubbleY", bubbleParams.y).apply();
        snap = ValueAnimator.ofInt(bubbleParams.x, left ? 0 : screenWidth() - bubbleParams.width);
        snap.setDuration(320);
        snap.setInterpolator(new OvershootInterpolator(1.4f));
        snap.addUpdateListener(a -> {
            if (bubbleBox == null) return;
            bubbleParams.x = (Integer) a.getAnimatedValue();
            wm.updateViewLayout(bubbleBox, bubbleParams);
        });
        snap.start();
    }

    private boolean overTarget(MotionEvent e) {
        return Math.abs(e.getRawX() - screenWidth() / 2f) < dp(60) && e.getRawY() > screenHeight() - dp(180);
    }

    private void showTarget(boolean over) {
        if (target == null) {
            target = new FrameLayout(this);
            targetImage = new ImageView(this);
            targetImage.setImageResource(R.drawable.cerrar);
            target.addView(targetImage, new FrameLayout.LayoutParams(dp(52), dp(52), Gravity.CENTER));
            WindowManager.LayoutParams p = params(dp(88), dp(88), WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            p.y = dp(60);
            // Android bloquea los toques bajo ventanas opacas que no se pueden tocar
            p.alpha = .8f;
            wm.addView(target, p);
        }
        float scale = over ? 1.3f : 1;
        targetImage.animate().scaleX(scale).scaleY(scale).setDuration(120).start();
    }

    private void removeTarget() {
        remove(target);
        target = null;
    }

    // ---------- Menú en onda ----------

    private static class Item {
        final View icon;
        final String name;
        final Runnable action;
        Item(View icon, String name, Runnable action) {
            this.icon = icon;
            this.name = name;
            this.action = action;
        }
    }

    private Item item(int icon, String name, Runnable action) {
        Icon i = new Icon(this, icon);
        i.ring = true;
        return new Item(i, name, action);
    }

    private void showMenu() {
        boolean rec = RecorderService.running, paused = RecorderService.paused;
        ArrayList<Item> items = new ArrayList<>();
        items.add(item(rec && !paused ? Icon.PAUSE : Icon.RECORD, !rec ? "Grabar" : paused ? "Seguir" : "Pausa", () -> {
            if (rec) sendRecorder(RecorderService.PAUSE);
            else startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        if (rec) items.add(item(Icon.STOP, "Detener", () -> sendRecorder(RecorderService.STOP)));
        items.add(item(Icon.HOME, "Inicio", () -> openApp(false)));
        items.add(item(Icon.GEAR, "Ajustes", () -> openApp(true)));
        items.add(item(Icon.BRUSH, "Pincel", this::toggleBrush));
        if (avatar != null) {
            boolean locked = Config.of(this).getBoolean("locked", false);
            items.add(item(Icon.LOCK, locked ? "Desbloquear" : "Bloquear", () -> {
                Config.of(this).edit().putBoolean("locked", !locked).apply();
                styleAvatar();
            }));
        }
        if (Config.of(this).getBoolean("model", true)) {
            items.add(item(Icon.USER, avatar == null ? "Modelo" : "Quitar", () -> {
                if (avatar == null) addAvatar(); else removeAvatar();
                update();
            }));
        }
        wave(items);
    }

    /** Con la burbuja oculta al grabar, el modelo hace de burbuja: pausa, bloqueo, emociones y detener. */
    private void showAvatarMenu() {
        boolean paused = RecorderService.paused;
        boolean locked = Config.of(this).getBoolean("locked", false);
        ArrayList<Item> items = new ArrayList<>();
        items.add(item(paused ? Icon.RECORD : Icon.PAUSE, paused ? "Seguir" : "Pausa",
                () -> sendRecorder(RecorderService.PAUSE)));
        if (!Config.of(this).getBoolean("shakeOn", false))
            items.add(item(Icon.STOP, "Detener", () -> sendRecorder(RecorderService.STOP)));
        items.add(item(Icon.LOCK, locked ? "Desbloquear" : "Bloquear", () -> {
            Config.of(this).edit().putBoolean("locked", !locked).apply();
            styleAvatar();
        }));
        items.add(item(Icon.FACE, "Emociones", this::showEmotions));
        around(items);
    }

    private boolean avatarControls() {
        return RecorderService.running && Config.of(this).getBoolean("hide", false);
    }

    private void showEmotions() {
        if (avatar == null) return;
        ArrayList<Item> items = new ArrayList<>();
        for (int i = 0; i < Avatar.NAMES.length; i++) {
            final int index = i;
            ImageView face = new ImageView(this);
            face.setImageBitmap(Model.get(this, Avatar.imageFor(i)));
            face.setScaleType(ImageView.ScaleType.FIT_CENTER);
            GradientDrawable circle = new GradientDrawable();
            circle.setShape(GradientDrawable.OVAL);
            circle.setColor(0xF00B2233);
            circle.setStroke(dp(1), Icon.CYAN);
            face.setBackground(circle);
            face.setPadding(dp(5), dp(5), dp(5), dp(5));
            items.add(new Item(face, Avatar.NAMES[i], () -> {
                if (avatar != null) avatar.express(index);
            }));
        }
        around(items);
    }

    /** Círculo de opciones alrededor del personaje, siempre dentro de la pantalla. */
    private void around(ArrayList<Item> items) {
        int radius = Math.max(dp(54), Math.min(dp(84), (Math.min(screenWidth(), screenHeight()) - dp(130)) / 2));
        int margin = radius + dp(36);
        int cx = Math.max(margin, Math.min(screenWidth() - margin, avatarParams.x + avatarParams.width / 2));
        int cy = Math.max(margin, Math.min(screenHeight() - margin, avatarParams.y + avatarParams.height / 2));
        openMenu();
        for (int n = 0; n < items.size(); n++) {
            double a = Math.toRadians(-90 + n * 360.0 / items.size());
            place(items.get(n), n, cx + (int) (Math.cos(a) * radius), cy + (int) (Math.sin(a) * radius), cx, cy);
        }
        showWindow();
    }

    private void openMenu() {
        closeMenu();
        menu = new FrameLayout(this);
        menu.setBackgroundColor(0x55000000);
        menu.setOnClickListener(v -> closeMenu());
    }

    private void showWindow() {
        wm.addView(menu, params(-1, -1, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN));
    }

    /** Las opciones salen una tras otra desde la burbuja (o desde el borde, si no está). */
    private void wave(ArrayList<Item> items) {
        int w = screenWidth(), h = screenHeight();
        boolean left = bubbleBox == null || bubbleParams.x < w / 2;
        // En horizontal el alto manda: el radio se achica para que ninguna opción se salga
        int radius = Math.min(dp(items.size() > 5 ? 112 : 88), Math.max(dp(52), (h - dp(150)) / 2));
        int cx = left ? dp(30) : w - dp(30);
        int center = bubbleBox == null ? h / 2 : bubbleParams.y + dp(30);
        int cy = Math.max(radius + dp(36), Math.min(h - radius - dp(72), center));
        if (h - radius - dp(72) < radius + dp(36)) cy = h / 2;

        openMenu();
        for (int n = 0; n < items.size(); n++) {
            double a = Math.toRadians(-90 + n * 180.0 / (items.size() - 1));
            int x = cx + (int) (Math.cos(a) * radius) * (left ? 1 : -1);
            int y = cy + (int) (Math.sin(a) * radius);
            place(items.get(n), n, x, y, cx, center);
        }
        showWindow();
    }

    private void place(Item item, int n, int x, int y, int fromX, int fromY) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(item.icon, dp(40), dp(40));
        TextView t = new TextView(this);
        t.setText(item.name);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(10);
        t.setGravity(Gravity.CENTER);
        t.setShadowLayer(dp(2), 0, 0, 0xFF000000);
        box.addView(t);
        box.setOnClickListener(v -> {
            closeMenu();
            item.action.run();
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(64), -2);
        lp.leftMargin = Math.max(0, Math.min(screenWidth() - dp(64), x - dp(32)));
        lp.topMargin = Math.max(0, Math.min(screenHeight() - dp(78), y - dp(20)));
        menu.addView(box, lp);

        box.setTranslationX(fromX - x);
        box.setTranslationY(fromY - y);
        box.setScaleX(.2f);
        box.setScaleY(.2f);
        box.setAlpha(0);
        box.animate().translationX(0).translationY(0).scaleX(1).scaleY(1).alpha(1)
                .setStartDelay(n * 35L).setDuration(260).setInterpolator(new OvershootInterpolator(1.8f)).start();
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

    // ---------- Pincel ----------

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
        brushBar = new LinearLayout(this);
        brushBar.setGravity(Gravity.CENTER);
        for (int color : new int[]{0xFFFF2A3C, 0xFF1E8BFF, 0xFFFFE23D, 0xFFFFFFFF}) {
            TextView dot = round("", color);
            dot.setOnClickListener(v -> brush.color = color);
            addRound(dot);
        }
        TextView undo = round("↶", 0xF00B2233);
        undo.setOnClickListener(v -> brush.undo());
        addRound(undo);
        TextView clear = round("⌫", 0xF00B2233);
        clear.setOnClickListener(v -> brush.clear());
        addRound(clear);
        TextView close = round("✕", 0xF00B2233);
        close.setOnClickListener(v -> toggleBrush());
        addRound(close);
        WindowManager.LayoutParams p = params(-2, -2, 0);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(24);
        wm.addView(brushBar, p);
    }

    private TextView round(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(0xFFFFFFFF);
        t.setTextSize(16);
        t.setGravity(Gravity.CENTER);
        GradientDrawable g = new GradientDrawable();
        g.setShape(GradientDrawable.OVAL);
        g.setColor(color);
        g.setStroke(dp(1), Icon.CYAN);
        t.setBackground(g);
        return t;
    }

    private void addRound(View v) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(36), dp(36));
        lp.setMargins(dp(4), 0, dp(4), 0);
        brushBar.addView(v, lp);
    }

    // ---------- Personaje ----------

    private void addAvatar() {
        if (avatar != null || !Config.of(this).getBoolean("model", true)) return;
        avatar = new Avatar(this, mic::level);
        SharedPreferences prefs = Config.of(this);
        if (!prefs.getBoolean("modelPosV2", false)) {
            // La posición vieja lo dejaba enorme y cortado abajo: se reinicia una vez
            prefs.edit().putBoolean("modelPosV2", true).putInt("modelWidth", dp(132))
                    .putFloat("modelFx", .86f).putFloat("modelFy", .70f).apply();
        }
        Bitmap bmp = Model.get(this, 0);
        int maxWidth = Math.min(screenWidth() / 2,
                Math.round(screenHeight() * .55f * bmp.getWidth() / bmp.getHeight()));
        int width = Math.max(dp(70), Math.min(prefs.getInt("modelWidth", dp(132)), maxWidth));
        avatarParams = params(width, height(width), WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        positionAvatar();
        gestures(avatar);
        wm.addView(avatar, avatarParams);
        styleAvatar();
    }

    private void removeAvatar() {
        remove(avatar);
        avatar = null;
    }

    private int height(int width) {
        Bitmap b = Model.get(this, 0);
        return width * b.getHeight() / b.getWidth();
    }

    /** La posición se guarda como proporción, para que sirva igual en vertical y horizontal. */
    private void positionAvatar() {
        SharedPreferences p = Config.of(this);
        avatarParams.x = Math.round(p.getFloat("modelFx", .86f) * (screenWidth() - avatarParams.width));
        avatarParams.y = Math.round(p.getFloat("modelFy", .70f) * (screenHeight() - avatarParams.height));
        keepOnScreen();
    }

    private void saveAvatar() {
        int freeX = screenWidth() - avatarParams.width, freeY = screenHeight() - avatarParams.height;
        SharedPreferences.Editor e = Config.of(this).edit().putInt("modelWidth", avatarParams.width);
        if (freeX != 0) e.putFloat("modelFx", avatarParams.x / (float) freeX);
        if (freeY != 0) e.putFloat("modelFy", avatarParams.y / (float) freeY);
        e.apply();
    }

    /** Aplica opacidad y bloqueo. Bloqueado, los toques pasan al juego. */
    private void styleAvatar() {
        if (avatar == null) return;
        SharedPreferences p = Config.of(this);
        boolean locked = p.getBoolean("locked", false);
        float alpha = p.getInt("opacity", 100) / 100f;
        // Android solo deja pasar los toques si la ventana no supera el 80% de opacidad.
        // Pero si la burbuja está oculta grabando, el modelo debe seguir tocable para controlarla.
        boolean passThrough = locked && !avatarControls();
        avatarParams.alpha = passThrough ? Math.min(.8f, alpha) : alpha;
        if (passThrough) avatarParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else avatarParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        wm.updateViewLayout(avatar, avatarParams);
    }

    /** El personaje siempre queda completo dentro de la pantalla, también al rotar. */
    private void keepOnScreen() {
        WindowManager.LayoutParams p = avatarParams;
        p.x = Math.max(0, Math.min(Math.max(0, screenWidth() - p.width), p.x));
        p.y = Math.max(0, Math.min(Math.max(0, screenHeight() - p.height), p.y));
    }

    /** Un dedo mueve, dos dedos cambian el tamaño y un toque abre las emociones. */
    private void gestures(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float lastX, lastY, lastSpan, travelled;
            int fingers;

            @Override public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_UP) {
                    if (fingers == 1 && travelled < dp(8)) {
                        if (avatarControls()) showAvatarMenu(); else showEmotions();
                    }
                    saveAvatar();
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
                    if (Config.of(OverlayService.this).getBoolean("locked", false)) {
                        lastX = x; lastY = y; lastSpan = span;
                        return true;
                    }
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

    // ---------- Estado ----------

    /** Ajusta la visibilidad de la burbuja y el uso del micrófono propio. */
    private void update() {
        boolean hide = RecorderService.running && Config.of(this).getBoolean("hide", false);
        if (hide && !wasRecording && avatar == null) addAvatar();
        wasRecording = RecorderService.running;
        if (bubbleBox != null) bubbleBox.setVisibility(hide ? View.GONE : View.VISIBLE);
        closeMenu();
        styleAvatar();
        if (avatar != null && !RecorderService.running) mic.start();
        else mic.stop();
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (!running) return;
        closeMenu();
        removeTarget();
        main.postDelayed(() -> {
            if (bubbleBox != null) {
                bubbleParams.x = Config.of(this).getBoolean("bubbleLeft", true) ? 0 : screenWidth() - bubbleParams.width;
                bubbleParams.y = Math.max(0, Math.min(bubbleParams.y, screenHeight() - bubbleParams.height));
                wm.updateViewLayout(bubbleBox, bubbleParams);
            }
            if (avatar != null) {
                positionAvatar();
                wm.updateViewLayout(avatar, avatarParams);
            }
        }, 200);
    }

    @Override public void onDestroy() {
        mic.stop();
        if (running) {
            unregisterReceiver(screen);
            removeBubble();
            removeAvatar();
            remove(brush);
            remove(brushBar);
        }
        running = false;
        instance = null;
        super.onDestroy();
    }
}
