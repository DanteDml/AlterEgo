package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.*;
import android.view.View;

/** Iconos dibujados por código, sobre una cuadrícula de 24 x 24. */
class Icon extends View {
    static final int MIC = 0, VIDEO = 1, HD = 2, FPS = 3, HQ = 4, ROTATE = 5, TIMER = 6, SHAKE = 7,
            HIDE = 8, POPUP = 9, SINGLE = 10, BUBBLE = 11, RECORD = 12, PAUSE = 13, STOP = 14,
            HOME = 15, BRUSH = 16, USER = 17, PLAY = 18, GEAR = 19, FACE = 20, LOCK = 21,
            STAR = 22, SAD = 23, ANGRY = 24, LAUGH = 25, SURPRISE = 26, THINK = 27, NO_USER = 28, EXIT = 29,
            UNDO = 30, ERASER = 31, SCARED = 32, EXIT_MARK = 33;
    static final int CYAN = 0xFF5FE1FF;
    /** Azul de la burbuja y sus opciones, y el mismo al 80 %. */
    static final int ELECTRIC = 0xFF0A6CFF, FILL = 0xCC0A6CFF, RIM = 0xFF8FD6FF;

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
        if ((type >= STAR && type <= THINK) || type == SCARED) {
            face(c, size);
            return;
        }
        if (ring) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(FILL);
            c.drawCircle(size / 2, size / 2, size * .47f, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(size * .035f);
            p.setColor(RIM);
            c.drawCircle(size / 2, size / 2, size * .47f, p);
            c.translate(size * .22f, size * .22f);
            size *= .56f;
        }
        int picture = picture(type);
        if (picture != 0) {
            android.graphics.drawable.Drawable d = getContext().getDrawable(picture);
            d.setTint(ring ? 0xFFFFFFFF : CYAN);
            d.setBounds(0, 0, Math.round(size), Math.round(size));
            d.draw(c);
            if (type == NO_USER) {
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeCap(Paint.Cap.ROUND);
                p.setStrokeWidth(size * .11f);
                p.setColor(ring ? ELECTRIC : 0xFF07121C);
                c.drawLine(size * .14f, size * .1f, size * .9f, size * .86f, p);
                p.setStrokeWidth(size * .07f);
                p.setColor(ring ? 0xFFFFFFFF : CYAN);
                c.drawLine(size * .12f, size * .12f, size * .88f, size * .88f, p);
            }
            return;
        }
        c.scale(size / 24, size / 24);
        p.setColor(ring ? 0xFFFFFFFF : CYAN);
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
            case NO_USER:
                // Silueta tachada dentro de un círculo
                c.drawCircle(12, 12, 11, p);
                c.drawCircle(12, 9, 3.2f, p);
                c.drawArc(6.5f, 13.5f, 17.5f, 24, 200, 140, false, p);
                line(c, 4.3f, 4.3f, 19.7f, 19.7f);
                break;
            case EXIT_MARK:
                p.setStrokeWidth(3.2f);
                line(c, 5, 5, 19, 19);
                line(c, 19, 5, 5, 19);
                break;
            case PLAY:
                play(c, 7, 4, 13, 16);
                break;
        }
    }

    /** Los iconos con forma propia están dibujados como vectores en res/drawable. */
    private static int picture(int type) {
        switch (type) {
            case HOME: return R.drawable.ic_home;
            case BRUSH: return R.drawable.ic_brush;
            case GEAR: return R.drawable.ic_gear;
            case USER:
            case NO_USER: return R.drawable.ic_person;
            case FACE: return R.drawable.ic_face;
            case LOCK: return R.drawable.ic_lock;
            case PLAY: return R.drawable.ic_play;
            case PAUSE: return R.drawable.ic_pause;
            case STOP: return R.drawable.ic_stop;
            case EXIT: return R.drawable.ic_power;
            case BUBBLE: return R.drawable.ic_camera;
            case UNDO: return R.drawable.ic_undo;
            case ERASER: return R.drawable.ic_eraser;
            default: return 0;
        }
    }

    /** Caritas de las emociones: el círculo completo es la cara. */
    private void face(Canvas c, float size) {
        c.scale(size / 24, size / 24);
        p.setStrokeCap(Paint.Cap.ROUND);
        p.setStrokeJoin(Paint.Join.ROUND);
        p.setStyle(Paint.Style.FILL);
        p.setColor(FILL);
        c.drawCircle(12, 12, 11.2f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.1f);
        p.setColor(RIM);
        c.drawCircle(12, 12, 11.2f, p);
        p.setColor(0xFFFFFFFF);
        p.setStrokeWidth(1.5f);
        switch (type) {
            case STAR:
                Path star = new Path();
                for (int i = 0; i < 10; i++) {
                    double a = -Math.PI / 2 + i * Math.PI / 5;
                    float r = i % 2 == 0 ? 7 : 3.1f;
                    float x = 12 + r * (float) Math.cos(a), y = 12.4f + r * (float) Math.sin(a);
                    if (i == 0) star.moveTo(x, y); else star.lineTo(x, y);
                }
                star.close();
                p.setStyle(Paint.Style.FILL_AND_STROKE);
                c.drawPath(star, p);
                break;
            case SAD:
                line(c, 6, 9.5f, 9.5f, 8);
                line(c, 14.5f, 8, 18, 9.5f);
                dot(c, 8.3f, 11.5f, 1.2f);
                dot(c, 15.7f, 11.5f, 1.2f);
                c.drawArc(8.5f, 15, 15.5f, 20, 200, 140, false, p);
                dot(c, 7.6f, 15.2f, 1.4f);
                line(c, 7.6f, 13.6f, 7.6f, 14.4f);
                break;
            case ANGRY:
                line(c, 5.5f, 8, 10, 10);
                line(c, 14, 10, 18.5f, 8);
                dot(c, 8.5f, 11.8f, 1.2f);
                dot(c, 15.5f, 11.8f, 1.2f);
                c.drawArc(8.5f, 15, 15.5f, 20, 200, 140, false, p);
                p.setStrokeWidth(1.1f);
                c.drawArc(14.4f, 2.6f, 17.4f, 5.6f, 0, 90, false, p);
                c.drawArc(18.4f, 2.6f, 21.4f, 5.6f, 90, 90, false, p);
                c.drawArc(14.4f, 6.6f, 17.4f, 9.6f, 270, 90, false, p);
                break;
            case LAUGH:
                c.drawArc(5.5f, 8, 10.5f, 13, 200, 140, false, p);
                c.drawArc(13.5f, 8, 18.5f, 13, 200, 140, false, p);
                p.setStyle(Paint.Style.FILL);
                c.drawArc(7.5f, 10, 16.5f, 19, 0, 180, true, p);
                break;
            case SURPRISE:
                c.drawCircle(8.3f, 9.8f, 2.2f, p);
                c.drawCircle(15.7f, 9.8f, 2.2f, p);
                dot(c, 8.3f, 9.8f, .8f);
                dot(c, 15.7f, 9.8f, .8f);
                c.drawOval(10, 14.5f, 14, 19.5f, p);
                break;
            case SCARED:
                c.drawCircle(8.2f, 10, 2.7f, p);
                c.drawCircle(15.8f, 10, 2.7f, p);
                dot(c, 8.2f, 10, .7f);
                dot(c, 15.8f, 10, .7f);
                Path mouth = new Path();
                mouth.moveTo(7.5f, 17);
                for (int i = 1; i <= 6; i++) mouth.lineTo(7.5f + i * 1.5f, i % 2 == 0 ? 17 : 15.6f);
                c.drawPath(mouth, p);
                p.setStrokeWidth(1);
                for (int i = 0; i < 3; i++) line(c, 10.5f + i * 1.5f, 3.2f, 10.5f + i * 1.5f, 6);
                break;
            case THINK:
                line(c, 5.8f, 9.5f, 10.2f, 9.5f);
                line(c, 13.8f, 8, 18, 9);
                dot(c, 9, 11.4f, 1.3f);
                dot(c, 16.4f, 11.4f, 1.3f);
                line(c, 9, 17.6f, 13.5f, 16.4f);
                dot(c, 15.5f, 5.6f, .8f);
                dot(c, 17.7f, 5, .9f);
                dot(c, 20, 4.2f, 1);
                break;
        }
    }

    private void dot(Canvas c, float x, float y, float r) {
        Paint.Style style = p.getStyle();
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(x, y, r, p);
        p.setStyle(style);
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
