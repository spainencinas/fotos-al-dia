package es.fotosaldia;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Recuerdo de cómo quedó cada foto. Está en la carpeta privada de la app. */
final class Memoria extends SQLiteOpenHelper implements Motor.Estado, Cola.Libreta, Papelera.Fechas {
    private static Memoria una;

    static synchronized Memoria de(Context c) {
        if (una == null) una = new Memoria(c.getApplicationContext());
        return una;
    }

    private Memoria(Context c) {
        super(c, "memoria.db", null, 2);
    }

    @Override
    public void onCreate(SQLiteDatabase d) {
        d.execSQL("CREATE TABLE fotos(album TEXT, clave TEXT, nombre TEXT, id TEXT, hash TEXT, ctag TEXT, tam INTEGER,"
                + " fecha INTEGER, tamnube INTEGER, PRIMARY KEY(album, clave))");
        d.execSQL("CREATE TABLE subidas(clave TEXT PRIMARY KEY, url TEXT)");
        onUpgrade(d, 1, 2);
    }

    @Override
    public void onUpgrade(SQLiteDatabase d, int a, int b) {
        d.execSQL("CREATE TABLE cola(n INTEGER PRIMARY KEY AUTOINCREMENT, mover INTEGER, album TEXT, nombre TEXT, id TEXT,"
                + " destino TEXT, ruta TEXT, error TEXT)");
        d.execSQL("CREATE TABLE papelera(id TEXT PRIMARY KEY, cuando INTEGER)");
        d.execSQL("CREATE INDEX porid ON fotos(id)");
    }

    @Override
    public Set<String> albumes() {
        Set<String> s = new HashSet<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT album FROM fotos", null)) {
            while (c.moveToNext()) s.add(c.getString(0));
        }
        return s;
    }

    int cuantas() {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT COUNT(*) FROM fotos", null)) {
            return c.moveToFirst() ? c.getInt(0) : 0;
        }
    }

    @Override
    public Map<String, Motor.Fila> filas(String album) {
        Map<String, Motor.Fila> m = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT clave, nombre, id, hash, ctag, tam, fecha, tamnube FROM fotos WHERE album=?", new String[]{album})) {
            while (c.moveToNext()) {
                Motor.Fila f = new Motor.Fila();
                f.nombre = c.getString(1);
                f.id = c.getString(2);
                f.hash = c.getString(3);
                f.ctag = c.getString(4);
                f.tam = c.getLong(5);
                f.fecha = c.getLong(6);
                f.tamNube = c.getLong(7);
                m.put(c.getString(0), f);
            }
        }
        return m;
    }

    @Override
    public void guarda(String album, String clave, Motor.Fila f) {
        ContentValues v = new ContentValues();
        v.put("album", album);
        v.put("clave", clave);
        v.put("nombre", f.nombre);
        v.put("id", f.id);
        v.put("hash", f.hash);
        v.put("ctag", f.ctag);
        v.put("tam", f.tam);
        v.put("fecha", f.fecha);
        v.put("tamnube", f.tamNube);
        getWritableDatabase().insertWithOnConflict("fotos", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public void quita(String album, String clave) {
        getWritableDatabase().delete("fotos", "album=? AND clave=?", new String[]{album, clave});
    }

    @Override
    public void olvida(String album) {
        getWritableDatabase().delete("fotos", "album=?", new String[]{album});
    }

    // --- Fotos que hay que cambiar de carpeta ---

    void encola(List<Cola.Orden> l) {
        SQLiteDatabase d = getWritableDatabase();
        d.beginTransaction();
        try {
            for (Cola.Orden o : l) {
                ContentValues v = new ContentValues();
                v.put("mover", o.mover ? 1 : 0);
                v.put("album", o.album);
                v.put("nombre", o.nombre);
                v.put("id", o.id);
                v.put("destino", o.destino);
                v.put("ruta", o.ruta);
                d.insert("cola", null, v);
            }
            d.setTransactionSuccessful();
        } finally {
            d.endTransaction();
        }
    }

    private List<Cola.Orden> cola(String donde) {
        List<Cola.Orden> l = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery(
                "SELECT n, mover, album, nombre, id, destino, ruta, error FROM cola " + donde + " ORDER BY n", null)) {
            while (c.moveToNext()) {
                Cola.Orden o = new Cola.Orden();
                o.n = c.getLong(0);
                o.mover = c.getInt(1) == 1;
                o.album = c.getString(2);
                o.nombre = c.getString(3);
                o.id = c.getString(4);
                o.destino = c.getString(5);
                o.ruta = c.getString(6);
                o.error = c.getString(7);
                l.add(o);
            }
        }
        return l;
    }

    @Override
    public List<Cola.Orden> ordenes() {
        return cola("WHERE error IS NULL");
    }

    List<Cola.Orden> fallidas() {
        return cola("WHERE error IS NOT NULL");
    }

    @Override
    public void hecha(long n) {
        getWritableDatabase().delete("cola", "n=?", new String[]{Long.toString(n)});
    }

    @Override
    public void falla(long n, String error) {
        ContentValues v = new ContentValues();
        v.put("error", error == null ? "Error" : error);
        getWritableDatabase().update("cola", v, "n=?", new String[]{Long.toString(n)});
    }

    void reintenta() {
        getWritableDatabase().execSQL("UPDATE cola SET error=NULL");
    }

    void descarta() {
        getWritableDatabase().delete("cola", "error IS NOT NULL", null);
    }

    @Override
    public String[] porId(String id) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT album, clave FROM fotos WHERE id=?", new String[]{id})) {
            return c.moveToFirst() ? new String[]{c.getString(0), c.getString(1)} : null;
        }
    }

    // --- Desde cuándo está cada foto en la papelera de OneDrive ---

    @Override
    public Map<String, Long> fechas() {
        Map<String, Long> m = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT id, cuando FROM papelera", null)) {
            while (c.moveToNext()) m.put(c.getString(0), c.getLong(1));
        }
        return m;
    }

    @Override
    public void fecha(String id, long cuando) {
        ContentValues v = new ContentValues();
        v.put("id", id);
        v.put("cuando", cuando);
        getWritableDatabase().insertWithOnConflict("papelera", null, v, SQLiteDatabase.CONFLICT_REPLACE);
    }

    @Override
    public void sinFecha(String id) {
        getWritableDatabase().delete("papelera", "id=?", new String[]{id});
    }

    /** Otra cuenta: nada de lo apuntado vale. */
    void olvidaCuenta() {
        olvidaTodo();
        getWritableDatabase().delete("cola", null, null);
        getWritableDatabase().delete("papelera", null, null);
    }

    void olvidaTodo() {
        getWritableDatabase().delete("fotos", null, null);
        getWritableDatabase().delete("subidas", null, null);
    }

    @Override
    public String lee(String clave) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT url FROM subidas WHERE clave=?", new String[]{clave})) {
            return c.moveToFirst() ? c.getString(0) : null;
        }
    }

    @Override
    public void guarda(String clave, String url) {
        SQLiteDatabase d = getWritableDatabase();
        if (url == null) d.delete("subidas", "clave=?", new String[]{clave});
        else {
            ContentValues v = new ContentValues();
            v.put("clave", clave);
            v.put("url", url);
            d.insertWithOnConflict("subidas", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        }
    }
}
