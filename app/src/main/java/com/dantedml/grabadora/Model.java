package com.dantedml.grabadora;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;

import java.io.*;
import java.util.concurrent.ConcurrentHashMap;

/** Imágenes del personaje: las incluidas en la app o las que el usuario cambie. */
class Model {
    static final String[] KEYS = {"normal", "hablando", "ojos_cerrados", "ojos_cerrados_hablando",
            "riendo", "triste", "enojado", "sorprendido", "pensando", "asustado"};
    static final String[] LABELS = {"Callado", "Hablando", "Parpadeo", "Parpadeo hablando",
            "Riendo", "Triste", "Enojado", "Sorpresa", "Pensando", "Asustado"};
    private static final int[] BUILT_IN = {R.drawable.p_normal, R.drawable.p_hablando, R.drawable.p_ojos_cerrados,
            R.drawable.p_ojos_cerrados_hablando, R.drawable.p_riendo, R.drawable.p_triste, R.drawable.p_enojado,
            R.drawable.p_sorprendido, R.drawable.p_pensando,
            R.drawable.p_asustado};

    private static final ConcurrentHashMap<Integer, Bitmap> cache = new ConcurrentHashMap<>();
    static int version;

    private static File file(Context c, int i) {
        return new File(c.getFilesDir(), "modelo_" + KEYS[i] + ".img");
    }

    static Bitmap get(Context c, int i) {
        Bitmap b = cache.get(i);
        if (b != null) return b;
        File f = file(c, i);
        if (f.exists()) b = decode(f);
        if (b == null) {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inScaled = false;
            b = BitmapFactory.decodeResource(c.getResources(), BUILT_IN[i], o);
        }
        cache.put(i, b);
        return b;
    }

    /** Carga las caras antes de que hagan falta, fuera del hilo principal. */
    static void preload(Context c) {
        for (int i = 0; i < KEYS.length; i++) get(c, i);
    }

    private static Bitmap decode(File f) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(f.getPath(), o);
        o.inSampleSize = 1;
        while (Math.max(o.outWidth, o.outHeight) / o.inSampleSize > 1600) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        return BitmapFactory.decodeFile(f.getPath(), o);
    }

    /** Copia la imagen elegida; devuelve false si no se puede leer. */
    static boolean replace(Context c, int i, Uri uri) {
        File temp = new File(c.getCacheDir(), "nueva.img");
        try (InputStream in = c.getContentResolver().openInputStream(uri);
             OutputStream out = new FileOutputStream(temp)) {
            byte[] data = new byte[65536];
            int n;
            while ((n = in.read(data)) > 0) out.write(data, 0, n);
        } catch (Exception e) {
            return false;
        }
        if (decode(temp) == null || !temp.renameTo(file(c, i))) return false;
        changed();
        return true;
    }

    static void restore(Context c) {
        for (int i = 0; i < KEYS.length; i++) file(c, i).delete();
        changed();
    }

    private static void changed() {
        cache.clear();
        version++;
    }
}
