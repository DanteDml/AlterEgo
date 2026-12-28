package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** La burbuja (círculo azul con la cámara) y el tache donde se desecha. */
class BubbleView extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bitmap camera;

    BubbleView(Context c, boolean close) {
        super(c);
        camera = close ? null : BitmapFactory.decodeResource(c.getResources(), R.drawable.burbuja_camara);
    }

    @Override protected void onDraw(Canvas canvas) {
        float c = getWidth() / 2f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Icon.FILL);
        canvas.drawCircle(c, c, c * .96f, paint);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(c * .08f);
        paint.setColor(Icon.RIM);
        canvas.drawCircle(c, c, c * .93f, paint);
        if (camera == null) {
            paint.setStrokeWidth(c * .16f);
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setColor(Color.WHITE);
            float a = c * .62f, b = c * 1.38f;
            canvas.drawLine(a, a, b, b, paint);
            canvas.drawLine(b, a, a, b, paint);
        } else {
            paint.setColor(Color.WHITE);
            float half = c * .82f, height = half * camera.getHeight() / camera.getWidth();
            canvas.drawBitmap(camera, null, new RectF(c - half, c - height, c + half, c + height), paint);
        }
    }
}
