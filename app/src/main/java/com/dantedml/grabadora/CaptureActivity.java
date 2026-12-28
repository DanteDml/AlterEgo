package com.dantedml.grabadora;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.widget.Toast;

/** Pantalla invisible que pide los permisos y arranca la grabación. */
public class CaptureActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (state != null) return;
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
}
