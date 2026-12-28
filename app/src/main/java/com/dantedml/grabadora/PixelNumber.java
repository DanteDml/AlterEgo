package com.dantedml.grabadora;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Número de la cuenta regresiva, hecho de bloques, que crece y se desvanece. */
class PixelNumber extends View {
    private static final String[][] DIGITS = {
            {"01110", "10001", "10011", "10101", "11001", "10001", "01110"},
            {"00100", "01100", "00100", "00100", "00100", "00100", "01110"},
            {"01110", "10001", "00001", "00010", "00100", "01000", "11111"},
            {"11110", "00001", "00001", "01110", "00001", "00001", "11110"},
            {"00010", "00110", "01010", "10010", "11111", "00010", "00010"},
            {"11111", "10000", "11110", "00001", "00001", "10001", "01110"},
            {"00110", "01000", "10000", "11110", "10001", "10001", "01110"},
            {"11111", "00001", "00010", "00100", "01000", "01000", "01000"},
            {"01110", "10001", "10001", "01110", "10001", "10001", "01110"},
            {"01110", "10001", "10001", "01111", "00001", "00010", "01100"}};

    private final Paint paint = new Paint();
    private String text = "";
    private ValueAnimator animation;
    private float scale = 1, alpha = 1;

    PixelNumber(Context c) {
        super(c);
    }

    void show(int number) {
        text = String.valueOf(number);
        if (animation != null) animation.cancel();
        animation = ValueAnimator.ofFloat(0, 1);
        animation.setDuration(950);
        animation.addUpdateListener(a -> {
            float t = (float) a.getAnimatedValue();
            scale = t < .2f ? .4f + t / .2f * .65f : 1.05f + (t - .2f) * .5f;
            alpha = t < .55f ? 1 : 1 - (t - .55f) / .45f;
            invalidate();
        });
        animation.start();
    }

    @Override protected void onDraw(Canvas canvas) {
        int columns = text.length() * 6 - 1;
        float block = getWidth() / 17f * scale;
        float left = (getWidth() - columns * block) / 2, top = (getHeight() - 7 * block) / 2;
        // Primero la sombra, al estilo de las letras de Minecraft, y encima el número
        draw(canvas, left + block * .5f, top + block * .5f, block, 0xFF06283C, 0xFF06283C);
        draw(canvas, left, top, block, Icon.CYAN, 0xFFB9F1FF);
    }

    private void draw(Canvas canvas, float left, float top, float block, int color, int light) {
        int a = (int) (255 * alpha);
        for (int d = 0; d < text.length(); d++) {
            String[] rows = DIGITS[text.charAt(d) - '0'];
            for (int y = 0; y < 7; y++) {
                for (int x = 0; x < 5; x++) {
                    if (rows[y].charAt(x) != '1') continue;
                    float px = left + (d * 6 + x) * block, py = top + y * block;
                    paint.setColor(color);
                    paint.setAlpha(a);
                    canvas.drawRect(px, py, px + block + 1, py + block + 1, paint);
                    paint.setColor(light);
                    paint.setAlpha(a);
                    canvas.drawRect(px, py, px + block, py + block * .22f, paint);
                }
            }
        }
    }
}
