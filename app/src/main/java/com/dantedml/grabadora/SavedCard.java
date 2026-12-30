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

/** Ventana al centro al terminar de grabar: carátula del video y Nombrar o Cerrar. */
class SavedCard {
    private static LinearLayout shown;

    /** La carátula se prepara antes de mostrar la ventana, para que la animación salga fluida. */
    static void show(Context app, Uri saved, Intent view) {
        android.os.Handler main = new android.os.Handler(android.os.Looper.getMainLooper());
        new Thread(() -> {
            Bitmap picture = Videos.cover(app, saved, null);
            main.postDelayed(() -> build(app, saved, view, picture), 150);
        }).start();
    }

    private static void build(Context app, Uri saved, Intent view, Bitmap picture) {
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
        FrameLayout frame = new FrameLayout(app);
        frame.addView(cover, -1, -1);
        TextView sign = new TextView(app);
        sign.setText("▶");
        sign.setTextColor(0xFFFFFFFF);
        sign.setTextSize(22);
        sign.setGravity(Gravity.CENTER);
        GradientDrawable circle = new GradientDrawable();
        circle.setShape(GradientDrawable.OVAL);
        circle.setColor(Icon.FILL);
        sign.setBackground(circle);
        frame.addView(sign, new FrameLayout.LayoutParams((int) (48 * d), (int) (48 * d), Gravity.CENTER));
        card.addView(frame, (int) (232 * d), (int) (132 * d));
        if (picture != null) cover.setImageBitmap(picture);
        // Tocar la carátula abre el mini reproductor
        frame.setOnClickListener(v -> open(app, wm, card, view));

        LinearLayout buttons = new LinearLayout(app);
        Intent rename = new Intent(app, RenameActivity.class).setData(saved).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        rename.putExtra("card", true);
        String[] names = {"Nombrar", "Papelera", "Cerrar"};
        Intent[] actions = {rename, null, null};
        for (int k = 0; k < names.length; k++) {
            Intent action = actions[k];
            TextView button = new TextView(app);
            button.setText(names[k]);
            button.setGravity(Gravity.CENTER);
            button.setTextColor(k == 1 ? 0xFFFF6B7A : action == null ? 0xFFB8C7D9 : Icon.CYAN);
            button.setTextSize(15);
            button.setPadding(0, (int) (13 * d), 0, (int) (13 * d));
            if (k == 1) {
                // Dos toques: el primero pregunta, así no se manda a la papelera sin querer
                button.setOnClickListener(v -> {
                    if (!button.getText().toString().startsWith("¿")) {
                        button.setText("¿Seguro?");
                        return;
                    }
                    open(app, wm, card, null);
                    Toast.makeText(app, Trash.move(app, saved) ? "Enviado a la papelera" : "No se pudo mover",
                            Toast.LENGTH_SHORT).show();
                });
            } else {
                button.setOnClickListener(v -> open(app, wm, card, action));
            }
            buttons.addView(button, new LinearLayout.LayoutParams(0, -2, 1));
        }
        card.addView(buttons, (int) (232 * d), -2);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.CENTER;
        card.setLayerType(android.view.View.LAYER_TYPE_HARDWARE, null);
        wm.addView(card, lp);
        card.setScaleX(.6f);
        card.setScaleY(.6f);
        card.animate().scaleX(1).scaleY(1).setDuration(240).setInterpolator(new OvershootInterpolator(2)).start();
    }

    private static void open(Context app, WindowManager wm, LinearLayout card, Intent action) {
        if (card.isAttachedToWindow()) wm.removeViewImmediate(card);
        if (action == null) return;
        try {
            app.startActivity(action);
        } catch (Exception e) {
            Toast.makeText(app, "No se pudo abrir", Toast.LENGTH_SHORT).show();
        }
    }
}
