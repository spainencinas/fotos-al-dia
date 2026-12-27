package es.fotosaldia;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Caras, personas, grupos y álbumes creados. Está en la carpeta privada de la app y no sale del móvil. */
final class Indice extends SQLiteOpenHelper {
    static final long NO_INTERESA = -1;

    static final class Persona {
        long id;
        String nombre;
        int fotos;
    }

    static final class Grupo {
        long id, padre;
        String nombre;
        final Set<Long> miembros = new HashSet<>();
    }

    static final class Monton {
        long id;
        int fotos;
        final List<byte[]> retratos = new ArrayList<>();
        Graph.Item foto; // La foto más reciente en la que se le ve bien, y dónde está su cara.
        String ruta;
        float x, y, w, h;
        int dias;
        boolean recurrente;
        Persona quiza; // Alguien conocido que se parece, para preguntar «¿Es…?».
    }

    static final class Album {
        long id;
        String nombre;
        int fotos;
    }

    private static Indice una;
    private Reconocedor rec; // Se rehace cuando cambian las personas.

    static synchronized Indice de(Context c) {
        if (una == null) una = new Indice(c.getApplicationContext());
        return una;
    }

    private Indice(Context c) {
        super(c, "personas.db", null, 2);
    }

    @Override
    public void onConfigure(SQLiteDatabase d) {
        d.setForeignKeyConstraintsEnabled(true);
        d.enableWriteAheadLogging();
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE fotos(id TEXT PRIMARY KEY, nombre TEXT, ruta TEXT, busca TEXT, etag TEXT, marca TEXT,"
                + " fecha INTEGER, dibujo INTEGER, calidad REAL, vuelta INTEGER)");
        d.execSQL("CREATE TABLE personas(id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT)");
        d.execSQL("CREATE TABLE caras(id INTEGER PRIMARY KEY AUTOINCREMENT, foto TEXT REFERENCES fotos(id) ON DELETE CASCADE,"
                + " v BLOB, calidad REAL, persona INTEGER DEFAULT 0, monton INTEGER DEFAULT 0, segura INTEGER DEFAULT 0, retrato BLOB)");
        d.execSQL("CREATE INDEX cf ON caras(foto)");
        d.execSQL("CREATE INDEX cp ON caras(persona)");
        d.execSQL("CREATE INDEX cm ON caras(monton)");
        d.execSQL("CREATE TABLE muestras(persona INTEGER REFERENCES personas(id) ON DELETE CASCADE, v BLOB)");
        d.execSQL("CREATE TABLE grupos(id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT, padre INTEGER DEFAULT 0)");
        d.execSQL("CREATE TABLE miembros(grupo INTEGER REFERENCES grupos(id) ON DELETE CASCADE,"
                + " persona INTEGER REFERENCES personas(id) ON DELETE CASCADE, PRIMARY KEY(grupo, persona))");
        d.execSQL("CREATE TABLE noes(monton INTEGER, persona INTEGER, PRIMARY KEY(monton, persona))");
        d.execSQL("CREATE TABLE albumes(id INTEGER PRIMARY KEY AUTOINCREMENT, nombre TEXT)");
        d.execSQL("CREATE TABLE album_fotos(album INTEGER REFERENCES albumes(id) ON DELETE CASCADE,"
                + " foto TEXT REFERENCES fotos(id) ON DELETE CASCADE, PRIMARY KEY(album, foto))");
        d.execSQL("INSERT INTO grupos(nombre) VALUES('Familia completa')");
        d.execSQL("INSERT INTO grupos(nombre, padre) VALUES('Familia', 1), ('Familia política', 1)");
        d.execSQL("INSERT INTO grupos(nombre) VALUES('Amigos'), ('Trabajo')");
        onUpgrade(d, 1, 2);
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int a, int b) {
        for (String x : new String[]{"x", "y", "w", "h", "prota"}) d.execSQL("ALTER TABLE caras ADD COLUMN " + x + " REAL DEFAULT 0");
        d.execSQL("UPDATE fotos SET marca=''"); // Se miran otra vez, para saber dónde está cada cara.
    }

    private static byte[] bytes(float[] v) {
        ByteBuffer b = ByteBuffer.allocate(v.length * 4);
        for (float x : v) b.putFloat(x);
        return b.array();
    }

    private static float[] numeros(byte[] b) {
        float[] v = new float[b.length / 4];
        ByteBuffer.wrap(b).asFloatBuffer().get(v);
        return v;
    }

    private int cuenta(String sql, String... a) {
        try (Cursor c = getReadableDatabase().rawQuery(sql, a)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    // --- Reconocer ---

    private Reconocedor reconocedor() {
        if (rec != null) return rec;
        Reconocedor r = new Reconocedor();
        SQLiteDatabase d = getReadableDatabase();
        try (Cursor c = d.rawQuery("SELECT persona, v FROM muestras", null)) {
            while (c.moveToNext()) r.muestra(c.getLong(0), numeros(c.getBlob(1)));
        }
        try (Cursor c = d.rawQuery("SELECT monton, v FROM caras WHERE persona=0 AND monton>0", null)) {
            while (c.moveToNext()) r.enMonton(c.getLong(0), numeros(c.getBlob(1)));
        }
        return rec = r;
    }

    /** Si esa foto ya está mirada y no ha cambiado. De paso apunta dónde está ahora. */
    synchronized boolean vista(Graph.Item i, String ruta, long vuelta) {
        ContentValues v = ficha(i, ruta, vuelta);
        return getWritableDatabase().update("fotos", v, "id=? AND marca=?", new String[]{i.id, marca(i)}) > 0;
    }

    private static String marca(Graph.Item i) {
        return i.tam + "|" + i.hash;
    }

    private static ContentValues ficha(Graph.Item i, String ruta, long vuelta) {
        ContentValues v = new ContentValues();
        v.put("nombre", i.nombre);
        v.put("ruta", ruta);
        v.put("busca", " " + Buscador.plano(ruta + " " + i.nombre) + " ");
        v.put("etag", i.etag);
        v.put("fecha", i.hecha > 0 ? i.hecha : i.fecha);
        v.put("vuelta", vuelta);
        return v;
    }

    /** Guarda lo que se ha visto en una foto y dice a quién se parece cada cara. */
    synchronized void guarda(Graph.Item i, String ruta, long vuelta, Caras.Analisis a) {
        Reconocedor r = reconocedor();
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            d.delete("caras", "foto=?", new String[]{i.id});
            ContentValues f = ficha(i, ruta, vuelta);
            f.put("marca", marca(i));
            f.put("dibujo", a.dibujo);
            f.put("calidad", a.calidad);
            if (d.update("fotos", f, "id=?", new String[]{i.id}) == 0) {
                f.put("id", i.id);
                d.insertOrThrow("fotos", null, f);
            }
            for (Caras.Cara c : a.caras) {
                ContentValues v = new ContentValues();
                v.put("foto", i.id);
                v.put("v", bytes(c.v));
                v.put("calidad", c.calidad);
                v.put("retrato", c.retrato);
                v.put("x", c.x);
                v.put("y", c.y);
                v.put("w", c.w);
                v.put("h", c.h);
                v.put("prota", c.prota);
                Reconocedor.Respuesta q = r.quien(c.v);
                long m = 0;
                if (q != null && q.seguro) v.put("persona", q.persona);
                else {
                    m = r.monton(c.v);
                    v.put("monton", m);
                }
                long id = d.insertOrThrow("caras", null, v);
                if (q == null || !q.seguro) {
                    if (m == 0) d.execSQL("UPDATE caras SET monton=id WHERE id=" + id);
                    r.enMonton(m == 0 ? id : m, c.v);
                }
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    /** Al acabar una vuelta entera: lo que no se ha visto ya no está en esas carpetas. */
    synchronized void acaba(long vuelta) {
        getWritableDatabase().delete("fotos", "vuelta<>?", new String[]{Long.toString(vuelta)});
        rec = null;
    }

    int fotos() {
        return cuenta("SELECT COUNT(*) FROM fotos");
    }

    synchronized void borraTodo() {
        SQLiteDatabase d = getWritableDatabase();
        for (String t : new String[]{"albumes", "caras", "fotos", "muestras", "miembros", "personas", "noes"}) d.delete(t, null, null);
        rec = null;
    }

    /** Otra cuenta: las fotos ya no valen; las personas y sus muestras, sí. */
    synchronized void olvidaFotos() {
        getWritableDatabase().delete("fotos", null, null);
        rec = null;
    }

    // --- ¿Quién es? ---

    /** Cada montón de caras sin nombre: en cuántas fotos y días sale y cuánto protagonismo llega a tener. */
    private static final String MONTONES = "SELECT c.monton m, COUNT(DISTINCT c.foto) n, COUNT(DISTINCT f.fecha/86400000) d,"
            + " MAX(c.prota) p, MAX(f.fecha) u FROM caras c JOIN fotos f ON f.id=c.foto WHERE c.persona=0 AND c.monton>0 GROUP BY c.monton";
    // La misma regla que Reconocedor.recurrente.
    private static final String RECURRENTE = "((n>=3 AND d>=2) OR (n>=5 AND p>=" + Reconocedor.PROTAGONISTA + "))";
    private static final String DE_PASO = "NOT " + RECURRENTE + " AND p<" + Reconocedor.PROTAGONISTA;

    /** Personas que se repiten y aún no tienen nombre. */
    int porPreguntar() {
        return cuenta("SELECT COUNT(*) FROM (" + MONTONES + ") WHERE " + RECURRENTE);
    }

    /** Caras que solo salen de fondo y no se repiten. */
    int dePaso() {
        return cuenta("SELECT COUNT(*) FROM (" + MONTONES + ") WHERE " + DE_PASO);
    }

    static final int RECIENTES = 0, REPETIDAS = 1, PASO = 2;

    /** La siguiente cara por la que preguntar. RECIENTES: la foto más nueva hecha a alguien sin nombre. */
    synchronized Monton siguiente(Set<Long> luego, int modo) {
        String que = modo == REPETIDAS ? RECURRENTE + " ORDER BY n DESC" : modo == PASO ? DE_PASO + " ORDER BY n DESC, u DESC"
                : "p>=" + Reconocedor.PROTAGONISTA + " OR " + RECURRENTE + " ORDER BY u DESC";
        Monton m = null;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT m, n, d, p FROM (" + MONTONES + ") WHERE " + que, null)) {
            while (m == null && c.moveToNext()) if (!luego.contains(c.getLong(0))) {
                m = new Monton();
                m.id = c.getLong(0);
                m.fotos = c.getInt(1);
                m.dias = c.getInt(2);
                m.recurrente = Reconocedor.recurrente(m.fotos, m.dias, c.getFloat(3));
            }
        }
        if (m == null) return null;
        String[] id = {Long.toString(m.id)};
        try (Cursor c = getReadableDatabase().rawQuery("SELECT retrato FROM caras WHERE monton=? AND persona=0 ORDER BY calidad DESC LIMIT 6", id)) {
            while (c.moveToNext()) m.retratos.add(c.getBlob(0));
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT f.id, f.nombre, f.etag, f.fecha, f.ruta, c.x, c.y, c.w, c.h FROM caras c JOIN fotos f"
                + " ON f.id=c.foto WHERE c.monton=? AND c.persona=0 ORDER BY c.prota>=" + Reconocedor.PROTAGONISTA + " DESC, f.fecha DESC LIMIT 1", id)) {
            if (c.moveToFirst()) {
                m.foto = new Graph.Item();
                m.foto.id = c.getString(0);
                m.foto.nombre = c.getString(1);
                m.foto.etag = c.getString(2);
                m.foto.fecha = c.getLong(3);
                m.ruta = c.getString(4);
                m.x = c.getFloat(5);
                m.y = c.getFloat(6);
                m.w = c.getFloat(7);
                m.h = c.getFloat(8);
            }
        }
        float[] v = reconocedor().centro(m.id);
        Reconocedor.Respuesta q = v == null ? null : reconocedor().quien(v);
        if (q != null && cuenta("SELECT COUNT(*) FROM noes WHERE monton=? AND persona=?", Long.toString(m.id), Long.toString(q.persona)) == 0)
            for (Persona p : personas()) if (p.id == q.persona) m.quiza = p;
        return m;
    }

    /** Caras con nombre, puestas por el usuario o reconocidas solas. */
    int conNombre(boolean solas) {
        return cuenta("SELECT COUNT(*) FROM caras WHERE persona>0" + (solas ? " AND segura=0" : ""));
    }

    synchronized void noEs(long monton, long persona) {
        getWritableDatabase().execSQL("INSERT OR IGNORE INTO noes VALUES(" + monton + "," + persona + ")");
    }

    synchronized void es(long monton, long persona) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            if (persona > 0) {
                List<byte[]> l = new ArrayList<>();
                try (Cursor c = d.rawQuery("SELECT v FROM caras WHERE monton=? AND persona=0 ORDER BY calidad DESC LIMIT 12",
                        new String[]{Long.toString(monton)})) {
                    while (c.moveToNext()) l.add(c.getBlob(0));
                }
                for (byte[] b : l) {
                    ContentValues v = new ContentValues();
                    v.put("persona", persona);
                    v.put("v", b);
                    d.insert("muestras", null, v);
                }
                // De una persona se guardan las muestras más nuevas: los niños cambian.
                d.execSQL("DELETE FROM muestras WHERE persona=" + persona + " AND rowid NOT IN (SELECT rowid FROM muestras WHERE persona="
                        + persona + " ORDER BY rowid DESC LIMIT " + Reconocedor.MUESTRAS + ")");
            }
            d.execSQL("UPDATE caras SET persona=" + persona + ", segura=1, monton=0 WHERE monton=" + monton + " AND persona=0");
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        rec = null;
        if (persona > 0) repasa();
    }

    /** Con un nombre nuevo, mira si alguna cara sin nombre es también de alguien conocido. */
    private void repasa() {
        Reconocedor r = reconocedor();
        Map<Long, Long> m = new HashMap<>();
        SQLiteDatabase d = getWritableDatabase();
        try (Cursor c = d.rawQuery("SELECT id, v, monton FROM caras WHERE persona=0", null)) {
            while (c.moveToNext()) {
                Reconocedor.Respuesta q = r.quien(numeros(c.getBlob(1)));
                // Si se ha dicho que no es esa persona, no se insiste.
                if (q != null && q.seguro && cuenta("SELECT COUNT(*) FROM noes WHERE monton=? AND persona=?",
                        c.getString(2), Long.toString(q.persona)) == 0) m.put(c.getLong(0), q.persona);
            }
        }
        d.beginTransaction();
        try {
            for (Map.Entry<Long, Long> e : m.entrySet())
                d.execSQL("UPDATE caras SET persona=" + e.getValue() + ", monton=0 WHERE id=" + e.getKey());
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        if (!m.isEmpty()) rec = null;
    }

    /** En esas fotos no sale esa persona: sus caras vuelven a no tener nombre, cada una por su lado. */
    synchronized void noSale(long persona, List<String> fotos) {
        SQLiteDatabase d = getWritableDatabase();
        for (String f : fotos) {
            d.execSQL("INSERT OR IGNORE INTO noes SELECT id, persona FROM caras WHERE persona=? AND foto=?", new Object[]{persona, f});
            d.execSQL("DELETE FROM muestras WHERE persona=? AND v IN (SELECT v FROM caras WHERE persona=? AND foto=?)", new Object[]{persona, persona, f});
            d.execSQL("UPDATE caras SET persona=0, segura=0, monton=id WHERE persona=? AND foto=?", new Object[]{persona, f});
        }
        rec = null;
    }

    // --- Personas y grupos ---

    synchronized List<Persona> personas() {
        List<Persona> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT p.id, p.nombre, COUNT(DISTINCT c.foto) FROM personas p"
                + " LEFT JOIN caras c ON c.persona=p.id GROUP BY p.id ORDER BY 3 DESC, 2", null)) {
            while (c.moveToNext()) {
                Persona p = new Persona();
                p.id = c.getLong(0);
                p.nombre = c.getString(1);
                p.fotos = c.getInt(2);
                l.add(p);
            }
        }
        return l;
    }

    byte[] retrato(long persona) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT retrato FROM caras WHERE persona=? ORDER BY segura DESC, calidad DESC LIMIT 1",
                new String[]{Long.toString(persona)})) {
            return c.moveToFirst() ? c.getBlob(0) : null;
        }
    }

    synchronized long persona(String nombre) {
        for (Persona p : personas()) if (Buscador.plano(p.nombre).equals(Buscador.plano(nombre))) return p.id;
        ContentValues v = new ContentValues();
        v.put("nombre", nombre);
        return getWritableDatabase().insertOrThrow("personas", null, v);
    }

    /** Cambia el nombre. Si ya lo tiene otra persona, las junta. */
    synchronized long renombra(long persona, String nombre) {
        SQLiteDatabase d = getWritableDatabase();
        for (Persona p : personas()) if (p.id != persona && Buscador.plano(p.nombre).equals(Buscador.plano(nombre))) {
            d.execSQL("UPDATE caras SET persona=" + p.id + " WHERE persona=" + persona);
            d.execSQL("UPDATE muestras SET persona=" + p.id + " WHERE persona=" + persona);
            d.execSQL("INSERT OR IGNORE INTO miembros SELECT grupo, " + p.id + " FROM miembros WHERE persona=" + persona);
            d.delete("personas", "id=?", new String[]{Long.toString(persona)});
            rec = null;
            return p.id;
        }
        d.execSQL("UPDATE personas SET nombre=? WHERE id=?", new Object[]{nombre, persona});
        return persona;
    }

    synchronized void olvida(long persona) {
        SQLiteDatabase d = getWritableDatabase();
        d.execSQL("UPDATE caras SET persona=" + NO_INTERESA + ", monton=0 WHERE persona=" + persona);
        d.delete("personas", "id=?", new String[]{Long.toString(persona)});
        rec = null;
    }

    synchronized List<Grupo> grupos() {
        Map<Long, Grupo> m = new LinkedHashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, nombre, padre FROM grupos ORDER BY id", null)) {
            while (c.moveToNext()) {
                Grupo g = new Grupo();
                g.id = c.getLong(0);
                g.nombre = c.getString(1);
                g.padre = c.getLong(2);
                m.put(g.id, g);
            }
        }
        try (Cursor c = getReadableDatabase().rawQuery("SELECT grupo, persona FROM miembros", null)) {
            while (c.moveToNext()) if (m.containsKey(c.getLong(0))) m.get(c.getLong(0)).miembros.add(c.getLong(1));
        }
        return new ArrayList<>(m.values());
    }

    /** Las personas de un grupo y las de los grupos que tiene dentro. */
    static Set<Long> todos(Grupo g, List<Grupo> l) {
        Set<Long> s = new HashSet<>(g.miembros), vistos = new HashSet<>();
        vistos.add(g.id);
        boolean mas = true;
        while (mas) {
            mas = false;
            for (Grupo x : l) if (vistos.contains(x.padre) && vistos.add(x.id)) {
                s.addAll(x.miembros);
                mas = true;
            }
        }
        return s;
    }

    synchronized void grupo(long id, String nombre, long padre) {
        ContentValues v = new ContentValues();
        v.put("nombre", nombre);
        v.put("padre", padre);
        if (id == 0) getWritableDatabase().insert("grupos", null, v);
        else getWritableDatabase().update("grupos", v, "id=?", new String[]{Long.toString(id)});
    }

    synchronized void sinGrupo(long id) {
        getWritableDatabase().execSQL("UPDATE grupos SET padre=0 WHERE padre=" + id);
        getWritableDatabase().delete("grupos", "id=?", new String[]{Long.toString(id)});
    }

    synchronized void miembro(long grupo, long persona, boolean si) {
        if (si) getWritableDatabase().execSQL("INSERT OR IGNORE INTO miembros VALUES(" + grupo + "," + persona + ")");
        else getWritableDatabase().delete("miembros", "grupo=" + grupo + " AND persona=" + persona, null);
    }

    // --- Buscar ---

    Buscador.Consulta entiende(String frase) {
        Map<String, Set<Long>> p = new LinkedHashMap<>(), g = new LinkedHashMap<>();
        for (Persona x : personas()) {
            Set<Long> s = new HashSet<>();
            s.add(x.id);
            p.put(x.nombre, s);
        }
        List<Grupo> l = grupos();
        for (Grupo x : l) g.put(x.nombre, todos(x, l));
        return Buscador.entiende(frase, p, g, System.currentTimeMillis());
    }

    private static String junta(Set<Long> s) {
        StringBuilder t = new StringBuilder("0");
        t.setLength(0);
        for (Long x : s) t.append(t.length() == 0 ? "" : ",").append(x);
        return t.length() == 0 ? "-99" : t.toString();
    }

    private static String donde(Buscador.Consulta c, List<String> a) {
        StringBuilder s = new StringBuilder(" WHERE f.fecha>=" + c.desde + " AND f.fecha<" + c.hasta);
        if (!c.quienes.isEmpty()) {
            s.append(" AND (");
            for (int i = 0; i < c.quienes.size(); i++) s.append(i == 0 ? "" : c.juntos ? " AND " : " OR ")
                    .append("f.id IN (SELECT foto FROM caras WHERE persona IN (").append(junta(c.quienes.get(i))).append(")")
                    .append(c.protagonista ? " AND prota>=" + Reconocedor.FONDO : "").append(")");
            s.append(")");
        }
        for (String w : c.palabras) {
            s.append(" AND f.busca LIKE ?");
            a.add("%" + w + "%");
        }
        return s.toString();
    }

    List<Graph.Item> busca(Buscador.Consulta c, List<String> rutas) {
        List<String> a = new ArrayList<>();
        return items("SELECT f.id, f.nombre, f.etag, f.ruta, f.fecha FROM fotos f" + donde(c, a) + " ORDER BY f.fecha DESC LIMIT 20000", a, rutas);
    }

    private List<Graph.Item> items(String sql, List<String> a, List<String> rutas) {
        List<Graph.Item> l = new ArrayList<>();
        try (Cursor q = getReadableDatabase().rawQuery(sql, a.toArray(new String[0]))) {
            while (q.moveToNext()) {
                Graph.Item i = new Graph.Item();
                i.id = q.getString(0);
                i.nombre = q.getString(1);
                i.etag = q.getString(2);
                i.fecha = q.getLong(4);
                l.add(i);
                rutas.add(q.getString(3));
            }
        }
        return l;
    }

    // --- Álbumes creados ---

    /** Elige las mejores y guarda el álbum. Devuelve 0 si no hay fotos. */
    synchronized long crea(String nombre, Buscador.Consulta c, int n) {
        c.protagonista = true; // Las fotos en las que solo sale de fondo no son sus mejores momentos.
        List<String> a = new ArrayList<>();
        Set<Long> s = new HashSet<>();
        for (Set<Long> x : c.quienes) s.addAll(x);
        String cal = c.quienes.isEmpty() ? "f.calidad" : "(SELECT MAX(k.calidad) FROM caras k WHERE k.foto=f.id AND k.persona IN (" + junta(s) + "))";
        List<Mejores.Candidata> l = new ArrayList<>();
        try (Cursor q = getReadableDatabase().rawQuery("SELECT f.id, f.fecha, f.dibujo, " + cal + " FROM fotos f" + donde(c, a), a.toArray(new String[0]))) {
            while (q.moveToNext()) {
                Mejores.Candidata x = new Mejores.Candidata();
                x.clave = q.getString(0);
                x.fecha = q.getLong(1);
                x.dibujo = q.getLong(2);
                x.calidad = q.getFloat(3);
                l.add(x);
            }
        }
        l = Mejores.elige(l, n);
        if (l.isEmpty()) return 0;
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            ContentValues v = new ContentValues();
            v.put("nombre", nombre);
            long id = d.insertOrThrow("albumes", null, v);
            for (Mejores.Candidata x : l) d.execSQL("INSERT OR IGNORE INTO album_fotos VALUES(?,?)", new Object[]{id, x.clave});
            d.setTransactionSuccessful();
            return id;
        } finally {
            d.endTransaction();
        }
    }

    List<Album> albumes() {
        List<Album> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT a.id, a.nombre, COUNT(x.foto) FROM albumes a LEFT JOIN album_fotos x ON x.album=a.id"
                + " GROUP BY a.id ORDER BY a.id DESC", null)) {
            while (c.moveToNext()) {
                Album a = new Album();
                a.id = c.getLong(0);
                a.nombre = c.getString(1);
                a.fotos = c.getInt(2);
                l.add(a);
            }
        }
        return l;
    }

    List<Graph.Item> album(long id, List<String> rutas) {
        List<String> a = new ArrayList<>();
        a.add(Long.toString(id));
        return items("SELECT f.id, f.nombre, f.etag, f.ruta, f.fecha FROM album_fotos x JOIN fotos f ON f.id=x.foto"
                + " WHERE x.album=? ORDER BY f.fecha", a, rutas);
    }

    synchronized void quita(long album, List<String> fotos) {
        for (String f : fotos) getWritableDatabase().delete("album_fotos", "album=? AND foto=?", new String[]{Long.toString(album), f});
    }

    synchronized void sinAlbum(long id) {
        getWritableDatabase().delete("albumes", "id=?", new String[]{Long.toString(id)});
    }

    // --- Copia: nombres, grupos y muestras, para volver a reconocer sin preguntar ---

    synchronized JSONObject exporta() throws JSONException {
        JSONArray p = new JSONArray(), g = new JSONArray();
        for (Persona x : personas()) {
            JSONArray m = new JSONArray();
            try (Cursor c = getReadableDatabase().rawQuery("SELECT v FROM muestras WHERE persona=? ORDER BY rowid DESC LIMIT 16",
                    new String[]{Long.toString(x.id)})) {
                while (c.moveToNext()) m.put(Base64.encodeToString(c.getBlob(0), Base64.NO_WRAP));
            }
            p.put(new JSONObject().put("id", x.id).put("nombre", x.nombre).put("muestras", m));
        }
        for (Grupo x : grupos()) g.put(new JSONObject().put("id", x.id).put("nombre", x.nombre).put("padre", x.padre).put("miembros", new JSONArray(x.miembros)));
        return new JSONObject().put("personas", p).put("grupos", g);
    }

    synchronized void importa(JSONObject j) throws JSONException {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            for (String t : new String[]{"albumes", "caras", "fotos", "muestras", "miembros", "personas", "noes", "grupos"}) d.delete(t, null, null);
            JSONArray p = j.getJSONArray("personas"), g = j.getJSONArray("grupos");
            for (int i = 0; i < p.length(); i++) {
                JSONObject x = p.getJSONObject(i);
                d.execSQL("INSERT INTO personas VALUES(?,?)", new Object[]{x.getLong("id"), x.getString("nombre")});
                JSONArray m = x.getJSONArray("muestras");
                for (int k = 0; k < m.length(); k++) {
                    byte[] b = Base64.decode(m.getString(k), Base64.NO_WRAP);
                    if (b.length == 512) d.execSQL("INSERT INTO muestras VALUES(?,?)", new Object[]{x.getLong("id"), b});
                }
            }
            for (int i = 0; i < g.length(); i++) {
                JSONObject x = g.getJSONObject(i);
                d.execSQL("INSERT INTO grupos VALUES(?,?,?)", new Object[]{x.getLong("id"), x.getString("nombre"), x.getLong("padre")});
                JSONArray m = x.getJSONArray("miembros");
                for (int k = 0; k < m.length(); k++) d.execSQL("INSERT OR IGNORE INTO miembros VALUES(?,?)", new Object[]{x.getLong("id"), m.getLong(k)});
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
        rec = null;
    }
}
