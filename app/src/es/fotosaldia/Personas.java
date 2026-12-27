package es.fotosaldia;

import android.app.AlertDialog;
import android.content.DialogInterface;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Outline;
import android.text.InputType;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.widget.ArrayAdapter;
import android.widget.AutoCompleteTextView;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** Pantallas de personas: activar, poner nombres, grupos y crear álbumes. */
final class Personas {
    private final MainActivity a;
    private final Datos datos;
    private final Indice ind;
    private final Set<Long> luego = new HashSet<>();
    private int modo;

    Personas(MainActivity a, Datos d) {
        this.a = a;
        datos = d;
        ind = Indice.de(a);
    }

    private interface Dicho {
        void ya(String t);
    }

    // --- Pantalla principal ---

    void pinta() {
        if (!datos.opcion("caras")) {
            activa();
            return;
        }
        a.nueva("personas", "Personas", null);
        final boolean marcha = Escaner.enMarcha();
        LinearLayout c = a.tarjeta();
        final TextView t = Pinta.texto(a, "", 15, Pinta.SUAVE, false);
        estado(t);
        c.addView(t);
        String error = datos.e.getString("caras_error", null);
        if (!marcha && error != null) c.addView(Pinta.texto(a, error, 15, Pinta.ERROR, false), Pinta.ancho(a, 6));
        if (marcha) c.addView(Pinta.boton(a, "Parar", false, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Escaner.parar = true;
                a.di("Parando…");
            }
        }), Pinta.ancho(a, 12));
        a.paso("Vamos a buscar caras", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                if (!Escaner.enMarcha()) a.buscaCaras();
                empieza(Indice.RECIENTES);
            }
        }, true);
        int n = ind.porPreguntar(), paso = ind.dePaso();
        if (n > 0) a.fila("Se repiten y no tienen nombre", n == 1 ? "1 persona. Toca para ponérselo." : n + " personas. Toca para ponérselo.",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        empieza(Indice.REPETIDAS);
                    }
                });
        if (paso > 0) a.fila("Gente de paso", (paso == 1 ? "1 cara que sale" : paso + " caras que salen") + " de fondo y no se repiten. No te pregunto por ellas; toca si quieres revisarlas.",
                new View.OnClickListener() {
                    @Override
                    public void onClick(View v) {
                        empieza(Indice.PASO);
                    }
                });
        final List<Indice.Persona> p = ind.personas();
        final List<Indice.Grupo> g = ind.grupos();
        if (!p.isEmpty()) a.paso("Crear un álbum", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crea(null, null);
            }
        }, true);

        List<Indice.Album> al = ind.albumes();
        if (!al.isEmpty()) a.apartado("Álbumes creados");
        for (final Indice.Album x : al) a.fila(x.nombre, x.fotos + " fotos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.verAlbum(x.id, x.nombre);
            }
        });

        a.apartado("Grupos");
        for (final Indice.Grupo x : g) {
            int k = Indice.todos(x, g).size();
            String padre = "";
            for (Indice.Grupo y : g) if (y.id == x.padre) padre = " · dentro de " + y.nombre;
            a.fila(x.nombre, (k == 1 ? "1 persona" : k + " personas") + padre, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    grupo(x);
                }
            });
        }
        a.paso("Grupo nuevo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nombra("Grupo nuevo", "", new Dicho() {
                    @Override
                    public void ya(String t) {
                        ind.grupo(0, t, 0);
                        pinta();
                    }
                });
            }
        }, false);

        a.apartado("Personas");
        if (p.isEmpty()) a.nota("Aún no hay nadie con nombre. Pulsa «Vamos a buscar caras» y te iré preguntando.");
        for (final Indice.Persona x : p) persona(x);
        a.cada(new Runnable() {
            @Override
            public void run() {
                if (Escaner.enMarcha() != marcha) pinta();
                else if (marcha) estado(t);
            }
        });
    }

    private void estado(TextView t) {
        t.setText(Escaner.enMarcha() ? "Mirando fotos: " + Escaner.miradas.get() + " nuevas\n" + Escaner.donde
                : "Fotos miradas: " + ind.fotos() + ". Las nuevas se miran solas con el móvil cargando.");
    }

    private void activa() {
        a.nueva("personas", "Personas", "La app puede reconocer quién sale en tus fotos de OneDrive para buscarlas por nombre y crear álbumes.");
        a.nota("• Todo se calcula en este móvil. Las caras y los nombres no se envían a nadie.\n• Mira la carpeta de tu archivo y la de este móvil en OneDrive, con miniaturas.\n"
                + "• La primera vez puede tardar horas. Mejor con wifi y cargando.\n• Puedes borrarlo todo cuando quieras en Ajustes.");
        a.nota("Carpeta de tu archivo: " + (datos.archivo().isEmpty() ? "sin elegir. Ábrela en Fotos > En OneDrive y pulsa «Empezar siempre en esta carpeta»."
                : "OneDrive/" + datos.archivo()));
        a.paso(datos.archivo().isEmpty() ? "Activar solo con las fotos de este móvil" : "Activar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                datos.opcion("caras", true);
                Sincro.programa(a, true);
                a.buscaCaras();
                pinta();
            }
        }, true);
    }

    private ImageView cara(byte[] b, int lado) {
        ImageView v = new ImageView(a);
        v.setScaleType(ImageView.ScaleType.CENTER_CROP);
        v.setBackgroundColor(Pinta.TARJETA);
        Bitmap m = b == null ? null : BitmapFactory.decodeByteArray(b, 0, b.length);
        v.setImageBitmap(m);
        v.setClipToOutline(true);
        v.setOutlineProvider(new ViewOutlineProvider() {
            @Override
            public void getOutline(View x, Outline o) {
                o.setRoundRect(0, 0, x.getWidth(), x.getHeight(), x.getWidth() / 4f);
            }
        });
        v.setLayoutParams(new LinearLayout.LayoutParams(Pinta.dp(a, lado), Pinta.dp(a, lado)));
        return v;
    }

    private void persona(final Indice.Persona x) {
        LinearLayout c = a.tarjeta();
        c.setOrientation(LinearLayout.HORIZONTAL);
        c.setGravity(android.view.Gravity.CENTER_VERTICAL);
        c.addView(cara(ind.retrato(x.id), 52));
        LinearLayout t = Pinta.columna(a);
        t.setPadding(Pinta.dp(a, 14), 0, 0, 0);
        t.addView(Pinta.texto(a, x.nombre, 17, Pinta.TEXTO, true));
        t.addView(Pinta.texto(a, x.fotos == 1 ? "1 foto" : x.fotos + " fotos", 14, Pinta.SUAVE, false));
        c.addView(t);
        c.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                ficha(x);
            }
        });
    }

    // --- ¿Quién es? ---

    private void empieza(int modo) {
        this.modo = modo;
        luego.clear();
        quien();
    }

    /** Busca la siguiente cara. Aparte, porque comparar con todas puede tardar un poco. */
    void quien() {
        a.nueva("quien", "Un momento…", null);
        a.fondo(new MainActivity.Trabajo<Indice.Monton>() {
            @Override
            public Indice.Monton haz() {
                return ind.siguiente(luego, modo);
            }

            @Override
            public void listo(Indice.Monton m) {
                if (m != null) pregunta(m);
                else espera();
            }
        });
    }

    /** No hay nadie por quien preguntar: o se están mirando fotos, o se ha acabado. */
    private void espera() {
        if (!Escaner.enMarcha() && !luego.isEmpty()) {
            a.di("No hay más caras por ahora");
            pinta();
            return;
        }
        final long desde = System.currentTimeMillis();
        a.nueva("quien", "Buscando caras…", "Empiezo por las fotos más recientes. En cuanto encuentre una hecha a alguien que no conozco, te pregunto.");
        final TextView t = a.nota("");
        a.paso("Terminar", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                pinta();
            }
        }, false);
        a.nota("Si sales, sigo mirando fotos en segundo plano.");
        a.cada(new Runnable() {
            private int antes = Escaner.miradas.get();

            @Override
            public void run() {
                t.setText(Escaner.enMarcha() ? Escaner.miradas.get() + " fotos miradas\n" + Escaner.donde : "Empezando…");
                if (Escaner.enMarcha() && Escaner.miradas.get() >= antes + 3) quien();
                else if (!Escaner.enMarcha() && System.currentTimeMillis() - desde > 15000) {
                    a.di("No quedan caras por preguntar");
                    pinta();
                }
            }
        });
    }

    private void pregunta(final Indice.Monton m) {
        a.nueva("quien", m.quiza != null ? "¿Es " + m.quiza.nombre + "?" : "¿Quién es?", m.recurrente ? "Se repite: sale en " + m.fotos + " fotos de " + (m.dias == 1 ? "un día." : m.dias + " días distintos.")
                : m.fotos == 1 ? "De momento sale en una sola foto." : "De momento sale en " + m.fotos + " fotos.");
        if (m.foto != null) foto(m);
        if (m.retratos.size() > 1 || m.foto == null) {
        LinearLayout f = null;
        for (int i = 0; i < m.retratos.size(); i++) {
            if (i % 3 == 0) a.caja.addView(f = new LinearLayout(a), Pinta.ancho(a, 10));
            ImageView v = cara(m.retratos.get(i), 96);
            ((LinearLayout.LayoutParams) v.getLayoutParams()).rightMargin = Pinta.dp(a, 10);
            f.addView(v);
        }
        }
        if (m.quiza != null) {
            a.paso("Sí, es " + m.quiza.nombre, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    es(m.id, m.quiza.id, false);
                }
            }, true);
            a.paso("No", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    ind.noEs(m.id, m.quiza.id);
                    quien();
                }
            }, false);
        } else {
            final AutoCompleteTextView e = new AutoCompleteTextView(a);
            e.setHint("Nombre y apellidos");
            e.setTextColor(Pinta.TEXTO);
            e.setHintTextColor(Pinta.SUAVE);
            e.setTextSize(17);
            e.setSingleLine(true);
            e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS | InputType.TYPE_TEXT_VARIATION_PERSON_NAME);
            e.setBackground(Pinta.caja(a, Pinta.TARJETA, 16));
            int p = Pinta.dp(a, 16);
            e.setPadding(p, p, p, p);
            List<String> n = new ArrayList<>();
            for (Indice.Persona x : ind.personas()) n.add(x.nombre);
            e.setAdapter(new ArrayAdapter<>(a, android.R.layout.simple_dropdown_item_1line, n));
            e.setThreshold(1);
            a.caja.addView(e, Pinta.ancho(a, 20));
            a.paso("Guardar", new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    String t = e.getText().toString().trim();
                    if (Buscador.plano(t).isEmpty()) {
                        a.di("Escribe un nombre");
                        return;
                    }
                    boolean nueva = true;
                    for (Indice.Persona x : ind.personas()) if (Buscador.plano(x.nombre).equals(Buscador.plano(t))) nueva = false;
                    es(m.id, ind.persona(t), nueva);
                }
            }, true);
        }
        a.paso("Más tarde", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                luego.add(m.id);
                quien();
            }
        }, false);
        a.paso(m.recurrente ? "No me interesa esta persona" : "Pasaba por allí", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                es(m.id, Indice.NO_INTERESA, false);
            }
        }, false);
    }

    /** La foto entera, con un marco en la cara por la que se pregunta. */
    private void foto(final Indice.Monton m) {
        final Bitmap[] b = {null};
        final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        p.setStyle(android.graphics.Paint.Style.STROKE);
        p.setStrokeWidth(Pinta.dp(a, 3));
        p.setColor(Pinta.ACENTO);
        final View v = new View(a) {
            @Override
            protected void onDraw(android.graphics.Canvas c) {
                if (b[0] == null) return;
                float e = Math.min((float) getWidth() / b[0].getWidth(), (float) getHeight() / b[0].getHeight());
                float w = b[0].getWidth() * e, h = b[0].getHeight() * e, x = (getWidth() - w) / 2, y = (getHeight() - h) / 2;
                c.drawBitmap(b[0], null, new android.graphics.RectF(x, y, x + w, y + h), new android.graphics.Paint(android.graphics.Paint.FILTER_BITMAP_FLAG));
                float g = m.w * w * 0.15f;
                c.drawRoundRect(x + m.x * w - g, y + m.y * h - g, x + (m.x + m.w) * w + g, y + (m.y + m.h) * h + g, g * 2, g * 2, p);
            }
        };
        v.setBackgroundColor(Pinta.TARJETA);
        v.setContentDescription("Foto con la cara marcada");
        LinearLayout.LayoutParams q = Pinta.ancho(a, 14);
        q.height = Pinta.dp(a, 280);
        a.caja.addView(v, q);
        a.nota(android.text.format.DateFormat.getMediumDateFormat(a).format(new java.util.Date(m.foto.fecha)) + " · " + m.ruta);
        a.fondo(new MainActivity.Trabajo<Bitmap>() {
            @Override
            public Bitmap haz() {
                try {
                    Graph g = Sincro.nube(datos);
                    g.miniatura(m.foto);
                    if (m.foto.media == null) return null;
                    byte[] x = g.imagen(m.foto.media);
                    return BitmapFactory.decodeByteArray(x, 0, x.length);
                } catch (java.io.IOException e) {
                    return null; // Quedan los retratos guardados.
                }
            }

            @Override
            public void listo(Bitmap x) {
                b[0] = x;
                v.invalidate();
            }
        });
    }

    private void es(final long monton, final long persona, final boolean nueva) {
        a.fondo(new MainActivity.Trabajo<Void>() {
            private int solas;

            @Override
            public Void haz() {
                int antes = ind.conNombre(true);
                ind.es(monton, persona);
                solas = ind.conNombre(true) - antes;
                return null;
            }

            @Override
            public void listo(Void v) {
                if (solas > 0) a.di(solas == 1 ? "He reconocido otra cara más" : "He reconocido " + solas + " caras más");
                if (nueva) grupos(persona, new Runnable() {
                    @Override
                    public void run() {
                        quien();
                    }
                });
                else quien();
            }
        });
    }

    /** En qué grupos está una persona. */
    private void grupos(final long persona, final Runnable fin) {
        final List<Indice.Grupo> g = ind.grupos();
        String[] n = new String[g.size()];
        final boolean[] si = new boolean[g.size()];
        for (int i = 0; i < n.length; i++) {
            n[i] = g.get(i).nombre;
            si[i] = g.get(i).miembros.contains(persona);
        }
        new AlertDialog.Builder(a).setTitle("¿En qué grupos está?").setMultiChoiceItems(n, si, new DialogInterface.OnMultiChoiceClickListener() {
            @Override
            public void onClick(DialogInterface d, int i, boolean v) {
                ind.miembro(g.get(i).id, persona, v);
            }
        }).setPositiveButton("Listo", null).setOnDismissListener(new DialogInterface.OnDismissListener() {
            @Override
            public void onDismiss(DialogInterface d) {
                if (!a.isDestroyed()) fin.run();
            }
        }).show();
    }

    // --- Ficha de una persona y de un grupo ---

    private void ficha(final Indice.Persona x) {
        a.nueva("persona", x.nombre, x.fotos == 1 ? "1 foto" : x.fotos + " fotos");
        a.caja.addView(cara(ind.retrato(x.id), 110), 1);
        a.paso("Ver sus fotos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.verPersona(x.id, x.nombre, false);
            }
        }, true);
        a.paso("Solo las fotos hechas a esta persona", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.verPersona(x.id, x.nombre, true);
            }
        }, false);
        a.paso("Crear un álbum", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crea(x.nombre, null);
            }
        }, false);
        a.paso("Grupos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                grupos(x.id, new Runnable() {
                    @Override
                    public void run() {
                    }
                });
            }
        }, false);
        a.paso("Cambiar el nombre", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nombra("Nombre", x.nombre, new Dicho() {
                    @Override
                    public void ya(String t) {
                        long id = ind.renombra(x.id, t);
                        for (Indice.Persona p : ind.personas()) if (p.id == id) ficha(p);
                    }
                });
            }
        }, false);
        a.nota("Si pones el nombre de otra persona que ya existe, se juntan en una.");
        a.paso("Quitar esta persona", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.pregunta("¿Quitar a " + x.nombre + "?", "La app deja de reconocerla. Las fotos no se tocan.", "Quitar", new Runnable() {
                    @Override
                    public void run() {
                        ind.olvida(x.id);
                        pinta();
                    }
                });
            }
        }, false);
    }

    private void grupo(final Indice.Grupo x) {
        final List<Indice.Grupo> g = ind.grupos();
        a.nueva("persona", x.nombre, null);
        a.paso("Ver sus fotos", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.busca(x.nombre);
            }
        }, true);
        a.paso("Crear un álbum", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                crea(x.nombre, null);
            }
        }, false);
        a.paso("Personas del grupo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final List<Indice.Persona> p = ind.personas();
                String[] n = new String[p.size()];
                boolean[] si = new boolean[p.size()];
                for (int i = 0; i < n.length; i++) {
                    n[i] = p.get(i).nombre;
                    si[i] = x.miembros.contains(p.get(i).id);
                }
                new AlertDialog.Builder(a).setTitle(x.nombre).setMultiChoiceItems(n, si, new DialogInterface.OnMultiChoiceClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i, boolean v) {
                        ind.miembro(x.id, p.get(i).id, v);
                        if (v) x.miembros.add(p.get(i).id);
                        else x.miembros.remove(p.get(i).id);
                    }
                }).setPositiveButton("Listo", null).show();
            }
        }, false);
        a.paso("Está dentro de…", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final List<Indice.Grupo> l = new ArrayList<>();
                List<String> n = new ArrayList<>();
                n.add("Ninguno");
                for (Indice.Grupo y : g) if (y.id != x.id && !dentro(y, x, g)) {
                    l.add(y);
                    n.add(y.nombre);
                }
                new AlertDialog.Builder(a).setTitle("Está dentro de…").setItems(n.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        ind.grupo(x.id, x.nombre, i == 0 ? 0 : l.get(i - 1).id);
                        a.di("Hecho");
                    }
                }).show();
            }
        }, false);
        a.paso("Cambiar el nombre", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                nombra("Nombre del grupo", x.nombre, new Dicho() {
                    @Override
                    public void ya(String t) {
                        for (Indice.Grupo y : ind.grupos()) if (y.id == x.id) ind.grupo(x.id, t, y.padre);
                        pinta();
                    }
                });
            }
        }, false);
        a.paso("Quitar el grupo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                a.pregunta("¿Quitar «" + x.nombre + "»?", "Las personas siguen estando.", "Quitar", new Runnable() {
                    @Override
                    public void run() {
                        ind.sinGrupo(x.id);
                        pinta();
                    }
                });
            }
        }, false);
    }

    /** Si y está dentro de x, x no puede ir dentro de y. */
    private static boolean dentro(Indice.Grupo y, Indice.Grupo x, List<Indice.Grupo> g) {
        long p = y.padre;
        for (int i = 0; p != 0 && i < 50; i++) {
            if (p == x.id) return true;
            long q = 0;
            for (Indice.Grupo z : g) if (z.id == p) q = z.padre;
            p = q;
        }
        return false;
    }

    private void nombra(String titulo, String ahora, final Dicho d) {
        final EditText e = Pinta.campo(a, "Nombre");
        e.setText(ahora);
        e.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        new AlertDialog.Builder(a).setTitle(titulo).setView(a.conMargen(e)).setNegativeButton("Cancelar", null)
                .setPositiveButton("Guardar", new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface x, int w) {
                        String t = e.getText().toString().trim();
                        if (Buscador.plano(t).isEmpty()) a.di("Escribe un nombre");
                        else d.ya(t);
                    }
                }).show();
    }

    // --- Creador de álbumes ---

    private String quien, cuanto = "2", unidad = "año";
    private int fotos = 50;

    /** quien: persona o grupo ya elegido, o null. frase: petición escrita en la barra de búsqueda, o null. */
    void crea(String quien, String frase) {
        if (frase != null) {
            Buscador.Consulta c = ind.entiende(frase);
            if (!c.quienes.isEmpty() || !c.palabras.isEmpty()) {
                haz(c, 50);
                return;
            }
        }
        this.quien = quien;
        creador();
    }

    private void creador() {
        a.nueva("creador", "Crear un álbum", "Elijo las mejores fotos: nítidas, de frente, sin repetidas y repartidas por todo el periodo.");
        a.apartado("¿De quién?");
        a.paso(quien == null ? "Elegir persona o grupo" : quien, new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                final List<String> n = new ArrayList<>();
                for (Indice.Grupo g : ind.grupos()) if (!Indice.todos(g, ind.grupos()).isEmpty()) n.add(g.nombre);
                for (Indice.Persona p : ind.personas()) n.add(p.nombre);
                new AlertDialog.Builder(a).setTitle("¿De quién?").setItems(n.toArray(new String[0]), new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, int i) {
                        quien = n.get(i);
                        creador();
                    }
                }).show();
            }
        }, false);
        a.apartado("¿De cuándo?");
        final String[][] t = {{"3", "mes", "Últimos 3 meses"}, {"1", "año", "Último año"}, {"2", "año", "Últimos 2 años"}, {"5", "año", "Últimos 5 años"}, {"", "", "Toda la vida"}};
        for (final String[] x : t) a.paso(x[2], new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                cuanto = x[0];
                unidad = x[1];
                creador();
            }
        }, cuanto.equals(x[0]) && unidad.equals(x[1]));
        boolean otro = true;
        for (String[] x : t) if (cuanto.equals(x[0]) && unidad.equals(x[1])) otro = false;
        a.paso(otro ? "Últimos " + cuanto + " " + Buscador.unidad(unidad, Integer.parseInt(cuanto)) : "Otro periodo", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                new AlertDialog.Builder(a).setTitle("¿En qué lo cuentas?").setItems(new String[]{"Semanas", "Meses", "Años"}, new DialogInterface.OnClickListener() {
                    @Override
                    public void onClick(DialogInterface d, final int i) {
                        final EditText e = Pinta.campo(a, "Cuántos");
                        e.setInputType(InputType.TYPE_CLASS_NUMBER);
                        new AlertDialog.Builder(a).setTitle("¿Cuántos?").setView(a.conMargen(e)).setPositiveButton("Listo", new DialogInterface.OnClickListener() {
                            @Override
                            public void onClick(DialogInterface d, int w) {
                                String s = e.getText().toString();
                                if (!s.matches("[1-9]\\d{0,2}")) return;
                                cuanto = s;
                                unidad = new String[]{"semana", "mes", "año"}[i];
                                creador();
                            }
                        }).show();
                    }
                }).show();
            }
        }, otro);
        a.apartado("¿Cuántas fotos, como mucho?");
        LinearLayout f = new LinearLayout(a);
        for (final int n : new int[]{20, 50, 100, 200}) {
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
            p.rightMargin = Pinta.dp(a, 6);
            f.addView(Pinta.boton(a, "" + n, n == fotos, new View.OnClickListener() {
                @Override
                public void onClick(View v) {
                    fotos = n;
                    creador();
                }
            }), p);
        }
        a.caja.addView(f, Pinta.ancho(a, 12));
        if (quien != null) a.paso("Crear el álbum", new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                Buscador.Consulta c = ind.entiende(quien);
                if (!cuanto.isEmpty()) {
                    int n = Integer.parseInt(cuanto);
                    String u = unidad.equals("año") ? "ano" : unidad;
                    c.desde = Buscador.hace(System.currentTimeMillis(), n, u);
                    c.cuando = n == 1 ? "último " + unidad : "últimos " + n + " " + Buscador.unidad(u, n);
                }
                haz(c, fotos);
            }
        }, true);
    }

    private void haz(final Buscador.Consulta c, final int n) {
        String s = c.nombres.isEmpty() ? "Fotos" : android.text.TextUtils.join(" y ", c.nombres);
        if (!c.palabras.isEmpty()) s += " · " + android.text.TextUtils.join(" ", c.palabras);
        if (!c.cuando.isEmpty()) s += " · " + c.cuando;
        final String nombre = s;
        a.di("Eligiendo las mejores fotos…");
        a.fondo(new MainActivity.Trabajo<Long>() {
            @Override
            public Long haz() {
                return ind.crea(nombre, c, n);
            }

            @Override
            public void listo(Long id) {
                if (id == 0) a.di("No hay fotos así entre las que he mirado hasta ahora");
                else a.verAlbum(id, nombre);
            }
        });
    }
}
