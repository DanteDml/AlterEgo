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
    private long expressionUntil, nextBlink, talkingUntil, jumpStart, voiceSince;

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
            int threshold = p.getInt("threshold", -39);
            // Una vez hablando se acepta algo menos de volumen, para que la boca no se corte entre sílabas
            if (now < talkingUntil) threshold -= 5;
            if (Mic.db(level.get(), p) > threshold) {
                if (voiceSince == 0) voiceSince = now;
                // Un toque en la pantalla dura muy poco: se pide que el sonido se mantenga
                if (now < talkingUntil || now - voiceSince >= 90) {
                    if (now >= talkingUntil) jumpStart = now;
                    talkingUntil = now + 150 + p.getInt("smooth", 50) * 8;
                }
            } else {
                voiceSince = 0;
            }
            boolean talking = now < talkingUntil;
            // Bloqueado: algo transparente en silencio, completamente opaco en cuanto hablas
            float targetAlpha = p.getBoolean("locked", false) ? (talking ? 1f : .72f) : 1f;
            float rate = targetAlpha > getAlpha() ? .65f : .12f;
            setAlpha(getAlpha() + (targetAlpha - getAlpha()) * rate);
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
            int room = p.getBoolean("jump", true) ? getHeight() / 55 : 0;
            double phase = ((now - jumpStart) % 420) / 420.0;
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
