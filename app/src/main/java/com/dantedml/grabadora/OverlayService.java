package com.dantedml.grabadora;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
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
import java.util.function.BiConsumer;

/** Burbuja flotante, su menú, el pincel y el personaje. */
public class OverlayService extends Service {
    static final String UNLOCK = "unlock", POP = "pop", HIDE = "hide", SHOW = "show", QUIT = "quit", MODEL_ON = "modelOn", MODEL_OFF = "modelOff",
            MODEL_TOGGLE = "modelToggle", BRUSH = "brush";
    static volatile boolean running, bubbleShown, modelShown;
    // Tras este tiempo sin tocarla, la burbuja se esconde a medias en su borde
    private static final long REST = 30_000;
    private static OverlayService instance;
    // Tamaño de la burbuja y de su ventana, en dp
    private static final int BUBBLE = 42, BOX = 54;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Mic mic = new Mic();
    private WindowManager wm;
    private FrameLayout bubbleBox, target, menu;
    private View targetImage;
    private FrameLayout brush;
    private boolean docked;
    private Avatar avatar;
    private FrameLayout lockButton;
    private DisplayManager displays;
    // Posición del modelo en pantalla (esquina superior izquierda) y su tamaño actual
    private int modelLeft, modelTop;

    private final DisplayManager.DisplayListener rotation = new DisplayManager.DisplayListener() {
        @Override public void onDisplayAdded(int id) { }
        @Override public void onDisplayRemoved(int id) { }
        @Override public void onDisplayChanged(int id) {
            if (id != Display.DEFAULT_DISPLAY) return;
            relayout();
            // Las medidas nuevas pueden tardar un momento en estar listas
            main.postDelayed(OverlayService.this::relayout, 300);
        }
    };
    private Point lastSize = new Point();
    private WindowManager.LayoutParams bubbleParams, avatarParams;
    private ValueAnimator snap;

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
        if (!running && (HIDE.equals(action) || QUIT.equals(action) || MODEL_OFF.equals(action))) {
            stopSelf();
            return START_NOT_STICKY;
        }
        // Android exige la notificación cada vez que se arranca en primer plano
        if (!foreground()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            instance = this;
            displays = getSystemService(DisplayManager.class);
            Context window = Build.VERSION.SDK_INT >= 30
                    ? createDisplayContext(displays.getDisplay(Display.DEFAULT_DISPLAY))
                            .createWindowContext(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null)
                    : this;
            wm = window.getSystemService(WindowManager.class);
            lastSize = screenSize();
            displays.registerDisplayListener(rotation, main);
            IntentFilter filter = new IntentFilter(Intent.ACTION_USER_PRESENT);
            filter.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screen, filter);
        }
        if (QUIT.equals(action)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (POP.equals(action) || SHOW.equals(action)) {
            if (canBubble()) pop();
        }
        else if (HIDE.equals(action)) removeBubble();
        else if (MODEL_OFF.equals(action)) removeAvatar();
        else if (UNLOCK.equals(action)) Config.of(this).edit().putBoolean("locked", false).apply();
        else if (MODEL_ON.equals(action)) addAvatar();
        else if (MODEL_TOGGLE.equals(action)) {
            if (avatar != null) removeAvatar();
            else {
                Config.of(this).edit().putBoolean("model", true).apply();
                addAvatar();
            }
        } else if (BRUSH.equals(action)) {
            update();
            toggleBrush();
            return START_NOT_STICKY;
        } else if (bubbleBox == null && canBubble()) showBubble();
        update();
        return START_NOT_STICKY;
    }

    /** Si el sistema no deja usar el micrófono ahora, la burbuja sale igual. */
    private boolean foreground() {
        int special = Build.VERSION.SDK_INT >= 34 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE : 0;
        try {
            startForeground(Panel.ID, Panel.build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE | special);
            return true;
        } catch (Exception e) {
            try {
                startForeground(Panel.ID, Panel.build(this), special);
                return true;
            } catch (Exception again) {
                return false;
            }
        }
    }

    /** Al deslizar la app fuera de recientes se cierra todo, salvo que se esté grabando. */
    @Override public void onTaskRemoved(Intent root) {
        ComponentName c = root == null ? null : root.getComponent();
        if (c != null && c.getClassName().equals(MainActivity.class.getName()) && !RecorderService.running
                // Sin burbuja, la notificación es el acceso a la app: se queda
                && (canBubble() || avatar != null)) {
            stopSelf();
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private Point screenSize() {
        if (Build.VERSION.SDK_INT >= 30) {
            android.graphics.Rect bounds = wm.getMaximumWindowMetrics().getBounds();
            return new Point(bounds.width(), bounds.height());
        }
        Point size = new Point();
        displays.getDisplay(Display.DEFAULT_DISPLAY).getRealSize(size);
        return size;
    }

    private int screenWidth() { return screenSize().x; }
    private int screenHeight() { return screenSize().y; }

    private WindowManager.LayoutParams params(int w, int h, int extraFlags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | extraFlags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        // Coordenadas de pantalla completa, sin descontar barras ni la muesca
        if (Build.VERSION.SDK_INT >= 30) {
            p.setFitInsetsTypes(0);
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        }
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

    /** La burbuja solo sale si la activaste y le diste el permiso. */
    private boolean canBubble() {
        return Config.of(this).getBoolean("bubble", false) && android.provider.Settings.canDrawOverlays(this);
    }

    /** La burbuja aparece de un salto. */
    private void pop() {
        if (bubbleBox == null) {
            showBubble();
            View image = bubbleBox.getChildAt(0);
            image.setScaleX(0);
            image.setScaleY(0);
            image.animate().scaleX(1).scaleY(1).setDuration(320).setInterpolator(new OvershootInterpolator(3)).start();
        }
        wake();
    }

    private void showBubble() {
        bubbleBox = new FrameLayout(this);
        View image = new BubbleView(this, false);
        // La ventana es algo mayor que la imagen para que las animaciones no se corten
        bubbleBox.addView(image, new FrameLayout.LayoutParams(dp(BUBBLE), dp(BUBBLE), Gravity.CENTER));
        bubbleParams = params(dp(BOX), dp(BOX), 0);
        SharedPreferences p = Config.of(this);
        anchorBubble(p.getInt("bubbleY", screenHeight() / 3));
        bubbleGestures(image);
        wm.addView(bubbleBox, bubbleParams);
        bubbleShown = true;
        docked = false;
        wake();
    }

    private final Runnable rest = this::dock;

    /** Media burbuja se esconde en el borde y se atenúa. */
    private void dock() {
        if (bubbleBox == null || menu != null || brush != null) return;
        docked = true;
        boolean left = Config.of(this).getBoolean("bubbleLeft", true);
        bubbleBox.getChildAt(0).animate().translationX(left ? -dp(24) : dp(24)).alpha(.7f).setDuration(350)
                .setStartDelay(0).start();
    }

    /** Vuelve a salir entera y reinicia la espera. */
    private void wake() {
        main.removeCallbacks(rest);
        if (bubbleBox == null) return;
        docked = false;
        bubbleBox.getChildAt(0).animate().translationX(0).alpha(1).setDuration(180).setStartDelay(0).start();
        main.postDelayed(rest, REST);
    }

    /** Pegada a su lado: así el sistema la mantiene ahí aunque la pantalla gire. */
    private void anchorBubble(int y) {
        boolean left = Config.of(this).getBoolean("bubbleLeft", true);
        bubbleParams.gravity = Gravity.TOP | (left ? Gravity.LEFT : Gravity.RIGHT);
        bubbleParams.x = 0;
        bubbleParams.y = Math.max(dp(28), Math.min(y, screenHeight() - dp(82)));
    }

    private void removeBubble() {
        closeMenu();
        removeTarget();
        if (snap != null) snap.cancel();
        main.removeCallbacks(rest);
        remove(bubbleBox);
        bubbleBox = null;
        bubbleShown = false;
    }

    private void bubbleGestures(View image) {
        bubbleBox.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY, lastX;
            int startX, startY;
            boolean moved, caught, resting;

            @Override public boolean onTouch(View v, MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        if (snap != null) snap.cancel();
                        // Escondida, el primer toque solo la trae de vuelta
                        resting = docked;
                        wake();
                        downX = lastX = e.getRawX();
                        downY = e.getRawY();
                        // Para arrastrar se mide siempre desde la izquierda
                        int[] at = new int[2];
                        v.getLocationOnScreen(at);
                        startX = at[0];
                        startY = at[1];
                        moved = false;
                        caught = false;
                        image.animate().scaleX(.85f).scaleY(.85f).setDuration(90).start();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (Math.abs(dx) + Math.abs(dy) > dp(8)) moved = true;
                        if (!moved) break;
                        bubbleParams.gravity = Gravity.TOP | Gravity.LEFT;
                        bubbleParams.x = startX + (int) dx;
                        bubbleParams.y = startY + (int) dy;
                        // El tache la atrae cuando ya está muy cerca, con un toque de vibración
                        float toX = screenWidth() / 2f - (bubbleParams.x + bubbleParams.width / 2f);
                        float toY = targetCenter() - (bubbleParams.y + bubbleParams.height / 2f);
                        boolean near = Math.hypot(toX, toY) < dp(caught ? 72 : 58);
                        if (near) {
                            bubbleParams.x += Math.round(toX);
                            bubbleParams.y += Math.round(toY);
                            if (!caught) vibrate();
                        }
                        caught = near;
                        wm.updateViewLayout(v, bubbleParams);
                        // Se inclina hacia donde la llevas
                        image.setRotation(Math.max(-20, Math.min(20, (e.getRawX() - lastX) * 1.5f)));
                        image.setScaleX(1.1f);
                        image.setScaleY(1.1f);
                        lastX = e.getRawX();
                        showTarget(caught);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        boolean drop = moved && caught && e.getActionMasked() == MotionEvent.ACTION_UP;
                        removeTarget();
                        image.animate().scaleX(1).scaleY(1).rotation(0).setDuration(260)
                                .setInterpolator(new OvershootInterpolator(4)).start();
                        if (!moved) {
                            if (e.getActionMasked() == MotionEvent.ACTION_UP && !resting) showMenu();
                        } else if (drop) {
                            removeBubble();
                            update();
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
        int y = Math.max(dp(28), Math.min(screenHeight() - dp(82), bubbleParams.y));
        Config.of(this).edit().putBoolean("bubbleLeft", left).putInt("bubbleY", y).apply();
        bubbleParams.y = y;
        snap = ValueAnimator.ofInt(bubbleParams.x, left ? 0 : screenWidth() - bubbleParams.width);
        snap.setDuration(320);
        snap.setInterpolator(new OvershootInterpolator(1.4f));
        snap.addUpdateListener(a -> {
            if (bubbleBox == null) return;
            bubbleParams.x = (Integer) a.getAnimatedValue();
            wm.updateViewLayout(bubbleBox, bubbleParams);
        });
        snap.addListener(new AnimatorListenerAdapter() {
            private boolean cancelled;
            @Override public void onAnimationCancel(Animator a) { cancelled = true; }
            @Override public void onAnimationEnd(Animator a) {
                if (cancelled || bubbleBox == null) return;
                anchorBubble(bubbleParams.y);
                wm.updateViewLayout(bubbleBox, bubbleParams);
            }
        });
        snap.start();
    }

    private float targetCenter() {
        // En vertical va más arriba, lejos de los botones de navegación
        int above = screenHeight() > screenWidth() ? 125 : 60;
        return screenHeight() - dp(above) - dp(BOX) / 2f - dp(8);
    }

    private void vibrate() {
        Vibrator v = getSystemService(Vibrator.class);
        if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createOneShot(22, 90));
    }

    private void showTarget(boolean over) {
        if (target == null) {
            target = new FrameLayout(this);
            targetImage = new BubbleView(this, true);
            target.addView(targetImage, new FrameLayout.LayoutParams(dp(BUBBLE), dp(BUBBLE), Gravity.CENTER));
            WindowManager.LayoutParams p = params(dp(BOX + 16), dp(BOX + 16), WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
            p.gravity = Gravity.TOP | Gravity.LEFT;
            p.x = (screenWidth() - p.width) / 2;
            p.y = Math.round(targetCenter() - p.height / 2f);
            // Android bloquea los toques bajo ventanas opacas que no se pueden tocar
            p.alpha = .8f;
            wm.addView(target, p);
        }
        float scale = over ? 1.45f : 1;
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

    private Item recordItem() {
        boolean rec = RecorderService.running, paused = RecorderService.paused;
        return item(rec && !paused ? Icon.PAUSE : Icon.RECORD, !rec ? "Grabar" : paused ? "Seguir" : "Pausa", () -> {
            if (rec) sendRecorder(RecorderService.PAUSE);
            else startActivity(new Intent(this, CaptureActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        });
    }

    private Item lockItem() {
        boolean locked = Config.of(this).getBoolean("locked", false);
        return item(Icon.LOCK, locked ? "Desbloquear" : "Bloquear", () -> {
            Config.of(this).edit().putBoolean("locked", !locked).apply();
            update();
        });
    }

    private Item stopItem() {
        return item(Icon.STOP, "Detener", () -> sendRecorder(RecorderService.STOP));
    }

    private void showMenu() {
        wake();
        boolean rec = RecorderService.running;
        boolean modelAllowed = Config.of(this).getBoolean("model", true);
        ArrayList<Item> items = new ArrayList<>();
        items.add(recordItem());
        if (rec) items.add(stopItem());
        else {
            items.add(item(Icon.HOME, "Inicio", () -> openApp(false)));
            items.add(item(Icon.GEAR, "Ajustes", () -> openApp(true)));
        }
        items.add(item(Icon.BRUSH, "Pincel", this::toggleBrush));
        // Con el modelo en pantalla, quitarlo y bloquearlo se hacen tocándolo a él
        if (avatar == null && (modelAllowed || rec)) {
            items.add(item(Icon.USER, "Modelo", () -> {
                Config.of(this).edit().putBoolean("model", true).apply();
                addAvatar();
                update();
            }));
        } else if (avatar != null && Config.of(this).getBoolean("locked", false)) {
            items.add(lockItem());
        }
        wave(items);
    }

    /**
     * Al tocar el modelo (o su candado): bloquear, quitar y emociones. Si se graba sin burbuja a la
     * vista, el modelo hace también de burbuja: pausa, detener y pincel.
     */
    private void showModelMenu() {
        if (avatar == null) return;
        ArrayList<Item> items = new ArrayList<>();
        items.add(unnamed(lockItem()));
        items.add(unnamed(item(Icon.NO_USER, "Quitar", () -> {
            removeAvatar();
            update();
        })));
        items.add(unnamed(item(Icon.FACE, "Emociones", this::showEmotions)));
        boolean bubble = bubbleBox != null && bubbleBox.getVisibility() == View.VISIBLE;
        if (RecorderService.running && !bubble) {
            items.add(unnamed(recordItem()));
            items.add(unnamed(stopItem()));
            items.add(unnamed(item(Icon.BRUSH, "Pincel", this::toggleBrush)));
        }
        overHead(items);
    }

    private static Item unnamed(Item i) {
        return new Item(i.icon, null, i.action);
    }

    private void showEmotions() {
        if (avatar == null) return;
        // Iconos en el orden de Avatar.NAMES: reír, triste, enojo, sorpresa, pensar
        ArrayList<Item> items = new ArrayList<>();
        for (int i : new int[]{2, 3, 1, 4, 5}) items.add(emotion(i));
        overHead(items);
    }

    /** Elegir otra vez la emoción activa regresa a la cara normal. */
    private Item emotion(int index) {
        int[] icons = {Icon.STAR, Icon.LAUGH, Icon.SAD, Icon.ANGRY, Icon.SURPRISE, Icon.THINK};
        return new Item(new Icon(this, icons[index]), null, () -> {
            if (avatar != null) avatar.express(index);
        });
    }

    /** Arco apretado sobre la cabeza del personaje, corrido lo necesario para que quede en pantalla. */
    private void overHead(ArrayList<Item> items) {
        openMenu((w, h) -> {
            if (avatar == null) return;
            int[] head = new int[2], origin = new int[2];
            avatar.getLocationOnScreen(head);
            menu.getLocationOnScreen(origin);
            int headX = head[0] - origin[0] + avatar.getWidth() / 2;
            int headY = head[1] - origin[1] + Math.round(avatar.getHeight() * .38f);
            int radius = Math.max(dp(52), Math.round(avatar.getHeight() * .38f) + dp(12));
            int n = items.size();
            // La separación se mide en distancia, así no se abren al agrandar el modelo
            double step = 2 * Math.asin(Math.min(.7, dp(20) / (double) radius));
            double half = step * (n - 1) / 2;
            int side = (int) (radius * Math.sin(Math.min(half, Math.PI / 2))) + dp(20);
            int cx = Math.max(side, Math.min(w - side, headX));
            int cy = Math.max(radius + dp(26), Math.min(h - dp(30), headY));
            for (int k = 0; k < n; k++) {
                double a = -Math.PI / 2 - half + k * step;
                place(items.get(k), k, cx + (int) (Math.cos(a) * radius), cy + (int) (Math.sin(a) * radius),
                        headX, headY);
            }
        });
    }

    /** Las opciones salen una tras otra desde la burbuja. */
    private void wave(ArrayList<Item> items) {
        openMenu((w, h) -> {
            // Las medidas salen de la propia ventana, así sirven igual en vertical y en horizontal
            int[] at = new int[2], origin = new int[2];
            boolean left = true;
            int center = h / 2;
            if (bubbleBox != null) {
                bubbleBox.getLocationOnScreen(at);
                menu.getLocationOnScreen(origin);
                left = at[0] - origin[0] + dp(BOX / 2) < w / 2;
                center = at[1] - origin[1] + dp(BOX / 2);
            }
            int radius = Math.min(dp(items.size() > 5 ? 82 : 64), (h - dp(100)) / 2);
            int cx = left ? dp(28) : w - dp(28);
            int cy = Math.max(radius + dp(40), Math.min(h - radius - dp(52), center));
            for (int n = 0; n < items.size(); n++) {
                double a = Math.toRadians(-90 + n * 180.0 / (items.size() - 1));
                int x = cx + (int) (Math.cos(a) * radius) * (left ? 1 : -1);
                int y = cy + (int) (Math.sin(a) * radius);
                place(items.get(n), n, x, y, cx, center);
            }
        });
    }

    private void openMenu(BiConsumer<Integer, Integer> fill) {
        closeMenu();
        FrameLayout box = new FrameLayout(this);
        menu = box;
        box.setBackgroundColor(0x33000000);
        box.setOnClickListener(v -> closeMenu());
        box.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                v.removeOnLayoutChangeListener(this);
                v.post(() -> {
                    if (menu == box) fill.accept(box.getWidth(), box.getHeight());
                });
            }
        });
        wm.addView(box, params(-1, -1, 0));
    }

    private void place(Item item, int n, int x, int y, int fromX, int fromY) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setGravity(Gravity.CENTER_HORIZONTAL);
        box.addView(item.icon, dp(34), dp(34));
        if (item.name != null) {
            TextView t = new TextView(this);
            t.setText(item.name);
            t.setTextColor(0xFFFFFFFF);
            t.setTextSize(9);
            t.setGravity(Gravity.CENTER);
            t.setShadowLayer(dp(2), 0, 0, 0xFF000000);
            box.addView(t);
        }
        box.setOnClickListener(v -> {
            closeMenu();
            item.action.run();
        });
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(item.name == null ? 36 : 52), -2);
        lp.leftMargin = Math.max(0, Math.min(menu.getWidth() - lp.width, x - lp.width / 2));
        lp.topMargin = Math.max(0, y - dp(17));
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

    /** Capa para dibujar, con sus colores desplegados alrededor de la burbuja o del modelo. */
    private void toggleBrush() {
        if (brush != null) {
            remove(brush);
            brush = null;
            wake();
            return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) return;
        closeMenu();
        wake();
        main.removeCallbacks(rest);
        FrameLayout layer = new FrameLayout(this);
        brush = layer;
        BrushView draw = new BrushView(this);
        layer.addView(draw, new FrameLayout.LayoutParams(-1, -1));
        ArrayList<View> tools = new ArrayList<>();
        for (int color : new int[]{0xFFFF2A3C, 0xFF1E8BFF, 0xFFFFE23D, 0xFFFFFFFF}) {
            TextView dot = round("", color);
            dot.setOnClickListener(v -> draw.color = color);
            tools.add(dot);
        }
        TextView undo = round("↶", 0xF00B2233);
        undo.setOnClickListener(v -> draw.undo());
        tools.add(undo);
        TextView clear = round("⌫", 0xF00B2233);
        clear.setOnClickListener(v -> draw.clear());
        tools.add(clear);
        TextView close = round("✕", 0xF00B2233);
        close.setOnClickListener(v -> toggleBrush());
        tools.add(close);
        layer.addOnLayoutChangeListener(new View.OnLayoutChangeListener() {
            private int width, height;
            @Override public void onLayoutChange(View v, int l, int t, int r, int b,
                                                 int ol, int ot, int or, int ob) {
                // También al girar la pantalla
                if (r - l == width && b - t == height) return;
                width = r - l;
                height = b - t;
                v.post(() -> arrangeTools(layer, tools));
            }
        });
        wm.addView(layer, params(-1, -1, 0));
    }

    private void arrangeTools(FrameLayout layer, ArrayList<View> tools) {
        if (brush != layer) return;
        int w = layer.getWidth(), h = layer.getHeight(), n = tools.size(), size = dp(36);
        int[] origin = new int[2], at = new int[2];
        layer.getLocationOnScreen(origin);
        int fromX, fromY, cx, cy, radius;
        double start, sweep;
        boolean bubble = bubbleBox != null && bubbleBox.getVisibility() == View.VISIBLE;
        if (!bubble && avatar != null) {
            // Arco sobre el modelo
            avatar.getLocationOnScreen(at);
            fromX = at[0] - origin[0] + avatar.getWidth() / 2;
            fromY = at[1] - origin[1] + Math.round(avatar.getHeight() * .38f);
            radius = Math.min(w / 2 - dp(22), Math.max(dp(100), Math.round(avatar.getHeight() * .38f) + dp(22)));
            cx = Math.max(radius + dp(20), Math.min(w - radius - dp(20), fromX));
            cy = Math.max(radius + dp(40), Math.min(h - dp(90), fromY));
            start = -180;
            sweep = 180;
        } else {
            // Medio círculo desde la burbuja o, sin ella, desde un lado
            boolean left = false;
            fromY = h / 2;
            if (bubble) {
                bubbleBox.getLocationOnScreen(at);
                left = at[0] - origin[0] + dp(BOX) / 2 < w / 2;
                fromY = at[1] - origin[1] + dp(BOX) / 2;
            }
            fromX = left ? dp(27) : w - dp(27);
            radius = Math.min(dp(104), (h - dp(130)) / 2);
            cx = left ? dp(26) : w - dp(26);
            cy = Math.max(radius + dp(50), Math.min(h - radius - dp(80), fromY));
            start = left ? -90 : 270;
            sweep = left ? 180 : -180;
        }
        while (layer.getChildCount() > 1) layer.removeViewAt(1);
        for (int k = 0; k < n; k++) {
            double a = Math.toRadians(start + sweep * k / (n - 1));
            int x = cx + (int) (Math.cos(a) * radius), y = cy + (int) (Math.sin(a) * radius);
            View tool = tools.get(k);
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(size, size);
            lp.leftMargin = Math.max(0, Math.min(w - size, x - size / 2));
            lp.topMargin = Math.max(0, Math.min(h - size, y - size / 2));
            layer.addView(tool, lp);
            tool.setTranslationX(fromX - x);
            tool.setTranslationY(fromY - y);
            tool.setAlpha(0);
            tool.animate().translationX(0).translationY(0).alpha(1).setStartDelay(k * 30L).setDuration(240)
                    .setInterpolator(new OvershootInterpolator(1.5f)).start();
        }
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

    // ---------- Personaje ----------

    private void addAvatar() {
        if (avatar != null || !Config.of(this).getBoolean("model", true)
                || !android.provider.Settings.canDrawOverlays(this)) return;
        avatar = new Avatar(this, mic::level);
        // Todas las caras cargadas de una vez, para no dar tirones a media grabación
        for (int i = 0; i < Model.KEYS.length; i++) Model.get(this, i).prepareToDraw();
        avatar.onTalkChange = () -> {
            if (Config.of(this).getBoolean("locked", false)) styleAvatar();
        };
        avatarParams = params(dp(120), dp(150), 0);
        layoutAvatar();
        gestures(avatar);
        wm.addView(avatar, avatarParams);
        modelShown = true;
        styleAvatar();
    }

    private void removeAvatar() {
        remove(lockButton);
        lockButton = null;
        if (avatar == null) return;
        remove(avatar);
        avatar = null;
        modelShown = false;
        // La próxima vez aparece sin bloquear
        Config.of(this).edit().putBoolean("locked", false).apply();
    }

    /** Ancho máximo para que el personaje quepa entero en la pantalla actual. */
    private int fitWidth(int wanted) {
        Bitmap b = Model.get(this, 0);
        int max = Math.min(screenWidth(), screenHeight() * 9 / 10 * b.getWidth() / b.getHeight());
        return Math.max(dp(70), Math.min(max, wanted));
    }

    private void setSize(int width) {
        Bitmap b = Model.get(this, 0);
        avatarParams.width = width;
        avatarParams.height = width * b.getHeight() / b.getWidth();
    }

    /**
     * Coloca el modelo según lo guardado: distancia a la esquina más cercana. Empieza abajo a la
     * izquierda, entero y con un tamaño de cerca de un tercio del lado corto de la pantalla.
     */
    private void layoutAvatar() {
        SharedPreferences p = Config.of(this);
        setSize(fitWidth(p.getInt("model2Width", Math.min(screenWidth(), screenHeight()) * 3 / 10)));
        int x = p.getInt("model2X", 0), y = p.getInt("model2Y", dp(48));
        modelLeft = p.getBoolean("model2Right", false) ? screenWidth() - avatarParams.width - x : x;
        modelTop = p.getBoolean("model2Bottom", true) ? screenHeight() - avatarParams.height - y : y;
        anchorAvatar();
    }

    /** Mete el modelo en pantalla y lo ancla a la esquina más cercana. */
    private void anchorAvatar() {
        WindowManager.LayoutParams p = avatarParams;
        modelLeft = Math.max(0, Math.min(screenWidth() - p.width, modelLeft));
        modelTop = Math.max(0, Math.min(screenHeight() - p.height, modelTop));
        boolean right = modelLeft + p.width / 2 > screenWidth() / 2;
        boolean bottom = modelTop + p.height / 2 > screenHeight() / 2;
        p.gravity = (right ? Gravity.RIGHT : Gravity.LEFT) | (bottom ? Gravity.BOTTOM : Gravity.TOP);
        p.x = right ? screenWidth() - modelLeft - p.width : modelLeft;
        p.y = bottom ? screenHeight() - modelTop - p.height : modelTop;
    }

    private void saveAvatar() {
        WindowManager.LayoutParams p = avatarParams;
        Config.of(this).edit()
                .putInt("model2Width", p.width).putInt("model2X", p.x).putInt("model2Y", p.y)
                .putBoolean("model2Right", (p.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT)
                .putBoolean("model2Bottom", (p.gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.BOTTOM)
                .apply();
    }

    /** Aplica opacidad y bloqueo. Bloqueado, los toques pasan al juego. */
    private void styleAvatar() {
        if (avatar == null) return;
        SharedPreferences p = Config.of(this);
        boolean locked = p.getBoolean("locked", false);
        int percent = !locked ? p.getInt("opacity", 100)
                : avatar.talkingNow ? p.getInt("lockedTalk", 80) : p.getInt("lockedIdle", 60);
        avatarParams.alpha = percent / 100f;
        if (locked) avatarParams.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else avatarParams.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        // getParent y no isAttachedToWindow: recién añadido todavía no está "adjunto" y el cambio se perdía
        if (avatar.getParent() != null) wm.updateViewLayout(avatar, avatarParams);
        showLockButton(locked);
    }

    /** Candado pequeño junto a la cabeza: lo único del modelo bloqueado que recibe toques. */
    private void showLockButton(boolean locked) {
        if (!locked) {
            remove(lockButton);
            lockButton = null;
            return;
        }
        boolean add = lockButton == null;
        if (add) {
            // La zona que se toca es más grande que el dibujo
            lockButton = new FrameLayout(this);
            Icon icon = new Icon(this, Icon.LOCK);
            icon.ring = true;
            icon.setAlpha(LOCK_FAINT);
            lockButton.addView(icon, new FrameLayout.LayoutParams(dp(30), dp(30), Gravity.CENTER));
            lockGestures(lockButton, icon);
        }
        int size = dp(48);
        WindowManager.LayoutParams lp = params(size, size, 0);
        boolean right = (avatarParams.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.RIGHT;
        lp.x = right ? modelLeft : modelLeft + avatarParams.width - size;
        lp.x = Math.max(0, Math.min(screenWidth() - size, lp.x));
        // Debajo de la barra de estado, donde sí recibe toques
        lp.y = Math.max(dp(36), Math.min(screenHeight() - size, modelTop));
        // La ventana va opaca y solo el dibujo es tenue: una ventana casi transparente puede no recibir toques
        if (add) wm.addView(lockButton, lp);
        else wm.updateViewLayout(lockButton, lp);
    }

    private static final float LOCK_FAINT = .28f;

    /** Se abre al mantenerlo presionado (o con un toque). Se ilumina para saber que sí te sintió. */
    private void lockGestures(View button, View icon) {
        button.setOnTouchListener(new View.OnTouchListener() {
            private boolean opened;
            private final Runnable hold = () -> {
                opened = true;
                vibrate();
                showModelMenu();
            };

            @Override public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_DOWN) {
                    opened = false;
                    icon.setAlpha(1);
                    main.postDelayed(hold, 350);
                } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                    main.removeCallbacks(hold);
                    icon.setAlpha(LOCK_FAINT);
                    if (action == MotionEvent.ACTION_UP && !opened) showModelMenu();
                }
                return true;
            }
        });
    }

    /** La pantalla giró o cambió de tamaño. */
    private void relayout() {
        if (!running) return;
        Point size = screenSize();
        if (size.equals(lastSize)) return;
        lastSize = size;
        closeMenu();
        removeTarget();
        if (bubbleBox != null) {
            anchorBubble(Config.of(this).getInt("bubbleY", size.y / 3));
            wm.updateViewLayout(bubbleBox, bubbleParams);
        }
        if (avatar != null) {
            layoutAvatar();
            styleAvatar();
        }
    }

    /** Un dedo mueve, dos dedos cambian el tamaño y un toque abre las emociones. */
    private void gestures(View view) {
        view.setOnTouchListener(new View.OnTouchListener() {
            float lastX, lastY, lastSpan, travelled;
            int fingers;

            @Override public boolean onTouch(View v, MotionEvent e) {
                int action = e.getActionMasked();
                if (action == MotionEvent.ACTION_UP) {
                    saveAvatar();
                    styleAvatar();
                    if (fingers == 1 && travelled < dp(8)) showModelMenu();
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
                    int[] at = new int[2];
                    v.getLocationOnScreen(at);
                    modelLeft = at[0];
                    modelTop = at[1];
                    fingers = 1;
                    travelled = 0;
                } else if (action == MotionEvent.ACTION_MOVE) {
                    travelled += Math.abs(x - lastX) + Math.abs(y - lastY);
                    int dx = Math.round(x - lastX), dy = Math.round(y - lastY);
                    modelLeft += dx;
                    modelTop += dy;
                    if (n > 1 && lastSpan > 0 && span > 0) {
                        int old = avatarParams.width, oldHeight = avatarParams.height;
                        setSize(fitWidth(Math.round(old * span / lastSpan)));
                        modelLeft -= (avatarParams.width - old) / 2;
                        modelTop -= (avatarParams.height - oldHeight) / 2;
                    }
                    anchorAvatar();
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
        if (bubbleBox != null) bubbleBox.setVisibility(hide ? View.GONE : View.VISIBLE);
        closeMenu();
        styleAvatar();
        if (bubbleBox != null) bubbleBox.getChildAt(0).invalidate();
        if (avatar != null && !RecorderService.running) mic.start(this);
        else mic.stop();
        Panel.update(this);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        main.postDelayed(this::relayout, 200);
    }

    @Override public void onDestroy() {
        mic.stop();
        if (running) {
            unregisterReceiver(screen);
            displays.unregisterDisplayListener(rotation);
            removeBubble();
            removeAvatar();
            remove(brush);
        }
        running = false;
        instance = null;
        // Si sigue grabando, la notificación se queda con sus controles
        main.removeCallbacksAndMessages(null);
        Panel.update(this);
        super.onDestroy();
    }
}
