package com.dantedml.grabadora;

import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.StateListDrawable;
import android.widget.Switch;

/** Interruptor deslizante con los colores de la app, igual en todas las pantallas. */
class Toggle {
    static void style(Switch s) {
        float d = s.getResources().getDisplayMetrics().density;
        StateListDrawable track = new StateListDrawable();
        track.addState(new int[]{android.R.attr.state_checked}, shape(d, Icon.ELECTRIC, 46, 26));
        track.addState(new int[]{}, shape(d, 0xFF3A5268, 46, 26));
        GradientDrawable knob = shape(d, 0xFFFFFFFF, 20, 20);
        s.setTrackDrawable(track);
        s.setThumbDrawable(new InsetDrawable(knob, Math.round(3 * d)));
        s.setSwitchMinWidth(Math.round(46 * d));
        s.setShowText(false);
        s.setSplitTrack(false);
        s.setThumbTextPadding(0);
    }

    private static GradientDrawable shape(float d, int color, int width, int height) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(height * d / 2);
        g.setSize(Math.round(width * d), Math.round(height * d));
        return g;
    }
}
