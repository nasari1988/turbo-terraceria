package com.nasari.navegador;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.format.DateUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Lista de descargas al estilo de Chrome. */
public class DownloadsActivity extends Activity {

    private Ui ui;
    private final List<Object> rows = new ArrayList<>(); // String = encabezado de fecha, Db.Item = descarga
    private Adapter adapter;
    private TextView empty;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable refresher = new Runnable() {
        @Override
        public void run() {
            reload();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ui = Ui.get(this);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(ui.bg);
        root.setFitsSystemWindows(true);

        LinearLayout bar = ui.topBar(this, "Descargas");
        Button clear = ui.flatButton(this, "Limpiar", ui.accentText);
        clear.setOnClickListener(v -> confirmClear());
        bar.addView(clear, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 48)));
        root.addView(bar);

        TextView folder = ui.label(this, "Carpeta: " + Storage.folderLabel(this)
                + (Prefs.bool(this, Prefs.WIFI_ONLY, false) ? " · Solo con Wi‑Fi" : ""), 12, ui.muted);
        folder.setPadding(Ui.dp(this, 16), Ui.dp(this, 10), Ui.dp(this, 16), Ui.dp(this, 6));
        root.addView(folder);

        // Filtro: Todas | En curso | Listas | Fallidas
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout chipRow = new LinearLayout(this);
        chipRow.setPadding(Ui.dp(this, 12), Ui.dp(this, 2), Ui.dp(this, 12), Ui.dp(this, 6));
        for (int i = 0; i < FILTERS.length; i++) {
            final int f = i;
            TextView c = ui.label(this, FILTERS[i], 13, ui.text);
            c.setGravity(Gravity.CENTER);
            c.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), 0);
            c.setOnClickListener(v -> {
                filter = f;
                reload();
            });
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(this, 38));
            lp.rightMargin = Ui.dp(this, 8);
            chipRow.addView(c, lp);
            chips[i] = c;
        }
        hs.addView(chipRow);
        root.addView(hs);
        retryAll = ui.accentButton(this, "Reintentar fallidas");
        retryAll.setOnClickListener(v -> {
            int n = 0;
            for (Db.Item it : Db.get(this).items()) {
                if (it.status == Db.FAILED || it.status == Db.NEEDS_BROWSER) {
                    DownloadService.command(this, DownloadService.ACT_RESUME, it.id);
                    n++;
                }
            }
            Toast.makeText(this, n + " descarga(s) se vuelven a intentar", Toast.LENGTH_SHORT).show();
            filter = 1;
            reload();
        });
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 46));
        rlp.setMargins(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 6));
        root.addView(retryAll, rlp);
        retryAll.setVisibility(View.GONE);

        ListView list = new ListView(this);
        list.setDivider(null);
        adapter = new Adapter();
        list.setAdapter(adapter);
        list.setOnItemClickListener((p, v, pos, id) -> {
            Object o = rows.get(pos);
            if (o instanceof Db.Item) tap((Db.Item) o);
        });
        list.setOnItemLongClickListener((p, v, pos, id) -> {
            Object o = rows.get(pos);
            if (o instanceof Db.Item) options((Db.Item) o);
            return true;
        });
        empty = ui.label(this, "Todavía no hay descargas.\nToca el botón Videos en una página para empezar.", 15, ui.muted);
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(Ui.dp(this, 24), Ui.dp(this, 60), Ui.dp(this, 24), 0);
        root.addView(empty);
        root.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        setContentView(root);
        ui.applyWindow(this);
        root.setVisibility(View.INVISIBLE);
        Lock.require(this, () -> root.setVisibility(View.VISIBLE));
    }

    @Override
    protected void onResume() {
        super.onResume();
        handler.post(refresher);
    }

    @Override
    protected void onPause() {
        super.onPause();
        handler.removeCallbacks(refresher);
    }

    private static final String[] FILTERS = {"Todas", "En curso", "Listas", "Fallidas"};
    private final TextView[] chips = new TextView[4];
    private int filter = 0;
    private android.widget.Button retryAll;

    private static boolean inProgress(Db.Item it) {
        return it.active() || it.status == Db.PAUSED || it.status == Db.NEEDS_BROWSER;
    }

    private boolean matches(Db.Item it) {
        switch (filter) {
            case 1: return inProgress(it);
            case 2: return it.status == Db.DONE;
            case 3: return it.status == Db.FAILED;
            default: return true;
        }
    }

    private void reload() {
        rows.clear();
        String lastHeader = null;
        boolean anyActive = false;
        List<Db.Item> all = Db.get(this).items();
        int[] counts = new int[4];
        int retryable = 0;
        List<Db.Item> items = new ArrayList<>();
        for (Db.Item it : all) {
            counts[0]++;
            if (inProgress(it)) counts[1]++;
            if (it.status == Db.DONE) counts[2]++;
            if (it.status == Db.FAILED) counts[3]++;
            if (it.status == Db.FAILED || it.status == Db.NEEDS_BROWSER) retryable++;
            if (matches(it)) items.add(it);
        }
        for (int i = 0; i < 4; i++) {
            boolean on = i == filter;
            chips[i].setText(FILTERS[i] + " " + counts[i]);
            chips[i].setTextColor(on ? ui.onAccent : (i == 3 && counts[3] > 0 ? 0xFFC62828 : ui.text));
            chips[i].setBackground(Ui.round(on ? ui.accent : ui.field, Ui.dp(this, 19)));
        }
        retryAll.setText(retryable == 1 ? "Reintentar 1 fallida" : "Reintentar " + retryable + " fallidas");
        retryAll.setVisibility(retryable > 0 && (filter == 0 || filter == 3) ? View.VISIBLE : View.GONE);
        empty.setText(filter == 3 ? "No hay descargas fallidas." : filter == 2 ? "Todavía no hay descargas listas."
                : filter == 1 ? "No hay descargas en curso." : "Todavía no hay descargas.\nToca Medios en una página para empezar.");
        for (Db.Item it : items) {
            if (inProgress(it)) {
                if (!anyActive) {
                    rows.add("En curso");
                    anyActive = true;
                }
                rows.add(it);
            }
        }
        for (Db.Item it : items) {
            if (inProgress(it)) continue;
            String h = header(it.finished > 0 ? it.finished : it.created);
            if (!h.equals(lastHeader)) {
                rows.add(h);
                lastHeader = h;
            }
            rows.add(it);
        }
        Ui.gone(empty, !items.isEmpty());
        adapter.notifyDataSetChanged();
    }

    private String header(long t) {
        if (DateUtils.isToday(t)) return "Hoy";
        if (DateUtils.isToday(t + DateUtils.DAY_IN_MILLIS)) return "Ayer";
        return new SimpleDateFormat("d 'de' MMMM", new Locale("es", "MX")).format(new Date(t));
    }

    private String status(Db.Item it) {
        String host = it.page != null ? AdBlocker.host(it.page) : AdBlocker.host(it.url);
        if (it.kind == Db.KIND_PAGE && it.active())
            return it.error != null ? it.error : "En cola · buscará el video en la página";
        switch (it.status) {
            case Db.NEEDS_BROWSER:
                return "Esta página esconde el video: se revisará cuando abras NavNas";
            case Db.DONE:
                return Ui.size(it.total) + (host != null ? " · " + host : "") + " · "
                        + new SimpleDateFormat("HH:mm", Locale.US).format(new Date(it.finished));
            case Db.RUNNING:
                if (it.segTotal > 0) {
                    int d = Math.min(it.segTotal, it.segDone + it.asegDone);
                    return d + " de " + it.segTotal + " partes · " + (d * 100 / it.segTotal) + "%";
                }
                if (it.total > 0) return Ui.size(it.done) + " de " + Ui.size(it.total) + " · " + (it.done * 100 / it.total) + "%";
                return Ui.size(it.done);
            case Db.PAUSED:
                return "En pausa · " + (it.total > 0 ? (it.done * 100 / it.total) + "%" : Ui.size(it.done)) + " · toca para seguir";
            case Db.WAITING_WIFI:
                return it.error != null ? it.error : "Esperando Wi‑Fi";
            case Db.RETRYING:
                return it.error != null ? it.error : "Reintentando…";
            case Db.FAILED:
                return "Falló · " + (it.error != null ? it.error : "toca para reintentar");
            default:
                return "En cola";
        }
    }

    private void tap(Db.Item it) {
        if (it.status == Db.DONE) open(it);
        else if (it.status == Db.PAUSED || it.status == Db.FAILED) DownloadService.command(this, DownloadService.ACT_RESUME, it.id);
        else if (it.active()) DownloadService.command(this, DownloadService.ACT_PAUSE, it.id);
    }

    private void open(Db.Item it) {
        if (it.mime != null && it.mime.startsWith("image/")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(it.outUri), it.mime)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
            } catch (Exception e) {
                Toast.makeText(this, "No hay app para ver imágenes", Toast.LENGTH_SHORT).show();
            }
            return;
        }
        startActivity(new Intent(this, PlayerActivity.class).setData(Uri.parse(it.outUri))
                .putExtra(PlayerActivity.EXTRA_TITLE, it.name)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
    }

    private void share(Db.Item it) {
        Intent s = new Intent(Intent.ACTION_SEND).setType(it.mime != null ? it.mime : "video/*")
                .putExtra(Intent.EXTRA_STREAM, Uri.parse(it.outUri)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(s, "Compartir"));
    }

    private void options(final Db.Item it) {
        final List<String> labels = new ArrayList<>();
        final List<Runnable> actions = new ArrayList<>();
        if (it.status == Db.DONE) {
            labels.add("Ver");
            actions.add(() -> open(it));
            labels.add("Compartir");
            actions.add(() -> share(it));
            labels.add("Abrir con otra app");
            actions.add(() -> {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(it.outUri), it.mime)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                } catch (Exception e) {
                    Toast.makeText(this, "No hay otra app para abrirlo", Toast.LENGTH_SHORT).show();
                }
            });
        } else if (it.active()) {
            labels.add("Pausar");
            actions.add(() -> DownloadService.command(this, DownloadService.ACT_PAUSE, it.id));
        } else {
            labels.add("Reanudar");
            actions.add(() -> DownloadService.command(this, DownloadService.ACT_RESUME, it.id));
        }
        labels.add("Ver detalles");
        actions.add(() -> {
            StringBuilder b = new StringBuilder();
            b.append("Estado: ").append(status(it));
            if (it.mime != null) b.append("\nTipo: ").append(it.mime);
            if (it.error != null && !it.error.isEmpty()) b.append("\n\n").append(it.error);
            b.append("\n\nEnlace del video:\n").append(it.url);
            if (it.audioUrl != null) b.append("\n\nEnlace del audio aparte:\n").append(it.audioUrl);
            if (it.page != null) b.append("\n\nPágina:\n").append(it.page);
            android.widget.TextView tv = new android.widget.TextView(ui.dialogContext(this));
            tv.setText(b.toString());
            tv.setTextIsSelectable(true);
            tv.setPadding(Ui.dp(this, 20), Ui.dp(this, 12), Ui.dp(this, 20), 0);
            android.widget.ScrollView sv = new android.widget.ScrollView(ui.dialogContext(this));
            sv.addView(tv);
            ui.dialog(this).setTitle(it.name).setView(sv).setPositiveButton("OK", null)
                    .setNeutralButton("Copiar", (d, w) -> {
                        ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("detalles", b.toString()));
                        Toast.makeText(this, "Detalles copiados", Toast.LENGTH_SHORT).show();
                    }).show();
        });
        labels.add("Copiar enlace");
        actions.add(() -> {
            ((ClipboardManager) getSystemService(CLIPBOARD_SERVICE)).setPrimaryClip(ClipData.newPlainText("enlace", it.url));
            Toast.makeText(this, "Enlace copiado", Toast.LENGTH_SHORT).show();
        });
        if (it.status != Db.DONE && it.status != Db.FAILED) {
            labels.add("Quitar de la lista");
            actions.add(() -> {
                DownloadService.command(this, DownloadService.ACT_CANCEL, it.id);
                Db.get(this).delete(it.id);
                reload();
            });
        }
        if (it.status == Db.DONE || it.status == Db.FAILED) {
            labels.add("Quitar de la lista (el archivo se queda)");
            actions.add(() -> {
                Db.get(this).hide(it.id);
                reload();
            });
        }
        if (it.status == Db.DONE) {
            labels.add("Descargar de nuevo (borra este archivo)");
            actions.add(() -> {
                Storage.delete(this, it.outUri);
                Db.get(this).requeue(it);
                DownloadService.kick(this);
                Toast.makeText(this, "Se vuelve a descargar", Toast.LENGTH_SHORT).show();
                reload();
            });
            labels.add("Borrar archivo del teléfono");
            actions.add(() -> ui.dialog(this).setTitle("¿Borrar el archivo?")
                    .setMessage(it.name + "\n\nSe borra del teléfono y no se puede deshacer.")
                    .setPositiveButton("Borrar", (d, w) -> {
                        Storage.delete(this, it.outUri);
                        Db.get(this).delete(it.id);
                        reload();
                    })
                    .setNegativeButton("Cancelar", null).show());
        } else {
            labels.add("Cancelar descarga");
            actions.add(() -> DownloadService.command(this, DownloadService.ACT_CANCEL, it.id));
        }
        ui.dialog(this).setTitle(it.name)
                .setItems(labels.toArray(new String[0]), (d, w) -> actions.get(w).run())
                .show();
    }

    private void confirmClear() {
        final List<Db.Item> all = Db.get(this).items();
        int failed = 0, pending = 0, done = 0;
        for (Db.Item it : all) {
            if (it.status == Db.FAILED) failed++;
            else if (it.status == Db.DONE) done++;
            else pending++;
        }
        final String[] opts = {
                "Quitar las fallidas (" + failed + ")",
                "Cancelar y quitar las pendientes y en curso (" + pending + ")",
                "Quitar las listas de la lista, los archivos se quedan (" + done + ")",
                "Borrar las listas y también sus archivos (" + done + ")",
                "Vaciar todo, los archivos se quedan (" + all.size() + ")"};
        ui.dialog(this).setTitle("Limpiar descargas").setItems(opts, (d, w) -> {
            if (w == 3) {
                ui.dialog(this).setTitle("¿Borrar " + opts[3].replaceAll(".*\\((\\d+)\\)$", "$1") + " archivos del teléfono?")
                        .setMessage("Se borran los videos descargados de la lista y no se pueden recuperar.")
                        .setPositiveButton("Borrar archivos", (d2, w2) -> clear(all, 3))
                        .setNegativeButton("Cancelar", null).show();
            } else {
                clear(all, w);
            }
        }).setNegativeButton("Cerrar", null).show();
    }

    private void clear(List<Db.Item> all, int mode) {
        int n = 0;
        for (Db.Item it : all) {
            boolean pending = it.status != Db.DONE && it.status != Db.FAILED;
            if (mode == 0 && it.status == Db.FAILED) {
                Db.get(this).delete(it.id);
                n++;
            } else if ((mode == 1 || mode == 4) && pending) {
                DownloadService.command(this, DownloadService.ACT_CANCEL, it.id);
                Db.get(this).delete(it.id);
                n++;
            } else if ((mode == 2 || mode == 4) && it.status == Db.DONE) {
                Db.get(this).hide(it.id);
                n++;
            } else if (mode == 3 && it.status == Db.DONE) {
                Storage.delete(this, it.outUri);
                Db.get(this).delete(it.id);
                n++;
            } else if (mode == 4 && it.status == Db.FAILED) {
                Db.get(this).delete(it.id);
                n++;
            }
        }
        Toast.makeText(this, n + " quitada(s)", Toast.LENGTH_SHORT).show();
        reload();
    }

    private class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 2;
        }

        @Override
        public int getItemViewType(int position) {
            return rows.get(position) instanceof String ? 0 : 1;
        }

        @Override
        public boolean isEnabled(int position) {
            return rows.get(position) instanceof Db.Item;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Object o = rows.get(position);
            if (o instanceof String) {
                TextView t = convertView instanceof TextView ? (TextView) convertView : ui.sectionTitle(DownloadsActivity.this, "");
                t.setText((String) o);
                return t;
            }
            Db.Item it = (Db.Item) o;
            Row r;
            if (convertView != null && convertView.getTag() instanceof Row) {
                r = (Row) convertView.getTag();
            } else {
                r = new Row();
                convertView = r.view;
            }
            r.bind(it);
            return convertView;
        }
    }

    private class Row {
        final LinearLayout view;
        final TextView icon, title, sub;
        final ProgressBar bar;

        Row() {
            view = new LinearLayout(DownloadsActivity.this);
            view.setOrientation(LinearLayout.HORIZONTAL);
            view.setGravity(Gravity.CENTER_VERTICAL);
            view.setPadding(Ui.dp(DownloadsActivity.this, 16), Ui.dp(DownloadsActivity.this, 10),
                    Ui.dp(DownloadsActivity.this, 16), Ui.dp(DownloadsActivity.this, 10));
            view.setMinimumHeight(Ui.dp(DownloadsActivity.this, 64));
            icon = ui.label(DownloadsActivity.this, "▶", 16, ui.accentText);
            icon.setGravity(Gravity.CENTER);
            android.widget.FrameLayout frame = new android.widget.FrameLayout(DownloadsActivity.this);
            frame.setBackground(Ui.round(ui.field, Ui.dp(DownloadsActivity.this, 8)));
            frame.setClipToOutline(true);
            frame.addView(icon, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            thumb = new android.widget.ImageView(DownloadsActivity.this);
            thumb.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
            frame.addView(thumb, new android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            view.addView(frame, new LinearLayout.LayoutParams(Ui.dp(DownloadsActivity.this, 72), Ui.dp(DownloadsActivity.this, 44)));
            LinearLayout col = new LinearLayout(DownloadsActivity.this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(DownloadsActivity.this, 12), 0, 0, 0);
            title = ui.label(DownloadsActivity.this, "", 15, ui.text);
            title.setSingleLine(true);
            title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
            sub = ui.label(DownloadsActivity.this, "", 12, ui.muted);
            sub.setMaxLines(2);
            bar = new ProgressBar(DownloadsActivity.this, null, android.R.attr.progressBarStyleHorizontal);
            bar.setMax(1000);
            bar.setProgressTintList(android.content.res.ColorStateList.valueOf(ui.accent));
            col.addView(title);
            col.addView(sub);
            col.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(DownloadsActivity.this, 6)));
            view.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView more = ui.label(DownloadsActivity.this, "⋮", 22, ui.muted);
            more.setGravity(Gravity.CENTER);
            retry = ui.label(DownloadsActivity.this, "Reintentar", 13, ui.onAccent);
            retry.setGravity(Gravity.CENTER);
            retry.setTypeface(null, android.graphics.Typeface.BOLD);
            retry.setPadding(Ui.dp(DownloadsActivity.this, 12), 0, Ui.dp(DownloadsActivity.this, 12), 0);
            retry.setBackground(Ui.round(ui.accent, Ui.dp(DownloadsActivity.this, 16)));
            retry.setOnClickListener(v -> {
                Object o = retry.getTag();
                if (o instanceof Db.Item) {
                    DownloadService.command(DownloadsActivity.this, DownloadService.ACT_RESUME, ((Db.Item) o).id);
                    Toast.makeText(DownloadsActivity.this, "Reintentando…", Toast.LENGTH_SHORT).show();
                }
            });
            LinearLayout.LayoutParams rtl = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, Ui.dp(DownloadsActivity.this, 36));
            rtl.leftMargin = Ui.dp(DownloadsActivity.this, 6);
            view.addView(retry, rtl);
            view.addView(more, new LinearLayout.LayoutParams(Ui.dp(DownloadsActivity.this, 40), Ui.dp(DownloadsActivity.this, 48)));
            view.setTag(this);
            more.setOnClickListener(v -> {
                Object it = more.getTag();
                if (it instanceof Db.Item) options((Db.Item) it);
            });
            this.more = more;
        }

        final TextView more;
        TextView retry;
        final android.widget.ImageView thumb;

        void bind(Db.Item it) {
            retry.setTag(it);
            retry.setVisibility(it.status == Db.FAILED || it.status == Db.NEEDS_BROWSER ? View.VISIBLE : View.GONE);
            more.setTag(it);
            title.setText(it.name);
            sub.setText(status(it));
            sub.setTextColor(it.status == Db.FAILED ? 0xFFC62828 : ui.muted);
            boolean showBar = it.active() || it.status == Db.PAUSED;
            Ui.gone(bar, !showBar);
            if (showBar) {
                boolean known = it.segTotal > 0 || it.total > 0;
                bar.setIndeterminate(!known && it.status == Db.RUNNING);
                if (it.segTotal > 0) bar.setProgress(Math.min(it.segTotal, it.segDone + it.asegDone) * 1000 / it.segTotal);
                else if (it.total > 0) bar.setProgress((int) (it.done * 1000 / it.total));
                else bar.setProgress(0);
            }
            boolean audio = it.mime != null && it.mime.startsWith("audio/");
            boolean image = it.mime != null && it.mime.startsWith("image/");
            icon.setText(it.status == Db.FAILED ? "!" : it.status == Db.PAUSED ? "Ⅱ" : audio ? "♪" : image ? "▣" : "▶");
            if (it.status == Db.DONE && it.outUri != null && !audio) Preview.thumbOf(DownloadsActivity.this, it.outUri, thumb);
            else {
                thumb.setTag(null);
                thumb.setImageDrawable(null);
            }
        }
    }
}
