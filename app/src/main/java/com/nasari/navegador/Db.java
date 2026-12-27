package com.nasari.navegador;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import java.util.ArrayList;
import java.util.List;

/** Base de datos local: descargas, historial y favoritos. */
public class Db extends SQLiteOpenHelper {

    public static final int QUEUED = 0, RUNNING = 1, PAUSED = 2, WAITING_WIFI = 3, DONE = 4, FAILED = 5, RETRYING = 6, NEEDS_BROWSER = 7;

    /** KIND_PAGE: una página de video de la descarga masiva; primero hay que encontrar el video dentro. */
    public static final int KIND_FILE = 0, KIND_HLS = 1, KIND_PAGE = 2;

    private static Db instance;

    public static synchronized Db get(Context ctx) {
        if (instance == null) instance = new Db(ctx.getApplicationContext());
        return instance;
    }

    private Db(Context ctx) {
        super(ctx, "navegador.db", null, 4);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE downloads (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT, page TEXT, ua TEXT, "
                + "name TEXT, kind INTEGER, status INTEGER, done INTEGER DEFAULT 0, total INTEGER DEFAULT 0, "
                + "seg_done INTEGER DEFAULT 0, seg_total INTEGER DEFAULT 0, out_uri TEXT, mime TEXT, "
                + "created INTEGER, finished INTEGER DEFAULT 0, error TEXT, conv INTEGER DEFAULT 0, "
                + "audio INTEGER DEFAULT 0, hidden INTEGER DEFAULT 0, audio_url TEXT, aseg_done INTEGER DEFAULT 0, "
                + "aseg_total INTEGER DEFAULT 0, a_done INTEGER DEFAULT 0, sub_url TEXT, max_height INTEGER DEFAULT 0, album TEXT, folder TEXT)");
        db.execSQL("CREATE TABLE history (id INTEGER PRIMARY KEY AUTOINCREMENT, url TEXT, title TEXT, time INTEGER)");
        db.execSQL("CREATE TABLE favorites (url TEXT PRIMARY KEY, title TEXT, time INTEGER)");
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN audio_url TEXT");
            db.execSQL("ALTER TABLE downloads ADD COLUMN aseg_done INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE downloads ADD COLUMN aseg_total INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE downloads ADD COLUMN a_done INTEGER DEFAULT 0");
        }
        if (oldVersion < 3) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN sub_url TEXT");
            db.execSQL("ALTER TABLE downloads ADD COLUMN max_height INTEGER DEFAULT 0");
            db.execSQL("ALTER TABLE downloads ADD COLUMN album TEXT");
        }
        if (oldVersion < 4) {
            db.execSQL("ALTER TABLE downloads ADD COLUMN folder TEXT");
        }
    }

    // ---------- Descargas ----------

    public static class Item {
        public long id;
        public String url, page, ua, name, outUri, mime, error, audioUrl, subUrl, album, folder;
        public int maxHeight;
        public int kind, status, segDone, segTotal, asegDone, asegTotal;
        public long aDone;
        public long done, total, created, finished;
        public boolean convert, audio;

        public boolean active() {
            return status == QUEUED || status == RUNNING || status == WAITING_WIFI || status == RETRYING;
        }
    }

    private static Item read(Cursor c) {
        Item i = new Item();
        i.id = c.getLong(c.getColumnIndexOrThrow("id"));
        i.url = c.getString(c.getColumnIndexOrThrow("url"));
        i.page = c.getString(c.getColumnIndexOrThrow("page"));
        i.ua = c.getString(c.getColumnIndexOrThrow("ua"));
        i.name = c.getString(c.getColumnIndexOrThrow("name"));
        i.kind = c.getInt(c.getColumnIndexOrThrow("kind"));
        i.status = c.getInt(c.getColumnIndexOrThrow("status"));
        i.done = c.getLong(c.getColumnIndexOrThrow("done"));
        i.total = c.getLong(c.getColumnIndexOrThrow("total"));
        i.segDone = c.getInt(c.getColumnIndexOrThrow("seg_done"));
        i.segTotal = c.getInt(c.getColumnIndexOrThrow("seg_total"));
        i.outUri = c.getString(c.getColumnIndexOrThrow("out_uri"));
        i.mime = c.getString(c.getColumnIndexOrThrow("mime"));
        i.created = c.getLong(c.getColumnIndexOrThrow("created"));
        i.finished = c.getLong(c.getColumnIndexOrThrow("finished"));
        i.error = c.getString(c.getColumnIndexOrThrow("error"));
        i.convert = c.getInt(c.getColumnIndexOrThrow("conv")) != 0;
        i.audio = c.getInt(c.getColumnIndexOrThrow("audio")) != 0;
        i.audioUrl = c.getString(c.getColumnIndexOrThrow("audio_url"));
        i.asegDone = c.getInt(c.getColumnIndexOrThrow("aseg_done"));
        i.asegTotal = c.getInt(c.getColumnIndexOrThrow("aseg_total"));
        i.aDone = c.getLong(c.getColumnIndexOrThrow("a_done"));
        i.subUrl = c.getString(c.getColumnIndexOrThrow("sub_url"));
        i.maxHeight = c.getInt(c.getColumnIndexOrThrow("max_height"));
        i.album = c.getString(c.getColumnIndexOrThrow("album"));
        i.folder = c.getString(c.getColumnIndexOrThrow("folder"));
        return i;
    }

    public long add(String url, String page, String ua, String name, int kind, boolean convert, boolean audio) {
        return add(url, page, ua, name, kind, convert, audio, null);
    }

    public long add(String url, String page, String ua, String name, int kind, boolean convert, boolean audio, String audioUrl) {
        return add(url, page, ua, name, kind, convert, audio, audioUrl, null, 0);
    }

    public synchronized long add(String url, String page, String ua, String name, int kind, boolean convert, boolean audio,
                                 String audioUrl, String subUrl, int maxHeight) {
        ContentValues v = new ContentValues();
        v.put("audio_url", audioUrl);
        v.put("sub_url", subUrl);
        v.put("max_height", maxHeight);
        v.put("url", url);
        v.put("page", page);
        v.put("ua", ua);
        v.put("name", name);
        v.put("kind", kind);
        v.put("status", QUEUED);
        v.put("created", System.currentTimeMillis());
        v.put("conv", convert ? 1 : 0);
        v.put("audio", audio ? 1 : 0);
        return getWritableDatabase().insert("downloads", null, v);
    }

    public synchronized Item item(long id) {
        try (Cursor c = getReadableDatabase().query("downloads", null, "id=?", new String[]{"" + id}, null, null, null)) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** Todas las descargas visibles, recientes primero. */
    public synchronized List<Item> items() {
        List<Item> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("downloads", null, "hidden=0", null, null, null, "created DESC")) {
            while (c.moveToNext()) out.add(read(c));
        }
        return out;
    }

    public synchronized List<Item> completed() {
        List<Item> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("downloads", null, "status=" + DONE + " AND out_uri IS NOT NULL",
                null, null, null, "finished DESC")) {
            while (c.moveToNext()) out.add(read(c));
        }
        return out;
    }

    public synchronized Item nextQueued() {
        return nextQueued(java.util.Collections.emptySet());
    }

    /** La siguiente pendiente que no esté ya en manos de otro trabajador. */
    public synchronized Item nextQueued(java.util.Set<Long> busy) {
        StringBuilder w = new StringBuilder("status IN (" + QUEUED + "," + WAITING_WIFI + "," + RETRYING + "," + RUNNING + ")");
        if (!busy.isEmpty()) {
            w.append(" AND id NOT IN (");
            boolean first = true;
            for (Long id : busy) {
                if (!first) w.append(',');
                w.append(id);
                first = false;
            }
            w.append(')');
        }
        try (Cursor c = getReadableDatabase().query("downloads", null, w.toString(), null, null, null, "created ASC", "1")) {
            return c.moveToFirst() ? read(c) : null;
        }
    }

    /** Registra un archivo creado dentro de la app (recorte, etc.) como descarga terminada. */
    public synchronized long addDone(String name, String uri, String mime, long size, String album) {
        ContentValues v = new ContentValues();
        v.put("url", uri);
        v.put("name", name);
        v.put("kind", KIND_FILE);
        v.put("status", DONE);
        v.put("out_uri", uri);
        v.put("mime", mime);
        v.put("done", size);
        v.put("total", size);
        v.put("album", album);
        long now = System.currentTimeMillis();
        v.put("created", now);
        v.put("finished", now);
        return getWritableDatabase().insert("downloads", null, v);
    }

    /** Páginas que hay que revisar con el navegador abierto. */
    public synchronized List<Item> needsBrowser() {
        List<Item> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("downloads", null, "status=" + NEEDS_BROWSER + " AND hidden=0",
                null, null, null, "created ASC")) {
            while (c.moveToNext()) out.add(read(c));
        }
        return out;
    }

    /** Vuelve a poner en cola una descarga (desde su página si la tiene). */
    public void requeue(Item it) {
        ContentValues v = new ContentValues();
        boolean fromPage = it.page != null && it.page.startsWith("http") && !it.page.equals(it.url);
        v.put("url", fromPage ? it.page : it.url);
        v.put("kind", fromPage ? KIND_PAGE : it.kind);
        v.put("status", QUEUED);
        v.putNull("error");
        v.putNull("out_uri");
        v.put("seg_done", 0);
        v.put("aseg_done", 0);
        v.put("done", 0);
        v.put("total", 0);
        v.putNull("audio_url");
        update(it.id, v);
    }

    /** Convierte una página ya revisada en la descarga del video que se encontró. */
    public void resolved(long id, String mediaUrl, int kind) {
        ContentValues v = new ContentValues();
        v.put("url", mediaUrl);
        v.put("kind", kind);
        v.put("status", QUEUED);
        v.putNull("error");
        update(id, v);
    }

    /** Álbumes usados en la biblioteca. */
    public synchronized List<String> albums() {
        List<String> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT DISTINCT album FROM downloads WHERE album IS NOT NULL AND album<>'' AND status=" + DONE + " ORDER BY album", null)) {
            while (c.moveToNext()) out.add(c.getString(0));
        }
        return out;
    }

    public void setFolder(long id, String folder) {
        ContentValues v = new ContentValues();
        v.put("folder", folder);
        update(id, v);
    }

    public void setAlbum(long id, String album) {
        ContentValues v = new ContentValues();
        v.put("album", album);
        update(id, v);
    }

    public void rename(long id, String name, String uri) {
        ContentValues v = new ContentValues();
        v.put("name", name);
        if (uri != null) v.put("out_uri", uri);
        update(id, v);
    }

    public synchronized void update(long id, ContentValues v) {
        getWritableDatabase().update("downloads", v, "id=?", new String[]{"" + id});
    }

    public void setStatus(long id, int status, String error) {
        ContentValues v = new ContentValues();
        v.put("status", status);
        v.put("error", error);
        if (status == DONE) v.put("finished", System.currentTimeMillis());
        update(id, v);
    }

    public void progress(long id, long done, long total, int segDone, int segTotal) {
        ContentValues v = new ContentValues();
        v.put("done", done);
        v.put("total", total);
        v.put("seg_done", segDone);
        v.put("seg_total", segTotal);
        update(id, v);
    }

    /** Quita de la lista sin tocar los archivos. */
    public synchronized void clearList(boolean includeFailed) {
        String where = includeFailed ? "status IN (" + DONE + "," + FAILED + ")" : "status=" + DONE;
        ContentValues v = new ContentValues();
        v.put("hidden", 1);
        getWritableDatabase().update("downloads", v, where, null);
    }

    public synchronized void hide(long id) {
        ContentValues v = new ContentValues();
        v.put("hidden", 1);
        update(id, v);
    }

    public synchronized void delete(long id) {
        getWritableDatabase().delete("downloads", "id=?", new String[]{"" + id});
    }

    // ---------- Historial ----------

    public static class Page {
        public String url, title;
        public long time;
    }

    public synchronized void addHistory(String url, String title) {
        SQLiteDatabase db = getWritableDatabase();
        db.delete("history", "url=?", new String[]{url});
        ContentValues v = new ContentValues();
        v.put("url", url);
        v.put("title", title);
        v.put("time", System.currentTimeMillis());
        db.insert("history", null, v);
    }

    public synchronized List<Page> history() {
        List<Page> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("history", null, null, null, null, null, "time DESC", "300")) {
            while (c.moveToNext()) {
                Page p = new Page();
                p.url = c.getString(c.getColumnIndexOrThrow("url"));
                p.title = c.getString(c.getColumnIndexOrThrow("title"));
                p.time = c.getLong(c.getColumnIndexOrThrow("time"));
                out.add(p);
            }
        }
        return out;
    }

    /** Borra el historial desde cierto momento (0 = todo). */
    public synchronized void clearHistory(long since) {
        getWritableDatabase().delete("history", "time>=?", new String[]{"" + since});
    }

    // ---------- Favoritos ----------

    public synchronized boolean isFavorite(String url) {
        try (Cursor c = getReadableDatabase().query("favorites", null, "url=?", new String[]{url}, null, null, null)) {
            return c.moveToFirst();
        }
    }

    public synchronized void setFavorite(String url, String title, boolean fav) {
        if (fav) {
            ContentValues v = new ContentValues();
            v.put("url", url);
            v.put("title", title);
            v.put("time", System.currentTimeMillis());
            getWritableDatabase().insertWithOnConflict("favorites", null, v, SQLiteDatabase.CONFLICT_REPLACE);
        } else {
            getWritableDatabase().delete("favorites", "url=?", new String[]{url});
        }
    }

    public synchronized List<Page> favorites() {
        List<Page> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().query("favorites", null, null, null, null, null, "time DESC")) {
            while (c.moveToNext()) {
                Page p = new Page();
                p.url = c.getString(c.getColumnIndexOrThrow("url"));
                p.title = c.getString(c.getColumnIndexOrThrow("title"));
                p.time = c.getLong(c.getColumnIndexOrThrow("time"));
                out.add(p);
            }
        }
        return out;
    }
}
