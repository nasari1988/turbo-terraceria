package com.nasari.navegador;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.provider.DocumentsContract;
import android.provider.MediaStore;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.io.OutputStream;

/** Dónde se guardan los videos: carpeta elegida por el usuario o Descargas/NavNas. */
public final class Storage {

    public static final String DEFAULT_SUBFOLDER = "NavNas";
    /** Carpeta elegida "Descargas › NavNas" (sin importar lo que diga Ajustes). */
    public static final String MEDIASTORE = "mediastore";

    /** Nombre legible de una carpeta elegida con el selector de Android. */
    public static String treeName(Uri tree) {
        try {
            String id = DocumentsContract.getTreeDocumentId(tree);
            int colon = id.indexOf(':');
            if (colon < 0) return id;
            String vol = id.substring(0, colon);
            String path = id.substring(colon + 1);
            return ("primary".equals(vol) ? "Almacenamiento interno" : "Tarjeta SD") + (path.isEmpty() ? "" : " › " + path.replace("/", " › "));
        } catch (Exception e) {
            return "Carpeta elegida";
        }
    }

    /** Nombre de la carpeta para numerar archivos (p. ej. "futbol"). */
    public static String folderBaseName(Context ctx, String folder) {
        String tree = folder == null ? Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null)
                : (MEDIASTORE.equals(folder) ? null : folder);
        if (tree == null) return DEFAULT_SUBFOLDER;
        try {
            Uri treeUri = Uri.parse(tree);
            Uri doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
            try (android.database.Cursor c = ctx.getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null)) {
                if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
            }
        } catch (Exception ignored) {
        }
        String n = treeName(Uri.parse(tree));
        int i = n.lastIndexOf('›');
        return (i >= 0 ? n.substring(i + 1) : n).trim();
    }

    /** Siguiente nombre numerado de la carpeta: futbol_0001, futbol_0002… (un contador por carpeta). */
    public static synchronized String nextSequentialBase(Context ctx, String folder) {
        String key = folder == null ? String.valueOf(Prefs.get(ctx).getString(Prefs.FOLDER_TREE, MEDIASTORE)) : folder;
        String base = safeName(folderBaseName(ctx, folder)).replace(' ', '_');
        int n = Prefs.get(ctx).getInt("contador:" + key, 0) + 1;
        Prefs.get(ctx).edit().putInt("contador:" + key, n).commit();
        return base + "_" + String.format(java.util.Locale.US, "%04d", n);
    }

    /** Carpetas usadas antes, más recientes primero: {uri, nombre}. */
    public static java.util.List<String[]> recentFolders(Context ctx) {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        try {
            org.json.JSONArray a = new org.json.JSONArray(Prefs.get(ctx).getString("carpetas_recientes", "[]"));
            java.util.Set<String> granted = new java.util.HashSet<>();
            for (android.content.UriPermission p : ctx.getContentResolver().getPersistedUriPermissions())
                if (p.isWritePermission()) granted.add(p.getUri().toString());
            for (int i = 0; i < a.length(); i++) {
                org.json.JSONArray e = a.getJSONArray(i);
                if (granted.contains(e.getString(0))) out.add(new String[]{e.getString(0), e.getString(1)});
            }
        } catch (Exception ignored) {
        }
        String cur = Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null);
        if (cur != null) {
            boolean has = false;
            for (String[] r : out) if (r[0].equals(cur)) has = true;
            if (!has) out.add(0, new String[]{cur, Prefs.get(ctx).getString(Prefs.FOLDER_NAME, treeName(Uri.parse(cur)))});
        }
        return out;
    }

    public static void addRecent(Context ctx, String uri, String name) {
        try {
            org.json.JSONArray old = new org.json.JSONArray(Prefs.get(ctx).getString("carpetas_recientes", "[]"));
            org.json.JSONArray a = new org.json.JSONArray();
            a.put(new org.json.JSONArray().put(uri).put(name));
            for (int i = 0; i < old.length() && a.length() < 6; i++) {
                org.json.JSONArray e = old.getJSONArray(i);
                if (!e.getString(0).equals(uri)) a.put(e);
            }
            Prefs.get(ctx).edit().putString("carpetas_recientes", a.toString()).apply();
        } catch (Exception ignored) {
        }
    }

    public static String folderLabel(Context ctx) {
        String name = Prefs.get(ctx).getString(Prefs.FOLDER_NAME, null);
        String tree = Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null);
        if (tree != null && name != null) return name;
        return "Descargas › " + DEFAULT_SUBFOLDER;
    }

    /** Copia el archivo terminado a su carpeta final y devuelve su Uri. */
    public static Uri publish(Context ctx, File src, String displayName, String mime) throws Exception {
        return publish(ctx, src, displayName, mime, null);
    }

    /** folder: null = la de Ajustes; MEDIASTORE = Descargas › NavNas; otra = carpeta elegida. */
    public static Uri publish(Context ctx, File src, String displayName, String mime, String folder) throws Exception {
        ContentResolver r = ctx.getContentResolver();
        String tree = folder == null ? Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null)
                : (MEDIASTORE.equals(folder) ? null : folder);
        // Nombres a probar: el normal (acortado), luego con fecha y hora, y al final uno genérico.
        String ext = "";
        String base = displayName;
        int dot = displayName.lastIndexOf('.');
        if (dot > 0 && displayName.length() - dot <= 6) {
            ext = displayName.substring(dot);
            base = displayName.substring(0, dot);
        }
        base = base.trim();
        if (base.length() > 80) base = base.substring(0, 80).trim();
        if (base.isEmpty()) base = "video";
        String stamp = new java.text.SimpleDateFormat("yyyyMMdd_HHmmss", java.util.Locale.US).format(new java.util.Date());
        String[] names = {base + ext, base + " " + stamp + ext,
                "NavNas " + stamp + "_" + (int) (Math.random() * 1000) + ext};

        Uri dest = null;
        boolean mediaStore = false;
        Exception last = null;
        for (String name : names) {
            if (tree != null) {
                try {
                    Uri treeUri = Uri.parse(tree);
                    Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
                    dest = DocumentsContract.createDocument(r, parent, mime, name);
                } catch (Exception e) {
                    last = e;
                    dest = null;
                }
            }
            if (dest == null) {
                try {
                    ContentValues cv = new ContentValues();
                    cv.put(MediaStore.Downloads.DISPLAY_NAME, name);
                    cv.put(MediaStore.Downloads.MIME_TYPE, mime);
                    cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_SUBFOLDER);
                    cv.put(MediaStore.Downloads.IS_PENDING, 1);
                    dest = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
                    mediaStore = dest != null;
                } catch (Exception e) {
                    last = e;
                    dest = null;
                }
            }
            if (dest != null) break;
        }
        if (dest == null && last != null) throw new Exception("No pude crear el archivo: " + last.getMessage());
        if (dest == null) throw new Exception("No pude crear el archivo en la carpeta de descargas");
        try (InputStream in = new FileInputStream(src); OutputStream out = r.openOutputStream(dest, "w")) {
            if (out == null) throw new Exception("No pude escribir en la carpeta");
            byte[] buf = new byte[256 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        } catch (Exception e) {
            try { delete(ctx, dest.toString()); } catch (Exception ignored) {}
            throw e;
        }
        if (mediaStore) {
            ContentValues done = new ContentValues();
            done.put(MediaStore.Downloads.IS_PENDING, 0);
            r.update(dest, done, null, null);
        }
        return dest;
    }

    public static boolean delete(Context ctx, String uri) {
        if (uri == null) return false;
        Uri u = Uri.parse(uri);
        try {
            if (DocumentsContract.isDocumentUri(ctx, u)) return DocumentsContract.deleteDocument(ctx.getContentResolver(), u);
            return ctx.getContentResolver().delete(u, null, null) > 0;
        } catch (Exception e) {
            return false;
        }
    }

    public static File partialDir(Context ctx) {
        File d = new File(ctx.getExternalFilesDir(null), "parciales");
        if (!d.exists()) d.mkdirs();
        return d;
    }

    public static String safeName(String name) {
        String s = name == null ? "" : name.replaceAll("[\\\\/:*?\"<>|]", "_").trim();
        if (s.isEmpty()) s = "video";
        if (s.length() > 120) s = s.substring(0, 120);
        return s;
    }
}
