package com.dantedml.grabadora;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.provider.OpenableColumns;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;

/**
 * Papelera de la app. El video no se copia: la galería lo marca como "en la papelera" (o, en una
 * carpeta elegida, se esconde con un punto) y se borra a los 5 días de haberlo movido.
 */
class Trash {
    static final long KEEP = 5 * 24 * 60 * 60 * 1000L;
    private static final String HIDDEN = ".papelera_";

    static class Item {
        Uri uri;
        String name;
        long at, size;

        /** Días que le quedan, redondeando hacia arriba. */
        int daysLeft() {
            long left = at + KEEP - System.currentTimeMillis();
            return (int) Math.max(0, (left + 86_399_999L) / 86_400_000L);
        }
    }

    static ArrayList<Item> list(Context c) {
        ArrayList<Item> items = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(Config.of(c).getString("trash", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item item = new Item();
                item.uri = Uri.parse(o.getString("uri"));
                item.name = o.getString("name");
                item.at = o.getLong("at");
                item.size = o.getLong("size");
                items.add(item);
            }
        } catch (Exception ignored) { }
        return items;
    }

    private static void save(Context c, ArrayList<Item> items) {
        JSONArray a = new JSONArray();
        try {
            for (Item i : items) {
                a.put(new JSONObject().put("uri", i.uri.toString()).put("name", i.name)
                        .put("at", i.at).put("size", i.size));
            }
        } catch (Exception ignored) { }
        Config.of(c).edit().putString("trash", a.toString()).apply();
    }

    private static boolean document(Context c, Uri uri) {
        return DocumentsContract.isDocumentUri(c, uri) && !"media".equals(uri.getAuthority());
    }

    private static boolean mark(Context c, Uri uri, boolean trashed) {
        if (Build.VERSION.SDK_INT < 30) return false;
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.IS_TRASHED, trashed ? 1 : 0);
        return c.getContentResolver().update(uri, v, null, null) > 0;
    }

    /** Devuelve false si el sistema no deja mover ese video. */
    static boolean move(Context c, Uri uri) {
        try {
            Item item = new Item();
            item.name = "video.mp4";
            try (Cursor q = c.getContentResolver().query(uri,
                    new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
                if (q != null && q.moveToFirst()) {
                    item.name = q.getString(0);
                    item.size = q.getLong(1);
                }
            }
            if (document(c, uri)) {
                item.uri = DocumentsContract.renameDocument(c.getContentResolver(), uri, HIDDEN + item.name);
                if (item.uri == null) return false;
            } else {
                if (!mark(c, uri, true)) return false;
                item.uri = uri;
            }
            item.at = System.currentTimeMillis();
            ArrayList<Item> all = list(c);
            all.add(0, item);
            save(c, all);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    static boolean restore(Context c, Item item) {
        try {
            if (document(c, item.uri)) {
                if (DocumentsContract.renameDocument(c.getContentResolver(), item.uri, item.name) == null) {
                    return false;
                }
            } else if (!mark(c, item.uri, false)) {
                return false;
            }
            forget(c, item);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Borra para siempre. */
    static void delete(Context c, Item item) {
        Videos.delete(c, item.uri);
        forget(c, item);
    }

    private static void forget(Context c, Item item) {
        ArrayList<Item> all = list(c);
        all.removeIf(i -> i.uri.equals(item.uri));
        save(c, all);
    }

    /** Elimina los que ya cumplieron sus 5 días. */
    static void purge(Context c) {
        for (Item i : list(c)) {
            if (i.daysLeft() == 0) delete(c, i);
        }
    }
}
