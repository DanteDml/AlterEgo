package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

class BrushView extends View {
    private static class Stroke {
        final Path path = new Path();
        int color;
    }

    private final ArrayList<Stroke> strokes = new ArrayList<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    int color = 0xFFFF2A3C;

    BrushView(Context c) {
        super(c);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(5 * c.getResources().getDisplayMetrics().density);
    }

    void undo() {
        if (!strokes.isEmpty()) strokes.remove(strokes.size() - 1);
        invalidate();
    }

    void clear() {
        strokes.clear();
        invalidate();
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            Stroke s = new Stroke();
            s.color = color;
            s.path.moveTo(e.getX(), e.getY());
            s.path.lineTo(e.getX() + 1, e.getY());
            strokes.add(s);
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && !strokes.isEmpty()) {
            strokes.get(strokes.size() - 1).path.lineTo(e.getX(), e.getY());
        }
        invalidate();
        return true;
    }

    @Override protected void onDraw(Canvas c) {
        for (Stroke s : strokes) {
            paint.setColor(s.color);
            c.drawPath(s.path, paint);
        }
    }
}
