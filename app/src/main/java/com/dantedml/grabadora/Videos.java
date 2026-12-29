package com.dantedml.grabadora;

import android.content.*;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.widget.Toast;

import java.util.ArrayList;

/** Dónde viven las grabaciones: Movies/AlterEgo o la carpeta elegida (también en la tarjeta SD). */
class Videos {
    static class Entry {
        Uri uri;
        String name;
        long date, size, duration;
    }

    private static Uri tree(Context c) {
        String saved = Config.of(c).getString("folder", null);
        return saved == null ? null : Uri.parse(saved);
    }

    static String folderName(Context c) {
        Uri tree = tree(c);
        if (tree == null) return "Movies/AlterEgo";
        String id = DocumentsContract.getTreeDocumentId(tree);
        int colon = id.indexOf(':');
        if (colon < 0) return id;
        String volume = id.substring(0, colon), path = id.substring(colon + 1);
        return (volume.equals("primary") ? "Teléfono" : "Tarjeta SD") + (path.isEmpty() ? "" : "/" + path);
    }

    static Uri create(Context c, String name) {
        Uri tree = tree(c);
        if (tree != null) {
            try {
                Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
                Uri made = DocumentsContract.createDocument(c.getContentResolver(), dir, "video/mp4", name);
                if (made != null) return made;
            } catch (Exception ignored) { }
            new android.os.Handler(android.os.Looper.getMainLooper()).post(() -> Toast.makeText(c,
                    "No se pudo usar tu carpeta; se guarda en Movies/AlterEgo", Toast.LENGTH_LONG).show());
        }
        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, name);
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AlterEgo");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        return c.getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
    }

    private static boolean document(Context c, Uri uri) {
        return DocumentsContract.isDocumentUri(c, uri) && !"media".equals(uri.getAuthority());
    }

    /** Hace visible en la galería un video recién terminado. */
    static void publish(Context c, Uri uri) {
        if (document(c, uri)) return;
        ContentValues v = new ContentValues();
        v.put(MediaStore.Video.Media.IS_PENDING, 0);
        c.getContentResolver().update(uri, v, null, null);
    }

    static boolean delete(Context c, Uri uri) {
        try {
            if (document(c, uri)) return DocumentsContract.deleteDocument(c.getContentResolver(), uri);
            return c.getContentResolver().delete(uri, null, null) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    /** Devuelve la dirección del video ya renombrado, o null si no se pudo. */
    static Uri rename(Context c, Uri uri, String name) {
        try {
            if (document(c, uri)) {
                return DocumentsContract.renameDocument(c.getContentResolver(), uri, name + ".mp4");
            }
            ContentValues v = new ContentValues();
            v.put(MediaStore.Video.Media.DISPLAY_NAME, name + ".mp4");
            return c.getContentResolver().update(uri, v, null, null) > 0 ? uri : null;
        } catch (Exception e) {
            return null;
        }
    }

    /** Todas las grabaciones, de la más nueva a la más vieja. duration es -1 si aún no se sabe. */
    static ArrayList<Entry> list(Context c) {
        ArrayList<Entry> all = new ArrayList<>();
        String[] cols = {MediaStore.Video.Media._ID, MediaStore.Video.Media.DISPLAY_NAME,
                MediaStore.Video.Media.DATE_ADDED, MediaStore.Video.Media.DURATION, MediaStore.Video.Media.SIZE};
        String where = MediaStore.Video.Media.RELATIVE_PATH + " LIKE 'Movies/AlterEgo%' OR "
                + MediaStore.Video.Media.RELATIVE_PATH + " LIKE 'Movies/MiGrabadora%'";
        try (Cursor q = c.getContentResolver().query(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, cols, where,
                null, null)) {
            while (q != null && q.moveToNext()) {
                Entry e = new Entry();
                e.uri = ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, q.getLong(0));
                e.name = q.getString(1);
                e.date = q.getLong(2) * 1000;
                e.duration = q.getLong(3);
                e.size = q.getLong(4);
                all.add(e);
            }
        }
        Uri tree = tree(c);
        if (tree != null) {
            Uri children = DocumentsContract.buildChildDocumentsUriUsingTree(tree,
                    DocumentsContract.getTreeDocumentId(tree));
            String[] doc = {DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                    DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                    DocumentsContract.Document.COLUMN_LAST_MODIFIED, DocumentsContract.Document.COLUMN_SIZE,
                    DocumentsContract.Document.COLUMN_MIME_TYPE};
            try (Cursor q = c.getContentResolver().query(children, doc, null, null, null)) {
                while (q != null && q.moveToNext()) {
                    // Los que empiezan con punto están en la papelera
                    if (!"video/mp4".equals(q.getString(4)) || q.getString(1).startsWith(".")) continue;
                    Entry e = new Entry();
                    e.uri = DocumentsContract.buildDocumentUriUsingTree(tree, q.getString(0));
                    e.name = q.getString(1);
                    e.date = q.getLong(2);
                    e.size = q.getLong(3);
                    e.duration = -1;
                    // La carpeta elegida puede ser la misma Movies/AlterEgo
                    boolean repeated = false;
                    for (Entry other : all) repeated |= other.size == e.size && other.name.equals(e.name);
                    if (!repeated) all.add(e);
                }
            } catch (Exception ignored) {
                // La tarjeta se quitó o se perdió el permiso
            }
        }
        all.sort((a, b) -> Long.compare(b.date, a.date));
        return all;
    }

    /** Carátula (un cuadro de la mitad) y duración en milisegundos. Llamar fuera del hilo principal. */
    static Bitmap cover(Context c, Uri uri, long[] duration) {
        MediaMetadataRetriever video = new MediaMetadataRetriever();
        try {
            video.setDataSource(c, uri);
            String length = video.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            long ms = length == null ? 0 : Long.parseLong(length);
            if (duration != null) duration[0] = ms;
            return video.getScaledFrameAtTime(ms * 500, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 480, 480);
        } catch (Exception e) {
            return null;
        } finally {
            try { video.release(); } catch (Exception ignored) { }
        }
    }
}
