package es.fotosaldia;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Lanza el motor (solo uno a la vez), guarda el resultado y programa las veces siguientes. */
final class Sincro {
    private static final AtomicBoolean OCUPADO = new AtomicBoolean();
    static volatile boolean parar;
    static volatile String album = "";
    static volatile int hechas, total;
    /** La que está en marcha, en el historial. 0 si no hay ninguna. */
    static volatile long sesion;

    private Sincro() {
    }

    static boolean enMarcha() {
        return OCUPADO.get();
    }

    static boolean permiso() {
        return Environment.isExternalStorageManager();
    }

    static boolean listo(Datos d) {
        return permiso() && !d.opcion("soloVer") && d.conSesion() && d.conCarpeta() && !d.aMano().isEmpty();
    }

    static Movil movil(Context c) {
        final Context a = c.getApplicationContext();
        return new Movil(Environment.getExternalStorageDirectory()) {
            @Override
            void avisa(File f) {
                Galeria.avisa(a, f);
            }

            @Override
            boolean borra(File f) {
                return Galeria.borra(a, f);
            }
        };
    }

    static Graph nube(Datos d) {
        return nube(d, new Graph.Control() {
            @Override
            public boolean seguir() {
                return true;
            }
        });
    }

    /** Ya dentro de la carpeta compartida, si este móvil usa una. */
    static Graph nube(Datos d, Graph.Control c) {
        Graph g = new Graph(Graph.BASE, new Acceso(d), c);
        return d.compartida() ? g.comparte(d.unidadCompartida(), d.idCompartida()) : g;
    }

    /** El OneDrive de la cuenta con la que se ha entrado, haya o no carpeta compartida. */
    static Graph propia(Datos d) {
        return new Graph(Graph.BASE, new Acceso(d), new Graph.Control() {
            @Override
            public boolean seguir() {
                return true;
            }
        });
    }

    /** Si la conexión de ahora es de las que el usuario permite. */
    static boolean redVale(Context c, String red) {
        if (new Datos(c).itinerando()) return false;
        ConnectivityManager m = c.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork());
        if (n == null) return false;
        if (red.equals("ambas")) return n.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        boolean w = n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || n.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
        return red.equals("wifi") ? w : !w && n.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR);
    }

    /** Hace una sincronización entera, o solo los cambios de carpeta, en este hilo. Falso si queda algo por hacer. */
    static boolean haz(final Context c, final boolean cualquierRed, boolean soloCola) {
        final Datos d = new Datos(c);
        if (!permiso() || d.opcion("soloVer") || !d.conSesion() || !d.conCarpeta() || !soloCola && !listo(d) && !porSoltar(c, d)) return true;
        if (!OCUPADO.compareAndSet(false, true)) return false;
        if (!Turno.entra(android.os.SystemClock.elapsedRealtime())) { // Se está actualizando la app.
            OCUPADO.set(false);
            return false;
        }
        final Memoria mem = Memoria.de(c);
        String como = "Se ha cortado por un error.";
        try {
            parar = false;
            album = "";
            hechas = total = 0;
            final String red = d.red();
            Graph g = nube(d, new Graph.Control() {
                private long mirado;
                private boolean vale = true;

                @Override
                public synchronized boolean seguir() {
                    if (parar) return false;
                    long t = System.currentTimeMillis();
                    if (t - mirado > 3000) {
                        mirado = t;
                        vale = cualquierRed ? !d.itinerando() : redVale(c, red);
                    }
                    return vale;
                }
            });
            Motor.Vista v = new Motor.Vista() {
                @Override
                public void progreso(String a, int h, int t) {
                    album = a;
                    hechas = h;
                    total = t;
                }
            };
            try {
                if (!soloCola || !mem.ordenes().isEmpty()) sesion = mem.empieza(soloCola);
            } catch (RuntimeException e) {
                sesion = 0; // Sin sitio para el historial se sincroniza igual.
            }
            final long esta = sesion;
            Historial.Diario diario = new Historial.Diario() {
                @Override
                public void apunta(int tipo, String album, String nombre, String porque, long tam) {
                    try {
                        if (esta > 0) mem.movimiento(esta, tipo, album, nombre, porque, tam);
                    } catch (RuntimeException e) {
                        // El historial es solo para mirar: si no se puede escribir, la foto ya está copiada igual.
                    }
                }
            };
            Movil movil = movil(c);
            String parada;
            try {
                Cola q = new Cola(g, movil, mem, mem);
                q.diario = diario;
                parada = q.procesa(v);
            } catch (RuntimeException e) {
                parada = "Error inesperado: " + e;
            }
            if (soloCola) {
                como = parada;
                return parada == null;
            }
            Motor.Resultado r;
            if (parada != null) {
                r = new Motor.Resultado();
                r.parada = parada;
            } else try {
                if (!d.compartida()) sigue(d, g, mem);
                Papelera p = new Papelera(g, mem, mem, d.papelera());
                p.diario = diario;
                Motor m = new Motor(g, movil, mem, v);
                m.diario = diario;
                m.papelera = p;
                if (d.compartida()) m.aparte = d.papelera();
                m.borrados = d.opcion("borrados");
                m.protegida = d.opcion("ninos");
                m.respuestas = respuestas(d);
                if (!d.compartida()) ordena(d, g, movil, mem, v);
                try {
                    r = m.sincroniza(d.carpeta(), d);
                } finally {
                    d.guardaNombres();
                }
                if (r.parada == null) {
                    try {
                        g.creaRuta(d.papelera()); // Siempre está, aunque no tenga nada.
                    } catch (IOException e) {
                        // Se crea en la próxima, o al borrar la primera foto.
                    }
                    nuevos(c, r.nuevos, true);
                    d.e.edit().putInt("fantasmas", Galeria.limpia(c, movil.raiz)).apply();
                    long hoy = System.currentTimeMillis();
                    if (!m.protegida && hoy - d.e.getLong("caducada", 0) > 24L * 3600 * 1000) {
                        album = "Papelera";
                        total = 0;
                        try {
                            p.caduca(hoy);
                            d.e.edit().putLong("caducada", hoy).apply();
                        } catch (IOException e) {
                            // Se mira otra vez en la próxima.
                        }
                    }
                }
            } catch (IOException e) { // Solo puede venir de ordenar; no se sincroniza hasta que acabe.
                r = new Motor.Resultado();
                r.parada = e instanceof Fallo ? "Al ordenar las carpetas de OneDrive: " + e.getMessage() : "No he podido hablar con OneDrive. ¿Hay internet?";
            } catch (RuntimeException e) {
                r = new Motor.Resultado();
                r.parada = "Error inesperado: " + e;
            }
            if (r.borradasMovil > 0) Galeria.cambiada(c);
            guarda(d, r);
            como = r.parada;
            if (como == null && !r.frenos.isEmpty()) como = "Muchas fotos borradas de golpe. Falta que decidas qué hacer, en Inicio.";
            return r.parada == null;
        } finally {
            try {
                if (sesion > 0) mem.termina(sesion, como);
            } catch (RuntimeException e) {
                // Saldrá como cortada a medias.
            }
            sesion = 0;
            Turno.sale();
            OCUPADO.set(false);
        }
    }

    /** Si han cambiado el nombre de la carpeta en OneDrive, la app usa el nuevo, sin volver a subir nada. */
    private static void sigue(Datos d, Graph g, Memoria mem) throws IOException {
        if (mem.albumes().isEmpty() || g.carpeta(d.carpeta()) != null) return;
        String r = Rastro.busca(g, mem, d.nombres());
        if (r == null) return;
        String base = r.substring(0, r.lastIndexOf('/')), movil = r.substring(r.lastIndexOf('/') + 1), antes = d.papelera();
        if (!Datos.baseBuena(base) || !Datos.nombreBueno(movil)) return;
        d.p.edit().putString("base", base).putString("movil", movil).commit();
        d.e.edit().putString("puesta", r).commit();
        Rastro.papelera(g, antes, d.papelera());
    }

    /** Una vez por carpeta: pasa lo que subieron las versiones 1 a 5 a una carpeta por álbum. */
    private static void ordena(Datos d, Graph g, Movil movil, Memoria mem, Motor.Vista v) throws IOException {
        // No basta con haberlo hecho una vez: otra versión de la app puede haber vuelto a subir con las rutas de antes.
        if (d.carpeta().equals(d.e.getString("ordenada", "")) && !Mudanza.haceFalta(g, d.carpeta())
                && !Mudanza.haceFalta(g, d.papelera())) return;
        Nombres n = d.nombres();
        java.util.Set<String> suyos = movil.albumes().keySet(), todos = new java.util.HashSet<>(suyos);
        n.conoce(d.aMano());
        n.conoce(suyos);
        d.guardaNombres(); // Antes de mover nada, para que al seguir otro día los nombres sean los mismos.
        todos.addAll(d.aMano());
        todos.addAll(mem.albumes());
        try {
            Mudanza m = new Mudanza(g, n, todos, v);
            m.haz(d.carpeta());
            m.haz(d.papelera());
        } finally {
            d.guardaNombres();
        }
        d.e.edit().putString("ordenada", d.carpeta()).commit();
    }

    // --- Álbumes nuevos ---

    /** Los que tienen fotos y por los que aún no se ha dicho ni sí ni no. Avisa de los que no se había avisado. */
    static synchronized List<String> nuevos(Context c, List<String> deNube, boolean avisar) {
        Datos d = new Datos(c);
        if (!listo(d)) return new ArrayList<>();
        if (deNube != null) d.e.edit().putString("nube_nuevos", new JSONArray(deNube).toString()).apply();
        else deNube = lista(d, "nube_nuevos");
        Map<String, String> m = new TreeMap<>();
        for (String a : deNube) if (!d.decidido(a) && !d.oculto(a)) m.put(Motor.clave(a), a);
        for (String a : albumes(c).keySet()) if (!d.decidido(a) && !d.oculto(a)) m.put(Motor.clave(a), a);
        List<String> l = new ArrayList<>(m.values()), antes = lista(d, "avisados"), sin = new ArrayList<>(l);
        sin.removeAll(antes);
        d.e.edit().putString("nuevos", new JSONArray(l).toString()).putString("avisados", new JSONArray(l).toString()).apply();
        NotificationManager n = c.getSystemService(NotificationManager.class);
        if (l.isEmpty()) n.cancel(2);
        else if (avisar && !sin.isEmpty() && !d.opcion("ninos")) {
            n.createNotificationChannel(new NotificationChannel("albumes", "Álbumes nuevos", NotificationManager.IMPORTANCE_DEFAULT));
            StringBuilder t = new StringBuilder();
            for (String a : l) t.append(t.length() == 0 ? "" : ", ").append(a.substring(a.lastIndexOf('/') + 1));
            PendingIntent p = PendingIntent.getActivity(c, 2, new Intent(c, MainActivity.class).putExtra("ir", "albumes"),
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            n.notify(2, new Notification.Builder(c, "albumes").setSmallIcon(R.drawable.ic_aviso)
                    .setContentTitle(l.size() == 1 ? "Álbum nuevo sin sincronizar" : l.size() + " álbumes nuevos sin sincronizar")
                    .setContentText(t + ". Toca para decidir").setContentIntent(p).setAutoCancel(true)
                    .setVisibility(Notification.VISIBILITY_PRIVATE).build());
        }
        return l;
    }

    /** Los álbumes del móvil, mirados ahora. Se apuntan para enseñarlos al momento la próxima vez. */
    static Map<String, Integer> albumes(Context c) {
        Map<String, Integer> m = movil(c).albumes();
        Datos d = new Datos(c);
        String t = new JSONObject(m).toString();
        if (!t.equals(d.e.getString("albumes", ""))) d.e.edit().putString("albumes", t).apply();
        return m;
    }

    /** Los de la última vez, sin esperar. Null si nunca se han mirado. */
    static Map<String, Integer> albumesDeAntes(Datos d) {
        String t = d.e.getString("albumes", null);
        if (t == null) return null;
        Map<String, Integer> m = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
        try {
            JSONObject j = new JSONObject(t);
            for (Iterator<String> i = j.keys(); i.hasNext(); ) {
                String k = i.next();
                m.put(k, j.getInt(k));
            }
        } catch (JSONException e) {
            return null;
        }
        return m;
    }

    /** Álbumes nuevos por los que falta decidir, según lo último que se miró. */
    static List<String> pendientes(Datos d) {
        List<String> l = new ArrayList<>();
        for (String a : lista(d, "nuevos")) if (!d.decidido(a) && !d.oculto(a)) l.add(a);
        return l;
    }

    static List<String> lista(Datos d, String cual) {
        List<String> l = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(d.e.getString(cual, "[]"));
            for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
        } catch (JSONException e) {
            l.clear();
        }
        return l;
    }

    private static void guarda(Datos d, Motor.Resultado r) {
        try {
            JSONArray f = new JSONArray();
            for (Motor.Freno x : r.frenos)
                f.put(new JSONObject().put("album", x.album).put("movil", x.faltanMovil).put("nube", x.faltanNube));
            JSONObject q = new JSONObject(d.e.getString("cuentas", "{}"));
            for (Map.Entry<String, Motor.Cuenta> x : r.cuentas.entrySet()) {
                Motor.Cuenta y = x.getValue();
                q.put(Motor.clave(x.getKey()), new JSONObject().put("m", y.movil).put("n", y.nube).put("v", y.vacias)
                        .put("b", y.bajar).put("s", y.subir).put("t", y.bytes).put("c", System.currentTimeMillis()));
            }
            d.e.edit().putString("cuentas", q.toString()).apply();
            StringBuilder s = new StringBuilder();
            suma(s, r.subidas.get(), "subida", "subidas");
            suma(s, r.bajadas.get(), "bajada", "bajadas");
            suma(s, r.borradasNube, "a la papelera de OneDrive", "a la papelera de OneDrive");
            suma(s, r.borradasMovil, "quitada del móvil", "quitadas del móvil");
            android.content.SharedPreferences.Editor e = d.e.edit().putLong("ultima", System.currentTimeMillis())
                    .putString("resumen", s.length() == 0 ? "Sin cambios" : s.toString())
                    .putString("parada", r.parada).putString("problemas", new JSONArray(r.problemas).toString());
            if (r.parada == null) e.putString("frenos", f.toString()).remove("respuestas");
            e.apply();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void suma(StringBuilder s, int n, String una, String varias) {
        if (n == 0) return;
        if (s.length() > 0) s.append(", ");
        s.append(n).append(' ').append(n == 1 ? una : varias);
    }

    private static Map<String, Integer> respuestas(Datos d) {
        Map<String, Integer> m = new HashMap<>();
        try {
            JSONObject j = new JSONObject(d.e.getString("respuestas", "{}"));
            for (Iterator<String> i = j.keys(); i.hasNext(); ) {
                String k = i.next();
                m.put(k, j.getInt(k));
            }
        } catch (JSONException e) {
            m.clear();
        }
        return m;
    }

    static void responde(Datos d, String album, int n) {
        try {
            JSONObject j = new JSONObject(d.e.getString("respuestas", "{}")).put(Motor.clave(album), n);
            d.e.edit().putString("respuestas", j.toString()).commit();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    // --- Programación ---

    static final int CADA_HORA = 1, HAY_FOTOS = 2, YA = 3, COLA = 4, CARAS = 5, VERSION = 6;

    private static JobInfo.Builder trabajo(Context c, int id, String red) {
        JobInfo.Builder b = new JobInfo.Builder(id, new ComponentName(c, SincroJob.class));
        if (red == null) return b;
        boolean sin = new Datos(c).opcion("sinItinerancia");
        if (red.equals("ambas")) return b.setRequiredNetworkType(sin ? JobInfo.NETWORK_TYPE_NOT_ROAMING : JobInfo.NETWORK_TYPE_ANY);
        NetworkRequest.Builder q = new NetworkRequest.Builder();
        if (sin && red.equals("datos")) q.addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING);
        return b.setRequiredNetwork(q
                .addTransportType(red.equals("wifi") ? NetworkCapabilities.TRANSPORT_WIFI : NetworkCapabilities.TRANSPORT_CELLULAR)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build());
    }

    /** Cada hora, y al poco de hacer una foto. Con cambio, se rehace aunque ya estuviera puesta. */
    static void programa(Context c, boolean cambio) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        Datos d = new Datos(c);
        if (!listo(d)) {
            for (int i = CADA_HORA; i <= CARAS; i++) s.cancel(i);
            return;
        }
        if (cambio) {
            s.cancel(YA);
            s.cancel(COLA);
        }
        if (s.getPendingJob(COLA) == null && !Memoria.de(c).ordenes().isEmpty()) cola(c);
        if (!d.opcion("auto")) s.cancel(CADA_HORA);
        else if (cambio || s.getPendingJob(CADA_HORA) == null) s.schedule(trabajo(c, CADA_HORA, d.red()).setPeriodic(3600000)
                .setRequiresCharging(d.opcion("soloCarga")).setRequiresBatteryNotLow(true).setPersisted(true).build());
        if (!d.opcion("caras") || d.opcion("ninos")) s.cancel(CARAS);
        else if (cambio || s.getPendingJob(CARAS) == null) s.schedule(trabajo(c, CARAS, d.red()).setPeriodic(2 * 3600000)
                .setRequiresCharging(true).setPersisted(true).build());
        if (s.getPendingJob(HAY_FOTOS) == null) vigila(c);
    }

    /** Mira cada pocas horas si hay una versión nueva, aunque no se abra la app. */
    static void versiones(Context c, boolean cambio) {
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if (cambio || s.getPendingJob(VERSION) == null) s.schedule(trabajo(c, VERSION, new Datos(c).red())
                .setPeriodic(4 * 3600000).setRequiresBatteryNotLow(true).setPersisted(true).build());
    }

    /** Android avisa cuando cambia la galería. Sirve también para ver álbumes nuevos, aunque no haya conexión. */
    static void vigila(Context c) {
        int f = JobInfo.TriggerContentUri.FLAG_NOTIFY_FOR_DESCENDANTS;
        c.getSystemService(JobScheduler.class).schedule(trabajo(c, HAY_FOTOS, null)
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, f))
                .addTriggerContentUri(new JobInfo.TriggerContentUri(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, f))
                .setTriggerContentUpdateDelay(30000).setTriggerContentMaxDelay(300000).build());
    }

    /** Se han quitado todos los álbumes y falta marcar sus carpetas en OneDrive. */
    private static boolean porSoltar(Context c, Datos d) {
        return permiso() && !d.opcion("soloVer") && d.conSesion() && d.conCarpeta() && d.aMano().isEmpty()
                && !Memoria.de(c).albumes().isEmpty();
    }

    /** Al abrir la app, si hace más de diez minutos de la última: lo cambiado en OneDrive se ve cuanto antes. */
    static void alAbrir(Context c) {
        Datos d = new Datos(c);
        if (!enMarcha() && Math.abs(System.currentTimeMillis() - d.e.getLong("ultima", 0)) > 600000) pronto(c);
    }

    /** Una sincronización en cuanto se pueda. */
    static void pronto(Context c) {
        Datos d = new Datos(c);
        JobScheduler s = c.getSystemService(JobScheduler.class);
        if ((listo(d) || porSoltar(c, d)) && d.opcion("auto") && s.getPendingJob(YA) == null)
            s.schedule(trabajo(c, YA, d.red()).setRequiresCharging(d.opcion("soloCarga")).setPersisted(true).build());
    }

    /** Los cambios de carpeta pedidos en el visor, en cuanto haya una conexión permitida. */
    static void cola(Context c) {
        c.getSystemService(JobScheduler.class).schedule(trabajo(c, COLA, new Datos(c).red()).setPersisted(true).build());
    }
}
