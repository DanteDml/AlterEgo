package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** La burbuja (con el contador mientras se graba) y el tache donde se desecha. */
class BubbleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bitmap logo;
    private final boolean close;

    BubbleView(Context c, boolean close) {
        super(c);
        // El tache conserva su aro de siempre
        logo = BitmapFactory.decodeResource(c.getResources(), close ? R.drawable.aro : R.drawable.burbuja);
        this.close = close;
    }

    @Override protected void onDraw(Canvas canvas) {
        float c = getWidth() / 2f;
        paint.setStyle(Paint.Style.FILL);
        if (close) {
            // El mismo aro de la burbuja, con una equis brillante en lugar del logo
            paint.setColor(Color.WHITE);
            paint.setAlpha(255);
            canvas.drawBitmap(logo, null, new RectF(0, 0, getWidth(), getHeight()), paint);
            paint.setColor(0xFF071A33);
            canvas.drawCircle(c, c, c * .7f, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeCap(Paint.Cap.ROUND);
            float a = c * .66f, b = c * 1.34f;
            for (int pass = 0; pass < 2; pass++) {
                paint.setStrokeWidth(c * (pass == 0 ? .28f : .13f));
                paint.setColor(pass == 0 ? Icon.ELECTRIC : 0xFFDDF4FF);
                canvas.drawLine(a, a, b, b, paint);
                canvas.drawLine(b, a, a, b, paint);
            }
            return;
        }
        // Translúcida (68 %) para que tape poco
        paint.setColor(Color.WHITE);
        paint.setAlpha(173);
        canvas.drawBitmap(logo, null, new RectF(0, 0, getWidth(), getHeight()), paint);
        if (!RecorderService.running) return;
        long ms = RecorderService.elapsed();
        if (ms >= 0) {
            paint.setColor(0xD0061426);
            canvas.drawCircle(c, c, c * .74f, paint);
            String time = RecorderService.clock(ms);
            paint.setColor(RecorderService.paused ? 0xFFFFD23D : Color.WHITE);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setFakeBoldText(true);
            paint.setTextSize(c * (time.length() > 5 ? .32f : .46f));
            canvas.drawText(time, c, c + paint.getTextSize() * .65f, paint);
            paint.setColor(RecorderService.paused ? 0xFFFFD23D : 0xFFFF3347);
            canvas.drawCircle(c, c * .62f, c * .1f, paint);
        }
        postInvalidateDelayed(500);
    }
}
