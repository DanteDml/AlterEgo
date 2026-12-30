package com.dantedml.grabadora;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.os.Bundle;
import android.widget.EditText;
import android.widget.Toast;

/** Cuadro para ponerle nombre a una grabación. */
public class RenameActivity extends Activity {
    private Uri current;
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        Uri uri = getIntent().getData();
        current = uri;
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
                .setOnDismissListener(d -> {
                    // Si se llegó desde la ventana del video guardado, esta vuelve con sus opciones
                    if (getIntent().getBooleanExtra("card", false)) {
                        SavedCard.show(getApplicationContext(), current, new android.content.Intent(this,
                                PlayerActivity.class).setData(current)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    }
                    finish();
                })
                .show();
        name.requestFocus();
    }

    private void save(Uri uri, String text) {
        String clean = text.replaceAll("[\\\\/:*?\"<>|]", " ").trim();
        if (clean.isEmpty()) return;
        Uri renamed = Videos.rename(this, uri, clean);
        if (renamed != null) {
            current = renamed;
            setResult(RESULT_OK, new android.content.Intent().setData(renamed));
            Toast.makeText(this, "Guardado como " + clean, Toast.LENGTH_SHORT).show();
        } else {
            Toast.makeText(this, "No se pudo cambiar el nombre (¿ya existe?)", Toast.LENGTH_LONG).show();
        }
    }
}
