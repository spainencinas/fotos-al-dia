package es.fotosaldia;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeSet;

/**
 * Cómo se llama en OneDrive la carpeta de cada álbum del móvil: solo el nombre del álbum, sin la ruta. Una vez puesto,
 * el nombre no cambia.
 */
final class Nombres {
    /** Ruta en el móvil → carpeta en OneDrive, dentro de la de este móvil. */
    final Map<String, String> todos = new LinkedHashMap<>();
    boolean cambiado;

    /** Lo que se añade en OneDrive al nombre de un álbum que ya no se sincroniza. */
    static final String SUELTO = " (no sincronizado)";

    /** Si esa carpeta, o alguna de las que la contienen, es de un álbum que ya no se sincroniza. */
    static boolean suelto(String ruta) {
        for (String p : ruta.split("/")) if (Motor.clave(p).endsWith(SUELTO)) return true;
        return false;
    }

    static String limpio(String carpeta) {
        return suelto(carpeta) && Motor.clave(carpeta).endsWith(SUELTO) ? carpeta.substring(0, carpeta.length() - SUELTO.length()) : carpeta;
    }

    private String deRuta(String album) {
        String k = Motor.clave(album);
        for (Map.Entry<String, String> e : todos.entrySet()) if (Motor.clave(e.getKey()).equals(k)) return e.getValue();
        return null;
    }

    String deCarpeta(String carpeta) {
        String k = Motor.clave(carpeta);
        for (Map.Entry<String, String> e : todos.entrySet()) if (Motor.clave(e.getValue()).equals(k)) return e.getKey();
        return null;
    }

    private void pon(String album, String carpeta) {
        todos.put(album, carpeta);
        cambiado = true;
    }

    /** Como carpeta, pero sin ponerle nombre si no lo tiene. */
    String busca(String album) {
        return deRuta(album);
    }

    void conoce(Collection<String> albumes) {
        // Siempre en el mismo orden, para que al reinstalar salgan los mismos nombres.
        TreeSet<String> l = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        l.addAll(albumes);
        for (String a : l) carpeta(a);
    }

    /** Carpeta de OneDrive de un álbum del móvil. Si otro álbum ya usa ese nombre, se añade de dónde es. */
    String carpeta(String album) {
        String c = deRuta(album);
        if (c != null) return c;
        String[] p = album.split("/");
        String n = p[p.length - 1];
        c = n.equalsIgnoreCase("Papelera") ? n + " (álbum)" : n;
        if (deCarpeta(c) != null && p.length > 1) c = n + " (" + p[p.length - 2] + ")";
        String b = c;
        for (int i = 2; deCarpeta(c) != null; i++) c = b + " " + i;
        pon(album, c);
        return c;
    }

    /** Álbum del móvil de una carpeta de OneDrive. Las que se crean allí van a DCIM, como las que crea la Galería. */
    String album(String carpeta) {
        String a = deCarpeta(carpeta);
        if (a != null) return a;
        a = "DCIM/" + carpeta;
        for (int i = 2; deRuta(a) != null; i++) a = "DCIM/" + carpeta + " " + i;
        pon(a, carpeta);
        return a;
    }
}
