package com.nasari.navegador;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Favoritos e historial. */
public class SavedActivity extends Activity {

    private Ui ui;
    private LinearLayout content;
    private Button favTab, histTab;
    private boolean showHistory = false;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.get(this);
        showHistory = getIntent().getBooleanExtra("historial", false);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        root.setFitsSystemWindows(true);
        root.addView(ui.topBar(this, "Guardados"));

        LinearLayout tabs = new LinearLayout(this);
        tabs.setBackgroundColor(ui.bar);
        favTab = ui.flatButton(this, "Favoritos", ui.text);
        histTab = ui.flatButton(this, "Historial", ui.text);
        favTab.setOnClickListener(v -> { showHistory = false; render(); });
        histTab.setOnClickListener(v -> { showHistory = true; render(); });
        tabs.addView(favTab, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        tabs.addView(histTab, new LinearLayout.LayoutParams(0, Ui.dp(this, 48), 1f));
        root.addView(tabs);

        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Ui.dp(this, 24));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        ui.applyWindow(this);
        render();
    }

    private void render() {
        favTab.setTextColor(showHistory ? ui.muted : ui.accentText);
        histTab.setTextColor(showHistory ? ui.accentText : ui.muted);
        favTab.setTypeface(null, showHistory ? android.graphics.Typeface.NORMAL : android.graphics.Typeface.BOLD);
        histTab.setTypeface(null, showHistory ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        content.removeAllViews();
        if (showHistory) renderHistory();
        else renderFavorites();
    }

    private void renderFavorites() {
        List<Db.Page> favs = Db.get(this).favorites();
        if (favs.isEmpty()) {
            content.addView(note("Aún no tienes favoritos. En una página, abre el menú ⋮ y toca \"Agregar a favoritos\"."));
            return;
        }
        for (Db.Page p : favs) {
            LinearLayout row = row(p.title, AdBlocker.host(p.url), p.url);
            TextView remove = ui.label(this, "✕", 18, ui.muted);
            remove.setGravity(Gravity.CENTER);
            remove.setContentDescription("Quitar de favoritos");
            remove.setOnClickListener(v -> {
                Db.get(this).setFavorite(p.url, p.title, false);
                render();
            });
            row.addView(remove, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            content.addView(row);
        }
    }

    private void renderHistory() {
        LinearLayout clear = new LinearLayout(this);
        clear.setOrientation(LinearLayout.VERTICAL);
        clear.setBackground(Ui.round(ui.card, Ui.dp(this, 12)));
        clear.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 12));
        TextView t = ui.label(this, "Borrar historial", 15, ui.text);
        t.setTypeface(null, android.graphics.Typeface.BOLD);
        clear.addView(t);
        LinearLayout btns = new LinearLayout(this);
        btns.setPadding(0, Ui.dp(this, 8), 0, Ui.dp(this, 6));
        String[] labels = {"Última hora", "Hoy", "Todo"};
        for (int i = 0; i < labels.length; i++) {
            final int which = i;
            Button b = ui.flatButton(this, labels[i], ui.text);
            b.setBackground(Ui.round(ui.field, Ui.dp(this, 10)));
            b.setOnClickListener(v -> {
                long since = which == 0 ? System.currentTimeMillis() - DateUtils.HOUR_IN_MILLIS
                        : which == 1 ? startOfToday() : 0;
                Db.get(this).clearHistory(since);
                render();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
            lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            btns.addView(b, lp);
        }
        clear.addView(btns);
        clear.addView(ui.label(this, "No borra favoritos ni videos descargados.", 12, ui.muted));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.setMargins(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 4));
        content.addView(clear, clp);

        List<Db.Page> hist = Db.get(this).history();
        if (hist.isEmpty()) {
            content.addView(note("El historial está vacío."));
            return;
        }
        SimpleDateFormat hm = new SimpleDateFormat("HH:mm", Locale.US);
        SimpleDateFormat dm = new SimpleDateFormat("d MMM", new Locale("es", "MX"));
        for (Db.Page p : hist) {
            String when = DateUtils.isToday(p.time) ? hm.format(new Date(p.time)) : dm.format(new Date(p.time));
            LinearLayout row = row(p.title, AdBlocker.host(p.url) + " · " + when, p.url);
            boolean fav = Db.get(this).isFavorite(p.url);
            TextView star = ui.label(this, fav ? "★" : "☆", 20, fav ? ui.accentText : ui.muted);
            star.setGravity(Gravity.CENTER);
            star.setContentDescription("Agregar a favoritos");
            star.setOnClickListener(v -> {
                Db.get(this).setFavorite(p.url, p.title, !Db.get(this).isFavorite(p.url));
                render();
            });
            row.addView(star, new LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)));
            content.addView(row);
        }
    }

    private long startOfToday() {
        java.util.Calendar c = java.util.Calendar.getInstance();
        c.set(java.util.Calendar.HOUR_OF_DAY, 0);
        c.set(java.util.Calendar.MINUTE, 0);
        c.set(java.util.Calendar.SECOND, 0);
        c.set(java.util.Calendar.MILLISECOND, 0);
        return c.getTimeInMillis();
    }

    private TextView note(String s) {
        TextView t = ui.label(this, s, 14, ui.muted);
        t.setPadding(Ui.dp(this, 20), Ui.dp(this, 24), Ui.dp(this, 20), 0);
        return t;
    }

    private LinearLayout row(String title, String sub, final String url) {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 16), Ui.dp(this, 6), Ui.dp(this, 4), Ui.dp(this, 6));
        row.setMinimumHeight(Ui.dp(this, 56));
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        TextView a = ui.label(this, title == null || title.isEmpty() ? url : title, 15, ui.text);
        a.setSingleLine(true);
        a.setEllipsize(android.text.TextUtils.TruncateAt.END);
        TextView b = ui.label(this, sub == null ? "" : sub, 12, ui.muted);
        b.setSingleLine(true);
        col.addView(a);
        col.addView(b);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setOnClickListener(v -> {
            startActivity(new Intent(this, MainActivity.class).setAction(Intent.ACTION_VIEW).setData(Uri.parse(url))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
            finish();
        });
        return row;
    }
}
