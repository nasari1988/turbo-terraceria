package com.nasari.navegador;

import android.app.Activity;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Biblioteca: tus videos descargados con álbumes, búsqueda, orden y renombrar. */
public class LibraryActivity extends Activity {

    private Ui ui;
    private LinearLayout list, chips;
    private EditText search;
    private String album = null; // null = todos
    private int sort = 0;        // 0 recientes, 1 nombre, 2 tamaño
    private Button sortBtn;
    private static final String[] SORTS = {"Más recientes", "Nombre", "Tamaño"};

    private int dp(float v) {
        return Ui.dp(this, v);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.get(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        root.setFitsSystemWindows(true);
        LinearLayout bar = ui.topBar(this, "Biblioteca");
        sortBtn = ui.flatButton(this, SORTS[sort], ui.accentText);
        sortBtn.setOnClickListener(v -> {
            sort = (sort + 1) % SORTS.length;
            sortBtn.setText(SORTS[sort]);
            render();
        });
        bar.addView(sortBtn, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(48)));
        root.addView(bar);

        search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Buscar en tus videos");
        search.setHintTextColor(ui.muted);
        search.setTextColor(ui.text);
        search.setBackground(Ui.round(ui.card, dp(22)));
        search.setPadding(dp(18), dp(10), dp(18), dp(10));
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int a, int b, int c) { }
            public void onTextChanged(CharSequence s, int a, int b, int c) { }
            public void afterTextChanged(Editable e) { render(); }
        });
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.setMargins(dp(16), dp(10), dp(16), dp(6));
        root.addView(search, slp);

        HorizontalScrollView hs = new HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        chips = new LinearLayout(this);
        chips.setPadding(dp(12), dp(4), dp(12), dp(8));
        hs.addView(chips);
        root.addView(hs);

        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(12), 0, dp(12), dp(24));
        scroll.addView(list);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        ui.applyWindow(this);
        root.setVisibility(View.INVISIBLE);
        Lock.require(this, () -> {
            root.setVisibility(View.VISIBLE);
            render();
        });
    }

    private TextView chip(String text, boolean on, View.OnClickListener l) {
        TextView c = ui.label(this, text, 13, on ? ui.onAccent : ui.text);
        c.setGravity(Gravity.CENTER);
        c.setPadding(dp(14), 0, dp(14), 0);
        c.setBackground(Ui.round(on ? ui.accent : ui.field, dp(16)));
        c.setOnClickListener(l);
        return c;
    }

    private void render() {
        chips.removeAllViews();
        List<String> albums = Db.get(this).albums();
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
        clp.rightMargin = dp(8);
        chips.addView(chip("Todos", album == null, v -> { album = null; render(); }), clp);
        for (String a : albums) {
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(36));
            lp.rightMargin = dp(8);
            chips.addView(chip(a, a.equals(album), v -> { album = a; render(); }), lp);
        }

        String q = search.getText().toString().trim().toLowerCase(Locale.ROOT);
        List<Db.Item> items = new ArrayList<>();
        for (Db.Item it : Db.get(this).completed()) {
            if (it.mime != null && it.mime.startsWith("image/")) continue;
            if (album != null && !album.equals(it.album)) continue;
            if (!q.isEmpty() && (it.name == null || !it.name.toLowerCase(Locale.ROOT).contains(q))) continue;
            items.add(it);
        }
        if (sort == 1) items.sort((a, b) -> String.valueOf(a.name).compareToIgnoreCase(String.valueOf(b.name)));
        else if (sort == 2) items.sort((a, b) -> Long.compare(b.total, a.total));

        list.removeAllViews();
        if (items.isEmpty()) {
            TextView e = ui.label(this, q.isEmpty() ? "Todavía no hay videos aquí." : "No hay videos con ese nombre.", 15, ui.muted);
            e.setPadding(dp(8), dp(24), dp(8), 0);
            list.addView(e);
            return;
        }
        for (Db.Item it : items) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(10), dp(10), dp(4), dp(10));
            row.setBackground(Ui.round(ui.card, dp(16)));
            boolean isAudio = it.mime != null && it.mime.startsWith("audio/");
            FrameLayout f = new FrameLayout(this);
            f.setBackground(Ui.round(ui.field, dp(10)));
            f.setClipToOutline(true);
            TextView icon = ui.label(this, isAudio ? "♪" : "▶", 16, ui.accentText);
            icon.setGravity(Gravity.CENTER);
            f.addView(icon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (!isAudio) {
                android.widget.ImageView img = new android.widget.ImageView(this);
                img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                f.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                Preview.thumbOf(this, it.outUri, img);
            }
            row.addView(f, new LinearLayout.LayoutParams(dp(112), dp(64)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(12), 0, dp(4), 0);
            TextView name = ui.label(this, it.name, 15, ui.text);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            long p = Prefs.get(this).getLong("pos:" + it.outUri, 0);
            String meta = Ui.size(it.total) + (it.album != null && !it.album.isEmpty() ? " · " + it.album : "")
                    + (p > 5000 ? " · quedaste en " + Preview.duration(p) : "");
            col.addView(ui.label(this, meta, 12, ui.muted));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView more = ui.label(this, "⋮", 22, ui.muted);
            more.setGravity(Gravity.CENTER);
            more.setContentDescription("Opciones");
            more.setOnClickListener(v -> options(it));
            row.addView(more, new LinearLayout.LayoutParams(dp(44), dp(48)));
            row.setOnClickListener(v -> startActivity(new Intent(this, PlayerActivity.class).setData(Uri.parse(it.outUri))
                    .putExtra(PlayerActivity.EXTRA_TITLE, it.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)));
            row.setOnLongClickListener(v -> { options(it); return true; });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(10);
            list.addView(row, lp);
        }
    }

    private void options(final Db.Item it) {
        String[] opts = {"Reproducir", "Renombrar", "Mover a un álbum", "Compartir", "Borrar del teléfono"};
        ui.dialog(this).setTitle(it.name).setItems(opts, (d, w) -> {
            if (w == 0) startActivity(new Intent(this, PlayerActivity.class).setData(Uri.parse(it.outUri)).putExtra(PlayerActivity.EXTRA_TITLE, it.name));
            else if (w == 1) rename(it);
            else if (w == 2) moveToAlbum(it);
            else if (w == 3) {
                Intent s = new Intent(Intent.ACTION_SEND).setType(it.mime != null ? it.mime : "video/*")
                        .putExtra(Intent.EXTRA_STREAM, Uri.parse(it.outUri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(s, "Compartir"));
            } else {
                ui.dialog(this).setTitle("¿Borrar el archivo?").setMessage(it.name + "\n\nSe borra del teléfono y no se puede deshacer.")
                        .setPositiveButton("Borrar", (d2, w2) -> {
                            Storage.delete(this, it.outUri);
                            Db.get(this).delete(it.id);
                            render();
                        }).setNegativeButton("Cancelar", null).show();
            }
        }).show();
    }

    private void rename(final Db.Item it) {
        Context dc = ui.dialogContext(this);
        String ext = "";
        int dot = it.name.lastIndexOf('.');
        if (dot > 0 && it.name.length() - dot <= 5) ext = it.name.substring(dot);
        final String fext = ext;
        final EditText f = new EditText(dc);
        f.setSingleLine(true);
        f.setText(ext.isEmpty() ? it.name : it.name.substring(0, dot));
        f.setSelectAllOnFocus(true);
        LinearLayout box = new LinearLayout(dc);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        box.addView(f, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        ui.dialog(this).setTitle("Renombrar").setView(box)
                .setPositiveButton("Guardar", (d, w) -> {
                    String nn = Storage.safeName(f.getText().toString()) + fext;
                    String newUri = it.outUri;
                    try {
                        Uri u = Uri.parse(it.outUri);
                        if (DocumentsContract.isDocumentUri(this, u)) {
                            Uri r = DocumentsContract.renameDocument(getContentResolver(), u, nn);
                            if (r != null) newUri = r.toString();
                        } else {
                            ContentValues cv = new ContentValues();
                            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, nn);
                            getContentResolver().update(u, cv, null, null);
                        }
                        String oldPos = "pos:" + it.outUri;
                        long pos = Prefs.get(this).getLong(oldPos, 0);
                        if (pos > 0 && !newUri.equals(it.outUri)) Prefs.get(this).edit().remove(oldPos).putLong("pos:" + newUri, pos).apply();
                        Db.get(this).rename(it.id, nn, newUri);
                        render();
                    } catch (Exception e) {
                        Toast.makeText(this, "No se pudo renombrar el archivo", Toast.LENGTH_LONG).show();
                    }
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void moveToAlbum(final Db.Item it) {
        final List<String> albums = Db.get(this).albums();
        List<String> opts = new ArrayList<>(albums);
        opts.add("+ Álbum nuevo");
        opts.add("Quitar del álbum");
        ui.dialog(this).setTitle("Mover a un álbum").setItems(opts.toArray(new String[0]), (d, w) -> {
            if (w < albums.size()) {
                Db.get(this).setAlbum(it.id, albums.get(w));
                render();
            } else if (w == albums.size()) {
                Context dc = ui.dialogContext(this);
                final EditText f = new EditText(dc);
                f.setSingleLine(true);
                f.setHint("Nombre del álbum, ej. Viajes");
                LinearLayout box = new LinearLayout(dc);
                box.setPadding(dp(20), dp(8), dp(20), 0);
                box.addView(f, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
                ui.dialog(this).setTitle("Álbum nuevo").setView(box)
                        .setPositiveButton("Crear", (d2, w2) -> {
                            String a = f.getText().toString().trim();
                            if (!a.isEmpty()) {
                                Db.get(this).setAlbum(it.id, a);
                                render();
                            }
                        }).setNegativeButton("Cancelar", null).show();
            } else {
                Db.get(this).setAlbum(it.id, null);
                render();
            }
        }).show();
    }
}
