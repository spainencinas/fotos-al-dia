package es.fotosaldia;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.DialogInterface;
import android.content.Intent;
import android.hardware.biometrics.BiometricManager;
import android.hardware.biometrics.BiometricPrompt;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.InputType;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.CompoundButton;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Todas las pantallas: primeros pasos, inicio, álbumes, papelera y ajustes. */
public final class MainActivity extends Activity {
    private static final int GUARDAR = 1, ABRIR = 2, FAMILIA = 3, VOZ = 4;
    private static final int BIO = BiometricManager.Authenticators.BIOMETRIC_STRONG
            | BiometricManager.Authenticators.DEVICE_CREDENTIAL;
    /** Si se está viendo la app en este momento. */
    static volatile boolean alaVista;
    private static boolean abierta;
    private static long salida;

    interface Trabajo<T> {
        T haz() throws Exception;

        void listo(T t);
    }

    private final Handler h = new Handler(Looper.getMainLooper());
    private Datos datos;
    LinearLayout caja;
    private Personas gente;
    private String pantalla = "";
    private int vez; // Cada pantalla nueva sube el número: lo que llega tarde de la anterior se tira.
    private String copiaTexto;
    private boolean pidiendo, vista, padres;
    private Uri entrada, archivo;
    private String ir;
    private Visor visor;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        datos = new Datos(this);
        protege(getWindow());
        if (b == null) mira(getIntent());
    }

    @Override
    @SuppressWarnings("deprecation")
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        mira(i);
        if (vista && entra()) abre(); // Android suele avisar después de onStart.
    }

    @SuppressWarnings("deprecation")
    private void mira(Intent i) {
        Uri u = i == null ? null : i.getData();
        if (u != null && "fotosaldia".equals(u.getScheme())) entrada = u;
        else if (i != null && Intent.ACTION_VIEW.equals(i.getAction()) && u != null) archivo = u;
        else if (i != null && Intent.ACTION_SEND.equals(i.getAction())) archivo = i.getParcelableExtra(Intent.EXTRA_STREAM);
        if (i != null && i.hasExtra("ir")) ir = i.getStringExtra("ir");
    }

    @Override
    protected void onStart() {
        super.onStart();
        vista = alaVista = true;
        Sincro.versiones(this, false);
        Compartir.limpia(this);
        if (Sincro.permiso()) new Thread(new Runnable() {
            @Override
            public void run() {
                Sincro.movil(MainActivity.this).escondeBorradas();
            }
        }).start();
        if (abierta && SystemClock.elapsedRealtime() - salida > 60000) abierta = padres = false;
        if (entra()) abre();
        else pideHuella();
    }

    @Override
    protected void onStop() {
        super.onStop();
        vista = alaVista = false;
        salida = SystemClock.elapsedRealtime();
        h.removeCallbacksAndMessages(null);
    }

    // --- Huella ---

    private boolean entra() {
        return abierta || !datos.opcion("huella") || !datos.conSesion()
                || getSystemService(BiometricManager.class).canAuthenticate(BIO) != BiometricManager.BIOMETRIC_SUCCESS;
    }

    private void pideHuella() {
        if (visor != null) visor.cierra();
        nueva("cerrada", "Fotos al día", null);
        caja.addView(Pinta.boton(this, "Abrir con la huella", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pideHuella();
            }
        }), Pinta.ancho(this, 24));
        if (pidiendo) return;
        pidiendo = true;
        new BiometricPrompt.Builder(this).setTitle("Fotos al día").setAllowedAuthenticators(BIO).build()
                .authenticate(new CancellationSignal(), getMainExecutor(), new BiometricPrompt.AuthenticationCallback() {
                    @Override
                    public void onAuthenticationSucceeded(BiometricPrompt.AuthenticationResult r) {
                        pidiendo = false;
                        abierta = true;
                        salida = SystemClock.elapsedRealtime();
                        if (vista) abre();
                    }

                    @Override
                    public void onAuthenticationError(int c, CharSequence t) {
                        pidiendo = false;
                    }
                });
    }

    /** Pone la pantalla que toca después de entrar o de volver a la app. */
    private void abre() {
        abierta = true;
        if (entrada != null) {
            final Uri u = entrada;
            entrada = null;
            termina(u);
            return;
        }
        if (archivo != null) {
            Uri u = archivo;
            archivo = null;
            if (pantalla.isEmpty() || pantalla.equals("cerrada")) decide();
            leeArchivo(u);
            return;
        }
        if (ir != null && Sincro.listo(datos) && !datos.opcion("ninos")) {
            ir = null;
            albumes();
            return;
        }
        if (pantalla.isEmpty() || pantalla.equals("cerrada") || pantalla.equals("permiso") || pantalla.equals("inicio")) decide();
        else if (pantalla.equals("ajustes")) ajustes();
        else if (pantalla.equals("personas")) personas();
    }

    private void decide() {
        Actualizador.buscar(this, false);
        boolean ver = datos.opcion("soloVer"), ninos = datos.opcion("ninos");
        if (!ver && !Sincro.permiso()) permiso();
        else if (datos.cliente().isEmpty()) cliente();
        else if (!datos.conSesion()) cuenta(null);
        else if (datos.porConectar()) conecta();
        else if (ver) {
            fotos();
        } else if (!datos.compartida() && (datos.movil().isEmpty() || datos.e.getBoolean("confirmar", false))) nombre();
        else if (datos.aMano().isEmpty() && !ninos) albumes();
        else if (datos.aMano().isEmpty()) {
            nueva("eleccion", "Falta elegir los álbumes", "Lo hace un adulto con el código de los padres.");
            paso("Elegir álbumes", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    conPadres(new Runnable() {
                        @Override
                        public void run() {
                            albumes();
                        }
                    });
                }
            }, true);
        }
        else {
            Sincro.programa(this, false);
            Sincro.alAbrir(this);
            inicio();
        }
    }

    /** En modo niños, lo que cambia algo pide antes el código de los padres. */
    private void conPadres(final Runnable r) {
        if (!datos.opcion("ninos") || padres) {
            r.run();
            return;
        }
        final EditText e = clave("Código de los padres");
        new AlertDialog.Builder(this).setTitle("Código de los padres").setView(conMargen(e)).setNegativeButton("Cancelar", null)
                .setPositiveButton("Seguir", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        final String c = e.getText().toString();
                        fondo(new Trabajo<Boolean>() {
                            @Override
                            public Boolean haz() throws Exception {
                                boolean b = datos.codigoBueno(c);
                                if (!b) Thread.sleep(3000);
                                return b;
                            }

                            @Override
                            public void listo(Boolean b) {
                                if (b) {
                                    padres = true;
                                    r.run();
                                } else di("Ese no es el código");
                            }
                        });
                    }
                }).show();
    }

    void protege(android.view.Window w) {
        if (datos.opcion("capturas")) w.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        else w.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
    }

    private void fotos() {
        if (visor == null) visor = new Visor(this, datos);
        visor.normal();
        visor.pinta();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (pantalla.equals("cerrada")) {
            super.onBackPressed(); // Sin huella, atrás solo sale de la app.
            return;
        }
        if (pantalla.equals("web")) {
            if (web != null && web.canGoBack()) web.goBack();
            else {
                cierraWeb();
                cuenta(null);
            }
            return;
        }
        if (pantalla.equals("fotos") && visor != null && visor.atras()) return;
        if (pantalla.equals("persona") || pantalla.equals("quien") || pantalla.equals("creador")) {
            personas();
            return;
        }
        if (pantalla.equals("ocultos") || pantalla.equals("familia") || (pantalla.equals("nombre") || pantalla.equals("compartida")) && !datos.movil().isEmpty()) {
            ajustes();
            return;
        }
        if (pantalla.equals("tipo")) {
            sesion(mirada, desdeTodo);
            return;
        }
        if (pantalla.equals("sesion") && desdeTodo) {
            historial();
            return;
        }
        if (!pantalla.equals("inicio") && Sincro.listo(datos)) {
            Sincro.programa(this, false);
            inicio();
            return;
        }
        if (datos.opcion("soloVer") && pantalla.equals("ajustes")) {
            fotos();
            return;
        }
        super.onBackPressed();
    }

    // --- Personas y búsquedas ---

    void personas() {
        if (gente == null) gente = new Personas(this, datos);
        gente.pinta();
    }

    void creaDesde(String frase) {
        if (gente == null) gente = new Personas(this, datos);
        gente.crea(null, frase);
    }

    void busca(String frase) {
        if (visor == null) visor = new Visor(this, datos);
        visor.busca(frase, true);
    }

    void verPersona(final long id, String nombre, boolean protagonista) {
        final Buscador.Consulta c = new Buscador.Consulta();
        c.protagonista = protagonista;
        c.quienes.add(Collections.singleton(id));
        if (visor == null) visor = new Visor(this, datos);
        visor.muestra(new Visor.Fuente() {
            @Override
            public List<Graph.Item> dame(List<String> rutas) {
                return Indice.de(MainActivity.this).busca(c, rutas);
            }
        }, nombre, id, 0, true, "");
    }

    void verAlbum(final long id, String nombre) {
        if (visor == null) visor = new Visor(this, datos);
        visor.muestra(new Visor.Fuente() {
            @Override
            public List<Graph.Item> dame(List<String> rutas) {
                return Indice.de(MainActivity.this).album(id, rutas);
            }
        }, nombre, 0, id, true, "");
    }

    void buscaCaras() {
        if (datos.itinerando()) di(Datos.ITINERANCIA);
        else if (Sincro.redVale(this, datos.red())) SincroService.arranca(this, false, true);
        else pregunta("Ahora no hay " + nombreRed(datos.red()), "Se bajan miniaturas de todas las fotos. ¿Hacerlo con la conexión que haya?", "Sí", new Runnable() {
            @Override
            public void run() {
                SincroService.arranca(MainActivity.this, true, true);
            }
        });
    }

    /** Repite algo cada segundo mientras siga la misma pantalla. */
    void cada(final Runnable r) {
        final int mia = vez;
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mia != vez || !vista) return;
                r.run();
                if (mia == vez) h.postDelayed(this, 1000);
            }
        }, 1000);
    }

    // --- Primeros pasos ---

    private void permiso() {
        nueva("permiso", "Permiso para tus fotos", "La app necesita leer, guardar y mover archivos en tus álbumes. "
                + "Las fotos solo viajan entre este móvil y tu OneDrive.");
        paso("1. Fotos y avisos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                List<String> l = new ArrayList<>();
                l.add(Manifest.permission.ACCESS_MEDIA_LOCATION);
                if (Build.VERSION.SDK_INT >= 33) {
                    l.add(Manifest.permission.READ_MEDIA_IMAGES);
                    l.add(Manifest.permission.READ_MEDIA_VIDEO);
                    l.add(Manifest.permission.POST_NOTIFICATIONS);
                } else l.add(Manifest.permission.READ_EXTERNAL_STORAGE);
                requestPermissions(l.toArray(new String[0]), 1);
            }
        }, false);
        paso("2. Acceso a todos los archivos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                            Uri.parse("package:" + getPackageName())));
                } catch (ActivityNotFoundException e) {
                    startActivity(new Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION));
                }
            }
        }, true);
        nota("Pulsa los dos, en orden. Si en el primero te deja elegir, da acceso a todas las fotos.");
        restaurar();
    }

    private void restaurar() {
        paso("Abrir una copia o un archivo de configuración", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                conPadres(new Runnable() {
                    @Override
                    public void run() {
                        abreCopia();
                    }
                });
            }
        }, false);
    }

    private void cliente() {
        nueva("cliente", "Identificador de Microsoft", "Para que tu app pueda hablar con OneDrive, Microsoft pide "
                + "registrarla una vez. Te da un identificador que se pega aquí. Es gratis y vale para toda la familia.");
        nota("En el registro:\n• Cuentas: solo cuentas personales.\n• Plataforma: aplicaciones móviles y de escritorio.\n"
                + "• Dirección de vuelta (URI de redirección): " + Acceso.VUELTA);
        paso("Copiar la dirección de vuelta", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("", Acceso.VUELTA));
                di("Copiada");
            }
        }, false);
        final EditText e = Pinta.campo(this, "Id. de aplicación (cliente)");
        e.setText(datos.cliente());
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        caja.addView(e, Pinta.ancho(this, 24));
        paso("Seguir", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String s = e.getText().toString().trim();
                if (!Datos.clienteBueno(s)) {
                    di("No tiene la forma correcta: son letras y números separados por guiones");
                    return;
                }
                datos.p.edit().putString("cliente", s).apply();
                cuenta(null);
            }
        }, true);
        restaurar();
    }

    private void cuenta(String error) {
        nueva("cuenta", "Entra en tu OneDrive", "Se abre la página de Microsoft en el navegador. "
                + "La app no ve tu contraseña, y la sesión se guarda cifrada en este móvil.");
        if (error != null) aviso(error);
        paso("Entrar con Microsoft", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                try {
                    // Como pestaña de la propia app: así el navegador deja volver a ella al terminar.
                    Intent i = new Intent(Intent.ACTION_VIEW, new Acceso(datos).entrada());
                    Bundle b = new Bundle();
                    b.putBinder("android.support.customtabs.extra.SESSION", null);
                    startActivity(i.putExtras(b));
                } catch (Exception x) {
                    di("No he podido abrir el navegador");
                }
            }
        }, true);
        nota("¿Entras y no vuelve a la app? Prueba así: la página de Microsoft se abre aquí dentro.");
        paso("Entrar sin salir de la app", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dentro();
            }
        }, false);
        paso("Cambiar el identificador", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cliente();
            }
        }, false);
        nota("Versión " + Actualizador.instalada(this));
    }

    private android.webkit.WebView web;

    /** La página de Microsoft dentro de la app, por si el navegador no deja volver. */
    @android.annotation.SuppressLint("SetJavaScriptEnabled")
    private void dentro() {
        final Uri u;
        try {
            u = new Acceso(datos).entrada();
        } catch (Exception e) {
            di("No se ha podido preparar la entrada");
            return;
        }
        LinearLayout c = libre("web");
        cierraWeb();
        try {
            web = new android.webkit.WebView(this);
        } catch (RuntimeException e) {
            cuenta("Este móvil no puede abrir la página aquí dentro. Usa el otro botón.");
            return;
        }
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.WebSettings w = web.getSettings();
        w.setJavaScriptEnabled(true);
        w.setDomStorageEnabled(true);
        w.setAllowFileAccess(false);
        w.setAllowContentAccess(false);
        web.setWebViewClient(new android.webkit.WebViewClient() {
            private boolean hecho;

            private boolean mia(Uri x) {
                if ("https".equals(x.getScheme())) return false;
                if ("fotosaldia".equals(x.getScheme()) && !hecho) {
                    hecho = true;
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            cierraWeb();
                            termina(x2);
                        }
                    });
                    x2 = x;
                }
                return true;
            }

            private Uri x2;

            @Override
            public boolean shouldOverrideUrlLoading(android.webkit.WebView v, android.webkit.WebResourceRequest q) {
                return mia(q.getUrl());
            }

            @Override
            public void onReceivedError(android.webkit.WebView v, android.webkit.WebResourceRequest q, android.webkit.WebResourceError e) {
                if (!q.isForMainFrame() || hecho) return;
                if ("fotosaldia".equals(q.getUrl().getScheme())) mia(q.getUrl());
                else if ("https".equals(q.getUrl().getScheme())) h.post(new Runnable() {
                    @Override
                    public void run() {
                        cierraWeb();
                        cuenta("No se ha podido abrir la página de Microsoft. ¿Hay internet?");
                    }
                });
            }
        });
        c.addView(web, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
        web.loadUrl(u.toString());
    }

    private void cierraWeb() {
        if (web == null) return;
        android.webkit.CookieManager.getInstance().removeAllCookies(null); // La sesión de la página no se guarda.
        if (web.getParent() != null) ((android.view.ViewGroup) web.getParent()).removeView(web);
        web.destroy();
        web = null;
    }

    private void termina(final Uri u) {
        nueva("cuenta", "Entrando…", null);
        fondo(new Trabajo<String>() {
            @Override
            public String haz() {
                try {
                    new Acceso(datos).vuelve(u);
                    JSONObject j = Sincro.propia(datos).unidad();
                    String id = j.getString("id");
                    if (!id.equals(datos.e.getString("unidad", id))) {
                        Indice.de(MainActivity.this).olvidaFotos();
                        Memoria.de(MainActivity.this).olvidaCuenta(); // Otra cuenta: lo recordado no vale.
                        datos.e.edit().remove("frenos").remove("respuestas").commit();
                    }
                    JSONObject o = j.optJSONObject("owner");
                    o = o == null ? null : o.optJSONObject("user");
                    datos.e.edit().putString("unidad", id).putString("nombre", o == null ? "" : o.optString("displayName"))
                            .remove("parada").commit();
                    visor = null;
                    Visor.olvida(MainActivity.this);
                    return null;
                } catch (Fallo f) {
                    return f.getMessage();
                } catch (Exception e) {
                    return "No he podido hablar con Microsoft. ¿Hay internet?";
                }
            }

            @Override
            public void listo(String error) {
                if (error != null) cuenta(error);
                else decide();
            }
        });
    }

    // --- Nombre de este móvil ---

    private void nombre() {
        nueva("nombre", "¿Qué móvil es este?", "En OneDrive tendrá su propia carpeta con este nombre, y dentro, sus álbumes.");
        final EditText n = Pinta.campo(this, "Por ejemplo: Móvil de papá");
        n.setText(datos.movil().isEmpty() ? Build.MODEL : datos.movil());
        caja.addView(n, Pinta.ancho(this, 20));
        nota("Carpeta principal en OneDrive:");
        final EditText b = Pinta.campo(this, "Fotos de móviles");
        b.setText(datos.base());
        caja.addView(b, Pinta.ancho(this, 8));
        nota("Si no existe, la app la crea.");
        paso("Seguir", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String mo = n.getText().toString().trim(), ba = b.getText().toString().trim();
                if (!Datos.nombreBueno(mo) || !Datos.baseBuena(ba)) {
                    di("Ese nombre no vale. No uses / \\ : * ? \" < > |");
                    return;
                }
                if (Sincro.enMarcha()) {
                    di("Espera a que termine la sincronización");
                    return;
                }
                fondo(new Trabajo<Boolean>() {
                    @Override
                    public Boolean haz() throws Exception {
                        return Sincro.nube(datos).carpeta(ba + "/" + mo) != null;
                    }

                    @Override
                    public void listo(Boolean hay) {
                        final Runnable r = new Runnable() {
                            @Override
                            public void run() {
                                ponNombre(mo, ba);
                            }
                        };
                        if (hay && !(ba + "/" + mo).equals(datos.e.getString("puesta", ""))) pregunta("Esa carpeta ya existe", "¿«" + mo + "» es de este mismo móvil? Si es de otro, "
                                + "cancela y pon otro nombre: las fotos de los dos se mezclarían.", "Es de este", r);
                        else r.run();
                    }
                });
            }
        }, true);
        nota("¿Otra persona te ha compartido una carpeta de su OneDrive para este móvil?");
        paso("Usar una carpeta compartida", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                compartida();
            }
        }, false);
        if (!datos.conSesion()) paso("Entrar otra vez", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cuenta(null);
            }
        }, false);
    }

    /** Trabajar dentro de una carpeta del OneDrive de otra persona, con la cuenta propia. */
    private void compartida() {
        nueva("compartida", "Carpeta compartida", "Las fotos de este móvil van a una carpeta del OneDrive de otra persona. Tú entras con tu cuenta, y la app solo usa esa carpeta.");
        nota("Pega el enlace que te ha enviado:");
        final EditText e = Pinta.campo(this, "https://1drv.ms/…");
        e.setText(datos.enlace());
        caja.addView(e, Pinta.ancho(this, 8));
        nota("Hay que volver a entrar en tu cuenta para darle a la app ese permiso. Lo que ya esté en tu OneDrive se queda allí.");
        paso("Usar esta carpeta", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                String t = Graph.enlace(e.getText().toString());
                if (t == null) {
                    di("Ese enlace no es de una carpeta de OneDrive");
                    return;
                }
                cambiaSitio(t);
            }
        }, true);
        if (datos.compartida()) paso("Usar mi propio OneDrive", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pregunta("¿Usar tu OneDrive?", "Las fotos ya copiadas se quedan en la carpeta compartida. Hay que volver a entrar en la cuenta.", "Cambiar", new Runnable() {
                    @Override
                    public void run() {
                        cambiaSitio(null);
                    }
                });
            }
        }, false);
    }

    /** Todo lo recordado deja de valer: empareja de nuevo, sin borrar nada en ningún sitio. */
    private void olvidaSitio() {
        Memoria.de(this).olvidaCuenta();
        Indice.de(this).olvidaFotos();
        datos.e.edit().remove("frenos").remove("respuestas").remove("puesta").remove("ordenada").remove("cuentas").remove("nuevos")
                .remove("nube_nuevos").remove("avisados").remove("parada").remove("problemas").remove("caducada").remove("confirmar").commit();
        visor = null;
        Visor.olvida(this);
    }

    private void cambiaSitio(String enlace) {
        if (Sincro.enMarcha() || Escaner.enMarcha()) {
            Sincro.parar = true;
            Escaner.parar = true;
            di("Espera a que se pare lo que hay en marcha y pulsa otra vez");
            return;
        }
        datos.enlace(enlace);
        olvidaSitio();
        fueraSesion();
    }

    /** Recién entrado en la cuenta, busca la carpeta del enlace y la enseña antes de usarla. */
    private void conecta() {
        nueva("conecta", "Carpeta compartida", "Buscando la carpeta…");
        final String[] mal = {null};
        fondo(new Trabajo<List<Graph.Item>>() {
            @Override
            public List<Graph.Item> haz() {
                List<Graph.Item> l = new ArrayList<>();
                Graph g = Sincro.propia(datos);
                try {
                    l.add(g.compartida(datos.enlace()));
                } catch (Fallo f) {
                    mal[0] = f.getMessage();
                    try {
                        l.addAll(g.compartidas());
                    } catch (IOException e) {
                        // Solo era otra manera de encontrarla.
                    }
                } catch (IOException e) {
                    mal[0] = "No he podido hablar con OneDrive. ¿Hay internet?";
                }
                return l;
            }

            @Override
            public void listo(final List<Graph.Item> l) {
                nueva("conecta", "Carpeta compartida", mal[0] == null ? "¿Es esta la carpeta para las fotos de este móvil?" : null);
                if (mal[0] != null) {
                    aviso(mal[0]);
                    if (!l.isEmpty()) nota("Estas las tienes añadidas en tu OneDrive. Si es una de ellas, tócala:");
                }
                for (final Graph.Item i : l) fila(i.nombre, i.dentro == 0 ? "Está vacía" : i.dentro == 1 ? "1 elemento dentro" : i.dentro + " elementos dentro", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        usa(i);
                    }
                });
                if (mal[0] == null) {
                    paso("Sí, usar «" + l.get(0).nombre + "»", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            usa(l.get(0));
                        }
                    }, true);
                    nota("Tiene que ser solo de este móvil. Si ya la usa otro, pide una distinta: se mezclarían las fotos.");
                } else paso("Probar otra vez", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        conecta();
                    }
                }, true);
                paso("Cambiar el enlace", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        conPadres(new Runnable() {
                            @Override
                            public void run() {
                                compartida();
                            }
                        });
                    }
                }, false);
                paso("Entrar con otra cuenta", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        fueraSesion();
                    }
                }, false);
            }
        });
    }

    private void usa(final Graph.Item i) {
        di("Comprobando que se puede guardar en ella…");
        fondo(new Trabajo<Void>() {
            @Override
            public Void haz() throws Exception {
                // Crear la papelera, que hace falta siempre, dice si de verdad se puede escribir.
                if (!datos.opcion("soloVer")) Sincro.propia(datos).comparte(i.unidad, i.id).creaRuta("Papelera");
                return null;
            }

            @Override
            public void listo(Void v) {
                olvidaSitio();
                datos.conecta(i);
                decide();
            }
        });
    }

    private void ponNombre(String mo, String ba) {
        String c = ba + "/" + mo;
        if (!c.equals(datos.e.getString("puesta", ""))) {
            Memoria.de(this).olvidaTodo();
            datos.e.edit().remove("frenos").remove("respuestas").commit();
        }
        datos.p.edit().putString("movil", mo).putString("base", ba).commit();
        datos.e.edit().putString("puesta", c).remove("confirmar").commit();
        visor = null;
        decide();
    }

    // --- Álbumes ---

    private void albumes() {
        final boolean primera = datos.aMano().isEmpty();
        final Map<String, Integer> antes = Sincro.albumesDeAntes(datos);
        final List<String> nuevosAntes = Sincro.pendientes(datos);
        if (antes != null) completa(antes, nuevosAntes);
        // Lo que ya se sabe se enseña al momento; si al mirar otra vez hay cambios, se pone al día sin moverse del sitio.
        if (antes != null && !antes.isEmpty()) pintaAlbumes(primera, antes, nuevosAntes, pantalla.equals("albumes") ? alto() : 0);
        else {
            nueva("albumes", "Álbumes", null);
            nota("Buscando álbumes…");
        }
        fondo(new Trabajo<Map<String, Integer>>() {
            private List<String> nuevos;

            @Override
            public Map<String, Integer> haz() {
                Map<String, Integer> m = Sincro.albumes(MainActivity.this);
                nuevos = Sincro.nuevos(MainActivity.this, null, false);
                completa(m, nuevos);
                return m;
            }

            @Override
            public void listo(Map<String, Integer> m) {
                if (antes == null || antes.isEmpty() || !m.equals(antes) || !nuevos.equals(nuevosAntes)) pintaAlbumes(primera, m, nuevos, alto());
            }
        });
    }

    private void completa(Map<String, Integer> m, List<String> nuevos) {
        for (String a : datos.aMano()) if (!m.containsKey(a)) m.put(a, 0);
        for (String a : nuevos) if (!m.containsKey(a)) m.put(a, 0);
        for (String a : Sincro.lista(datos, "nube_nuevos")) if (!m.containsKey(a)) m.put(a, 0);
    }

    private void pintaAlbumes(final boolean primera, final Map<String, Integer> m, List<String> nuevos, final int alto) {
        nueva("albumes", "Álbumes", primera ? "Marca los álbumes del móvil que quieres tener iguales en OneDrive."
                : "Los que se sincronizan quedan iguales en el móvil y en OneDrive. Si quitas uno, sus fotos se quedan en OneDrive y a su carpeta se le añade «(no sincronizado)».");
        if (m.isEmpty()) nota("No hay ningún álbum con fotos.");
        List<String> si = new ArrayList<>(), no = new ArrayList<>();
        for (String a : m.keySet()) if (!nuevos.contains(a) && !datos.oculto(a)) (datos.elegido(a) ? si : no).add(a);
        Comparator<String> porFotos = new Comparator<String>() {
            @Override
            public int compare(String a, String b) {
                return m.get(b) - m.get(a);
            }
        };
        Collections.sort(si, porFotos);
        Collections.sort(no, porFotos);
        if (!nuevos.isEmpty()) {
            apartado("Nuevos, por decidir");
            for (String a : nuevos) nuevo(a, m.containsKey(a) ? m.get(a) : 0);
        }
        final List<Switch> todos = new ArrayList<>();
        if (!si.isEmpty()) apartado("Se sincronizan");
        for (String a : si) album(a, m.get(a), !primera);
        if (!no.isEmpty() && !primera) apartado("No se sincronizan");
        for (String a : no) todos.add(album(a, m.get(a), !primera));
        if (primera && !no.isEmpty()) paso("Marcar todos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                for (Switch s : todos) s.setChecked(true);
            }
        }, false);
        paso("Listo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (datos.aMano().isEmpty()) {
                    di("Marca al menos un álbum");
                    return;
                }
                // Lo que se ha visto y no se ha marcado es que no; los que salgan después, se preguntan.
                if (primera) for (String a : m.keySet()) if (!datos.elegido(a)) datos.elige(a, false);
                Sincro.programa(MainActivity.this, false);
                Sincro.pronto(MainActivity.this);
                inicio();
            }
        }, true);
        final ScrollView s = rollo;
        if (alto > 0) s.post(new Runnable() {
            @Override
            public void run() {
                s.scrollTo(0, alto);
            }
        });
    }

    private ScrollView rollo;

    private int alto() {
        return rollo == null ? 0 : rollo.getScrollY();
    }

    // --- Álbumes ocultos ---

    private void ocultar(LinearLayout c, final String a) {
        TextView v = Pinta.texto(this, "Ocultar", 14, Pinta.ACENTO, true);
        v.setPadding(0, Pinta.dp(this, 10), Pinta.dp(this, 24), Pinta.dp(this, 6));
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                datos.oculta(a, true);
                di("Oculto. Está en Ajustes > Álbumes ocultos");
                albumes();
            }
        });
        c.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void ocultos() {
        nueva("ocultos", "Álbumes ocultos", "No salen en Álbumes, en el visor ni en las búsquedas. Si se sincronizaban, se siguen sincronizando.");
        List<String> l = new ArrayList<>(datos.ocultos());
        Collections.sort(l, String.CASE_INSENSITIVE_ORDER);
        if (l.isEmpty()) nota("No hay ninguno. Para ocultar uno, pulsa «Ocultar» en la pestaña Álbumes.");
        for (final String a : l) {
            LinearLayout c = tarjeta();
            c.addView(Pinta.texto(this, a.substring(a.lastIndexOf('/') + 1), 17, Pinta.TEXTO, true));
            c.addView(Pinta.texto(this, a, 14, Pinta.SUAVE, false));
            LinearLayout f = new LinearLayout(this);
            f.addView(Pinta.boton(this, "Ver fotos", false, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    if (visor == null) visor = new Visor(MainActivity.this, datos);
                    visor.abreAlbum(a);
                }
            }), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            p.leftMargin = Pinta.dp(this, 10);
            f.addView(Pinta.boton(this, "Mostrar", true, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    datos.oculta(a, false);
                    ocultos();
                }
            }), p);
            c.addView(f, Pinta.ancho(this, 12));
        }
        paso("Volver a Ajustes", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ajustes();
            }
        }, false);
    }

    void apartado(String t) {
        caja.addView(Pinta.texto(this, t, 19, Pinta.ACENTO, true), Pinta.ancho(this, 26));
    }

    /** Lo que se vio en la última sincronización: cuántas en cada lado y qué falta. */
    private String cuentas(String a) {
        try {
            JSONObject j = new JSONObject(datos.e.getString("cuentas", "{}")).optJSONObject(Motor.clave(a));
            if (j == null) return "";
            java.text.NumberFormat f = java.text.NumberFormat.getInstance(new java.util.Locale("es", "ES"));
            StringBuilder s = new StringBuilder("\n\nAl empezar la última sincronización:\nMóvil: " + f.format(j.getInt("m")) + " · OneDrive: " + f.format(j.getInt("n")));
            if (j.getInt("b") > 0) s.append("\nPor bajar al móvil: ").append(f.format(j.getInt("b"))).append(" (")
                    .append(android.text.format.Formatter.formatShortFileSize(this, j.getLong("t"))).append(")");
            if (j.getInt("s") > 0) s.append("\nPor subir: ").append(f.format(j.getInt("s")));
            if (j.getInt("v") > 0) s.append("\nVacías en OneDrive (0 bytes, no se pueden copiar): ").append(f.format(j.getInt("v")));
            return s.toString();
        } catch (JSONException e) {
            return "";
        }
    }

    private static String detalle(String a, int n) {
        return a + "\n" + (n == 0 ? "Está en OneDrive" : n == 1 ? "1 foto" : n + " fotos");
    }

    private Switch album(final String a, int n, final boolean yaMismo) {
        Switch s = interruptor(a.substring(a.lastIndexOf('/') + 1), detalle(a, n) + (datos.elegido(a) ? cuentas(a) : ""), datos.elegido(a), new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean v) {
                datos.elige(a, v);
                if (yaMismo) Sincro.pronto(MainActivity.this);
            }
        });
        ocultar((LinearLayout) ((LinearLayout) s.getParent()).getChildAt(0), a);
        return s;
    }

    private void nuevo(final String a, int n) {
        LinearLayout c = tarjeta();
        c.addView(Pinta.texto(this, a.substring(a.lastIndexOf('/') + 1), 17, Pinta.TEXTO, true));
        c.addView(Pinta.texto(this, detalle(a, n), 14, Pinta.SUAVE, false));
        LinearLayout f = new LinearLayout(this);
        for (final boolean si : new boolean[]{true, false}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            if (!si) p.leftMargin = Pinta.dp(this, 10);
            f.addView(Pinta.boton(this, si ? "Sincronizar" : "No", si, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    datos.elige(a, si);
                    if (si) Sincro.pronto(MainActivity.this);
                    albumes();
                }
            }), p);
        }
        c.addView(f, Pinta.ancho(this, 12));
        ocultar(c, a);
    }

    // --- Inicio ---

    static String progreso() {
        if (Sincro.album.isEmpty()) return "Mirando qué ha cambiado…";
        String a = Sincro.album.substring(Sincro.album.lastIndexOf('/') + 1);
        return Sincro.total == 0 ? a : a + ": " + Sincro.hechas + " de " + Sincro.total;
    }

    private void inicio() {
        nueva("inicio", "Fotos al día", null);
        final boolean marcha = Sincro.enMarcha();
        LinearLayout c = tarjeta();
        String parada = datos.e.getString("parada", null);
        long ultima = datos.e.getLong("ultima", 0);
        final TextView t = Pinta.texto(this, marcha ? progreso() : ultima == 0 ? "Aún no se ha sincronizado"
                : parada != null ? "Sin terminar" : "Todo al día", 20, Pinta.TEXTO, true);
        c.addView(t);
        if (!marcha && parada != null) c.addView(Pinta.texto(this, parada, 15, Pinta.ERROR, false), Pinta.ancho(this, 6));
        if (!marcha && ultima > 0) c.addView(Pinta.texto(this, "Última vez: " + DateUtils.getRelativeTimeSpanString(ultima,
                System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS) + "\n" + datos.e.getString("resumen", ""),
                15, Pinta.SUAVE, false), Pinta.ancho(this, 6));
        c.addView(Pinta.texto(this, "Cuenta: " + datos.e.getString("nombre", "") + "\nCarpeta: " + datos.sitio() + "\nFotos iguales en los dos sitios: "
                + Memoria.de(this).cuantas() + "\nVersión " + Actualizador.instalada(this), 15, Pinta.SUAVE, false), Pinta.ancho(this, 6));

        final boolean ninos = datos.opcion("ninos");
        if (!marcha && !ninos) frenos();
        if (!ninos) {
            int nuevos = Sincro.pendientes(datos).size();
            if (nuevos > 0) fila(nuevos == 1 ? "Hay 1 álbum nuevo" : "Hay " + nuevos + " álbumes nuevos", "Toca para decidir si se sincronizan.", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    albumes();
                }
            });
            cola();
        }
        if (!datos.conSesion()) paso("Entrar otra vez en la cuenta", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cuenta(null);
            }
        }, true);
        else paso(marcha ? "Parar" : "Sincronizar ahora", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (Sincro.enMarcha()) {
                    Sincro.parar = true;
                    di("Parando…");
                } else sincroniza();
            }
        }, !marcha);
        if (!marcha) problemas();
        if (ninos) paso("Ver el historial", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                conPadres(new Runnable() {
                    @Override
                    public void run() {
                        historial();
                    }
                });
            }
        }, false);
        else {
            apartado("Historial");
            sesiones(8, 0, false);
        }
        final int mia = vez;
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mia != vez || !vista) return;
                if (Sincro.enMarcha() != marcha) {
                    inicio();
                    if (marcha && Actualizador.esperando(MainActivity.this)) Actualizador.buscar(MainActivity.this, false);
                    return;
                }
                if (marcha) t.setText(progreso());
                h.postDelayed(this, 700);
            }
        }, 700);
    }

    // --- Historial ---

    private long mirada;
    private boolean desdeTodo;

    private void historial() {
        nueva("historial", "Historial", "Toca una sincronización para ver foto a foto lo que hizo. Se guarda 90 días, solo en este móvil.");
        sesiones(50, 0, true);
    }

    private void sesiones(final int cuantas, final int desde, final boolean todo) {
        List<Historial.Sesion> l = Memoria.de(this).sesiones(cuantas + 1, desde);
        if (l.isEmpty()) nota("Aquí saldrá cada sincronización a partir de ahora.");
        long ahora = System.currentTimeMillis();
        for (int i = 0; i < Math.min(cuantas, l.size()); i++) {
            final Historial.Sesion s = l.get(i);
            boolean ya = s.id == Sincro.sesion;
            LinearLayout c = tarjeta();
            c.addView(Pinta.texto(this, Historial.cuando(s, ahora), 17, Pinta.TEXTO, true));
            if (ya || s.fin == 0 || s.como != null) c.addView(Pinta.texto(this, Historial.estado(s, ya), 14, ya ? Pinta.ACENTO : Pinta.ERROR, true));
            c.addView(Pinta.texto(this, Historial.resumen(s), 15, Pinta.SUAVE, false));
            String t = Historial.seguidas(s, ahora);
            if (t != null) c.addView(Pinta.texto(this, t, 14, Pinta.SUAVE, false));
            c.setOnClickListener(new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    sesion(s.id, todo);
                }
            });
        }
        if (l.size() > cuantas) paso(todo ? "Ver más" : "Ver todo el historial", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (todo) {
                    caja.removeView(v);
                    sesiones(cuantas, desde + cuantas, true);
                } else historial();
            }
        }, false);
    }

    /** Una sincronización por dentro. */
    private void sesion(final long id, final boolean todo) {
        final Memoria mem = Memoria.de(this);
        Historial.Sesion s = mem.sesion(id);
        if (s == null) { // Se ha juntado con la anterior, o ya ha caducado.
            inicio();
            return;
        }
        mirada = id;
        desdeTodo = todo;
        long ahora = System.currentTimeMillis();
        boolean ya = id == Sincro.sesion;
        nueva("sesion", Historial.cuando(s, ahora), null);
        LinearLayout c = tarjeta();
        c.addView(Pinta.texto(this, Historial.estado(s, ya), 20, !ya && (s.fin == 0 || s.como != null) ? Pinta.ERROR : Pinta.TEXTO, true));
        String t = Historial.seguidas(s, ahora);
        StringBuilder b = new StringBuilder();
        if (s.como != null) b.append(s.como).append('\n');
        else if (!ya && s.fin == 0) b.append("Android cerró la app o se apagó el móvil. Lo que faltaba se hace en la siguiente.\n");
        if (s.cola) b.append("Solo cambios de carpeta pedidos en el visor.\n");
        if (t != null) b.append(t).append('\n');
        else if (ya) b.append("Lleva ").append(Historial.duracion(ahora - s.inicio)).append('\n');
        else if (s.fin > 0) b.append("Duró ").append(Historial.duracion(s.fin - s.inicio)).append('\n');
        b.append(Historial.resumen(s));
        c.addView(Pinta.texto(this, b, 15, Pinta.SUAVE, false), Pinta.ancho(this, 6));
        if (ya) paso("Actualizar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                sesion(id, todo);
            }
        }, false);
        for (int i = 0; i < Historial.TIPOS; i++) {
            final int tipo = i;
            if (s.n[tipo] == 0) continue;
            apartado(Historial.titulo(tipo) + ": " + Historial.numero(s.n[tipo]));
            Map<String, Integer> m = mem.porAlbum(id, tipo);
            if (m.size() > 1) {
                StringBuilder a = new StringBuilder();
                int ocultas = 0;
                for (Map.Entry<String, Integer> e : m.entrySet()) {
                    if (datos.oculto(e.getKey())) ocultas += e.getValue();
                    else a.append(a.length() == 0 ? "" : "\n").append(deAlbum(e.getKey())).append(": ").append(Historial.numero(e.getValue()));
                }
                if (ocultas > 0) a.append(a.length() == 0 ? "" : "\n").append("Álbumes ocultos: ").append(Historial.numero(ocultas));
                nota(a.toString());
            }
            movimientos(mem.movimientos(id, tipo, 0, 15));
            if (s.n[tipo] > 15) paso("Ver todas (" + Historial.numero(s.n[tipo]) + ")", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    nueva("tipo", Historial.titulo(tipo), null);
                    mas(id, tipo, 0);
                }
            }, false);
            if (tipo == Historial.QUITADA) {
                paso("Que la Galería se ponga al día", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        refresca(mem.movimientos(id, tipo, 0, 5000));
                    }
                }, false);
                nota("Púlsalo si alguna de estas sigue saliendo en la Galería.");
            }
            if (tipo == Historial.PAPELERA) nota("Se guardan un año en la papelera de OneDrive.");
        }
    }

    /** Añade las siguientes cien. */
    private void mas(final long id, final int tipo, final int desde) {
        List<Historial.Movimiento> l = Memoria.de(this).movimientos(id, tipo, desde, 101);
        movimientos(l.subList(0, Math.min(100, l.size())));
        if (l.size() > 100) paso("Ver más", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                caja.removeView(v);
                mas(id, tipo, desde + 100);
            }
        }, false);
    }

    private static String deAlbum(String a) {
        return a == null || a.isEmpty() ? "OneDrive" : a.substring(a.lastIndexOf('/') + 1);
    }

    private void movimientos(List<Historial.Movimiento> l) {
        if (l.isEmpty()) return;
        LinearLayout c = tarjeta();
        boolean primera = true;
        for (Historial.Movimiento m : l) {
            boolean oculta = m.album != null && datos.oculto(m.album);
            c.addView(Pinta.texto(this, oculta ? "De un álbum oculto" : m.nombre, 15, Pinta.TEXTO, false), Pinta.ancho(this, primera ? 0 : 12));
            primera = false;
            String t = Historial.hora(m.cuando) + (oculta ? "" : " · " + deAlbum(m.album))
                    + (m.tam > 0 ? " · " + android.text.format.Formatter.formatShortFileSize(this, m.tam) : "")
                    + (m.porque == null || oculta ? "" : "\n" + m.porque);
            c.addView(Pinta.texto(this, t, 13, Pinta.SUAVE, false));
        }
    }

    private void cola() {
        int n = Memoria.de(this).ordenes().size();
        final List<Cola.Orden> mal = Memoria.de(this).fallidas();
        if (n > 0) nota("Fotos por mover de carpeta: " + n + (Sincro.redVale(this, datos.red()) ? "." : ". Esperan a que haya " + nombreRed(datos.red()) + "."));
        if (mal.isEmpty()) return;
        LinearLayout c = tarjeta();
        c.addView(Pinta.texto(this, "Fotos que no se han podido mover: " + mal.size(), 17, Pinta.ERROR, true));
        c.addView(Pinta.texto(this, mal.get(0).nombre + ": " + mal.get(0).error, 15, Pinta.SUAVE, false), Pinta.ancho(this, 6));
        c.addView(Pinta.boton(this, "Probar otra vez", true, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Memoria.de(MainActivity.this).reintenta();
                Sincro.cola(MainActivity.this);
                inicio();
            }
        }), Pinta.ancho(this, 12));
        c.addView(Pinta.boton(this, "Dejarlas donde están", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Memoria.de(MainActivity.this).descarta();
                inicio();
            }
        }), Pinta.ancho(this, 8));
    }

    static String nombreRed(String r) {
        return r.equals("wifi") ? "wifi" : r.equals("datos") ? "datos móviles" : "conexión";
    }

    private void sincroniza() {
        if (datos.itinerando()) {
            di(Datos.ITINERANCIA);
            return;
        }
        if (!Sincro.redVale(this, datos.red())) {
            pregunta("Ahora no hay " + nombreRed(datos.red()), "¿Sincronizar esta vez con la conexión que haya?", "Sincronizar", new Runnable() {
                @Override
                public void run() {
                    SincroService.arranca(MainActivity.this, true, false);
                }
            });
            return;
        }
        SincroService.arranca(this, false, false);
    }

    private void frenos() {
        try {
            JSONArray a = new JSONArray(datos.e.getString("frenos", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject j = a.getJSONObject(i);
                final String album = j.getString("album");
                final int m = j.getInt("movil"), n = j.getInt("nube");
                LinearLayout c = tarjeta();
                c.addView(Pinta.texto(this, "Faltan muchas fotos en " + album, 17, Pinta.ERROR, true));
                c.addView(Pinta.texto(this, (m > 0 ? "Ya no están en el móvil: " + m + ".\n" : "")
                        + (n > 0 ? "Ya no están en OneDrive: " + n + ".\n" : "")
                        + "No toco nada en el otro lado hasta que lo confirmes.", 15, Pinta.SUAVE, false), Pinta.ancho(this, 6));
                c.addView(Pinta.boton(this, "Recuperarlas", true, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Sincro.responde(datos, album, -1);
                        sincroniza();
                    }
                }), Pinta.ancho(this, 12));
                c.addView(Pinta.boton(this, "Las he quitado yo", false, new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pregunta("¿Quitar " + (m + n) + " fotos?", "Van a la papelera de OneDrive y allí se guardan un año.",
                                "Quitar", new Runnable() {
                                    @Override
                                    public void run() {
                                        Sincro.responde(datos, album, m + n);
                                        sincroniza();
                                    }
                                });
                    }
                }), Pinta.ancho(this, 8));
            }
        } catch (JSONException e) {
            datos.e.edit().remove("frenos").apply();
        }
    }

    private void problemas() {
        try {
            JSONArray a = new JSONArray(datos.e.getString("problemas", "[]"));
            if (a.length() == 0) return;
            StringBuilder s = new StringBuilder("Sin copiar esta vez:");
            for (int i = 0; i < Math.min(8, a.length()); i++) s.append("\n• ").append(a.getString(i));
            if (a.length() > 8) s.append("\n… y más");
            nota(s.toString());
        } catch (JSONException e) {
            datos.e.edit().remove("problemas").apply();
        }
    }

    /** Las quitadas que ya no están en el disco: se hace que la galería reciba el aviso de borrado. */
    private void refresca(final List<Historial.Movimiento> quitadas) {
        di("Poniendo al día la Galería…");
        fondo(new Trabajo<int[]>() {
            @Override
            public int[] haz() throws Exception {
                File raiz = Sincro.movil(MainActivity.this).raiz;
                int bien = 0, estan = 0;
                for (Historial.Movimiento x : quitadas) {
                    if (!Movil.rutaBuena(x.album + "/" + x.nombre)) continue;
                    File f = new File(raiz, x.album + "/" + x.nombre);
                    if (f.exists()) estan++;
                    else if (Galeria.fuerza(MainActivity.this, f)) bien++;
                }
                Galeria.limpia(MainActivity.this, raiz);
                return new int[]{bien, estan};
            }

            @Override
            public void listo(int[] n) {
                new AlertDialog.Builder(MainActivity.this).setTitle("Hecho").setMessage("Avisadas a la Galería: " + n[0]
                        + (n[1] > 0 ? "\nSiguen en el móvil de verdad: " + n[1] : "")
                        + "\n\nCierra la Galería del todo y vuelve a abrirla.").setPositiveButton("Vale", null).show();
            }
        });
    }

    // --- ¿Dónde está una foto? ---

    private void dondeEsta() {
        final EditText e = Pinta.campo(this, "IMG-20260101-WA0001.jpg");
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        new AlertDialog.Builder(this).setTitle("Nombre de la foto").setMessage("Entero o una parte. En la Galería sale en los detalles.")
                .setView(conMargen(e)).setNegativeButton("Cancelar", null)
                .setPositiveButton("Buscar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        String t = e.getText().toString().trim();
                        if (t.length() < 4) di("Escribe al menos 4 letras o números");
                        else busca1(t);
                    }
                }).show();
    }

    private void busca1(final String t) {
        nueva("donde", t, null);
        final TextView espera = nota("Buscando…");
        fondo(new Trabajo<List<String>>() {
            private final List<File> fantasmas = new ArrayList<>();

            @Override
            public List<String> haz() throws Exception {
                List<String> l = new ArrayList<>();
                java.util.Set<String> vistas = new java.util.HashSet<>();
                Movil m = Sincro.movil(MainActivity.this);
                String raiz = m.raiz.getPath() + "/", k = Motor.clave(t);
                try (android.database.Cursor c = getContentResolver().query(android.provider.MediaStore.Files.getContentUri("external"),
                        new String[]{android.provider.MediaStore.Files.FileColumns.DATA},
                        android.provider.MediaStore.Files.FileColumns.DISPLAY_NAME + " LIKE ?", new String[]{"%" + t + "%"}, null)) {
                    while (c != null && c.moveToNext() && l.size() < 40) {
                        File f = new File(c.getString(0));
                        String r = f.getPath().startsWith(raiz) ? f.getPath().substring(raiz.length()) : f.getPath();
                        vistas.add(r);
                        if (f.exists()) l.add(r + "\nEstá en el móvil y la Galería la enseña." + estado(r));
                        else {
                            fantasmas.add(f);
                            l.add(r + "\nYa no existe, pero la Galería la recuerda.");
                        }
                    }
                }
                for (String a : m.albumes().keySet()) for (File f : m.fotos(a)) {
                    String r = a + "/" + f.getName();
                    if (Motor.clave(f.getName()).contains(k) && !vistas.contains(r) && l.size() < 40) l.add(r + "\nEstá en el móvil." + estado(r));
                }
                for (Movil.Tirada x : m.papelera()) if (Motor.clave(new File(x.ruta).getName()).contains(k) && l.size() < 40)
                    l.add(x.ruta + "\nEn la papelera del móvil, desde " + DateUtils.getRelativeTimeSpanString(x.cuando) + ".");
                return l;
            }

            private String estado(String r) {
                int p = r.lastIndexOf('/');
                if (p < 0) return "";
                String a = r.substring(0, p);
                if (!datos.elegido(a)) return " Este álbum no se sincroniza.";
                return Memoria.de(MainActivity.this).filas(Motor.clave(a)).containsKey(Motor.clave(r.substring(p + 1)))
                        ? " Consta igual en OneDrive." : " Aún no consta en OneDrive.";
            }

            @Override
            public void listo(List<String> l) {
                espera.setText(l.isEmpty() ? "No está en el móvil, ni en la papelera del móvil, ni en la lista de fotos de Android." : "Encontrada en " + l.size() + (l.size() == 1 ? " sitio" : " sitios"));
                for (String x : l) {
                    int p = x.indexOf('\n');
                    fila(x.substring(0, p), x.substring(p + 1), null);
                }
                if (t.matches("[^/\\\\]+\\.[A-Za-z0-9]{3,4}") && !new File(Sincro.movil(MainActivity.this).raiz, "DCIM/Camera/" + t).exists())
                    paso("Sigue saliendo en la Cámara: que la olvide", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            Historial.Movimiento m = new Historial.Movimiento();
                            m.album = "DCIM/Camera";
                            m.nombre = t;
                            refresca(Collections.singletonList(m));
                        }
                    }, true);
                if (!fantasmas.isEmpty()) paso("Que la Galería olvide las que ya no existen", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        Movil m = Sincro.movil(MainActivity.this);
                        for (File f : fantasmas) m.avisa(f);
                        di("Hecho");
                        busca1(t);
                    }
                }, true);
            }
        });
    }

    // --- Papelera ---

    private void papelera() {
        nueva("papelera", "Papelera", "Las fotos borradas se guardan un año en OneDrive, en " + datos.papelera()
                + ", con las mismas carpetas que en el móvil.");
        paso("Ver la papelera de OneDrive", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                visor = new Visor(MainActivity.this, datos);
                visor.aPapelera();
                visor.pinta();
            }
        }, true);
        apartado("En el móvil");
        nota("Fotos que has movido a otra carpeta de OneDrive, y versiones anteriores de las que han cambiado. Se quedan 30 días.");
        final TextView t = nota("Mirando…");
        final Movil m = Sincro.movil(this);
        fondo(new Trabajo<List<Movil.Tirada>>() {
            @Override
            public List<Movil.Tirada> haz() {
                return m.papelera();
            }

            @Override
            public void listo(final List<Movil.Tirada> l) {
                t.setText(l.isEmpty() ? "Está vacía." : l.size() == 1 ? "1 foto" : l.size() + " fotos");
                if (l.isEmpty()) return;
                paso("Recuperar todas", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        recupera(m, l);
                    }
                }, false);
                paso("Vaciar", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        pregunta("¿Vaciar la papelera?", "Estas fotos se borran del móvil para siempre.", "Vaciar", new Runnable() {
                            @Override
                            public void run() {
                                fondo(new Trabajo<Void>() {
                                    @Override
                                    public Void haz() {
                                        for (Movil.Tirada x : l) m.quita(x);
                                        return null;
                                    }

                                    @Override
                                    public void listo(Void v) {
                                        papelera();
                                    }
                                });
                            }
                        });
                    }
                }, false);
                for (final Movil.Tirada x : l.subList(0, Math.min(200, l.size())))
                    fila(new File(x.ruta).getName(), x.ruta + "\n" + DateUtils.getRelativeTimeSpanString(x.cuando)
                            + " · Toca para recuperarla", new View.OnClickListener() {
                        @Override
                        public void onClick(View v) {
                            recupera(m, Collections.singletonList(x));
                        }
                    });
            }
        });
    }

    private void recupera(final Movil m, final List<Movil.Tirada> l) {
        fondo(new Trabajo<Integer>() {
            @Override
            public Integer haz() {
                int mal = 0;
                for (Movil.Tirada x : l) try {
                    m.recupera(x);
                } catch (IOException e) {
                    mal++;
                }
                return mal;
            }

            @Override
            public void listo(Integer mal) {
                di(mal == 0 ? "Recuperado. En la próxima sincronización vuelve a OneDrive" : "No se han podido recuperar " + mal);
                papelera();
            }
        });
    }

    // --- Ajustes y copia ---

    private void ajustes() {
        conPadres(new Runnable() {
            @Override
            public void run() {
                verAjustes();
            }
        });
    }

    private void verAjustes() {
        nueva("ajustes", "Ajustes", null);
        final boolean ver = datos.opcion("soloVer");
        Runnable prog = new Runnable() {
            @Override
            public void run() {
                Sincro.programa(MainActivity.this, true);
            }
        };
        if (!ver) {
            apartado("Conexión");
            LinearLayout f = new LinearLayout(this);
            final String[][] redes = {{"wifi", "Solo wifi"}, {"datos", "Solo datos"}, {"ambas", "Ambas"}};
            for (int i = 0; i < 3; i++) {
                final String red = redes[i][0];
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1);
                if (i > 0) p.leftMargin = Pinta.dp(this, 8);
                TextView b = Pinta.boton(this, redes[i][1], red.equals(datos.red()), new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        datos.p.edit().putString("red", red).commit();
                        Sincro.programa(MainActivity.this, true);
                        verAjustes();
                    }
                });
                b.setTextSize(15);
                b.setPadding(4, 0, 4, 0);
                f.addView(b, p);
            }
            caja.addView(f, Pinta.ancho(this, 12));
        }
        opcion("sinItinerancia", "Bloquear datos en itinerancia", "Con la red de otro país, la app no usa datos móviles para nada. El wifi sigue funcionando.", prog);
        if (!ver) {
            if (!datos.opcion("ninos")) {
                int k = datos.ocultos().size();
                apartado("Álbumes");
                paso(k == 0 ? "Álbumes ocultos" : "Álbumes ocultos (" + k + ")", new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        ocultos();
                    }
                }, false);
            }
            apartado("Sincronización");
        }
        if (!ver) {
        opcion("auto", "Sincronizar sola", "Cada hora y al poco de hacer una foto.", prog);
        opcion("soloCarga", "Solo cargando", "Espera a que el móvil esté enchufado.", prog);
        opcion("borrados", "Quitar de la galería lo que quites en OneDrive", "Si allí borras una foto o la cambias de carpeta, sale de este móvil.", null);
        nota(datos.opcion("ninos") ? "OneDrive está protegido: lo que se borre en este móvil se queda en OneDrive."
                : "Lo que borres en Cámara y en WhatsApp pasa a la papelera de OneDrive y allí se borra al año. Lo que borres en otros álbumes se queda en OneDrive.");
        paso("Papelera", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                papelera();
            }
        }, false);
        paso("¿Dónde está una foto?", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                dondeEsta();
            }
        }, false);
        }
        apartado("Seguridad");
        opcion("huella", "Pedir la huella", "Al abrir esta app.", null);
        if (datos.opcion("caras") && !datos.opcion("ninos")) paso("Borrar todo lo reconocido", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pregunta("¿Borrar caras y personas?", "Se borran de este móvil las caras, los nombres y los álbumes creados, y se apaga el reconocimiento. Las fotos no se tocan.", "Borrar", new Runnable() {
                    @Override
                    public void run() {
                        Escaner.parar = true;
                        datos.opcion("caras", false);
                        fondo(new Trabajo<Void>() {
                            @Override
                            public Void haz() throws Exception {
                                for (int i = 0; i < 100 && Escaner.enMarcha(); i++) Thread.sleep(200);
                                Indice.de(MainActivity.this).borraTodo();
                                return null;
                            }

                            @Override
                            public void listo(Void v) {
                                gente = null;
                                visor = null;
                                verAjustes();
                            }
                        });
                    }
                });
            }
        }, false);
        opcion("capturas", "Permitir capturas de pantalla", "Dentro de esta app.", new Runnable() {
            @Override
            public void run() {
                protege(getWindow());
            }
        });
        if (!ver && !getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
            paso("Permitir que trabaje en segundo plano", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    try {
                        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                                Uri.parse("package:" + getPackageName())));
                    } catch (ActivityNotFoundException e) {
                        startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
                    }
                }
            }, false);

        apartado("Copia de la configuración");
        nota("Guárdala fuera del móvil, por ejemplo en OneDrive, para tenerla si lo restauras. Lleva el identificador, las carpetas, los álbumes, los ajustes y las personas con sus grupos. Va cifrada con una contraseña que eliges tú. "
                + "No lleva fotos ni la sesión: al restaurarla hay que volver a entrar en la cuenta.");
        paso("Hacer una copia", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                haceCopia();
            }
        }, false);
        restaurar();

        if (!datos.opcion("ninos")) {
            apartado("Familia");
            nota("Crea un archivo para el móvil de otra persona. Al abrirlo con la app instalada, queda configurada.");
            paso("Preparar el móvil de un familiar", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    familia();
                }
            }, false);
        } else {
        if (!ver) paso("Elegir álbumes", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                albumes();
            }
        }, false);
        paso("Quitar el modo niños", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pregunta("¿Quitar el modo niños?", "Desde este móvil se podrán mover fotos y cambiar los ajustes. Hay que volver a entrar en la cuenta.", "Quitar", new Runnable() {
                    @Override
                    public void run() {
                        datos.p.edit().putBoolean("ninos", false).putBoolean("soloVer", false).putString("codigo", "").commit();
                        visor = null;
                        fueraSesion();
                    }
                });
            }
        }, false);
        }
        apartado("Cuenta y versión");
        nota("Cuenta: " + datos.e.getString("nombre", "") + (ver ? "" : "\nCarpeta: " + datos.sitio()));
        if (!ver) paso(datos.compartida() ? "Cambiar la carpeta compartida" : "Cambiar el nombre o la carpeta", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (datos.compartida()) compartida();
                else nombre();
            }
        }, false);
        paso("Cerrar la sesión", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pregunta("¿Cerrar la sesión?", "Las fotos se quedan como están en los dos sitios.", "Cerrar", new Runnable() {
                    @Override
                    public void run() {
                        fueraSesion();
                    }
                });
            }
        }, false);
        fila("Versión " + Actualizador.instalada(this), "Se actualiza sola, aunque no la abras. Toca para buscar ahora.", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Actualizador.buscar(MainActivity.this, true);
            }
        });
    }

    private void fueraSesion() {
        Sincro.parar = true;
        fondo(new Trabajo<Void>() {
            @Override
            public Void haz() throws Exception {
                new Acceso(datos).sal();
                return null;
            }

            @Override
            public void listo(Void v) {
                visor = null;
                Visor.olvida(MainActivity.this);
                Sincro.programa(MainActivity.this, false);
                cuenta(null);
            }
        });
    }

    // --- Archivo para la familia ---

    private void familia() {
        nueva("familia", "Móvil de un familiar", "Elige cómo quedará. Cada persona entra luego con su propia cuenta de Microsoft.");
        nota("Nombre del móvil:");
        final EditText n = Pinta.campo(this, "Por ejemplo: Móvil de Ana");
        caja.addView(n, Pinta.ancho(this, 8));
        nota("Si sus fotos van a una carpeta de tu OneDrive: crea allí la carpeta, compártela con el correo de su cuenta con «Puede editar» y pega aquí el enlace. Solo podrá entrar en esa carpeta. Lo de abajo no hace falta entonces.");
        final EditText en = Pinta.campo(this, "https://1drv.ms/…");
        caja.addView(en, Pinta.ancho(this, 8));
        nota("Si van a su propio OneDrive, deja el enlace vacío. Carpeta de su OneDrive donde irán sus fotos:");
        final EditText b = Pinta.campo(this, "Fotos de móviles");
        b.setText(datos.base());
        caja.addView(b, Pinta.ancho(this, 8));
        nota("Carpeta por la que empieza el visor (opcional). En modo niños no se puede salir de ella:");
        final EditText ver = Pinta.campo(this, "Por ejemplo: Fotos familia");
        caja.addView(ver, Pinta.ancho(this, 8));
        final String[] red = {"wifi"};
        interruptor("Usar también datos", "Apagado, solo con wifi.", false, new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton x, boolean v) {
                red[0] = v ? "ambas" : "wifi";
            }
        });
        final EditText c = clave("Código de los padres (6 o más)");
        final Switch[] s = new Switch[2];
        s[0] = interruptor("Modo niños", "Las fotos de OneDrive solo se ven: ni borrar, ni mover, ni compartir. Los ajustes piden el código.", false, new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton x, boolean v) {
                c.setVisibility(v ? View.VISIBLE : View.GONE);
                ((View) s[1].getParent()).setVisibility(v ? View.VISIBLE : View.GONE);
            }
        });
        s[1] = interruptor("Solo ver", "Tampoco se suben las fotos de su móvil. La app pide a Microsoft permiso solo de lectura.", true, null);
        ((View) s[1].getParent()).setVisibility(View.GONE);
        c.setVisibility(View.GONE);
        caja.addView(c, Pinta.ancho(this, 16));
        paso("Crear el archivo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final String mo = n.getText().toString().trim(), ba = b.getText().toString().trim(), ve = ver.getText().toString().trim(),
                        co = c.getText().toString();
                final String pegado = en.getText().toString().trim(), enlace = Graph.enlace(pegado);
                if (!pegado.isEmpty() && enlace == null) {
                    di("Ese enlace no es de una carpeta de OneDrive");
                    return;
                }
                final boolean ninos = s[0].isChecked(), solo = ninos && s[1].isChecked();
                if (!Datos.nombreBueno(mo) || !Datos.baseBuena(ba) || !ve.isEmpty() && !Datos.baseBuena(ve)) {
                    di("Revisa los nombres: falta alguno o lleva signos que no valen");
                    return;
                }
                if (ninos && co.length() < 6) {
                    di("El código tiene que tener 6 letras o números, o más");
                    return;
                }
                fondo(new Trabajo<String>() {
                    @Override
                    public String haz() throws Exception {
                        return datos.paraFamilia(mo, ba, red[0], ve, ninos, solo, ninos ? co : null, enlace);
                    }

                    @Override
                    public void listo(String t) {
                        copiaTexto = t;
                        archivo(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, mo + ".fotosaldia"), FAMILIA);
                    }
                });
            }
        }, true);
    }

    private void comparte(final Uri u) {
        pregunta("Archivo creado", "Instala antes la app en el otro móvil y abre allí este archivo.", "Enviar", new Runnable() {
            @Override
            public void run() {
                Intent i = new Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, u)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                i.setClipData(ClipData.newRawUri("", u));
                startActivity(Intent.createChooser(i, "Enviar el archivo"));
            }
        });
    }

    private void haceCopia() {
        final EditText a = clave("Contraseña (8 letras o más)"), b = clave("Otra vez");
        LinearLayout l = Pinta.columna(this);
        int m = Pinta.dp(this, 20);
        l.setPadding(m, m / 2, m, 0);
        l.addView(a, Pinta.ancho(this, 0));
        l.addView(b, Pinta.ancho(this, 10));
        new AlertDialog.Builder(this).setTitle("Contraseña de la copia")
                .setMessage("Si la olvidas, la copia no se puede abrir.").setView(l).setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        final String c = a.getText().toString();
                        if (c.length() < 8 || !c.equals(b.getText().toString())) {
                            di(c.length() < 8 ? "Tiene que tener 8 letras o más" : "No son iguales");
                            haceCopia();
                            return;
                        }
                        fondo(new Trabajo<String>() {
                            @Override
                            public String haz() throws Exception {
                                JSONObject j = new JSONObject(datos.exporta());
                                if (datos.opcion("caras")) j.put("personas", Indice.de(MainActivity.this).exporta());
                                return Copia.cierra(j.toString(), c.toCharArray());
                            }

                            @Override
                            public void listo(String t) {
                                copiaTexto = t;
                                archivo(new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
                                        .setType("application/octet-stream").putExtra(Intent.EXTRA_TITLE, "fotos-al-dia.copia"), GUARDAR);
                            }
                        });
                    }
                }).show();
    }

    private void abreCopia() {
        archivo(new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*"), ABRIR);
    }

    private void archivo(Intent i, int que) {
        try {
            startActivityForResult(i, que);
        } catch (ActivityNotFoundException e) {
            di("Este móvil no tiene selector de archivos");
        }
    }

    @Override
    protected void onActivityResult(final int que, int r, Intent i) {
        super.onActivityResult(que, r, i);
        if (que == VOZ) {
            Oye o = oye;
            oye = null;
            List<String> l = r != RESULT_OK || i == null ? null : i.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS);
            if (o != null && l != null && !l.isEmpty()) o.dicho(l);
            return;
        }
        final Uri u = i == null ? null : i.getData();
        if (r != RESULT_OK || u == null) return;
        if (que == GUARDAR || que == FAMILIA) {
            final String t = copiaTexto;
            copiaTexto = null;
            if (t == null) {
                di("No se ha guardado. Prueba otra vez");
                return;
            }
            fondo(new Trabajo<Void>() {
                @Override
                public Void haz() throws Exception {
                    try (OutputStream s = getContentResolver().openOutputStream(u, "wt")) {
                        s.write(t.getBytes("UTF-8"));
                    }
                    return null;
                }

                @Override
                public void listo(Void v) {
                    if (que == FAMILIA) comparte(u);
                    else di("Copia guardada");
                }
            });
        } else if (que == ABRIR) leeArchivo(u);
    }

    interface Oye {
        /** Lo que se ha oído; lo más probable, lo primero. */
        void dicho(List<String> t);
    }

    private Oye oye;

    /** Abre el dictado del móvil. La app no usa el micrófono: solo recibe el texto. */
    void escucha(String pista, java.util.Collection<String> nombres, Oye o) {
        oye = o;
        try {
            startActivityForResult(new Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                    .putExtra(android.speech.RecognizerIntent.EXTRA_MAX_RESULTS, 6)
                    .putStringArrayListExtra("android.speech.extra.BIASING_STRINGS", new ArrayList<>(nombres)) // Nombres que conviene reconocer (Android 13).
                    .putExtra(android.speech.RecognizerIntent.EXTRA_PROMPT, pista), VOZ);
        } catch (ActivityNotFoundException | SecurityException e) {
            oye = null;
            di("Este móvil no tiene dictado. Puedes usar el micrófono del teclado");
        }
    }

    /** Una copia cifrada o un archivo de familia: se mira cuál es, se pregunta y se aplica. */
    private void leeArchivo(final Uri u) {
        fondo(new Trabajo<String>() {
            @Override
            public String haz() throws Exception {
                ByteArrayOutputStream s = new ByteArrayOutputStream();
                try (InputStream e = getContentResolver().openInputStream(u)) {
                    byte[] b = new byte[8192];
                    int n;
                    while ((n = e.read(b)) > 0) {
                        s.write(b, 0, n);
                        if (s.size() > 2000000) break;
                    }
                }
                String t = s.toString("UTF-8");
                if (!t.startsWith(Copia.MARCA) && !t.startsWith(Datos.FAMILIA)) throw new IOException("Ese archivo no es de esta app.");
                return t;
            }

            @Override
            public void listo(final String t) {
                conPadres(new Runnable() {
                    @Override
                    public void run() {
                        if (t.startsWith(Copia.MARCA)) pideClave(t);
                        else confirmaFamilia(t.substring(Datos.FAMILIA.length()));
                    }
                });
            }
        });
    }

    private void confirmaFamilia(final String t) {
        String m;
        try {
            JSONObject j = new JSONObject(t);
            boolean n = j.optBoolean("ninos"), v = j.optBoolean("soloVer");
            m = "Móvil: " + j.getString("movil") + (j.has("enlace") ? "\nCarpeta: una que te han compartido" : v ? "" : "\nCarpeta en OneDrive: " + j.getString("base"))
                    + "\nModo: " + (v ? "solo ver fotos" : n ? "niños" : "completo")
                    + "\n\nSustituye la configuración de ahora. Ábrelo solo si te lo ha enviado alguien de tu familia.";
        } catch (JSONException e) {
            di("El archivo está dañado");
            return;
        }
        pregunta("¿Configurar este móvil?", m, "Configurar", new Runnable() {
            @Override
            public void run() {
                aplica(t, null, false);
            }
        });
    }

    private void pideClave(final String t) {
        final EditText e = clave("Contraseña");
        new AlertDialog.Builder(this).setTitle("Restaurar la copia").setMessage("Sustituye la configuración de ahora.")
                .setView(conMargen(e)).setNegativeButton("Cancelar", null)
                .setPositiveButton("Restaurar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        aplica(t, e.getText().toString(), true);
                    }
                }).show();
    }

    private void aplica(final String t, final String clave, final boolean confirmar) {
        if (Sincro.enMarcha()) {
            di("Espera a que termine la sincronización");
            return;
        }
        fondo(new Trabajo<Void>() {
            @Override
            public Void haz() throws Exception {
                String limpio = clave == null ? t : Copia.abre(t, clave.toCharArray());
                Escaner.parar = true;
                for (int i = 0; i < 100 && Escaner.enMarcha(); i++) Thread.sleep(200);
                datos.importa(limpio);
                if (confirmar && !datos.enlace().isEmpty()) datos.enlace(datos.enlace()); // La copia puede ser de otro móvil: se confirma la carpeta.
                JSONObject gente = clave == null ? null : new JSONObject(limpio).optJSONObject("personas");
                if (gente != null) Indice.de(MainActivity.this).importa(gente);
                Memoria.de(MainActivity.this).olvidaTodo(); // Empareja de nuevo sin borrar ni repetir nada.
                // Tras restaurar se confirma el nombre, por si la copia es de otro móvil.
                datos.e.edit().remove("frenos").remove("respuestas").remove("nuevos").remove("nube_nuevos").remove("avisados")
                        .remove("puesta").putBoolean("confirmar", confirmar && !datos.opcion("soloVer")).commit();
                new Acceso(datos).sal(); // Los permisos pueden ser otros: hay que entrar de nuevo.
                return null;
            }

            @Override
            public void listo(Void v) {
                padres = false;
                gente = null;
                visor = null;
                Visor.olvida(MainActivity.this);
                protege(getWindow());
                Sincro.programa(MainActivity.this, false);
                di("Configuración aplicada");
                decide();
            }
        });
    }

    View conMargen(View v) {
        LinearLayout l = Pinta.columna(this);
        int m = Pinta.dp(this, 20);
        l.setPadding(m, m / 2, m, 0);
        l.addView(v, Pinta.ancho(this, 0));
        return l;
    }

    private EditText clave(String pista) {
        EditText e = Pinta.campo(this, pista);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        return e;
    }

    // --- Piezas ---

    /** Pantalla vacía con las pestañas abajo. */
    LinearLayout libre(String cual) {
        pantalla = cual;
        if (cual.equals("inicio") || cual.equals("fotos")) padres = false; // Al salir de los ajustes se vuelve a pedir el código.
        vez++;
        h.removeCallbacksAndMessages(null);
        LinearLayout todo = Pinta.columna(this), c = Pinta.columna(this);
        todo.addView(c, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        boolean ver = datos.opcion("soloVer") && datos.conSesion();
        if ((Sincro.listo(datos) || ver) && "inicio historial sesion tipo donde albumes fotos papelera ocultos ajustes personas persona quien creador".contains(cual)) {
            LinearLayout b = new LinearLayout(this);
            b.setBackgroundColor(Pinta.TARJETA);
            if (!ver) pestana(b, "Inicio", "inicio historial sesion tipo".contains(cual), new Runnable() {
                @Override
                public void run() {
                    inicio();
                }
            });
            if (!datos.opcion("ninos")) pestana(b, "Álbumes", cual.equals("albumes"), new Runnable() {
                @Override
                public void run() {
                    albumes();
                }
            });
            pestana(b, "Fotos", cual.equals("fotos"), new Runnable() {
                @Override
                public void run() {
                    fotos();
                }
            });
            if (!datos.opcion("ninos")) pestana(b, "Personas", "personas persona quien creador".contains(cual), new Runnable() {
                @Override
                public void run() {
                    personas();
                }
            });
            pestana(b, "Ajustes", cual.equals("ajustes") || cual.equals("papelera") || cual.equals("ocultos"), new Runnable() {
                @Override
                public void run() {
                    ajustes();
                }
            });
            todo.addView(b);
        }
        Pinta.poner(this, todo);
        return c;
    }

    private void pestana(LinearLayout b, String t, boolean esta, final Runnable r) {
        TextView v = Pinta.texto(this, t, 13, esta ? Pinta.ACENTO : Pinta.SUAVE, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(Pinta.dp(this, 56));
        v.setSelected(esta);
        v.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                r.run();
            }
        });
        b.addView(v, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
    }

    void nueva(String cual, String titulo, String texto) {
        LinearLayout c = libre(cual);
        ScrollView s = rollo = new ScrollView(this);
        s.setFillViewport(true);
        caja = Pinta.columna(this);
        int m = Pinta.dp(this, 20);
        caja.setPadding(m, m, m, m * 2);
        caja.addView(Pinta.texto(this, titulo, 28, Pinta.TEXTO, true));
        if (texto != null) nota(texto);
        s.addView(caja);
        c.addView(s, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.MATCH_PARENT));
    }

    TextView nota(String t) {
        TextView v = Pinta.texto(this, t, 15, Pinta.SUAVE, false);
        caja.addView(v, Pinta.ancho(this, 16));
        return v;
    }

    private void aviso(String t) {
        nota(t).setTextColor(Pinta.ERROR);
    }

    void paso(String t, View.OnClickListener al, boolean fuerte) {
        caja.addView(Pinta.boton(this, t, fuerte, al), Pinta.ancho(this, 12));
    }

    LinearLayout tarjeta() {
        LinearLayout c = Pinta.columna(this);
        int m = Pinta.dp(this, 18);
        c.setPadding(m, m, m, m);
        c.setBackground(Pinta.caja(this, Pinta.TARJETA, 20));
        caja.addView(c, Pinta.ancho(this, 16));
        return c;
    }

    void fila(String t, String abajo, View.OnClickListener al) {
        LinearLayout c = tarjeta();
        c.addView(Pinta.texto(this, t, 17, Pinta.TEXTO, true));
        if (abajo != null) c.addView(Pinta.texto(this, abajo, 14, Pinta.SUAVE, false));
        c.setOnClickListener(al);
    }

    private Switch interruptor(String t, String abajo, boolean v, CompoundButton.OnCheckedChangeListener al) {
        LinearLayout c = tarjeta();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout i = Pinta.columna(this);
        i.addView(Pinta.texto(this, t, 17, Pinta.TEXTO, true));
        i.addView(Pinta.texto(this, abajo, 14, Pinta.SUAVE, false));
        c.addView(i, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        final Switch s = new Switch(this);
        s.setChecked(v);
        s.setContentDescription(t);
        s.setOnCheckedChangeListener(al);
        s.setPadding(Pinta.dp(this, 12), 0, 0, 0);
        c.addView(s);
        c.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View x) {
                s.toggle();
            }
        });
        return s;
    }

    private void opcion(final String o, String t, String abajo, final Runnable luego) {
        interruptor(t, abajo, datos.opcion(o), new CompoundButton.OnCheckedChangeListener() {
            @Override
            public void onCheckedChanged(CompoundButton b, boolean v) {
                datos.opcion(o, v);
                if (luego != null) luego.run();
            }
        });
    }

    void pregunta(String t, String m, String si, final Runnable r) {
        new AlertDialog.Builder(this).setTitle(t).setMessage(m).setNegativeButton("Cancelar", null)
                .setPositiveButton(si, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int w) {
                        r.run();
                    }
                }).show();
    }

    void di(String t) {
        Toast.makeText(this, t, Toast.LENGTH_LONG).show();
    }

    <T> void fondo(final Trabajo<T> t) {
        final int mia = vez;
        new Thread(new Runnable() {
            @Override
            public void run() {
                T r = null;
                String e = null;
                try {
                    r = t.haz();
                } catch (Exception x) {
                    e = x instanceof IOException && x.getMessage() != null ? x.getMessage() : "No ha funcionado: " + x;
                }
                final T fin = r;
                final String error = e;
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        if (isDestroyed()) return;
                        if (error != null) di(error);
                        else if (mia == vez) t.listo(fin);
                    }
                });
            }
        }).start();
    }
}
