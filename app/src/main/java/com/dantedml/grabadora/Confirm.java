package com.dantedml.grabadora;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Ventana al centro: "¿Seguro?" con Sí y No. */
class Confirm {
    static void delete(Activity a, String name, Runnable yes) {
        float d = a.getResources().getDisplayMetrics().density;
        Dialog dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(a);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFF0E2233);
        g.setCornerRadius(16 * d);
        g.setStroke(Math.round(d), 0xFF1E5570);
        box.setBackground(g);
        box.setPadding((int) (20 * d), (int) (18 * d), (int) (20 * d), (int) (14 * d));
        box.addView(label(a, "¿Seguro que quieres eliminarlo?", 17, 0xFFFFFFFF));
        TextView file = label(a, name, 12, 0xFF8FA9BC);
        file.setPadding(0, (int) (6 * d), 0, (int) (12 * d));
        box.addView(file);
        LinearLayout buttons = new LinearLayout(a);
        TextView no = label(a, "No", 15, Icon.CYAN);
        no.setOnClickListener(v -> dialog.dismiss());
        TextView ok = label(a, "Sí", 15, 0xFFFF6B7A);
        ok.setOnClickListener(v -> {
            dialog.dismiss();
            yes.run();
        });
        buttons.addView(no, new LinearLayout.LayoutParams(0, (int) (44 * d), 1));
        buttons.addView(ok, new LinearLayout.LayoutParams(0, (int) (44 * d), 1));
        box.addView(buttons);
        dialog.setContentView(box, new ViewGroup.LayoutParams((int) (280 * d), -2));
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        dialog.show();
    }

    private static TextView label(Activity a, String text, int size, int color) {
        TextView t = new TextView(a);
        t.setText(text);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        return t;
    }
}
