package es.fotosaldia;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Compara caras. Cada cara es una lista de 128 números que calcula el modelo dentro del móvil; cuanto más se parecen
 * dos caras, más cerca de 1 sale su comparación. En la duda no decide: pregunta.
 */
final class Reconocedor {
    /** Seguro que es esa persona. */
    static final float SEGURO = 0.52f;
    /** Puede que sea: se pregunta. */
    static final float QUIZA = 0.38f;
    /** Ventaja que tiene que sacar a la segunda persona que más se parece. Importa entre hermanos. */
    static final float VENTAJA = 0.08f;
    /** Para juntar en un mismo montón caras sin nombre. */
    static final float JUNTAS = 0.52f;
    static final int MUESTRAS = 40;

    static final class Respuesta {
        long persona;
        float parecido;
        boolean seguro;
    }

    private final Map<Long, List<float[]>> muestras = new HashMap<>();
    private final Map<Long, float[]> montones = new HashMap<>(); // Suma de las caras de cada montón.

    static float parecido(float[] a, float[] b) {
        float s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    static float[] normal(float[] a) {
        double s = 0;
        for (float x : a) s += x * x;
        float n = (float) Math.sqrt(s);
        float[] r = new float[a.length];
        if (n > 0) for (int i = 0; i < a.length; i++) r[i] = a[i] / n;
        return r;
    }

    void muestra(long persona, float[] v) {
        List<float[]> l = muestras.get(persona);
        if (l == null) muestras.put(persona, l = new ArrayList<>());
        if (l.size() < MUESTRAS) l.add(v);
    }

    /** Media de las tres muestras que más se parecen: una sola muestra equivocada no basta. */
    float parecido(long persona, float[] v) {
        List<float[]> l = muestras.get(persona);
        if (l == null) return -1;
        float a = -1, b = -1, c = -1;
        for (float[] m : l) {
            float p = parecido(m, v);
            if (p > a) {
                c = b;
                b = a;
                a = p;
            } else if (p > b) {
                c = b;
                b = p;
            } else if (p > c) c = p;
        }
        return l.size() == 1 ? a : l.size() == 2 ? (a + b) / 2 : (a + b + c) / 3;
    }

    /** La persona que más se parece, o null si ninguna se parece bastante. */
    Respuesta quien(float[] v) {
        Respuesta r = new Respuesta();
        r.parecido = -1;
        float segunda = -1;
        for (Long p : muestras.keySet()) {
            float x = parecido(p, v);
            if (x > r.parecido) {
                segunda = r.parecido;
                r.parecido = x;
                r.persona = p;
            } else if (x > segunda) segunda = x;
        }
        if (r.parecido < QUIZA) return null;
        r.seguro = r.parecido >= SEGURO && r.parecido - segunda >= VENTAJA;
        return r;
    }

    void enMonton(long monton, float[] v) {
        float[] s = montones.get(monton);
        if (s == null) montones.put(monton, s = new float[v.length]);
        for (int i = 0; i < v.length; i++) s[i] += v[i];
    }

    float[] centro(long monton) {
        float[] s = montones.get(monton);
        return s == null ? null : normal(s);
    }

    /** El montón de caras sin nombre al que se parece, o 0 si es una cara nueva. */
    long monton(float[] v) {
        long r = 0;
        float mejor = JUNTAS;
        for (Map.Entry<Long, float[]> e : montones.entrySet()) {
            float[] s = e.getValue();
            float n = 0, p = 0;
            for (int i = 0; i < v.length; i++) {
                n += s[i] * s[i];
                p += s[i] * v[i];
            }
            p /= (float) Math.sqrt(n);
            if (p > mejor) {
                mejor = p;
                r = e.getKey();
            }
        }
        return r;
    }

    void sinMonton(long monton) {
        montones.remove(monton);
    }
}
