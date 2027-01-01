package es.fotosaldia;

import java.io.File;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Papelera de este móvil en OneDrive: las mismas carpetas que en el móvil. Guarda las fotos un año. */
final class Papelera {
    interface Fechas {
        /** Cuándo llegó cada archivo, por su identificador. */
        Map<String, Long> fechas();

        void fecha(String id, long cuando);

        void sinFecha(String id);
    }

    static final long UN_ANO = 366L * 24 * 3600 * 1000;

    private final Graph nube;
    private final Graph.Subidas subidas;
    private final Fechas fechas;
    private final Map<String, String> carpetas = new HashMap<>();
    final String ruta;
    Historial.Diario diario;

    Papelera(Graph nube, Graph.Subidas subidas, Fechas fechas, String ruta) {
        this.nube = nube;
        this.subidas = subidas;
        this.fechas = fechas;
        this.ruta = ruta;
    }

    private String carpeta(String album) throws IOException {
        String id = carpetas.get(album);
        if (id == null) carpetas.put(album, id = nube.creaRuta(ruta + "/" + album).id);
        return id;
    }

    /** Borrada en el móvil: en OneDrive pasa a la papelera. */
    void aparta(Graph.Item i, String album) throws IOException {
        nube.mueveLibre(i.id, i.nombre, carpeta(album));
        fechas.fecha(i.id, System.currentTimeMillis());
    }

    /** Borrada en OneDrive: se guarda la que quedaba en el móvil. */
    void guarda(File f, String album) throws IOException {
        fechas.fecha(nube.subeLibre(f, f.getName(), carpeta(album), subidas).id, System.currentTimeMillis());
    }

    /** Quita las que llevan más de un año. Las que no sabe de cuándo son, empiezan a contar hoy. */
    int caduca(long ahora) throws IOException {
        Graph.Item r = nube.carpeta(ruta);
        if (r == null) return 0;
        Map<String, Long> m = fechas.fechas();
        Set<String> vistas = new HashSet<>();
        int n = recorre(r.id, m, vistas, ahora, 0);
        for (String id : m.keySet()) if (!vistas.contains(id)) fechas.sinFecha(id);
        return n;
    }

    private int recorre(String id, Map<String, Long> m, Set<String> vistas, long ahora, int hondo) throws IOException {
        List<Graph.Item> l = nube.hijos(id);
        int n = 0;
        for (Graph.Item i : l) {
            if (i.carpeta) {
                if (hondo < 12) n += recorre(i.id, m, vistas, ahora, hondo + 1);
                continue;
            }
            Long t = m.get(i.id);
            if (t == null) fechas.fecha(i.id, ahora);
            else if (ahora - t > UN_ANO) {
                if (nube.borraCaducada(i, id)) {
                    n++;
                    if (diario != null) diario.apunta(Historial.CADUCADA, "", i.nombre, "Llevaba más de un año en la papelera", i.tam);
                }
                continue;
            }
            vistas.add(i.id);
        }
        return n;
    }
}
