package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.provider.Settings;

/** El icono de la app: saca la burbuja sin entrar. La primera vez abre la app para dar permisos. */
public class LauncherActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean ready = Config.of(this).getBoolean("bubble", false) && Settings.canDrawOverlays(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (ready && !OverlayService.bubbleShown) {
            // Sin pantalla propia: no hay animación de "abrir app", solo sale la burbuja
            try {
                startForegroundService(new Intent(this, OverlayService.class).setAction(OverlayService.POP));
            } catch (Exception e) {
                startActivity(new Intent(this, MainActivity.class));
            }
        } else {
            startActivity(new Intent(this, MainActivity.class));
        }
        finish();
    }
}
