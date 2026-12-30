package com.dantedml.grabadora;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.NoiseSuppressor;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.view.WindowManager;
import android.graphics.PixelFormat;
import android.provider.Settings;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

public class RecorderService extends Service implements SensorEventListener {
    static final String STOP = "stop", PAUSE = "pause", START_NOW = "startNow";
    static volatile boolean running, paused, counting;
    static volatile int level;
    // Reloj de la grabación, para el contador de la burbuja y de la app
    private static volatile long clockStart, clockPaused, clockPausedAt;

    /** Milisegundos grabados sin contar pausas; -1 mientras todavía no empieza. */
    static long elapsed() {
        if (!running || clockStart == 0) return -1;
        long now = paused ? clockPausedAt : SystemClock.elapsedRealtime();
        return now - clockStart - clockPaused;
    }

    static String clock(long ms) {
        long s = Math.max(0, ms) / 1000;
        return s >= 3600 ? String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
                : String.format(Locale.US, "%d:%02d", s / 60, s % 60);
    }

    private PixelNumber countdownView;
    private Runnable countdownStep;
    private Intent pending;
    private android.view.View skip;
    private boolean bluetooth;
    private long pausedTotal, pausedAt, lastVideoPts;
    private volatile boolean needKey;

    private static final int RATE = 48000;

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
    private AcousticEchoCanceler echo;
    private NoiseSuppressor suppressor;
    private volatile boolean headsetLive;
    private boolean hadHeadset;
    private Denoiser denoiser;
    private Journal journal;
    private float micGain, internalGain;
    private Thread videoThread;
    private AudioEngine engine;
    private boolean audioDone = true;
    private Uri uri;
    private final MediaCodec.BufferInfo audioInfo = new MediaCodec.BufferInfo();
    private ParcelFileDescriptor file;
    private long startedAt;
    // Agitar: [0] giroscopio, [1] aceleración
    private final float[] shakeThreshold = new float[2];
    private final float[][] lastPeak = new float[2][3];
    private final long[] peakAt = new long[2], firstPeak = new long[2];
    private final int[] peaks = new int[2];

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
        if (START_NOW.equals(i.getAction())) {
            startNow();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        running = true;
        stopping = false;
        paused = false;
        pausedTotal = 0;
        lastVideoPts = 0;
        needKey = true;
        clockStart = clockPaused = 0;
        int seconds = Config.of(this).getInt("countdown", 3);
        counting = seconds > 0;
        notifyRecording();
        OverlayService.refresh();
        pending = i;
        // Los audífonos tardan un momento en conectar su micrófono: se piden desde el principio
        bluetooth = Config.of(this).getBoolean("btMic", false) && Bluetooth.start(this);
        if (seconds > 0) {
            // Se deja que se cierre el diálogo antes del primer número, para que no vaya a tirones
            countdownStep = () -> countdown(i, seconds);
            main.postDelayed(countdownStep, 350);
        } else {
            countdown(i, seconds);
        }
        return START_NOT_STICKY;
    }

    private void countdown(Intent i, int seconds) {
        if (seconds <= 0) {
            removeCountdown();
            if (counting) {
                counting = false;
                Panel.update(this);
            }
            // Un instante para que desaparezcan el número y el diálogo de permiso
            countdownStep = () -> {
                try {
                    start(i);
                } catch (Exception e) {
                    toast("No se pudo grabar: " + e.getMessage());
                    finish();
                }
            };
            main.postDelayed(countdownStep, bluetooth && Config.of(this).getInt("countdown", 3) == 0 ? 1300 : 250);
            return;
        }
        if (Settings.canDrawOverlays(this)) {
            if (countdownView == null) {
                countdownView = new PixelNumber(this);
                int size = Math.round(190 * getResources().getDisplayMetrics().density);
                WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                        size, size, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                        PixelFormat.TRANSLUCENT);
                lp.alpha = .8f;
                getSystemService(WindowManager.class).addView(countdownView, lp);
            }
            countdownView.show(seconds);
            showSkip();
        } else {
            Toast.makeText(this, String.valueOf(seconds), Toast.LENGTH_SHORT).show();
        }
        countdownStep = () -> countdown(i, seconds - 1);
        main.postDelayed(countdownStep, 1000);
    }

    /** Botón para no esperar la cuenta regresiva. */
    private void showSkip() {
        if (skip != null) return;
        float d = getResources().getDisplayMetrics().density;
        android.widget.TextView button = new android.widget.TextView(this);
        button.setText("Empezar  ▶");
        button.setTextColor(0xFFFFFFFF);
        button.setTextSize(16);
        button.setPadding((int) (26 * d), (int) (11 * d), (int) (26 * d), (int) (11 * d));
        android.graphics.drawable.GradientDrawable g = new android.graphics.drawable.GradientDrawable();
        g.setColor(Icon.FILL);
        g.setCornerRadius(24 * d);
        g.setStroke((int) (1.5f * d), Icon.RIM);
        button.setBackground(g);
        button.setOnClickListener(v -> startNow());
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(-2, -2,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE, PixelFormat.TRANSLUCENT);
        lp.gravity = android.view.Gravity.CENTER;
        lp.y = (int) (130 * d);
        skip = button;
        getSystemService(WindowManager.class).addView(skip, lp);
    }

    private void startNow() {
        if (!counting || pending == null) return;
        if (countdownStep != null) main.removeCallbacks(countdownStep);
        countdown(pending, 0);
    }

    private void removeCountdown() {
        if (skip != null) getSystemService(WindowManager.class).removeViewImmediate(skip);
        skip = null;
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
            clockPaused += SystemClock.elapsedRealtime() - clockPausedAt;
            Bundle key = new Bundle();
            key.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0);
            video.setParameters(key);
        } else {
            pausedAt = now;
            paused = true;
            clockPausedAt = SystemClock.elapsedRealtime();
        }
        if (engine != null) engine.setPaused(paused);
        OverlayService.refresh();
        Panel.update(this);
    }

    static int rms(short[] data, int n) {
        long sum = 0;
        for (int k = 0; k < n; k++) sum += data[k] * data[k];
        return n > 0 ? (int) Math.sqrt(sum / (double) n) : 0;
    }

    private void notifyRecording() {
        startForeground(Panel.ID, Panel.build(this), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                | ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
    }

    @SuppressWarnings("deprecation")
    private void start(Intent i) throws Exception {
        SharedPreferences p = Config.of(this);
        int source = p.getInt("source", Config.BOTH);
        micGain = source == Config.INTERNAL_ONLY || source == Config.NONE ? 0 : p.getInt("mic", 100) / 100f;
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

        uri = Videos.create(this, "AlterEgo_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date()) + ".mp4");
        if (uri == null) throw new java.io.IOException("no se pudo crear el archivo");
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
            vf.setInteger(MediaFormat.KEY_PRIORITY, 0);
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

        // El micrófono de los audífonos ya viene filtrado y en calidad de llamada: un segundo filtro lo vuelve robótico
        setUpAudio(p.getBoolean("noise", false) && !bluetooth);

        video.start();
        audio.start();
        display = projection.createVirtualDisplay("grabadora", width, height, dm.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null);

        videoThread = new Thread(this::videoLoop);
        engine = new AudioEngine(micRecord, internalRecord, audio, denoiser, micGain, internalGain,
                end -> drain(audio, audioInfo, end));
        if (source == Config.BOTH && p.getBoolean("stream", false)) {
            engine.duckTo = 1 - p.getInt("duck", 50) / 100f;
        }
        // La boca tarda un instante en dibujarse: se retrasa igual el audio para que coincidan
        if (bluetooth) {
            engine.bluetooth(this::openMic, p.getInt("btSync", 200));
            if (OverlayService.modelShown) engine.delay = 120_000;
        } else if (OverlayService.modelShown) engine.delay = 60_000;
        videoThread.start();
        engine.start();
        if (bluetooth) main.postDelayed(this::confirmHeadset, 1800);

        startedAt = SystemClock.elapsedRealtime();
        clockStart = startedAt;
        OverlayService.refresh();
        Panel.update(this);
        hadHeadset = Bluetooth.connected(this);
        getSystemService(AudioManager.class).registerAudioDeviceCallback(devices, main);
        if (p.getBoolean("shakeOn", false)) {
            SensorManager sm = getSystemService(SensorManager.class);
            // Con 50 %: 3.3 rad/s de giro u 8 m/s² de sacudida
            int sens = p.getInt("shakeSens", 50);
            shakeThreshold[0] = 5.5f - sens * .045f;
            shakeThreshold[1] = 13 - sens * .1f;
            for (int type : new int[]{Sensor.TYPE_GYROSCOPE, Sensor.TYPE_LINEAR_ACCELERATION}) {
                Sensor sensor = sm.getDefaultSensor(type);
                if (sensor != null) sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME);
            }
        }
    }

    /** Dice qué micrófono quedó de verdad en uso. */
    private void confirmHeadset() {
        if (!running || micRecord == null) return;
        android.media.AudioDeviceInfo used = micRecord.getRoutedDevice();
        if (used != null && Bluetooth.headset(used)) toast("✔ Micrófono de " + used.getProductName() + " en uso");
        else toast("✖ No se usó el micrófono de los audífonos; graba con el del teléfono");
    }

    private void setUpAudio(boolean noise) throws Exception {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        // Medio segundo de margen en cada captura
        int size = Math.max(min * 4, RATE * 2);

        headsetLive = bluetooth;
        micRecord = openMic();
        denoiser = new Denoiser(noise, Config.of(this).getInt("noiseStrength", 60) / 100f);

        int source = Config.of(this).getInt("source", Config.BOTH);
        if (source != Config.MIC_ONLY && source != Config.NONE) {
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
        af.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, Denoiser.FRAME * 4);
        audio = MediaCodec.createEncoderByType("audio/mp4a-latm");
        audio.configure(af, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
    }

    /**
     * El micrófono según lo que haya conectado. El de los audífonos se abre como "llamada": sin eso
     * Android da por terminado el modo llamada a los pocos segundos y el Bluetooth empieza a cortarse.
     */
    private synchronized AudioRecord openMic() {
        int size = RATE * 2;
        releaseEffects();
        if (micRecord != null) {
            try { micRecord.stop(); } catch (Exception ignored) { }
            micRecord.release();
            micRecord = null;
        }
        if (!headsetLive) {
            micRecord = new AudioRecord(MediaRecorder.AudioSource.MIC,
                    RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
            return micRecord;
        }
        Bluetooth.start(this);
        AudioRecord.Builder builder = new AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_COMMUNICATION)
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(RATE)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build())
                .setBufferSizeInBytes(size);
        // Que no le quite el micrófono al chat de voz del juego
        if (Build.VERSION.SDK_INT >= 30) builder.setPrivacySensitive(false);
        micRecord = builder.build();
        android.media.AudioDeviceInfo headset = Bluetooth.input(this);
        if (headset != null) micRecord.setPreferredDevice(headset);
        // El eco no existe con audífonos y su cancelador corta la voz; el ruido, según tu interruptor
        int session = micRecord.getAudioSessionId();
        if (AcousticEchoCanceler.isAvailable()) {
            echo = AcousticEchoCanceler.create(session);
            if (echo != null) echo.setEnabled(false);
        }
        if (NoiseSuppressor.isAvailable()) {
            suppressor = NoiseSuppressor.create(session);
            if (suppressor != null) suppressor.setEnabled(Config.of(this).getBoolean("noise", false));
        }
        return micRecord;
    }

    private void releaseEffects() {
        if (echo != null) echo.release();
        if (suppressor != null) suppressor.release();
        echo = null;
        suppressor = null;
    }

    /** Avisa si los audífonos se desconectan a media grabación y sigue con el micrófono del teléfono. */
    private final AudioDeviceCallback devices = new AudioDeviceCallback() {
        @Override public void onAudioDevicesAdded(AudioDeviceInfo[] added) {
            main.removeCallbacks(deviceCheck);
            main.postDelayed(deviceCheck, 1500);
        }

        @Override public void onAudioDevicesRemoved(AudioDeviceInfo[] removed) {
            main.removeCallbacks(deviceCheck);
            main.postDelayed(deviceCheck, 700);
        }
    };

    private final Runnable deviceCheck = () -> {
        if (!running) return;
        boolean now = Bluetooth.connected(this);
        if (hadHeadset && !now) {
            headsetLive = false;
            if (bluetooth) {
                Bluetooth.stop(this);
                if (engine != null) engine.headset(false);
            }
            Bluetooth.warn(this, bluetooth
                    ? "Audífonos Bluetooth desconectados. Sigo grabando con el micrófono del teléfono"
                    : "Audífonos Bluetooth desconectados");
        } else if (!hadHeadset && now && bluetooth && Bluetooth.start(this)) {
            headsetLive = true;
            if (engine != null) engine.headset(true);
            toast("✔ Audífonos conectados de nuevo");
        }
        hadHeadset = now;
    };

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
        counting = false;
        getSystemService(SensorManager.class).unregisterListener(this);
        boolean saved = false;
        try {
            if (videoThread != null) videoThread.join(3000);
            if (engine != null) audioDone = engine.stop();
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
                Videos.publish(this, uri);
                if (Config.of(this).getBoolean("popup", true)) popup(uri);
                else toast("Guardado en " + Videos.folderName(this));
            } else if (!failed) {
                Videos.delete(this, uri);
            }
            uri = null;
        }
        running = false;
        paused = false;
        level = 0;
        Context app = getApplicationContext();
        new Thread(() -> Trash.purge(app)).start();
        clockStart = 0;
        stopForeground(STOP_FOREGROUND_REMOVE);
        OverlayService.refresh();
        Panel.update(this);
        stopSelf();
    }

    /** Ventanita que abre el video recién grabado. */
    private void popup(Uri saved) {
        Intent view = new Intent(this, PlayerActivity.class).setData(saved)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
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
        SavedCard.show(getApplicationContext(), saved, view);
    }

    private void release() {
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        getSystemService(AudioManager.class).unregisterAudioDeviceCallback(devices);
        main.removeCallbacks(deviceCheck);
        releaseEffects();
        try { if (micRecord != null) micRecord.release(); } catch (Exception ignored) { }
        try { if (internalRecord != null) internalRecord.release(); } catch (Exception ignored) { }
        // Solo se libera si el hilo de audio ya terminó de usarlo
        if (denoiser != null && audioDone) denoiser.release();
        try { if (video != null) video.release(); } catch (Exception ignored) { }
        try { if (audio != null) audio.release(); } catch (Exception ignored) { }
        try { if (surface != null) surface.release(); } catch (Exception ignored) { }
        try { if (muxer != null) muxer.release(); } catch (Exception ignored) { }
        try { if (file != null) file.close(); } catch (Exception ignored) { }
        if (bluetooth) Bluetooth.stop(this);
        bluetooth = false;
        display = null; projection = null; micRecord = null; internalRecord = null; denoiser = null;
        video = null; audio = null; surface = null; muxer = null; file = null;
        videoThread = null; engine = null; audioDone = true;
        muxing = false;
        videoTrack = audioTrack = -1;
    }

    private void toast(String s) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show();
    }

    /** Tres vaivenes seguidos en sentidos contrarios: así un giro o un golpe suelto no detienen. */
    @Override public void onSensorChanged(SensorEvent e) {
        int k = e.sensor.getType() == Sensor.TYPE_GYROSCOPE ? 0 : 1;
        float x = e.values[0], y = e.values[1], z = e.values[2];
        if (Math.sqrt(x * x + y * y + z * z) < shakeThreshold[k]) return;
        long now = SystemClock.elapsedRealtime();
        if (now - startedAt < 2000) return;
        float[] last = lastPeak[k];
        boolean back = x * last[0] + y * last[1] + z * last[2] < 0;
        // Cada cambio de sentido cuenta, aunque venga muy seguido (así son las sacudidas fuertes)
        if (peaks[k] == 0 || now - firstPeak[k] > 1500) {
            peaks[k] = 1;
            firstPeak[k] = now;
        } else if (back) {
            peaks[k]++;
        }
        last[0] = x;
        last[1] = y;
        last[2] = z;
        peakAt[k] = now;
        if (peaks[k] >= 3) finish();
    }

    @Override public void onAccuracyChanged(Sensor s, int accuracy) { }
}
