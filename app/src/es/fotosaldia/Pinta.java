package es.fotosaldia;

import android.app.Activity;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colores y piezas comunes de las pantallas. */
final class Pinta {
    static final int FONDO = 0xFF14202E, TARJETA = 0xFF1F3044, TEXTO = 0xFFF2F5F8, SUAVE = 0xFFA7B8C9,
            ACENTO = 0xFF7FD1C7, SOBRE_ACENTO = 0xFF0B1F1D, ERROR = 0xFFFF9C8A;

    private Pinta() {
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    static TextView texto(Context c, CharSequence t, float sp, int color, boolean negrita) {
        TextView v = new TextView(c);
        v.setText(t);
        v.setTextSize(sp);
        v.setTextColor(color);
        v.setLineSpacing(0, 1.15f);
        if (negrita) v.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return v;
    }

    static GradientDrawable caja(Context c, int color, float radio) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radio));
        return g;
    }

    static TextView boton(Context c, CharSequence t, boolean fuerte, View.OnClickListener al) {
        TextView v = texto(c, t, 16, fuerte ? SOBRE_ACENTO : TEXTO, true);
        v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(c, 52));
        v.setPadding(dp(c, 20), dp(c, 10), dp(c, 20), dp(c, 10));
        v.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33FFFFFF),
                caja(c, fuerte ? ACENTO : 0xFF2C435C, 26), null));
        v.setClickable(true);
        v.setFocusable(true);
        v.setOnClickListener(al);
        return v;
    }

    static EditText campo(Context c, String pista) {
        EditText e = new EditText(c);
        e.setHint(pista);
        e.setTextColor(TEXTO);
        e.setHintTextColor(SUAVE);
        e.setSingleLine(true);
        e.setTextSize(17);
        e.setMinHeight(dp(c, 52));
        e.setPadding(dp(c, 18), dp(c, 8), dp(c, 18), dp(c, 8));
        e.setBackground(caja(c, TARJETA, 16));
        return e;
    }

    static LinearLayout columna(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout.LayoutParams ancho(Context c, float arriba) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(c, arriba);
        return p;
    }

    /** Pone el contenido dejando sitio a la barra de arriba, la de abajo y el teclado. */
    @SuppressWarnings("deprecation")
    static void poner(final Activity a, View v) {
        v.setBackgroundColor(FONDO);
        v.setOnApplyWindowInsetsListener(new View.OnApplyWindowInsetsListener() {
            @Override
            public WindowInsets onApplyWindowInsets(View x, WindowInsets w) {
                if (Build.VERSION.SDK_INT >= 30) {
                    android.graphics.Insets i = w.getInsets(WindowInsets.Type.systemBars()
                            | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                    x.setPadding(i.left, i.top, i.right, i.bottom);
                } else {
                    x.setPadding(w.getSystemWindowInsetLeft(), w.getSystemWindowInsetTop(),
                            w.getSystemWindowInsetRight(), w.getSystemWindowInsetBottom());
                }
                return w;
            }
        });
        a.setContentView(v);
        if (Build.VERSION.SDK_INT >= 30) a.getWindow().setDecorFitsSystemWindows(false);
        v.requestApplyInsets();
    }
}
