package es.fotosaldia;

import java.io.IOException;
import java.util.Map;

/** Si se cambia de nombre o de sitio en OneDrive la carpeta de este móvil, la encuentra siguiendo sus fotos. */
final class Rastro {
    private Rastro() {
    }

    /** Ruta actual de la carpeta de este móvil, o null si no se puede saber. */
    static String busca(Graph nube, Motor.Estado estado, Nombres nombres) throws IOException {
        for (String album : estado.albumes()) {
            String[] partes = nombres.carpeta(album).split("/");
            int n = 0;
            for (Map.Entry<String, Motor.Fila> e : estado.filas(album).entrySet()) {
                if (++n > 3) break;
                Graph.Item i = nube.ficha(e.getValue().id);
                for (int k = partes.length - 1; k >= 0 && i != null; k--) {
                    i = i.padre == null ? null : nube.ficha(i.padre);
                    if (i != null && !Motor.clave(i.nombre).equals(Motor.clave(partes[k]))) i = null; // Esa foto se ha movido sola.
                }
                if (i == null || i.padre == null) continue;
                Graph.Item movil = nube.ficha(i.padre);
                String ruta = "";
                boolean papelera = false;
                for (int k = 0; movil != null && movil.padre != null && k < 20; k++) {
                    papelera |= movil.nombre.equalsIgnoreCase("Papelera");
                    ruta = movil.nombre + (ruta.isEmpty() ? "" : "/" + ruta);
                    movil = nube.ficha(movil.padre);
                }
                if (movil != null && !papelera && ruta.indexOf('/') > 0) return ruta;
            }
        }
        return null;
    }

    /** Lleva la papelera al lado de la carpeta nueva, sin tocar las fotos que tiene dentro. */
    static void papelera(Graph nube, String de, String a) throws IOException {
        Graph.Item v = nube.carpeta(de);
        if (v == null || de.equalsIgnoreCase(a)) return;
        int p = a.lastIndexOf('/');
        Graph.Item sitio = nube.creaRuta(a.substring(0, p));
        if (nube.hijo(sitio.id, a.substring(p + 1)) != null) return; // Ya hay otra: se quedan las dos.
        nube.mueve(v.id, sitio.id, a.substring(p + 1));
        // Papelera y carpeta principal de antes, solo si se han quedado vacías.
        for (String r = de; r.lastIndexOf('/') > 0; ) {
            r = r.substring(0, r.lastIndexOf('/'));
            Graph.Item x = nube.carpeta(r);
            if (x == null || !nube.quitaVacia(x)) return;
        }
    }
}
