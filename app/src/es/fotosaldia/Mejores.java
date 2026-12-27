package es.fotosaldia;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/** Elige las mejores fotos de un periodo: de cada momento la mejor, sin repetidas y repartidas en el tiempo. */
final class Mejores {
    static final class Candidata {
        String clave;
        long fecha, dibujo; // dibujo: huella visual; parecida en fotos parecidas.
        float calidad;      // De 0 a 1: nitidez, tamaño de la cara, si mira de frente y luz.
    }

    private static final long PAUSA = 4L * 3600 * 1000;

    private Mejores() {
    }

    static List<Candidata> elige(List<Candidata> todas, int n) {
        List<Candidata> l = new ArrayList<>(todas);
        Collections.sort(l, new Comparator<Candidata>() {
            @Override
            public int compare(Candidata a, Candidata b) {
                return Long.compare(a.fecha, b.fecha);
            }
        });
        List<List<Candidata>> momentos = new ArrayList<>();
        long antes = Long.MIN_VALUE;
        for (Candidata c : l) {
            if (momentos.isEmpty() || c.fecha - antes > PAUSA) momentos.add(new ArrayList<Candidata>());
            momentos.get(momentos.size() - 1).add(c);
            antes = c.fecha;
        }
        final Comparator<Candidata> porCalidad = new Comparator<Candidata>() {
            @Override
            public int compare(Candidata a, Candidata b) {
                return Float.compare(b.calidad, a.calidad);
            }
        };
        for (List<Candidata> m : momentos) Collections.sort(m, porCalidad);

        List<Candidata> r = new ArrayList<>();
        if (momentos.size() > n) {
            // Más momentos que fotos: se parte el periodo en n tramos y de cada uno sale el mejor momento.
            for (int i = 0; i < n; i++) {
                int a = (int) ((long) i * momentos.size() / n), b = (int) ((long) (i + 1) * momentos.size() / n);
                Candidata mejor = null;
                double puntos = -1;
                for (List<Candidata> m : momentos.subList(a, b)) {
                    Candidata c = m.get(0);
                    // Donde se hicieron muchas fotos suele haber pasado algo.
                    double p = c.calidad + 0.08 * Math.min(4, Math.log(m.size()) / Math.log(2));
                    if (p > puntos && !repetida(c, r)) {
                        puntos = p;
                        mejor = c;
                    }
                }
                if (mejor != null) r.add(mejor);
            }
        }
        // Si sobra sitio, por rondas: la siguiente mejor de cada momento, empezando por los que tienen más fotos.
        List<List<Candidata>> orden = new ArrayList<>(momentos);
        Collections.sort(orden, new Comparator<List<Candidata>>() {
            @Override
            public int compare(List<Candidata> a, List<Candidata> b) {
                return b.size() - a.size();
            }
        });
        boolean queda = true;
        for (int ronda = 0; r.size() < n && queda; ronda++) {
            queda = false;
            for (List<Candidata> m : orden) {
                if (ronda >= m.size()) continue;
                queda = true;
                Candidata c = m.get(ronda);
                if (r.size() < n && !r.contains(c) && !repetida(c, r)) r.add(c);
            }
        }
        Collections.sort(r, new Comparator<Candidata>() {
            @Override
            public int compare(Candidata a, Candidata b) {
                return Long.compare(a.fecha, b.fecha);
            }
        });
        return r;
    }

    private static boolean repetida(Candidata c, List<Candidata> r) {
        for (Candidata x : r)
            if (Math.abs(x.fecha - c.fecha) < 24L * 3600 * 1000 && Long.bitCount(x.dibujo ^ c.dibujo) <= 10 || x.dibujo == c.dibujo && x.fecha == c.fecha) return true;
        return false;
    }
}
