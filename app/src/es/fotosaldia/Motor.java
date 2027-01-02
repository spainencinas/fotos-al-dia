package es.fotosaldia;

import java.io.File;
import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Compara tres cosas: el móvil, OneDrive y cómo estaban los dos la última vez. De ahí sale qué es nuevo,
 * qué ha cambiado y qué se ha borrado. Nunca borra del todo: usa las papeleras de los dos lados.
 */
final class Motor {
    /** Cómo quedó una foto la última vez que los dos lados eran iguales. */
    static final class Fila {
        String nombre, id, hash, ctag;
        long tam, fecha, tamNube;
    }

    interface Estado extends Graph.Subidas {
        Set<String> albumes();

        Map<String, Fila> filas(String album);

        void guarda(String album, String clave, Fila f);

        void quita(String album, String clave);

        void olvida(String album);
    }

    interface Vista {
        void progreso(String album, int hechas, int total);
    }

    interface Eleccion {
        boolean elegido(String album);

        /** Falso si el usuario aún no ha dicho ni sí ni no. */
        boolean decidido(String album);

        /** Si lo que se borra en ese álbum del móvil pasa a la papelera de OneDrive. */
        boolean borra(String album);

        /** Carpeta de OneDrive de un álbum del móvil, y al revés. */
        String carpeta(String album);

        String album(String carpeta);

        /** Los elegidos a mano, existan o no todavía. */
        Set<String> aMano();
    }

    /** Borrados de golpe que esperan a que el usuario decida. */
    static final class Freno {
        String album;
        int faltanMovil, faltanNube;
    }

    /** Cuentas de un álbum al empezar a mirarlo, para que se vea por qué no coinciden los dos lados. */
    static final class Cuenta {
        int movil, nube, vacias, bajar, subir;
        long bytes; // Lo que ocupa lo que falta por bajar.
    }

    static final class Resultado {
        final Map<String, Cuenta> cuentas = new TreeMap<>();
        final AtomicInteger subidas = new AtomicInteger(), bajadas = new AtomicInteger();
        int borradasNube, borradasMovil;
        final List<String> problemas = Collections.synchronizedList(new ArrayList<String>());
        final List<Freno> frenos = new ArrayList<>();
        /** Álbumes con fotos que están en OneDrive y por los que aún no se ha preguntado. */
        final List<String> nuevos = new ArrayList<>();
        volatile String parada;
    }

    private static final class Carpeta {
        String ruta;
        Graph.Item item;
        List<Graph.Item> hijos;
    }

    private abstract class Tarea implements Runnable {
        final String que;

        Tarea(String que) {
            this.que = que;
        }

        abstract void haz() throws IOException;

        @Override
        public void run() {
            if (res.parada != null) return;
            try {
                haz();
            } catch (Fallo f) {
                if (f.grave) res.parada = f.getMessage();
                else if (f.codigo != 409 && f.codigo != 412 && f.codigo != 404) apunta(que + ": " + f.getMessage());
                // 409, 412 y 404: ha cambiado mientras tanto. Se mira otra vez en la próxima.
            } catch (IOException e) {
                apunta(que + ": no se ha podido copiar. Se intentará otra vez.");
            } catch (RuntimeException e) {
                apunta(que + ": error inesperado (" + e + ").");
            }
            vista.progreso(actual, hechas.incrementAndGet(), total);
        }
    }

    static final long RECIENTE = 15000;
    private static final long HUECO = 300L << 20;

    private final Graph nube;
    private final Movil movil;
    private final Estado estado;
    private final Vista vista;
    private final Resultado res = new Resultado();
    private final AtomicInteger hechas = new AtomicInteger();
    private volatile int total;
    private volatile String actual = "";
    long reciente = RECIENTE;

    /** No apartar nada en OneDrive, sea del álbum que sea. Así están los móviles de los niños. */
    boolean protegida = true;
    /** Adónde van las borradas. Sin ella, a la papelera de reciclaje de OneDrive y a la del móvil. */
    Papelera papelera;
    /** Carpeta de la raíz que no es un álbum: la papelera, si está dentro. */
    String aparte;
    /** Dónde se apunta cada movimiento, si se quiere. */
    Historial.Diario diario;
    /** Si lo que se quita en OneDrive sale también de la galería. */
    boolean borrados = true;
    /** Lo que el usuario ha contestado a un freno: álbum en minúsculas y cuántas aceptó borrar; -1, recuperarlas. */
    Map<String, Integer> respuestas = new HashMap<>();

    Motor(Graph nube, Movil movil, Estado estado, Vista vista) {
        this.nube = nube;
        this.movil = movil;
        this.estado = estado;
        this.vista = vista;
    }

    static String clave(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private void anota(int tipo, String nombre, String porque, long tam) {
        if (diario != null) diario.apunta(tipo, actual, nombre, porque, tam);
    }

    private void apunta(String s) {
        if (res.problemas.size() < 50) res.problemas.add(s);
        anota(Historial.PROBLEMA, s, null, 0);
    }

    Resultado sincroniza(String carpeta, Eleccion el) {
        try {
            vista.progreso("", 0, 0);
            movil.limpia();
            Graph.Item raiz = nube.carpeta(carpeta);
            if (raiz == null) {
                if (!estado.albumes().isEmpty()) throw new Fallo(0, true, "No encuentro la carpeta «" + carpeta
                        + "» en OneDrive. No he tocado nada. Si la has movido, elígela otra vez en Ajustes.");
                raiz = nube.creaRuta(carpeta);
            }
            Map<String, Carpeta> arbol = new TreeMap<>();
            recorre(raiz, "", arbol, 0);

            // Antes que nada, los nombres de los álbumes del móvil: así una carpeta de OneDrive que se llame igual es la suya.
            Set<String> delMovil = movil.albumes().keySet();
            for (Carpeta c : arbol.values()) if (c.ruta.indexOf('/') > 0 && !Nombres.suelto(c.ruta)) for (Graph.Item i : c.hijos)
                if (!i.carpeta && Movil.esFoto(i.nombre)) {
                    el.album(c.ruta); // Una carpeta dentro de otra, hecha por el usuario: conserva su sitio.
                    break;
                }
            Set<String> orden = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
            orden.addAll(el.aMano());
            for (String a : orden) el.carpeta(a);
            for (String a : delMovil) el.carpeta(a);

            Map<String, String> todos = new TreeMap<>();
            for (String a : estado.albumes()) todos.put(a, a);
            for (String a : el.aMano()) todos.put(clave(a), a);
            for (Carpeta c : arbol.values()) for (Graph.Item i : c.hijos)
                if (!i.carpeta && Movil.esFoto(i.nombre)) {
                    if (c.ruta.isEmpty() || Nombres.suelto(c.ruta)) break;
                    String a = el.album(c.ruta);
                    todos.put(clave(a), a);
                    if (Movil.rutaBuena(a) && !el.decidido(a)) res.nuevos.add(a);
                    break;
                }
            for (String a : delMovil) todos.put(clave(a), a);

            for (Map.Entry<String, String> e : todos.entrySet()) {
                String album = actual = e.getValue();
                if (!el.elegido(album)) {
                    // Ya no se sincroniza: se olvida, para que al volver a elegirlo no se borre nada.
                    // La carpeta que tenía en OneDrive se queda, con el aviso en el nombre.
                    if (el.decidido(album) && (delMovil.contains(album) || !estado.filas(e.getKey()).isEmpty())) try {
                        suelta(el.carpeta(album), arbol);
                    } catch (Fallo f) {
                        if (f.grave) throw f;
                        apunta(album + ": no se ha podido cambiar el nombre de su carpeta. Se intentará otra vez.");
                        continue;
                    }
                    estado.olvida(e.getKey());
                    continue;
                }
                if (!Movil.rutaBuena(album)) continue;
                try {
                    recoge(el.carpeta(album), arbol);
                    album(album, el.carpeta(album), raiz, arbol, !protegida && el.borra(album));
                } catch (Fallo f) {
                    if (f.grave) throw f;
                    apunta(album + ": " + f.getMessage());
                }
                if (res.parada != null) break;
            }
        } catch (Fallo f) {
            res.parada = f.getMessage();
        } catch (IOException e) {
            res.parada = "No he podido hablar con OneDrive. ¿Hay internet?";
        }
        return res;
    }

    private void recorre(Graph.Item i, String ruta, Map<String, Carpeta> arbol, int hondo) throws IOException {
        Carpeta c = new Carpeta();
        c.ruta = ruta;
        c.item = i;
        c.hijos = new ArrayList<>();
        for (Graph.Item h : nube.hijos(i.id)) if (h.unidad == null && !(ruta.isEmpty() && h.carpeta && h.nombre.equalsIgnoreCase(aparte))) c.hijos.add(h);
        arbol.put(clave(ruta), c);
        if (hondo < 9) for (Graph.Item h : c.hijos) {
            if (h.carpeta) recorre(h, ruta.isEmpty() ? h.nombre : ruta + "/" + h.nombre, arbol, hondo + 1);
        }
    }

    /** Marca la carpeta de un álbum que ya no se sincroniza. */
    private void suelta(String carpeta, Map<String, Carpeta> arbol) throws IOException {
        Carpeta c = arbol.get(clave(carpeta));
        if (c == null) return;
        String k = clave(carpeta) + "/";
        // Si dentro hay otro álbum, cambiarle el nombre lo descolocaría.
        for (Map.Entry<String, Carpeta> e : arbol.entrySet()) if (e.getKey().startsWith(k)) return;
        boolean fotos = false;
        for (Graph.Item i : c.hijos) fotos |= !i.carpeta && Movil.esFoto(i.nombre);
        if (!fotos) return;
        renombra(carpeta, carpeta + Nombres.SUELTO, arbol);
        anota(Historial.CARPETA, carpeta + Nombres.SUELTO, "El álbum ya no se sincroniza", 0);
    }

    /** Si el álbum se vuelve a sincronizar, su carpeta recupera el nombre. */
    private void recoge(String carpeta, Map<String, Carpeta> arbol) throws IOException {
        if (!arbol.containsKey(clave(carpeta + Nombres.SUELTO))) return;
        renombra(carpeta + Nombres.SUELTO, carpeta, arbol);
        anota(Historial.CARPETA, carpeta, "El álbum se vuelve a sincronizar", 0);
    }

    private void renombra(String de, String a, Map<String, Carpeta> arbol) throws IOException {
        Carpeta c = arbol.get(clave(de)), d = arbol.get(clave(a));
        int p = a.lastIndexOf('/');
        if (d == null) {
            nube.mueve(c.item.id, arbol.get(clave(p < 0 ? "" : a.substring(0, p))).item.id, a.substring(p + 1));
            arbol.remove(clave(de));
            c.ruta = a;
            arbol.put(clave(a), c);
            return;
        }
        // Ya hay una con ese nombre: las fotos pasan a ella.
        for (Graph.Item i : new ArrayList<>(c.hijos)) if (!i.carpeta) nube.mueveLibre(i.id, i.nombre, d.item.id);
        d.hijos = nube.hijos(d.item.id);
        if (nube.quitaVacia(c.item)) arbol.remove(clave(de));
        else c.hijos = nube.hijos(c.item.id);
    }

    private String idCarpeta(String album, Graph.Item raiz, Map<String, Carpeta> arbol) throws IOException {
        String ruta = "";
        Graph.Item i = raiz;
        for (String p : album.split("/")) {
            ruta = ruta.isEmpty() ? p : ruta + "/" + p;
            Carpeta c = arbol.get(clave(ruta));
            if (c == null) {
                c = new Carpeta();
                c.ruta = ruta;
                c.item = nube.crea(i.id, p);
                c.hijos = new ArrayList<>();
                arbol.put(clave(ruta), c);
            }
            i = c.item;
        }
        return i.id;
    }

    private void album(final String album, final String enNube, Graph.Item raiz, Map<String, Carpeta> arbol, boolean aNube) throws IOException {
        final String ak = clave(album);
        Map<String, File> l = new HashMap<>();
        Set<String> repetidas = new HashSet<>();
        for (File f : movil.fotos(album)) if (l.put(clave(f.getName()), f) != null) repetidas.add(clave(f.getName()));
        Map<String, Graph.Item> r = new HashMap<>();
        Carpeta c = arbol.get(clave(enNube));
        Cuenta q = new Cuenta();
        if (c != null) for (Graph.Item i : c.hijos) if (!i.carpeta && Movil.esFoto(i.nombre)) {
            if (i.tam > 0) r.put(clave(i.nombre), i);
            else q.vacias++; // Archivos de 0 bytes: no hay foto dentro que copiar.
        }
        Map<String, Fila> s = estado.filas(ak);

        Integer respuesta = respuestas.get(ak);
        int faltanMovil = 0, faltanNube = 0;
        for (String k : s.keySet()) {
            if (l.containsKey(k) == r.containsKey(k)) continue;
            if (l.containsKey(k)) faltanNube += borrados ? 1 : 0;
            else if (aNube) faltanMovil++;
        }
        int faltan = faltanMovil + faltanNube;
        boolean deGolpe = faltan > 10 && faltan * 5 > s.size() || faltan > 3 && faltan == s.size() || faltan > 100;
        boolean borrar = true;
        if (respuesta != null && respuesta < 0) {
            for (String k : new ArrayList<>(s.keySet())) if (l.containsKey(k) != r.containsKey(k)) {
                s.remove(k);
                estado.quita(ak, k); // Sin recuerdo de que estaba, cuenta como nueva y se copia al otro lado.
            }
        } else if (deGolpe && (respuesta == null || faltan > respuesta)) {
            borrar = false;
            Freno f = new Freno();
            f.album = album;
            f.faltanMovil = faltanMovil;
            f.faltanNube = faltanNube;
            res.frenos.add(f);
        }

        q.movil = l.size();
        q.nube = r.size() + q.vacias;
        for (Map.Entry<String, Graph.Item> e : r.entrySet()) if (!l.containsKey(e.getKey()) && !s.containsKey(e.getKey())) {
            q.bajar++;
            q.bytes += e.getValue().tam;
        }
        for (String k : l.keySet()) if (!r.containsKey(k) && !s.containsKey(k)) q.subir++;
        res.cuentas.put(album, q);

        List<Tarea> copias = new ArrayList<>(), quitas = new ArrayList<>();
        Set<String> todas = new TreeSet<>(l.keySet());
        todas.addAll(r.keySet());
        todas.addAll(s.keySet());
        String idc = c == null ? null : c.item.id;
        long ahora = System.currentTimeMillis();
        for (final String k : todas) {
            final File f = l.get(k);
            final Graph.Item i = r.get(k);
            final Fila x = s.get(k);
            if (repetidas.contains(k)) {
                apunta(album + "/" + f.getName() + ": hay dos archivos que solo cambian en mayúsculas.");
                continue;
            }
            if (f != null && Math.abs(ahora - f.lastModified()) < reciente && (x == null || x.fecha != f.lastModified()))
                continue; // Puede que se esté grabando todavía.
            if (f != null && i == null && idc == null) idc = idCarpeta(enNube, raiz, arbol);
            final String padre = idc;
            String que = album + "/" + (f != null ? f.getName() : i != null ? i.nombre : k);

            if (f == null && i == null) {
                estado.quita(ak, k);
            } else if (f != null && i != null) {
                if (x != null && f.length() == x.tam && f.lastModified() == x.fecha && !cambiaNube(i, x)) continue;
                copias.add(new Tarea(que) {
                    @Override
                    void haz() throws IOException {
                        dos(album, ak, k, f, i, x, padre);
                    }
                });
            } else if (f != null) {
                if (x == null || f.length() != x.tam || f.lastModified() != x.fecha) {
                    copias.add(new Tarea(que) {
                        @Override
                        void haz() throws IOException {
                            sube(ak, k, f, padre, null);
                        }
                    });
                } else if (borrar && borrados) {
                    quitas.add(new Tarea(que) {
                        @Override
                        void haz() throws IOException {
                            if (f.length() != x.tam || f.lastModified() != x.fecha) return;
                            Graph.Item otra = papelera == null ? null : nube.vivo(x.id);
                            // La lista de OneDrive puede ir con retraso: si la foto sigue en su carpeta, no falta.
                            if (otra != null && padre != null && padre.equals(otra.padre)) return;
                            if (papelera != null && (otra == null || cambiaNube(otra, x))) {
                                papelera.guarda(f, enNube); // Ya no está en OneDrive: se guarda la del móvil un año.
                                if (f.length() != x.tam || f.lastModified() != x.fecha) return;
                                if (!movil.borra(f)) throw new Fallo(0, false, "no se ha podido quitar del móvil.");
                            } else {
                                movil.tira(f, album); // Solo ha cambiado de carpeta en OneDrive.
                            }
                            estado.quita(ak, k);
                            res.borradasMovil++;
                            anota(Historial.QUITADA, x.nombre, otra == null ? "Se ha borrado en OneDrive" : "En OneDrive se ha cambiado de carpeta", x.tam);
                        }
                    });
                }
            } else {
                if (x == null || cambiaNube(i, x)) {
                    copias.add(new Tarea(que) {
                        @Override
                        void haz() throws IOException {
                            baja(album, ak, k, i, null);
                        }
                    });
                } else if (borrar && aNube) {
                    quitas.add(new Tarea(que) {
                        @Override
                        void haz() throws IOException {
                            if (new File(new File(movil.raiz, album), x.nombre).exists()) return;
                            if (papelera == null) nube.borra(i);
                            else papelera.aparta(i, enNube);
                            estado.quita(ak, k);
                            res.borradasNube++;
                            anota(Historial.PAPELERA, i.nombre, "Ya no estaba en el móvil", i.tam);
                        }
                    });
                }
            }
        }
        hechas.set(0);
        total = copias.size() + quitas.size();
        vista.progreso(album, 0, total);
        if (total == 0) return;
        // Lo que sale, primero y de uno en uno: es rápido, deja sitio y no espera a que acaben las descargas.
        for (Tarea t : quitas) t.run();
        ExecutorService p = Executors.newFixedThreadPool(3);
        for (Tarea t : copias) p.execute(t);
        p.shutdown();
        try {
            while (!p.awaitTermination(1, TimeUnit.HOURS)) ;
        } catch (InterruptedException e) {
            res.parada = "Parada.";
            p.shutdownNow();
        }
    }

    static boolean cambiaNube(Graph.Item i, Fila x) {
        if (i.tam != x.tamNube) return true;
        if (i.hash != null && x.hash != null) return !i.hash.equals(x.hash);
        return i.ctag != null && x.ctag != null && !i.ctag.equals(x.ctag);
    }

    /** Está en los dos lados y no consta que sean iguales. */
    private void dos(String album, String ak, String k, File f, Graph.Item i, Fila x, String padre) throws IOException {
        boolean iguales = f.length() == i.tam && (i.hash != null ? i.hash.equals(Hash.de(f))
                : x != null ? !cambiaNube(i, x) : Math.abs(f.lastModified() - i.fecha) < 3000);
        if (iguales) {
            apuntaFila(ak, k, f.getName(), f.length(), f.lastModified(), i);
            return;
        }
        boolean cm = x == null || f.length() != x.tam || f.lastModified() != x.fecha, cn = x == null || cambiaNube(i, x);
        if (cm && !cn) sube(ak, k, f, padre, i);
        else if (cn && !cm) baja(album, ak, k, i, f);
        else {
            // Distintas en los dos lados: se guardan las dos. La del móvil cambia de nombre y se sube también.
            File otra = Movil.libre(new File(f.getParentFile(), sinExt(f.getName()) + " (móvil)" + ext(f.getName())), "");
            Movil.mueve(f, otra);
            movil.avisa(f);
            movil.avisa(otra);
            baja(album, ak, k, i, null);
            sube(ak, clave(otra.getName()), otra, padre, null);
        }
    }

    static String ext(String n) {
        return n.substring(n.lastIndexOf('.'));
    }

    static String sinExt(String n) {
        return n.substring(0, n.lastIndexOf('.'));
    }

    private void sube(String ak, String k, File f, String padre, Graph.Item viejo) throws IOException {
        long tam = f.length(), fecha = f.lastModified();
        if (!f.exists() || tam == 0) return;
        Graph.Item i = nube.sube(f, f.getName(), padre, viejo, estado);
        if (i.hash == null) i.hash = Hash.de(f);
        apuntaFila(ak, k, f.getName(), tam, fecha, i);
        res.subidas.incrementAndGet();
        anota(Historial.SUBIDA, f.getName(), viejo == null ? null : "Había cambiado en el móvil", tam);
    }

    private void baja(String album, String ak, String k, Graph.Item i, File viejo) throws IOException {
        if (i.nombre.indexOf('/') >= 0 || i.nombre.indexOf('\0') >= 0) throw new Fallo(0, false, "Nombre no válido.");
        if (movil.raiz.getUsableSpace() < i.tam + HUECO) throw new Fallo(0, true, "Queda muy poco espacio en el móvil.");
        File t = movil.temporal();
        try {
            nube.baja(i, t);
            if (i.fecha > 0) t.setLastModified(i.fecha);
            File d = new File(movil.raiz, album), f = new File(d, viejo != null ? viejo.getName() : i.nombre);
            if (!Movil.carpeta(d)) throw new Fallo(0, false, "No puedo crear la carpeta en el móvil.");
            if (viejo != null) movil.tira(viejo, album);
            Movil.mueve(t, f);
            apuntaFila(ak, k, f.getName(), f.length(), f.lastModified(), i);
            movil.avisa(f);
            res.bajadas.incrementAndGet();
            anota(Historial.BAJADA, f.getName(), viejo == null ? null : "Había cambiado en OneDrive", i.tam);
        } finally {
            t.delete();
        }
    }

    private void apuntaFila(String ak, String k, String nombre, long tam, long fecha, Graph.Item i) {
        Fila x = new Fila();
        x.nombre = nombre;
        x.tam = tam;
        x.fecha = fecha;
        x.id = i.id;
        x.tamNube = i.tam;
        x.hash = i.hash;
        x.ctag = i.ctag;
        estado.guarda(ak, k, x);
    }
}
