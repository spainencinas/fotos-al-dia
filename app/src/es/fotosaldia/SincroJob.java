package es.fotosaldia;

import android.app.job.JobParameters;
import android.app.job.JobService;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Trabajo en segundo plano. Android lo corta a los pocos minutos si es largo; la siguiente vez sigue donde iba. */
public final class SincroJob extends JobService {
    private static final Set<Integer> VIVOS = Collections.synchronizedSet(new HashSet<Integer>());

    private static volatile int corre;
    private static volatile boolean corre5;

    @Override
    public boolean onStartJob(final JobParameters p) {
        final int id = p.getJobId();
        VIVOS.add(id);
        new Thread(new Runnable() {
            @Override
            public void run() {
                boolean bien = true;
                if (id == Sincro.HAY_FOTOS) {
                    Sincro.nuevos(SincroJob.this, null, true);
                    Sincro.pronto(SincroJob.this);
                } else if (id == Sincro.VERSION) {
                    Actualizador.enFondo(SincroJob.this);
                } else if (id == Sincro.CARAS) {
                    if (Escaner.enMarcha()) bien = true;
                    else {
                        corre5 = true;
                        Escaner.haz(SincroJob.this, false);
                        corre5 = false;
                    }
                } else if (Sincro.enMarcha()) {
                    bien = false;
                } else {
                    corre = id;
                    bien = Sincro.haz(SincroJob.this, false, id == Sincro.COLA);
                    corre = 0;
                }
                // El aviso de fotos nuevas se pierde al reiniciar el móvil: se vuelve a poner aquí.
                if (id == Sincro.CADA_HORA) Sincro.programa(SincroJob.this, false);
                if (id != Sincro.VERSION && id != Sincro.HAY_FOTOS) Actualizador.trasTrabajo(SincroJob.this);
                if (!VIVOS.remove(id)) return; // Android ya lo ha dado por terminado.
                jobFinished(p, !bien && id != Sincro.HAY_FOTOS && id != Sincro.CADA_HORA && id != Sincro.VERSION && new Datos(SincroJob.this).conSesion());
                if (id == Sincro.HAY_FOTOS) Sincro.vigila(SincroJob.this);
            }
        }, "sincro" + id).start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters p) {
        int id = p.getJobId();
        VIVOS.remove(id);
        if (id == Sincro.HAY_FOTOS) {
            Sincro.vigila(this);
            return false;
        }
        if (id == Sincro.VERSION) return false; // Vuelve a mirar en unas horas.
        if (id == Sincro.CARAS) {
            if (corre5) Escaner.parar = true;
            return true;
        }
        if (corre == id) Sincro.parar = true; // Sin cortar una sincronización pedida a mano.
        return true;
    }
}
