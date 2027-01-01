package es.fotosaldia;

import android.net.Uri;
import android.util.Base64;

import org.json.JSONObject;

import java.io.IOException;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.MessageDigest;
import java.security.SecureRandom;

/** Entrada con la cuenta de Microsoft en el navegador (OAuth con PKCE). La app nunca ve la contraseña. */
final class Acceso implements Graph.Llave {
    static final String VUELTA = "fotosaldia://entrar";
    private static final String BASE = "https://login.microsoftonline.com/consumers/oauth2/v2.0/";
    private static final Object CERROJO = new Object();
    private static String permiso;
    private static long caduca;

    private final Datos datos;

    Acceso(Datos d) {
        datos = d;
    }

    /** Solo ver: permiso de lectura, y Microsoft rechaza cualquier cambio. El modo niños lee también lo compartido. */
    private String permisos() {
        if (datos.compartida()) return "Files.ReadWrite.All offline_access"; // Lo de otra persona solo se alcanza con «All».
        return (datos.opcion("soloVer") ? "Files.Read Files.Read.All" : datos.opcion("ninos") ? "Files.ReadWrite Files.Read.All"
                : "Files.ReadWrite") + " offline_access";
    }

    private static String azar() {
        byte[] b = new byte[48];
        new SecureRandom().nextBytes(b);
        return Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
    }

    Uri entrada() throws Exception {
        String secreto = azar(), estado = azar();
        datos.e.edit().putString("pkce", secreto).putString("vuelta", estado).commit();
        String reto = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(secreto.getBytes("US-ASCII")),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING);
        return Uri.parse(BASE + "authorize").buildUpon().appendQueryParameter("client_id", datos.cliente())
                .appendQueryParameter("response_type", "code").appendQueryParameter("redirect_uri", VUELTA)
                .appendQueryParameter("response_mode", "query").appendQueryParameter("scope", permisos())
                .appendQueryParameter("state", estado).appendQueryParameter("code_challenge", reto)
                .appendQueryParameter("code_challenge_method", "S256").appendQueryParameter("prompt", "select_account").build();
    }

    void vuelve(Uri u) throws IOException {
        String secreto = datos.e.getString("pkce", null), estado = datos.e.getString("vuelta", null);
        if (secreto == null || estado == null || !estado.equals(u.getQueryParameter("state")))
            throw new Fallo(0, true, "Esa entrada no la ha pedido la app. Prueba otra vez.");
        datos.e.edit().remove("pkce").remove("vuelta").commit();
        String codigo = u.getQueryParameter("code");
        if (codigo == null) throw new Fallo(0, true, "access_denied".equals(u.getQueryParameter("error"))
                ? "Has cancelado la entrada." : "Microsoft no ha dejado entrar: " + u.getQueryParameter("error_description"));
        synchronized (CERROJO) {
            pide("grant_type", "authorization_code", "code", codigo, "redirect_uri", VUELTA, "code_verifier", secreto);
        }
    }

    @Override
    public String dame(boolean renovar) throws IOException {
        if (datos.itinerando()) throw new Fallo(-2, true, Datos.ITINERANCIA);
        synchronized (CERROJO) {
            if (!renovar && permiso != null && System.currentTimeMillis() < caduca) return permiso;
            String s = datos.sesion();
            if (s == null) {
                datos.sesion(null);
                throw new Fallo(0, true, "Hay que volver a entrar en la cuenta de Microsoft.");
            }
            pide("grant_type", "refresh_token", "refresh_token", s);
            return permiso;
        }
    }

    void sal() throws IOException {
        synchronized (CERROJO) {
            permiso = null;
            datos.sesion(null);
        }
    }

    private void pide(String... c) throws IOException {
        StringBuilder t = new StringBuilder("client_id=" + Uri.encode(datos.cliente()) + "&scope=" + Uri.encode(permisos()));
        for (int i = 0; i < c.length; i += 2) t.append('&').append(c[i]).append('=').append(Uri.encode(c[i + 1]));
        byte[] b = t.toString().getBytes("UTF-8");
        HttpURLConnection h = (HttpURLConnection) new URL(BASE + "token").openConnection();
        try {
            h.setConnectTimeout(20000);
            h.setReadTimeout(30000);
            h.setRequestMethod("POST");
            h.setDoOutput(true);
            h.setFixedLengthStreamingMode(b.length);
            h.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream s = h.getOutputStream()) {
                s.write(b);
            }
            JSONObject j = Graph.lee(h);
            String nuevo = j.optString("access_token"), r = j.optString("refresh_token");
            if (nuevo.isEmpty()) throw new IOException("Respuesta sin permiso.");
            if (!r.isEmpty()) datos.sesion(r);
            permiso = nuevo;
            caduca = System.currentTimeMillis() + Math.max(60, j.optLong("expires_in", 3600) - 300) * 1000;
        } catch (Fallo f) {
            if (f.codigo == 400 || f.codigo == 401) {
                sal();
                throw new Fallo(f.codigo, true, "Microsoft no acepta la entrada. Revisa el identificador y vuelve a entrar.");
            }
            throw f;
        } finally {
            h.disconnect();
        }
    }
}
