package es.fotosaldia;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Entiende frases como «búscame las fotos de Ana de los últimos 3 meses». Todo dentro del móvil. */
final class Buscador {
    static final class Consulta {
        /** Cada elemento son las personas de un nombre dicho: una persona o todas las de un grupo. */
        final List<Set<Long>> quienes = new ArrayList<>();
        final List<String> nombres = new ArrayList<>();
        /** Tienen que salir todos en la misma foto. */
        boolean juntos;
        /** Solo fotos en las que no sale de fondo. */
        boolean protagonista;
        /** Pide crear un álbum, no solo buscar. */
        boolean crear;
        long desde = Long.MIN_VALUE, hasta = Long.MAX_VALUE;
        String cuando = "";
        /** El resto: se busca en la carpeta y en el nombre del archivo. */
        final List<String> palabras = new ArrayList<>();

        boolean vacia() {
            return quienes.isEmpty() && palabras.isEmpty() && cuando.isEmpty();
        }
    }

    private static final Set<String> RELLENO = new HashSet<>(Arrays.asList(("busca buscame buscar encuentra encuentrame ensename muestrame dame quiero ver que "
            + "salga salgan sale salen aparece aparecen foto fotos fotografia fotografias imagen imagenes de del la las el los lo un una unos unas en y e o a al con "
            + "por para mi mis me su sus todas todos todo toda juntos juntas crea creame crear genera generame generar generes haz hazme album albumes persona esta este "
            + "mejores momentos durante desde hasta ano anos mes meses dia dias semana semanas ultimo ultima ultimos ultimas vida").split(" ")));
    private static final String[] MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre",
            "octubre", "noviembre", "diciembre"};
    private static final List<String> NUMEROS = Arrays.asList("cero", "un", "dos", "tres", "cuatro", "cinco", "seis", "siete", "ocho",
            "nueve", "diez", "once", "doce");
    private static final Pattern ULTIMOS = Pattern.compile("ultim[oa]s? (?:(\\d{1,3}|" + "un|dos|tres|cuatro|cinco|seis|siete|ocho|nueve|diez|once|doce"
            + ") )?(dia|semana|mes|ano)(?:e?s)?\\b"), ANO = Pattern.compile("\\b(19[5-9]\\d|20\\d\\d)\\b");

    private Buscador() {
    }

    static String plano(String s) {
        return Normalizer.normalize(s, Normalizer.Form.NFD).replaceAll("\\p{M}+", "").toLowerCase(Locale.ROOT)
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    /** personas y grupos: nombre y a quién corresponde. */
    static Consulta entiende(String frase, Map<String, Set<Long>> personas, Map<String, Set<Long>> grupos, long hoy) {
        Consulta c = new Consulta();
        String t = " " + plano(frase) + " ";
        c.crear = t.matches(".* (crea|creame|crear|genera|generame|generar|generes|haz|hazme) .*") && t.matches(".* albu?m(es)? .*");
        c.juntos = t.matches(".* junt[oa]s .*");

        Map<String, Set<Long>> todos = new LinkedHashMap<>(grupos);
        todos.putAll(personas);
        List<String> n = new ArrayList<>(todos.keySet());
        Collections.sort(n, new Comparator<String>() { // Los largos primero: «Familia política» antes que «Familia».
            @Override
            public int compare(String a, String b) {
                return plano(b).length() - plano(a).length();
            }
        });
        for (String x : n) {
            String p = " " + plano(x) + " ";
            int i = p.trim().isEmpty() ? -1 : t.indexOf(p);
            if (i < 0) continue;
            c.quienes.add(todos.get(x));
            c.nombres.add(x);
            t = t.substring(0, i) + " \u0001 " + t.substring(i + p.length());
        }
        // Solo el nombre de pila, o solo el apellido: vale para todas las personas que lo llevan.
        for (String w : t.trim().split(" ")) {
            if (w.length() < 2 || RELLENO.contains(w) || w.equals("\u0001")) continue;
            Set<Long> s = new HashSet<>();
            String cual = null;
            for (Map.Entry<String, Set<Long>> e : personas.entrySet())
                if ((" " + plano(e.getKey()) + " ").contains(" " + w + " ")) {
                    s.addAll(e.getValue());
                    cual = cual == null ? e.getKey() : cual + ", " + e.getKey();
                }
            if (s.isEmpty()) continue;
            c.quienes.add(s);
            c.nombres.add(cual);
            t = t.replaceFirst(" " + w + " ", " \u0001 ");
        }
        if (c.quienes.size() > 1 && t.matches(".*\u0001 +con +\u0001.*")) c.juntos = true;

        fechas(c, t, hoy);
        t = ULTIMOS.matcher(t).replaceAll(" ");
        t = ANO.matcher(t).replaceAll(" ");
        for (String w : t.trim().split(" +")) {
            if (w.isEmpty() || w.equals("\u0001") || RELLENO.contains(w)) continue;
            if (!c.cuando.isEmpty() && Arrays.asList(MESES).contains(w)) continue;
            c.palabras.add(w);
        }
        return c;
    }

    private static void fechas(Consulta c, String t, long hoy) {
        Matcher m = ULTIMOS.matcher(t);
        if (m.find()) {
            int n = m.group(1) == null ? 1 : m.group(1).matches("\\d+") ? Integer.parseInt(m.group(1)) : NUMEROS.indexOf(m.group(1));
            c.desde = hace(hoy, n, m.group(2));
            c.cuando = "últimos " + n + " " + unidad(m.group(2), n);
            if (n == 1) c.cuando = (m.group(2).equals("semana") ? "última " : "último ") + unidad(m.group(2), 1);
            return;
        }
        int mes = -1;
        for (int i = 0; i < 12; i++) if (t.contains(" " + MESES[i] + " ")) mes = i;
        m = ANO.matcher(t);
        List<Integer> anos = new ArrayList<>();
        while (m.find()) anos.add(Integer.parseInt(m.group(1)));
        if (anos.isEmpty() && mes < 0) return;
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(hoy);
        int a = anos.isEmpty() ? k.get(Calendar.YEAR) - (mes > k.get(Calendar.MONTH) ? 1 : 0) : Collections.min(anos);
        int b = anos.isEmpty() ? a : Collections.max(anos);
        k.clear();
        k.set(a, Math.max(0, mes), 1);
        c.desde = k.getTimeInMillis();
        k.clear();
        if (mes >= 0) k.set(b, mes + 1, 1);
        else k.set(b + 1, 0, 1);
        c.hasta = k.getTimeInMillis();
        c.cuando = (mes >= 0 ? MESES[mes] + " de " : "") + (a == b ? "" + a : a + " a " + b);
    }

    static String unidad(String u, int n) {
        String s = u.equals("ano") ? "año" : u.equals("dia") ? "día" : u;
        return n == 1 ? s : s + (s.equals("mes") ? "es" : "s");
    }

    static long hace(long hoy, int n, String unidad) {
        Calendar k = Calendar.getInstance();
        k.setTimeInMillis(hoy);
        k.add(unidad.equals("dia") ? Calendar.DAY_OF_MONTH : unidad.equals("semana") ? Calendar.WEEK_OF_YEAR
                : unidad.equals("mes") ? Calendar.MONTH : Calendar.YEAR, -n);
        return k.getTimeInMillis();
    }
}
