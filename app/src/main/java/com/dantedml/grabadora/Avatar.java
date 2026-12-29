package com.dantedml.grabadora;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.ImageView;

/** Cambia la imagen del personaje según la voz, el parpadeo y la expresión elegida. */
class Avatar extends ImageView {
    interface Level { int get(); }

    Runnable onTalkChange;
    boolean talkingNow;

    static final String[] NAMES = {"Normal", "Reír", "Triste", "Enojo", "Sorpresa", "Pensar", "Susto"};
    // Posición de cada expresión en Model.KEYS
    private static final int[] EXPRESSIONS = {0, 4, 5, 6, 7, 8, 9};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Level level;
    private int shown = -1, version, expression;
    private long expressionUntil, nextBlink, talkingUntil, jumpStart;
    private int room, up;

    Avatar(Context c, Level level) {
        super(c);
        this.level = level;
    }

    static int imageFor(int index) {
        return EXPRESSIONS[index];
    }

    void express(int index) {
        if (expression == EXPRESSIONS[index] && SystemClock.uptimeMillis() < expressionUntil) {
            expression = 0;
            return;
        }
        expression = EXPRESSIONS[index];
        int seconds = Config.of(getContext()).getInt("duration", 4);
        expressionUntil = seconds == 0 ? Long.MAX_VALUE : SystemClock.uptimeMillis() + seconds * 1000L;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            SharedPreferences p = Config.of(getContext());
            int threshold = p.getInt("threshold", -39);
            // Una vez hablando se acepta algo menos de volumen, para que la boca no se corte entre sílabas
            if (now < talkingUntil) threshold -= 5;
            // El filtro ya separa la voz de toques y ruidos: se abre la boca de inmediato
            if (Mic.db(level.get(), p) > threshold) {
                if (now >= talkingUntil) jumpStart = now;
                talkingUntil = now + 70 + p.getInt("smooth", 50) * 3;
            }
            boolean talking = now < talkingUntil;
            if (talking != talkingNow) {
                talkingNow = talking;
                if (onTalkChange != null) onTalkChange.run();
            }
            // El compás empieza cuando empiezas a hablar: la boca se abre sin esperar
            boolean mouth = talking && ((now - jumpStart) / 130) % 2 == 0;
            if (now > nextBlink + 160) nextBlink = now + 2500 + (long) (Math.random() * 3000);
            boolean blink = now >= nextBlink;
            int image;
            if (expression != 0 && now < expressionUntil) image = expression;
            else if (blink) image = mouth ? 3 : 2;
            else image = mouth ? 1 : 0;
            if (image != shown || version != Model.version) {
                shown = image;
                version = Model.version;
                setImageBitmap(Model.get(getContext(), image));
            }
            // Saltitos: se deja un margen arriba para que no se corte la gorra
            int margin = p.getBoolean("jump", true) ? getHeight() / 55 : 0;
            double phase = ((now - jumpStart) % 420) / 420.0;
            int lift = talking ? (int) (margin * Math.sin(phase * Math.PI)) : 0;
            if (margin != room) {
                room = margin;
                setPadding(0, room, 0, 0);
            }
            if (lift != up) {
                up = lift;
                invalidate();
            }
            handler.postDelayed(this, talking ? 33 : 16);
        }
    };

    /** El saltito solo mueve el dibujo; no obliga a recalcular la ventana. */
    @Override protected void onDraw(android.graphics.Canvas canvas) {
        canvas.translate(0, -up);
        super.onDraw(canvas);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
