package com.dantedml.grabadora;

import android.content.Context;
import android.media.*;

/** Lee el volumen del micrófono cuando no se está grabando. */
class Mic {
    private volatile boolean on;
    private volatile int level;
    private Thread thread;

    int level() {
        return RecorderService.running ? RecorderService.level : level;
    }

    /** Volumen en decibelios (de -90 a 0) con la ganancia elegida. */
    static int db(int rms, android.content.SharedPreferences p) {
        double value = rms * (p.getInt("gain", 20) / 10.0) / 32768.0;
        return value <= 0 ? -90 : (int) Math.max(-90, Math.min(0, 20 * Math.log10(value)));
    }

    @SuppressWarnings("MissingPermission")
    void start() {
        if (on) return;
        on = true;
        thread = new Thread(() -> {
            AudioRecord record = null;
            try {
                int size = Math.max(4096, AudioRecord.getMinBufferSize(16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT));
                // VOICE_RECOGNITION es la fuente pensada para escuchar la voz junto a otros usos del micrófono
                record = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, 16000,
                        AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size);
                record.startRecording();
                short[] data = new short[1024];
                while (on) {
                    int n = record.read(data, 0, data.length);
                    if (n <= 0) break;
                    level = RecorderService.rms(data, n);
                }
            } catch (Exception ignored) {
            } finally {
                if (record != null) record.release();
                // Si el micrófono falló, permite volver a intentarlo
                on = false;
            }
        });
        thread.start();
    }

    void stop() {
        on = false;
        level = 0;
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
