package es.fotosaldia;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.security.KeyStore;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Configuración. Todo vive en la carpeta privada de la app; la sesión, además, cifrada con el chip del móvil. */
final class Datos implements Motor.Eleccion {
    static final String[] OPCIONES = {"borrados", "soloCarga", "caras", "huella", "auto", "capturas", "ninos", "soloVer", "sinItinerancia"};
    static final Set<String> DE_SERIE = new HashSet<>(Arrays.asList("borrados", "huella", "auto", "capturas", "sinItinerancia"));
    private static final String LLAVE = "fotosaldia";

    final SharedPreferences p; // Lo que va en la copia.
    private final Context ctx;
    final SharedPreferences e; // Sesión, última vez, avisos: no va en la copia.

    Datos(Context c) {
        ctx = c.getApplicationContext() == null ? c : c.getApplicationContext();
        p = c.getSharedPreferences("ajustes", Context.MODE_PRIVATE);
        e = c.getSharedPreferences("estado", Context.MODE_PRIVATE);
    }

    boolean opcion(String o) {
        return p.getBoolean(o, DE_SERIE.contains(o));
    }

    void opcion(String o, boolean v) {
        p.edit().putBoolean(o, v).apply();
    }

    String cliente() {
        return p.getString("cliente", "");
    }

    static boolean clienteBueno(String s) {
        return s.matches("[0-9a-fA-F]{8}(-[0-9a-fA-F]{4}){3}-[0-9a-fA-F]{12}");
    }

    /** Carpeta de OneDrive donde está la de cada móvil. */
    String base() {
        return p.getString("base", "Fotos de móviles");
    }

    String movil() {
        return p.getString("movil", "");
    }

    /** Carpeta de este móvil en OneDrive, o vacío si aún no tiene nombre. */
    String carpeta() {
        return compartida() || movil().isEmpty() ? "" : base() + "/" + movil();
    }

    // --- Carpeta que ha compartido otra persona ---

    /** Con una carpeta compartida, todo pasa dentro de ella: es la carpeta de este móvil y la raíz de lo que ve la app. */
    boolean compartida() {
        return p.contains("cId") || p.contains("enlace");
    }

    /** Hay un enlace, pero aún no se ha entrado en la carpeta. */
    boolean porConectar() {
        return compartida() && !p.contains("cId");
    }

    /** Ya se sabe dónde van las fotos de este móvil. */
    boolean conCarpeta() {
        return compartida() ? !porConectar() : !movil().isEmpty();
    }

    String enlace() {
        return p.getString("enlace", "");
    }

    String unidadCompartida() {
        return p.getString("cUnidad", "");
    }

    String idCompartida() {
        return p.getString("cId", "");
    }

    /** Con null, se vuelve al OneDrive propio. */
    void enlace(String s) {
        SharedPreferences.Editor x = p.edit().remove("cUnidad").remove("cId").remove("cNombre").remove("archivo");
        if (s == null) x.remove("enlace").remove("movil");
        else x.putString("enlace", s);
        x.commit();
    }

    void conecta(Graph.Item i) {
        p.edit().putString("cUnidad", i.unidad).putString("cId", i.id).putString("cNombre", i.nombre).putString("movil", i.nombre).remove("archivo").commit();
    }

    /** Para enseñarla. */
    String sitio() {
        return porConectar() ? "compartida, sin conectar" : compartida() ? "«" + p.getString("cNombre", "") + "», compartida contigo" : "OneDrive/" + carpeta();
    }

    private static boolean idBueno(String s) {
        return s.matches("[A-Za-z0-9!_.-]{1,200}");
    }

    String papelera() {
        return compartida() ? "Papelera" : base() + "/Papelera/" + movil();
    }

    /** Carpeta de OneDrive por la que empieza el visor. */
    String archivo() {
        return p.getString("archivo", "");
    }

    /** wifi, datos o ambas. */
    String red() {
        return p.getString("red", "wifi");
    }

    /** Se está usando la red de otro país y el usuario no quiere gastar datos allí. */
    boolean itinerando() {
        if (!opcion("sinItinerancia")) return false;
        ConnectivityManager m = ctx.getSystemService(ConnectivityManager.class);
        NetworkCapabilities n = m.getNetworkCapabilities(m.getActiveNetwork());
        return n != null && !n.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) && !n.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_ROAMING);
    }

    static final String ITINERANCIA = "Estás en itinerancia y la app no gasta datos. Se puede cambiar en Ajustes.";

    static boolean redBuena(String r) {
        return r.equals("wifi") || r.equals("datos") || r.equals("ambas");
    }

    static boolean nombreBueno(String s) {
        return s.length() > 0 && s.length() <= 80 && !s.matches(".*[\\\\/:*?\"<>|\\x00-\\x1f].*") && !s.startsWith(".")
                && !s.startsWith("~") && !s.endsWith(".") && s.trim().equals(s) && !s.equalsIgnoreCase("Papelera");
    }

    static boolean baseBuena(String s) {
        for (String p : s.split("/", -1)) if (!nombreBueno(p)) return false;
        return true;
    }

    // --- Álbumes ---

    @Override
    public boolean elegido(String album) {
        return contiene("si", Motor.clave(album));
    }

    @Override
    public boolean decidido(String album) {
        return elegido(album) || contiene("no", Motor.clave(album));
    }

    /** Oculto en la app; no cambia si se sincroniza. */
    boolean oculto(String album) {
        return contiene("ocultos", Motor.clave(album));
    }

    Set<String> ocultos() {
        return lista("ocultos");
    }

    void oculta(String album, boolean v) {
        String k = Motor.clave(album);
        Set<String> l = lista("ocultos");
        for (String s : lista("ocultos")) if (Motor.clave(s).equals(k)) l.remove(s);
        if (v) l.add(album);
        p.edit().putStringSet("ocultos", l).commit();
    }

    /** Carpetas de OneDrive de los álbumes ocultos, en minúsculas. */
    Set<String> carpetasOcultas() {
        Set<String> r = new HashSet<>();
        Nombres n = nombres();
        for (String a : ocultos()) {
            String c = n.busca(a);
            if (c == null) continue;
            r.add(Motor.clave(carpeta() + "/" + c));
            r.add(Motor.clave(carpeta() + "/" + c + Nombres.SUELTO));
        }
        return r;
    }

    private boolean contiene(String lista, String k) {
        for (String s : lista(lista)) if (Motor.clave(s).equals(k)) return true;
        return false;
    }

    @Override
    public boolean borra(String album) {
        return Movil.camaraOWhatsApp(album);
    }

    // --- Nombre de cada álbum en OneDrive ---

    private Nombres nombres;

    synchronized Nombres nombres() {
        if (nombres != null) return nombres;
        nombres = new Nombres();
        try {
            JSONObject j = new JSONObject(p.getString("nombres", "{}"));
            for (Iterator<String> i = j.keys(); i.hasNext(); ) {
                String k = i.next();
                nombres.todos.put(k, j.getString(k));
            }
        } catch (JSONException x) {
            nombres.todos.clear();
        }
        return nombres;
    }

    synchronized void guardaNombres() {
        if (nombres == null || !nombres.cambiado) return;
        p.edit().putString("nombres", new JSONObject(nombres.todos).toString()).commit();
        nombres.cambiado = false;
    }

    @Override
    public String carpeta(String album) {
        return nombres().carpeta(album);
    }

    @Override
    public String album(String carpeta) {
        return nombres().album(carpeta);
    }

    @Override
    public Set<String> aMano() {
        return lista("si");
    }

    private Set<String> lista(String l) {
        return new HashSet<>(p.getStringSet(l, new HashSet<String>()));
    }

    void elige(String album, boolean v) {
        String k = Motor.clave(album);
        Set<String> si = lista("si"), no = lista("no");
        for (String s : lista("si")) if (Motor.clave(s).equals(k)) si.remove(s);
        for (String s : lista("no")) if (Motor.clave(s).equals(k)) no.remove(s);
        (v ? si : no).add(album);
        p.edit().putStringSet("si", si).putStringSet("no", no).apply();
    }

    // --- Copia ---

    String exporta() throws IOException {
        try {
            JSONObject j = new JSONObject().put("version", 2).put("cliente", cliente()).put("base", base())
                    .put("movil", movil()).put("red", red()).put("archivo", archivo()).put("codigo", p.getString("codigo", ""))
                    .put("si", new JSONArray(lista("si"))).put("no", new JSONArray(lista("no"))).put("ocultos", new JSONArray(lista("ocultos")));
            for (String o : OPCIONES) j.put(o, opcion(o));
            for (String o : new String[]{"enlace", "cUnidad", "cId", "cNombre"}) if (p.contains(o)) j.put(o, p.getString(o, ""));
            j.put("nombres", new JSONObject(p.getString("nombres", "{}")));
            return j.toString();
        } catch (JSONException x) {
            throw new IOException(x);
        }
    }

    static final String FAMILIA = "FOTOSALDIA-MOVIL1\n";

    /** Archivo para el móvil de otra persona. No lleva la sesión, ni álbumes, ni fotos. */
    String paraFamilia(String movil, String base, String red, String ver, boolean ninos, boolean soloVer, String codigo, String enlace) throws IOException {
        try {
            JSONObject j = new JSONObject().put("version", 2).put("cliente", cliente()).put("base", base).put("movil", movil)
                    .put("red", red).put("archivo", ver).put("ninos", ninos).put("soloVer", soloVer).put("huella", !ninos)
                    .put("codigo", codigo == null ? "" : huellaCodigo(codigo)).put("si", new JSONArray()).put("no", new JSONArray());
            if (enlace != null) j.put("enlace", enlace).put("archivo", "");
            return FAMILIA + j;
        } catch (JSONException x) {
            throw new IOException(x);
        }
    }

    void importa(String t) throws IOException {
        try {
            JSONObject j = new JSONObject(t);
            if (j.getInt("version") != 2) throw new IOException("El archivo es de otra versión de la app.");
            String cl = j.getString("cliente"), ba = j.getString("base"), mo = j.getString("movil"), re = j.getString("red");
            if (!cl.isEmpty() && !clienteBueno(cl) || !baseBuena(ba) || !mo.isEmpty() && !nombreBueno(mo) || !redBuena(re))
                throw new IOException("El archivo no es válido.");
            SharedPreferences.Editor x = p.edit().clear().putString("cliente", cl).putString("base", ba).putString("movil", mo)
                    .putString("red", re).putString("archivo", j.optString("archivo")).putString("codigo", j.optString("codigo"));
            String en = j.optString("enlace"), cu = j.optString("cUnidad"), ci = j.optString("cId");
            if (!en.isEmpty() && !en.equals(Graph.enlace(en))) throw new IOException("El enlace de la carpeta no es de OneDrive.");
            if (!en.isEmpty()) x.putString("enlace", en);
            if (idBueno(cu) && idBueno(ci)) x.putString("cUnidad", cu).putString("cId", ci).putString("cNombre", j.optString("cNombre"));
            for (String l : new String[]{"si", "no", "ocultos"}) {
                Set<String> s = new HashSet<>();
                JSONArray a = j.optJSONArray(l);
                if (a != null) for (int i = 0; i < a.length(); i++) if (Movil.rutaBuena(a.getString(i))) s.add(a.getString(i));
                x.putStringSet(l, s);
            }
            for (String o : OPCIONES) x.putBoolean(o, j.optBoolean(o, DE_SERIE.contains(o)));
            JSONObject n = j.optJSONObject("nombres"), bien = new JSONObject();
            if (n != null) for (Iterator<String> i = n.keys(); i.hasNext(); ) {
                String k = i.next();
                if (Movil.rutaBuena(k) && Movil.rutaBuena(n.getString(k))) bien.put(k, n.getString(k));
            }
            x.putString("nombres", bien.toString());
            nombres = null;
            x.apply();
        } catch (JSONException y) {
            throw new IOException("La copia no es válida.");
        }
    }

    // --- Código de los padres ---

    private static String huellaCodigo(String codigo) throws IOException {
        byte[] sal = new byte[16];
        new java.security.SecureRandom().nextBytes(sal);
        return Base64.encodeToString(sal, Base64.NO_WRAP) + ":" + Base64.encodeToString(Copia.deriva(codigo.toCharArray(), sal), Base64.NO_WRAP);
    }

    boolean codigoBueno(String codigo) throws IOException {
        String[] c = p.getString("codigo", "").split(":");
        return c.length == 2 && java.security.MessageDigest.isEqual(Base64.decode(c[1], Base64.NO_WRAP),
                Copia.deriva(codigo.toCharArray(), Base64.decode(c[0], Base64.NO_WRAP)));
    }

    // --- Actualización ---

    boolean tocaActualizar(long version) {
        return e.getLong("versionIntentada", 0) != version
                || Math.abs(System.currentTimeMillis() - e.getLong("intento", 0)) > 3600000;
    }

    void actualizando(long version) {
        e.edit().putLong("versionIntentada", version).putLong("intento", System.currentTimeMillis()).commit();
    }

    // --- Sesión cifrada ---

    boolean conSesion() {
        return e.contains("sesion");
    }

    String sesion() {
        String s = e.getString("sesion", null);
        if (s == null) return null;
        try {
            byte[] t = Base64.decode(s, Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, llave(), new GCMParameterSpec(128, t, 0, 12));
            return new String(c.doFinal(t, 12, t.length - 12), "UTF-8");
        } catch (Exception x) {
            return null;
        }
    }

    void sesion(String s) throws IOException {
        if (s == null) {
            e.edit().remove("sesion").apply();
            return;
        }
        try {
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE, llave());
            byte[] iv = c.getIV(), d = c.doFinal(s.getBytes("UTF-8")), t = Arrays.copyOf(iv, 12 + d.length);
            System.arraycopy(d, 0, t, 12, d.length);
            e.edit().putString("sesion", Base64.encodeToString(t, Base64.NO_WRAP)).commit();
        } catch (Exception x) {
            throw new Fallo(0, true, "El móvil no ha podido cifrar la sesión.");
        }
    }

    private static synchronized SecretKey llave() throws Exception {
        KeyStore k = KeyStore.getInstance("AndroidKeyStore");
        k.load(null);
        SecretKey s = (SecretKey) k.getKey(LLAVE, null);
        if (s != null) return s;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(LLAVE, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
        return g.generateKey();
    }
}
