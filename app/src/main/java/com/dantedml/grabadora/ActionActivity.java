package com.dantedml.grabadora;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

/** Sin pantalla: recibe un botón de la notificación y lo manda a quien corresponde. */
public class ActionActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String action = getIntent().getAction();
        if (RecorderService.STOP.equals(action)) {
            if (RecorderService.running) startService(new Intent(this, RecorderService.class).setAction(action));
        } else if (action != null) {
            if (Settings.canDrawOverlays(this)) {
                startForegroundService(new Intent(this, OverlayService.class).setAction(action));
            } else {
                Toast.makeText(this, "Falta el permiso para mostrar sobre otras apps", Toast.LENGTH_LONG).show();
            }
        }
        finish();
    }
}
