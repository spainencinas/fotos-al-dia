package es.fotosaldia;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageInfo;
import android.content.pm.PackageInstaller;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * Mira en el repositorio si hay una versión nueva y la instala. Android solo la acepta si lleva la misma firma que la
 * instalada, así que nadie puede colar otra app por aquí.
 */
final class Actualizador {
    private static final String SITIO = "https://raw.githubusercontent.com/spainencinas/fotos-al-dia/main/";
    private static final int MAXIMO = 90 << 20;
    private static final Handler RELOJ = new Handler(Looper.getMainLooper());
    private static boolean enCurso;
    private static AlertDialog aviso;

    private Actualizador() {
    }

    static long instalada(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).getLongVersionCode();
        } catch (PackageManager.NameNotFoundException e) {
            return 0;
        }
    }

    /** aMano: lo ha pedido el usuario, así que también se le dice si no hay nada nuevo o si ha fallado. */
    static void buscar(final Activity a, final boolean aMano) {
        if (enCurso) return;
        if (new Datos(a).itinerando()) {
            if (aMano) decir(a, Datos.ITINERANCIA);
            return;
        }
        enCurso = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                long v = -1;
                try {
                    v = Long.parseLong(new String(bajar(SITIO + "version.txt", 100), "UTF-8").trim());
                } catch (Exception e) {
                    // Sin internet o sin acceso a GitHub.
                }
                final long nueva = v;
                RELOJ.post(new Runnable() {
                    @Override
                    public void run() {
                        enCurso = false;
                        if (a.isFinishing() || a.isDestroyed()) return;
                        if (nueva > instalada(a)) {
                            if (aMano && (Sincro.enMarcha() || Escaner.enMarcha()))
                                decir(a, "Hay una versión nueva. Se instalará cuando termine lo que está haciendo.");
                            if (aMano || esperando(a) || new Datos(a).tocaActualizar(nueva)) ofrecer(a, nueva);
                        } else if (aMano) {
                            decir(a, nueva < 0 ? "No se ha podido mirar. Comprueba la conexión a internet."
                                    : "Ya tienes la última versión.");
                        }
                    }
                });
            }
        }).start();
    }

    /** Sin la app abierta: la instala sola si Android deja; si no, avisa. */
    static void enFondo(Context c) {
        if (new Datos(c).itinerando()) return;
        try {
            long v = Long.parseLong(new String(bajar(SITIO + "version.txt", 100), "UTF-8").trim());
            Datos d = new Datos(c);
            if (v <= instalada(c) || !esperando(c) && !d.tocaActualizar(v)) return;
            espera(c, v);
            if (MainActivity.alaVista || Sincro.enMarcha() || Escaner.enMarcha()) return; // No se corta nada: se pone al terminar.
            if (Build.VERSION.SDK_INT < 31 || !c.getPackageManager().canRequestPackageInstalls()) {
                avisar(c, "Hay una versión nueva", "Toca para abrir Fotos al día e instalarla.");
                return;
            }
            byte[] apk = bajar(SITIO + "fotos-al-dia.apk", MAXIMO);
            comprobar(c, apk);
            if (MainActivity.alaVista) return;
            d.actualizando(v);
            entregar(c, apk);
        } catch (Exception e) {
            // Sin internet, o aún publicándose. Se mira otra vez en unas horas.
        }
    }

    static void avisar(Context c, String titulo, String texto) {
        NotificationManager n = c.getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel("versiones", "Versiones nuevas", NotificationManager.IMPORTANCE_LOW));
        n.notify(3, new Notification.Builder(c, "versiones").setSmallIcon(R.drawable.ic_aviso).setContentTitle(titulo)
                .setContentText(texto).setAutoCancel(true).setContentIntent(PendingIntent.getActivity(c, 3,
                        new Intent(c, MainActivity.class), PendingIntent.FLAG_IMMUTABLE)).build());
    }

    /** Hay versión nueva, pero se está sincronizando: se apunta y se pone al terminar. */
    private static void espera(Context c, long nueva) {
        new Datos(c).e.edit().putLong("version_espera", nueva).apply();
    }

    static boolean esperando(Context c) {
        return new Datos(c).e.getLong("version_espera", 0) > instalada(c);
    }

    /** Al terminar un trabajo en segundo plano: si había una versión esperando, este es el momento. */
    static void trasTrabajo(Context c) {
        if (esperando(c)) enFondo(c);
    }

    private static void ofrecer(final Activity a, final long nueva) {
        if (Sincro.enMarcha() || Escaner.enMarcha()) {
            espera(a, nueva);
            return;
        }
        if (a.getPackageManager().canRequestPackageInstalls()) {
            instalar(a, nueva);
            return;
        }
        cerrarAviso();
        aviso = new AlertDialog.Builder(a).setTitle("Hay una versión nueva")
                .setMessage("Para que Fotos al día se actualice sola, da este permiso una vez: activa «Permitir de esta "
                        + "fuente» y vuelve a abrir Fotos al día.")
                .setPositiveButton("Dar permiso", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                                Uri.fromParts("package", a.getPackageName(), null)));
                    }
                }).setNegativeButton("Ahora no", null).show();
    }

    private static void instalar(final Activity a, final long nueva) {
        enCurso = true;
        cerrarAviso();
        aviso = new AlertDialog.Builder(a).setTitle("Actualizando Fotos al día")
                .setMessage("Instalando la versión " + nueva + ". Se cerrará y se volverá a abrir en unos segundos.")
                .setCancelable(false).show();
        final Context c = a.getApplicationContext();
        new Thread(new Runnable() {
            @Override
            public void run() {
                String fallo = null;
                try {
                    byte[] apk = bajar(SITIO + "fotos-al-dia.apk", MAXIMO);
                    comprobar(c, apk);
                    new Datos(c).actualizando(nueva);
                    entregar(c, apk);
                } catch (Ocupada e) {
                    espera(c, nueva);
                    terminar(c, null);
                } catch (Exception e) {
                    fallo = e.getMessage() == null ? e.toString() : e.getMessage();
                }
                if (fallo != null) terminar(c, "No se ha podido actualizar: " + fallo);
            }
        }).start();
    }

    /** Lo descargado tiene que ser esta misma app y más nueva. De la firma se encarga Android al instalar. */
    private static void comprobar(Context c, byte[] apk) throws IOException {
        File f = new File(c.getCacheDir(), "nueva.apk");
        try {
            try (OutputStream o = new FileOutputStream(f)) {
                o.write(apk);
            }
            PackageInfo p = c.getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
            if (p == null || !c.getPackageName().equals(p.packageName)) throw new IOException("la descarga no es válida");
            if (p.getLongVersionCode() <= instalada(c)) {
                throw new IOException("aún se está publicando. Prueba dentro de 10 minutos");
            }
        } finally {
            f.delete();
        }
    }

    private static final class Ocupada extends IOException {
        Ocupada() {
            super("hay una sincronización en marcha. Se instalará cuando termine");
        }
    }

    private static void entregar(Context c, byte[] apk) throws IOException {
        // Desde aquí no puede empezar otra sincronización, y si ya hay una no se instala.
        if (!Turno.reserva(android.os.SystemClock.elapsedRealtime())) throw new Ocupada();
        boolean bien = false;
        try {
            instala(c, apk);
            bien = true;
        } finally {
            if (!bien) Turno.libera();
        }
    }

    private static void instala(Context c, byte[] apk) throws IOException {
        PackageInstaller pi = c.getPackageManager().getPackageInstaller();
        PackageInstaller.SessionParams p =
                new PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL);
        p.setAppPackageName(c.getPackageName());
        p.setSize(apk.length);
        if (Build.VERSION.SDK_INT >= 31) {
            p.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
        }
        int id = pi.createSession(p);
        try (PackageInstaller.Session s = pi.openSession(id)) {
            try (OutputStream o = s.openWrite("fotos", 0, apk.length)) {
                o.write(apk);
                s.fsync(o);
            }
            int marcas = PendingIntent.FLAG_UPDATE_CURRENT
                    | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
            s.commit(PendingIntent.getBroadcast(c, id, new Intent(c, ActualizaReceiver.class), marcas).getIntentSender());
        }
    }

    /** Se acabó sin instalar: quita el aviso y lo cuenta. */
    static void terminar(final Context c, final String texto) {
        RELOJ.post(new Runnable() {
            @Override
            public void run() {
                enCurso = false;
                if (texto != null) Turno.libera();
                cerrarAviso();
                if (texto != null) decir(c, texto);
            }
        });
    }

    private static void cerrarAviso() {
        try {
            if (aviso != null) aviso.dismiss();
        } catch (IllegalArgumentException e) {
            // La pantalla que lo enseñaba ya no existe.
        }
        aviso = null;
    }

    private static void decir(Context c, String t) {
        Toast.makeText(c.getApplicationContext(), t, Toast.LENGTH_LONG).show();
    }

    private static byte[] bajar(String u, int maximo) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(u).openConnection();
        try {
            h.setConnectTimeout(10000);
            h.setReadTimeout(20000);
            h.setUseCaches(false);
            if (h.getResponseCode() != 200) throw new IOException("GitHub responde " + h.getResponseCode());
            ByteArrayOutputStream o = new ByteArrayOutputStream();
            byte[] b = new byte[16384];
            try (InputStream i = h.getInputStream()) {
                int n;
                while ((n = i.read(b)) > 0) {
                    o.write(b, 0, n);
                    if (o.size() > maximo) throw new IOException("la descarga es demasiado grande");
                }
            }
            return o.toByteArray();
        } finally {
            h.disconnect();
        }
    }
}
