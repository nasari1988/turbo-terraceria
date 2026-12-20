package com.nasari.navegador;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

/** Ajustes guardados de la app. */
public final class Prefs {
    public static final String THEME = "tema";
    public static final String AD_LEVEL = "nivel_bloqueo"; // 0 apagado, 1 estándar, 2 agresivo
    public static final String BLOCK_POPUPS = "bloquear_emergentes";
    public static final String BLOCK_REDIRECTS = "bloquear_redirecciones";
    public static final String HIDE_BOXES = "ocultar_cajas";
    public static final String ALLOW_SITES = "sitios_permitidos";
    public static final String FOLDER_TREE = "carpeta_arbol";
    public static final String FOLDER_NAME = "carpeta_nombre";
    public static final String WIFI_ONLY = "solo_wifi";
    public static final String CONVERT_MP4 = "convertir_mp4";
    public static final String LOCK = "candado";
    public static final String DESKTOP = "escritorio";

    public static SharedPreferences get(Context ctx) {
        return ctx.getApplicationContext().getSharedPreferences("ajustes", Context.MODE_PRIVATE);
    }

    public static int adLevel(Context ctx) {
        return get(ctx).getInt(AD_LEVEL, 1);
    }

    public static boolean bool(Context ctx, String key, boolean def) {
        return get(ctx).getBoolean(key, def);
    }

    public static Set<String> allowSites(Context ctx) {
        return new HashSet<>(get(ctx).getStringSet(ALLOW_SITES, new HashSet<>()));
    }

    public static void setAllowSites(Context ctx, Set<String> s) {
        get(ctx).edit().putStringSet(ALLOW_SITES, new HashSet<>(s)).apply();
    }
}
