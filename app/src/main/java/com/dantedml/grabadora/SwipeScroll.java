package com.dantedml.grabadora;

import android.content.Context;
import android.view.MotionEvent;
import android.view.ViewConfiguration;
import android.widget.ScrollView;

import java.util.function.IntConsumer;

/** Lista que además detecta el deslizamiento lateral para cambiar de pestaña. */
class SwipeScroll extends ScrollView {
    private final IntConsumer swipe;
    private final int slop;
    private float x, y;
    private boolean sideways;

    SwipeScroll(Context c, IntConsumer swipe) {
        super(c);
        this.swipe = swipe;
        slop = ViewConfiguration.get(c).getScaledTouchSlop() * 3;
    }

    private boolean horizontal(MotionEvent e) {
        float dx = Math.abs(e.getX() - x), dy = Math.abs(e.getY() - y);
        return dx > slop && dx > dy * 2;
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            x = e.getX();
            y = e.getY();
            sideways = false;
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && horizontal(e)) {
            sideways = true;
            return true;
        }
        return super.onInterceptTouchEvent(e);
    }

    @Override public boolean onTouchEvent(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
            x = e.getX();
            y = e.getY();
            sideways = false;
        } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE && horizontal(e)) {
            sideways = true;
        }
        if (sideways) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) swipe.accept(e.getX() < x ? 1 : -1);
            return true;
        }
        return super.onTouchEvent(e);
    }
}
