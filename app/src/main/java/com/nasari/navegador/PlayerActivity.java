package com.nasari.navegador;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.res.Configuration;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Rational;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.VideoSize;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.ui.AspectRatioFrameLayout;
import androidx.media3.ui.PlayerView;

import java.util.List;

/** Reproductor propio con ExoPlayer: velocidad, ventana flotante, repetir, pantalla completa y Mis videos. */
public class PlayerActivity extends Activity {

    public static final String EXTRA_TITLE = "titulo";
    private static final float[] SPEEDS = {0.5f, 1f, 1.25f, 1.5f, 2f};

    private Ui ui;
    private PlayerView video;
    private ExoPlayer player;
    private float speed = 1f;
    private boolean repeat = false;
    private LinearLayout below;
    private FrameLayout videoBox;
    private Uri uri;
    private final Button[] speedButtons = new Button[SPEEDS.length];
    private Button repeatBtn;
    private TextView titleView;
    private View scrollView;
    private TextView exitFull;
    private boolean full = false;
    private int vw = 0, vh = 0;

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
        player = new ExoPlayer.Builder(this).build();
        video = new PlayerView(this);
        video.setPlayer(player);
        video.setResizeMode(AspectRatioFrameLayout.RESIZE_MODE_FIT);
        video.setShowNextButton(false);
        video.setShowPreviousButton(false);
        video.setKeepScreenOn(true);
        FrameLayout.LayoutParams vlp = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        vlp.gravity = Gravity.CENTER;
        videoBox.addView(video, vlp);
        exitFull = new TextView(this);
        exitFull.setText("✕");
        exitFull.setTextSize(20);
        exitFull.setTextColor(Color.WHITE);
        exitFull.setGravity(Gravity.CENTER);
        exitFull.setContentDescription("Salir de pantalla completa");
        exitFull.setBackground(Ui.round(0x66000000, Ui.dp(this, 24)));
        exitFull.setVisibility(View.GONE);
        exitFull.setOnClickListener(v -> setFull(false));
        FrameLayout.LayoutParams xlp = new FrameLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48));
        xlp.gravity = Gravity.TOP | Gravity.END;
        xlp.setMargins(0, Ui.dp(this, 12), Ui.dp(this, 12), 0);
        videoBox.addView(exitFull, xlp);
        videoBox.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l != or - ol || b - t != ob - ot) v.post(this::sizeVideo);
        });
        player.addListener(new Player.Listener() {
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
        });
        root.addView(videoBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, Ui.dp(this, 240)));

        ScrollView scroll = new ScrollView(this);
        below = new LinearLayout(this);
        below.setOrientation(LinearLayout.VERTICAL);
        below.setPadding(0, 0, 0, Ui.dp(this, 24));
        scroll.addView(below);
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        scrollView = scroll;

        titleView = ui.label(this, "", 18, ui.text);
        titleView.setTypeface(titleView.getTypeface(), android.graphics.Typeface.BOLD);
        titleView.setPadding(Ui.dp(this, 16), Ui.dp(this, 14), Ui.dp(this, 16), Ui.dp(this, 4));
        below.addView(titleView);

        below.addView(ui.sectionTitle(this, "Velocidad"));
        LinearLayout speeds = new LinearLayout(this);
        speeds.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), 0);
        for (int i = 0; i < SPEEDS.length; i++) {
            final float s = SPEEDS[i];
            Button b = ui.flatButton(this, (s == (int) s ? String.valueOf((int) s) : String.valueOf(s)) + "×", ui.text);
            b.setOnClickListener(v -> {
                speed = s;
                applySpeed();
            });
            speedButtons[i] = b;
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 44), 1f);
            lp.setMargins(Ui.dp(this, 3), 0, Ui.dp(this, 3), 0);
            speeds.addView(b, lp);
        }
        below.addView(speeds);

        LinearLayout tools = new LinearLayout(this);
        tools.setPadding(Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12), 0);
        Button pip = tool("Flotante");
        pip.setOnClickListener(v -> enterPip());
        repeatBtn = tool("Repetir");
        repeatBtn.setOnClickListener(v -> {
            repeat = !repeat;
            player.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
            paintButtons();
        });
        Button share = tool("Compartir");
        share.setOnClickListener(v -> {
            if (uri == null) return;
            Intent s = new Intent(Intent.ACTION_SEND).setType("video/*").putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(s, "Compartir"));
        });
        Button rotate = tool("Pantalla completa");
        rotate.setTextSize(13);
        rotate.setOnClickListener(v -> setFull(true));
        tools.addView(pip, toolLp());
        tools.addView(repeatBtn, toolLp());
        tools.addView(rotate, toolLp());
        tools.addView(share, toolLp());
        below.addView(tools);

        below.addView(ui.sectionTitle(this, "Mis videos"));
        setContentView(root);
        ui.applyWindow(this);
        paintButtons();
        root.setVisibility(View.INVISIBLE);
        Lock.require(this, () -> {
            root.setVisibility(View.VISIBLE);
            fillLibrary();
            play(getIntent());
        });
    }

    private Button tool(String label) {
        Button b = ui.flatButton(this, label, ui.text);
        b.setBackground(Ui.round(ui.card, Ui.dp(this, 12)));
        return b;
    }

    private LinearLayout.LayoutParams toolLp() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Ui.dp(this, 56), 1f);
        lp.setMargins(Ui.dp(this, 4), 0, Ui.dp(this, 4), 0);
        return lp;
    }

    private void fillLibrary() {
        List<Db.Item> done = new java.util.ArrayList<>();
        for (Db.Item it : Db.get(this).completed()) if (it.mime == null || !it.mime.startsWith("image/")) done.add(it);
        if (done.isEmpty()) {
            TextView t = ui.label(this, "Aquí aparecen los videos que descargues.", 14, ui.muted);
            t.setPadding(Ui.dp(this, 18), 0, Ui.dp(this, 18), 0);
            below.addView(t);
            return;
        }
        for (Db.Item it : done) {
            LinearLayout row = new LinearLayout(this);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8));
            row.setMinimumHeight(Ui.dp(this, 56));
            boolean isAudio = it.mime != null && it.mime.startsWith("audio/");
            TextView icon = ui.label(this, isAudio ? "♪" : "▶", 16, ui.accentText);
            icon.setGravity(Gravity.CENTER);
            FrameLayout frame = new FrameLayout(this);
            frame.setBackground(Ui.round(ui.field, Ui.dp(this, 8)));
            frame.setClipToOutline(true);
            frame.addView(icon, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
            if (!isAudio) {
                android.widget.ImageView img = new android.widget.ImageView(this);
                img.setScaleType(android.widget.ImageView.ScaleType.CENTER_CROP);
                frame.addView(img, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                Preview.thumbOf(this, it.outUri, img);
            }
            row.addView(frame, new LinearLayout.LayoutParams(Ui.dp(this, 96), Ui.dp(this, 54)));
            LinearLayout col = new LinearLayout(this);
            col.setOrientation(LinearLayout.VERTICAL);
            col.setPadding(Ui.dp(this, 12), 0, 0, 0);
            TextView name = ui.label(this, it.name, 14, ui.text);
            name.setSingleLine(true);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            col.addView(name);
            col.addView(ui.label(this, Ui.size(it.total), 12, ui.muted));
            row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            row.setOnClickListener(v -> play(new Intent().setData(Uri.parse(it.outUri)).putExtra(EXTRA_TITLE, it.name)));
            below.addView(row);
        }
    }

    private void play(Intent i) {
        if (i == null || i.getData() == null) return;
        uri = i.getData();
        String t = i.getStringExtra(EXTRA_TITLE);
        if (t == null) t = uri.getLastPathSegment();
        titleView.setText(t);
        vw = 0;
        vh = 0;
        player.setMediaItem(MediaItem.fromUri(uri));
        player.setRepeatMode(repeat ? Player.REPEAT_MODE_ONE : Player.REPEAT_MODE_OFF);
        player.setPlaybackSpeed(speed);
        player.prepare();
        player.play();
        paintButtons();
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        play(intent);
    }

    private void applySpeed() {
        player.setPlaybackSpeed(speed);
        paintButtons();
    }

    private void paintButtons() {
        for (int i = 0; i < SPEEDS.length; i++) {
            boolean on = SPEEDS[i] == speed;
            speedButtons[i].setBackground(Ui.round(on ? ui.accent : ui.card, Ui.dp(this, 10)));
            speedButtons[i].setTextColor(on ? ui.onAccent : ui.text);
        }
        repeatBtn.setBackground(Ui.round(repeat ? ui.accent : ui.card, Ui.dp(this, 12)));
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
        if (player.isPlaying()) enterPip();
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
    protected void onStop() {
        super.onStop();
        if (!isInPictureInPictureMode()) player.pause();
    }

    @Override
    protected void onDestroy() {
        player.release();
        super.onDestroy();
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

    /** Ajusta el cuadro al tamaño del video: en vertical toma la forma del video; en completa o flotante llena la pantalla. */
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
            h = Math.max(Ui.dp(this, 160), Math.min(h, (int) (screenH * 0.62f)));
            lp.height = h;
            lp.weight = 0f;
        }
        videoBox.setLayoutParams(lp);
        videoBox.post(this::sizeVideo);
    }

    /** Coloca el video dentro del cuadro sin estirarlo. */
    private void sizeVideo() {
        int bw = videoBox.getWidth(), bh = videoBox.getHeight();
        if (bw <= 0 || bh <= 0) return;
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) video.getLayoutParams();
        int w = bw, h = bh;
        if (vw > 0 && vh > 0) {
            if ((long) bw * vh > (long) bh * vw) w = (int) ((long) bh * vw / vh);
            else h = (int) ((long) bw * vh / vw);
        }
        if (p.width != w || p.height != h) {
            p.width = w;
            p.height = h;
            p.gravity = Gravity.CENTER;
            video.setLayoutParams(p);
        }
    }
}
