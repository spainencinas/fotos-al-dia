package es.fotosaldia;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

/** Sincronización pedida a mano: sigue aunque se salga de la app o se apague la pantalla. */
public final class SincroService extends Service {
    private final Handler h = new Handler(Looper.getMainLooper());
    private boolean trabajando, deCaras;

    /** caras: en vez de sincronizar, busca caras en las fotos de OneDrive. */
    static void arranca(Context c, boolean datos, boolean caras) {
        c.startForegroundService(new Intent(c, SincroService.class).putExtra("datos", datos).putExtra("caras", caras));
    }

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int f, int id) {
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("sincro", "Sincronización", NotificationManager.IMPORTANCE_LOW));
        startForeground(1, aviso(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC);
        if (i != null && "parar".equals(i.getAction())) {
            if (deCaras) Escaner.parar = true;
            else Sincro.parar = true;
            if (!trabajando) stopSelf();
            return START_NOT_STICKY;
        }
        boolean pide = i != null && i.getBooleanExtra("caras", false);
        if (trabajando) {
            android.widget.Toast.makeText(this, deCaras == pide ? "Ya está en marcha" : "Espera a que termine lo que está haciendo", android.widget.Toast.LENGTH_LONG).show();
            return START_NOT_STICKY;
        }
        final boolean caras = deCaras = pide;
        trabajando = true;
        final boolean datos = i != null && i.getBooleanExtra("datos", false);
        final PowerManager.WakeLock w = getSystemService(PowerManager.class)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "fotosaldia:sincro");
        w.acquire(6L * 3600 * 1000);
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    if (caras) Escaner.haz(SincroService.this, datos);
                    else Sincro.haz(SincroService.this, datos, false);
                } finally {
                    Actualizador.trasTrabajo(SincroService.this);
                    if (w.isHeld()) w.release();
                    h.post(new Runnable() {
                        @Override
                        public void run() {
                            trabajando = false;
                            h.removeCallbacksAndMessages(null);
                            stopForeground(STOP_FOREGROUND_REMOVE);
                            stopSelf();
                        }
                    });
                }
            }
        }, "sincro").start();
        h.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (!trabajando) return;
                getSystemService(NotificationManager.class).notify(1, aviso());
                h.postDelayed(this, 2000);
            }
        }, 1000);
        return START_NOT_STICKY;
    }

    /** Android 15 o más: pasadas 6 horas en un día hay que parar. */
    @Override
    public void onTimeout(int id, int tipo) {
        if (deCaras) Escaner.parar = true;
        else Sincro.parar = true;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private Notification aviso() {
        PendingIntent abre = PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent para = PendingIntent.getForegroundService(this, 1,
                new Intent(this, SincroService.class).setAction("parar"), PendingIntent.FLAG_IMMUTABLE);
        int t = Sincro.total;
        return new Notification.Builder(this, "sincro").setSmallIcon(R.drawable.ic_aviso)
                .setContentTitle(deCaras ? "Buscando caras" : "Sincronizando fotos")
                .setContentText(deCaras ? Escaner.miradas.get() + " fotos nuevas miradas" : MainActivity.progreso())
                .setProgress(Math.max(1, t), deCaras ? 0 : Sincro.hechas, deCaras || t == 0).setOngoing(true).setOnlyAlertOnce(true)
                .setVisibility(Notification.VISIBILITY_SECRET).setContentIntent(abre)
                .addAction(new Notification.Action.Builder(null, "Parar", para).build()).build();
    }
}
