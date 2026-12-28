package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Iconos dibujados por código, sobre una cuadrícula de 24 x 24. */
class Icon extends View {
    static final int MIC = 0, VIDEO = 1, HD = 2, FPS = 3, HQ = 4, ROTATE = 5, TIMER = 6, SHAKE = 7,
            HIDE = 8, POPUP = 9, SINGLE = 10, BUBBLE = 11, RECORD = 12, PAUSE = 13, STOP = 14,
            HOME = 15, BRUSH = 16, USER = 17, PLAY = 18, GEAR = 19, FACE = 20, LOCK = 21;
    static final int CYAN = 0xFF5FE1FF;

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int type;
    boolean ring;

    Icon(Context c, int type) {
        super(c);
        this.type = type;
    }

    void set(int type) {
        this.type = type;
        invalidate();
    }

    @Override protected void onDraw(Canvas c) {
        float size = Math.min(getWidth(), getHeight());
        if (ring) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xF00B2233);
            c.drawCircle(size / 2, size / 2, size * .47f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(size * .035f);
            p.setColor(CYAN);
            c.drawCircle(size / 2, size / 2, size * .47f, p);
            c.translate(size * .22f, size * .22f);
            size *= .56f;
        }
        c.scale(size / 24, size / 24);
        p.setColor(CYAN);
        p.setStrokeWidth(1.8f);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStyle(Paint.Style.STROKE);
        switch (type) {
            case MIC:
                box(c, 9, 3, 15, 14, 3);
                c.drawArc(6, 6, 18, 17, 0, 180, false, p);
                line(c, 12, 17, 12, 21);
                line(c, 8, 21, 16, 21);
                break;
            case VIDEO:
                box(c, 3, 3, 21, 21, 3);
                play(c, 9, 7, 8, 10);
                break;
            case HD:
            case HQ:
                box(c, 2, 4, 22, 20, 3);
                text(c, type == HD ? "HD" : "HQ", 12, 15.5f, 10);
                break;
            case FPS:
                box(c, 3, 3, 15, 15, 2);
                box(c, 9, 9, 21, 21, 2);
                break;
            case ROTATE:
                box(c, 3, 9, 11, 22, 2);
                box(c, 9, 14, 22, 22, 2);
                c.drawArc(6, 3, 19, 16, 270, 80, false, p);
                line(c, 19, 10, 17, 7.5f);
                line(c, 19, 10, 21, 7.5f);
                break;
            case TIMER:
                c.drawCircle(12, 14, 8, p);
                line(c, 12, 14, 12, 9);
                line(c, 10, 2, 14, 2);
                line(c, 12, 2, 12, 6);
                break;
            case SHAKE:
                box(c, 8, 4, 16, 20, 2);
                line(c, 4, 8, 4, 16);
                line(c, 1.5f, 10, 1.5f, 14);
                line(c, 20, 8, 20, 16);
                line(c, 22.5f, 10, 22.5f, 14);
                break;
            case HIDE:
                c.drawCircle(12, 12, 10, p);
                box(c, 6.5f, 9, 14, 15, 1);
                line(c, 14, 12, 17, 10);
                line(c, 17, 10, 17, 14);
                line(c, 17, 14, 14, 12);
                line(c, 4, 4, 20, 20);
                break;
            case POPUP:
                box(c, 6, 2, 18, 22, 2.5f);
                p.setStyle(Paint.Style.FILL);
                p.setColor(Color.BLACK);
                c.drawRect(8.5f, 8, 15.5f, 14, p);
                p.setStyle(Paint.Style.STROKE);
                p.setColor(CYAN);
                c.drawRect(8.5f, 8, 15.5f, 14, p);
                break;
            case SINGLE:
                box(c, 3, 3, 10, 10, 1.5f);
                box(c, 14, 3, 21, 10, 1.5f);
                box(c, 3, 14, 10, 21, 1.5f);
                p.setStyle(Paint.Style.FILL);
                box(c, 14, 14, 21, 21, 1.5f);
                break;
            case BUBBLE:
                c.drawCircle(12, 12, 10, p);
                c.drawArc(6, 6, 18, 18, 190, 80, false, p);
                break;
            case RECORD:
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 12, 8, p);
                break;
            case PAUSE:
                p.setStyle(Paint.Style.FILL);
                box(c, 6, 4, 10, 20, 1);
                box(c, 14, 4, 18, 20, 1);
                break;
            case STOP:
                p.setStyle(Paint.Style.FILL);
                box(c, 5, 5, 19, 19, 2);
                break;
            case HOME:
                line(c, 2, 12, 12, 3);
                line(c, 12, 3, 22, 12);
                line(c, 5, 10, 5, 21);
                line(c, 5, 21, 19, 21);
                line(c, 19, 21, 19, 10);
                break;
            case BRUSH:
                line(c, 21, 3, 11, 13);
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(7.5f, 16.5f, 4, p);
                break;
            case USER:
                p.setStyle(Paint.Style.FILL);
                c.drawCircle(12, 7.5f, 4.5f, p);
                c.drawArc(4, 13.5f, 20, 29, 180, 180, true, p);
                break;
            case GEAR:
                c.drawCircle(12, 12, 6.5f, p);
                c.drawCircle(12, 12, 2.5f, p);
                for (int i = 0; i < 8; i++) {
                    double a = Math.PI * i / 4;
                    line(c, 12 + 7 * (float) Math.cos(a), 12 + 7 * (float) Math.sin(a),
                            12 + 10 * (float) Math.cos(a), 12 + 10 * (float) Math.sin(a));
                }
                break;
            case FACE:
                c.drawCircle(12, 12, 10, p);
                c.drawArc(7, 7, 17, 17, 30, 120, false, p);
                line(c, 8.5f, 9, 8.5f, 9.5f);
                line(c, 15.5f, 9, 15.5f, 9.5f);
                break;
            case LOCK:
                box(c, 5, 11, 19, 21, 2);
                c.drawArc(8, 3, 16, 13, 180, 180, false, p);
                line(c, 8, 8, 8, 11);
                line(c, 16, 8, 16, 11);
                break;
            case PLAY:
                play(c, 7, 4, 13, 16);
                break;
        }
    }

    private void line(Canvas c, float a, float b, float x, float y) {
        c.drawLine(a, b, x, y, p);
    }

    private void box(Canvas c, float a, float b, float x, float y, float r) {
        c.drawRoundRect(a, b, x, y, r, r, p);
    }

    private void play(Canvas c, float x, float y, float w, float h) {
        Path path = new Path();
        path.moveTo(x, y);
        path.lineTo(x + w, y + h / 2);
        path.lineTo(x, y + h);
        path.close();
        p.setStyle(Paint.Style.FILL);
        c.drawPath(path, p);
    }

    private void text(Canvas c, String s, float x, float y, float size) {
        p.setStyle(Paint.Style.FILL);
        p.setTextAlign(Paint.Align.CENTER);
        p.setTypeface(Typeface.DEFAULT_BOLD);
        p.setTextSize(size);
        c.drawText(s, x, y, p);
    }
}
