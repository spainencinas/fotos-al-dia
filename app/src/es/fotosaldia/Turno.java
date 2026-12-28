package es.fotosaldia;

/** O se trabaja con las fotos, o se actualiza la app; nunca las dos cosas a la vez. */
final class Turno {
    private static final long TOPE = 10 * 60 * 1000;
    private static int trabajos;
    private static long hasta; // Hasta cuándo está reservado para actualizar. Caduca, por si la instalación se queda a medias.

    private Turno() {
    }

    /** Empieza una sincronización o una búsqueda de caras. Falso si se está actualizando. */
    static synchronized boolean entra(long ahora) {
        if (ahora < hasta) return false;
        trabajos++;
        return true;
    }

    static synchronized void sale() {
        if (trabajos > 0) trabajos--;
    }

    /** Pide el turno para actualizar. Falso si hay algo en marcha. */
    static synchronized boolean reserva(long ahora) {
        if (trabajos > 0) return false;
        hasta = ahora + TOPE;
        return true;
    }

    static synchronized void libera() {
        hasta = 0;
    }
}
