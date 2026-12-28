package com.dantedml.grabadora;

import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.WindowManager;
import android.view.animation.OvershootInterpolator;
import android.widget.*;

/** Ventana al centro al terminar de grabar: carátula del video y Ver, Nombrar o Cerrar. */
class SavedCard {
    private static LinearLayout shown;

    static void show(Context app, Uri saved, Intent view) {
        WindowManager wm = app.getSystemService(WindowManager.class);
        if (shown != null && shown.isAttachedToWindow()) wm.removeViewImmediate(shown);
        float d = app.getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(app);
        shown = card;
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding((int) (12 * d), (int) (12 * d), (int) (12 * d), (int) (6 * d));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF50B1B30);
        g.setCornerRadius(20 * d);
        g.setStroke((int) (2 * d), Icon.ELECTRIC);
        card.setBackground(g);

        TextView title = new TextView(app);
        title.setText("Video guardado");
        title.setTextColor(0xFFFFFFFF);
        title.setTextSize(15);
        title.setPadding(0, 0, 0, (int) (8 * d));
        card.addView(title);
        ImageView cover = new ImageView(app);
        cover.setScaleType(ImageView.ScaleType.FIT_CENTER);
        cover.setBackgroundColor(0xFF000000);
        card.addView(cover, (int) (232 * d), (int) (132 * d));
        new Thread(() -> {
            Bitmap b = Videos.cover(app, saved, null);
            if (b != null) cover.post(() -> cover.setImageBitmap(b));
        }).start();

        LinearLayout buttons = new LinearLayout(app);
        Intent rename = new Intent(app, RenameActivity.class).setData(saved).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String[] names = {"Ver", "Nombrar", "Cerrar"};
        Intent[] actions = {view, rename, null};
        for (int k = 0; k < names.length; k++) {
            Intent action = actions[k];
            TextView button = new TextView(app);
            button.setText(names[k]);
            button.setGravity(Gravity.CENTER);
            button.setTextColor(k == 2 ? 0xFFB8C7D9 : Icon.CYAN);
            button.setTextSize(15);
            button.setPadding(0, (int) (13 * d), 0, (int) (13 * d));
            button.setOnClickListener(v -> {
                if (card.isAttachedToWindow()) wm.removeViewImmediate(card);
                if (action == null) return;
                try {
                    app.startActivity(action);
                } catch (Exception e) {
                    Toast.makeText(app, "No se pudo abrir", Toast.LENGTH_SHORT).show();
                }
            });
            buttons.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        card.addView(buttons, (int) (232 * d), -2);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        wm.addView(card, lp);
        card.setScaleX(.6f);
        card.setScaleY(.6f);
        card.animate().scaleX(1).scaleY(1).setDuration(240).setInterpolator(new OvershootInterpolator(2)).start();
    }
}
