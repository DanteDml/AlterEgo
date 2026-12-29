package com.dantedml.grabadora;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;
import android.view.MotionEvent;
import android.database.Cursor;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.view.Gravity;
import android.view.View;
import android.widget.*;

/** Mini reproductor: ver, moverse por la línea de tiempo, renombrar y eliminar. */
public class PlayerActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private Uri uri;
    private String name = "";
    private VideoView video;
    private MediaPlayer player;
    private SeekBar bar;
    private TextView play, time, title;
    private LinearLayout card;
    private int position, videoWidth, videoHeight;
    private boolean dragging, wantsPlay = true;
    private Knob knob;
    private int dragFrom;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        uri = getIntent().getData();
        if (uri == null) {
            finish();
            return;
        }
        if (state != null) position = state.getInt("position");

        card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        card.setPadding(dp(10), dp(6), dp(10), dp(6));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xFA0B1B30);
        g.setCornerRadius(dp(18));
        g.setStroke(dp(2), Icon.ELECTRIC);
        card.setBackground(g);

        LinearLayout tabs = new LinearLayout(this);
        tabs.addView(button("✎ Renombrar", Icon.CYAN, v -> startActivityForResult(
                new Intent(this, RenameActivity.class).setData(uri), 1)), new LinearLayout.LayoutParams(0, dp(40), 1));
        tabs.addView(button("🗑 Papelera", 0xFFFF6B7A, v -> Confirm.ask(this,
                "¿Mover este video a la papelera de reciclaje?", name, () -> {
                    video.stopPlayback();
                    if (!Trash.move(this, uri)) {
                        Toast.makeText(this, "No se pudo mover", Toast.LENGTH_LONG).show();
                    }
                    finish();
                })), new LinearLayout.LayoutParams(0, dp(40), 1));
        tabs.addView(button("✕", 0xFFB8C7D9, v -> finish()), dp(40), dp(40));
        card.addView(tabs, new LinearLayout.LayoutParams(-1, -2));

        title = new TextView(this);
        title.setTextColor(0xFF8FA9BC);
        title.setTextSize(11);
        title.setSingleLine();
        title.setGravity(Gravity.CENTER);
        card.addView(title, new LinearLayout.LayoutParams(-1, -2));

        video = new VideoView(this);
        video.setOnTouchListener(touches);
        card.addView(video, new LinearLayout.LayoutParams(dp(260), dp(160)));

        LinearLayout controls = new LinearLayout(this);
        controls.setGravity(Gravity.CENTER_VERTICAL);
        play = button("❚❚", 0xFFFFFFFF, v -> toggle());
        controls.addView(play, dp(40), dp(40));
        bar = new SeekBar(this);
        bar.setProgressTintList(ColorStateList.valueOf(Icon.CYAN));
        knob = new Knob(getResources().getDisplayMetrics().density);
        bar.setThumb(knob);
        bar.setThumbOffset(dp(22));
        bar.setPadding(dp(22), dp(8), dp(22), dp(8));
        bar.setSplitTrack(false);
        bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int value, boolean user) {
                if (user && player != null) {
                    player.seekTo(value, MediaPlayer.SEEK_CLOSEST);
                    showTime(value);
                    jumped(value - dragFrom);
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) {
                dragging = true;
                dragFrom = video.getCurrentPosition();
            }
            @Override public void onStopTrackingTouch(SeekBar s) { dragging = false; }
        });
        controls.addView(bar, new LinearLayout.LayoutParams(0, -2, 1));
        time = new TextView(this);
        time.setTextColor(0xFFFFFFFF);
        time.setTextSize(11);
        controls.addView(time);
        card.addView(controls, new LinearLayout.LayoutParams(-1, -2));

        setContentView(card);
        getWindow().setBackgroundDrawable(new ColorDrawable(0));

        video.setOnPreparedListener(mp -> {
            player = mp;
            videoWidth = mp.getVideoWidth();
            videoHeight = mp.getVideoHeight();
            fit();
            bar.setMax(mp.getDuration());
            video.seekTo(Math.max(1, position));
            if (wantsPlay) video.start();
            play.setText(wantsPlay ? "❚❚" : "▶");
        });
        video.setOnCompletionListener(mp -> {
            wantsPlay = false;
            play.setText("▶");
        });
        video.setOnErrorListener((mp, what, extra) -> {
            Toast.makeText(this, "No se pudo reproducir este video", Toast.LENGTH_LONG).show();
            finish();
            return true;
        });
        load();
    }

    private final Runnable plain = () -> {
        knob.show(null);
        skipped = 0;
    };

    /** La bolita se vuelve un óvalo con lo que se adelantó o retrocedió. */
    private void jumped(int ms) {
        int s = Math.round(ms / 1000f);
        knob.show(s > 0 ? "+" + s : s < 0 ? "" + s : null);
        handler.removeCallbacks(plain);
        handler.postDelayed(plain, 900);
    }

    private int skipped;
    private long lastTap;
    private boolean lastRight;

    private void seek(int ms) {
        int to = Math.max(0, Math.min(bar.getMax(), ms));
        player.seekTo(to, MediaPlayer.SEEK_CLOSEST);
        bar.setProgress(to);
        showTime(to);
    }

    /** Un toque pausa; dos a un lado saltan 10 s; dejar presionado va al doble de velocidad. */
    private final View.OnTouchListener touches = new View.OnTouchListener() {
        private boolean right, holding;
        private int from, at;
        private final Runnable single = () -> PlayerActivity.this.toggle();
        private final Runnable rewind = new Runnable() {
            @Override public void run() {
                // Hacia atrás no hay velocidad negativa: se retrocede a saltos, al doble del tiempo
                at = Math.max(0, at - 500);
                seek(at);
                jumped(at - from);
                handler.postDelayed(this, 250);
            }
        };
        private final Runnable fast = new Runnable() {
            @Override public void run() {
                if (player == null) return;
                holding = true;
                from = at = video.getCurrentPosition();
                if (right) {
                    player.setPlaybackParams(player.getPlaybackParams().setSpeed(2));
                    knob.show("2x");
                    handler.removeCallbacks(plain);
                } else {
                    video.pause();
                    handler.post(rewind);
                }
            }
        };

        @Override public boolean onTouch(View v, MotionEvent e) {
            if (player == null) return true;
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                right = e.getX() > v.getWidth() / 2f;
                holding = false;
                handler.postDelayed(fast, 450);
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                handler.removeCallbacks(fast);
                if (holding) {
                    handler.removeCallbacks(rewind);
                    if (right) player.setPlaybackParams(player.getPlaybackParams().setSpeed(1));
                    if (wantsPlay) video.start();
                    else video.pause();
                    handler.postDelayed(plain, 300);
                } else if (action == MotionEvent.ACTION_UP) {
                    long now = e.getEventTime();
                    if (now - lastTap < 350 && right == lastRight) {
                        handler.removeCallbacks(single);
                        skipped += right ? 10 : -10;
                        seek(video.getCurrentPosition() + (right ? 10_000 : -10_000));
                        jumped(skipped * 1000);
                    } else {
                        skipped = 0;
                        handler.postDelayed(single, 350);
                    }
                    lastTap = now;
                    lastRight = right;
                }
            }
            return true;
        }
    };

    /** Bolita de la línea de tiempo que se ensancha para mostrar un valor. */
    private static class Knob extends Drawable {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        private String text;

        Knob(float density) {
            d = density;
        }

        void show(String value) {
            text = value;
            invalidateSelf();
        }

        @Override public int getIntrinsicWidth() { return Math.round(44 * d); }
        @Override public int getIntrinsicHeight() { return Math.round(22 * d); }

        @Override public void draw(Canvas canvas) {
            float x = getBounds().exactCenterX(), y = getBounds().exactCenterY();
            paint.setColor(Icon.ELECTRIC);
            if (text == null) {
                canvas.drawCircle(x, y, 8 * d, paint);
                return;
            }
            canvas.drawRoundRect(x - 21 * d, y - 11 * d, x + 21 * d, y + 11 * d, 11 * d, 11 * d, paint);
            paint.setColor(0xFFFFFFFF);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setFakeBoldText(true);
            paint.setTextSize(13 * d);
            canvas.drawText(text, x, y + 4.5f * d, paint);
        }

        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    private void load() {
        name = "";
        try (Cursor q = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME},
                null, null, null)) {
            if (q != null && q.moveToFirst()) name = q.getString(0);
        } catch (Exception ignored) { }
        title.setText(name);
        player = null;
        video.setVideoURI(uri);
    }

    /** El video ocupa lo que se pueda sin deformarse, en vertical u horizontal. */
    private void fit() {
        if (videoWidth <= 0 || videoHeight <= 0) return;
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        float scale = Math.min(Math.min(m.widthPixels - dp(60), dp(560)) / (float) videoWidth,
                (m.heightPixels - dp(190)) / (float) videoHeight);
        int w = Math.round(videoWidth * scale), h = Math.round(videoHeight * scale);
        video.setLayoutParams(new LinearLayout.LayoutParams(w, h));
        getWindow().setLayout(Math.max(w, dp(280)) + dp(20), -2);
    }

    private void toggle() {
        if (player == null) return;
        wantsPlay = !video.isPlaying();
        if (wantsPlay) video.start();
        else video.pause();
        play.setText(wantsPlay ? "❚❚" : "▶");
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (player != null && !dragging && video.isPlaying()) {
                bar.setProgress(video.getCurrentPosition());
                showTime(video.getCurrentPosition());
            } else if (player != null && !dragging) {
                showTime(bar.getProgress());
            }
            handler.postDelayed(this, 100);
        }
    };

    private void showTime(int ms) {
        time.setText(RecorderService.clock(ms) + " / " + RecorderService.clock(bar.getMax()));
    }

    @Override protected void onResume() {
        super.onResume();
        if (uri != null) handler.post(tick);
    }

    @Override protected void onPause() {
        handler.removeCallbacks(tick);
        if (player != null) {
            position = bar.getProgress() >= bar.getMax() ? 0 : video.getCurrentPosition();
            video.pause();
        }
        super.onPause();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putInt("position", position);
    }

    @Override public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        fit();
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        if (result == RESULT_OK && data != null && data.getData() != null) {
            uri = data.getData();
            load();
        }
    }

    private TextView button(String text, int color, View.OnClickListener action) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(color);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setOnClickListener(action);
        return t;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
