package com.dantedml.grabadora;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.ImageView;

/** Cambia la imagen del personaje según la voz, el parpadeo y la expresión elegida. */
class Avatar extends ImageView {
    interface Level { int get(); }

    static final String[] NAMES = {"Normal", "Reír", "Triste", "Enojo", "Sorpresa", "Pensar"};
    private static final int[] EXPRESSIONS = {0, R.drawable.p_riendo, R.drawable.p_triste,
            R.drawable.p_enojado, R.drawable.p_sorprendido, R.drawable.p_pensando};

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Level level;
    private int shown, expression;
    private long expressionUntil, nextBlink, talkingUntil;

    Avatar(Context c, Level level) {
        super(c);
        this.level = level;
    }

    void express(int index) {
        expression = EXPRESSIONS[index];
        expressionUntil = SystemClock.uptimeMillis() + 4000;
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            long now = SystemClock.uptimeMillis();
            int sensitivity = Config.of(getContext()).getInt("sensitivity", 60);
            if (level.get() > (101 - sensitivity) * 60) talkingUntil = now + 140;
            // La boca alterna mientras hay voz
            boolean mouth = now < talkingUntil && (now / 140) % 2 == 0;
            if (now > nextBlink + 160) nextBlink = now + 2500 + (long) (Math.random() * 3000);
            boolean blink = now >= nextBlink;
            int image;
            if (expression != 0 && now < expressionUntil) image = expression;
            else if (blink) image = mouth ? R.drawable.p_ojos_cerrados_hablando : R.drawable.p_ojos_cerrados;
            else image = mouth ? R.drawable.p_hablando : R.drawable.p_normal;
            if (image != shown) {
                shown = image;
                setImageResource(image);
            }
            handler.postDelayed(this, 70);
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
