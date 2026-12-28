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

    static final String[] NAMES = {"Normal", "Reír", "Triste", "Enojo", "Sorpresa", "Pensar"};
    // Posición de cada expresión en Model.KEYS
    private static final int[] EXPRESSIONS = {0, 4, 5, 6, 7, 8};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Level level;
    private int shown = -1, version, expression;
    private long expressionUntil, nextBlink, talkingUntil, jumpStart;

    Avatar(Context c, Level level) {
        super(c);
        this.level = level;
    }

    static int imageFor(int index) {
        return EXPRESSIONS[index];
    }

    void express(int index) {
        expression = EXPRESSIONS[index];
        int seconds = Config.of(getContext()).getInt("duration", 4);
        expressionUntil = seconds == 0 ? Long.MAX_VALUE : SystemClock.uptimeMillis() + seconds * 1000L;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            SharedPreferences p = Config.of(getContext());
            boolean voice = Mic.db(level.get(), p) > p.getInt("threshold", -42);
            if (voice) {
                if (now >= talkingUntil) jumpStart = now;
                // Más suavizado = la boca tarda más en darse por callada
                talkingUntil = now + 60 + p.getInt("smooth", 40) * 4;
            }
            boolean talking = now < talkingUntil;
            boolean mouth = talking && (now / 140) % 2 == 0;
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
            int room = p.getBoolean("jump", true) ? getHeight() / 20 : 0;
            double phase = ((now - jumpStart) % 320) / 320.0;
            int up = talking ? (int) (room * Math.sin(phase * Math.PI)) : 0;
            setPadding(0, room - up, 0, up);
            handler.postDelayed(this, talking ? 33 : 60);
        }
    };

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        handler.post(tick);
    }

    @Override protected void onDetachedFromWindow() {
        handler.removeCallbacks(tick);
        super.onDetachedFromWindow();
    }
}
