package es.fotosaldia;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/** Lo que la app le pide a OneDrive. Es el único sitio, junto con Acceso, que usa internet. */
class Graph {
    interface Llave {
        /** Permiso de acceso vigente. Con renovar, pide otro aunque el guardado no haya caducado. */
        String dame(boolean renovar) throws IOException;
    }

    interface Control {
        /** Falso si hay que parar. */
        boolean seguir();
    }

    interface Subidas {
        String lee(String clave);

        void guarda(String clave, String url);
    }

    static final class Item {
        String id, nombre, etag, ctag, hash, mini, media;
        String padre;
        String unidad; // Solo si es de una carpeta que ha compartido otra persona: el OneDrive de esa persona.
        long tam, fecha, hecha; // hecha: cuándo se hizo la foto, si se sabe.
        int dentro;
        boolean carpeta, borrado;
    }

    static final class Pagina {
        final List<Item> items = new ArrayList<>();
        String sig;
    }

    private static final String SIN_ACCESO = "No puedo entrar en la carpeta compartida. No he tocado nada. Pide que te la vuelvan a compartir, con «Puede editar».";
    static final String BASE = "https://graph.microsoft.com/v1.0";
    static final int TROZO = 320 * 1024 * 16; // 5 MiB: tiene que ser múltiplo de 320 KiB.
    private static final String CAMPOS = "?$select=id,name,size,eTag,cTag,file,folder,remoteItem,parentReference,fileSystemInfo";

    private final String base;
    private final Llave llave;
    private final Control control;
    long espera = 1000;
    /** Siempre falso en la app: solo se puede borrar lo caducado de la papelera (borraCaducada). Lo cambian las pruebas. */
    boolean puedeBorrar;
    /** El OneDrive en el que se trabaja: el propio o, con una carpeta compartida, el de quien la comparte. */
    private String yo = "/me/drive";
    /** Identificador de la carpeta compartida, que hace de raíz: no se sale de ella. Null si se usa el OneDrive propio. */
    private String raiz;

    Graph(String base, Llave llave, Control control) {
        this.base = base;
        this.llave = llave;
        this.control = control;
    }

    // --- Carpeta compartida ---

    Graph comparte(String unidad, String id) {
        yo = "/drives/" + unidad;
        raiz = id;
        return this;
    }

    /** El primer enlace de OneDrive que haya en ese texto, o null. */
    static String enlace(String t) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("https://(1drv\\.ms|onedrive\\.live\\.com)/[^\\s<>\"']{3,1000}",
                java.util.regex.Pattern.CASE_INSENSITIVE).matcher(t);
        return m.find() ? m.group() : null;
    }

    /** La carpeta a la que lleva un enlace, aceptándolo en esta cuenta. */
    Item compartida(String enlace) throws IOException {
        String t;
        try {
            t = "u!" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(enlace.getBytes("UTF-8"));
            JSONObject j = pide("GET", "/shares/" + t + "/driveItem", null, null);
            Item i = item(j);
            if (!i.carpeta) throw new Fallo(0, false, "Ese enlace no es de una carpeta.");
            JSONObject p = j.optJSONObject("parentReference");
            if (i.unidad == null && p != null) i.unidad = p.isNull("driveId") ? null : p.optString("driveId", null);
            if (i.unidad == null || i.unidad.isEmpty() || i.id.isEmpty()) throw new Fallo(0, false, "OneDrive no dice dónde está esa carpeta.");
            if (i.unidad.equalsIgnoreCase(unidad().optString("id")))
                throw new Fallo(0, false, "Esa carpeta es de esta misma cuenta. En este móvil hay que entrar con la cuenta de la persona a la que se la has compartido.");
            return i;
        } catch (Fallo f) {
            if (f.codigo == 400 || f.codigo == 401 || f.codigo == 403 || f.codigo == 404 || f.codigo == 410) throw new Fallo(f.codigo, false,
                    "Microsoft no deja abrir esa carpeta con esta cuenta. Comprueba que se ha compartido con el correo de esta cuenta y que el enlace está entero.");
            throw f;
        }
    }

    /** Las carpetas de otras personas que se han añadido a «Mis archivos». */
    List<Item> compartidas() throws IOException {
        List<Item> l = new ArrayList<>();
        for (Item i : hijos("root")) if (i.carpeta && i.unidad != null) l.add(i);
        return l;
    }

    // --- Consultas ---

    JSONObject unidad() throws IOException {
        return pide("GET", "/me/drive?$select=id,owner,quota", null, null);
    }

    /** La carpeta de imágenes de la cuenta, se llame como se llame en cada idioma. */
    Item imagenes() throws IOException {
        return item(pide("GET", "/me/drive/special/photos", null, null));
    }

    /** Carpeta por su ruta desde la raíz de OneDrive, o null si no existe. */
    Item carpeta(String ruta) throws IOException {
        try {
            String r = codifica(ruta);
            if (raiz != null && r.isEmpty()) {
                Item i = item(pide("GET", yo + "/items/" + raiz, null, null)); // Entera, para saber si está borrada.
                if (!i.carpeta || i.borrado) throw new Fallo(0, true, SIN_ACCESO);
                return i;
            }
            Item i = item(pide("GET", (raiz != null ? yo + "/items/" + raiz + ":/" + r + ":" : r.isEmpty() ? yo + "/root" : yo + "/root:/" + r + ":")
                    + CAMPOS, null, null));
            return i.carpeta ? i : null;
        } catch (Fallo f) {
            if (raiz != null && codifica(ruta).isEmpty() && (f.codigo == 403 || f.codigo == 404)) throw new Fallo(f.codigo, true, SIN_ACCESO);
            if (f.codigo == 404) return null;
            throw f;
        }
    }

    List<Item> hijos(String id) throws IOException {
        List<Item> l = new ArrayList<>();
        String sig = yo + "/items/" + id + "/children" + CAMPOS + "&$top=200";
        while (sig != null) {
            JSONObject j = pide("GET", sig, null, null);
            JSONArray a = j.optJSONArray("value");
            if (a == null) throw new Fallo(0, false, "OneDrive ha contestado algo que no entiendo.");
            for (int k = 0; k < a.length(); k++) l.add(item(a.optJSONObject(k)));
            sig = j.isNull("@odata.nextLink") ? null : j.optString("@odata.nextLink", null);
        }
        return l;
    }

    /** Un trozo de carpeta con las direcciones de las miniaturas, para el visor. Sin bajar ninguna foto. */
    Pagina pagina(Item d, String sig) throws IOException {
        return pagina(d, sig, null);
    }

    /** orden: por qué campo lo da OneDrive, para que lo primero que se ve llegue en el primer trozo. Si no lo admite, da igual. */
    Pagina pagina(Item d, String sig, String orden) throws IOException {
        String u = lugar(d) + "/children?$expand=thumbnails&$top=200";
        JSONObject j;
        if (sig != null || orden == null) j = pide("GET", sig != null ? sig : u, null, null);
        else try {
            j = pide("GET", u + "&$orderby=" + orden.replace(" ", "%20"), null, null);
        } catch (Fallo f) {
            if (f.codigo != 400 && f.codigo != 501) throw f;
            j = pide("GET", u, null, null);
        }
        JSONArray a = j.optJSONArray("value");
        if (a == null) throw new Fallo(0, false, "OneDrive ha contestado algo que no entiendo.");
        Pagina p = new Pagina();
        for (int k = 0; k < a.length(); k++) {
            Item i = item(a.optJSONObject(k));
            if (i.unidad == null) i.unidad = d.unidad;
            p.items.add(i);
        }
        p.sig = j.isNull("@odata.nextLink") ? null : j.optString("@odata.nextLink", null);
        return p;
    }

    private String lugar(Item i) {
        return i.unidad == null ? yo + "/items/" + i.id : "/drives/" + i.unidad + "/items/" + i.id;
    }

    /** Cada carpeta desde la raíz hasta esa ruta, entrando también en las compartidas. Null si no existe. */
    List<Item> camino(String ruta) throws IOException {
        List<Item> l = new ArrayList<>();
        l.add(carpeta(""));
        for (String p : ruta.split("/")) {
            if (p.isEmpty()) continue;
            Item d = l.get(l.size() - 1), sig = null;
            String mas = null;
            do {
                Pagina g = pagina(d, mas);
                for (Item i : g.items) if (i.carpeta && i.nombre.equalsIgnoreCase(p)) sig = i;
                mas = g.sig;
            } while (sig == null && mas != null);
            if (sig == null) return null;
            l.add(sig);
        }
        return l;
    }

    /** El archivo por su identificador, o null si ya no está. */
    Item ficha(String id) throws IOException {
        try {
            return item(pide("GET", yo + "/items/" + id + CAMPOS, null, null));
        } catch (Fallo f) {
            if (f.codigo == 404) return null;
            throw f;
        }
    }

    /**
     * El archivo, solo si de verdad sigue en alguna carpeta. OneDrive puede contestar por uno borrado mientras está en su
     * papelera de reciclaje, así que se comprueba que su carpeta todavía lo tenga.
     */
    Item vivo(String id) throws IOException {
        Item i = ficha(id);
        if (i == null || i.borrado || i.padre == null) return null;
        Item ya = hijo(i.padre, i.nombre);
        return ya != null && ya.id.equals(id) && !ya.borrado ? i : null;
    }

    Item hijo(String padre, String nombre) throws IOException {
        try {
            return item(pide("GET", yo + "/items/" + padre + ":/" + codifica(nombre) + ":" + CAMPOS, null, null));
        } catch (Fallo f) {
            if (f.codigo == 404) return null;
            throw f;
        }
    }

    /** Lo cambia de carpeta dentro de OneDrive, sin bajarlo ni subirlo. */
    void mueve(String id, String destino, String nombre) throws IOException {
        try {
            JSONObject c = new JSONObject().put("parentReference", new JSONObject().put("id", destino));
            if (nombre != null) c.put("name", nombre);
            pide("PATCH", yo + "/items/" + id, c, null);
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Como mueve, pero si el nombre está cogido usa otro parecido. */
    void mueveLibre(String id, String nombre, String destino) throws IOException {
        for (int v = 1; ; v++) {
            try {
                mueve(id, destino, v == 1 ? null : otro(nombre, v));
                return;
            } catch (Fallo f) {
                if (f.codigo != 409 || v >= 30) throw f;
            }
        }
    }

    /** Lo cambia de carpeta y de nombre a la vez. */
    void mueveComo(String id, String nuevo, String destino) throws IOException {
        for (int v = 1; ; v++) {
            try {
                mueve(id, destino, v == 1 ? nuevo : otro(nuevo, v));
                return;
            } catch (Fallo f) {
                if (f.codigo != 409 || v >= 30) throw f;
            }
        }
    }

    /** Sube con un nombre que no esté cogido. Si la misma foto ya estaba allí, no la repite. */
    Item subeLibre(File f, String nombre, String destino, Subidas subidas) throws IOException {
        String hash = null;
        for (int v = 1; ; v++) {
            String n = v == 1 ? nombre : otro(nombre, v);
            try {
                Item i = sube(f, n, destino, null, subidas);
                if (i.hash != null && !i.hash.equals(Hash.de(f)))
                    throw new Fallo(0, false, "La copia de OneDrive no es igual. La foto sigue en el móvil.");
                return i;
            } catch (Fallo x) {
                if (x.codigo != 409 || v >= 30) throw x;
                Item ya = hijo(destino, n);
                if (hash == null) hash = Hash.de(f);
                if (ya != null && !ya.carpeta && ya.tam == f.length() && hash.equals(ya.hash)) return ya;
            }
        }
    }

    private static String otro(String n, int v) {
        return Motor.sinExt(n) + " (" + v + ")" + Motor.ext(n);
    }

    Item creaRuta(String ruta) throws IOException {
        Item i = carpeta(ruta);
        if (i != null) return i;
        i = carpeta("");
        for (String p : ruta.split("/")) if (!p.isEmpty()) i = crea(i.id, p);
        return i;
    }

    /** Un álbum de OneDrive: agrupa fotos sin copiarlas ni moverlas. Devuelve cuántas no ha admitido. */
    int album(String nombre, List<String> ids) throws IOException {
        try {
            JSONArray h = new JSONArray();
            for (String id : ids.subList(0, Math.min(50, ids.size()))) h.put(new JSONObject().put("id", id));
            String a = pide("POST", "/me/drive/bundles", new JSONObject().put("name", nombre)
                    .put("@microsoft.graph.conflictBehavior", "rename")
                    .put("bundle", new JSONObject().put("album", new JSONObject())).put("children", h), null).getString("id");
            int mal = 0;
            for (int i = 50; i < ids.size(); i++) try {
                pide("POST", "/me/drive/bundles/" + a + "/children", new JSONObject().put("id", ids.get(i)), null);
            } catch (Fallo f) {
                if (f.grave) throw f;
                mal++;
            }
            return mal;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Dirección de la miniatura de una foto suelta. */
    void miniatura(Item i) throws IOException {
        JSONArray a = pide("GET", lugar(i) + "/thumbnails", null, null).optJSONArray("value");
        JSONObject t = a == null ? null : a.optJSONObject(0);
        i.mini = direccion(t, "medium");
        i.media = direccion(t, "large");
    }

    /** Dirección de una imagen grande para verla a pantalla completa, o null si no hay. */
    String grande(Item i) throws IOException {
        JSONArray a = pide("GET", lugar(i) + "/thumbnails?select=c1600x1600,large", null, null).optJSONArray("value");
        JSONObject t = a == null ? null : a.optJSONObject(0);
        if (t == null) return null;
        JSONObject g = t.optJSONObject("c1600x1600");
        if (g == null) g = t.optJSONObject("large");
        return g == null ? null : g.optString("url", null);
    }

    /** Dirección temporal para ver un vídeo sin bajarlo entero. */
    String video(Item i) throws IOException {
        return pide("GET", lugar(i), null, null).optString("@microsoft.graph.downloadUrl", null);
    }

    /** Baja una miniatura a la memoria. No se guarda en el móvil. */
    byte[] imagen(String url) throws IOException {
        HttpURLConnection c = abre(url);
        try {
            if (c.getResponseCode() != 200) throw new Fallo(c.getResponseCode(), false, "Sin miniatura.");
            ByteArrayOutputStream s = new ByteArrayOutputStream();
            try (InputStream e = c.getInputStream()) {
                byte[] b = new byte[16384];
                int n;
                while ((n = e.read(b)) > 0) {
                    s.write(b, 0, n);
                    if (s.size() > 20000000) throw new IOException("Demasiado grande.");
                }
            }
            return s.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /** Aparte porque el Java de las pruebas no admite PATCH; Android sí. */
    void metodo(HttpURLConnection c, String m) throws IOException {
        c.setRequestMethod(m);
    }

    Item crea(String padre, String nombre) throws IOException {
        try {
            JSONObject c = new JSONObject().put("name", nombre).put("folder", new JSONObject())
                    .put("@microsoft.graph.conflictBehavior", "fail");
            return item(pide("POST", yo + "/items/" + padre + "/children", c, null));
        } catch (JSONException e) {
            throw new IOException(e);
        } catch (Fallo f) {
            if (f.codigo != 409) throw f;
            for (Item i : hijos(padre)) if (i.carpeta && i.nombre.equalsIgnoreCase(nombre)) return i;
            throw f;
        }
    }

    /**
     * Lo único que la app puede borrar: una foto que lleva un año en la papelera. Mira otra vez que siga en esa misma
     * carpeta; si la han sacado de allí, no la toca. Pasa a la papelera de reciclaje de OneDrive.
     */
    boolean borraCaducada(Item i, String carpeta) throws IOException {
        Item ya = ficha(i.id);
        if (ya == null || ya.carpeta || !carpeta.equals(ya.padre)) return false;
        pide("DELETE", yo + "/items/" + i.id, null, ya.etag);
        return true;
    }

    /** Quita una carpeta solo si no tiene nada dentro: lo vuelve a mirar justo antes. */
    boolean quitaVacia(Item d) throws IOException {
        if (!d.carpeta || d.unidad != null || !hijos(d.id).isEmpty()) return false;
        pide("DELETE", yo + "/items/" + d.id, null, null);
        return true;
    }

    /** Lo manda a la papelera de reciclaje de OneDrive. */
    void borra(Item i) throws IOException {
        if (!puedeBorrar) throw new Fallo(0, false, "OneDrive está protegido: no se borra nada.");
        try {
            pide("DELETE", yo + "/items/" + i.id, null, i.etag);
        } catch (Fallo f) {
            if (f.codigo != 404) throw f;
        }
    }

    // --- Subir ---

    /** Sube el archivo. Si viejo no es null, sustituye su contenido. Una subida cortada sigue donde iba. */
    Item sube(File f, String nombre, String padre, Item viejo, Subidas subidas) throws IOException {
        long tam = f.length(), fecha = f.lastModified();
        String clave = (viejo == null ? padre : viejo.id + "|" + viejo.etag) + "|" + nombre + "|" + tam + "|" + fecha;
        String url = subidas.lee(clave);
        long desde = 0;
        if (url != null) {
            desde = porDonde(url);
            if (desde < 0) url = null;
        }
        if (url == null) {
            desde = 0;
            try {
                JSONObject ficha = new JSONObject()
                        .put("@microsoft.graph.conflictBehavior", viejo == null ? "fail" : "replace")
                        .put("fileSystemInfo", new JSONObject().put("lastModifiedDateTime", fecha(fecha)));
                String donde = viejo == null ? yo + "/items/" + padre + ":/" + codifica(nombre) + ":"
                        : yo + "/items/" + viejo.id;
                url = pide("POST", donde + "/createUploadSession", new JSONObject().put("item", ficha),
                        viejo == null ? null : viejo.etag).getString("uploadUrl");
            } catch (JSONException e) {
                throw new IOException(e);
            }
            if (tam > TROZO) subidas.guarda(clave, url);
        }
        byte[] b = new byte[(int) Math.min(TROZO, tam)];
        int fallos = 0;
        try (RandomAccessFile e = new RandomAccessFile(f, "r")) {
            while (true) {
                para();
                int n = (int) Math.min(b.length, tam - desde);
                if (n <= 0) throw new Fallo(0, false, "La subida se ha quedado a medias.");
                e.seek(desde);
                e.readFully(b, 0, n);
                try {
                    JSONObject r = trozo(url, b, n, desde, tam);
                    if (r.has("id")) {
                        subidas.guarda(clave, null);
                        Item i = item(r);
                        if (i.tam != tam) throw new Fallo(0, false, "OneDrive ha guardado otro tamaño.");
                        return i;
                    }
                    desde = siguiente(r, desde + n);
                    fallos = 0;
                } catch (Fallo x) {
                    boolean pasajero = x.codigo == 0 || x.codigo == 416 || x.codigo == 429 || x.codigo >= 500 && x.codigo != 507;
                    if (!pasajero || ++fallos > 4) {
                        if (!pasajero) subidas.guarda(clave, null);
                        throw x;
                    }
                    duerme(espera << fallos);
                    long d = porDonde(url);
                    if (d < 0) {
                        subidas.guarda(clave, null);
                        throw x;
                    }
                    desde = d;
                } catch (IOException x) {
                    if (++fallos > 4) throw x;
                    duerme(espera << fallos);
                    long d = porDonde(url);
                    if (d < 0) {
                        subidas.guarda(clave, null);
                        throw x;
                    }
                    desde = d;
                }
            }
        }
    }

    private JSONObject trozo(String url, byte[] b, int n, long desde, long tam) throws IOException {
        HttpURLConnection c = abre(url); // Sin permiso de acceso: la propia dirección ya lo lleva.
        try {
            c.setRequestMethod("PUT");
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(n);
            c.setRequestProperty("Content-Range", "bytes " + desde + "-" + (desde + n - 1) + "/" + tam);
            try (OutputStream s = c.getOutputStream()) {
                for (int p = 0; p < n; p += 65536) {
                    para();
                    s.write(b, p, Math.min(65536, n - p));
                }
            }
            return lee(c);
        } finally {
            c.disconnect();
        }
    }

    /** Desde qué byte sigue una subida empezada, o -1 si ya no vale. */
    private long porDonde(String url) throws IOException {
        HttpURLConnection c = abre(url);
        try {
            return siguiente(lee(c), -1);
        } catch (Fallo f) {
            if (f.codigo >= 500) throw f;
            return -1;
        } finally {
            c.disconnect();
        }
    }

    private static long siguiente(JSONObject r, long si) {
        JSONArray a = r.optJSONArray("nextExpectedRanges");
        if (a == null || a.length() == 0) return si;
        return Long.parseLong(a.optString(0).split("-")[0]);
    }

    // --- Bajar ---

    void baja(Item i, File destino) throws IOException {
        for (int v = 0; ; v++) {
            try {
                bajaUna(i, destino, v > 0);
                return;
            } catch (Fallo f) {
                boolean pasajero = f.codigo == 401 || f.codigo == 429 || f.codigo >= 500;
                if (v >= 3 || !pasajero) throw f;
            } catch (IOException e) {
                if (v >= 3) throw e;
            }
            duerme(espera << v);
        }
    }

    private void bajaUna(Item i, File destino, boolean renovar) throws IOException {
        String url = base + lugar(i) + "/content";
        boolean conLlave = true;
        for (int salto = 0; salto < 5; salto++) {
            HttpURLConnection c = abre(url);
            try {
                c.setInstanceFollowRedirects(false);
                if (conLlave) c.setRequestProperty("Authorization", "Bearer " + llave.dame(renovar && salto == 0));
                int r = c.getResponseCode();
                if (r >= 300 && r < 400) {
                    url = new URL(new URL(url), c.getHeaderField("Location")).toString();
                    conLlave = false; // El permiso no se manda a ningún otro servidor.
                    continue;
                }
                if (r != 200) {
                    lee(c);
                    throw new Fallo(r, false, "No se ha podido bajar.");
                }
                Hash h = new Hash();
                long total = 0;
                try (InputStream e = c.getInputStream(); FileOutputStream s = new FileOutputStream(destino)) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = e.read(b)) > 0) {
                        para();
                        s.write(b, 0, n);
                        h.suma(b, n);
                        total += n;
                    }
                    s.getFD().sync();
                }
                if (total != i.tam || i.hash != null && !i.hash.equals(h.fin()))
                    throw new IOException("La descarga ha llegado incompleta.");
                return;
            } finally {
                c.disconnect();
            }
        }
        throw new Fallo(0, false, "Demasiados saltos al bajar.");
    }

    // --- Común ---

    private JSONObject pide(String metodo, String donde, JSONObject cuerpo, String siIgual) throws IOException {
        boolean renovar = false;
        for (int v = 0; ; v++) {
            para();
            long pausa = espera << v;
            HttpURLConnection c = null;
            try {
                String url = donde.startsWith("/") ? base + donde : donde;
                if (!url.startsWith(base)) throw new Fallo(0, true, "Dirección inesperada.");
                String permiso = llave.dame(renovar);
                c = abre(url);
                metodo(c, metodo);
                c.setRequestProperty("Authorization", "Bearer " + permiso);
                c.setRequestProperty("Accept", "application/json");
                if (donde.startsWith("/shares/")) c.setRequestProperty("Prefer", "redeemSharingLink");
                if (siIgual != null) c.setRequestProperty("If-Match", siIgual);
                if (cuerpo != null) {
                    byte[] b = cuerpo.toString().getBytes("UTF-8");
                    c.setDoOutput(true);
                    c.setFixedLengthStreamingMode(b.length);
                    c.setRequestProperty("Content-Type", "application/json");
                    try (OutputStream s = c.getOutputStream()) {
                        s.write(b);
                    }
                }
                return lee(c);
            } catch (Fallo f) {
                if (f.codigo == 401 && !renovar) {
                    renovar = true;
                    continue;
                }
                boolean pasajero = f.codigo == 429 || f.codigo >= 500 && f.codigo != 507 && f.codigo != 501;
                if (f.codigo == 403 && raiz != null) throw new Fallo(403, false, "La carpeta compartida no deja hacer cambios. Tiene que estar compartida con «Puede editar».");
                if (f.grave || !pasajero || v >= 4) throw f;
                String s = c == null ? null : c.getHeaderField("Retry-After");
                if (s != null && s.matches("\\d{1,3}")) pausa = Math.max(pausa, Long.parseLong(s) * espera);
            } catch (IOException e) {
                if (v >= 3) throw e;
            } finally {
                if (c != null) c.disconnect();
            }
            duerme(pausa);
        }
    }

    private HttpURLConnection abre(String url) throws IOException {
        if (base.startsWith("https:") && !url.startsWith("https://")) throw new Fallo(0, true, "Conexión sin cifrar.");
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setConnectTimeout(20000);
        c.setReadTimeout(60000);
        c.setUseCaches(false);
        return c;
    }

    static JSONObject lee(HttpURLConnection c) throws IOException {
        int r = c.getResponseCode();
        InputStream e = r >= 400 ? c.getErrorStream() : c.getInputStream();
        String t = "";
        if (e != null) try (InputStream x = e) {
            ByteArrayOutputStream s = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            int n;
            while ((n = x.read(b)) > 0) s.write(b, 0, n);
            t = s.toString("UTF-8");
        }
        if (r >= 400) {
            if (r == 507) throw new Fallo(r, true, "El OneDrive donde se guardan las fotos está lleno.");
            throw new Fallo(r, false, "OneDrive ha contestado con el error " + r + ".");
        }
        try {
            return t.trim().isEmpty() ? new JSONObject() : new JSONObject(t);
        } catch (JSONException x) {
            throw new IOException("Respuesta que no se entiende.");
        }
    }

    private static Item item(JSONObject j) {
        Item i = new Item();
        i.id = j.optString("id");
        i.nombre = j.optString("name");
        i.tam = j.optLong("size");
        i.etag = j.isNull("eTag") ? null : j.optString("eTag", null);
        i.ctag = j.isNull("cTag") ? null : j.optString("cTag", null);
        JSONObject o = j.optJSONObject("remoteItem"), d = j.optJSONObject("folder");
        if (o != null) { // Acceso directo a una carpeta compartida.
            JSONObject pr = o.optJSONObject("parentReference");
            if (pr != null && pr.has("driveId")) {
                i.id = o.optString("id");
                i.unidad = pr.optString("driveId");
            }
            if (d == null) d = o.optJSONObject("folder");
        }
        i.carpeta = d != null;
        if (d != null) i.dentro = d.optInt("childCount");
        JSONArray t = j.optJSONArray("thumbnails");
        if (t != null && t.length() > 0) {
            i.mini = direccion(t.optJSONObject(0), "medium");
            i.media = direccion(t.optJSONObject(0), "large");
        }
        JSONObject a = j.optJSONObject("file"), h = a == null ? null : a.optJSONObject("hashes");
        if (h != null && !h.isNull("quickXorHash")) i.hash = h.optString("quickXorHash", null);
        JSONObject pa = j.optJSONObject("parentReference");
        if (pa != null) i.padre = pa.optString("id", null);
        i.borrado = j.optJSONObject("deleted") != null;
        JSONObject ph = j.optJSONObject("photo");
        if (ph != null && !ph.isNull("takenDateTime")) i.hecha = fecha(ph.optString("takenDateTime"));
        JSONObject s = j.optJSONObject("fileSystemInfo");
        if (s != null) i.fecha = fecha(s.optString("lastModifiedDateTime"));
        return i;
    }

    private static String direccion(JSONObject t, String cual) {
        JSONObject o = t == null ? null : t.optJSONObject(cual);
        return o == null ? null : o.optString("url", null);
    }

    static String codifica(String ruta) {
        try {
            StringBuilder s = new StringBuilder();
            for (String p : ruta.split("/")) {
                if (s.length() > 0) s.append('/');
                s.append(URLEncoder.encode(p, "UTF-8").replace("+", "%20"));
            }
            return s.toString();
        } catch (java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static SimpleDateFormat formato() {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f;
    }

    static String fecha(long ms) {
        return formato().format(new Date(ms)) + "Z";
    }

    static long fecha(String s) {
        try {
            return formato().parse(s).getTime();
        } catch (java.text.ParseException e) {
            return 0;
        }
    }

    private void para() throws Fallo {
        if (!control.seguir()) throw new Fallo(-1, true, "Parada. Seguirá donde iba.");
    }

    private void duerme(long ms) throws IOException {
        long fin = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < fin) {
            para();
            try {
                Thread.sleep(Math.min(200, ms));
            } catch (InterruptedException e) {
                throw new Fallo(-1, true, "Parada.");
            }
        }
    }
}
