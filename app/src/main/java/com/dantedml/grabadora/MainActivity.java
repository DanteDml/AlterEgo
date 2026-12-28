package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;

public class MainActivity extends Activity {
    private SharedPreferences prefs;
    private LinearLayout box;
    private Spinner res, fps, orientation;
    private EditText bitrate, mic, internal;
    private CheckBox noise, shake;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        prefs = getSharedPreferences("config", MODE_PRIVATE);
        box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(48, 96, 48, 48);
        res = spinner("Resolución", "res", 1, "720", "1080", "1220");
        fps = spinner("FPS", "fps", 1, "30", "60", "90", "120");
        orientation = spinner("Orientación", "orientation", 0, "Horizontal", "Vertical");
        bitrate = number("Bitrate (Mbps)", "bitrate", 16);
        internal = number("Audio interno (%)", "internal", 20);
        mic = number("Micrófono (%)", "mic", 200);
        noise = check("Reducción de ruido del micrófono", "noise");
        shake = check("Agitar para detener", "shake");
        button("Iniciar grabación", v -> askPermissions());
        button("Detener", v -> {
            if (RecorderService.running) startService(new Intent(this, RecorderService.class).setAction(RecorderService.STOP));
        });
        ScrollView scroll = new ScrollView(this);
        scroll.addView(box);
        setContentView(scroll);
    }

    private void label(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setPadding(0, 32, 0, 0);
        box.addView(t);
    }

    private Spinner spinner(String name, String key, int def, String... options) {
        label(name);
        Spinner s = new Spinner(this);
        s.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, options));
        s.setSelection(prefs.getInt(key, def));
        box.addView(s);
        return s;
    }

    private EditText number(String name, String key, int def) {
        label(name);
        EditText e = new EditText(this);
        e.setInputType(InputType.TYPE_CLASS_NUMBER);
        e.setText(String.valueOf(prefs.getInt(key, def)));
        box.addView(e);
        return e;
    }

    private CheckBox check(String name, String key) {
        CheckBox c = new CheckBox(this);
        c.setText(name);
        c.setChecked(prefs.getBoolean(key, true));
        box.addView(c);
        return c;
    }

    private void button(String name, View.OnClickListener action) {
        Button b = new Button(this);
        b.setText(name);
        b.setOnClickListener(action);
        box.addView(b);
    }

    private static int value(EditText e, int min, int max) {
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(e.getText().toString())));
        } catch (NumberFormatException ex) {
            return min;
        }
    }

    private void askPermissions() {
        if (RecorderService.running) return;
        prefs.edit()
                .putInt("res", res.getSelectedItemPosition())
                .putInt("fps", fps.getSelectedItemPosition())
                .putInt("orientation", orientation.getSelectedItemPosition())
                .putInt("bitrate", value(bitrate, 1, 100))
                .putInt("internal", value(internal, 0, 400))
                .putInt("mic", value(mic, 0, 400))
                .putBoolean("noise", noise.isChecked())
                .putBoolean("shake", shake.isChecked())
                .apply();
        String[] wanted = Build.VERSION.SDK_INT >= 33
                ? new String[]{Manifest.permission.RECORD_AUDIO, Manifest.permission.POST_NOTIFICATIONS}
                : new String[]{Manifest.permission.RECORD_AUDIO};
        requestPermissions(wanted, 1);
    }

    @Override public void onRequestPermissionsResult(int code, String[] p, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Falta el permiso de micrófono", Toast.LENGTH_LONG).show();
            return;
        }
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        startActivityForResult(m.createScreenCaptureIntent(), 2);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (code != 2 || result != RESULT_OK) return;
        startForegroundService(new Intent(this, RecorderService.class)
                .putExtra("result", result)
                .putExtra("data", data)
                .putExtra("res", Integer.parseInt((String) res.getSelectedItem()))
                .putExtra("fps", Integer.parseInt((String) fps.getSelectedItem())));
        moveTaskToBack(true);
    }
}
