package es.fotosaldia;

import java.io.File;
import java.io.IOException;
import java.util.List;

/** Fotos que el usuario ha mandado a otra carpeta desde el visor. Se hacen en segundo plano, una a una. */
final class Cola {
    static final class Orden {
        long n;
        boolean mover;       // Falso: copiar (solo desde el móvil).
        String album;        // Si la foto es del móvil, su álbum; si es de OneDrive, null.
        String nombre, id;   // Nombre del archivo, y su identificador si es de OneDrive.
        String destino, ruta; // Carpeta de OneDrive a la que va; sin destino, se crea la ruta.
        String nuevo;        // Nombre que tendrá allí, o null si conserva el suyo.
        String error;
    }

    interface Libreta {
        /** Las que faltan y no han dado error, por orden. */
        List<Orden> ordenes();

        void hecha(long n);

        void falla(long n, String error);

        /** Álbum y clave de la foto del móvil que corresponde a ese archivo de OneDrive, o null. */
        String[] porId(String id);
    }

    private final Graph nube;
    private final Movil movil;
    private final Motor.Estado estado;
    private final Libreta libreta;
    int hechas;
    Historial.Diario diario;

    Cola(Graph nube, Movil movil, Motor.Estado estado, Libreta libreta) {
        this.nube = nube;
        this.movil = movil;
        this.estado = estado;
        this.libreta = libreta;
    }

    /** Devuelve por qué se ha parado, o null si las ha mirado todas. */
    String procesa(Motor.Vista vista) {
        List<Orden> l = libreta.ordenes();
        int i = 0;
        for (Orden o : l) {
            vista.progreso("Moviendo fotos", i++, l.size());
            try {
                if (o.album == null) deNube(o);
                else deMovil(o);
                libreta.hecha(o.n);
                hechas++;
                if (diario != null) diario.apunta(Historial.MOVIDA, o.album == null ? "" : o.album, o.nombre,
                        (o.mover || o.album == null ? "Movida" : "Copiada") + (o.ruta == null ? " a otra carpeta" : " a «" + o.ruta + "»")
                        + (o.nuevo == null ? "" : " con el nombre «" + o.nuevo + "»"), 0);
            } catch (Fallo f) {
                if (f.grave) return f.getMessage();
                if (f.codigo == 429 || f.codigo >= 500) return "OneDrive no responde. Seguirá más tarde.";
                String e = f.codigo == 404 ? "La foto o la carpeta ya no está en OneDrive." : f.getMessage();
                libreta.falla(o.n, e);
                if (diario != null) diario.apunta(Historial.PROBLEMA, o.album == null ? "" : o.album, o.nombre, "No se ha podido mover: " + e, 0);
            } catch (IOException e) {
                return "No he podido hablar con OneDrive. ¿Hay internet?";
            }
        }
        return null;
    }

    private String destino(Orden o) throws IOException {
        return o.destino != null ? o.destino : nube.creaRuta(o.ruta).id;
    }

    private void deNube(Orden o) throws IOException {
        if (o.nuevo != null) nube.mueveComo(o.id, o.nuevo, destino(o));
        else nube.mueveLibre(o.id, o.nombre, destino(o));
        String[] a = libreta.porId(o.id);
        if (a == null) return;
        // También está en el móvil: ya no es de ese álbum, así que sale de la galería.
        Motor.Fila x = estado.filas(a[0]).get(a[1]);
        if (x != null) saca(movil.real(a[0]), a[1], x, x.nombre);
    }

    private void deMovil(Orden o) throws IOException {
        String ak = Motor.clave(o.album), k = Motor.clave(o.nombre);
        File f = new File(new File(movil.raiz, o.album), o.nombre);
        Motor.Fila x = estado.filas(ak).get(k);
        if (o.mover && x != null && (!f.exists() || igual(f, x))) {
            Graph.Item i = nube.vivo(x.id);
            if (i != null && !Motor.cambiaNube(i, x)) { // Ya está subida: basta con cambiarla de carpeta allí.
                if (o.nuevo != null) nube.mueveComo(i.id, o.nuevo, destino(o));
                else nube.mueveLibre(i.id, i.nombre, destino(o));
                saca(o.album, k, x, o.nombre);
                return;
            }
        }
        if (!f.exists()) throw new Fallo(0, false, "La foto ya no está en el móvil.");
        long tam = f.length(), fecha = f.lastModified();
        nube.subeLibre(f, o.nuevo != null ? o.nuevo : o.nombre, destino(o), estado);
        if (!o.mover) return;
        if (f.length() != tam || f.lastModified() != fecha)
            throw new Fallo(0, false, "La foto ha cambiado mientras se subía. Sigue en el móvil.");
        movil.tira(f, o.album);
        // Si quedaba otra versión en OneDrive, sin este recuerdo cuenta como nueva y no se borra.
        estado.quita(ak, k);
    }

    private static boolean igual(File f, Motor.Fila x) {
        return f.length() == x.tam && f.lastModified() == x.fecha;
    }

    /** Fuera de la galería (a la papelera del móvil), salvo que la hayan cambiado después. */
    private void saca(String album, String k, Motor.Fila x, String nombre) throws IOException {
        File f = new File(new File(movil.raiz, album), nombre);
        if (f.exists() && igual(f, x)) movil.tira(f, album);
        estado.quita(Motor.clave(album), k);
    }
}
