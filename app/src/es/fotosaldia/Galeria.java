package es.fotosaldia;

import android.content.ContentUris;
import android.content.Context;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.provider.MediaStore;
import android.provider.MediaStore.Files.FileColumns;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

/** La lista de fotos de Android, que es la que leen las galerías. Hay que borrar a través de ella para que se enteren. */
final class Galeria {
    private static final Uri TODO = MediaStore.Files.getContentUri("external");

    private Galeria() {
    }

    private static Uri ficha(long id, int tipo) {
        return ContentUris.withAppendedId(tipo == FileColumns.MEDIA_TYPE_IMAGE ? MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                : tipo == FileColumns.MEDIA_TYPE_VIDEO ? MediaStore.Video.Media.EXTERNAL_CONTENT_URI : TODO, id);
    }

    private static List<Uri> fichas(Context c, File f) {
        List<Uri> l = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(TODO, new String[]{FileColumns._ID, FileColumns.MEDIA_TYPE},
                FileColumns.DATA + "=?", new String[]{f.getPath()}, null)) {
            while (q != null && q.moveToNext()) l.add(ficha(q.getLong(0), q.getInt(1)));
        } catch (RuntimeException e) {
            // Sin lista: queda borrar el archivo a secas.
        }
        return l;
    }

    static boolean conoce(Context c, File f) {
        return !fichas(c, f).isEmpty();
    }

    /** Borra la foto como lo haría la galería. Verdadero si el archivo ya no está. */
    static boolean borra(Context c, File f) {
        for (Uri u : fichas(c, f)) try {
            c.getContentResolver().delete(u, null, null);
        } catch (RuntimeException e) {
            // Se intenta abajo.
        }
        if (f.exists()) f.delete();
        avisa(c, f);
        return !f.exists();
    }

    /** Ha cambiado algo en esa ruta. Si el archivo no está, se quita su ficha. */
    static void avisa(Context c, File f) {
        if (!f.exists()) for (Uri u : fichas(c, f)) try {
            c.getContentResolver().delete(u, null, null);
        } catch (RuntimeException e) {
            // Queda el aviso de abajo.
        }
        MediaScannerConnection.scanFile(c.getApplicationContext(), new String[]{f.getPath()}, null, null);
    }

    /** Aviso general, para las galerías que no se enteran de cada borrado suelto. */
    static void cambiada(Context c) {
        try {
            c.getContentResolver().notifyChange(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, null);
            c.getContentResolver().notifyChange(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, null);
        } catch (RuntimeException e) {
            // Solo era un aviso.
        }
    }

    /** Quita las fichas de fotos que ya no existen. Devuelve cuántas. */
    static int limpia(Context c, File raiz) {
        if (raiz.list() == null) return 0; // Si no se puede leer la memoria, no se sabe qué falta.
        List<Uri> l = new ArrayList<>();
        try (Cursor q = c.getContentResolver().query(TODO, new String[]{FileColumns._ID, FileColumns.MEDIA_TYPE, FileColumns.DATA},
                FileColumns.MEDIA_TYPE + " IN (" + FileColumns.MEDIA_TYPE_IMAGE + "," + FileColumns.MEDIA_TYPE_VIDEO + ")", null, null)) {
            while (q != null && q.moveToNext()) {
                String d = q.getString(2);
                if (d != null && d.startsWith(raiz.getPath() + "/") && !new File(d).exists()) l.add(ficha(q.getLong(0), q.getInt(1)));
            }
        } catch (RuntimeException e) {
            return 0;
        }
        int n = 0;
        for (Uri u : l) try {
            n += c.getContentResolver().delete(u, null, null);
        } catch (RuntimeException e) {
            // La siguiente.
        }
        return n;
    }

    /**
     * Para una foto que ya no existe y la galería sigue enseñando: pone un momento una imagen mínima en su sitio, espera a
     * que Android la vea y la borra por la vía normal, para que la galería reciba el aviso de borrado.
     */
    static boolean fuerza(Context c, File f) throws IOException {
        if (f.exists()) return false; // Nunca encima de una foto de verdad.
        File d = f.getParentFile();
        if (d == null || !d.isDirectory() || !f.createNewFile()) return false;
        try {
            Bitmap b = Bitmap.createBitmap(2, 2, Bitmap.Config.ARGB_8888);
            try (OutputStream s = new FileOutputStream(f)) {
                b.compress(Bitmap.CompressFormat.JPEG, 50, s);
            }
            final CountDownLatch visto = new CountDownLatch(1);
            MediaScannerConnection.scanFile(c.getApplicationContext(), new String[]{f.getPath()}, null, new MediaScannerConnection.OnScanCompletedListener() {
                @Override
                public void onScanCompleted(String p, Uri u) {
                    visto.countDown();
                }
            });
            visto.await(5, TimeUnit.SECONDS);
            Thread.sleep(300);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (f.length() < 5000) borra(c, f);
        }
        return !f.exists();
    }
}
