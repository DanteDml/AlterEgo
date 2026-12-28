package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;

/** El icono de la app: saca la burbuja sin entrar. La primera vez abre la app para dar permisos. */
public class LauncherActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        boolean ready = Config.of(this).getBoolean("bubble", true) && Settings.canDrawOverlays(this)
                && checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (ready && !OverlayService.bubbleShown) {
            startForegroundService(new Intent(this, OverlayService.class).setAction(OverlayService.POP));
            // Se cierra un momento después: el servicio necesita que la app siga visible al arrancar
            new Handler(Looper.getMainLooper()).postDelayed(() -> {
                finish();
                overridePendingTransition(0, 0);
            }, 500);
        } else {
            startActivity(new Intent(this, MainActivity.class));
            finish();
        }
    }
}
