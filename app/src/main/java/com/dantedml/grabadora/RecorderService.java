package com.dantedml.grabadora;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.view.Gravity;
import android.view.WindowManager;
import android.graphics.PixelFormat;
import android.graphics.drawable.GradientDrawable;
import android.provider.Settings;
import android.widget.TextView;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class RecorderService extends Service implements SensorEventListener {
    static final String STOP = "stop", PAUSE = "pause";
    static volatile boolean running, paused;
    static volatile int level;

    private PixelDigit countdownView;
    private Runnable countdownStep;
    private long pausedTotal, pausedAt, lastVideoPts;
    private volatile boolean needKey;

    private static final int RATE = 48000, FRAMES = 1024;

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile boolean stopping;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaCodec video, audio;
    private Surface surface;
    private MediaMuxer muxer;
    private boolean muxing;
    private int videoTrack = -1, audioTrack = -1;
    private AudioRecord micRecord, internalRecord;
    private Denoiser denoiser;
    private Journal journal;
    private float micGain, internalGain;
    private boolean internalOnly;
    // Estado del limpiador de voz (pasa-altos + anti-click + puerta suave)
    private float hpIn, hpOut, lastSample, envelope, gateGain = 1;
    private Thread videoThread, audioThread;
    private Uri uri;
    private ParcelFileDescriptor file;
    private long startedAt, lastShake;
    private float shakeThreshold;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || STOP.equals(i.getAction())) {
            finish();
            return START_NOT_STICKY;
        }
        if (PAUSE.equals(i.getAction())) {
            togglePause();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        running = true;
        stopping = false;
        paused = false;
        pausedTotal = 0;
        lastVideoPts = 0;
        needKey = true;
        notifyRecording();
        OverlayService.refresh();
        countdown(i, Config.of(this).getInt("countdown", 3));
        return START_NOT_STICKY;
    }

    private void countdown(Intent i, int seconds) {
        if (seconds <= 0) {
            removeCountdown();
            // Un instante para que desaparezcan el número y el diálogo de permiso
            countdownStep = () -> {
                try {
                    start(i);
                } catch (Exception e) {
                    toast("No se pudo grabar: " + e.getMessage());
                    finish();
                }
            };
            main.postDelayed(countdownStep, 250);
            return;
        }
        if (Settings.canDrawOverlays(this)) {
            if (countdownView == null) {
                countdownView = new PixelDigit(this);
                int size = Math.round(220 * getResources().getDisplayMetrics().density);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                lp.gravity = Gravity.CENTER;
                getSystemService(WindowManager.class).addView(countdownView, lp);
            }
            countdownView.setDigit(seconds);
            // Cada número nace chico, se agranda y se desvanece para dar paso al siguiente
            countdownView.animate().cancel();
            countdownView.setScaleX(.55f);
            countdownView.setScaleY(.55f);
            countdownView.setAlpha(1f);
            countdownView.animate().scaleX(1.5f).scaleY(1.5f).alpha(0f).setDuration(950)
                    .setInterpolator(new android.view.animation.AccelerateInterpolator()).start();
        } else {
            Toast.makeText(this, String.valueOf(seconds), Toast.LENGTH_SHORT).show();
        }
        countdownStep = () -> countdown(i, seconds - 1);
        main.postDelayed(countdownStep, 1000);
    }

    private void removeCountdown() {
        if (countdownView != null) getSystemService(WindowManager.class).removeView(countdownView);
        countdownView = null;
    }

    private synchronized void togglePause() {
        if (!running || videoThread == null) return;
        long now = System.nanoTime() / 1000;
        if (paused) {
            pausedTotal += now - pausedAt;
            needKey = true;
            paused = false;
            Bundle key = new Bundle();
            key.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            video.setParameters(key);
        } else {
            pausedAt = now;
            paused = true;
        }
        OverlayService.refresh();
    }

    static int rms(short[] data, int n) {
        long sum = 0;
        for (int k = 0; k < n; k++) sum += data[k] * data[k];
        return n > 0 ? (int) Math.sqrt(sum / (double) n) : 0;
    }

    private void notifyRecording() {
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("rec", "Grabación", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, RecorderService.class).setAction(STOP), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, "rec")
                .setSmallIcon(android.R.drawable.presence_video_online)
                .setContentTitle("Grabando")
                .setContentText("Toca para detener")
                .setContentIntent(stop)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
    }

    @SuppressWarnings("deprecation")
    private void start(Intent i) throws Exception {
        SharedPreferences p = Config.of(this);
        int source = p.getInt("source", Config.BOTH);
        internalOnly = source == Config.INTERNAL_ONLY;
        micGain = internalOnly ? 0 : p.getInt("mic", 100) / 100f;
        internalGain = p.getInt("internal", 100) / 100f;

        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        projection = m.getMediaProjection(i.getIntExtra("result", 0), (Intent) i.getParcelableExtra("data"));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { finish(); }
        }, main);

        DisplayMetrics dm = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm);
        int shortSide = Math.min(dm.widthPixels, dm.heightPixels);
        int longSide = Math.max(dm.widthPixels, dm.heightPixels);
        int orientation = p.getInt("orientation", Config.ADAPTIVE);
        boolean landscape = orientation == Config.ADAPTIVE
                ? dm.widthPixels > dm.heightPixels : orientation == Config.HORIZONTAL;
        int fps = p.getInt("fps", 60);

        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, "AlterEgo_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4");
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AlterEgo");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        file = getContentResolver().openFileDescriptor(uri, "rw");
        journal = new Journal(this, uri);
        muxer = new MediaMuxer(file.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        // Si el codificador no puede con la resolución elegida, baja al siguiente escalón
        int wanted = p.getInt("res", 1080), width = 0, height = 0;
        int[] steps = {2160, 1440, 1080, 720, 480, 360, 240};
        for (int step : steps) {
            if (step > wanted) continue;
            int w = Math.round(step * (float) longSide / shortSide / 16) * 16;
            int h = step / 8 * 8;
            width = landscape ? w : h;
            height = landscape ? h : w;
            MediaFormat vf = MediaFormat.createVideoFormat("video/avc", width, height);
            vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            vf.setInteger(MediaFormat.KEY_BIT_RATE, p.getInt("bitrate", 12) * 1_000_000);
            vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
            vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            vf.setFloat("max-fps-to-encoder", fps);
            vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000 / fps);
            video = MediaCodec.createEncoderByType("video/avc");
            try {
                video.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                if (step != wanted) toast("Tu teléfono no admite " + wanted + "p así; grabando a " + step + "p");
                break;
            } catch (Exception e) {
                video.release();
                video = null;
                if (step == 240) throw e;
            }
        }
        surface = video.createInputSurface();

        setUpAudio(p.getBoolean("noise", true));

        video.start();
        audio.start();
        display = projection.createVirtualDisplay("grabadora", width, height, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);

        videoThread = new Thread(this::videoLoop);
        audioThread = new Thread(this::audioLoop);
        videoThread.start();
        audioThread.start();

        startedAt = SystemClock.elapsedRealtime();
        if (p.getBoolean("shakeOn", false)) {
            SensorManager sm = getSystemService(SensorManager.class);
            Sensor sensor = sm.getDefaultSensor(Sensor.TYPE_GYROSCOPE);
            if (sensor == null) sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER);
            // De 12 rad/s (poco sensible) a 2 rad/s (muy sensible); 50% son 7 rad/s
            shakeThreshold = 12 - p.getInt("shakeSens", 50) * 0.1f;
            sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
        }
    }

    private void setUpAudio(boolean noise) throws Exception {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, FRAMES * 4) * 4;

        // setPrivacySensitive vive en el Builder, no en AudioRecord.
        // En modo solo interno no se marca sensible, para no quitarle prioridad a Discord.
        micRecord = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.MIC)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build())
                .setBufferSizeInBytes(size)
                .setPrivacySensitive(!internalOnly)
                .build();
        if (noise) denoiser = new Denoiser(Config.of(this).getInt("noiseStrength", 80) / 100f);

        if (Config.of(this).getInt("source", Config.BOTH) != Config.MIC_ONLY) {
        AudioPlaybackCaptureConfiguration config = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build();
        internalRecord = new AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(config)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                        .build())
                .setBufferSizeInBytes(size)
                .build();
        }

        MediaFormat af = MediaFormat.createAudioFormat("audio/mp4a-latm", RATE, 2);
        af.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
        af.setInteger(MediaFormat.KEY_BIT_RATE, 192000);
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, FRAMES * 4);
        audio = MediaCodec.createEncoderByType("audio/mp4a-latm");
        audio.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    }

    private void audioLoop() {
        short[] voice = new short[FRAMES], game = new short[FRAMES * 2], mix = new short[FRAMES * 2];
        micRecord.startRecording();
        if (internalRecord != null) internalRecord.startRecording();
        long first = System.nanoTime() / 1000, total = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!stopping) {
            int v = micRecord.read(voice, 0, voice.length);
            int g = internalRecord == null ? 0 : internalRecord.read(game, 0, game.length, AudioRecord.READ_NON_BLOCKING);
            if (v <= 0) break;
            cleanVoice(voice, v);
            if (denoiser != null) denoiser.apply(voice, v);
            int voiceLevel = rms(voice, v);
            // Con Discord ocupando el micrófono Android puede entregar silencio aquí;
            // en modo solo interno la boca sigue también el nivel del audio interno.
            level = internalOnly && g > 0 ? Math.max(voiceLevel, rms(game, g) / 2) : voiceLevel;
            if (paused) continue;
            for (int f = 0; f < v; f++) {
                for (int c = 0; c < 2; c++) {
                    int n = f * 2 + c;
                    float s = voice[f] * micGain + (n < g ? game[n] * internalGain : 0);
                    mix[n] = (short) Math.max(-32768, Math.min(32767, s));
                }
            }
            int in = audio.dequeueInputBuffer(10_000);
            if (in >= 0) {
                ByteBuffer b = audio.getInputBuffer(in);
                b.clear();
                b.order(ByteOrder.nativeOrder()).asShortBuffer().put(mix, 0, v * 2);
                audio.queueInputBuffer(in, 0, v * 4, first + total * 1_000_000 / RATE, 0);
            }
            total += v;
            drain(audio, info, false);
        }
        int in = audio.dequeueInputBuffer(100_000);
        if (in >= 0) {
            audio.queueInputBuffer(in, 0, 0, first + total * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            drain(audio, info, true);
        }
    }

    /**
     * Suaviza golpes y clicks de pantalla sin tocar la ganancia elegida:
     * pasa-altos ~110 Hz contra el golpe grave, límite de salto entre muestras
     * contra el click seco y puerta suave que baja el fondo cuando no hablas.
     */
    private void cleanVoice(short[] data, int n) {
        for (int i = 0; i < n; i++) {
            float x = data[i];
            float y = .985f * (hpOut + x - hpIn);
            hpIn = x;
            hpOut = y;
            float jump = y - lastSample;
            if (jump > 7000) y = lastSample + 7000;
            else if (jump < -7000) y = lastSample - 7000;
            lastSample = y;
            envelope = Math.max(Math.abs(y), envelope * .9999f);
            float target = envelope < 320 ? .35f : 1f;
            gateGain += (target - gateGain) * (target > gateGain ? .005f : .0005f);
            data[i] = (short) Math.max(-32768, Math.min(32767, y * gateGain));
        }
    }

    private void videoLoop() {
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!stopping) drain(video, info, false);
        video.signalEndOfInputStream();
        drain(video, info, true);
    }

    private void drain(MediaCodec codec, MediaCodec.BufferInfo info, boolean end) {
        boolean isVideo = codec == video;
        int waits = 0;
        while (true) {
            int out = codec.dequeueOutputBuffer(info, isVideo ? 10_000 : 0);
            if (out == MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (!end || ++waits > 200) return;
                SystemClock.sleep(5);
            } else if (out == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                synchronized (this) {
                    int track = muxer.addTrack(codec.getOutputFormat());
                    journal.format(isVideo, codec.getOutputFormat());
                    if (isVideo) videoTrack = track; else audioTrack = track;
                    if (videoTrack >= 0 && audioTrack >= 0) {
                        muxer.start();
                        muxing = true;
                    }
                }
            } else if (out >= 0) {
                ByteBuffer data = codec.getOutputBuffer(out);
                synchronized (this) {
                    boolean write = muxing && info.size > 0
                            && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0;
                    if (write && isVideo) {
                        if (needKey && (info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) != 0) needKey = false;
                        write = !paused && !needKey;
                        if (write) {
                            info.presentationTimeUs = Math.max(lastVideoPts + 1, info.presentationTimeUs - pausedTotal);
                            lastVideoPts = info.presentationTimeUs;
                        }
                    }
                    if (write) {
                        journal.sample(isVideo, data, info);
                        muxer.writeSampleData(isVideo ? videoTrack : audioTrack, data, info);
                    }
                }
                codec.releaseOutputBuffer(out, false);
                if ((info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) return;
            }
        }
    }

    private void finish() {
        if (!running || stopping) return;
        stopping = true;
        if (countdownStep != null) main.removeCallbacks(countdownStep);
        countdownStep = null;
        removeCountdown();
        getSystemService(SensorManager.class).unregisterListener(this);
        boolean saved = false;
        try {
            if (videoThread != null) videoThread.join(3000);
            if (audioThread != null) audioThread.join(3000);
            if (muxing) {
                muxer.stop();
                saved = true;
            }
        } catch (Exception e) {
            toast("Error al guardar: " + e.getMessage());
        }
        boolean failed = muxing && !saved;
        release();
        // Si no se pudo cerrar el MP4, la copia queda en "Dañados"
        if (journal != null) journal.close(failed);
        journal = null;
        if (uri != null) {
            if (saved) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Video.Media.IS_PENDING, 0);
                getContentResolver().update(uri, v, null, null);
                if (Config.of(this).getBoolean("popup", true)) popup(uri);
                else toast("Guardado en Movies/AlterEgo");
            } else if (!failed) {
                getContentResolver().delete(uri, null, null);
            }
            uri = null;
        }
        running = false;
        paused = false;
        level = 0;
        OverlayService.refresh();
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    /** Ventanita que abre el video recién grabado. */
    private void popup(Uri saved) {
        Intent view = new Intent(Intent.ACTION_VIEW).setDataAndType(saved, "video/mp4")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_GRANT_READ_URI_PERMISSION);
        if (!Settings.canDrawOverlays(this)) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel("done", "Grabación lista",
                    NotificationManager.IMPORTANCE_HIGH));
            nm.notify(3, new Notification.Builder(this, "done")
                    .setSmallIcon(android.R.drawable.presence_video_online)
                    .setContentTitle("Video guardado")
                    .setContentText("Toca para verlo")
                    .setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(this, 1, view, PendingIntent.FLAG_IMMUTABLE
                            | PendingIntent.FLAG_UPDATE_CURRENT))
                    .build());
            return;
        }
        android.content.Context app = getApplicationContext();
        WindowManager wm = app.getSystemService(WindowManager.class);
        float d = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout card = new android.widget.LinearLayout(app);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setPadding((int) (16 * d), (int) (6 * d), (int) (6 * d), (int) (6 * d));
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xF00B2233);
        g.setCornerRadius(40 * d);
        g.setStroke((int) (2 * d), 0xFF5FE1FF);
        card.setBackground(g);
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.y = (int) (48 * d);
        Runnable dismiss = () -> {
            if (card.isAttachedToWindow()) wm.removeViewImmediate(card);
        };
        TextView title = new TextView(app);
        title.setText("Video guardado");
        title.setTextColor(0xFFFFFFFF);
        card.addView(title);
        Intent rename = new Intent(app, RenameActivity.class).setData(saved).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String[] names = {"Ver", "Nombrar", "✕"};
        Intent[] actions = {view, rename, null};
        for (int k = 0; k < names.length; k++) {
            Intent action = actions[k];
            TextView button = new TextView(app);
            button.setText(names[k]);
            button.setTextColor(0xFF5FE1FF);
            button.setTextSize(15);
            button.setPadding((int) (12 * d), (int) (12 * d), (int) (12 * d), (int) (12 * d));
            button.setOnClickListener(v -> {
                dismiss.run();
                if (action == null) return;
                try {
                    app.startActivity(action);
                } catch (Exception e) {
                    Toast.makeText(app, "No se pudo abrir", Toast.LENGTH_SHORT).show();
                }
            });
            card.addView(button);
        }
        wm.addView(card, lp);
        main.postDelayed(dismiss, 10000);
    }

    private void release() {
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        try { if (micRecord != null) micRecord.release(); } catch (Exception ignored) { }
        try { if (internalRecord != null) internalRecord.release(); } catch (Exception ignored) { }
        // Solo se libera si el hilo de audio ya terminó de usarlo
        if (denoiser != null && (audioThread == null || !audioThread.isAlive())) denoiser.release();
        try { if (video != null) video.release(); } catch (Exception ignored) { }
        try { if (audio != null) audio.release(); } catch (Exception ignored) { }
        try { if (surface != null) surface.release(); } catch (Exception ignored) { }
        try { if (muxer != null) muxer.release(); } catch (Exception ignored) { }
        try { if (file != null) file.close(); } catch (Exception ignored) { }
        display = null; projection = null; micRecord = null; internalRecord = null; denoiser = null;
        video = null; audio = null; surface = null; muxer = null; file = null;
        videoThread = null; audioThread = null;
        muxing = false;
        videoTrack = audioTrack = -1;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    @Override public void onSensorChanged(SensorEvent e) {
        float x = e.values[0], y = e.values[1], z = e.values[2];
        float limit = e.sensor.getType() == Sensor.TYPE_GYROSCOPE ? shakeThreshold : shakeThreshold + 18;
        if (Math.sqrt(x * x + y * y + z * z) < limit) return;
        long now = SystemClock.elapsedRealtime();
        if (now - startedAt < 2000) return;
        // Dos sacudidas seguidas, para no detener por un golpe suelto
        if (now - lastShake > 800) lastShake = now;
        else if (now - lastShake > 200) finish();
    }

    @Override public void onAccuracyChanged(Sensor s, int accuracy) { }

    /** Número de bloques cuadrados, tipo pixel art, sin burbuja detrás. */
    static class PixelDigit extends android.view.View {
        private static final String[] DIGITS = {
                "111101101101111", "010110010010111", "111001111100111", "111001111001111",
                "101101111001001", "111100111001111", "111100111101111", "111001010010010",
                "111101111101111", "111101111001111"};
        private final android.graphics.Paint paint = new android.graphics.Paint();
        private int digit = 3;

        PixelDigit(android.content.Context c) { super(c); }

        void setDigit(int d) {
            digit = Math.max(0, Math.min(9, d));
            invalidate();
        }

        @Override protected void onDraw(android.graphics.Canvas c) {
            float block = Math.min(getWidth(), getHeight()) / 7f;
            float x0 = (getWidth() - block * 3) / 2, y0 = (getHeight() - block * 5) / 2;
            String pattern = DIGITS[digit];
            for (int pass = 0; pass < 2; pass++) {
                // Primera pasada: sombra magenta desplazada; segunda: número cian con borde oscuro
                paint.setColor(pass == 0 ? 0xFFFF3DD8 : 0xFF5FE1FF);
                float off = pass == 0 ? block * .18f : 0;
                for (int row = 0; row < 5; row++) {
                    for (int col = 0; col < 3; col++) {
                        if (pattern.charAt(row * 3 + col) != '1') continue;
                        float x = x0 + col * block + off, y = y0 + row * block + off;
                        c.drawRect(x, y, x + block, y + block, paint);
                    }
                }
            }
        }
    }
}
