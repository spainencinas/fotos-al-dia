package es.fotosaldia;

import com.sun.net.httpserver.*;
import org.json.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;

/** Pruebas del motor contra un OneDrive de mentira. */
public final class Pruebas {
    static class N { String id, nombre, padre; byte[] b; int v = 1; String fecha = "2024-01-01T00:00:00Z"; }

    static class Falso implements HttpHandler {
        volatile boolean sinOrden; volatile String comp; volatile int niega; final Map<String, N> n = new ConcurrentHashMap<>();
        final Map<String, Object[]> ses = new ConcurrentHashMap<>();
        final AtomicInteger ids = new AtomicInteger(), movidas = new AtomicInteger(), pet = new AtomicInteger();
        final AtomicInteger falla = new AtomicInteger(), corta = new AtomicInteger();
        volatile boolean sinHash, lleno; volatile String oculta; volatile int recuerda; final Map<String, N> reciclaje = new ConcurrentHashMap<>(); volatile String fugas = ""; int pagina = 3; String url;
        List<String> borradas = new CopyOnWriteArrayList<>();
        N crea(String p, String nom, byte[] b) { N x = new N(); x.id = "I" + ids.incrementAndGet(); x.padre = p; x.nombre = nom; x.b = b; n.put(x.id, x); return x; }
        N hijo(String p, String nom) { for (N x : n.values()) if (p.equals(x.padre) && x.nombre.equalsIgnoreCase(nom)) return x; return null; }
        N ruta(String r) { N x = n.get("root"); for (String p : r.split("/")) if (!p.isEmpty() && x != null) x = hijo(x.id, p); return x; }
        JSONObject j(N x) throws Exception {
            JSONObject o = new JSONObject().put("id", x.id).put("name", x.nombre).put("size", x.b == null ? 0 : x.b.length)
                    .put("parentReference", new JSONObject().put("id", x.padre)).put("eTag", "e" + x.v).put("cTag", "c" + x.v).put("fileSystemInfo", new JSONObject().put("lastModifiedDateTime", x.fecha));
            if (x.b == null) o.put("folder", new JSONObject());
            else { Hash h = new Hash(); h.suma(x.b, x.b.length); o.put("file", sinHash ? new JSONObject() : new JSONObject().put("hashes", new JSONObject().put("quickXorHash", h.fin()))); }
            return o;
        }
        public void handle(HttpExchange e) throws IOException {
            try { va(e); } catch (IOException x) { } catch (Exception x) { x.printStackTrace(); r(e, 500, new JSONObject()); } finally { e.close(); }
        }
        void r(HttpExchange e, int c, JSONObject o) throws IOException { byte[] b = o.toString().getBytes("UTF-8"); if (c == 204) { e.sendResponseHeaders(c, -1); return; } e.sendResponseHeaders(c, b.length); e.getResponseBody().write(b); }
        void va(HttpExchange e) throws Exception {
            pet.incrementAndGet();
            String m = e.getRequestHeaders().getFirst("X-Metodo") != null ? "PATCH" : e.getRequestMethod(), p = e.getRequestURI().getPath(), aut = e.getRequestHeaders().getFirst("Authorization");
            byte[] cu = e.getRequestBody().readAllBytes();
            if (p.startsWith("/cdn/")) { if (aut != null) fugas += "cdn "; N x = n.get(p.substring(5)); e.sendResponseHeaders(200, x.b.length); e.getResponseBody().write(x.b); return; }
            if (p.startsWith("/up/")) {
                if (aut != null) fugas += "up ";
                Object[] s = ses.get(p); if (s == null) { r(e, 404, new JSONObject()); return; }
                ByteArrayOutputStream a = (ByteArrayOutputStream) s[0];
                if (m.equals("PUT")) {
                    String[] c = e.getRequestHeaders().getFirst("Content-Range").substring(6).split("[-/]");
                    if (Long.parseLong(c[0]) != a.size()) { r(e, 416, new JSONObject()); return; }
                    if (corta.get() > 0 && a.size() > 0 && corta.getAndDecrement() > 0) { r(e, 503, new JSONObject()); return; }
                    a.write(cu);
                    if (a.size() == Long.parseLong(c[2])) {
                        N x = s[3] == null ? hijo((String) s[1], (String) s[2]) : (N) s[3];
                        if (x != null && s[3] == null) { r(e, 409, new JSONObject()); return; }
                        if (x == null) x = crea((String) s[1], (String) s[2], null); else x.v++;
                        x.b = a.toByteArray(); x.fecha = (String) s[4]; ses.remove(p); r(e, 201, j(x)); return;
                    }
                }
                r(e, m.equals("PUT") ? 202 : 200, new JSONObject().put("nextExpectedRanges", new JSONArray().put(a.size() + "-"))); return;
            }
            if (!"Bearer bueno".equals(aut)) { r(e, 401, new JSONObject()); return; }
            if (falla.get() > 0 && falla.getAndDecrement() > 0) { e.getResponseHeaders().add("Retry-After", "1"); r(e, 429, new JSONObject()); return; }
            boolean aj = false;
            if (p.startsWith("/shares/")) {
                if (!"redeemSharingLink".equals(e.getRequestHeaders().getFirst("Prefer"))) { r(e, 400, new JSONObject()); return; }
                String en = new String(Base64.getUrlDecoder().decode(p.substring(10, p.length() - 10)), "UTF-8"); N x = en.startsWith("https://1drv.ms/f/") ? n.get(en.substring(18)) : null;
                if (x == null || niega == 2) { r(e, 403, new JSONObject()); return; } JSONObject b = j(x); b.getJSONObject("parentReference").put("driveId", "D1"); r(e, 200, b); return;
            }
            if (p.startsWith("/drives/D1/")) { p = "/me/drive" + p.substring(10); aj = true; if (niega == 2 || niega == 1 && !m.equals("GET")) { r(e, 403, new JSONObject()); return; } }
            else if (comp != null && !p.equals("/me/drive")) fugas += m + " " + p + " ";
            if (p.equals("/me/drive")) { r(e, 200, new JSONObject().put("id", "MIA")); return; }
            p = p.substring("/me/drive".length());
            if (aj) { String q = p.startsWith("/items/") ? p.substring(7).split("[:/]")[0] : "root"; N z = n.get(q); while (z != null && !z.id.equals(comp)) z = z.padre == null ? null : n.get(z.padre); if (z == null && n.containsKey(q)) { fugas += "fuera " + p + " "; r(e, 403, new JSONObject()); return; } }
            boolean ses1 = p.endsWith("/createUploadSession"); if (ses1) p = p.substring(0, p.length() - 20);
            N x; String nuevo = null, padre = null; boolean hijos = p.endsWith("/children"), cont = p.endsWith("/content");
            if (hijos) p = p.substring(0, p.length() - 9); if (cont) p = p.substring(0, p.length() - 8);
            if (p.equals("/root")) x = n.get("root");
            else if (p.startsWith("/root:/")) x = ruta(p.substring(7, p.length() - 1));
            else { String q = p.substring(7); int k = q.indexOf(":/"); if (k > 0) { padre = q.substring(0, k); nuevo = q.substring(k + 2, q.length() - 1); for (int b; (b = nuevo.indexOf('/')) > 0; ) { N y = padre == null ? null : hijo(padre, nuevo.substring(0, b)); padre = y == null ? "no" : y.id; nuevo = nuevo.substring(b + 1); } x = hijo(padre, nuevo); } else { x = n.get(q); if (x == null && recuerda > 0 && m.equals("GET") && !hijos && !cont) { x = reciclaje.get(q); if (x != null) { JSONObject b = j(x); if (recuerda == 1) b.put("deleted", new JSONObject().put("state", "softdeleted")); r(e, 200, b); return; } } } }
            String im = e.getRequestHeaders().getFirst("If-Match");
            if (im != null && x != null && !im.equals("e" + x.v)) { r(e, 412, new JSONObject()); return; }
            if (ses1) {
                if (lleno) { r(e, 507, new JSONObject()); return; }
                if (nuevo != null && x != null) { r(e, 409, new JSONObject()); return; }
                String u = "/up/" + ids.incrementAndGet(); String f = new JSONObject(new String(cu, "UTF-8")).getJSONObject("item").getJSONObject("fileSystemInfo").getString("lastModifiedDateTime");
                ses.put(u, new Object[]{new ByteArrayOutputStream(), padre, nuevo, nuevo == null ? x : null, f});
                r(e, 200, new JSONObject().put("uploadUrl", url + u)); return;
            }
            if (x == null) { r(e, 404, new JSONObject()); return; }
            if (cont) { e.getResponseHeaders().add("Location", url + "/cdn/" + x.id); e.sendResponseHeaders(302, -1); return; }
            if (m.equals("PATCH")) {
                JSONObject c = new JSONObject(new String(cu, "UTF-8")); String np = c.getJSONObject("parentReference").getString("id"), nn = c.optString("name", x.nombre);
                if (!n.containsKey(np)) { r(e, 404, new JSONObject()); return; }
                N y = hijo(np, nn); if (y != null && y != x) { r(e, 409, new JSONObject()); return; }
                x.padre = np; x.nombre = nn; movidas.incrementAndGet(); r(e, 200, j(x)); return; }
            if (m.equals("DELETE")) { n.remove(x.id); borradas.add(x.nombre); r(e, 204, null == null ? new JSONObject() : null); return; }
            if (hijos && m.equals("POST")) { String nom = new JSONObject(new String(cu, "UTF-8")).getString("name"); if (hijo(x.id, nom) != null) r(e, 409, new JSONObject()); else r(e, 201, j(crea(x.id, nom, null))); return; }
            if (hijos) { if (sinOrden && e.getRequestURI().getQuery().contains("$orderby")) { r(e, 400, new JSONObject()); return; }
                List<N> l = new ArrayList<>(); for (N y : n.values()) if (x.id.equals(y.padre) && !y.id.equals(oculta)) l.add(y);
                l.sort(Comparator.comparing(y -> y.id));
                String q = e.getRequestURI().getQuery(); int d = q.contains("salto=") ? Integer.parseInt(q.replaceAll(".*salto=(\\d+).*", "$1")) : 0;
                JSONArray a = new JSONArray(); for (int k = d; k < Math.min(l.size(), d + pagina); k++) a.put(j(l.get(k)));
                JSONObject o = new JSONObject().put("value", a); if (d + pagina < l.size()) o.put("@odata.nextLink", url + (aj ? "/drives/D1" : "/me/drive") + "/items/" + x.id + "/children?salto=" + (d + pagina));
                r(e, 200, o); return;
            }
            r(e, 200, j(x));
        }
    }

    static class Mem implements Motor.Estado, Cola.Libreta, Papelera.Fechas {
        Map<String, Long> fe = new ConcurrentHashMap<>(); public Map<String, Long> fechas() { return new HashMap<>(fe); } public void fecha(String i, long c) { fe.put(i, c); } public void sinFecha(String i) { fe.remove(i); }
        List<Cola.Orden> co = new ArrayList<>(); Map<Long, String> fa = new HashMap<>();
        public List<Cola.Orden> ordenes() { List<Cola.Orden> l = new ArrayList<>(); for (Cola.Orden o : co) if (!fa.containsKey(o.n)) l.add(o); return l; }
        public void hecha(long n) { co.removeIf(o -> o.n == n); }
        public void falla(long n, String e) { fa.put(n, e); }
        public String[] porId(String id) { for (String a : m.keySet()) for (Map.Entry<String, Motor.Fila> e : m.get(a).entrySet()) if (e.getValue().id.equals(id)) return new String[]{a, e.getKey()}; return null; }
        Map<String, Map<String, Motor.Fila>> m = new ConcurrentHashMap<>(); Map<String, String> s = new ConcurrentHashMap<>();
        public Set<String> albumes() { return new HashSet<>(m.keySet()); }
        public synchronized Map<String, Motor.Fila> filas(String a) { return new HashMap<>(m.getOrDefault(a, new HashMap<>())); }
        public synchronized void guarda(String a, String k, Motor.Fila f) { m.computeIfAbsent(a, z -> new HashMap<>()).put(k, f); }
        public synchronized void quita(String a, String k) { Map<String, Motor.Fila> x = m.get(a); if (x != null) { x.remove(k); if (x.isEmpty()) m.remove(a); } }
        public void olvida(String a) { m.remove(a); }
        public String lee(String k) { return s.get(k); }
        public void guarda(String k, String u) { if (u == null) s.remove(k); else s.put(k, u); }
    }

    static Falso o; static Mem st; static Path t; static boolean nuevos = true, borrados = true; static Set<String> mano = new HashSet<>(), no = new HashSet<>();
    static Map<String, Integer> resp = new HashMap<>(); static AtomicBoolean sigue = new AtomicBoolean(true); static int bien; static long reciente = 0;
    static final String R = "Imágenes/Mis álbumes";

    static void ok(boolean c, String q) { if (!c) throw new AssertionError(q); bien++; }
    static void es(Object a, Object b, String q) { ok(Objects.equals(a, b), q + ": esperaba " + b + " y sale " + a); }
    static byte[] by(int s, int n) { byte[] b = new byte[n]; new Random(s).nextBytes(b); return b; }
    static File pon(String r, int s, int n) throws Exception { Path p = t.resolve(r); Files.createDirectories(p.getParent()); Files.write(p, by(s, n)); p.toFile().setLastModified(1600000000000L + s * 1000L); return p.toFile(); }
    static N nube(String r) { return o.ruta(R + "/" + r); }
    static Motor.Resultado va() {
        boolean[] caducado = {true};
        Graph g = g();
        Motor m = new Motor(g, new Movil(t.toFile()), st, (a, h, n) -> {}); m.borrados = borrados; m.respuestas = resp; m.reciente = reciente; m.protegida = prot; if (pap) m.papelera = pap(g); m.diario = diario;
        return m.sincroniza(R, eleccion());
    }
    static Motor.Eleccion eleccion() {
        return new Motor.Eleccion() {
            public boolean elegido(String a) { return mano.contains(a) || nuevos && !no.contains(a); }
            public boolean borra(String a) { return !guarda.contains(a); }
            public String carpeta(String a) { return plano ? nom.carpeta(a) : a; }
            public String album(String c) { return plano ? nom.album(c) : c; }
            public boolean decidido(String a) { return elegido(a) || no.contains(a); }
            public Set<String> aMano() { return mano; } };
    }
    static boolean pap, prot, plano; static Nombres nom = new Nombres(); static Set<String> guarda = new HashSet<>(); static final String P = "Imágenes/Papelera/Mis álbumes"; static Papelera pap(Graph g) { return new Papelera(g, st, st, P); }
    static void papelera() throws Exception {
        nuevo(); pap = true; for (int i = 0; i < 8; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 100 + i); va();
        Files.delete(t.resolve("DCIM/Camera/a1.jpg")); o.n.remove(nube("DCIM/Camera/a2.jpg").id); N ar = o.crea("root", "Archivo", null); nube("DCIM/Camera/a3.jpg").padre = ar.id;
        Motor.Resultado r = va(); es(r.problemas, new ArrayList<>(), "pap"); es(r.borradasNube + "/" + r.borradasMovil, "1/2", "pap n");
        ok(Arrays.equals(o.ruta(P + "/DCIM/Camera/a1.jpg").b, by(1, 101)) && Arrays.equals(o.ruta(P + "/DCIM/Camera/a2.jpg").b, by(2, 102)), "en la papelera"); ok(o.ruta(P + "/DCIM/Camera/a3.jpg") == null && o.ruta("Archivo/a3.jpg") != null, "la movida no");
        es(m(t).papelera().size(), 1, "solo la movida en el móvil"); es(o.borradas.size(), 0, "nada borrado del todo"); quieto("pap");
        pon("DCIM/Camera/a1.jpg", 11, 60); va(); Files.delete(t.resolve("DCIM/Camera/a1.jpg")); va(); ok(o.ruta(P + "/DCIM/Camera/a1 (2).jpg") != null, "mismo nombre dos veces");
        long h = System.currentTimeMillis(); N suelta = o.crea(o.ruta(P + "/DCIM").id, "x.jpg", by(5, 5)); es(st.fe.size(), 3, "fechas"); es(pap(g()).caduca(h), 0, "recientes"); es(st.fe.size(), 4, "la desconocida empieza a contar");
        st.fe.put(suelta.id, h + 1000L); es(pap(g()).caduca(h + 364L * 86400000), 0, "364 días"); st.fe.put(suelta.id, h + 5L * 86400000); prot = true; int bo = o.borradas.size(); N fuera = o.ruta(P + "/DCIM/Camera/a2.jpg"); String pf = fuera.padre; Graph gg = g(); Graph.Item fi = gg.ficha(fuera.id); fuera.padre = ar.id; ok(!gg.borraCaducada(fi, pf) && o.n.containsKey(fuera.id), "sacada de la papelera: no se toca"); fuera.padre = pf;
        es(pap(g()).caduca(h + 367L * 86400000), 3, "un año, aun protegida"); es(o.borradas.size(), bo + 3, "solo esas"); prot = false; ok(o.ruta(P + "/DCIM/x.jpg") != null, "la nueva sigue"); es(st.fe.size(), 1, "fechas limpias"); quieto("pap 2");
        N dn = o.ruta(P + "/DCIM/x.jpg"); Cola.Orden c = new Cola.Orden(); c.n = ++on; c.mover = true; c.nombre = "x.jpg"; c.id = dn.id; c.ruta = R + "/DCIM/Nuevo"; st.co.add(c); cola(null); r = va(); es(r.bajadas.get(), 1, "recuperar de la papelera"); ok(t.resolve("DCIM/Nuevo/x.jpg").toFile().exists(), "vuelve al móvil");
        for (N y : new ArrayList<>(o.n.values())) if (y.padre != null && y.padre.equals(nube("DCIM/Camera").id)) o.n.remove(y.id); r = va(); es(r.frenos.size(), 1, "freno con papelera");
        nuevo(); prot = true; for (int i = 0; i < 20; i++) pon("DCIM/A/a" + i + ".jpg", i, 100 + i); va(); for (int i = 0; i < 15; i++) Files.delete(t.resolve("DCIM/A/a" + i + ".jpg")); o.n.remove(nube("DCIM/A/a19.jpg").id);
        r = va(); es(r.frenos.size(), 0, "protegida sin freno"); es(r.borradasNube + "/" + r.borradasMovil + "/" + r.bajadas.get(), "0/1/0", "protegida"); ok(nube("DCIM/A/a3.jpg") != null, "sigue en OneDrive"); quieto("protegida");
        List<Graph.Item> ca = g().camino(R + "/DCIM"); es(ca.size(), 4, "camino"); es(ca.get(3).nombre, "DCIM", "camino fin"); ok(g().camino("nada/x") == null, "camino no"); prot = pap = false;
    }
    static Graph g() {
        boolean[] caducado = {true};
        Graph g = new Graph(o.url, ren -> { if (ren) caducado[0] = false; return caducado[0] ? "viejo" : "bueno"; }, () -> sigue.get()) { void metodo(HttpURLConnection c, String m) throws IOException { if (m.equals("PATCH")) { c.setRequestMethod("POST"); c.setRequestProperty("X-Metodo", m); } else c.setRequestMethod(m); } }; g.espera = 5; g.puedeBorrar = !prot; return g;
    }
    static long on; static void orden(boolean mover, String album, String nombre, String id, N d) { Cola.Orden x = new Cola.Orden(); x.n = ++on; x.mover = mover; x.album = album; x.nombre = nombre; x.id = id; x.destino = d.id; st.co.add(x); }
    static Cola cola(String para) { Cola c = new Cola(g(), new Movil(t.toFile()), st, st); c.diario = diario; String p = c.procesa((a, h, n) -> {}); ok(para == null ? p == null : p != null && p.contains(para), "cola " + p); return c; }
    static void visor() throws Exception {
        nuevo(); for (int i = 0; i < 40; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 100 + i); va();
        N ar = o.crea("root", "Archivo", null), an = o.crea(ar.id, "2024", null), lu = o.crea(an.id, "Cádiz", null), ga = o.crea(ar.id, "2025", null); o.crea(lu.id, "a1.jpg", by(77, 50));
        o.movidas.set(0); int sub = o.ids.get();
        for (int i = 0; i < 30; i++) orden(true, "DCIM/Camera", "a" + i + ".jpg", null, lu); // Mover muchas del móvil: sin volver a subir y sin freno
        es(cola(null).hechas, 30, "movidas"); es(o.ids.get(), sub, "sin subir otra vez"); es(o.movidas.get(), 30, "patch");
        ok(Arrays.equals(o.ruta("Archivo/2024/Cádiz/a1.jpg").b, by(77, 50)) && Arrays.equals(o.ruta("Archivo/2024/Cádiz/a1 (2).jpg").b, by(1, 101)), "nombre repetido"); ok(nube("DCIM/Camera/a5.jpg") == null && !t.resolve("DCIM/Camera/a5.jpg").toFile().exists(), "fuera de la galería"); es(m(t).papelera().size(), 30, "papelera");
        Motor.Resultado r = va(); es(r.frenos.size(), 0, "sin freno"); quieto("tras mover"); es(o.borradas.size(), 0, "nada borrado");
        orden(true, null, "a35.jpg", nube("DCIM/Camera/a35.jpg").id, lu); orden(true, null, "a6.jpg", o.ruta("Archivo/2024/Cádiz/a6.jpg").id, ga); cola(null); // Desde OneDrive
        ok(!t.resolve("DCIM/Camera/a35.jpg").toFile().exists() && o.ruta("Archivo/2025/a6.jpg") != null && o.ruta("Archivo/2024/Cádiz/a6.jpg") == null, "desde OneDrive"); quieto("desde OneDrive");
        pon("Pictures/Suelta/s.jpg", 500, 999); no.add("Pictures/Suelta"); orden(false, "Pictures/Suelta", "s.jpg", null, lu); cola(null); ok(t.resolve("Pictures/Suelta/s.jpg").toFile().exists() && Arrays.equals(o.ruta("Archivo/2024/Cádiz/s.jpg").b, by(500, 999)), "copiar");
        int an2 = o.n.size(); orden(true, "Pictures/Suelta", "s.jpg", null, lu); cola(null); es(o.n.size(), an2, "ya estaba: no se duplica"); ok(!t.resolve("Pictures/Suelta/s.jpg").toFile().exists(), "movida");
        pon("DCIM/Camera/a36.jpg", 600, 70); orden(true, "DCIM/Camera", "a36.jpg", null, ga); cola(null); ok(Arrays.equals(o.ruta("Archivo/2025/a36.jpg").b, by(600, 70)), "cambiada en el móvil: se sube la nueva"); r = va(); es(r.bajadas.get(), 1, "la vieja de OneDrive vuelve, no se borra"); quieto("cambiada");
        orden(true, "DCIM/Camera", "noexiste.jpg", null, ga); orden(true, "DCIM/Camera", "a37.jpg", null, new N() {{ id = "Inada"; }}); orden(true, "DCIM/Camera", "a38.jpg", null, ga); Cola c = cola(null); es(c.hechas, 1, "sigue con las demás"); es(st.fa.size(), 2, "fallos"); ok(t.resolve("DCIM/Camera/a37.jpg").toFile().exists() && nube("DCIM/Camera/a37.jpg") != null, "intacta"); st.co.clear();
        orden(true, "DCIM/Camera", "a39.jpg", null, ga); sigue.set(false); cola("Parada"); es(st.co.size(), 1, "queda en la cola"); sigue.set(true); cola(null); quieto("cola reanudada");
        N a38 = o.ruta("Archivo/2025/a38.jpg"); N cam = nube("DCIM/Camera"); N a37 = nube("DCIM/Camera/a37.jpg"); a37.padre = lu.id; r = va(); es(r.borradasMovil, 1, "movida desde la web: sale de la galería"); ok(a38 != null && cam != null, "resto");
        nuevo(); nuevos = false; mano.add("DCIM/A"); pon("DCIM/A/x.jpg", 1, 10); va(); N rr = o.ruta(R); N v = o.crea(rr.id, "Boda", null); o.crea(v.id, "b.jpg", by(1, 9)); r = va(); es(r.nuevos.toString(), "[Boda]", "álbum nuevo en OneDrive"); es(r.bajadas.get(), 0, "sin preguntar no se baja"); no.add("Boda"); r = va(); es(r.nuevos.size(), 0, "dicho que no");
        Graph.Pagina p = g().pagina(g().ficha(rr.id), null); es(p.items.size(), 2, "página"); ok(p.items.get(0).carpeta, "carpeta"); ok(g().ficha("Inada") == null && g().hijo(rr.id, "nada") == null, "404");
    }
    static void quieto(String q) { int a = o.ids.get(); Motor.Resultado r = va(); es(r.parada, null, q); es(r.subidas.get() + r.bajadas.get() + r.borradasMovil + r.borradasNube, 0, q + " (segunda vez, nada)"); es(o.ids.get(), a, q + " ids"); es(r.problemas, new ArrayList<>(), q); }
    static void nuevo() throws Exception { t = Files.createTempDirectory("movil"); st = new Mem(); o.n.clear(); o.ses.clear(); o.borradas.clear(); N r = o.crea(null, "root", null); o.n.remove(r.id); r.id = "root"; o.n.put("root", r); nuevos = borrados = true; mano.clear(); no.clear(); resp = new HashMap<>(); sigue.set(true); reciente = 0; o.sinHash = o.lleno = false; }

    public static void main(String[] z) { try { todo(); } catch (Throwable e) { e.printStackTrace(); System.exit(1); } }
    static void todo() throws Exception {
        for (int n : new int[]{0, 1, 159, 160, 161, 5000}) { Hash h = new Hash(); byte[] b = by(7, n); int c = Math.min(n, 77); h.suma(b, c); h.suma(Arrays.copyOfRange(b, c, n), n - c); System.out.println("H " + Base64.getEncoder().encodeToString(b) + " " + h.fin()); }
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0); o = new Falso(); o.url = "http://127.0.0.1:" + s.getAddress().getPort(); s.createContext("/", o); s.setExecutor(Executors.newCachedThreadPool()); s.start();

        nuevo(); // Primera subida, con nombres raros, páginas y límite de peticiones
        for (int i = 0; i < 9; i++) pon("DCIM/Camera/f" + i + ".jpg", i, 1000 + i);
        pon("Pictures/Niña & Yo #1/año 50%+.heic", 50, 3000); pon("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/w.jpg", 51, 99); pon("DCIM/Camera/notas.txt", 1, 5);
        pon("Pictures/.oculta/x.jpg", 1, 5); pon("Android/data/z/x.jpg", 1, 5); pon("DCIM/Camera/.trashed-1-a.jpg", 1, 5); pon("Priv/.nomedia", 1, 1); pon("Priv/a.jpg", 1, 5);
        o.falla.set(3); Motor.Resultado r = va(); es(r.parada, null, "1"); es(r.problemas, new ArrayList<>(), "1"); es(r.subidas.get(), 11, "subidas");
        ok(Arrays.equals(nube("Pictures/Niña & Yo #1/año 50%+.heic").b, by(50, 3000)), "contenido"); es(nube("DCIM/Camera/f3.jpg").fecha, Graph.fecha(1600000003000L), "fecha"); quieto("1");

        o.crea(nube("DCIM/Camera").id, "Nueva.JPG", by(90, 777)); N v = o.crea(nube("Pictures").id, "Viaje", null); o.crea(v.id, "v.mp4", by(91, 9000)); // Bajar y álbum nuevo en OneDrive
        r = va(); es(r.bajadas.get(), 2, "bajadas"); ok(Arrays.equals(Files.readAllBytes(t.resolve("Pictures/Viaje/v.mp4")), by(91, 9000)), "v"); es(t.resolve("Pictures/Viaje/v.mp4").toFile().lastModified(), Graph.fecha("2024-01-01T00:00:00Z"), "fecha bajada"); quieto("2");

        Files.delete(t.resolve("DCIM/Camera/f1.jpg")); o.n.remove(nube("DCIM/Camera/f2.jpg").id); // Borrar en cada lado
        r = va(); es(r.borradasNube, 1, "bn"); es(r.borradasMovil, 1, "bm"); ok(nube("DCIM/Camera/f1.jpg") == null && !t.resolve("DCIM/Camera/f2.jpg").toFile().exists(), "borradas");
        Movil m = new Movil(t.toFile()); es(m.papelera().size(), 1, "papelera"); es(m.papelera().get(0).ruta, "DCIM/Camera/f2.jpg", "ruta"); quieto("3");
        m.recupera(m.papelera().get(0)); r = va(); es(r.subidas.get(), 1, "recuperada"); ok(nube("DCIM/Camera/f2.jpg") != null && m.papelera().isEmpty(), "vuelve"); quieto("4");

        pon("DCIM/Camera/f3.jpg", 103, 1003); N x = nube("DCIM/Camera/f4.jpg"); x.b = by(104, 1004); x.v++; // Editar en cada lado
        r = va(); es(r.subidas.get() + "/" + r.bajadas.get(), "1/1", "editadas"); ok(Arrays.equals(nube("DCIM/Camera/f3.jpg").b, by(103, 1003)) && Arrays.equals(Files.readAllBytes(t.resolve("DCIM/Camera/f4.jpg")), by(104, 1004)), "contenido"); es(m.papelera().size(), 1, "la anterior, a la papelera"); quieto("5");
        pon("DCIM/Camera/f5.jpg", 205, 50); x = nube("DCIM/Camera/f5.jpg"); x.b = by(305, 60); x.v++; // Editar en los dos: se guardan las dos
        r = va(); ok(Arrays.equals(nube("DCIM/Camera/f5 (móvil).jpg").b, by(205, 50)) && Arrays.equals(Files.readAllBytes(t.resolve("DCIM/Camera/f5.jpg")), by(305, 60)), "conflicto"); quieto("6");
        Files.delete(t.resolve("DCIM/Camera/f6.jpg")); x = nube("DCIM/Camera/f6.jpg"); x.b = by(306, 60); x.v++; // Borrada aquí y cambiada allí: gana la cambiada
        r = va(); es(r.bajadas.get(), 1, "borrada-cambiada"); quieto("7");
        t.resolve("DCIM/Camera/f7.jpg").toFile().setLastModified(1700000000000L); r = va(); es(r.subidas.get(), 0, "solo fecha"); quieto("8");

        nuevo(); // Frenos: carpeta del móvil vaciada
        for (int i = 0; i < 30; i++) pon("DCIM/Camera/g" + i + ".jpg", i, 100 + i); va(); quieto("9");
        for (int i = 0; i < 30; i++) Files.delete(t.resolve("DCIM/Camera/g" + i + ".jpg")); Files.delete(t.resolve("DCIM/Camera"));
        r = va(); es(o.borradas.size(), 0, "freno"); es(r.frenos.get(0).faltanMovil, 30, "freno n"); r = va(); es(r.frenos.size(), 1, "sigue frenado");
        resp.put("dcim/camera", -1); r = va(); es(r.bajadas.get(), 30, "recuperadas"); resp.clear(); quieto("10");
        N cam = nube("DCIM/Camera"); for (N y : new ArrayList<>(o.n.values())) if (cam.id.equals(y.padre)) o.n.remove(y.id); o.n.remove(cam.id); // Carpeta borrada en OneDrive
        r = va(); es(r.frenos.get(0).faltanNube, 30, "freno nube"); es(m(t).papelera().size(), 0, "nada tirado"); resp.put("dcim/camera", 20); r = va(); es(r.frenos.size(), 1, "aceptó menos"); resp.put("dcim/camera", 30); r = va(); es(r.borradasMovil, 30, "aceptado"); es(m(t).papelera().size(), 30, "papelera 30"); resp.clear(); quieto("11");
        nuevo(); for (int i = 0; i < 5; i++) pon("DCIM/A/g" + i + ".jpg", i, 100); va(); o.n.remove(o.ruta(R).id); r = va(); ok(r.parada != null && r.parada.contains("No encuentro"), "sin carpeta"); es(new Movil(t.toFile()).fotos("DCIM/A").size(), 5, "intactas");

        nuevo(); borrados = false; guarda.add("DCIM/A"); for (int i = 0; i < 3; i++) pon("DCIM/A/g" + i + ".jpg", i, 100); va(); Files.delete(t.resolve("DCIM/A/g0.jpg")); quieto("sin borrados"); guarda.clear(); ok(nube("DCIM/A/g0.jpg") != null, "queda en la nube");
        nuevo(); for (int i = 0; i < 3; i++) { pon("DCIM/A/g" + i + ".jpg", i, 100); pon("DCIM/B/g" + i + ".jpg", i, 100); } no.add("DCIM/B"); r = va(); es(r.subidas.get(), 3, "no elegido"); // Quitar y volver a poner no borra
        no.add("DCIM/A"); va(); Files.delete(t.resolve("DCIM/A/g0.jpg")); no.clear(); r = va(); es(r.borradasNube, 0, "olvidado"); es(r.bajadas.get(), 1, "vuelve");

        nuevo(); for (int i = 0; i < 4; i++) pon("DCIM/A/g" + i + ".jpg", i, 100); va(); st = new Mem(); quieto("restaurado sin memoria"); es(st.m.get("dcim/a").size(), 4, "emparejadas"); // Tras restaurar la copia
        st = new Mem(); o.sinHash = true; va(); quieto("sin huella");
        x = nube("DCIM/A/g1.jpg"); x.b = by(900, 100); x.v++; r = va(); es(r.bajadas.get(), 1, "cambio sin huella"); quieto("sin huella 2");

        nuevo(); int G = Graph.TROZO * 3 + 12345; pon("DCIM/A/video.mp4", 1, G); o.corta.set(2); r = va(); es(r.subidas.get(), 1, "vídeo con cortes"); ok(Arrays.equals(nube("DCIM/A/video.mp4").b, by(1, G)), "vídeo"); quieto("vídeo");
        nuevo(); pon("DCIM/A/video.mp4", 1, G); o.corta.set(99); r = va(); es(r.subidas.get(), 0, "cortada"); es(st.s.size(), 1, "sesión guardada"); o.corta.set(0); int ss = o.ses.size(); r = va(); es(r.subidas.get(), 1, "reanudada"); es(ss, 1, "misma sesión"); es(st.s.size(), 0, "limpia"); quieto("reanudada");
        st.s.clear(); pon("DCIM/A/v2.mp4", 2, G); o.corta.set(99); va(); o.corta.set(0); o.ses.clear(); r = va(); es(r.subidas.get(), 1, "sesión caducada");

        nuevo(); o.lleno = true; pon("DCIM/A/a.jpg", 1, 10); r = va(); ok(r.parada.contains("lleno"), "lleno"); o.lleno = false; sigue.set(false); r = va(); ok(r.parada.startsWith("Parada"), "parar"); sigue.set(true);
        reciente = 15000; t.resolve("DCIM/A/a.jpg").toFile().setLastModified(System.currentTimeMillis()); r = va(); es(r.subidas.get(), 0, "recién hecha");
        nuevo(); mano.add("Pictures/Solo nube"); nuevos = false; pon("DCIM/A/a.jpg", 1, 10); r = va(); es(r.subidas.get(), 0, "solo a mano"); es(r.parada, null, "vacío");
        nuevo(); N ra = o.crea("root", "Imágenes", null), rb = o.crea(ra.id, "Mis álbumes", null), pr = o.crea(rb.id, ".FotosAlDia", null); o.crea(pr.id, "p.jpg", by(1, 9)); r = va(); es(r.bajadas.get(), 0, "ruta propia");
        ok(!Movil.rutaBuena("../x") && !Movil.rutaBuena("a/../b") && !Movil.rutaBuena("/etc") && !Movil.rutaBuena("Android/data/x") && !Movil.rutaBuena("a\\b") && Movil.rutaBuena("DCIM/Camera") && Movil.rutaBuena("Android/media/com.whatsapp/x"), "rutas");
        es(o.fugas, "", "permiso solo a Graph");

        visor(); papelera(); mudanza(); quedaba(); rastro(); borradas(); cortes(); reciclaje(); compartida(); ordenes(); historial(); cuentas(); sueltos(); caras(); es(o.fugas, "", "permiso solo a Graph 2");
        String c = Copia.cierra("{\"a\":\"ñ\"}", "clave larga ñ".toCharArray()); es(Copia.abre(c, "clave larga ñ".toCharArray()), "{\"a\":\"ñ\"}", "copia"); ok(!c.contains("ñ"), "cifrada");
        for (String mala : new String[]{"otra", ""}) try { Copia.abre(c, mala.isEmpty() ? "x".toCharArray() : mala.toCharArray()); ok(false, "mala"); } catch (IOException e) { bien++; }
        try { Copia.abre("hola", "x".toCharArray()); ok(false, "no copia"); } catch (IOException e) { bien++; }
        System.out.println("BIEN " + bien); s.stop(0); System.exit(0);
    }
    static float[] cara(long s, float[] base, float r) { Random z = new Random(s); float[] v = new float[128]; for (int i = 0; i < 128; i++) v[i] = (float) z.nextGaussian() * r / 11.3f + (base == null ? 0 : base[i]); return Reconocedor.normal(v); }
    static Set<Long> ids(Long... l) { return new TreeSet<>(Arrays.asList(l)); }
    static Buscador.Consulta q(String f) throws Exception { Map<String, Set<Long>> p = new LinkedHashMap<>(), g = new LinkedHashMap<>(); p.put("Periquito Pérez", ids(1L)); p.put("Ana López", ids(2L)); p.put("Ana Ruiz", ids(3L)); g.put("Familia", ids(1L, 2L)); g.put("Familia política", ids(3L)); return Buscador.entiende(f, p, g, new java.text.SimpleDateFormat("yyyy-MM-dd").parse("2026-12-27").getTime()); }
    static void ve() throws Exception { Set<String> s = new HashSet<>(m(t).albumes().keySet()); nom.conoce(s); s.addAll(st.albumes()); Mudanza u = new Mudanza(g(), nom, s, (a, h, n) -> {}); u.haz(R); u.haz(P); }
    static void mudanza() throws Exception {
        Nombres n = new Nombres(); es(n.carpeta("DCIM/Camera"), "Camera", "nombre"); es(n.carpeta("Pictures/Viaje"), "Viaje", "nombre 2"); es(n.carpeta("DCIM/Viaje"), "Viaje (DCIM)", "repetido"); es(n.carpeta("dcim/camera"), "Camera", "mayúsculas"); es(n.album("viaje"), "Pictures/Viaje", "al revés"); es(n.album("Boda"), "DCIM/Boda", "nuevo de OneDrive"); es(n.carpeta("DCIM/Boda"), "Boda", "ida y vuelta");
        String W = "Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images";
        for (int corte = -1; corte < 14; corte++) { // Cortada en cualquier momento, acaba igual.
            nuevo(); pap = true; plano = false; nom = new Nombres(); guarda.clear();
            for (int i = 0; i < 25; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 100 + i); for (int i = 0; i < 4; i++) { pon(W + "/w" + i + ".jpg", 50 + i, 90); pon("Pictures/Viaje/v" + i + ".jpg", 60 + i, 90); pon("DCIM/Viaje/v" + i + ".jpg", 70 + i, 90); pon("DCIM/suelta" + i + ".jpg", 80 + i, 90); }
            Files.delete(pon("DCIM/Camera/borrada.jpg", 99, 99).toPath()); pon("DCIM/Camera/borrada.jpg", 99, 99); va(); Files.delete(t.resolve("DCIM/Camera/borrada.jpg")); va(); ok(o.ruta(P + "/DCIM/Camera/borrada.jpg") != null, "papelera vieja");
            Set<String> ids = new TreeSet<>(), antes = new TreeSet<>(); for (N x : o.n.values()) if (x.b != null) ids.add(x.id + Arrays.hashCode(x.b)); int bo = o.borradas.size(); Map<String, Long> fe = new HashMap<>(st.fe);
            plano = true;
            if (corte >= 0) { final int[] q = {corte}; Set<String> s = new HashSet<>(m(t).albumes().keySet()); nom.conoce(s); Graph gg = new Graph(o.url, z -> "bueno", () -> true) { void metodo(HttpURLConnection c, String me) throws IOException { if (me.equals("PATCH") || me.equals("DELETE")) { if (q[0]-- <= 0) throw new Fallo(-1, true, "Parada"); } if (me.equals("PATCH")) { c.setRequestMethod("POST"); c.setRequestProperty("X-Metodo", me); } else c.setRequestMethod(me); } }; try { Mudanza u = new Mudanza(gg, nom, s, (a, h, k) -> {}); u.haz(R); u.haz(P); } catch (Fallo f) { es(f.getMessage(), "Parada", "corte"); } }
            prot = true; ve(); prot = false; Set<String> desp = new TreeSet<>(); for (N x : o.n.values()) if (x.b != null) desp.add(x.id + Arrays.hashCode(x.b)); es(desp, ids, "ninguna perdida ni repetida, corte " + corte);
            ok(Arrays.equals(nube("Camera/a3.jpg").b, by(3, 103)) && nube("WhatsApp Images/w1.jpg") != null && nube("DCIM/suelta1.jpg") != null && nube("Viaje/v1.jpg") != null && o.ruta(P + "/Camera/borrada.jpg") != null, "en su álbum"); ok(nube("DCIM/Camera") == null && nube("Pictures") == null && nube("Android") == null && o.ruta(P + "/DCIM") == null, "sin rutas viejas");
            int otro = 0; for (N x : o.n.values()) if (x.nombre.startsWith("Viaje")) otro++; es(otro, 2, "dos álbumes con el mismo nombre"); es(st.fe, fe, "fechas de papelera"); for (String b : o.borradas.subList(bo, o.borradas.size())) ok(!Movil.esFoto(b), "solo carpetas vacías");
            quieto("tras ordenar, nada que subir ni bajar"); es(va().frenos.size(), 0, "sin freno"); int mo = o.movidas.get(); ve(); es(o.movidas.get(), mo, "segunda vez, nada");
        }
        Files.delete(t.resolve("DCIM/Camera/a1.jpg")); pon("DCIM/Camera/nueva.jpg", 7, 77); Motor.Resultado r = va(); ok(nube("Camera/nueva.jpg") != null && o.ruta(P + "/Camera/a1.jpg") != null, "sigue plano"); N bo = o.crea(o.ruta(R).id, "Boda", null); o.crea(bo.id, "b.jpg", by(4, 44)); va(); ok(t.resolve("DCIM/Boda/b.jpg").toFile().exists(), "álbum de OneDrive a la galería"); quieto("plano");
        N ex = o.crea(bo.id, "Extra", null); o.crea(ex.id, "e.jpg", by(5, 45)); ve(); ok(nube("Boda/Extra/e.jpg") != null, "lo que ordena el usuario no se toca"); va(); st = new Mem(); nom = new Nombres(); r = va(); es(r.subidas.get(), 0, "reinstalada: no se repite"); pap = plano = false;
    }
    static void quedaba() throws Exception { // Mucho subido con las rutas de antes, y otra tanda después de haber ordenado.
        nuevo(); plano = false; nom = new Nombres(); String[] l = {"2026 Uno", "2026 Dos", "Camera", "CAMPO", "VIAJE", "VIAJE 2026", "Trabajo", "Screenshots"};
        for (String x : l) for (int i = 0; i < 5; i++) pon("DCIM/" + x + "/f" + i + ".jpg", x.hashCode() % 1000 + i, 80 + i); for (int i = 0; i < 5; i++) { pon("Download/d" + i + ".jpg", 700 + i, 70); pon("Pictures/WeChat/e" + i + ".jpg", 710 + i, 70); pon("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images/w" + i + ".jpg", 720 + i, 70); pon("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Video/w" + i + ".mp4", 730 + i, 70); }
        va(); ok(Mudanza.haceFalta(g(), R), "hace falta"); plano = true; prot = true; ve(); prot = false; ok(!Mudanza.haceFalta(g(), R), "ya no");
        Set<String> hay = new TreeSet<>(); for (N x : o.n.values()) if (o.ruta(R).id.equals(x.padre)) hay.add(x.nombre); Set<String> bien = new TreeSet<>(Arrays.asList(l)); bien.addAll(Arrays.asList("Download", "WeChat", "WhatsApp Images", "WhatsApp Video")); es(hay, bien, "solo álbumes"); quieto("ordenado");
        N dc = o.crea(o.ruta(R).id, "DCIM", null), ca = o.crea(dc.id, "Camera", null); o.crea(ca.id, "tarde.jpg", by(9, 99)); ok(Mudanza.haceFalta(g(), R), "vuelve a hacer falta"); ve(); ok(nube("Camera/tarde.jpg") != null && nube("DCIM") == null, "se junta con su álbum"); Motor.Resultado r = va(); es(r.bajadas.get() + "/" + r.subidas.get(), "1/0", "solo la que faltaba"); quieto("otra vez ordenado"); plano = false;
    }
    static void rastro() throws Exception { // Cambian el nombre de la carpeta principal en OneDrive.
        nuevo(); plano = pap = true; nom = new Nombres(); for (int i = 0; i < 12; i++) { pon("DCIM/Camera/a" + i + ".jpg", i, 60 + i); pon("Pictures/Viaje/v" + i + ".jpg", 30 + i, 60 + i); } va(); Files.delete(t.resolve("DCIM/Camera/a0.jpg")); va(); ok(o.ruta(P + "/Camera/a0.jpg") != null, "en la papelera");
        N rr = o.ruta(R), base = o.ruta("Imágenes"); es(Rastro.busca(g(), st, nom), R, "sin cambios"); base.nombre = "IMAGENES"; o.crea("root", "Imágenes", null);
        Motor.Resultado r = va(); ok(r.parada != null && r.borradasMovil == 0, "la de antes: se para sin tocar nada"); String nueva = Rastro.busca(g(), st, nom); es(nueva, "IMAGENES/Mis álbumes", "la encuentra");
        N pv = o.ruta("IMAGENES/Papelera"); pv.padre = o.ruta("Imágenes").id; Rastro.papelera(g(), P, "IMAGENES/Papelera/Mis álbumes"); ok(o.ruta("IMAGENES/Papelera/Mis álbumes/Camera/a0.jpg") != null && o.ruta("Imágenes") == null, "la papelera la sigue"); ok(o.ruta(nueva).id.equals(rr.id), "la misma carpeta");
        o.n.remove(rr.id); es(Rastro.busca(g(), st, nom), null, "si se ha borrado, no se inventa otra");
        nuevo(); nom = new Nombres(); for (int i = 0; i < 12; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 60 + i); va(); final N cam = nube("Camera"), a3 = nube("Camera/a3.jpg"); // Lista de OneDrive con retraso
        o.oculta = a3.id; r = va(); es(r.borradasMovil, 0, "sigue allí: no se quita del móvil"); ok(t.resolve("DCIM/Camera/a3.jpg").toFile().exists(), "sigue en el móvil"); o.oculta = null; quieto("retraso"); o.n.remove(a3.id); ap.clear(); r = va(); es(ap.size(), 1, "explicado"); ok(ap.get(0).contains("a3.jpg") && ap.get(0).contains("Se ha borrado"), "motivo"); plano = pap = false;
    }
    static void borradas() throws Exception {
        nuevo(); Movil m = m(t); pon("DCIM/Camera/a.jpg", 1, 50); m.tira(t.resolve("DCIM/Camera/a.jpg").toFile(), "DCIM/Camera"); es(m.papelera().size(), 1, "una"); es(m.papelera().get(0).ruta, "DCIM/Camera/a.jpg", "con su nombre"); ok(!Movil.esFoto(m.papelera().get(0).archivo.getName()), "no parece una foto");
        pon(".FotosAlDia/papelera/1700000000000/DCIM/Camera/vieja.jpg", 2, 60); m.escondeBorradas(); es(m.papelera().size(), 2, "dos"); for (Movil.Tirada x : m.papelera()) ok(x.archivo.getName().endsWith(".jpg.borrada") && x.ruta.endsWith(".jpg"), "escondida"); m.escondeBorradas(); es(m.papelera().size(), 2, "otra vez, igual");
        for (Movil.Tirada x : m.papelera()) m.recupera(x); ok(Arrays.equals(Files.readAllBytes(t.resolve("DCIM/Camera/a.jpg")), by(1, 50)) && Arrays.equals(Files.readAllBytes(t.resolve("DCIM/Camera/vieja.jpg")), by(2, 60)) && m.papelera().isEmpty(), "vuelven con su nombre");
    }
    static void cortes() throws Exception { // Cerrar la app de golpe (por ejemplo, al actualizarse) en cualquier momento.
        ok(Turno.entra(1000) && !Turno.reserva(1000), "sincronizando no se actualiza"); Turno.sale(); ok(Turno.reserva(1000) && !Turno.entra(2000), "actualizando no se sincroniza"); ok(Turno.entra(1000 + 11 * 60000), "la reserva caduca"); Turno.sale(); Turno.reserva(5000000); Turno.libera(); ok(Turno.entra(5000001), "liberado"); Turno.sale();
        int G = Graph.TROZO * 2 + 777;
        for (int corte = 1; corte < 600; corte += corte < 40 ? 1 : 13) {
            nuevo(); pon("DCIM/Camera/v.mp4", 1, G); pon("DCIM/Camera/a.jpg", 2, 5000); N c = o.crea(o.crea(o.crea(o.crea("root", "Imágenes", null).id, "Mis álbumes", null).id, "DCIM", null).id, "Camera", null); o.crea(c.id, "n.mp4", by(3, 400000)); o.crea(c.id, "m.jpg", by(4, 6000));
            final int[] q = {corte}; Graph.Control k = () -> { synchronized (q) { return q[0]-- > 0; } }; // Se corta tras tantos pasos, sin avisar a nadie.
            Graph g = new Graph(o.url, z -> "bueno", k); g.espera = 5; Motor mo = new Motor(g, m(t), st, (a, h, n) -> {}); mo.reciente = 0; mo.sincroniza(R, eleccion());
            for (Map.Entry<String, Motor.Fila> e : st.filas("dcim/camera").entrySet()) { File f = t.resolve("DCIM/Camera/" + e.getValue().nombre).toFile(); N x = nube("DCIM/Camera/" + e.getValue().nombre); ok(f.exists() && x != null && Arrays.equals(Files.readAllBytes(f.toPath()), x.b), "solo consta lo que está entero en los dos lados"); }
            for (String n : new String[]{"n.mp4", "m.jpg"}) { File f = t.resolve("DCIM/Camera/" + n).toFile(); ok(!f.exists() || f.length() == nube("DCIM/Camera/" + n).b.length, "nada a medias en la galería"); }
            if (corte % 3 == 0) st.m.clear(); // Peor aún: se corta justo antes de apuntarlo.
            Motor.Resultado r = va(); es(r.parada, null, "sigue " + corte); ok(Arrays.equals(nube("DCIM/Camera/v.mp4").b, by(1, G)) && Arrays.equals(nube("DCIM/Camera/a.jpg").b, by(2, 5000)) && Arrays.equals(Files.readAllBytes(t.resolve("DCIM/Camera/n.mp4")), by(3, 400000)), "acaba bien"); es(m(t).fotos("DCIM/Camera").size(), 4, "sin repetidas"); quieto("corte " + corte);
        }
    }
    static void reciclaje() throws Exception {
        for (int modo = 0; modo < 3; modo++) {
            nuevo(); plano = pap = true; nom = new Nombres(); o.recuerda = modo; o.reciclaje.clear(); for (int i = 0; i < 40; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 60 + i); va();
            for (String x : new String[]{"a3.jpg", "a4.jpg"}) { N q = nube("Camera/" + x); o.n.remove(q.id); o.reciclaje.put(q.id, q); }
            N mv = nube("Camera/a5.jpg"), ar = o.crea("root", "Archivo", null); mv.padre = ar.id;
            Motor.Resultado r = va(); es(r.borradasMovil, 3, "se quitan del móvil, modo " + modo); ok(!t.resolve("DCIM/Camera/a3.jpg").toFile().exists() && !t.resolve("DCIM/Camera/a4.jpg").toFile().exists() && !t.resolve("DCIM/Camera/a5.jpg").toFile().exists(), "fuera de la galería");
            ok(o.ruta(P + "/Camera/a3.jpg") != null && Arrays.equals(o.ruta(P + "/Camera/a4.jpg").b, by(4, 64)), "en la papelera de OneDrive, modo " + modo); ok(o.ruta(P + "/Camera/a5.jpg") == null, "la archivada, no"); quieto("reciclaje " + modo);
            N a7 = nube("Camera/a7.jpg"); o.oculta = a7.id; r = va(); es(r.borradasMovil, 0, "lista con retraso: no se toca"); o.oculta = null; quieto("retraso " + modo);
        }
        o.recuerda = 0; plano = pap = false;
    }
    static Graph gc(String id) { return g().comparte("D1", id); }
    static Motor.Resultado vc(N s) { Graph g = gc(s.id); g.puedeBorrar = false; Motor m = new Motor(g, new Movil(t.toFile()), st, (a, h, n) -> {}); m.reciente = 0; m.protegida = false; m.respuestas = resp; m.aparte = "Papelera"; m.papelera = new Papelera(g, st, st, "Papelera"); return m.sincroniza("", eleccion()); }
    static void quietoc(N s, String q) { Motor.Resultado r = vc(s); es(r.parada + "/" + (r.subidas.get() + r.bajadas.get() + r.borradasMovil + r.borradasNube) + r.problemas + r.nuevos, "null/0[][]", q); }
    static void compartida() throws Exception {
        nuevo(); plano = true; nom = new Nombres(); N f = o.crea("root", "FOTOS DE MOVILES", null), papa = o.crea(f.id, "MOVIL PAPA", null), cp = o.crea(papa.id, "Camera", null), s = o.crea(f.id, "MOVIL MAMA", null); o.crea(cp.id, "de papa.jpg", by(1, 50)); nuevos = false; mano.add("DCIM/Camera"); mano.add("DCIM/Viaje");
        es(Graph.enlace("Mira: https://1drv.ms/f/s!Abc-_12?e=x1 gracias"), "https://1drv.ms/f/s!Abc-_12?e=x1", "enlace"); es(Graph.enlace("https://malo.com/https1drv.ms/f/x"), null, "otro sitio"); es(Graph.enlace("http://1drv.ms/f/x"), null, "sin cifrar"); es(Graph.enlace("https://1drv.ms.malo.com/f/x"), null, "parecido");
        Graph.Item i = g().compartida("https://1drv.ms/f/" + s.id); es(i.id + i.unidad + i.nombre, s.id + "D1MOVIL MAMA", "encontrada"); try { g().compartida("https://1drv.ms/f/nada"); ok(false, "entró"); } catch (Fallo x) { ok(x.getMessage().contains("no deja abrir"), "sin permiso"); }
        o.comp = s.id; ok(gc(s.id).creaRuta("Papelera") != null && o.hijo(s.id, "Papelera") != null, "papelera dentro"); for (int k = 0; k < 12; k++) { pon("DCIM/Camera/a" + k + ".jpg", k, 100 + k); pon("DCIM/Viaje/v" + k + ".jpg", 30 + k, 6000000 / (k + 1)); }
        Motor.Resultado r = vc(s); es(r.parada, null, "compartida"); es(r.subidas.get(), 24, "subidas"); N c = o.hijo(s.id, "Camera"); ok(Arrays.equals(o.hijo(c.id, "a3.jpg").b, by(3, 103)), "contenido"); quietoc(s, "compartida 2");
        Files.delete(t.resolve("DCIM/Camera/a1.jpg")); N a2 = o.hijo(c.id, "a2.jpg"); o.n.remove(a2.id); o.crea(c.id, "nueva.jpg", by(77, 88)); r = vc(s); es(r.borradasNube + "/" + r.borradasMovil + "/" + r.bajadas.get(), "1/1/1", "cambios"); N pa = o.hijo(o.hijo(s.id, "Papelera").id, "Camera"); ok(o.hijo(pa.id, "a1.jpg") != null && o.hijo(pa.id, "a2.jpg") != null, "a la papelera de dentro"); quietoc(s, "la papelera no es un álbum");
        es(vc(s).nuevos, new ArrayList<>(), "sin álbumes de más"); ok(!t.resolve("DCIM/Papelera").toFile().exists(), "no baja la papelera"); Graph.Item sub = gc(s.id).camino("Papelera/Camera").get(2); es(sub.id, pa.id, "camino"); es(gc(s.id).carpeta("/Papelera/Camera").id, pa.id, "con barra"); es(gc(s.id).creaRuta("/Camera").id, c.id, "recuperar");
        int antes = o.n.size(); o.niega = 2; r = vc(s); ok(r.parada != null && r.parada.contains("No he tocado nada"), "sin acceso se para: " + r.parada); es(r.borradasMovil, 0, "no quita nada"); ok(t.resolve("DCIM/Camera/a3.jpg").toFile().exists(), "sigue en el móvil"); o.niega = 1; pon("DCIM/Camera/z.jpg", 9, 9); r = vc(s); es(r.subidas.get(), 0, "solo lectura"); ok(r.problemas.toString().contains("Puede editar"), "lo explica " + r.problemas); es(o.n.size(), antes, "intacto"); o.niega = 0; es(vc(s).subidas.get(), 1, "al volver el permiso");
        N guardada = o.n.remove(s.id); r = vc(s); ok(r.parada != null, "carpeta borrada"); es(r.borradasMovil, 0, "borrada: el móvil no se toca"); o.n.put(s.id, guardada); quietoc(s, "recuperada"); es(o.n.values().stream().filter(x -> cp.id.equals(x.padre)).count(), 1L, "lo de papá, igual"); es(o.borradas.size(), 0, "nada borrado");
        nom = new Nombres(); es(nom.carpeta("Pictures/Papelera"), "Papelera (álbum)", "álbum que se llama Papelera"); o.comp = null; plano = false; nuevos = true; mano.clear();
    }
    static String en(String f) { Ordenes.Orden x = Ordenes.entiende(f); return x.ano + "|" + x.mes + "|" + x.resto + "|" + x.nombre + (x.copiar ? "|copia" : ""); }
    static void ordenes() throws Exception {
        es(en("Guárdalas en enero de 2027 con el nombre Cumpleaños de Ana"), "2027|1|[]|CUMPLEAÑOS DE ANA", "frase"); es(en("guarda las fotos en 2026 barra diciembre y llámalas Día de Navidad."), "2026|12|[]|DÍA DE NAVIDAD", "barra"); es(en("Cumpleaños de Ana"), "null|0|[]|CUMPLEAÑOS DE ANA", "solo nombre");
        es(en("llámalas Cena de empresa y guárdalas en la carpeta Trabajo"), "null|0|[TRABAJO]|CENA DE EMPRESA", "al revés"); es(en("Guárdalas en la carpeta Navarra dentro de 2026"), "2026|0|[NAVARRA]|null", "dentro"); es(en("muévelas a 2026 diciembre Día de Navidad con nombre Regalos"), "2026|12|[DÍA DE NAVIDAD]|REGALOS", "tres niveles");
        es(en("cópialas en Golf"), "null|0|[GOLF]|null|copia", "copiar"); es(en("guárdalas por fecha con el nombre Playa"), "null|0|[]|PLAYA", "por fecha"); es(en("en la carpeta Mayores que se llamen Boda: \"Luis/Eva\""), "null|0|[MAYORES]|BODA LUIS EVA", "signos"); es(en("ponles de nombre Excursión y guárdalas en marzo"), "null|3|[]|EXCURSIÓN", "ponles nombre"); es(en("guárdalas en el álbum Navarra de 2026"), "2026|0|[NAVARRA]|null", "año al final"); es(en("Marzo en flor"), "null|0|[]|MARZO EN FLOR", "nombre con mes");
        es(en("guardar esta diciembre del 2020 llamarlas Alejandrita y serie"), "2020|12|[]|ALEJANDRITA Y SERIE", "sin «en»"); es(en("guardar fotos 2026 Navarra"), "2026|0|[NAVARRA]|null", "sin «en», año"); es(en("guardar en diciembre de 2026 y que se llame Ana y Luis"), "2026|12|[]|ANA Y LUIS", "nombre con y");
        List<String> oi = Arrays.asList("guardar en diciembre del 2020 llamarlas Ana y serie", "guardar en diciembre del 2026 llamarlas Ana y serie", "guardar en diciembre del 2026 llamarlas Ana y Sérgio"); Set<String> a26x = new HashSet<>(Arrays.asList("2026")); es(Ordenes.mejor(oi, new HashSet<>(Arrays.asList("sergio")), a26x), 2, "conocido"); es(Ordenes.mejor(oi, new HashSet<>(), a26x), 1, "el año de las fotos"); es(Ordenes.mejor(Arrays.asList("Playa", "Plaza"), new HashSet<>(), a26x), 0, "empate"); Ordenes.Orden ca = Ordenes.entiende(oi.get(0)); Ordenes.cambiaAno(ca, "2026"); es(ca.ano + ca.mes + ca.entero, "202612diciembre del 2026", "cambiar el año");
        java.text.SimpleDateFormat z = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm"); es(z.format(new Date(Ordenes.cuando("20270101_195220.jpg", 0, 5))), "2027-01-01 19:52", "fecha del nombre"); es(z.format(new Date(Ordenes.cuando("IMG-20261225-WA0012.jpg", 0, 5))), "2026-12-25 12:00", "WhatsApp"); es(Ordenes.cuando("foto.jpg", 0, 5), 5L, "del archivo"); es(Ordenes.cuando("1234567890123.jpg", 0, 5), 5L, "no es fecha"); es(Ordenes.mes(z.parse("2027-01-01 10:00").getTime()), "Enero de 2027", "mes");
        nuevo(); N c = o.crea("root", "FOTOS CASA", null), a27 = o.crea(c.id, "2027", null), a26 = o.crea(c.id, "2026", null), en = o.crea(a27.id, "1 ENERO", null), di = o.crea(a26.id, "12 DICIEMBRE", null), nav = o.crea(di.id, "DIA DE NAVIDAD", null), m = o.crea("root", "MOVILES", null), pa = o.crea(m.id, "PAPA", null), al = o.crea(pa.id, "2026 NAVARRA", null), cam = o.crea(pa.id, "Camera", null); o.crea(c.id, "2025", null);
        es(Ordenes.Sitios.archivo(g()), "FOTOS CASA", "encuentra el archivo"); o.crea(en.id, "CUMPLEAÑOS DE ANA (03).jpg", by(1, 5)); List<String> n = Arrays.asList("20270101_195015.jpg", "20270101_195019.MP4"); long d1 = Ordenes.cuando(n.get(0), 0, 0); List<Long> f = Arrays.asList(d1, d1 + 4000);
        String[][] q = {{"Cumpleaños de Ana", "FOTOS CASA/2027/1 ENERO", "[CUMPLEAÑOS DE ANA (04).jpg, CUMPLEAÑOS DE ANA (05).mp4]", "[]"}, {"guárdalas en la carpeta día de navidad dentro de diciembre de 2026", "FOTOS CASA/2026/12 DICIEMBRE/DIA DE NAVIDAD", n.toString(), "[]"}, {"guárdalas en Navarra 2026", "MOVILES/PAPA/2026 NAVARRA", n.toString(), "[]"}, {"guárdalas en febrero con el nombre Nieve", "FOTOS CASA/2027/2 FEBRERO", "[NIEVE (01).jpg, NIEVE (02).mp4]", "[FOTOS CASA/2027/2 FEBRERO]"}, {"guárdalas en la carpeta Amigos", "FOTOS CASA/AMIGOS", n.toString(), "[FOTOS CASA/AMIGOS]"}};
        for (String[] x : q) { Ordenes.Plan p = new Ordenes.Sitios(g(), "FOTOS CASA", "MOVILES/PAPA", "").plan(Ordenes.entiende(x[0]), n, f); es(p.rutas.get(0), x[1], x[0]); es(p.nombres.toString(), x[2], x[0]); es(p.nuevas.toString(), x[3], x[0]); }
        nuevo(); mano.add("DCIM/Camera"); for (int i = 0; i < 6; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 90 + i); va(); pon("DCIM/Camera/b.jpg", 40, 77); ap.clear();
        for (String w : new String[]{"a1.jpg", "b.jpg"}) { Cola.Orden x = new Cola.Orden(); x.n = ++on; x.mover = true; x.album = "DCIM/Camera"; x.nombre = w; x.ruta = "CASA/2027/1 ENERO"; x.nuevo = w.equals("b.jpg") ? "FIESTA (02).jpg" : "FIESTA (01).jpg"; st.co.add(x); } Cola.Orden x = new Cola.Orden(); x.n = ++on; x.mover = true; x.id = nube("DCIM/Camera/a2.jpg").id; x.nombre = "a2.jpg"; x.ruta = "CASA/2027/1 ENERO"; x.nuevo = "FIESTA (03).jpg"; st.co.add(x);
        cola(null); ok(Arrays.equals(o.ruta("CASA/2027/1 ENERO/FIESTA (01).jpg").b, by(1, 91)) && Arrays.equals(o.ruta("CASA/2027/1 ENERO/FIESTA (02).jpg").b, by(40, 77)) && Arrays.equals(o.ruta("CASA/2027/1 ENERO/FIESTA (03).jpg").b, by(2, 92)), "guardadas con su nombre"); for (String w : new String[]{"a1", "a2", "b"}) ok(!t.resolve("DCIM/Camera/" + w + ".jpg").toFile().exists(), "sale de la galería " + w); ok(ap.toString().contains("con el nombre «FIESTA (03).jpg»"), "historial"); quieto("guardadas");
        o.sinOrden = true; Graph.Pagina pg = g().pagina(g().carpeta("CASA/2027/1 ENERO"), null, "name desc"); es(pg.items.size(), 3, "sin orden, igual"); o.sinOrden = false; es(g().pagina(g().carpeta("CASA/2027/1 ENERO"), null, "name desc").items.size(), 3, "con orden");
        nuevo(); mano.add("DCIM/Camera"); for (int i = 0; i < 9; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 90 + i); va(); o.n.remove(nube("DCIM/Camera/a1.jpg").id); for (int i = 0; i < 9; i++) o.crea(nube("DCIM/Camera").id, "n" + i + ".jpg", by(60 + i, 500)); ap.clear(); va(); ok(ap.get(0).startsWith("2|") && ap.size() == 10, "lo que sale, antes de las descargas"); mano.clear();
    }
    static List<String> ap = new CopyOnWriteArrayList<>(); static Historial.Diario diario = (k, a, n, q, z) -> ap.add(k + "|" + a + "|" + n + "|" + q + "|" + z);
    static String ap() { List<String> l = new ArrayList<>(ap); Collections.sort(l); ap.clear(); return l.toString(); }
    static Historial.Sesion ses(long fin, String como, int... n) { Historial.Sesion s = new Historial.Sesion(); s.inicio = fin; s.fin = fin; s.como = como; for (int i = 0; i < n.length; i++) s.n[i] = n[i]; return s; }
    static void historial() throws Exception {
        nuevo(); pap = plano = true; nom = new Nombres(); ap.clear(); for (int i = 0; i < 9; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 100 + i); Motor.Resultado r = va(); es(ap.size(), r.subidas.get(), "una línea por subida"); ok(ap().startsWith("[0|DCIM/Camera/a0.jpg".replace("/a0", "|a0") + "|null|100,"), "subidas"); va(); es(ap(), "[]", "sin cambios no apunta nada");
        pon("DCIM/Camera/a0.jpg", 70, 170); Files.delete(t.resolve("DCIM/Camera/a1.jpg")); N b = nube("Camera/a2.jpg"); o.n.remove(b.id); N c = nube("Camera/a3.jpg"); c.b = by(71, 171); c.v++; o.crea(nube("Camera").id, "n.jpg", by(72, 172)); N ar = o.crea("root", "Archivo", null); nube("Camera/a4.jpg").padre = ar.id;
        r = va(); es(ap(), "[0|DCIM/Camera|a0.jpg|Había cambiado en el móvil|170, 1|DCIM/Camera|a3.jpg|Había cambiado en OneDrive|171, 1|DCIM/Camera|n.jpg|null|172, 2|DCIM/Camera|a2.jpg|Se ha borrado en OneDrive|102, 2|DCIM/Camera|a4.jpg|En OneDrive se ha cambiado de carpeta|104, 3|DCIM/Camera|a1.jpg|Ya no estaba en el móvil|101]", "cada movimiento, con su motivo");
        es(r.subidas.get() + "/" + r.bajadas.get() + "/" + r.borradasMovil + "/" + r.borradasNube, "1/2/2/1", "las cuentas coinciden"); st.fe.put(o.ruta(P + "/Camera/a1.jpg").id, 1L); Papelera p = pap(g()); p.diario = diario; es(p.caduca(System.currentTimeMillis()), 1, "caduca"); es(ap(), "[6||a1.jpg|Llevaba más de un año en la papelera|101]", "caducada");
        nuevos = false; no.add("DCIM/Camera"); va(); es(ap(), "[5|DCIM/Camera|Camera (no sincronizado)|El álbum ya no se sincroniza|0]", "soltado"); no.clear(); mano.add("DCIM/Camera"); va(); es(ap(), "[5|DCIM/Camera|Camera|El álbum se vuelve a sincronizar|0]", "vuelto"); pap = plano = false; nuevos = true; mano.clear();
        long h = new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm").parse("2027-01-01 15:00").getTime(); Historial.Sesion v = ses(h, null); ok(Historial.juntar(v, ses(h + 1, null)), "dos sin cambios"); ok(!Historial.juntar(null, v) && !Historial.juntar(ses(h, null, 1), v) && !Historial.juntar(v, ses(h, null, 0, 2)) && !Historial.juntar(v, ses(h, "x")) && !Historial.juntar(ses(0, null), v) && Historial.juntar(ses(h, "x"), ses(h, "x")), "las demás no se juntan");
        es(Historial.resumen(v), "Sin cambios", "vacía"); es(Historial.resumen(ses(h, null, 1, 12345, 0, 2)), "1 subida · 12.345 bajadas · 2 a la papelera de OneDrive", "resumen"); es(Historial.cuando(v, h), "Hoy, 15:00", "hoy"); es(Historial.dia(h - 86400000L, h), "Ayer", "ayer, con cambio de año"); ok(Historial.dia(h - 5 * 86400000L, h).startsWith("27 de diciembre"), "antes"); v.veces = 5; es(Historial.seguidas(v, h), "5 comprobaciones seguidas; la última, hoy a las 15:00", "seguidas");
        es(Historial.duracion(400) + Historial.duracion(61000) + Historial.duracion(7500000), "menos de 1 s1 min 1 s2 h 5 min", "duración"); es(Historial.estado(ses(0, null), true) + Historial.estado(ses(0, null), false) + Historial.estado(ses(h, "x"), false), "En marchaSe cortó a mediasSin terminar", "estado");
    }
    static void cuentas() throws Exception {
        nuevo(); for (int i = 0; i < 6; i++) pon("DCIM/Camera/a" + i + ".jpg", i, 60 + i); va(); N c = nube("DCIM/Camera"); for (int i = 0; i < 4; i++) o.crea(c.id, "vieja" + i + ".jpg", by(80 + i, 100)); for (int i = 0; i < 3; i++) o.crea(c.id, "vacia" + i + ".jpg", new byte[0]); pon("DCIM/Camera/nueva.jpg", 9, 9);
        Motor.Resultado r = va(); Motor.Cuenta q = r.cuentas.get("DCIM/Camera"); es(q.movil + "/" + q.nube + "/" + q.bajar + "/" + q.subir + "/" + q.vacias + "/" + q.bytes, "7/13/4/1/3/400", "cuentas"); es(r.bajadas.get(), 4, "las vacías no se bajan"); r = va(); q = r.cuentas.get("DCIM/Camera"); es(q.movil + "/" + q.nube + "/" + q.bajar + "/" + q.subir + "/" + q.vacias, "11/14/0/0/3", "al acabar solo se diferencian en las vacías"); quieto("cuentas");
    }
    static void sueltos() throws Exception {
        String L = " (no sincronizado)"; nuevo(); plano = true; nom = new Nombres(); guarda.clear(); nuevos = false; mano.add("DCIM/Viaje"); mano.add("DCIM/Camera");
        for (int i = 0; i < 20; i++) { pon("DCIM/Viaje/v" + i + ".jpg", i, 100 + i); pon("DCIM/Camera/c" + i + ".jpg", 40 + i, 100 + i); } va(); quieto("sueltos 0"); int sub = o.ids.get();
        mano.remove("DCIM/Viaje"); no.add("DCIM/Viaje"); Motor.Resultado r = va(); es(r.problemas, new ArrayList<>(), "soltar"); ok(nube("Viaje") == null && nube("Viaje" + L + "/v3.jpg") != null && nube("Camera/c1.jpg") != null, "marcada"); es(r.nuevos, new ArrayList<>(), "no pregunta por ella"); ok(!st.m.containsKey("dcim/viaje"), "olvidado"); quieto("soltado"); es(va().nuevos, new ArrayList<>(), "sigue sin preguntar");
        Files.delete(t.resolve("DCIM/Viaje/v0.jpg")); pon("DCIM/Viaje/otra.jpg", 90, 90); va(); ok(nube("Viaje" + L + "/v0.jpg") != null && nube("Viaje" + L + "/otra.jpg") == null && nube("Viaje") == null, "suelto de verdad");
        no.clear(); mano.add("DCIM/Viaje"); r = va(); ok(nube("Viaje" + L) == null && nube("Viaje/v3.jpg") != null, "recupera el nombre"); es(r.subidas.get() + "/" + r.bajadas.get() + "/" + r.borradasNube, "1/1/0", "al volver solo copia lo que falta"); es(r.frenos.size(), 0, "sin freno"); quieto("vuelto");
        mano.remove("DCIM/Viaje"); no.add("DCIM/Viaje"); N v = o.crea(o.ruta(R).id, "Viaje" + L, null); o.crea(v.id, "v1.jpg", by(500, 5)); va(); ok(nube("Viaje") == null && nube("Viaje" + L + "/v1.jpg") != null && nube("Viaje" + L + "/v1 (2).jpg") != null, "si ya había una, se juntan sin pisar"); quieto("juntas");
        N b = o.crea(o.ruta(R).id, "Boda", null); o.crea(b.id, "b.jpg", by(1, 9)); no.add("DCIM/Boda"); va(); ok(nube("Boda/b.jpg") != null && nube("Boda" + L) == null, "la hecha en OneDrive no se renombra");
        mano.clear(); no.add("DCIM/Camera"); va(); ok(nube("Camera" + L + "/c1.jpg") != null && st.m.isEmpty(), "todos fuera"); es(o.borradas.stream().filter(Movil::esFoto).count(), 0L, "ninguna foto borrada"); plano = false; nuevos = true;
    }
    static void caras() throws Exception {
        Reconocedor r = new Reconocedor(); float[] a = cara(1, null, 1), b = cara(2, null, 1), her = Reconocedor.normal(cara(3, a, 0.9f)); for (int i = 0; i < 5; i++) { r.muestra(1, cara(10 + i, a, 0.5f)); r.muestra(2, cara(20 + i, b, 0.5f)); }
        es(r.quien(cara(30, a, 0.5f)).persona, 1L, "es a"); ok(r.quien(cara(30, a, 0.5f)).seguro, "seguro"); ok(r.quien(cara(99, null, 1)) == null, "desconocida");
        for (int i = 0; i < 5; i++) r.muestra(3, cara(40 + i, her, 0.5f)); float[] medio = Reconocedor.normal(cara(5, a, 0f)); for (int i = 0; i < 128; i++) medio[i] = a[i] + her[i]; ok(!r.quien(Reconocedor.normal(medio)).seguro, "entre hermanos, pregunta");
        r.enMonton(7, cara(50, b, 0.4f)); r.enMonton(7, cara(51, b, 0.4f)); es(r.monton(cara(52, b, 0.4f)), 7L, "montón"); es(r.monton(a), 0L, "montón nuevo");
        Buscador.Consulta c = q("Búscame las fotos de Periquito Pérez"); es(c.quienes.toString(), "[[1]]", "persona"); ok(c.palabras.isEmpty() && !c.crear, "sin restos " + c.palabras);
        es(q("fotos de ana").quienes.toString(), "[[2, 3]]", "nombre de pila"); es(q("familia política").quienes.toString(), "[[3]]", "grupo largo"); es(q("la familia en Cádiz 2024").palabras.toString(), "[cadiz]", "lugar"); es(q("la familia en Cádiz 2024").cuando, "2024", "año");
        c = q("quiero que me generes un álbum de esta persona Periquito de los últimos 3 meses"); ok(c.crear, "crear"); es(c.cuando, "últimos 3 meses", "3 meses"); ok(c.palabras.isEmpty(), "restos " + c.palabras); es(new java.text.SimpleDateFormat("yyyy-MM-dd").format(new Date(c.desde)), "2026-09-27", "desde");
        es(q("Ana López con Periquito").juntos, true, "con"); es(q("Ana López y Periquito").juntos, false, "y"); es(q("Ana López y Periquito juntos").juntos, true, "juntos"); es(q("último año").cuando, "último año", "último año"); es(q("ultimos cinco años").cuando, "últimos 5 años", "en letra"); es(q("agosto de 2023").cuando, "agosto de 2023", "mes"); ok(q("  ").vacia(), "vacía");
        List<Mejores.Candidata> l = new ArrayList<>(); Random z = new Random(4); long dia = 86400000L; for (int m = 0; m < 30; m++) for (int k = 0; k < 6; k++) { Mejores.Candidata x = new Mejores.Candidata(); x.clave = m + "-" + k; x.fecha = m * 10 * dia + k * 60000; x.dibujo = k < 3 ? m * 7919L : z.nextLong(); x.calidad = k == 1 ? 0.9f : 0.3f + k * 0.05f; l.add(x); }
        List<Mejores.Candidata> e = Mejores.elige(l, 10); es(e.size(), 10, "diez"); boolean bue = true; for (Mejores.Candidata x : e) bue &= x.clave.endsWith("-1"); ok(bue, "la mejor de cada momento"); ok(e.get(0).fecha < 40 * dia && e.get(9).fecha > 250 * dia, "repartidas");
        e = Mejores.elige(l, 60); es(e.size(), 60, "sesenta"); for (int i = 0; i < 60; i++) for (int k = 0; k < i; k++) ok(Math.abs(e.get(i).fecha - e.get(k).fecha) > dia || Long.bitCount(e.get(i).dibujo ^ e.get(k).dibujo) > 10, "sin repetidas"); es(Mejores.elige(new ArrayList<>(), 5).size(), 0, "ninguna");
        ok(Movil.camaraOWhatsApp("DCIM/Camera") && Movil.camaraOWhatsApp("Android/media/com.whatsapp/WhatsApp/Media/WhatsApp Images") && !Movil.camaraOWhatsApp("DCIM/Screenshots") && !Movil.camaraOWhatsApp("DCIM/Camera2") && !Movil.camaraOWhatsApp("Pictures/Viaje"), "cámara y WhatsApp");
        pap = true; nuevo(); guarda.add("Pictures/Viaje"); for (int i = 0; i < 5; i++) { pon("DCIM/Camera/c" + i + ".jpg", i, 50); pon("Pictures/Viaje/v" + i + ".jpg", i, 50); } va(); Files.delete(t.resolve("DCIM/Camera/c0.jpg")); Files.delete(t.resolve("Pictures/Viaje/v0.jpg")); Motor.Resultado rs = va(); es(rs.borradasNube, 1, "solo cámara"); ok(nube("Pictures/Viaje/v0.jpg") != null && nube("DCIM/Camera/c0.jpg") == null && o.ruta(P + "/DCIM/Camera/c0.jpg") != null, "a la papelera"); quieto("por álbum"); pap = false; guarda.clear();
        ok(Reconocedor.protagonismo(.4f, .4f, .5f, .45f, .9f, .8f) > .9f, "retrato"); ok(Reconocedor.protagonismo(.12f, .13f, .3f, .4f, .8f, .6f) >= Reconocedor.PROTAGONISTA, "foto de grupo"); ok(Reconocedor.protagonismo(.06f, .35f, .92f, .35f, .4f, .2f) < Reconocedor.FONDO, "al fondo"); ok(Reconocedor.protagonismo(.05f, .05f, .9f, .5f, .3f, .3f) < Reconocedor.PROTAGONISTA - .1f, "solo gente lejos");
        ok(Reconocedor.recurrente(3, 2, .1f) && !Reconocedor.recurrente(4, 1, .3f) && Reconocedor.recurrente(5, 1, .6f) && !Reconocedor.recurrente(1, 1, .9f), "recurrencia");
        prot = true; nuevo(); N x = o.crea("root", "x.jpg", by(1, 5)); try { g().borra(g().ficha(x.id)); ok(false, "borró"); } catch (Fallo f) { ok(o.n.containsKey(x.id), "protegido"); } prot = false; ok(new Motor(null, null, null, null).protegida && !new Graph("", null, null).puedeBorrar, "protegido de serie");
    }
    static Movil m(Path p) { return new Movil(p.toFile()); }
}
