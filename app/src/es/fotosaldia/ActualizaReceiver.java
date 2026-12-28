package es.fotosaldia;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;

/** Android cuenta aquí cómo va la instalación de la versión nueva. */
public final class ActualizaReceiver extends BroadcastReceiver {
    @Override
    @SuppressWarnings("deprecation")
    public void onReceive(Context c, Intent i) {
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(i.getAction())) { // Ya está puesta la nueva.
            Sincro.programa(c, true);
            Sincro.versiones(c, true);
            Actualizador.avisar(c, "Fotos al día se ha actualizado", "Versión " + Actualizador.instalada(c));
            return;
        }
        int e = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (e == PackageInstaller.STATUS_SUCCESS) return;
        if (e == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            if (!MainActivity.alaVista) { // Android no deja abrir la pregunta desde el fondo.
                Actualizador.avisar(c, "Hay una versión nueva", "Toca para abrir Fotos al día e instalarla.");
                Turno.libera();
                new Datos(c).actualizando(0); // Para que al abrirla lo intente en el momento.
                return;
            }
            Intent pregunta = i.getParcelableExtra(Intent.EXTRA_INTENT);
            if (pregunta != null) {
                try {
                    c.startActivity(pregunta.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                    Actualizador.terminar(c, null);
                    return;
                } catch (RuntimeException x) {
                    // Se cuenta abajo como fallo.
                }
            }
        }
        String t = i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
        Actualizador.terminar(c, e == PackageInstaller.STATUS_FAILURE_ABORTED ? "Actualización cancelada."
                : "No se ha podido actualizar" + (t == null ? "." : ": " + t));
    }
}
