package es.fotosaldia;

import java.text.NumberFormat;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

/** Lo que se guarda y se enseña de cada sincronización. */
final class Historial {
    static final int SUBIDA = 0, BAJADA = 1, QUITADA = 2, PAPELERA = 3, MOVIDA = 4, CARPETA = 5, CADUCADA = 6, PROBLEMA = 7, TIPOS = 8;
    /** Cuánto se guarda. */
    static final long TIEMPO = 90L * 24 * 3600 * 1000;
    static final int MAXIMO = 500;
    private static final Locale ES = new Locale("es", "ES");

    private static final String[] TITULOS = {"Subidas a OneDrive", "Bajadas al móvil", "Quitadas del móvil", "Pasadas a la papelera de OneDrive",
            "Movidas o copiadas desde el visor", "Álbumes con otro nombre en OneDrive", "Borradas de la papelera tras un año", "Avisos y fotos sin copiar"};
    private static final String[][] CORTOS = {{"subida", "subidas"}, {"bajada", "bajadas"}, {"quitada del móvil", "quitadas del móvil"},
            {"a la papelera de OneDrive", "a la papelera de OneDrive"}, {"movida o copiada", "movidas o copiadas"}, {"álbum renombrado", "álbumes renombrados"},
            {"caducada en la papelera", "caducadas en la papelera"}, {"aviso", "avisos"}};

    /** Quien quiera enterarse de cada movimiento en cuanto pasa. Lo llaman varios hilos a la vez. */
    interface Diario {
        void apunta(int tipo, String album, String nombre, String porque, long tam);
    }

    static final class Sesion {
        long id, inicio, fin;
        /** Cuántas comprobaciones seguidas sin nada nuevo resume. */
        int veces = 1;
        /** Por qué no ha terminado, o null. */
        String como;
        boolean cola;
        final int[] n = new int[TIPOS];

        int total() {
            int t = 0;
            for (int x : n) t += x;
            return t;
        }
    }

    static final class Movimiento {
        int tipo;
        String album, nombre, porque;
        long cuando, tam;
    }

    private Historial() {
    }

    /** Dos comprobaciones seguidas en las que no ha pasado nada se enseñan como una. */
    static boolean juntar(Sesion antes, Sesion esta) {
        return antes != null && antes.fin > 0 && antes.total() == 0 && esta.total() == 0 && antes.cola == esta.cola
                && (antes.como == null ? esta.como == null : antes.como.equals(esta.como));
    }

    static String titulo(int tipo) {
        return TITULOS[tipo];
    }

    static String numero(int n) {
        return NumberFormat.getInstance(ES).format(n);
    }

    static String resumen(Sesion s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < TIPOS; i++) if (s.n[i] > 0)
            b.append(b.length() == 0 ? "" : " · ").append(numero(s.n[i])).append(' ').append(CORTOS[i][s.n[i] == 1 ? 0 : 1]);
        return b.length() == 0 ? "Sin cambios" : b.toString();
    }

    static String estado(Sesion s, boolean enMarcha) {
        if (enMarcha) return "En marcha";
        if (s.fin == 0) return "Se cortó a medias";
        return s.como == null ? "Terminada" : "Sin terminar";
    }

    static String hora(long t) {
        return new SimpleDateFormat("HH:mm", ES).format(new Date(t));
    }

    static String dia(long t, long ahora) {
        Calendar a = Calendar.getInstance(), b = Calendar.getInstance();
        a.setTimeInMillis(t);
        b.setTimeInMillis(ahora);
        if (igual(a, b)) return "Hoy";
        b.add(Calendar.DAY_OF_YEAR, -1);
        if (igual(a, b)) return "Ayer";
        boolean mismo = a.get(Calendar.YEAR) == Calendar.getInstance().get(Calendar.YEAR);
        return new SimpleDateFormat(mismo ? "d 'de' MMMM" : "d 'de' MMMM 'de' yyyy", ES).format(new Date(t));
    }

    private static boolean igual(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static String cuando(Sesion s, long ahora) {
        return dia(s.inicio, ahora) + ", " + hora(s.inicio);
    }

    /** «5 comprobaciones seguidas, la última hoy a las 15:00», o null si es una sola. */
    static String seguidas(Sesion s, long ahora) {
        if (s.veces < 2) return null;
        return s.veces + " comprobaciones seguidas; la última, " + dia(s.fin, ahora).toLowerCase(ES) + " a las " + hora(s.fin);
    }

    static String duracion(long ms) {
        long s = Math.max(0, ms / 1000), m = s / 60, h = m / 60;
        if (h > 0) return h + " h " + m % 60 + " min";
        return m > 0 ? m + " min " + s % 60 + " s" : s < 1 ? "menos de 1 s" : s + " s";
    }
}
