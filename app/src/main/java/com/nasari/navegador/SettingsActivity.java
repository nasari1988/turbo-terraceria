package com.nasari.navegador;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/** Ajustes: tema, carpeta, Wi-Fi, conversión, bloqueo de anuncios y candado. */
public class SettingsActivity extends Activity {

    private static final int REQ_FOLDER = 7;
    private Ui ui;
    private SharedPreferences prefs;
    private LinearLayout content;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.get(this);
        prefs = Prefs.get(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        root.setFitsSystemWindows(true);
        root.addView(ui.topBar(this, "Ajustes"));
        ScrollView scroll = new ScrollView(this);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(0, 0, 0, Ui.dp(this, 32));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        ui.applyWindow(this);
        render();
    }

    private void render() {
        content.removeAllViews();

        content.addView(ui.sectionTitle(this, "Apariencia"));
        LinearLayout look = card();
        String themeKey = prefs.getString(Prefs.THEME, "azul");
        int ti = 0;
        for (int i = 0; i < Ui.THEME_KEYS.length; i++) if (Ui.THEME_KEYS[i].equals(themeKey)) ti = i;
        look.addView(actionRow("Tema", Ui.THEME_NAMES[ti], "Cambiar", () -> ui.dialog(this).setTitle("Tema")
                .setItems(Ui.THEME_NAMES, (d, w) -> {
                    prefs.edit().putString(Prefs.THEME, Ui.THEME_KEYS[w]).apply();
                    recreate();
                }).show()));
        look.addView(switchRow("Modo escritorio al abrir", "Muestra las páginas como en computadora", Prefs.DESKTOP, false));
        content.addView(look);

        content.addView(ui.sectionTitle(this, "Descargas"));
        LinearLayout dl = card();
        dl.addView(actionRow("Carpeta de descargas", Storage.folderLabel(this), "Cambiar", this::chooseFolder));
        if (prefs.getString(Prefs.FOLDER_TREE, null) != null) {
            dl.addView(actionRow("Volver a la carpeta normal", "Descargas › " + Storage.DEFAULT_SUBFOLDER, "Usar", () -> {
                prefs.edit().remove(Prefs.FOLDER_TREE).remove(Prefs.FOLDER_NAME).apply();
                render();
            }));
        }
        dl.addView(switchRow("Descargar solo con Wi‑Fi", "Con datos móviles las descargas esperan en pausa", Prefs.WIFI_ONLY, false));
        dl.addView(switchRow("Convertir a MP4", "Para que se abran en cualquier galería", Prefs.CONVERT_MP4, true));
        content.addView(dl);
        TextView resume = ui.label(this, "Si se corta el internet, las descargas se reanudan solas donde se quedaron.", 12, ui.muted);
        resume.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), 0);
        content.addView(resume);

        content.addView(ui.sectionTitle(this, "Cómo descargar"));
        LinearLayout sim = new LinearLayout(this);
        sim.setBackground(Ui.round(ui.card, Ui.dp(this, 12)));
        sim.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        int curSim = prefs.getInt("simultaneas", 1);
        for (int i = 1; i <= 3; i++) {
            final int n = i;
            Button b = ui.flatButton(this, i == 1 ? "1 a la vez" : i + " a la vez", i == curSim ? ui.onAccent : ui.muted);
            if (i == curSim) b.setBackground(Ui.round(ui.accent, Ui.dp(this, 9)));
            b.setOnClickListener(v -> {
                prefs.edit().putInt("simultaneas", n).apply();
                DownloadService.kick(this);
                render();
            });
            sim.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f));
        }
        content.addView(sim, margins());
        TextView simNote = ui.label(this, "Más a la vez termina antes en conjunto, pero cada una va más lenta.", 12, ui.muted);
        simNote.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 10));
        content.addView(simNote);
        LinearLayout sched = card();
        int from = prefs.getInt("noche_desde", 23), to = prefs.getInt("noche_hasta", 7);
        sched.addView(switchRow("Descargar solo en un horario", "De " + from + ":00 a " + to + ":00 (por ejemplo, de noche)", "solo_noche", false));
        sched.addView(actionRow("Horario", "De " + from + ":00 a " + to + ":00", "Cambiar", this::pickHours));
        sched.addView(switchRow("Descargar solo mientras carga", "Espera a que conectes el cargador", "solo_cargando", false));
        content.addView(sched);

        content.addView(ui.sectionTitle(this, "Reproductor y extras"));
        LinearLayout extras = card();
        extras.addView(switchRow("Seguir sonando en segundo plano", "Con la pantalla apagada o en otra app, con controles en la notificación", "segundo_plano", true));
        extras.addView(switchRow("Ofrecer enlaces copiados", "Al copiar un enlace en otra app, NavNas te ofrece abrirlo o descargarlo", "portapapeles", true));
        extras.addView(switchRow("Avisarme de versiones nuevas", "Revisa GitHub dos veces al día", "buscar_actualizaciones", true));
        extras.addView(actionRow("Versión instalada", "NavNas " + UpdateChecker.currentRun(), "Buscar", () -> UpdateChecker.check(this, true)));
        content.addView(extras);

        content.addView(ui.sectionTitle(this, "Bloqueo de anuncios"));
        LinearLayout seg = new LinearLayout(this);
        seg.setBackground(Ui.round(ui.card, Ui.dp(this, 12)));
        seg.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4));
        String[] levels = {"Apagado", "Estándar", "Agresivo"};
        int level = Prefs.adLevel(this);
        for (int i = 0; i < levels.length; i++) {
            final int lv = i;
            Button b = ui.flatButton(this, levels[i], i == level ? ui.onAccent : ui.muted);
            if (i == level) b.setBackground(Ui.round(ui.accent, Ui.dp(this, 9)));
            b.setOnClickListener(v -> {
                prefs.edit().putInt(Prefs.AD_LEVEL, lv).apply();
                if (lv == 2) {
                    AdBlocker.loadAggressive(this);
                    prefs.edit().putBoolean(Prefs.HIDE_BOXES, true).putBoolean(Prefs.BLOCK_REDIRECTS, true).apply();
                }
                render();
            });
            seg.addView(b, new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f));
        }
        content.addView(seg, margins());
        TextView expl = ui.label(this, level == 2
                ? "Agresivo usa 4 listas de bloqueo, oculta los huecos de anuncios y frena redirecciones. Algunas páginas pueden fallar."
                : level == 1 ? "Estándar bloquea los anuncios y rastreadores más comunes." : "Sin bloqueo: verás todos los anuncios.", 12, ui.muted);
        expl.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), Ui.dp(this, 10));
        content.addView(expl);
        LinearLayout ads = card();
        ads.addView(switchRow("Bloquear ventanas emergentes", null, Prefs.BLOCK_POPUPS, true));
        ads.addView(switchRow("Frenar redirecciones a otras páginas", "Si una página te manda a otra sola", Prefs.BLOCK_REDIRECTS, false));
        ads.addView(switchRow("Ocultar cajas y banners vacíos", null, Prefs.HIDE_BOXES, false));
        Set<String> allow = Prefs.allowSites(this);
        ads.addView(actionRow("Sitios sin bloqueo", allow.isEmpty() ? "Ninguno" : allow.size() + " sitio(s)", "Ver", this::editAllow));
        content.addView(ads);
        TextView count = ui.label(this, "Dominios en las listas: " + String.format(java.util.Locale.US, "%,d", AdBlocker.count(level)), 12, ui.muted);
        count.setPadding(Ui.dp(this, 18), Ui.dp(this, 8), Ui.dp(this, 18), 0);
        content.addView(count);

        content.addView(ui.sectionTitle(this, "Privacidad"));
        LinearLayout sec = card();
        Switch lock = new Switch(this);
        LinearLayout lockRow = switchRowView("Candado con huella", "Protege Descargas y Mis videos", lock);
        lock.setChecked(Prefs.bool(this, Prefs.LOCK, false));
        lock.setOnCheckedChangeListener((b, on) -> Lock.authenticate(this, on ? "Activar candado" : "Quitar candado",
                "Confirma con tu huella o PIN", () -> prefs.edit().putBoolean(Prefs.LOCK, on).apply(),
                () -> {
                    lock.setOnCheckedChangeListener(null);
                    render();
                }));
        sec.addView(lockRow);
        content.addView(sec);
    }

    private LinearLayout.LayoutParams margins() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), 0);
        return lp;
    }

    private LinearLayout card() {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        c.setBackground(Ui.round(ui.card, Ui.dp(this, 12)));
        c.setLayoutParams(margins());
        return c;
    }

    private LinearLayout textCol(String title, String sub) {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(ui.label(this, title, 15, ui.text));
        if (sub != null) col.addView(ui.label(this, sub, 12, ui.muted));
        return col;
    }

    private LinearLayout baseRow() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 10), Ui.dp(this, 10));
        row.setMinimumHeight(Ui.dp(this, 56));
        return row;
    }

    private LinearLayout actionRow(String title, String sub, String action, Runnable onClick) {
        LinearLayout row = baseRow();
        row.addView(textCol(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button b = ui.flatButton(this, action, ui.text);
        b.setBackground(Ui.round(ui.field, Ui.dp(this, 10)));
        b.setOnClickListener(v -> onClick.run());
        row.addView(b, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 44)));
        return row;
    }

    private LinearLayout switchRowView(String title, String sub, Switch sw) {
        LinearLayout row = baseRow();
        row.addView(textCol(title, sub), new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        int[][] states = {{android.R.attr.state_checked}, {}};
        sw.setThumbTintList(new ColorStateList(states, new int[]{ui.accent, ui.dark ? 0xFFC9D3DE : 0xFFFFFFFF}));
        sw.setTrackTintList(new ColorStateList(states, new int[]{(ui.accent & 0x00FFFFFF) | 0x88000000, ui.divider}));
        sw.setMinimumHeight(Ui.dp(this, 48));
        row.addView(sw);
        return row;
    }

    private LinearLayout switchRow(String title, String sub, final String key, boolean def) {
        Switch sw = new Switch(this);
        LinearLayout row = switchRowView(title, sub, sw);
        sw.setChecked(prefs.getBoolean(key, def));
        sw.setOnCheckedChangeListener((b, on) -> {
            prefs.edit().putBoolean(key, on).apply();
            if (Prefs.WIFI_ONLY.equals(key) || "solo_noche".equals(key) || "solo_cargando".equals(key)) DownloadService.kick(this);
        });
        row.setOnClickListener(v -> sw.toggle());
        return row;
    }

    private void pickHours() {
        final String[] hours = new String[24];
        for (int i = 0; i < 24; i++) hours[i] = i + ":00";
        ui.dialog(this).setTitle("Desde qué hora").setItems(hours, (d, from) ->
                ui.dialog(this).setTitle("Hasta qué hora").setItems(hours, (d2, to) -> {
                    prefs.edit().putInt("noche_desde", from).putInt("noche_hasta", to).apply();
                    DownloadService.kick(this);
                    render();
                }).show()).show();
    }

    private void chooseFolder() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
        try {
            startActivityForResult(i, REQ_FOLDER);
        } catch (Exception e) {
            Toast.makeText(this, "Tu teléfono no permite elegir carpeta", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_FOLDER || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo usar esa carpeta", Toast.LENGTH_LONG).show();
            return;
        }
        String id = DocumentsContract.getTreeDocumentId(tree);
        String name = id;
        int colon = id.indexOf(':');
        if (colon >= 0) {
            String vol = id.substring(0, colon);
            String path = id.substring(colon + 1);
            name = ("primary".equals(vol) ? "Almacenamiento interno" : "Tarjeta SD") + (path.isEmpty() ? "" : " › " + path.replace("/", " › "));
        }
        prefs.edit().putString(Prefs.FOLDER_TREE, tree.toString()).putString(Prefs.FOLDER_NAME, name).apply();
        render();
    }

    private void editAllow() {
        final List<String> sites = new ArrayList<>(Prefs.allowSites(this));
        if (sites.isEmpty()) {
            ui.dialog(this).setTitle("Sitios sin bloqueo")
                    .setMessage("No hay ninguno. Si una página no carga bien, abre el menú ⋮ en esa página y toca \"Desactivar bloqueo en este sitio\".")
                    .setPositiveButton("OK", null).show();
            return;
        }
        final boolean[] checked = new boolean[sites.size()];
        for (int i = 0; i < checked.length; i++) checked[i] = true;
        ui.dialog(this).setTitle("Sitios sin bloqueo")
                .setMultiChoiceItems(sites.toArray(new String[0]), checked, (d, w, on) -> checked[w] = on)
                .setPositiveButton("Guardar", (d, w) -> {
                    Set<String> keep = new java.util.HashSet<>();
                    for (int i = 0; i < checked.length; i++) if (checked[i]) keep.add(sites.get(i));
                    Prefs.setAllowSites(this, keep);
                    render();
                })
                .setNegativeButton("Cancelar", null).show();
    }
}
