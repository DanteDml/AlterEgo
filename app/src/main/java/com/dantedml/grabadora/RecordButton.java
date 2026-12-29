package com.dantedml.grabadora;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.OvershootInterpolator;

/** Botón redondo de grabar, con un halo que late. */
class RecordButton extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator pulse = ValueAnimator.ofFloat(0, 1);

    private boolean stop;

    /** Mientras se graba muestra un cuadrado de "detener". */
    void setStop(boolean value) {
        if (stop == value) return;
        stop = value;
        setContentDescription(value ? "Detener" : "Grabar");
        invalidate();
    }

    RecordButton(Context c) {
        super(c);
        setClickable(true);
        setContentDescription("Grabar");
        pulse.setDuration(1800);
        pulse.setRepeatCount(ValueAnimator.INFINITE);
        pulse.addUpdateListener(a -> invalidate());
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        pulse.start();
    }

    @Override protected void onDetachedFromWindow() {
        pulse.cancel();
        super.onDetachedFromWindow();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            animate().scaleX(.85f).scaleY(.85f).setDuration(90).start();
        } else if (e.getActionMasked() == MotionEvent.ACTION_UP || e.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            animate().scaleX(1).scaleY(1).setDuration(260).setInterpolator(new OvershootInterpolator(4)).start();
        }
        return super.onTouchEvent(e);
    }

    @Override protected void onDraw(Canvas canvas) {
        float c = getWidth() / 2f, r = c * .72f;
        float t = (float) pulse.getAnimatedValue();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(c * .05f);
        paint.setColor(Icon.CYAN);
        paint.setAlpha((int) (150 * (1 - t)));
        canvas.drawCircle(c, c, r + (c - r - c * .03f) * t, paint);

        paint.setStyle(Paint.Style.FILL);
        paint.setAlpha(255);
        paint.setShader(new RadialGradient(c - r * .35f, c - r * .4f, r * 1.8f,
                new int[]{0xFF9BEEFF, 0xFF1EA7FF, 0xFF0B2F80}, new float[]{0, .45f, 1}, Shader.TileMode.CLAMP));
        canvas.drawCircle(c, c, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(c * .045f);
        paint.setColor(0xFFD5F8FF);
        canvas.drawCircle(c, c, r, paint);
        // Silueta de una cámara de video
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        float u = r / 12f;
        if (stop) {
            canvas.drawRoundRect(c - 4.5f * u, c - 4.5f * u, c + 4.5f * u, c + 4.5f * u, u, u, paint);
            return;
        }
        canvas.drawRoundRect(c - 6.5f * u, c - 4 * u, c + 2.5f * u, c + 4 * u, 1.5f * u, 1.5f * u, paint);
        Path lens = new Path();
        lens.moveTo(c + 3.3f * u, c - 1.3f * u);
        lens.lineTo(c + 7 * u, c - 3.6f * u);
        lens.lineTo(c + 7 * u, c + 3.6f * u);
        lens.lineTo(c + 3.3f * u, c + 1.3f * u);
        lens.close();
        canvas.drawPath(lens, paint);
    }
}
