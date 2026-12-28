package es.fotosaldia;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Hasta la versión 5, OneDrive repetía la ruta del móvil (DCIM/Camera…). Esto pasa esas fotos a una carpeta por álbum.
 * Se cambian de sitio dentro de OneDrive, sin bajarlas ni subirlas. Si se corta, la próxima vez sigue donde iba.
 */
final class Mudanza {
    private static final Set<String> VIEJAS = new HashSet<>(Arrays.asList("dcim", "pictures", "movies", "android", "download", "whatsapp"));

    private final Graph nube;
    private final Nombres nombres;
    private final Set<String> conocidos = new HashSet<>();
    private final Motor.Vista vista;
    private String raiz;
    private int hechas;

    /** conocidos: los álbumes del móvil y los que ya se sincronizaban. */
    Mudanza(Graph nube, Nombres nombres, Set<String> conocidos, Motor.Vista vista) {
        this.nube = nube;
        this.nombres = nombres;
        this.vista = vista;
        for (String a : conocidos) this.conocidos.add(Motor.clave(a));
    }

    /** Devuelve cuántas carpetas o fotos sueltas ha movido. */
    int haz(String carpeta) throws IOException {
        Graph.Item r = nube.carpeta(carpeta);
        if (r == null) return 0;
        raiz = r.id;
        hechas = 0;
        for (Graph.Item i : nube.hijos(raiz)) if (i.carpeta && i.unidad == null) entra(i, i.nombre, 0);
        return hechas;
    }

    /** Si queda alguna carpeta de las de antes con otras dentro (DCIM/Camera…). */
    static boolean haceFalta(Graph nube, String carpeta) throws IOException {
        Graph.Item r = nube.carpeta(carpeta);
        if (r == null) return false;
        for (Graph.Item i : nube.hijos(r.id)) if (i.carpeta && i.unidad == null && vieja(i.nombre))
            for (Graph.Item j : nube.hijos(i.id)) if (j.carpeta) return true;
        return false;
    }

    private static boolean vieja(String ruta) {
        return VIEJAS.contains(ruta.split("/")[0].toLowerCase(Locale.ROOT));
    }

    /** De dentro afuera: primero las subcarpetas. Verdadero si la carpeta ya no está. */
    private boolean entra(Graph.Item d, String ruta, int hondo) throws IOException {
        if (hondo > 12) return false;
        List<Graph.Item> archivos = new ArrayList<>();
        boolean fotos = false, dentro = false;
        for (Graph.Item i : nube.hijos(d.id)) {
            if (i.carpeta) {
                if (i.unidad != null || !entra(i, ruta + "/" + i.nombre, hondo + 1)) dentro = true;
            } else {
                archivos.add(i);
                fotos |= Movil.esFoto(i.nombre);
            }
        }
        if (fotos && ruta.indexOf('/') > 0 && (vieja(ruta) || conocidos.contains(Motor.clave(ruta)))) {
            vista.progreso("Ordenando OneDrive", hechas, 0);
            String n = nombres.carpeta(ruta);
            if (!dentro && nube.hijo(raiz, n) == null) try {
                nube.mueve(d.id, raiz, n); // La carpeta entera, de una vez.
                hechas++;
                return true;
            } catch (Fallo f) {
                if (f.codigo != 409) throw f;
            }
            String a = nube.crea(raiz, n).id;
            if (!a.equals(d.id)) for (Graph.Item i : archivos) {
                nube.mueveLibre(i.id, i.nombre, a);
                hechas++;
                vista.progreso("Ordenando OneDrive", hechas, 0);
            }
            archivos.clear();
        }
        // Las carpetas viejas que se han quedado sin nada dentro sobran.
        return archivos.isEmpty() && !dentro && vieja(ruta) && nube.quitaVacia(d);
    }
}
