package com.dantedml.grabadora;

import android.content.Context;
import android.media.*;
import android.os.Process;

/** Lee el micrófono cuando no se está grabando, para mover el modelo y el medidor. */
class Mic {
    private volatile boolean on;
    private volatile int level, raw;
    private Thread thread;

    /** Volumen de la voz (0 si lo que suena no es voz). */
    int level() {
        return RecorderService.running ? RecorderService.level : level;
    }

    /** Volumen de todo lo que capta. */
    int raw() {
        return raw;
    }

    /** Volumen en decibelios (de -90 a 0) con la ganancia elegida. */
    static int db(int rms, android.content.SharedPreferences p) {
        double value = rms * (p.getInt("gain", 20) / 10.0) / 32768.0;
        return value <= 0 ? -90 : (int) Math.max(-90, Math.min(0, 20 * Math.log10(value)));
    }

    @SuppressWarnings("MissingPermission")
    void start(Context c) {
        if (on) return;
        on = true;
        AudioManager audio = c.getSystemService(AudioManager.class);
        thread = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
            AudioRecord record = null;
            Denoiser voice = null;
            try {
                int size = Math.max(9600, AudioRecord.getMinBufferSize(48000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                record = new AudioRecord(MediaRecorder.AudioSource.MIC, 48000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                voice = new Denoiser(false, 0);
                record.startRecording();
                short[] data = new short[Denoiser.FRAME];
                int blocks = 0;
                boolean playing = false;
                while (on) {
                    if (record.read(data, 0, data.length) < data.length) break;
                    // Si algo suena en el teléfono se le exige más al detector de voz
                    if (blocks++ % 50 == 0) playing = audio.isMusicActive();
                    voice.apply(data, 0, playing);
                    raw = voice.level;
                    level = voice.speech ? voice.level : 0;
                }
            } catch (Exception ignored) {
            } finally {
                if (record != null) record.release();
                if (voice != null) voice.release();
                // Si el micrófono falló, permite volver a intentarlo
                on = false;
            }
        });
        thread.start();
    }

    void stop() {
        on = false;
        level = raw = 0;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException ignored) { }
            thread = null;
        }
    }

    static String deviceName(Context c) {
        String name = "Micrófono del teléfono";
        for (AudioDeviceInfo d : c.getSystemService(AudioManager.class).getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_WIRED_HEADSET || t == AudioDeviceInfo.TYPE_USB_HEADSET
                    || t == AudioDeviceInfo.TYPE_USB_DEVICE) name = "Conectado: " + d.getProductName();
        }
        return name;
    }
}
