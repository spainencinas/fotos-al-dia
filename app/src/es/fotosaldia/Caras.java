package es.fotosaldia;

import android.content.Context;
import android.graphics.Bitmap;

import org.opencv.android.Utils;
import org.opencv.core.Core;
import org.opencv.core.Mat;
import org.opencv.core.MatOfDouble;
import org.opencv.core.Rect;
import org.opencv.core.Size;
import org.opencv.imgproc.Imgproc;
import org.opencv.objdetect.FaceDetectorYN;
import org.opencv.objdetect.FaceRecognizerSF;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/** Encuentra caras en una imagen y calcula sus números. Trabaja entero dentro del móvil. */
final class Caras {
    static final class Cara {
        float[] v;
        float calidad, prota;
        float x, y, w, h; // Dónde está, en proporción a la foto.
        float frente, nitida;
        byte[] retrato;
    }

    static final class Analisis {
        final List<Cara> caras = new ArrayList<>();
        long dibujo;
        float calidad;
    }

    private static final int MINIMO = 36;
    private static Caras una;

    private final FaceDetectorYN detector;
    private final FaceRecognizerSF reconocedor;

    static synchronized Caras de(Context c) throws IOException {
        if (una == null) try {
            una = new Caras(c.getApplicationContext());
        } catch (UnsatisfiedLinkError | RuntimeException e) {
            throw new IOException("Este móvil no puede reconocer caras.");
        }
        return una;
    }

    private Caras(Context c) throws IOException {
        System.loadLibrary("c++_shared");
        System.loadLibrary("opencv_java4");
        Core.setNumThreads(2);
        detector = FaceDetectorYN.create(modelo(c, "detector.onnx"), "", new Size(320, 320), 0.8f, 0.3f, 200);
        reconocedor = FaceRecognizerSF.create(modelo(c, "reconocedor.onnx"), "");
    }

    /** OpenCV lee los modelos de un archivo: se sacan una vez de la app. */
    private static String modelo(Context c, String n) throws IOException {
        File f = new File(c.getNoBackupFilesDir(), Actualizador.instalada(c) + "-" + n);
        if (f.length() > 0) return f.getPath();
        File[] viejos = c.getNoBackupFilesDir().listFiles();
        if (viejos != null) for (File x : viejos) if (x.getName().endsWith("-" + n)) x.delete();
        File t = new File(f.getPath() + ".tmp");
        try (InputStream e = c.getAssets().open(n); OutputStream s = new FileOutputStream(t)) {
            byte[] b = new byte[65536];
            int k;
            while ((k = e.read(b)) > 0) s.write(b, 0, k);
        }
        if (!t.renameTo(f)) throw new IOException("No hay sitio para el reconocimiento de caras.");
        return f.getPath();
    }

    synchronized Analisis mira(Bitmap b) {
        Analisis r = new Analisis();
        Mat rgba = new Mat(), bgr = new Mat(), gris = new Mat(), caras = new Mat();
        try {
            Utils.bitmapToMat(b, rgba);
            Imgproc.cvtColor(rgba, bgr, Imgproc.COLOR_RGBA2BGR);
            Imgproc.cvtColor(bgr, gris, Imgproc.COLOR_BGR2GRAY);
            r.dibujo = dibujo(gris);
            r.calidad = 0.6f * nitidez(gris) + 0.4f * luz(gris);
            detector.setInputSize(bgr.size());
            detector.detect(bgr, caras);
            for (int i = 0; i < caras.rows(); i++) {
                float[] d = new float[15];
                caras.get(i, 0, d);
                if (Math.min(d[2], d[3]) < MINIMO) continue;
                r.caras.add(cara(b, bgr, gris, caras.row(i), d));
            }
            float mayor = 0.001f;
            for (Cara c : r.caras) mayor = Math.max(mayor, c.h);
            for (Cara c : r.caras) c.prota = Reconocedor.protagonismo(c.h, mayor, c.x + c.w / 2, c.y + c.h / 2, c.frente, c.nitida);
            return r;
        } finally {
            rgba.release();
            bgr.release();
            gris.release();
            caras.release();
        }
    }

    private Cara cara(Bitmap b, Mat bgr, Mat gris, Mat fila, float[] d) {
        Mat recta = new Mat(), num = new Mat();
        try {
            Cara c = new Cara();
            reconocedor.alignCrop(bgr, fila, recta);
            reconocedor.feature(recta, num);
            float[] v = new float[(int) num.total()];
            num.get(0, 0, v);
            c.v = Reconocedor.normal(v);

            int x = Math.max(0, (int) d[0]), y = Math.max(0, (int) d[1]);
            int w = Math.min(b.getWidth() - x, (int) d[2]), h = Math.min(b.getHeight() - y, (int) d[3]);
            float nitida = 0.3f, clara = 0.5f;
            if (w > 8 && h > 8) {
                Mat z = gris.submat(new Rect(x, y, w, h));
                nitida = nitidez(z);
                clara = luz(z);
                z.release();
            }
            // Ojos en d[4..7], nariz en d[8..9]: si la nariz está centrada entre los ojos, mira de frente.
            float ojos = Math.abs(d[6] - d[4]), frente = ojos < 1 ? 0 : 1 - Math.min(1, Math.abs(d[8] - (d[4] + d[6]) / 2) / ojos * 2);
            float grande = Math.min(1, Math.max(d[2], d[3]) / (0.35f * Math.max(b.getWidth(), b.getHeight())));
            c.calidad = 0.35f * nitida + 0.25f * frente + 0.2f * grande + 0.2f * clara;
            c.frente = frente;
            c.nitida = nitida;
            c.x = d[0] / b.getWidth();
            c.y = d[1] / b.getHeight();
            c.w = d[2] / b.getWidth();
            c.h = d[3] / b.getHeight();
            c.retrato = retrato(b, d);
            return c;
        } finally {
            recta.release();
            num.release();
        }
    }

    private static byte[] retrato(Bitmap b, float[] d) {
        float lado = Math.max(d[2], d[3]) * 1.5f;
        int l = (int) Math.min(lado, Math.min(b.getWidth(), b.getHeight()));
        int x = (int) Math.max(0, Math.min(b.getWidth() - l, d[0] + d[2] / 2 - l / 2f));
        int y = (int) Math.max(0, Math.min(b.getHeight() - l, d[1] + d[3] / 2 - l / 2f));
        Bitmap r = Bitmap.createBitmap(b, x, y, l, l), p = Bitmap.createScaledBitmap(r, 128, 128, true);
        ByteArrayOutputStream s = new ByteArrayOutputStream();
        p.compress(Bitmap.CompressFormat.JPEG, 78, s);
        return s.toByteArray();
    }

    private static float nitidez(Mat g) {
        Mat p = new Mat(), l = new Mat();
        MatOfDouble m = new MatOfDouble(), s = new MatOfDouble();
        try {
            double e = 160.0 / Math.max(g.cols(), g.rows());
            Imgproc.resize(g, p, new Size(Math.max(8, g.cols() * e), Math.max(8, g.rows() * e)), 0, 0, Imgproc.INTER_AREA);
            Imgproc.Laplacian(p, l, org.opencv.core.CvType.CV_64F);
            Core.meanStdDev(l, m, s);
            return (float) Math.min(1, s.get(0, 0)[0] / 30);
        } finally {
            p.release();
            l.release();
            m.release();
            s.release();
        }
    }

    private static float luz(Mat g) {
        double m = Core.mean(g).val[0];
        return (float) Math.max(0, 1 - Math.abs(m - 130) / 130);
    }

    private static long dibujo(Mat g) {
        Mat p = new Mat();
        try {
            Imgproc.resize(g, p, new Size(9, 8), 0, 0, Imgproc.INTER_AREA);
            byte[] b = new byte[72];
            p.get(0, 0, b);
            long r = 0;
            for (int y = 0; y < 8; y++) for (int x = 0; x < 8; x++)
                r = r << 1 | ((b[y * 9 + x] & 255) > (b[y * 9 + x + 1] & 255) ? 1 : 0);
            return r;
        } finally {
            p.release();
        }
    }
}
