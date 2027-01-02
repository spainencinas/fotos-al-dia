package es.fotosaldia;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Arrays;
import java.util.Comparator;

/** Miniaturas y listas ya vistas, en la carpeta privada de la app: la próxima vez salen sin esperar. */
final class Guardadas {
    private static final long MAXIMO = 400L << 20, DEJA = 300L << 20;

    private Guardadas() {
    }

    private static File carpeta(Context c, String cual) {
        File d = new File(c.getCacheDir(), cual);
        d.mkdirs();
        return d;
    }

    private static String nombre(String k) {
        try {
            byte[] b = java.security.MessageDigest.getInstance("SHA-256").digest(k.getBytes("UTF-8"));
            StringBuilder s = new StringBuilder();
            for (int i = 0; i < 16; i++) s.append(String.format("%02x", b[i]));
            return s.toString();
        } catch (java.security.NoSuchAlgorithmException | java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static Bitmap mini(Context c, String k) {
        File f = new File(carpeta(c, "minis"), nombre(k));
        return f.exists() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    static void mini(Context c, String k, Bitmap b) {
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        if (b.compress(Bitmap.CompressFormat.JPEG, 82, s)) escribe(new File(carpeta(c, "minis"), nombre(k)), s.toByteArray());
    }

    /** Primero aparte y luego en su sitio: nunca queda una a medias. */
    private static void escribe(File f, byte[] b) {
        File t = new File(f.getPath() + "." + Thread.currentThread().getId());
        try {
            try (OutputStream s = new FileOutputStream(t)) {
                s.write(b);
            }
            if (!t.renameTo(f)) t.delete();
        } catch (IOException e) {
            t.delete(); // Sin sitio: se pedirá otra vez.
        }
    }

    static void lista(Context c, String sitio, JSONArray l) {
        try {
            escribe(new File(carpeta(c, "listas"), nombre(sitio)), l.toString().getBytes("UTF-8"));
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    static JSONArray lista(Context c, String sitio) {
        File f = new File(carpeta(c, "listas"), nombre(sitio));
        if (!f.exists()) return null;
        try (InputStream e = new FileInputStream(f)) {
            byte[] b = new byte[(int) f.length()];
            int n = 0, x;
            while (n < b.length && (x = e.read(b, n, b.length - n)) > 0) n += x;
            return new JSONArray(new String(b, 0, n, "UTF-8"));
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    static JSONObject json(Visor.Foto f) throws JSONException {
        JSONObject j = new JSONObject().put("t", f.tam).put("c", f.cuando);
        if (f.f != null) return j.put("n", f.f.getName()).put("m", f.fecha);
        return j.put("id", f.i.id).put("n", f.i.nombre).put("u", f.i.unidad).put("e", f.i.etag);
    }

    static Visor.Foto foto(JSONObject j, String album, File raiz, String ruta) throws JSONException {
        Visor.Foto f = new Visor.Foto();
        f.tam = j.getLong("t");
        f.cuando = j.getLong("c");
        if (album != null) {
            f.album = album;
            f.f = new File(new File(raiz, album), j.getString("n"));
            f.fecha = j.getLong("m");
            return f;
        }
        f.i = new Graph.Item();
        f.i.id = j.getString("id");
        f.i.nombre = j.getString("n");
        f.i.unidad = j.isNull("u") ? null : j.optString("u", null);
        f.i.etag = j.isNull("e") ? null : j.optString("e", null);
        f.i.tam = f.tam;
        f.i.hecha = f.cuando;
        f.ruta = ruta;
        return f;
    }

    static void olvida(Context c) {
        for (String d : new String[]{"minis", "listas"}) {
            File[] l = carpeta(c, d).listFiles();
            if (l != null) for (File f : l) f.delete();
        }
    }

    /** Si ocupan demasiado, fuera las más antiguas. */
    static void recorta(Context c) {
        File[] l = carpeta(c, "minis").listFiles();
        if (l == null) return;
        long t = 0;
        final java.util.Map<File, Long> q = new java.util.HashMap<>();
        for (File f : l) {
            t += f.length();
            q.put(f, f.lastModified());
        }
        if (t < MAXIMO) return;
        Arrays.sort(l, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return Long.compare(q.get(a), q.get(b));
            }
        });
        for (File f : l) {
            if (t < DEJA) return;
            t -= f.length();
            f.delete();
        }
    }
}
