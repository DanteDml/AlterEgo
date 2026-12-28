package com.dantedml.grabadora;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.*;
import android.hardware.display.DisplayManager;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.audiofx.NoiseSuppressor;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.Surface;
import android.widget.Toast;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

public class RecorderService extends Service implements SensorEventListener {
    static final String STOP = "stop";
    static volatile boolean running;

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
    private NoiseSuppressor suppressor;
    private float micGain, internalGain;
    private Thread videoThread, audioThread;
    private Uri uri;
    private ParcelFileDescriptor file;
    private long startedAt, lastShake;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || STOP.equals(i.getAction())) {
            finish();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        running = true;
        stopping = false;
        notifyRecording();
        try {
            start(i);
        } catch (Exception e) {
            toast("No se pudo grabar: " + e.getMessage());
            finish();
        }
        return START_NOT_STICKY;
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
        SharedPreferences p = getSharedPreferences("config", MODE_PRIVATE);
        micGain = p.getInt("mic", 200) / 100f;
        internalGain = p.getInt("internal", 20) / 100f;

        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        projection = m.getMediaProjection(i.getIntExtra("result", 0), (Intent) i.getParcelableExtra("data"));
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { finish(); }
        }, main);

        DisplayMetrics dm = new DisplayMetrics();
        getSystemService(DisplayManager.class).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(dm);
        int shortSide = Math.min(dm.widthPixels, dm.heightPixels);
        int longSide = Math.max(dm.widthPixels, dm.heightPixels);
        int h = Math.min(i.getIntExtra("res", 1080), shortSide);
        int w = Math.round(h * (float) longSide / shortSide / 16) * 16;
        h = h / 8 * 8;
        boolean landscape = p.getInt("orientation", 0) == 0;
        int width = landscape ? w : h, height = landscape ? h : w;
        int fps = i.getIntExtra("fps", 60);

        ContentValues values = new ContentValues();
        values.put(MediaStore.Video.Media.DISPLAY_NAME, "grabacion_" + System.currentTimeMillis() + ".mp4");
        values.put(MediaStore.Video.Media.MIME_TYPE, "video/mp4");
        values.put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/MiGrabadora");
        values.put(MediaStore.Video.Media.IS_PENDING, 1);
        uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values);
        file = getContentResolver().openFileDescriptor(uri, "rw");
        muxer = new MediaMuxer(file.getFileDescriptor(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);

        MediaFormat vf = MediaFormat.createVideoFormat("video/avc", width, height);
        vf.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
        vf.setInteger(MediaFormat.KEY_BIT_RATE, p.getInt("bitrate", 16) * 1_000_000);
        vf.setInteger(MediaFormat.KEY_FRAME_RATE, fps);
        vf.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
        vf.setFloat("max-fps-to-encoder", fps);
        vf.setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 1_000_000 / fps);
        video = MediaCodec.createEncoderByType("video/avc");
        video.configure(vf, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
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
        if (p.getBoolean("shake", true)) {
            SensorManager sm = getSystemService(SensorManager.class);
            sm.registerListener(this, sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER), SensorManager.SENSOR_DELAY_UI);
        }
    }

    private void setUpAudio(boolean noise) throws Exception {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, FRAMES * 4) * 4;

        micRecord = new AudioRecord(noise ? MediaRecorder.AudioSource.VOICE_RECOGNITION : MediaRecorder.AudioSource.MIC,
                RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
        if (noise && NoiseSuppressor.isAvailable()) {
            suppressor = NoiseSuppressor.create(micRecord.getAudioSessionId());
            if (suppressor != null) suppressor.setEnabled(true);
        }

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
        internalRecord.startRecording();
        long first = System.nanoTime() / 1000, total = 0;
        MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        while (!stopping) {
            int v = micRecord.read(voice, 0, voice.length);
            int g = internalRecord.read(game, 0, game.length, AudioRecord.READ_NON_BLOCKING);
            if (v <= 0) break;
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
                    if (isVideo) videoTrack = track; else audioTrack = track;
                    if (videoTrack >= 0 && audioTrack >= 0) {
                        muxer.start();
                        muxing = true;
                    }
                }
            } else if (out >= 0) {
                ByteBuffer data = codec.getOutputBuffer(out);
                synchronized (this) {
                    if (muxing && info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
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
        release();
        if (uri != null) {
            if (saved) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.Video.Media.IS_PENDING, 0);
                getContentResolver().update(uri, v, null, null);
                toast("Guardado en Movies/MiGrabadora");
            } else {
                getContentResolver().delete(uri, null, null);
            }
            uri = null;
        }
        running = false;
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void release() {
        try { if (display != null) display.release(); } catch (Exception ignored) { }
        try { if (projection != null) projection.stop(); } catch (Exception ignored) { }
        try { if (micRecord != null) micRecord.release(); } catch (Exception ignored) { }
        try { if (internalRecord != null) internalRecord.release(); } catch (Exception ignored) { }
        try { if (suppressor != null) suppressor.release(); } catch (Exception ignored) { }
        try { if (video != null) video.release(); } catch (Exception ignored) { }
        try { if (audio != null) audio.release(); } catch (Exception ignored) { }
        try { if (surface != null) surface.release(); } catch (Exception ignored) { }
        try { if (muxer != null) muxer.release(); } catch (Exception ignored) { }
        try { if (file != null) file.close(); } catch (Exception ignored) { }
        display = null; projection = null; micRecord = null; internalRecord = null; suppressor = null;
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
        if (Math.sqrt(x * x + y * y + z * z) < 27) return;
        long now = SystemClock.elapsedRealtime();
        if (now - startedAt < 2000) return;
        // Dos sacudidas seguidas, para no detener por un golpe suelto
        if (now - lastShake > 150 && now - lastShake < 1000) finish();
        lastShake = now;
    }

    @Override public void onAccuracyChanged(Sensor s, int accuracy) { }
}
