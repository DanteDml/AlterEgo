package com.dantedml.grabadora;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.*;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;

/**
 * Animación de entrada: salta la cámara, detrás revientan los trazos, caen la A y la E y el nombre
 * se pinta como con aerosol. Mientras tanto la app carga detrás. Un toque la salta.
 */
class Splash extends View {
    private static final long LENGTH = 4000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bitmap back, camera, a, e, name;
    private final ValueAnimator time = ValueAnimator.ofFloat(0, LENGTH);

    static void show(Activity activity) {
        ViewGroup root = (ViewGroup) activity.getWindow().getDecorView();
        for (int i = 0; i < root.getChildCount(); i++) {
            if (root.getChildAt(i) instanceof Splash) return;
        }
        root.addView(new Splash(activity), new FrameLayout.LayoutParams(-1, -1));
    }

    private Splash(Context c) {
        super(c);
        back = load(R.drawable.splash_fondo);
        camera = load(R.drawable.splash_camara);
        a = load(R.drawable.splash_a);
        e = load(R.drawable.splash_e);
        name = load(R.drawable.splash_nombre);
        setOnClickListener(v -> end());
        time.setDuration(LENGTH);
        time.setInterpolator(new LinearInterpolator());
        time.addUpdateListener(v -> {
            float t = (float) v.getAnimatedValue();
            // Al final todo se desvanece y deja ver la app
            setAlpha(t < LENGTH - 350 ? 1 : (LENGTH - t) / 350);
            invalidate();
            if (t >= LENGTH) end();
        });
    }

    private Bitmap load(int id) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inScaled = false;
        return BitmapFactory.decodeResource(getResources(), id, o);
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        time.start();
    }

    private void end() {
        time.removeAllUpdateListeners();
        time.cancel();
        post(() -> {
            if (getParent() != null) ((ViewGroup) getParent()).removeView(this);
        });
    }

    /** Avance de 0 a 1 de un tramo de la animación. */
    private float part(float from, float to) {
        float t = (float) time.getAnimatedValue();
        return Math.max(0, Math.min(1, (t - from) / (to - from)));
    }

    /** Se pasa un poco y regresa: el "pop". */
    private static float pop(float t) {
        float u = t - 1;
        return 1 + u * u * (2.8f * u + 1.8f);
    }

    private void layer(Canvas canvas, Bitmap b, RectF box, float scale, float turn, float alpha) {
        if (scale <= 0 || alpha <= 0) return;
        canvas.save();
        canvas.scale(scale, scale, box.centerX(), box.centerY());
        canvas.rotate(turn, box.centerX(), box.centerY());
        paint.setAlpha((int) (255 * alpha));
        canvas.drawBitmap(b, null, box, paint);
        canvas.restore();
    }

    @Override protected void onDraw(Canvas canvas) {
        canvas.drawColor(Color.BLACK);
        float w = getWidth(), h = getHeight(), size = Math.min(w, h * .66f);
        float top = h * .46f - size * .6f;
        // Ya armado, el logo "respira" despacio hasta que la animación termina
        float idle = part(1200, 1700), breath = 1 + .025f * idle
                * (float) Math.sin(((float) time.getAnimatedValue() - 1200) / 1800 * 2 * Math.PI);
        canvas.scale(breath, breath, w / 2, h * .46f);
        RectF art = new RectF((w - size) / 2, top, (w + size) / 2, top + size);

        float burst = part(170, 520), cam = part(0, 330);
        layer(canvas, back, art, burst == 0 ? 0 : .45f + .55f * pop(burst), -12 * (1 - burst), Math.min(1, burst * 2));
        layer(canvas, camera, art, pop(cam), -8 * (1 - cam), Math.min(1, cam * 3));
        float first = part(420, 600), second = part(540, 720);
        layer(canvas, a, art, first == 0 ? 0 : 2.2f - 1.2f * pop(first), 0, first);
        layer(canvas, e, art, second == 0 ? 0 : 2.2f - 1.2f * pop(second), 0, second);

        // El nombre aparece de izquierda a derecha, como recién pintado
        float painted = part(660, 1150);
        if (painted <= 0) return;
        float width = size * .92f, height = width * name.getHeight() / name.getWidth();
        RectF sign = new RectF((w - width) / 2, art.bottom - size * .03f, (w + width) / 2,
                art.bottom - size * .03f + height);
        canvas.save();
        canvas.clipRect(sign.left, sign.top, sign.left + width * painted, sign.bottom);
        paint.setAlpha(255);
        canvas.drawBitmap(name, null, sign, paint);
        canvas.restore();
    }
}
