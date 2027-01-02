package es.fotosaldia;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Calendar;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Entiende frases como «guárdalas en enero de 2027 con el nombre Cumpleaños de Ana». Todo en el móvil. */
final class Ordenes {
    private static final Locale ES = new Locale("es", "ES");
    static final String[] MESES = {"enero", "febrero", "marzo", "abril", "mayo", "junio", "julio", "agosto", "septiembre", "octubre",
            "noviembre", "diciembre"};

    static final class Orden {
        /** El sitio tal como se ha dicho, o vacío: entonces, por el año y el mes de cada foto. */
        String entero = "";
        String ano;
        int mes;
        final List<String> resto = new ArrayList<>();
        /** En mayúsculas y sin número ni terminación, o null si conservan el suyo. */
        String nombre;
        boolean copiar;
    }

    private static final Pattern NOMBRE = Pattern.compile("(?:[,;]?\\s*\\b(?:y|e)\\s+)?\\b(?:que se llamen?|llama(?:las?|los?|ndolas|rlas?)|llamad[ao]s?|"
            + "pon(?:les?|erles?)? (?:de |el |como )?nombre|con (?:el |de )?nombre(?: de)?|de nombre|el nombre|nombre|titula(?:las?|das?)|renombra(?:las?)?(?: como| a)?)\\b\\s*:?\\s*");
    private static final Pattern SITIO = Pattern.compile("\\b(?:guard|muev|mov|llev|met|pon|pas|archiv|copi|envi|mand|deja|organiz)[a-z]*\\b"
            + "(?:\\s+(?:las|los|la|el|lo|estas?|estos?|fotos?|imagen(?:es)?|videos?|todo|todas|todos))*\\s+(?:en|a|al|para|dentro de|por|segun)\\s+"
            // El dictado se come a veces el «en»: «guardar estas diciembre de 2026».
            + "|\\b(?:guard|muev|mov|llev|met|pon|pas|archiv|copi|envi|mand|deja|organiz)[a-z]*\\b(?:\\s+(?:las|los|la|el|lo|estas?|estos?|fotos?|imagen(?:es)?|videos?|todo|todas|todos))*"
            + "\\s+(?=(?:mes de |ano )?(?:enero|febrero|marzo|abril|mayo|junio|julio|agosto|sep?tiembre|octubre|noviembre|diciembre|(?:19|20)\\d\\d)\\b)"
            + "|^(?:en|a|al)\\s+|\\ben la carpeta\\s+|\\bcarpeta\\s+");
    private static final Pattern ADORNO = Pattern.compile("^(?:(?:la|el|una|un)\\s+)?(?:(?:carpeta|album|sitio)\\s+)?(?:nueva\\s+)?(?:(?:de|llamad[ao])\\s+)?");
    private static final Pattern ANO = Pattern.compile("^(?:(?:de|del|en)\\s+)?(?:ano\\s+)?((?:19|20)\\d\\d)\\b[\\s,]*");
    private static final Pattern MES = Pattern.compile("^(?:(?:de|del|en)\\s+)?(?:mes\\s+de\\s+)?(?:\\d{1,2}\\s+)?(enero|febrero|marzo|abril|mayo|junio|julio|agosto|septiembre|"
            + "setiembre|octubre|noviembre|diciembre)\\b[\\s,]*");
    private static final Pattern ANO_FINAL = Pattern.compile("^(.+?)\\s+(?:de|del|en)\\s+(?:ano\\s+)?((?:19|20)\\d\\d)$");

    private Ordenes() {
    }

    /** Sin tildes ni mayúsculas, y con las mismas letras: las posiciones valen para el texto de origen. */
    static String llano(String s) {
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = Normalizer.normalize(s.substring(i, i + 1), Normalizer.Form.NFD).charAt(0);
            b.append(Character.toLowerCase(c));
        }
        return b.toString();
    }

    private static String corta(String s) {
        return s.replaceAll("^[\\s,.;:«»\"“”]+|[\\s,.;:«»\"“”]+$", "").replaceAll("(?i)(?:[\\s,;]+(?:y|e|con))+$", "").trim();
    }

    /** Un trozo de ruta que OneDrive admita, en mayúsculas como las carpetas de su archivo. */
    static String limpio(String s) {
        s = corta(s.replaceAll("[\\\\/:*?\"<>|\\x00-\\x1f]", " ").replaceAll("\\s+", " ")).toUpperCase(ES);
        while (s.startsWith(".") || s.startsWith("~")) s = s.substring(1).trim();
        return s.length() > 70 ? s.substring(0, 70).trim() : s;
    }

    static Orden entiende(String frase) {
        String s = Normalizer.normalize(frase, Normalizer.Form.NFC).replaceAll("\\s+", " ").trim(), k = llano(s);
        Orden o = new Orden();
        o.copiar = k.matches(".*\\bcopia(?:r|las?|los?|me|rlas?)?\\b.*");
        Matcher n = NOMBRE.matcher(k), d = SITIO.matcher(k);
        boolean hn = n.find(), hd = d.find();
        // «Ponles de nombre…» no es un sitio: se busca el siguiente.
        while (hd && hn && d.start() < n.end() && d.end() > n.start()) hd = d.find();
        if (!hn && !hd) {
            o.nombre = limpio(s);
            if (o.nombre.isEmpty()) o.nombre = null;
            return o;
        }
        if (hn) {
            o.nombre = limpio(s.substring(n.end(), hd && d.start() >= n.end() ? d.start() : s.length()));
            if (o.nombre.isEmpty()) o.nombre = null;
        }
        if (hd) sitio(o, corta(s.substring(d.end(), hn && n.start() >= d.end() ? n.start() : s.length())));
        return o;
    }

    private static void sitio(Orden o, String s) {
        Matcher a = ADORNO.matcher(llano(s));
        if (a.find()) s = s.substring(a.end());
        String k = llano(s);
        if (k.isEmpty() || k.matches("(?:(?:su|la|el|cada)\\s+)?(?:fechas?|ano y (?:el |por )?mes|mes)(?:\\s.*)?")) return;
        o.entero = s;
        Matcher p = Pattern.compile("^(.+?)\\s+dentro de(?:l| la)?\\s+(?:carpeta\\s+)?(.+)$").matcher(k);
        if (p.find()) s = s.substring(p.start(2)) + "/" + s.substring(0, p.end(1));
        for (String t : s.split("\\s*/\\s*|(?i)\\s+barra\\s+")) {
            t = corta(t);
            boolean mas = true;
            while (mas) {
                mas = false;
                Matcher m = ANO.matcher(llano(t));
                if (o.ano == null && m.find()) {
                    o.ano = m.group(1);
                    t = t.substring(m.end());
                    mas = true;
                }
                m = MES.matcher(llano(t));
                if (o.mes == 0 && m.find()) {
                    o.mes = m.group(1).equals("setiembre") ? 9 : Arrays.asList(MESES).indexOf(m.group(1)) + 1;
                    t = t.substring(m.end());
                    mas = true;
                }
            }
            Matcher m = ANO_FINAL.matcher(llano(t));
            if (o.ano == null && m.find()) {
                o.ano = m.group(2);
                t = t.substring(0, m.end(1));
            }
            t = limpio(t);
            if (!t.isEmpty() && !t.equals("DE") && !t.equals("Y")) o.resto.add(t);
        }
    }

    /** De lo que el dictado cree haber oído, lo que más se parece a lo que él suele decir. Con empate, lo primero. */
    static int mejor(List<String> oido, java.util.Set<String> conocidas, java.util.Set<String> anos) {
        int m = 0, mas = Integer.MIN_VALUE;
        for (int i = 0; i < oido.size(); i++) {
            int n = 0;
            for (String p : llano(oido.get(i)).split("[^a-z0-9]+")) if (p.length() > 2 && conocidas.contains(p)) n += 2;
            Orden o = entiende(oido.get(i));
            if (o.ano != null) n += anos.contains(o.ano) ? 3 : -3;
            if (n > mas) {
                mas = n;
                m = i;
            }
        }
        return m;
    }

    static String ano(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        return Integer.toString(c.get(Calendar.YEAR));
    }

    /** Se ha dicho un año y era otro. */
    static void cambiaAno(Orden o, String ano) {
        if (o.ano != null) o.entero = o.entero.replace(o.ano, ano);
        o.ano = ano;
    }

    // --- Fechas ---

    private static final Pattern FECHA = Pattern.compile("(?<!\\d)((?:19|20)\\d\\d)-?(0[1-9]|1[0-2])-?(0[1-9]|[12]\\d|3[01])(?:[_ -]?([01]\\d|2[0-3])([0-5]\\d)([0-5]\\d))?(?!\\d{4})");

    /** Cuándo se hizo: lo dice OneDrive, o el nombre, o si no la fecha del archivo. */
    static long cuando(String nombre, long hecha, long archivo) {
        if (hecha > 0) return hecha;
        Matcher m = FECHA.matcher(nombre);
        if (!m.find()) return archivo;
        Calendar c = Calendar.getInstance();
        c.clear();
        boolean h = m.group(4) != null;
        c.set(Integer.parseInt(m.group(1)), Integer.parseInt(m.group(2)) - 1, Integer.parseInt(m.group(3)),
                h ? Integer.parseInt(m.group(4)) : 12, h ? Integer.parseInt(m.group(5)) : 0, h ? Integer.parseInt(m.group(6)) : 0);
        return c.getTimeInMillis();
    }

    static String mes(long t) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(t);
        String m = MESES[c.get(Calendar.MONTH)];
        return Character.toUpperCase(m.charAt(0)) + m.substring(1) + " de " + c.get(Calendar.YEAR);
    }

    // --- Dónde van de verdad ---

    /** Lo que se va a hacer, para enseñarlo antes. */
    static final class Plan {
        /** Una por foto, en el mismo orden. */
        final List<String> rutas = new ArrayList<>(), nombres = new ArrayList<>();
        /** Carpetas que aún no existen. */
        final List<String> nuevas = new ArrayList<>();
    }

    /** Busca las carpetas que ya existen, aunque se digan sin tildes o con otras mayúsculas; las demás se crearán. */
    static final class Sitios {
        private final Graph g;
        private final List<String> raices = new ArrayList<>();
        private final Map<String, List<Graph.Item>> dentro = new HashMap<>();

        /** La primera es donde se crean las nuevas. */
        Sitios(Graph g, String... raices) {
            this.g = g;
            for (String r : raices) if (!this.raices.contains(r)) this.raices.add(r);
        }

        /** Si no se ha elegido la carpeta del archivo, la que tenga dentro carpetas por años. Null si no hay. */
        static String archivo(Graph g) throws IOException {
            String mejor = null;
            int mas = 2;
            for (Graph.Item i : g.hijos(g.carpeta("").id)) {
                if (!i.carpeta || i.unidad != null || i.dentro > 0 && i.dentro < 3) continue;
                int n = 0;
                for (Graph.Item j : g.hijos(i.id)) if (j.carpeta && j.nombre.matches("(?:19|20)\\d\\d")) n++;
                if (n > mas) {
                    mas = n;
                    mejor = i.nombre;
                }
            }
            return mejor;
        }

        private List<Graph.Item> hijos(String ruta) throws IOException {
            List<Graph.Item> l = dentro.get(ruta);
            if (l != null) return l;
            Graph.Item d = g.carpeta(ruta);
            dentro.put(ruta, l = d == null ? new ArrayList<Graph.Item>() : g.hijos(d.id));
            return l;
        }

        private static String une(String a, String b) {
            return a.isEmpty() ? b : a + "/" + b;
        }

        private static Palabras palabras(String s) {
            Palabras r = new Palabras();
            for (String p : llano(s).split("[^a-z0-9ñ]+")) if (!p.isEmpty() && !p.matches("de|del|la|el|los|las|y|en")) r.add(p);
            return r;
        }

        private static final class Palabras extends HashSet<String> {
        }

        private String hija(String ruta, String nombre) throws IOException {
            String parecida = null;
            Palabras p = palabras(nombre);
            for (Graph.Item i : hijos(ruta)) {
                if (!i.carpeta || i.unidad != null) continue;
                if (llano(i.nombre).trim().equals(llano(nombre).trim())) return i.nombre;
                if (parecida == null && !p.isEmpty() && p.equals(palabras(i.nombre))) parecida = i.nombre;
            }
            return parecida;
        }

        private String delMes(String ruta, int mes) throws IOException {
            for (Graph.Item i : hijos(ruta)) if (i.carpeta && i.unidad == null) {
                String k = llano(i.nombre).trim();
                if (k.matches("0?" + mes + "|(?:0?" + mes + "\\W+)?" + MESES[mes - 1])) return i.nombre;
            }
            return null;
        }

        private String baja(String ruta, String nombre, int mes, Plan p) throws IOException {
            String h = mes > 0 ? delMes(ruta, mes) : hija(ruta, nombre);
            String r = une(ruta, h != null ? h : mes > 0 ? mes + " " + MESES[mes - 1].toUpperCase(ES) : nombre);
            if (h == null && !p.nuevas.contains(r)) p.nuevas.add(r);
            return r;
        }

        String ruta(Orden o, long fecha, Plan p) throws IOException {
            if (!o.entero.isEmpty() && o.entero.indexOf('/') < 0) for (String r : raices) {
                String h = hija(r, o.entero);
                if (h != null) return une(r, h);
            }
            Calendar c = Calendar.getInstance();
            c.setTimeInMillis(fecha);
            String ano = o.ano;
            int mes = o.mes;
            if (o.entero.isEmpty()) mes = c.get(Calendar.MONTH) + 1;
            if (ano == null && mes > 0) ano = Integer.toString(c.get(Calendar.YEAR));
            String primera = ano != null ? ano : o.resto.isEmpty() ? null : o.resto.get(0), ruta = raices.get(0);
            if (primera != null && hija(ruta, primera) == null) for (String r : raices) if (hija(r, primera) != null) {
                ruta = r;
                break;
            }
            if (ano != null) ruta = baja(ruta, ano, 0, p);
            if (mes > 0) ruta = baja(ruta, null, mes, p);
            for (String x : o.resto) ruta = baja(ruta, x, 0, p);
            return ruta;
        }

        /** El último número que ya se ha usado con ese nombre en la carpeta. */
        private int ultimo(String ruta, String nombre) throws IOException {
            int n = 0;
            Pattern q = Pattern.compile(Pattern.quote(llano(nombre)) + " \\((\\d{1,5})\\)\\.[a-z0-9]+");
            for (Graph.Item i : hijos(ruta)) {
                Matcher m = q.matcher(llano(i.nombre));
                if (!i.carpeta && m.matches()) n = Math.max(n, Integer.parseInt(m.group(1)));
            }
            return n;
        }

        /** nombres y fechas van a la par y por orden de fecha. */
        Plan plan(Orden o, List<String> nombres, List<Long> fechas) throws IOException {
            Plan p = new Plan();
            Map<String, Integer> van = new HashMap<>();
            for (int i = 0; i < nombres.size(); i++) {
                String r = ruta(o, fechas.get(i), p), n = nombres.get(i);
                p.rutas.add(r);
                if (o.nombre == null) {
                    p.nombres.add(n);
                    continue;
                }
                int k = (van.containsKey(r) ? van.get(r) : p.nuevas.contains(r) ? 0 : ultimo(r, o.nombre)) + 1;
                van.put(r, k);
                p.nombres.add(o.nombre + String.format(Locale.ROOT, " (%02d)", k) + Motor.ext(n).toLowerCase(Locale.ROOT));
            }
            return p;
        }
    }
}
