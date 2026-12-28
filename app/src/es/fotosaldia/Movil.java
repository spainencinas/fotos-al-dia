package es.fotosaldia;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Las fotos del móvil: álbumes (carpetas), papelera propia y archivos a medio bajar. */
class Movil {
    static final String PROPIA = ".FotosAlDia";
    static final long DIAS_30 = 30L * 24 * 3600 * 1000;
    private static final Set<String> TIPOS = new HashSet<>(Arrays.asList("jpg", "jpeg", "png", "gif", "webp", "heic",
            "heif", "avif", "bmp", "dng", "mp4", "mov", "3gp", "mkv", "webm", "m4v", "avi"));

    static final class Tirada {
        File archivo;
        String ruta;
        long cuando;
    }

    final File raiz;

    Movil(File raiz) {
        this.raiz = raiz;
    }

    /** La galería tiene que enterarse de cada archivo nuevo, cambiado o quitado. */
    void avisa(File f) {
    }

    /** Borra una foto del móvil. Verdadero si ya no está. */
    boolean borra(File f) {
        return f.delete();
    }

    static boolean esFoto(String n) {
        int p = n.lastIndexOf('.');
        return p > 0 && !n.startsWith(".") && TIPOS.contains(n.substring(p + 1).toLowerCase(Locale.ROOT));
    }

    /** Los álbumes de la cámara y de WhatsApp: lo que se borra en ellos se aparta también en OneDrive. */
    static boolean camaraOWhatsApp(String ruta) {
        String r = ruta.toLowerCase(Locale.ROOT) + "/";
        return r.startsWith("dcim/camera/") || r.contains("whatsapp");
    }

    /** Una ruta que viene de OneDrive o de una copia no puede salirse de la memoria de las fotos. */
    static boolean rutaBuena(String ruta) {
        if (ruta.isEmpty() || ruta.indexOf('\\') >= 0 || ruta.indexOf('\0') >= 0) return false;
        for (String p : ruta.split("/", -1)) if (p.isEmpty() || p.startsWith(".") || p.endsWith(" ")) return false;
        String m = ruta.toLowerCase(Locale.ROOT) + "/";
        return !m.startsWith("android/") || m.startsWith("android/media/");
    }

    /** Todas las carpetas con fotos o vídeos, con cuántos tienen. */
    Map<String, Integer> albumes() {
        Map<String, Integer> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        busca(raiz, "", 0, m);
        return m;
    }

    private void busca(File d, String ruta, int hondo, Map<String, Integer> m) {
        File[] l = d.listFiles();
        if (l == null || hondo > 9) return;
        int n = 0;
        for (File f : l) if (f.getName().equals(".nomedia")) return;
        for (File f : l) {
            String nombre = f.getName();
            if (nombre.startsWith(".")) continue;
            String r = ruta.isEmpty() ? nombre : ruta + "/" + nombre;
            if (f.isDirectory()) {
                if (r.equalsIgnoreCase("Android/data") || r.equalsIgnoreCase("Android/obb")) continue;
                busca(f, r, hondo + 1, m);
            } else if (esFoto(nombre)) n++;
        }
        if (n > 0 && rutaBuena(ruta)) m.put(ruta, n);
    }

    /** Las fotos de un álbum. Si la carpeta existe pero no se deja leer, falla: no es lo mismo que estar vacía. */
    List<File> fotos(String album) throws IOException {
        if (!raiz.isDirectory() || raiz.list() == null) throw new Fallo(0, true, "No puedo leer las fotos del móvil.");
        File d = new File(raiz, album);
        List<File> r = new ArrayList<>();
        if (!d.exists()) return r;
        File[] l = d.listFiles();
        if (l == null) throw new Fallo(0, false, "No puedo leer la carpeta " + album + ".");
        for (File f : l) if (esFoto(f.getName()) && f.isFile() && f.length() > 0) r.add(f);
        return r;
    }

    /** La ruta con las mayúsculas que tiene de verdad en el móvil. */
    String real(String clave) {
        String r = "";
        for (String p : clave.split("/")) {
            String[] l = new File(raiz, r).list();
            String n = p;
            if (l != null) for (String x : l) if (Motor.clave(x).equals(p)) n = x;
            r = r.isEmpty() ? n : r + "/" + n;
        }
        return r;
    }

    /** Varias descargas pueden crear la misma carpeta a la vez: lo que cuenta es que al final exista. */
    static boolean carpeta(File d) {
        return d.isDirectory() || d.mkdirs() || d.isDirectory();
    }

    private File propia(String sub) throws IOException {
        File p = new File(raiz, PROPIA), d = new File(p, sub);
        if (!carpeta(d)) throw new Fallo(0, true, "No puedo escribir en la memoria del móvil.");
        new File(p, ".nomedia").createNewFile();
        return d;
    }

    File temporal() throws IOException {
        return File.createTempFile("bajando", ".tmp", propia("tmp"));
    }

    /** Lo de la papelera lleva otra terminación: así ninguna galería lo toma por una foto. */
    static final String BORRADA = ".borrada";

    /** Hasta la versión 10 se guardaban con su nombre, y la Galería podía seguir enseñándolas. */
    void escondeBorradas() {
        for (Tirada t : papelera()) {
            File f = t.archivo;
            if (f.getName().endsWith(BORRADA)) continue;
            if (f.renameTo(new File(f.getPath() + BORRADA))) avisa(f);
        }
    }

    void limpia() {
        escondeBorradas();
        File[] l = new File(raiz, PROPIA + "/tmp").listFiles();
        if (l != null) for (File f : l) f.delete();
        for (Tirada t : papelera()) if (System.currentTimeMillis() - t.cuando > DIAS_30) quita(t);
    }

    void tira(File f, String album) throws IOException {
        File d = null;
        for (long t = System.currentTimeMillis(); d == null; t++) {
            File x = new File(propia("papelera"), Long.toString(t));
            if (x.mkdir()) d = x;
        }
        d = new File(d, album);
        d.mkdirs();
        mueve(f, new File(d, f.getName() + BORRADA));
        avisa(f);
    }

    List<Tirada> papelera() {
        List<Tirada> r = new ArrayList<>();
        File[] l = new File(raiz, PROPIA + "/papelera").listFiles();
        if (l != null) for (File d : l) {
            if (d.getName().matches("\\d{10,15}")) recoge(d, "", Long.parseLong(d.getName()), r);
        }
        Collections.sort(r, new Comparator<Tirada>() {
            @Override
            public int compare(Tirada a, Tirada b) {
                return Long.compare(b.cuando, a.cuando);
            }
        });
        return r;
    }

    private static void recoge(File d, String ruta, long cuando, List<Tirada> r) {
        File[] l = d.listFiles();
        if (l != null) for (File f : l) {
            String n = f.getName();
            if (n.endsWith(BORRADA) && f.isFile()) n = n.substring(0, n.length() - BORRADA.length());
            String x = ruta.isEmpty() ? n : ruta + "/" + n;
            if (f.isDirectory()) recoge(f, x, cuando, r);
            else {
                Tirada t = new Tirada();
                t.archivo = f;
                t.ruta = x;
                t.cuando = cuando;
                r.add(t);
            }
        }
    }

    void recupera(Tirada t) throws IOException {
        File f = libre(new File(raiz, t.ruta), " (recuperada)");
        File d = f.getParentFile();
        if (!carpeta(d)) throw new IOException("No puedo crear la carpeta.");
        mueve(t.archivo, f);
        avisa(f);
        quita(t);
    }

    void quita(Tirada t) {
        t.archivo.delete();
        File tope = new File(raiz, PROPIA + "/papelera");
        for (File d = t.archivo.getParentFile(); d != null && !d.equals(tope); d = d.getParentFile()) if (!d.delete()) break;
    }

    /** El mismo archivo si no existe; si existe, otro nombre que no esté cogido. */
    static File libre(File f, String extra) {
        String n = f.getName();
        int p = n.lastIndexOf('.');
        String a = p > 0 ? n.substring(0, p) : n, b = p > 0 ? n.substring(p) : "";
        for (int i = 1; f.exists(); i++) f = new File(f.getParentFile(), a + extra + (i == 1 ? "" : " " + i) + b);
        return f;
    }

    static void mueve(File de, File a) throws IOException {
        if (a.exists()) throw new Fallo(0, false, "Ya hay un archivo con el nombre " + a.getName() + ".");
        long fecha = de.lastModified();
        if (de.renameTo(a)) return;
        try (InputStream e = new FileInputStream(de); OutputStream s = new FileOutputStream(a)) {
            byte[] b = new byte[1 << 16];
            int n;
            while ((n = e.read(b)) > 0) s.write(b, 0, n);
        } catch (IOException x) {
            a.delete();
            throw x;
        }
        a.setLastModified(fecha);
        if (a.length() != de.length() || !de.delete()) {
            a.delete();
            throw new IOException("No se ha podido mover " + de.getName() + ".");
        }
    }
}
