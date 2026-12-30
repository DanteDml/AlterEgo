package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.*;

/** Pantalla invisible que pide los permisos, pregunta por el audio y arranca la grabación. */
public class CaptureActivity extends Activity {
    private Dialog dialog;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
        android.content.Context app = getApplicationContext();
        new Thread(() -> Model.preload(app)).start();
        if (RecorderService.running) {
            finish();
            return;
        }
        String[] wanted = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO};
        requestPermissions(wanted, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Falta el permiso de micrófono", Toast.LENGTH_LONG).show();
            finish();
            return;
        }
        askAudio();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable shape(int fill, int radius, int stroke) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(dp(radius));
        if (stroke != 0) g.setStroke(dp(2), stroke);
        return g;
    }

    /** Ventanita con los interruptores de audio, antes de compartir pantalla. */
    private void askAudio() {
        int source = Config.of(this).getInt("source", Config.BOTH);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(16), dp(20), dp(16));
        box.setBackground(shape(0xF50B1B30, 20, 0xFF1E5570));
        TextView title = new TextView(this);
        title.setText("Audio de la grabación");
        title.setTextSize(17);
        title.setTextColor(0xFFFFFFFF);
        title.setPadding(0, 0, 0, dp(6));
        box.addView(title);
        Switch internal = option(box, "Audio interno", source == Config.BOTH || source == Config.INTERNAL_ONLY);
        Switch mic = option(box, "Micrófono", source == Config.BOTH || source == Config.MIC_ONLY);

        android.media.AudioDeviceInfo found = Bluetooth.device(this);
        Switch headset = null;
        if (found != null) {
            TextView status = new TextView(this);
            status.setText("● Micrófono Bluetooth detectado: " + found.getProductName());
            status.setTextSize(12);
            status.setTextColor(0xFF4CE06A);
            status.setPadding(0, dp(8), 0, 0);
            box.addView(status);
            headset = option(box, "Usar micrófono Bluetooth", Config.of(this).getBoolean("btMic", false));
            TextView note = new TextView(this);
            note.setText("Solo graba un micrófono: encendido es el Bluetooth; apagado, el del teléfono.");
            note.setTextSize(11);
            note.setTextColor(0xFF8FA9BC);
            box.addView(note);
        }
        final Switch useHeadset = headset;
        Switch stream = option(box, "Modo streaming", Config.of(this).getBoolean("stream", false));
        Switch noise = option(box, "Reducción de ruido", Config.of(this).getBoolean("noise", false));
        // Streaming necesita los dos audios; la reducción, el micrófono
        Runnable locks = () -> {
            boolean both = internal.isChecked() && mic.isChecked();
            stream.setEnabled(both);
            stream.setAlpha(both ? 1 : .35f);
            noise.setEnabled(mic.isChecked());
            noise.setAlpha(mic.isChecked() ? 1 : .35f);
            if (useHeadset != null) {
                useHeadset.setEnabled(mic.isChecked());
                useHeadset.setAlpha(mic.isChecked() ? 1 : .35f);
            }
        };
        locks.run();
        internal.setOnCheckedChangeListener((v, on) -> locks.run());
        mic.setOnCheckedChangeListener((v, on) -> locks.run());

        LinearLayout buttons = new LinearLayout(this);
        buttons.setPadding(0, dp(12), 0, 0);
        TextView cancel = button("Cancelar", shape(0, 22, 0), 0xFFB8C7D9);
        cancel.setOnClickListener(v -> dialog.cancel());
        TextView start = button("Empezar", shape(0, 22, Icon.ELECTRIC), 0xFFFFFFFF);
        start.setOnClickListener(v -> {
            boolean a = internal.isChecked(), b = mic.isChecked();
            if (useHeadset != null) {
                Config.of(this).edit().putBoolean("btMic", useHeadset.isChecked()).apply();
            }
            Config.of(this).edit().putBoolean("stream", stream.isChecked())
                    .putBoolean("noise", noise.isChecked()).apply();
            Config.of(this).edit().putInt("source", a && b ? Config.BOTH : a ? Config.INTERNAL_ONLY
                    : b ? Config.MIC_ONLY : Config.NONE).apply();
            dialog.setOnDismissListener(null);
            dialog.dismiss();
            share();
        });
        buttons.addView(cancel, new LinearLayout.LayoutParams(0, dp(44), 1));
        buttons.addView(start, new LinearLayout.LayoutParams(0, dp(44), 1));
        box.addView(buttons);

        // Con tantos interruptores, en horizontal hace falta poder deslizar
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        dialog = new Dialog(this, android.R.style.Theme_DeviceDefault_Dialog_NoActionBar);
        dialog.setContentView(scroll, new android.view.ViewGroup.LayoutParams(dp(270), -2));
        dialog.getWindow().setBackgroundDrawable(new ColorDrawable(0));
        dialog.setOnDismissListener(d -> finish());
        dialog.show();
    }

    private Switch option(LinearLayout box, String name, boolean on) {
        Switch s = new Switch(this);
        s.setText(name);
        s.setTextSize(15);
        s.setTextColor(0xFFFFFFFF);
        s.setChecked(on);
        s.setPadding(0, dp(10), 0, dp(10));
        Toggle.style(s);
        box.addView(s, new LinearLayout.LayoutParams(-1, -2));
        return s;
    }

    private TextView button(String name, GradientDrawable background, int color) {
        TextView t = new TextView(this);
        t.setText(name);
        t.setTextSize(15);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setBackground(background);
        return t;
    }

    private void share() {
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        Intent ask = Build.VERSION.SDK_INT >= 34 && !Config.of(this).getBoolean("single", false)
                ? m.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
                : m.createScreenCaptureIntent();
        startActivityForResult(ask, 2);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code == 2 && result == RESULT_OK) {
            startForegroundService(new Intent(this, RecorderService.class)
                    .putExtra("result", result)
                    .putExtra("data", data));
        }
        finish();
    }

    @Override protected void onDestroy() {
        if (dialog != null) {
            dialog.setOnDismissListener(null);
            dialog.dismiss();
        }
        super.onDestroy();
    }
}
