package es.fotosaldia;

import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ContentProvider;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Comparte fotos con cualquier app del móvil. Las de OneDrive se bajan antes a la carpeta temporal de la app, que solo
 * puede leer quien reciba el permiso al compartir. Se borran al día siguiente.
 */
public final class Compartir extends ContentProvider {
    private static final String SITIO = "es.fotosaldia.compartir";

    static File carpeta(Context c) {
        return new File(c.getCacheDir(), "compartir");
    }

    static void limpia(Context c) {
        File[] l = carpeta(c).listFiles();
        if (l == null) return;
        for (File d : l) if (System.currentTimeMillis() - d.lastModified() > 24L * 3600 * 1000) {
            File[] f = d.listFiles();
            if (f != null) for (File x : f) x.delete();
            d.delete();
        }
    }

    /** Baja la foto original a la carpeta temporal. */
    static File trae(Context c, Graph g, Graph.Item i) throws IOException {
        if (i.tam == 0 && i.unidad == null) { // De una búsqueda: falta saber su tamaño.
            i = g.ficha(i.id);
            if (i == null) throw new Fallo(404, false, "La foto ya no está en OneDrive.");
        }
        File d;
        for (long n = System.currentTimeMillis(); ; n++) {
            d = new File(carpeta(c), Long.toString(n));
            d.getParentFile().mkdirs();
            if (d.mkdir()) break;
            if (!d.exists()) throw new IOException("No hay sitio en el móvil.");
        }
        if (d.getUsableSpace() < i.tam + (50L << 20)) throw new Fallo(0, false, "Queda muy poco espacio en el móvil.");
        File f = new File(d, i.nombre.replaceAll("[/\\\\\\x00]", "_"));
        g.baja(i, f);
        return f;
    }

    static String tipo(String nombre) {
        String t = MimeTypeMap.getSingleton().getMimeTypeFromExtension(nombre.substring(nombre.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT));
        return t == null ? "application/octet-stream" : t;
    }

    static void comparte(final MainActivity a, final Datos datos, final List<Visor.Foto> l) {
        limpia(a);
        final boolean[] para = {false};
        boolean nube = false;
        for (Visor.Foto f : l) nube |= f.f == null;
        final AlertDialog espera = !nube ? null : new AlertDialog.Builder(a).setTitle("Preparando para compartir")
                .setMessage(l.size() == 1 ? "Bajando la foto de OneDrive…" : "Bajando " + l.size() + " de OneDrive…").setCancelable(false)
                .setNegativeButton("Cancelar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        para[0] = true;
                    }
                }).show();
        new Thread(new Runnable() {
            @Override
            public void run() {
                final ArrayList<Uri> u = new ArrayList<>();
                String error = null;
                String tipo = null;
                try {
                    Graph g = new Graph(Graph.BASE, new Acceso(datos), new Graph.Control() {
                        @Override
                        public boolean seguir() {
                            return !para[0];
                        }
                    });
                    for (Visor.Foto f : l) {
                        u.add(f.f != null ? deMovil(a, f.f) : propia(trae(a, g, f.i)));
                        String t = tipo(f.nombre());
                        tipo = tipo == null || tipo.equals(t) ? t : tipo.split("/")[0].equals(t.split("/")[0]) ? t.split("/")[0] + "/*" : "*/*";
                    }
                } catch (IOException e) {
                    error = e instanceof Fallo ? e.getMessage() : "No se ha podido bajar de OneDrive.";
                } catch (RuntimeException e) {
                    error = "No se ha podido compartir.";
                }
                final String mal = error, t = tipo;
                a.runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (a.isDestroyed()) return;
                        if (espera != null && espera.isShowing()) espera.dismiss();
                        if (para[0]) return;
                        if (mal != null) {
                            a.di(mal);
                            return;
                        }
                        Intent i = new Intent(u.size() == 1 ? Intent.ACTION_SEND : Intent.ACTION_SEND_MULTIPLE).setType(t)
                                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        if (u.size() == 1) i.putExtra(Intent.EXTRA_STREAM, u.get(0));
                        else i.putParcelableArrayListExtra(Intent.EXTRA_STREAM, u);
                        ClipData c = ClipData.newRawUri("", u.get(0));
                        for (int k = 1; k < u.size(); k++) c.addItem(new ClipData.Item(u.get(k)));
                        i.setClipData(c);
                        a.startActivity(Intent.createChooser(i, null));
                    }
                });
            }
        }).start();
    }

    /** La dirección que la galería de Android tiene para ese archivo; si aún no lo conoce, se comparte una copia. */
    private static Uri deMovil(Context c, File f) throws IOException {
        Uri todo = MediaStore.Files.getContentUri("external");
        try (Cursor q = c.getContentResolver().query(todo, new String[]{MediaStore.Files.FileColumns._ID, MediaStore.Files.FileColumns.MEDIA_TYPE},
                MediaStore.Files.FileColumns.DATA + "=?", new String[]{f.getPath()}, null)) {
            if (q != null && q.moveToFirst()) {
                int t = q.getInt(1);
                if (t == MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE) return ContentUris.withAppendedId(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, q.getLong(0));
                if (t == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) return ContentUris.withAppendedId(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, q.getLong(0));
            }
        }
        File d = new File(carpeta(c), Long.toString(System.nanoTime()));
        if (!Movil.carpeta(d)) throw new Fallo(0, false, "No hay sitio en el móvil.");
        File n = new File(d, f.getName());
        try (java.io.InputStream e = new java.io.FileInputStream(f); java.io.OutputStream s = new java.io.FileOutputStream(n)) {
            byte[] b = new byte[65536];
            int k;
            while ((k = e.read(b)) > 0) s.write(b, 0, k);
        }
        return propia(n);
    }

    private static Uri propia(File f) {
        return new Uri.Builder().scheme("content").authority(SITIO).appendPath(f.getParentFile().getName()).appendPath(f.getName()).build();
    }

    // --- Lo que puede pedir la app que recibe la foto: solo leer ese archivo ---

    private File archivo(Uri u) throws FileNotFoundException {
        List<String> p = u.getPathSegments();
        if (p.size() != 2 || !p.get(0).matches("\\d+") || p.get(1).contains("/") || p.get(1).equals("..")) throw new FileNotFoundException();
        File f = new File(new File(carpeta(getContext()), p.get(0)), p.get(1));
        if (!f.isFile()) throw new FileNotFoundException();
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri u, String modo) throws FileNotFoundException {
        if (!"r".equals(modo)) throw new FileNotFoundException("Solo lectura");
        return ParcelFileDescriptor.open(archivo(u), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public Cursor query(Uri u, String[] c, String s, String[] a, String o) {
        try {
            File f = archivo(u);
            if (c == null) c = new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
            Object[] v = new Object[c.length];
            for (int i = 0; i < c.length; i++) v[i] = c[i].equals(OpenableColumns.DISPLAY_NAME) ? f.getName() : c[i].equals(OpenableColumns.SIZE) ? (Object) f.length() : null;
            MatrixCursor m = new MatrixCursor(c, 1);
            m.addRow(v);
            return m;
        } catch (FileNotFoundException e) {
            return null;
        }
    }

    @Override
    public String getType(Uri u) {
        return tipo(u.getLastPathSegment() == null ? "" : u.getLastPathSegment());
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Uri insert(Uri u, ContentValues v) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int delete(Uri u, String s, String[] a) {
        throw new UnsupportedOperationException();
    }

    @Override
    public int update(Uri u, ContentValues v, String s, String[] a) {
        throw new UnsupportedOperationException();
    }
}
