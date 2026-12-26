package com.nasari.navegador;

import android.app.PictureInPictureParams;
import android.content.ComponentName;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.media.AudioManager;
import android.media.MediaMetadataRetriever;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.util.Rational;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.fragment.app.FragmentActivity;
import androidx.media3.cast.CastPlayer;
import androidx.media3.cast.SessionAvailabilityListener;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MediaMetadata;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.session.MediaController;
import androidx.media3.session.SessionToken;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import com.google.common.util.concurrent.ListenableFuture;

import java.io.File;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Reproductor: continúa donde te quedaste, gestos (doble toque, brillo y volumen),
 * sigue sonando en segundo plano, ventana flotante, recortar, foto de un cuadro y Chromecast.
 */
public class PlayerActivity extends FragmentActivity {

    public static final String EXTRA_TITLE = "titulo";
    private static final float[] SPEEDS = {0.5f, 1f, 1.25f, 1.5f, 2f};

    private Ui ui;
    private PlayerView video;
    private Player player;              // el que está sonando: el del teléfono o el de la TV
    private MediaController local;
    private ListenableFuture<MediaController> future;
    private CastPlayer cast;
    private LocalServer server;
    private float speed = 1f;
    private boolean repeat = false;
    private LinearLayout below;
    private FrameLayout videoBox;
    private Uri uri;
    private String title = "";
    private final Button[] speedButtons = new Button[SPEEDS.length];
    private Button repeatBtn;
    private TextView titleView, feedback;
    private View scrollView;
    private TextView exitFull;
    private boolean full = false;
    private int vw = 0, vh = 0;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Intent pendingIntent;

    private final Runnable savePos = new Runnable() {
        @Override
        public void run() {
            savePosition();
            handler.postDelayed(this, 5000);
        }
    };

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

        videoBox = new FrameLayout(this);
        videoBox.setBackgroundColor(Color.BLACK);
        video = new PlayerView(this);
        video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        video.setShowNextButton(false);
        video.setShowPreviousButton(false);
        video.setKeepScreenOn(true);
        videoBox.addView(video, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        feedback = new TextView(this);
        feedback.setTextColor(Color.WHITE);
        feedback.setTextSize(16);
        feedback.setPadding(dp(16), dp(8), dp(16), dp(8));
        feedback.setBackground(Ui.round(0x99000000, dp(20)));
        feedback.setVisibility(View.GONE);
        videoBox.addView(feedback, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        exitFull = new TextView(this);
        exitFull.setText("✕");
        exitFull.setTextSize(20);
        exitFull.setTextColor(Color.WHITE);
        exitFull.setGravity(Gravity.CENTER);
        exitFull.setContentDescription("Salir de pantalla completa");
        exitFull.setBackground(Ui.round(0x66000000, dp(24)));
        exitFull.setVisibility(View.GONE);
        exitFull.setOnClickListener(v -> setFull(false));
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.END);
        xlp.setMargins(0, dp(12), dp(12), 0);
        videoBox.addView(exitFull, xlp);
        addCastButton();
        setupGestures();
        root.addView(videoBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(240)));

        ScrollView scroll = new ScrollView(this);
        below = new LinearLayout(this);
        below.setOrientation(LinearLayout.VERTICAL);
        below.setPadding(0, 0, 0, dp(24));
        scroll.addView(below);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollView = scroll;

        titleView = ui.label(this, "", 18, ui.text);
        titleView.setTypeface(titleView.getTypeface(), android.graphics.Typeface.BOLD);
        titleView.setPadding(dp(16), dp(14), dp(16), dp(4));
        below.addView(titleView);
        TextView hint = ui.label(this, "Doble toque a los lados: ±10 s · Desliza a la izquierda: brillo · a la derecha: volumen", 12, ui.muted);
        hint.setPadding(dp(16), 0, dp(16), 0);
        below.addView(hint);

        below.addView(ui.sectionTitle(this, "Velocidad"));
        LinearLayout speeds = new LinearLayout(this);
        speeds.setPadding(dp(12), 0, dp(12), 0);
        for (int i = 0; i < SPEEDS.length; i++) {
            final float s = SPEEDS[i];
            Button b = ui.flatButton(this, (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "×", ui.text);
            b.setOnClickListener(v -> {
                speed = s;
                if (player != null) player.setPlaybackSpeed(speed);
                paintButtons();
            });
            speedButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(44), 1f);
            lp.setMargins(dp(3), 0, dp(3), 0);
            speeds.addView(b, lp);
        }
        below.addView(speeds);

        LinearLayout tools = new LinearLayout(this);
        tools.setPadding(dp(12), dp(16), dp(12), 0);
        Button pip = tool("Flotante");
        pip.setOnClickListener(v -> enterPip());
        repeatBtn = tool("Repetir");
        repeatBtn.setOnClickListener(v -> {
            repeat = !repeat;
            if (player != null) player.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            paintButtons();
        });
        Button fullBtn = tool("Completa");
        fullBtn.setOnClickListener(v -> setFull(true));
        Button share = tool("Compartir");
        share.setOnClickListener(v -> {
            if (uri == null) return;
            Intent s = new Intent(Intent.ACTION_SEND).setType("video/*").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, "Compartir"));
        });
        tools.addView(pip, toolLp());
        tools.addView(repeatBtn, toolLp());
        tools.addView(fullBtn, toolLp());
        tools.addView(share, toolLp());
        below.addView(tools);

        LinearLayout tools2 = new LinearLayout(this);
        tools2.setPadding(dp(12), dp(8), dp(12), 0);
        Button trim = tool("Recortar");
        trim.setOnClickListener(v -> trimDialog());
        Button photo = tool("Foto");
        photo.setOnClickListener(v -> captureFrame());
        Button lib = tool("Biblioteca");
        lib.setOnClickListener(v -> startActivity(new Intent(this, LibraryActivity.class)));
        tools2.addView(trim, toolLp());
        tools2.addView(photo, toolLp());
        tools2.addView(lib, toolLp());
        below.addView(tools2);

        below.addView(ui.sectionTitle(this, "Recientes"));
        setContentView(root);
        ui.applyWindow(this);
        paintButtons();
        root.setVisibility(View.INVISIBLE);
        pendingIntent = getIntent();
        Lock.require(this, () -> {
            root.setVisibility(View.VISIBLE);
            fillRecent();
            connect();
        });
    }

    // ---------- Conexión con el servicio de reproducción ----------

    private void connect() {
        SessionToken token = new SessionToken(this, new ComponentName(this, PlaybackService.class));
        future = new MediaController.Builder(this, token).buildAsync();
        future.addListener(() -> {
            try {
                local = future.get();
            } catch (Exception e) {
                Toast.makeText(this, "No se pudo iniciar el reproductor", Toast.LENGTH_LONG).show();
                return;
            }
            local.addListener(listener);
            usePlayer(local);
            setupCast();
            if (pendingIntent != null && pendingIntent.getData() != null) play(pendingIntent);
            else if (local.getMediaItemCount() > 0) {
                MediaItem cur = local.getCurrentMediaItem();
                if (cur != null && cur.localConfiguration != null) {
                    uri = cur.localConfiguration.uri;
                    title = cur.mediaMetadata.title != null ? cur.mediaMetadata.title.toString() : "";
                    titleView.setText(title);
                }
            }
            pendingIntent = null;
            handler.post(savePos);
        }, getMainExecutor());
    }

    private final Player.Listener listener = new Player.Listener() {
        @Override
        public void onVideoSizeChanged(VideoSize size) {
            if (size.width <= 0 || size.height <= 0) return;
            vw = (int) (size.width * size.pixelWidthHeightRatio);
            vh = size.height;
            layoutVideo();
        }

        @Override
        public void onPlayerError(PlaybackException error) {
            ui.dialog(PlayerActivity.this).setTitle("No se puede reproducir")
                    .setMessage("Este archivo no se pudo abrir. Prueba con \"Abrir con otra app\" en Descargas.")
                    .setPositiveButton("OK", null).show();
        }

        @Override
        public void onPlaybackStateChanged(int state) {
            if (state == Player.STATE_ENDED && uri != null) {
                Prefs.get(PlayerActivity.this).edit().remove("pos:" + uri).apply();
            }
        }
    };

    private void usePlayer(Player p) {
        player = p;
        video.setPlayer(p);
        p.setPlaybackSpeed(speed);
        p.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
    }

    private void play(Intent i) {
        if (i == null || i.getData() == null || local == null) return;
        if (cast != null && player == cast) stopCasting();
        uri = i.getData();
        String t = i.getStringExtra(EXTRA_TITLE);
        title = t != null ? t : (uri.getLastPathSegment() != null ? uri.getLastPathSegment() : "Video");
        titleView.setText(title);
        vw = 0;
        vh = 0;
        MediaItem item = new MediaItem.Builder().setUri(uri)
                .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build()).build();
        local.setMediaItem(item);
        long pos = Prefs.get(this).getLong("pos:" + uri, 0);
        if (pos > 5000) {
            local.seekTo(pos);
            Toast.makeText(this, "Continuando en " + Preview.duration(pos), Toast.LENGTH_SHORT).show();
        }
        local.prepare();
        local.play();
        paintButtons();
    }

    private void savePosition() {
        if (player == null || uri == null) return;
        long pos = player.getCurrentPosition(), dur = player.getDuration();
        if (pos <= 0) return;
        android.content.SharedPreferences.Editor e = Prefs.get(this).edit();
        if (dur > 0 && dur - pos < 5000) e.remove("pos:" + uri);
        else e.putLong("pos:" + uri, pos);
        e.putString("ultimo_uri", uri.toString()).putString("ultimo_titulo", title).putLong("ultimo_pos", pos).apply();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (local != null) play(intent);
        else pendingIntent = intent;
    }

    @Override
    protected void onStop() {
        super.onStop();
        savePosition();
        boolean background = Prefs.bool(this, "segundo_plano", true);
        if (!isInPictureInPictureMode() && !background && player != null && player != cast) player.pause();
    }

    @Override
    protected void onDestroy() {
        handler.removeCallbacks(savePos);
        if (server != null) server.stop();
        if (cast != null) {
            cast.setSessionAvailabilityListener(null);
            cast.release();
        }
        if (local != null) local.removeListener(listener);
        if (future != null) MediaController.releaseFuture(future);
        super.onDestroy();
    }

    // ---------- Gestos ----------

    private void showFeedback(String text) {
        feedback.setText(text);
        feedback.setVisibility(View.VISIBLE);
        handler.removeCallbacks(hideFeedback);
        handler.postDelayed(hideFeedback, 900);
    }

    private final Runnable hideFeedback = () -> feedback.setVisibility(View.GONE);

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    private void setupGestures() {
        final AudioManager am = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        final float[] acc = {0};
        GestureDetector gd = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                acc[0] = 0;
                return true;
            }

            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (video.isControllerFullyVisible()) video.hideController();
                else video.showController();
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (player == null) return false;
                boolean fwd = e.getX() > video.getWidth() / 2f;
                long target = Math.max(0, player.getCurrentPosition() + (fwd ? 10000 : -10000));
                if (player.getDuration() > 0) target = Math.min(target, player.getDuration());
                player.seekTo(target);
                showFeedback(fwd ? "+10 s  ››" : "‹‹  −10 s");
                return true;
            }

            @Override
            public boolean onScroll(MotionEvent e1, MotionEvent e2, float dx, float dy) {
                if (e1 == null || Math.abs(dy) < Math.abs(dx)) return false;
                float h = Math.max(1, video.getHeight());
                if (e1.getX() < video.getWidth() / 2f) {
                    WindowManager.LayoutParams lp = getWindow().getAttributes();
                    float cur = lp.screenBrightness < 0 ? 0.5f : lp.screenBrightness;
                    cur = Math.max(0.02f, Math.min(1f, cur + dy / h));
                    lp.screenBrightness = cur;
                    getWindow().setAttributes(lp);
                    showFeedback("Brillo " + Math.round(cur * 100) + "%");
                } else if (am != null) {
                    int max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC);
                    acc[0] += dy / h * max * 1.5f;
                    int steps = (int) acc[0];
                    if (steps != 0) {
                        acc[0] -= steps;
                        int vol = Math.max(0, Math.min(max, am.getStreamVolume(AudioManager.STREAM_MUSIC) + steps));
                        am.setStreamVolume(AudioManager.STREAM_MUSIC, vol, 0);
                        showFeedback("Volumen " + vol + "/" + max);
                    }
                }
                return true;
            }
        });
        video.setControllerHideOnTouch(false);
        video.setOnTouchListener((v, e) -> gd.onTouchEvent(e));
    }

    // ---------- Chromecast ----------

    private void addCastButton() {
        try {
            Context themed = new android.view.ContextThemeWrapper(this, androidx.appcompat.R.style.Theme_AppCompat_NoActionBar);
            androidx.mediarouter.app.MediaRouteButton b = new androidx.mediarouter.app.MediaRouteButton(themed);
            com.google.android.gms.cast.framework.CastButtonFactory.setUpMediaRouteButton(getApplicationContext(), b);
            b.setContentDescription("Enviar a la TV");
            FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.TOP | Gravity.START);
            lp.setMargins(dp(8), dp(8), 0, 0);
            videoBox.addView(b, lp);
        } catch (Throwable ignored) {
            // sin Google Play Services: no hay botón de TV
        }
    }

    private void setupCast() {
        try {
            com.google.android.gms.cast.framework.CastContext ctx = com.google.android.gms.cast.framework.CastContext.getSharedInstance(this);
            cast = new CastPlayer(ctx);
            cast.setSessionAvailabilityListener(new SessionAvailabilityListener() {
                @Override
                public void onCastSessionAvailable() {
                    startCasting();
                }

                @Override
                public void onCastSessionUnavailable() {
                    stopCasting();
                }
            });
            if (cast.isCastSessionAvailable()) startCasting();
        } catch (Throwable ignored) {
            cast = null;
        }
    }

    private void startCasting() {
        if (cast == null || uri == null || local == null) return;
        try {
            long pos = local.getCurrentPosition();
            local.pause();
            if (server != null) server.stop();
            String mime = getContentResolver().getType(uri);
            if (mime == null) mime = "video/mp4";
            server = LocalServer.start(this, uri, mime);
            MediaItem item = new MediaItem.Builder().setUri(server.url()).setMimeType(mime)
                    .setMediaMetadata(new MediaMetadata.Builder().setTitle(title).build()).build();
            cast.setMediaItem(item, pos);
            cast.prepare();
            cast.play();
            usePlayer(cast);
            Toast.makeText(this, "Reproduciendo en la TV", Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(this, "No se pudo enviar a la TV", Toast.LENGTH_LONG).show();
        }
    }

    private void stopCasting() {
        if (local == null) return;
        long pos = cast != null ? cast.getCurrentPosition() : 0;
        if (server != null) {
            server.stop();
            server = null;
        }
        usePlayer(local);
        if (pos > 0) local.seekTo(pos);
    }

    // ---------- Recortar y foto ----------

    private static long parseTime(String s) {
        String[] p = s.trim().split(":");
        long t = 0;
        try {
            for (String x : p) t = t * 60 + Long.parseLong(x.trim());
        } catch (Exception e) {
            return -1;
        }
        return t * 1000;
    }

    private void trimDialog() {
        if (uri == null || player == null) return;
        Context dc = ui.dialogContext(this);
        long pos = player.getCurrentPosition(), dur = Math.max(player.getDuration(), 0);
        LinearLayout box = new LinearLayout(dc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        TextView info = new TextView(dc);
        info.setText("Escribe el inicio y el fin (minutos:segundos). Se guarda como un video nuevo; el original no cambia.");
        box.addView(info);
        final EditText start = new EditText(dc);
        start.setHint("Inicio, ej. 1:05");
        start.setText(Preview.duration(pos));
        final EditText end = new EditText(dc);
        end.setHint("Fin, ej. 1:35");
        end.setText(Preview.duration(dur > 0 ? Math.min(dur, pos + 30000) : pos + 30000));
        Button useStart = ui.flatButton(dc, "Inicio = posición actual", ui.accentText);
        useStart.setOnClickListener(v -> start.setText(Preview.duration(player.getCurrentPosition())));
        Button useEnd = ui.flatButton(dc, "Fin = posición actual", ui.accentText);
        useEnd.setOnClickListener(v -> end.setText(Preview.duration(player.getCurrentPosition())));
        box.addView(start);
        box.addView(useStart);
        box.addView(end);
        box.addView(useEnd);
        ui.dialog(this).setTitle("Recortar video").setView(box)
                .setPositiveButton("Recortar", (d, w) -> {
                    long a = parseTime(start.getText().toString()), b = parseTime(end.getText().toString());
                    if (a < 0 || b <= a) {
                        Toast.makeText(this, "Revisa los tiempos: el fin debe ser después del inicio", Toast.LENGTH_LONG).show();
                        return;
                    }
                    doTrim(a, b);
                })
                .setNegativeButton("Cancelar", null).show();
    }

    private void doTrim(long startMs, long endMs) {
        final Uri src = uri;
        final String base = Storage.safeName(title).replaceAll("(?i)\\.(mp4|m4v|webm|mkv|mov|ts)$", "");
        Toast.makeText(this, "Recortando…", Toast.LENGTH_SHORT).show();
        new Thread(() -> {
            File out = new File(Storage.partialDir(this), "recorte_" + System.currentTimeMillis() + ".mp4");
            boolean ok = Remuxer.trim(this, src, out, startMs * 1000, endMs * 1000);
            String msg;
            if (ok) {
                try {
                    String name = base + " (recorte " + Preview.duration(startMs).replace(":", ".") + "-" + Preview.duration(endMs).replace(":", ".") + ").mp4";
                    Uri u = Storage.publish(this, out, name, "video/mp4");
                    Db.get(this).addDone(name, u.toString(), "video/mp4", out.length(), "Recortes");
                    msg = "Recorte guardado: " + name;
                } catch (Exception e) {
                    msg = "No se pudo guardar el recorte";
                }
            } else {
                msg = "No se pudo recortar este video";
            }
            out.delete();
            final String fm = msg;
            runOnUiThread(() -> Toast.makeText(this, fm, Toast.LENGTH_LONG).show());
        }).start();
    }

    private void captureFrame() {
        if (uri == null || player == null) return;
        final long posUs = player.getCurrentPosition() * 1000;
        final Uri src = uri;
        new Thread(() -> {
            String msg;
            MediaMetadataRetriever r = new MediaMetadataRetriever();
            try {
                r.setDataSource(this, src);
                Bitmap b = r.getFrameAtTime(posUs, MediaMetadataRetriever.OPTION_CLOSEST);
                if (b == null) throw new Exception();
                ContentValues cv = new ContentValues();
                String name = Storage.safeName(title).replaceAll("(?i)\\.[a-z0-9]{2,4}$", "") + " " + Preview.duration(posUs / 1000).replace(":", "-") + ".jpg";
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/NavNas");
                Uri out = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (out == null) throw new Exception();
                try (OutputStream os = getContentResolver().openOutputStream(out)) {
                    b.compress(Bitmap.CompressFormat.JPEG, 95, os);
                }
                msg = "Foto guardada en Imágenes › NavNas";
            } catch (Exception e) {
                msg = "No se pudo sacar la foto de este video";
            } finally {
                try { r.release(); } catch (Exception ignored) {}
            }
            final String fm = msg;
            runOnUiThread(() -> {
                showFeedback("Foto");
                Toast.makeText(this, fm, Toast.LENGTH_SHORT).show();
            });
        }).start();
    }

    // ---------- Interfaz ----------

    private Button tool(String label) {
        Button b = ui.flatButton(this, label, ui.text);
        b.setBackground(Ui.round(ui.card, dp(12)));
        b.setTextSize(13);
        return b;
    }

    private LinearLayout.LayoutParams toolLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(52), 1f);
        lp.setMargins(dp(4), 0, dp(4), 0);
        return lp;
    }

    private void fillRecent() {
        List<Db.Item> done = new ArrayList<>();
        for (Db.Item it : Db.get(this).completed()) {
            if (it.mime != null && it.mime.startsWith("image/")) continue;
            done.add(it);
            if (done.size() >= 6) break;
        }
        if (done.isEmpty()) {
            TextView t = ui.label(this, "Aquí aparecen los videos que descargues.", 14, ui.muted);
            t.setPadding(dp(18), 0, dp(18), 0);
            below.addView(t);
            return;
        }
        for (Db.Item it : done) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(dp(16), dp(8), dp(16), dp(8));
            row.setMinimumHeight(dp(56));
            boolean isAudio = it.mime != null && it.mime.startsWith("audio/");
            FrameLayout frame = new FrameLayout(this);
            frame.setBackground(Ui.round(ui.field, dp(8)));
            frame.setClipToOutline(true);
            TextView icon = ui.label(this, isAudio ? "♪" : "▶", 16, ui.accentText);
            icon.setGravity(Gravity.CENTER);
            frame.addView(icon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (!isAudio) {
                android.widget.ImageView img = new android.widget.ImageView(this);
                img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                frame.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                Preview.thumbOf(this, it.outUri, img);
            }
            row.addView(frame, new LinearLayout.LayoutParams(dp(96), dp(54)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(dp(12), 0, 0, 0);
            TextView name = ui.label(this, it.name, 14, ui.text);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            long p = Prefs.get(this).getLong("pos:" + it.outUri, 0);
            col.addView(ui.label(this, Ui.size(it.total) + (p > 5000 ? " · quedaste en " + Preview.duration(p) : ""), 12, ui.muted));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> play(new Intent().setData(Uri.parse(it.outUri)).putExtra(EXTRA_TITLE, it.name)));
            below.addView(row);
        }
    }

    private void paintButtons() {
        for (int i = 0; i < SPEEDS.length; i++) {
            boolean on = SPEEDS[i] == speed;
            speedButtons[i].setBackground(Ui.round(on ? ui.accent : ui.card, dp(10)));
            speedButtons[i].setTextColor(on ? ui.onAccent : ui.text);
        }
        repeatBtn.setBackground(Ui.round(repeat ? ui.accent : ui.card, dp(12)));
        repeatBtn.setTextColor(repeat ? ui.onAccent : ui.text);
    }

    private void enterPip() {
        int w = 16, h = 9;
        if (vw > 0 && vh > 0) {
            w = vw;
            h = vh;
            double r = (double) w / h;
            if (r > 2.39) { w = 239; h = 100; }
            if (r < 1 / 2.39) { w = 100; h = 239; }
        }
        try {
            enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(w, h)).build());
        } catch (Exception ignored) {
        }
    }

    @Override
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (player != null && player.isPlaying() && player != cast && !Prefs.bool(this, "segundo_plano", true)) enterPip();
    }

    @Override
    public void onPictureInPictureModeChanged(boolean inPip, Configuration newConfig) {
        super.onPictureInPictureModeChanged(inPip, newConfig);
        video.setUseController(!inPip);
        layoutVideo();
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        layoutVideo();
    }

    @Override
    public void onBackPressed() {
        if (full) setFull(false);
        else super.onBackPressed();
    }

    private void setFull(boolean on) {
        full = on;
        android.view.WindowInsetsController c = getWindow().getInsetsController();
        if (c != null) {
            if (on) {
                c.hide(android.view.WindowInsets.Type.systemBars());
                c.setSystemBarsBehavior(android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            } else {
                c.show(android.view.WindowInsets.Type.systemBars());
            }
        }
        if (on && vw > vh) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        else if (on && vh > vw) setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT);
        else setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
        layoutVideo();
    }

    /** El cuadro toma la forma del video; en completa, flotante u horizontal llena la pantalla. */
    private void layoutVideo() {
        boolean pip = isInPictureInPictureMode();
        boolean land = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        boolean fill = full || pip || land;
        Ui.gone(scrollView, fill);
        exitFull.setVisibility(full && !pip ? View.VISIBLE : View.GONE);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) videoBox.getLayoutParams();
        if (fill) {
            lp.height = 0;
            lp.weight = 1f;
        } else {
            int w = getResources().getDisplayMetrics().widthPixels;
            int screenH = getResources().getDisplayMetrics().heightPixels;
            int h = vw > 0 && vh > 0 ? (int) ((long) w * vh / vw) : w * 9 / 16;
            h = Math.max(dp(160), Math.min(h, (int) (screenH * 0.62f)));
            lp.height = h;
            lp.weight = 0f;
        }
        videoBox.setLayoutParams(lp);
    }
}
