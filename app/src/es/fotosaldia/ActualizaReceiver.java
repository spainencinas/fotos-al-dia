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
        int e = i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (e == PackageInstaller.STATUS_SUCCESS) return;
        if (e == PackageInstaller.STATUS_PENDING_USER_ACTION) {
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
