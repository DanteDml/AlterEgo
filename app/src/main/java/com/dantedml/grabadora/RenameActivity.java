package com.dantedml.grabadora;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.net.Uri;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.EditText;
import android.widget.Toast;

/** Cuadro para ponerle nombre a una grabación. */
public class RenameActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        EditText name = new EditText(this);
        name.setSingleLine();
        name.setHint("Nombre del video");
        new AlertDialog.Builder(this).setTitle("Nombrar grabación").setView(name)
                .setPositiveButton("Guardar", (d, w) -> save(uri, name.getText().toString()))
                .setNegativeButton("Cancelar", null)
                .setOnDismissListener(d -> finish())
                .show();
        name.requestFocus();
    }

    private void save(Uri uri, String text) {
        String clean = text.replaceAll("[\\\\/:*?\"<>|]", " ").trim();
        if (clean.isEmpty()) return;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.DISPLAY_NAME, clean + ".mp4");
        try {
            getContentResolver().update(uri, v, null, null);
            Toast.makeText(this, "Guardado como " + clean, Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo cambiar el nombre (¿ya existe?)", Toast.LENGTH_LONG).show();
        }
    }
}
