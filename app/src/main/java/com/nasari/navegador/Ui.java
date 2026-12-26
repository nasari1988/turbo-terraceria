package com.nasari.navegador;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsetsController;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Colores del tema y utilidades para construir la interfaz en código. */
public final class Ui {

    public static final String[] THEME_KEYS = {"azul", "menta", "sistema", "arena", "claro", "cielo", "gris", "oscuro"};
    public static final String[] THEME_NAMES = {"Azul sereno", "Verde menta", "Azul de día, oscuro de noche", "Arena", "Claro", "Cielo", "Gris suave", "Oscuro"};

    public final boolean dark;
    public final int bg, bar, field, card, text, muted, accent, accentText, onAccent, divider;

    private Ui(boolean dark, String bg, String bar, String field, String card, String text, String muted,
               String accent, String accentText, String onAccent, String divider) {
        this.dark = dark;
        this.bg = Color.parseColor(bg);
        this.bar = Color.parseColor(bar);
        this.field = Color.parseColor(field);
        this.card = Color.parseColor(card);
        this.text = Color.parseColor(text);
        this.muted = Color.parseColor(muted);
        this.accent = Color.parseColor(accent);
        this.accentText = Color.parseColor(accentText);
        this.onAccent = Color.parseColor(onAccent);
        this.divider = Color.parseColor(divider);
    }

    public static Ui get(Context ctx) {
        SharedPreferences p = Prefs.get(ctx);
        String key = p.getString(Prefs.THEME, "azul");
        if ("sistema".equals(key)) {
            int mode = ctx.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
            key = mode == Configuration.UI_MODE_NIGHT_YES ? "oscuro" : "azul";
        }
        switch (key) {
            case "azul":
                return new Ui(false, "#F3F6FB", "#FFFFFF", "#E4EBF7", "#FFFFFF", "#111827", "#556070", "#1D4ED8", "#1D4ED8", "#FFFFFF", "#DCE3EE");
            case "menta":
                return new Ui(false, "#F5F8F6", "#FFFFFF", "#E3F0EA", "#FFFFFF", "#12201A", "#53645C", "#0F7A5A", "#0D6E51", "#FFFFFF", "#DCE7E1");
            case "arena":
                return new Ui(false, "#F5EFE6", "#FBF6EE", "#EBE2D4", "#FFFBF5", "#2B2118", "#6B5B4A", "#B4531A", "#9A4515", "#FFFFFF", "#E3D8C8");
            case "claro":
                return new Ui(false, "#F6F7F9", "#FFFFFF", "#ECEFF3", "#FFFFFF", "#1A2230", "#5A6575", "#C2410C", "#C2410C", "#FFFFFF", "#DDE2E8");
            case "cielo":
                return new Ui(false, "#EAF2FB", "#FFFFFF", "#DCE8F6", "#FFFFFF", "#13243A", "#4A5E78", "#1D5FD1", "#1D5FD1", "#FFFFFF", "#CFDDEE");
            case "gris":
                return new Ui(true, "#2E343D", "#3A424D", "#454E5A", "#3A424D", "#F1F4F7", "#C3CCD6", "#FF8A57", "#FF8A57", "#1A1F26", "#4A535F");
            case "oscuro":
                return new Ui(true, "#121821", "#1E2A3A", "#2A3A50", "#1E2A3A", "#E8EDF3", "#9FB0C3", "#FF6B2C", "#FF8A57", "#121821", "#2A3A50");
            default:
                return new Ui(false, "#F3F6FB", "#FFFFFF", "#E4EBF7", "#FFFFFF", "#111827", "#556070", "#1D4ED8", "#1D4ED8", "#FFFFFF", "#DCE3EE");
        }
    }

    /** Pinta barras del sistema según el tema. Llamar después de setContentView. */
    public void applyWindow(Activity a) {
        a.getWindow().getDecorView().setBackgroundColor(bar);
        WindowInsetsController c = a.getWindow().getInsetsController();
        if (c != null) {
            int flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            c.setSystemBarsAppearance(dark ? 0 : flags, flags);
        }
    }

    public AlertDialog.Builder dialog(Context ctx) {
        return new AlertDialog.Builder(ctx, dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    /** Contexto con el estilo de diálogo correcto para crear vistas dentro de un diálogo. */
    public Context dialogContext(Context ctx) {
        return new android.view.ContextThemeWrapper(ctx, dark
                ? android.R.style.Theme_DeviceDefault_Dialog_Alert
                : android.R.style.Theme_DeviceDefault_Light_Dialog_Alert);
    }

    /**
     * Hoja que sube desde abajo, con esquinas redondeadas y una manija.
     * Devuelve el diálogo ya armado; el contenido va en {@code content}.
     */
    public android.app.Dialog sheet(Context ctx, String title, View content) {
        android.app.Dialog d = new android.app.Dialog(ctx, dark
                ? android.R.style.Theme_DeviceDefault_Dialog_NoActionBar
                : android.R.style.Theme_DeviceDefault_Light_Dialog_NoActionBar);
        LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(bg);
        float r = dp(ctx, 24);
        g.setCornerRadii(new float[]{r, r, r, r, 0, 0, 0, 0});
        box.setBackground(g);
        box.setPadding(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 16));
        View handle = new View(ctx);
        handle.setBackground(round(divider, dp(ctx, 3)));
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(dp(ctx, 40), dp(ctx, 5));
        hlp.gravity = Gravity.CENTER_HORIZONTAL;
        hlp.bottomMargin = dp(ctx, 10);
        box.addView(handle, hlp);
        if (title != null) {
            TextView t = label(ctx, title, 19, text);
            t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
            t.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 10));
            box.addView(t);
        }
        box.addView(content, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));
        d.setContentView(box);
        android.view.Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
            w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            w.setGravity(Gravity.BOTTOM);
            w.getAttributes().windowAnimations = android.R.style.Animation_InputMethod;
        }
        return d;
    }

    /** Fija la altura máxima de una hoja (fracción de la pantalla). */
    public static void sheetHeight(android.app.Dialog d, Context ctx, float fraction) {
        android.view.Window w = d.getWindow();
        if (w != null) w.setLayout(LinearLayout.LayoutParams.MATCH_PARENT,
                (int) (ctx.getResources().getDisplayMetrics().heightPixels * fraction));
    }

    public static int dp(Context ctx, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, ctx.getResources().getDisplayMetrics());
    }

    public static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(radiusPx);
        return g;
    }

    public Button flatButton(Context ctx, String label, int color) {
        Button b = new Button(ctx);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(14);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPadding(dp(ctx, 10), 0, dp(ctx, 10), 0);
        b.setTextColor(color);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setStateListAnimator(null);
        return b;
    }

    public Button accentButton(Context ctx, String label) {
        Button b = flatButton(ctx, label, onAccent);
        b.setBackground(round(accent, dp(ctx, 12)));
        b.setTypeface(b.getTypeface(), android.graphics.Typeface.BOLD);
        return b;
    }

    /** Barra superior con botón atrás y título. */
    public LinearLayout topBar(final Activity a, String title) {
        LinearLayout bar = new LinearLayout(a);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackgroundColor(this.bar);
        bar.setPadding(dp(a, 4), dp(a, 6), dp(a, 8), dp(a, 6));
        Button back = flatButton(a, "‹", text);
        back.setTextSize(24);
        back.setContentDescription("Volver");
        back.setOnClickListener(v -> a.finish());
        bar.addView(back, new LinearLayout.LayoutParams(dp(a, 48), dp(a, 48)));
        TextView t = new TextView(a);
        t.setText(title);
        t.setTextColor(text);
        t.setTextSize(18);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        bar.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));
        return bar;
    }

    public TextView label(Context ctx, String s, float size, int color) {
        TextView t = new TextView(ctx);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(color);
        return t;
    }

    public TextView sectionTitle(Context ctx, String s) {
        TextView t = label(ctx, s, 13, accentText);
        t.setTypeface(t.getTypeface(), android.graphics.Typeface.BOLD);
        t.setPadding(dp(ctx, 18), dp(ctx, 20), dp(ctx, 18), dp(ctx, 8));
        return t;
    }

    public static void gone(View v, boolean gone) {
        v.setVisibility(gone ? View.GONE : View.VISIBLE);
    }

    public static String size(long bytes) {
        if (bytes <= 0) return "";
        if (bytes < 1024 * 1024) return (bytes / 1024) + " KB";
        if (bytes < 1024L * 1024 * 1024) return String.format(java.util.Locale.US, "%.1f MB", bytes / 1048576.0);
        return String.format(java.util.Locale.US, "%.2f GB", bytes / 1073741824.0);
    }
}
