package es.fotosaldia;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Recorre las fotos de OneDrive y busca caras. Baja solo la miniatura grande de cada una, la mira en memoria y la
 * tira. Las fotos ya vistas no se repiten, así que si se corta sigue donde iba.
 */
final class Escaner {
    private static final AtomicBoolean OCUPADO = new AtomicBoolean();
    static volatile boolean parar;
    static final AtomicInteger miradas = new AtomicInteger();
    static volatile String donde = "";

    private final Context c;
    private final Graph g;
    private final Graph.Control control;
    private final Indice indice;
    private final Caras caras;
    private final String papelera;
    private final long vuelta = System.currentTimeMillis();
    private final Set<String> vistas = new HashSet<>();
    private final ExecutorService hilos = Executors.newFixedThreadPool(3);
    private final Semaphore sitio = new Semaphore(12);
    private volatile IOException fallo;
    private final AtomicInteger sin = new AtomicInteger();

    static boolean enMarcha() {
        return OCUPADO.get();
    }

    /** Falso si queda trabajo. */
    static boolean haz(final Context c, final boolean cualquierRed) {
        final Datos d = new Datos(c);
        if (!d.opcion("caras") || d.opcion("ninos") || !d.conSesion()) return true;
        if (!OCUPADO.compareAndSet(false, true)) return false;
        if (!Turno.entra(android.os.SystemClock.elapsedRealtime())) { // Se está actualizando la app.
            OCUPADO.set(false);
            return false;
        }
        String error = null;
        try {
            parar = false;
            miradas.set(0);
            donde = "";
            final String red = d.red();
            Graph.Control k = new Graph.Control() {
                private long mirado;
                private boolean vale = true;

                @Override
                public synchronized boolean seguir() {
                    long t = System.currentTimeMillis();
                    if (t - mirado > 3000) {
                        mirado = t;
                        vale = cualquierRed ? !d.itinerando() : Sincro.redVale(c, red);
                    }
                    return vale && !parar;
                }
            };
            new Escaner(c, Sincro.nube(d, k), k, d).todo(d);
        } catch (IOException e) {
            error = e instanceof Fallo ? e.getMessage() : e.getMessage() != null && e.getMessage().startsWith("Este móvil") ? e.getMessage()
                    : "No he podido hablar con OneDrive. Seguirá más tarde.";
        } catch (RuntimeException e) {
            error = "Error inesperado: " + e;
        } finally {
            d.e.edit().putString("caras_error", error).putLong("caras_ultima", System.currentTimeMillis()).apply();
            Turno.sale();
            OCUPADO.set(false);
        }
        return error == null;
    }

    private Escaner(Context c, Graph g, Graph.Control k, Datos d) throws IOException {
        control = k;
        this.c = c;
        this.g = g;
        indice = Indice.de(c);
        papelera = ((d.compartida() ? "" : d.base()) + "/Papelera").toLowerCase(Locale.ROOT);
        caras = Caras.de(c);
    }

    private void todo(Datos d) throws IOException {
        try {
            boolean alguna = false;
            // Primero la de este móvil, que es pequeña y tiene lo último; después, el archivo.
            for (String r : new String[]{d.carpeta(), d.archivo()}) {
                if (r.isEmpty() && !(d.compartida() && !alguna)) continue;
                Graph.Item i = g.carpeta(r);
                if (i == null) {
                    if (r.equals(d.archivo())) throw new Fallo(0, false, "No encuentro la carpeta «" + r + "» en OneDrive.");
                    continue;
                }
                alguna = true;
                List<Pendiente> l = new ArrayList<>();
                donde = "Mirando qué fotos hay…";
                carpeta(i, r, 0, l);
                mira(l);
            }
            hilos.shutdown();
            while (!hilos.awaitTermination(1, TimeUnit.SECONDS)) if (fallo != null) break;
            if (fallo != null) throw fallo;
            if (alguna) indice.acaba(vuelta);
        } catch (InterruptedException e) {
            throw new Fallo(-1, true, "Parada.");
        } finally {
            hilos.shutdownNow();
            try {
                hilos.awaitTermination(20, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
    }

    private static final class Pendiente {
        Graph.Item i;
        String ruta;
        long fecha;
    }

    /** De la más reciente a la más antigua. */
    private void mira(List<Pendiente> l) throws IOException, InterruptedException {
        Collections.sort(l, new Comparator<Pendiente>() {
            @Override
            public int compare(Pendiente a, Pendiente b) {
                return Long.compare(b.fecha, a.fecha);
            }
        });
        int n = 0;
        for (final Pendiente p : l) {
            if (fallo != null) throw fallo;
            sigue();
            donde = "Quedan " + (l.size() - n++) + " · " + p.ruta;
            sitio.acquire();
            hilos.execute(new Runnable() {
                @Override
                public void run() {
                    try {
                        if (fallo == null) foto(p.i, p.ruta);
                    } finally {
                        sitio.release();
                    }
                }
            });
        }
    }

    private void sigue() throws Fallo {
        if (!control.seguir()) throw new Fallo(-1, true, "Parada. Seguirá donde iba.");
    }

    private void carpeta(Graph.Item d, String ruta, int hondo, List<Pendiente> l) throws IOException, InterruptedException {
        if ((ruta + "/").toLowerCase(Locale.ROOT).startsWith(papelera + "/") || !vistas.add(d.id) || hondo > 12) return;
        String sig = null;
        do {
            Graph.Pagina p = g.pagina(d, sig);
            for (Graph.Item i : p.items) {
                if (fallo != null) throw fallo;
                if (i.unidad != null) continue; // Compartida por otra persona: no se analiza.
                if (i.carpeta) {
                    carpeta(i, ruta + "/" + i.nombre, hondo + 1, l);
                    continue;
                }
                if (!Movil.esFoto(i.nombre) || i.media == null || esVideo(i.nombre) || indice.vista(i, ruta, vuelta)) continue;
                Pendiente x = new Pendiente();
                x.i = i;
                x.ruta = ruta;
                x.fecha = i.hecha > 0 ? i.hecha : i.fecha;
                i.mini = null;
                l.add(x);
            }
            sig = p.sig;
        } while (sig != null);
    }

    static boolean esVideo(String n) {
        return n.toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mov|3gp|mkv|webm|m4v|avi)");
    }

    private void foto(Graph.Item i, String ruta) {
        try {
            byte[] b = null;
            for (int v = 0; b == null; v++) try {
                b = g.imagen(i.media);
            } catch (Fallo f) {
                if (f.grave) throw f;
                if (f.codigo == 401 || f.codigo == 403 || f.codigo == 404) g.miniatura(i); // La dirección ha caducado.
                if (i.media == null || v >= 2) throw f;
            }
            Bitmap m = BitmapFactory.decodeByteArray(b, 0, b.length);
            if (m == null) return;
            if (m.getConfig() != Bitmap.Config.ARGB_8888) m = m.copy(Bitmap.Config.ARGB_8888, false);
            indice.guarda(i, ruta, vuelta, caras.mira(m));
            m.recycle();
            miradas.incrementAndGet();
            sin.set(0);
        } catch (Fallo f) {
            if (f.grave) fallo = f;
            else if (sin.incrementAndGet() > 30) fallo = f; // Una suelta se salta; muchas seguidas es que algo pasa.
        } catch (IOException e) {
            if (sin.incrementAndGet() > 5) fallo = e;
        } catch (RuntimeException | OutOfMemoryError e) {
            if (sin.incrementAndGet() > 30) fallo = new IOException(e);
        }
    }
}
