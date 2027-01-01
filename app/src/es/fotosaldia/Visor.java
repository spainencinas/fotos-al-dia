package es.fotosaldia;

import android.app.AlertDialog;
import android.app.Dialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.media.ThumbnailUtils;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.Size;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.MediaController;
import android.widget.TextView;
import android.widget.VideoView;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Navegador de fotos del móvil y de OneDrive. De OneDrive solo se piden miniaturas, que se quedan en la memoria
 * mientras se ven. Para archivar se marcan fotos, se navega hasta la carpeta y la cola las cambia de sitio.
 */
final class Visor {
    static final class Foto {
        File f;          // Del móvil…
        String album;
        Graph.Item i;    // …o de OneDrive.
        String ruta = "";

        String nombre() {
            return f != null ? f.getName() : i.nombre;
        }

        String clave() {
            return f != null ? Motor.clave(album + "|" + f.getName()) : i.id;
        }

        boolean video() {
            return nombre().toLowerCase(Locale.ROOT).matches(".*\\.(mp4|mov|3gp|mkv|webm|m4v|avi)");
        }
    }

    private static final class Carpeta {
        String nombre, abajo, album;
        Graph.Item i;
    }

    /** Fotos que no son de una carpeta: una búsqueda, una persona o un álbum creado. */
    interface Fuente {
        List<Graph.Item> dame(List<String> rutas);
    }

    /** Lo último que se vio en cada sitio: se enseña al momento mientras se mira si ha cambiado algo. */
    private static final class Vista {
        final List<Carpeta> carpetas = new ArrayList<>();
        final List<Foto> fotos = new ArrayList<>();
    }

    private static final Map<String, Vista> ANTES = new LinkedHashMap<String, Vista>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Vista> e) {
            return size() > 40;
        }
    };
    private static final Map<String, int[]> ALTURAS = new java.util.HashMap<>(); // Por dónde iba en cada sitio.

    private static final int FILA = 3;
    private static final ExecutorService HILOS = Executors.newFixedThreadPool(4);
    private static final LruCache<String, Bitmap> VISTAS =
            new LruCache<String, Bitmap>((int) Math.min(64 << 20, Runtime.getRuntime().maxMemory() / 6)) {
                @Override
                protected int sizeOf(String k, Bitmap b) {
                    return b.getByteCount();
                }
            };

    private final MainActivity a;
    private final Datos datos;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final boolean ninos;
    private boolean enNube, destino;
    private String album;                             // Álbum del móvil abierto, o null en la lista de álbumes.
    private List<Graph.Item> camino, vuelta;          // Carpetas de OneDrive, de la raíz a la abierta.
    private String empieza;
    private int tope;                                 // En modo niños no se sube por encima de su carpeta.
    private int vez;
    private Fuente fuente;
    private String titulo = "", buscado = "";
    private long persona, creado;
    private boolean dePersonas;
    private String estado = "";
    private final List<Carpeta> carpetas = new ArrayList<>();
    private final List<Foto> fotos = new ArrayList<>();
    private final List<Object> filas = new ArrayList<>();
    private final Map<String, Foto> marcadas = new LinkedHashMap<>();
    private Set<String> enCola = new HashSet<>();
    private BaseAdapter adaptador;
    private ListView lista;
    private String deLista;
    private Dialog abierta;
    private Vista llega = new Vista();
    private boolean habia;
    private LinearLayout pie;
    private TextView donde;

    Visor(MainActivity a, Datos d) {
        this.a = a;
        datos = d;
        ninos = d.opcion("ninos");
        enNube = ninos;
        empieza = d.archivo();
    }

    /** Vuelve de una búsqueda a las carpetas. */
    void normal() {
        if (destino || fuente == null) return;
        fuente = null;
        marcadas.clear();
    }

    void muestra(Fuente f, String titulo, long persona, long creado, boolean dePersonas, String frase) {
        buscado = frase;
        fuente = f;
        this.titulo = titulo;
        this.persona = persona;
        this.creado = creado;
        this.dePersonas = dePersonas;
        destino = false;
        enNube = true;
        marcadas.clear();
        pinta();
    }

    void busca(final String frase, boolean dePersonas) {
        final Indice ind = Indice.de(a);
        final Buscador.Consulta c = ind.entiende(frase);
        if (c.vacia()) {
            a.di("Escribe a quién o qué buscas");
            return;
        }
        if (c.crear) {
            a.creaDesde(frase);
            return;
        }
        StringBuilder t = new StringBuilder(android.text.TextUtils.join(c.juntos ? " con " : " o ", c.nombres));
        for (String w : c.palabras) t.append(t.length() == 0 ? "" : " · ").append(w);
        if (!c.cuando.isEmpty()) t.append(t.length() == 0 ? "" : " · ").append(c.cuando);
        muestra(new Fuente() {
            @Override
            public List<Graph.Item> dame(List<String> rutas) {
                return ind.busca(c, rutas);
            }
        }, t.toString(), 0, 0, dePersonas, frase);
    }

    private void barra(LinearLayout alto) {
        LinearLayout f = new LinearLayout(a);
        final EditText e = Pinta.campo(a, "Busca: fotos de Ana, últimos 3 meses");
        e.setTextSize(15);
        e.setText(fuente == null ? "" : buscado);
        e.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        final Runnable va = new Runnable() {
            @Override
            public void run() {
                a.getSystemService(android.view.inputmethod.InputMethodManager.class).hideSoftInputFromWindow(e.getWindowToken(), 0);
                busca(e.getText().toString(), false);
            }
        };
        e.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            @Override
            public boolean onEditorAction(TextView v, int x, android.view.KeyEvent k) {
                if (k == null || k.getAction() == android.view.KeyEvent.ACTION_DOWN) va.run();
                return true;
            }
        });
        f.addView(e, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        p.leftMargin = Pinta.dp(a, 8);
        f.addView(Pinta.boton(a, "Buscar", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                va.run();
            }
        }), p);
        LinearLayout.LayoutParams q = Pinta.ancho(a, 0);
        q.bottomMargin = Pinta.dp(a, 10);
        alto.addView(f, q);
    }

    void aPapelera() {
        enNube = true;
        empieza = datos.papelera();
        camino = null;
    }

    void abreAlbum(String al) {
        fuente = null;
        destino = false;
        enNube = false;
        marcadas.clear();
        album = al;
        pinta();
    }

    /** Al bloquearse la app, la foto abierta no puede quedarse encima. */
    void cierra() {
        if (abierta != null && abierta.isShowing()) abierta.dismiss();
        abierta = null;
    }

    static void olvida(android.content.Context c) {
        VISTAS.evictAll();
        ANTES.clear();
        ALTURAS.clear();
        guardadas(c).edit().clear().apply();
    }

    // --- Listas de carpetas guardadas, para no esperar al abrir la app ---

    private static android.content.SharedPreferences guardadas(android.content.Context c) {
        return c.getSharedPreferences("carpetas", android.content.Context.MODE_PRIVATE);
    }

    private String sitio() {
        if (fuente != null && !destino) return null;
        if (!enNube) return album == null ? "m" : "a:" + Motor.clave(album);
        return aqui() == null ? null : "n:" + aqui().id;
    }

    private static org.json.JSONObject json(Graph.Item i, String abajo) throws org.json.JSONException {
        return new org.json.JSONObject().put("id", i.id).put("n", i.nombre).put("u", i.unidad).put("a", abajo);
    }

    private static Graph.Item item(org.json.JSONObject j) throws org.json.JSONException {
        Graph.Item i = new Graph.Item();
        i.id = j.getString("id");
        i.nombre = j.getString("n");
        i.unidad = j.isNull("u") ? null : j.getString("u");
        i.carpeta = true;
        return i;
    }

    private Vista deAntes(String s) {
        if (s == null) return null;
        Vista v = s.equals("m") ? null : ANTES.get(s);
        if (v != null) return v;
        if (s.equals("m")) {
            Map<String, Integer> m = Sincro.albumesDeAntes(datos);
            if (m == null) return null;
            v = new Vista();
            v.carpetas.addAll(albumes(m));
            return v;
        }
        String t = guardadas(a).getString(s, null);
        if (t == null) return null;
        try {
            v = new Vista();
            org.json.JSONArray l = new org.json.JSONArray(t);
            for (int k = 0; k < l.length(); k++) {
                Carpeta x = new Carpeta();
                x.i = item(l.getJSONObject(k));
                x.nombre = x.i.nombre;
                x.abajo = l.getJSONObject(k).optString("a");
                v.carpetas.add(x);
            }
            return v;
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private void apunta(String s, Vista v) {
        if (s == null) return;
        ANTES.put(s, v);
        if (!s.startsWith("n:")) return;
        try {
            org.json.JSONArray l = new org.json.JSONArray();
            for (Carpeta x : v.carpetas) l.put(json(x.i, x.abajo));
            String t = l.toString();
            if (v.carpetas.isEmpty()) guardadas(a).edit().remove(s).apply();
            else if (!t.equals(guardadas(a).getString(s, ""))) guardadas(a).edit().putString(s, t).apply();
        } catch (org.json.JSONException e) {
            // Solo sirve para ir más deprisa.
        }
    }

    private List<Graph.Item> caminoDeAntes() {
        try {
            org.json.JSONArray l = new org.json.JSONArray(guardadas(a).getString("c:" + empieza, "[]"));
            List<Graph.Item> r = new ArrayList<>();
            for (int k = 0; k < l.length(); k++) r.add(item(l.getJSONObject(k)));
            return r.isEmpty() ? null : r;
        } catch (org.json.JSONException e) {
            return null;
        }
    }

    private List<Carpeta> albumes(Map<String, Integer> m) {
        List<Carpeta> c = new ArrayList<>();
        for (Map.Entry<String, Integer> e : m.entrySet()) {
            if (datos.oculto(e.getKey())) continue;
            Carpeta x = new Carpeta();
            x.album = e.getKey();
            x.nombre = x.album.substring(x.album.lastIndexOf('/') + 1);
            x.abajo = e.getValue() + " · " + x.album;
            c.add(x);
        }
        return c;
    }

    // --- Pantalla ---

    void pinta() {
        if (lista != null && deLista != null && lista.getChildCount() > 0)
            ALTURAS.put(deLista, new int[]{lista.getFirstVisiblePosition(), lista.getChildAt(0).getTop()});
        LinearLayout c = a.libre("fotos");
        int m = Pinta.dp(a, 12);
        LinearLayout alto = Pinta.columna(a);
        alto.setPadding(m, m, m, m / 2);
        if (!destino && !ninos && datos.opcion("caras")) barra(alto);
        if (destino) {
            alto.addView(Pinta.texto(a, "Elige la carpeta", 22, Pinta.TEXTO, true));
        } else if (fuente != null) {
            alto.addView(Pinta.texto(a, titulo, 20, Pinta.TEXTO, true));
        } else if (ninos) {
            alto.addView(Pinta.texto(a, "Fotos", 22, Pinta.TEXTO, true));
        } else {
            LinearLayout f = new LinearLayout(a);
            f.addView(Pinta.boton(a, "En el móvil", !enNube, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    cambia(false);
                }
            }), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            p.leftMargin = m;
            f.addView(Pinta.boton(a, "En OneDrive", enNube, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    cambia(true);
                }
            }), p);
            alto.addView(f);
        }
        donde = Pinta.texto(a, "", 14, Pinta.SUAVE, false);
        alto.addView(donde, Pinta.ancho(a, 10));
        c.addView(alto);

        ListView l = new ListView(a);
        l.setDivider(null);
        l.setSelector(android.R.color.transparent);
        adaptador = new Filas();
        l.setAdapter(adaptador);
        l.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            @Override
            public void onItemClick(AdapterView<?> x, View v, int n, long id) {
                if (n < filas.size() && filas.get(n) instanceof Carpeta) entra((Carpeta) filas.get(n));
            }
        });
        l.setOnItemLongClickListener(new AdapterView.OnItemLongClickListener() {
            @Override
            public boolean onItemLongClick(AdapterView<?> x, View v, int n, long id) {
                if (n >= filas.size() || !(filas.get(n) instanceof Carpeta) || ninos || destino) return false;
                return oculta((Carpeta) filas.get(n));
            }
        });
        lista = l;
        c.addView(l, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));
        pie = Pinta.columna(a);
        pie.setPadding(m, 0, m, m / 2);
        c.addView(pie);
        carga();
    }

    private void cambia(boolean nube) {
        if (enNube == nube) return;
        enNube = nube;
        marcadas.clear();
        pinta();
    }

    /** Falso si ya está arriba del todo y hay que salir de la pantalla. */
    boolean atras() {
        if (!marcadas.isEmpty() && !destino) {
            marcadas.clear();
            repinta();
            return true;
        }
        if (fuente != null && !destino) {
            fuente = null;
            if (dePersonas) a.personas();
            else pinta();
            return true;
        }
        if (enNube && camino != null && camino.size() - 1 > tope) {
            camino.remove(camino.size() - 1);
            pinta();
            return true;
        }
        if (destino) {
            sueltaDestino();
            return true;
        }
        if (!enNube && album != null) {
            album = null;
            pinta();
            return true;
        }
        return false;
    }

    private void entra(Carpeta c) {
        if (c.i != null) camino.add(c.i);
        else album = c.album;
        pinta();
    }

    /** Mantener pulsado un álbum lo oculta. */
    private boolean oculta(final Carpeta c) {
        String al = c.album;
        if (al == null && ruta().equalsIgnoreCase(datos.carpeta())) al = datos.nombres().deCarpeta(Nombres.limpio(c.nombre));
        if (al == null) return false;
        final String x = al;
        a.pregunta("¿Ocultar «" + c.nombre + "»?", "Deja de verse en la app. Se sigue sincronizando igual que ahora. Para volver a verlo: Ajustes > Álbumes ocultos.",
                "Ocultar", new Runnable() {
                    @Override
                    public void run() {
                        datos.oculta(x, true);
                        ANTES.clear();
                        carga();
                    }
                });
        return true;
    }

    private String ruta() {
        StringBuilder s = new StringBuilder();
        if (camino != null) for (int i = 1; i < camino.size(); i++) s.append(i > 1 ? "/" : "").append(camino.get(i).nombre);
        return s.toString();
    }

    private Graph.Item aqui() {
        return camino == null || camino.isEmpty() ? null : camino.get(camino.size() - 1);
    }

    // --- Cargar una carpeta ---

    private void carga() {
        final int mia = ++vez;
        if (enNube && camino == null && (fuente == null || destino)) {
            camino = caminoDeAntes();
            if (camino != null) tope = ninos ? camino.size() - 1 : 0;
        }
        carpetas.clear();
        fotos.clear();
        llega = new Vista();
        String s = sitio();
        Vista v = deAntes(s);
        habia = v != null && (!v.carpetas.isEmpty() || !v.fotos.isEmpty());
        if (habia) {
            // La lista guardada puede ser de antes de ocultar alguno.
            Set<String> no = enNube && ruta().equalsIgnoreCase(datos.carpeta()) ? datos.carpetasOcultas() : new HashSet<String>();
            for (Carpeta x : v.carpetas)
                if (x.album != null ? !datos.oculto(x.album) : !no.contains(Motor.clave(ruta() + "/" + x.nombre))) carpetas.add(x);
            fotos.addAll(v.fotos);
        }
        estado = habia ? "" : "Cargando…";
        enCola = new HashSet<>();
        for (Cola.Orden o : Memoria.de(a).ordenes())
            enCola.add(o.album == null ? o.id : Motor.clave(o.album + "|" + o.nombre));
        repinta();
        deLista = s;
        int[] y = habia ? ALTURAS.get(s) : null;
        if (y != null) lista.setSelectionFromTop(y[0], y[1]);
        final boolean nube = enNube;
        final Fuente fu = destino ? null : fuente;
        final String al = album;
        new Thread(new Runnable() {
            @Override
            public void run() {
                String fin = "";
                try {
                    if (fu != null) deFuente(mia, fu);
                    else if (nube) deNube(mia);
                    else delMovil(mia, al);
                } catch (Fallo f) {
                    if (f.codigo == 404 && nube && fu == null) { // La carpeta guardada ya no está: se busca otra vez.
                        h.post(new Runnable() {
                            @Override
                            public void run() {
                                if (mia != vez) return;
                                guardadas(a).edit().clear().commit();
                                ANTES.clear();
                                camino = null;
                                carga();
                            }
                        });
                        return;
                    }
                    fin = f.codigo == 403 ? "Esta cuenta no tiene permiso para ver esa carpeta." : f.getMessage();
                } catch (IOException e) {
                    fin = "No he podido hablar con OneDrive. ¿Hay internet?";
                } catch (RuntimeException e) {
                    fin = "No se ha podido abrir: " + e;
                }
                suma(mia, new ArrayList<Carpeta>(), new ArrayList<Foto>(), fin);
            }
        }).start();
    }

    private void suma(final int mia, final List<Carpeta> c, final List<Foto> f, final String fin) {
        h.post(new Runnable() {
            @Override
            public void run() {
                if (mia != vez) return;
                llega.carpetas.addAll(c);
                llega.fotos.addAll(f);
                if (!habia) {
                    carpetas.addAll(c);
                    fotos.addAll(f);
                } else if (fin == null) return; // Se cambia todo de una vez, al final.
                if (fin != null && fin.isEmpty()) {
                    apunta(sitio(), llega);
                    if (habia) {
                        carpetas.clear();
                        carpetas.addAll(llega.carpetas);
                        fotos.clear();
                        fotos.addAll(llega.fotos);
                    }
                }
                if (fin != null) estado = !fin.isEmpty() ? fin : carpetas.isEmpty() && fotos.isEmpty() ? "No hay fotos aquí." : "";
                repinta();
            }
        });
    }

    private void deFuente(int mia, Fuente f) {
        List<String> r = new ArrayList<>();
        List<Foto> l = new ArrayList<>();
        Set<String> no = datos.carpetasOcultas();
        int n = 0;
        for (Graph.Item i : f.dame(r)) {
            Foto x = new Foto();
            x.i = i;
            x.ruta = r.get(n++);
            boolean fuera = false;
            for (String o : no) fuera |= (Motor.clave(x.ruta) + "/").startsWith(o + "/");
            if (!fuera) l.add(x);
        }
        suma(mia, new ArrayList<Carpeta>(), l, null);
    }

    private void delMovil(int mia, String al) throws IOException {
        Movil m = Sincro.movil(a);
        List<Carpeta> c = new ArrayList<>();
        List<Foto> l = new ArrayList<>();
        if (al == null) {
            c.addAll(albumes(Sincro.albumes(a)));
        } else {
            for (File f : m.fotos(al)) {
                Foto x = new Foto();
                x.f = f;
                x.album = al;
                l.add(x);
            }
            final Map<File, Long> t = new java.util.HashMap<>();
            for (Foto x : l) t.put(x.f, x.f.lastModified());
            Collections.sort(l, new Comparator<Foto>() {
                @Override
                public int compare(Foto x, Foto y) {
                    return Long.compare(t.get(y.f), t.get(x.f));
                }
            });
        }
        suma(mia, c, l, null);
    }

    private void deNube(final int mia) throws IOException {
        Graph g = Sincro.nube(datos);
        if (camino == null) {
            List<Graph.Item> c = g.camino(empieza);
            if (c == null && ninos) throw new Fallo(0, false, "No encuentro la carpeta «" + empieza + "» en esta cuenta.");
            final List<Graph.Item> n = c == null ? g.camino("") : c;
            if (c != null) try {
                org.json.JSONArray l = new org.json.JSONArray();
                for (Graph.Item i : c) l.put(json(i, null));
                guardadas(a).edit().putString("c:" + empieza, l.toString()).apply();
            } catch (org.json.JSONException e) {
                // Solo sirve para ir más deprisa.
            }
            h.post(new Runnable() {
                @Override
                public void run() {
                    if (mia != vez) return;
                    camino = new ArrayList<>(n);
                    tope = ninos ? n.size() - 1 : 0;
                    carga();
                }
            });
            throw new Fallo(0, false, "Cargando…");
        }
        Graph.Item d = aqui();
        String r = ruta(), sig = null;
        Set<String> no = r.equalsIgnoreCase(datos.carpeta()) ? datos.carpetasOcultas() : new HashSet<String>();
        do {
            Graph.Pagina p = g.pagina(d, sig);
            List<Carpeta> c = new ArrayList<>();
            List<Foto> l = new ArrayList<>();
            for (Graph.Item i : p.items) {
                if (i.carpeta && no.contains(Motor.clave(r + "/" + i.nombre))) continue;
                if (i.carpeta) {
                    Carpeta x = new Carpeta();
                    x.i = i;
                    x.nombre = i.nombre;
                    x.abajo = i.unidad != null && d.unidad == null ? "Compartida contigo" : i.dentro == 1 ? "1 elemento" : i.dentro + " elementos";
                    c.add(x);
                } else if (Movil.esFoto(i.nombre)) {
                    Foto x = new Foto();
                    x.i = i;
                    x.ruta = r;
                    l.add(x);
                }
            }
            suma(mia, c, l, null);
            sig = p.sig;
        } while (sig != null && mia == vez);
    }

    private void repinta() {
        filas.clear();
        filas.addAll(carpetas);
        for (int i = 0; i < fotos.size(); i += FILA) filas.add(new ArrayList<>(fotos.subList(i, Math.min(fotos.size(), i + FILA))));
        if (adaptador != null) adaptador.notifyDataSetChanged();
        String r = fuente != null && !destino ? "En tu OneDrive" : enNube ? "OneDrive/" + ruta() : album == null ? "Álbumes del móvil" : album;
        donde.setText(estado.isEmpty() ? r + (fotos.isEmpty() ? "" : " · " + fotos.size() + " fotos") : r + "\n" + estado);
        pie();
    }

    // --- Botones de abajo ---

    private void boton(String t, boolean fuerte, View.OnClickListener al) {
        pie.addView(Pinta.boton(a, t, fuerte, al), Pinta.ancho(a, 8));
    }

    private void pie() {
        pie.removeAllViews();
        if (ninos) return;
        final int n = marcadas.size();
        if (destino) {
            Graph.Item d = aqui();
            if (d == null || d.unidad != null) return;
            boolean delMovil = true, mismo = false;
            for (Foto f : marcadas.values()) {
                if (f.f == null) delMovil = false;
                if (f.f == null && f.ruta.equalsIgnoreCase(ruta())) mismo = true;
            }
            if (!mismo) boton("Mover aquí (" + n + ")", true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pide(true);
                }
            });
            if (delMovil) boton("Copiar aquí (" + n + ")", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    pide(false);
                }
            });
            boton("Carpeta nueva", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    carpetaNueva();
                }
            });
            return;
        }
        if (n > 0) {
            if (enPapelera()) boton("Recuperar (" + n + ")", true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    recupera();
                }
            });
            boton("Compartir (" + n + ")", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Compartir.comparte(a, datos, new ArrayList<>(marcadas.values()));
                }
            });
            boton("Llevar a otra carpeta (" + n + ")", !enPapelera(), new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    destino = true;
                    vuelta = camino;
                    if (!enNube || enPapelera() || camino == null || fuente != null) {
                        camino = null;
                        empieza = datos.archivo();
                    } else camino = new ArrayList<>(camino);
                    deMovil = !enNube;
                    enNube = true;
                    pinta();
                }
            });
            if (fuente != null && persona > 0) boton("No es " + titulo, false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Indice.de(a).noSale(persona, new ArrayList<>(marcadas.keySet()));
                    marcadas.clear();
                    carga();
                }
            });
            if (fuente != null && creado > 0) boton("Quitar del álbum", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    Indice.de(a).quita(creado, new ArrayList<>(marcadas.keySet()));
                    marcadas.clear();
                    carga();
                }
            });
            boton("Quitar la selección", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    marcadas.clear();
                    repinta();
                }
            });
            return;
        }
        if (!fotos.isEmpty()) pie.addView(Pinta.texto(a, "Mantén pulsada una foto para seleccionarla.", 14, Pinta.SUAVE, false), Pinta.ancho(a, 6));
        if (fuente != null) {
            if (creado > 0 && !fotos.isEmpty() && !datos.compartida()) boton("Guardar como álbum en OneDrive", true, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        guardaAlbum();
                    }
                });
            if (creado > 0 && !fotos.isEmpty()) {
                boton("Eliminar este álbum de la app", false, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        a.pregunta("¿Eliminar el álbum?", "Las fotos no se tocan. Si lo guardaste en OneDrive, allí sigue.", "Eliminar", new Runnable() {
                            @Override
                            public void run() {
                                Indice.de(a).sinAlbum(creado);
                                fuente = null;
                                a.personas();
                            }
                        });
                    }
                });
            }
            return;
        }
        Graph.Item d = aqui();
        if (enNube && d != null && d.unidad == null && camino.size() > 1 && !enPapelera() && !ruta().equals(datos.archivo()))
            boton("Empezar siempre en esta carpeta", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    datos.p.edit().putString("archivo", ruta()).apply();
                    a.di("El visor y el destino se abrirán aquí");
                    repinta();
                }
            });
    }

    private void guardaAlbum() {
        final List<String> l = new ArrayList<>();
        for (Foto f : fotos) l.add(f.i.id);
        final String n = titulo;
        a.di("Creando el álbum en OneDrive…");
        a.fondo(new MainActivity.Trabajo<Integer>() {
            @Override
            public Integer haz() throws Exception {
                return Sincro.nube(datos).album(n.replaceAll("[\\\\/:*?\"<>|]", " "), l);
            }

            @Override
            public void listo(Integer mal) {
                a.di(mal == 0 ? "Álbum creado. Está en Fotos > Álbumes de OneDrive" : "Álbum creado, pero " + mal + " fotos no han entrado");
            }
        });
    }

    private boolean deMovil;

    private boolean enPapelera() {
        return fuente == null && enNube && (ruta() + "/").toLowerCase(Locale.ROOT).startsWith(datos.papelera().toLowerCase(Locale.ROOT) + "/");
    }

    private void sueltaDestino() {
        destino = false;
        enNube = !deMovil;
        camino = vuelta;
        pinta();
    }

    private void pide(final boolean mover) {
        final String r = ruta();
        final Graph.Item d = aqui();
        final int n = marcadas.size();
        String t = mover ? (deMovil ? "Van a OneDrive/" + r + " y salen de la galería del móvil. Quedan 30 días en la papelera del móvil."
                : "Van a OneDrive/" + r + ". Si alguna está también en la galería del móvil, sale de ella.")
                : "Se copian en OneDrive/" + r + ". En el móvil se quedan como están.";
        a.pregunta((mover ? "¿Mover " : "¿Copiar ") + (n == 1 ? "1 foto?" : n + " fotos?"), t, mover ? "Mover" : "Copiar", new Runnable() {
            @Override
            public void run() {
                List<Cola.Orden> l = new ArrayList<>();
                for (Foto f : marcadas.values()) {
                    Cola.Orden o = orden(f, mover);
                    o.destino = d.id;
                    o.ruta = r;
                    l.add(o);
                }
                encola(l);
                sueltaDestino();
            }
        });
    }

    private static Cola.Orden orden(Foto f, boolean mover) {
        Cola.Orden o = new Cola.Orden();
        o.mover = mover;
        o.album = f.album;
        o.nombre = f.nombre();
        o.id = f.i == null ? null : f.i.id;
        return o;
    }

    /** De la papelera de OneDrive a la carpeta en la que estaban. */
    private void recupera() {
        List<Cola.Orden> l = new ArrayList<>();
        int base = datos.papelera().length();
        for (Foto f : marcadas.values()) {
            Cola.Orden o = orden(f, true);
            String resto = f.ruta.length() > base ? f.ruta.substring(base) : "/Recuperadas";
            o.ruta = datos.carpeta() + resto;
            l.add(o);
        }
        encola(l);
        Sincro.pronto(a);
        carga();
    }

    private void encola(List<Cola.Orden> l) {
        Memoria.de(a).encola(l);
        marcadas.clear();
        Sincro.cola(a);
        a.di(Sincro.redVale(a, datos.red()) ? "En marcha, en segundo plano" : "Apuntado. Se hará cuando haya " + MainActivity.nombreRed(datos.red()));
    }

    private void carpetaNueva() {
        final EditText e = Pinta.campo(a, "Nombre");
        new AlertDialog.Builder(a).setTitle("Carpeta nueva").setView(a.conMargen(e)).setNegativeButton("Cancelar", null)
                .setPositiveButton("Crear", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface x, int w) {
                        final String n = e.getText().toString().trim();
                        if (!Datos.nombreBueno(n)) {
                            a.di("Ese nombre no vale en OneDrive");
                            return;
                        }
                        final String id = aqui().id;
                        a.fondo(new MainActivity.Trabajo<Graph.Item>() {
                            @Override
                            public Graph.Item haz() throws Exception {
                                return Sincro.nube(datos).crea(id, n);
                            }

                            @Override
                            public void listo(Graph.Item i) {
                                camino.add(i);
                                pinta();
                            }
                        });
                    }
                }).show();
    }

    // --- Lista de carpetas y cuadrícula de fotos ---

    private final class Filas extends BaseAdapter {
        @Override
        public int getCount() {
            return filas.size();
        }

        @Override
        public Object getItem(int n) {
            return filas.get(n);
        }

        @Override
        public long getItemId(int n) {
            return n;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int n) {
            return filas.get(n) instanceof Carpeta ? 0 : 1;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int n) {
            return getItemViewType(n) == 0;
        }

        @Override
        @SuppressWarnings("unchecked")
        public View getView(int n, View v, ViewGroup g) {
            if (getItemViewType(n) == 0) {
                Carpeta c = (Carpeta) filas.get(n);
                LinearLayout f = (LinearLayout) v;
                if (f == null) {
                    f = Pinta.columna(a);
                    int m = Pinta.dp(a, 16);
                    f.setPadding(m, m * 3 / 4, m, m * 3 / 4);
                    f.addView(Pinta.texto(a, "", 17, Pinta.TEXTO, true));
                    f.addView(Pinta.texto(a, "", 13, Pinta.SUAVE, false));
                }
                ((TextView) f.getChildAt(0)).setText("📁  " + c.nombre);
                ((TextView) f.getChildAt(1)).setText(c.abajo);
                return f;
            }
            List<Foto> l = (List<Foto>) filas.get(n);
            LinearLayout f = (LinearLayout) v;
            if (f == null) f = filaFotos();
            for (int i = 0; i < FILA; i++) celda((FrameLayout) f.getChildAt(i), i < l.size() ? l.get(i) : null);
            return f;
        }
    }

    private LinearLayout filaFotos() {
        LinearLayout f = new LinearLayout(a);
        int lado = a.getResources().getDisplayMetrics().widthPixels / FILA, m = Pinta.dp(a, 1);
        for (int i = 0; i < FILA; i++) {
            FrameLayout c = new FrameLayout(a);
            c.setPadding(m, m, m, m);
            ImageView v = new ImageView(a);
            v.setScaleType(ImageView.ScaleType.CENTER_CROP);
            v.setBackgroundColor(Pinta.TARJETA);
            c.addView(v, new FrameLayout.LayoutParams(-1, -1));
            TextView t = Pinta.texto(a, "", 13, Pinta.TEXTO, true);
            t.setPadding(m * 6, m * 2, m * 6, m * 2);
            t.setBackground(Pinta.caja(a, 0xCC14202E, 10));
            c.addView(t, new FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM | Gravity.END));
            f.addView(c, new LinearLayout.LayoutParams(0, lado, 1));
        }
        return f;
    }

    private void celda(FrameLayout c, final Foto f) {
        c.setVisibility(f == null ? View.INVISIBLE : View.VISIBLE);
        ImageView v = (ImageView) c.getChildAt(0);
        TextView t = (TextView) c.getChildAt(1);
        if (f == null) {
            v.setTag(null);
            v.setImageDrawable(null);
            return;
        }
        final boolean espera = enCola.contains(f.clave()), si = marcadas.containsKey(f.clave());
        String s = si ? "✓" : espera ? "Moviendo" : f.video() ? "▶" : "";
        t.setText(s);
        t.setVisibility(s.isEmpty() ? View.GONE : View.VISIBLE);
        v.setAlpha(espera ? 0.35f : si ? 0.55f : 1f);
        c.setContentDescription(f.nombre() + (si ? ", seleccionada" : ""));
        mini(v, f);
        c.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                if (marcadas.isEmpty() || destino) abre(f);
                else if (!espera) marca(f);
            }
        });
        c.setOnLongClickListener(new View.OnLongClickListener() {
            @Override
            public boolean onLongClick(View x) {
                if (destino || ninos || espera) return false;
                if (f.i != null && f.i.unidad != null) {
                    a.di("Es de otra persona: solo se puede ver");
                    return true;
                }
                marca(f);
                return true;
            }
        });
    }

    private void marca(Foto f) {
        if (f.i != null && f.i.unidad != null) return;
        if (marcadas.remove(f.clave()) == null) marcadas.put(f.clave(), f);
        repinta();
    }

    private void mini(final ImageView v, final Foto f) {
        final String k = f.clave() + (f.f != null ? f.f.lastModified() : "" + f.i.etag);
        if (k.equals(v.getTag())) return;
        v.setTag(k);
        Bitmap b = VISTAS.get(k);
        v.setImageBitmap(b);
        if (b != null) return;
        final boolean buena = Sincro.redVale(a, "wifi");
        HILOS.execute(new Runnable() {
            @Override
            public void run() {
                if (!k.equals(v.getTag())) return; // Ya se ha pasado de largo.
                Bitmap r = null;
                try {
                    if (f.f != null) {
                        Size s = new Size(320, 320);
                        r = f.video() ? ThumbnailUtils.createVideoThumbnail(f.f, s, null) : ThumbnailUtils.createImageThumbnail(f.f, s, null);
                    } else if (!datos.itinerando()) {
                        if (f.i.mini == null && f.i.media == null) Sincro.nube(datos).miniatura(f.i);
                        String u = buena && f.i.media != null ? f.i.media : f.i.mini;
                        if (u != null) {
                            byte[] x = Sincro.nube(datos).imagen(u);
                            BitmapFactory.Options o = new BitmapFactory.Options();
                            o.inSampleSize = buena && f.i.media != null ? 2 : 1;
                            r = BitmapFactory.decodeByteArray(x, 0, x.length, o);
                        }
                    }
                } catch (IOException | RuntimeException e) {
                    // Sin miniatura: se queda el hueco.
                }
                if (r == null) return;
                VISTAS.put(k, r);
                final Bitmap z = r;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (k.equals(v.getTag())) v.setImageBitmap(z);
                    }
                });
            }
        });
    }

    // --- Pantalla completa ---

    private void abre(final Foto f) {
        final List<Foto> l = new ArrayList<>(fotos);
        final Dialog d = new Dialog(a, android.R.style.Theme_Black_NoTitleBar_Fullscreen);
        a.protege(d.getWindow());
        abierta = d;
        final FrameLayout c = new FrameLayout(a);
        c.setBackgroundColor(0xFF000000);
        d.setContentView(c);
        muestra(c, l, new int[]{l.indexOf(f)}, d);
        d.show();
    }

    private void pasa(FrameLayout c, List<Foto> l, int[] n, Dialog d, int cuanto) {
        int m = n[0] + cuanto;
        if (m < 0 || m >= l.size()) return;
        n[0] = m;
        muestra(c, l, n, d);
    }

    private static Bitmap deArchivo(File f, final int lado) throws IOException {
        return ImageDecoder.decodeBitmap(ImageDecoder.createSource(f), new ImageDecoder.OnHeaderDecodedListener() {
            @Override
            public void onHeaderDecoded(ImageDecoder x, ImageDecoder.ImageInfo i, ImageDecoder.Source s) {
                int w = i.getSize().getWidth(), h = i.getSize().getHeight(), mayor = Math.max(w, h);
                if (mayor > lado) x.setTargetSize(Math.max(1, (int) ((long) w * lado / mayor)), Math.max(1, (int) ((long) h * lado / mayor)));
            }
        });
    }

    private void muestra(final FrameLayout c, final List<Foto> l, final int[] n, final Dialog d) {
        final int mia = n[0];
        final Foto f = l.get(mia);
        c.removeAllViews();
        final LinearLayout botones = new LinearLayout(a);
        final TextView t = Pinta.texto(a, f.nombre(), 14, Pinta.TEXTO, false);
        final Lupa v = new Lupa(a, new Lupa.Gestos() {
            private boolean pedida = f.f != null || f.video(); // Las del móvil ya se abren con detalle.

            @Override
            public void pasa(int cuanto) {
                Visor.this.pasa(c, l, n, d, cuanto);
            }

            @Override
            public void cierra() {
                d.dismiss();
            }

            @Override
            public void toca() {
                int q = botones.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE;
                botones.setVisibility(q);
                t.setVisibility(q);
            }

            @Override
            public void cerca() {
                if (pedida) return;
                pedida = true;
                detalle(f, c, n, mia, d);
            }
        });
        v.setTag("foto");
        v.setContentDescription(f.nombre());
        String k = f.clave() + (f.f != null ? f.f.lastModified() : "" + f.i.etag);
        v.setImageBitmap(VISTAS.get(k));
        c.addView(v, new FrameLayout.LayoutParams(-1, -1));
        int m = Pinta.dp(a, 16);
        t.setPadding(m, m, m, m * 2);
        t.setShadowLayer(6, 0, 0, 0xFF000000);
        c.addView(t, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        botones.setPadding(m, m * 2, m, 0);
        if (!ninos) { // En el modo niños las fotos solo se ven.
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
            p.rightMargin = m / 2;
            botones.addView(Pinta.boton(a, "Compartir", true, new View.OnClickListener() {
                @Override
                public void onClick(View x) {
                    Compartir.comparte(a, datos, Collections.singletonList(f));
                }
            }), p);
        }
        botones.addView(Pinta.boton(a, "Cerrar", false, new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                d.dismiss();
            }
        }));
        c.addView(botones, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
        new Thread(new Runnable() {
            @Override
            public void run() {
                Bitmap b = null;
                String video = null, error = null;
                try {
                    if (f.video()) video = f.f != null ? Uri.fromFile(f.f).toString() : Sincro.nube(datos).video(f.i);
                    else if (f.f != null) b = deArchivo(f.f, 3600);
                    else {
                        Graph g = Sincro.nube(datos);
                        String u = g.grande(f.i);
                        byte[] x = u == null ? null : g.imagen(u);
                        if (x != null) b = BitmapFactory.decodeByteArray(x, 0, x.length);
                    }
                    if (b == null && video == null) error = "No se puede ver.";
                } catch (IOException | RuntimeException e) {
                    error = e instanceof Fallo ? e.getMessage() : "No se ha podido cargar.";
                }
                final Bitmap img = b;
                final String vid = video, mal = error;
                h.post(new Runnable() {
                    @Override
                    public void run() {
                        if (mia != n[0] || !d.isShowing()) return;
                        if (img != null && !"detalle".equals(v.getTag())) v.setImageBitmap(img);
                        if (mal != null) t.setText(f.nombre() + "\n" + mal);
                        if (vid != null) video(c, l, n, d, vid);
                    }
                });
            }
        }).start();
    }

    private void video(final FrameLayout c, final List<Foto> l, final int[] n, final Dialog d, String vid) {
        final VideoView p = new VideoView(a);
        final MediaController mc = new MediaController(d.getContext());
        p.setMediaController(mc);
        p.setOnTouchListener(new View.OnTouchListener() {
            private float x, y;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    x = e.getX();
                    y = e.getY();
                } else if (e.getAction() == MotionEvent.ACTION_UP) {
                    float dx = e.getX() - x, dy = e.getY() - y;
                    int s = Pinta.dp(a, 60);
                    if (dy > 2 * s && Math.abs(dx) < dy) d.dismiss();
                    else if (Math.abs(dx) > s && Math.abs(dx) > Math.abs(dy)) pasa(c, l, n, d, dx < 0 ? 1 : -1);
                    else if (mc.isShowing()) mc.hide();
                    else mc.show();
                }
                return true;
            }
        });
        c.addView(p, 1, new FrameLayout.LayoutParams(-1, -1, Gravity.CENTER));
        p.setVideoURI(Uri.parse(vid));
        p.start();
    }

    /** Al ampliar una foto de OneDrive se trae la original, para verla con detalle. No se queda en el móvil. */
    private void detalle(final Foto f, final FrameLayout c, final int[] n, final int mia, final Dialog d) {
        if (!Sincro.redVale(a, "wifi") && !Sincro.redVale(a, datos.red())) return;
        new Thread(new Runnable() {
            @Override
            public void run() {
                File x = null;
                try {
                    Graph.Item i = f.i;
                    if (i.tam == 0 && i.unidad == null) i = Sincro.nube(datos).ficha(i.id);
                    if (i == null || i.tam == 0 || i.tam > 40L << 20) return;
                    x = Compartir.trae(a, Sincro.nube(datos), i);
                    final Bitmap b = deArchivo(x, 3600);
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            View v = c.getChildAt(0);
                            if (mia != n[0] || !d.isShowing() || !(v instanceof Lupa)) return;
                            v.setTag("detalle");
                            ((Lupa) v).setImageBitmap(b);
                        }
                    });
                } catch (IOException | RuntimeException e) {
                    // Se queda la que ya se ve.
                } finally {
                    if (x != null) {
                        x.delete();
                        x.getParentFile().delete();
                    }
                }
            }
        }).start();
    }
}
