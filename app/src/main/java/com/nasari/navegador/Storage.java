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

/** Dónde se guardan los videos: carpeta elegida por el usuario o Descargas/NavegadorVideos. */
public final class Storage {

    public static final String DEFAULT_SUBFOLDER = "NavegadorVideos";

    public static String folderLabel(Context ctx) {
        String name = Prefs.get(ctx).getString(Prefs.FOLDER_NAME, null);
        String tree = Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null);
        if (tree != null && name != null) return name;
        return "Descargas › " + DEFAULT_SUBFOLDER;
    }

    /** Copia el archivo terminado a su carpeta final y devuelve su Uri. */
    public static Uri publish(Context ctx, File src, String displayName, String mime) throws Exception {
        ContentResolver r = ctx.getContentResolver();
        String tree = Prefs.get(ctx).getString(Prefs.FOLDER_TREE, null);
        Uri dest = null;
        if (tree != null) {
            try {
                Uri treeUri = Uri.parse(tree);
                Uri parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, DocumentsContract.getTreeDocumentId(treeUri));
                dest = DocumentsContract.createDocument(r, parent, mime, displayName);
            } catch (Exception e) {
                dest = null; // permiso perdido: usar la carpeta predeterminada
            }
        }
        boolean mediaStore = false;
        if (dest == null) {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.Downloads.DISPLAY_NAME, displayName);
            cv.put(MediaStore.Downloads.MIME_TYPE, mime);
            cv.put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + DEFAULT_SUBFOLDER);
            cv.put(MediaStore.Downloads.IS_PENDING, 1);
            dest = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            mediaStore = true;
        }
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
