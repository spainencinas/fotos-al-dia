package es.fotosaldia;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Matrix;
import android.graphics.drawable.Drawable;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

/** Una foto que se amplía pellizcando o con dos toques, y se arrastra cuando está ampliada. */
@android.annotation.SuppressLint("ViewConstructor")
final class Lupa extends ImageView {
    interface Gestos {
        /** 1, la siguiente; -1, la anterior. */
        void pasa(int cuanto);

        void cierra();

        void toca();

        /** Se ha ampliado bastante: hace falta más detalle. */
        void cerca();
    }

    private static final float MAXIMO = 8;

    private final Gestos g;
    private final Matrix m = new Matrix();
    private final ScaleGestureDetector pellizco;
    private final GestureDetector dedo;
    private float zoom = 1, px, py; // px, py: cuánto se ha movido el centro de la foto.
    private float x0, y0;
    private boolean ampliado; // Durante este gesto, así que no cuenta como pasar de foto.

    Lupa(Context c, Gestos gestos) {
        super(c);
        g = gestos;
        setScaleType(ScaleType.MATRIX);
        pellizco = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector d) {
                ampliado = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector d) {
                amplia(zoom * d.getScaleFactor(), d.getFocusX(), d.getFocusY());
                return true;
            }
        });
        pellizco.setQuickScaleEnabled(false);
        dedo = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                g.toca();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                ampliado = true;
                amplia(zoom > 1.05f ? 1 : 3, e.getX(), e.getY());
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent a, MotionEvent b, float dx, float dy) {
                if (zoom > 1.01f) {
                    px -= dx;
                    py -= dy;
                    coloca();
                }
                return true;
            }
        });
    }

    private void amplia(float z, float fx, float fy) {
        z = Math.max(1, Math.min(MAXIMO, z));
        float k = z / zoom, cx = fx - getWidth() / 2f, cy = fy - getHeight() / 2f;
        px = cx - (cx - px) * k; // Lo que hay bajo los dedos se queda bajo los dedos.
        py = cy - (cy - py) * k;
        zoom = z;
        coloca();
        if (zoom > 1.6f) g.cerca();
    }

    private void coloca() {
        Drawable d = getDrawable();
        if (d == null || getWidth() == 0 || d.getIntrinsicWidth() <= 0) return;
        float e = Math.min((float) getWidth() / d.getIntrinsicWidth(), (float) getHeight() / d.getIntrinsicHeight()) * zoom;
        float w = d.getIntrinsicWidth() * e, h = d.getIntrinsicHeight() * e;
        float mx = Math.max(0, (w - getWidth()) / 2), my = Math.max(0, (h - getHeight()) / 2);
        px = Math.max(-mx, Math.min(mx, px));
        py = Math.max(-my, Math.min(my, py));
        m.setScale(e, e);
        m.postTranslate((getWidth() - w) / 2 + px, (getHeight() - h) / 2 + py);
        setImageMatrix(m);
    }

    @Override
    public void setImageBitmap(Bitmap b) {
        super.setImageBitmap(b);
        if (m != null) coloca(); // Al llegar la de más detalle se conserva lo ampliado.
    }

    @Override
    protected void onSizeChanged(int w, int h, int a, int b) {
        super.onSizeChanged(w, h, a, b);
        coloca();
    }

    @Override
    @android.annotation.SuppressLint("ClickableViewAccessibility")
    public boolean onTouchEvent(MotionEvent e) {
        int q = e.getActionMasked();
        if (q == MotionEvent.ACTION_DOWN) {
            x0 = e.getX();
            y0 = e.getY();
            ampliado = zoom > 1.01f;
        }
        pellizco.onTouchEvent(e);
        dedo.onTouchEvent(e);
        if (q == MotionEvent.ACTION_UP && !ampliado) {
            float dx = e.getX() - x0, dy = e.getY() - y0;
            int s = Pinta.dp(getContext(), 60);
            if (dy > 2 * s && Math.abs(dx) < dy) g.cierra();
            else if (Math.abs(dx) > s && Math.abs(dx) > Math.abs(dy)) g.pasa(dx < 0 ? 1 : -1);
        }
        return true;
    }
}
