package com.dantedml.grabadora;

import android.media.AudioRecord;
import android.media.MediaCodec;
import android.os.Process;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * Audio de la grabación. Cada fuente se lee en su propio hilo para no perder muestras aunque el
 * juego ocupe el procesador, y un tercer hilo las filtra, mezcla y codifica.
 */
class AudioEngine {
    interface Output { void drain(boolean end); }

    private static final int RATE = 48000, FRAME = Denoiser.FRAME;

    private final AudioRecord mic, game;
    private final MediaCodec codec;
    private final Denoiser filter;
    private final Output output;
    private final float micGain, gameGain;
    private final ArrayBlockingQueue<short[]> micQueue = new ArrayBlockingQueue<>(300),
            gameQueue = new ArrayBlockingQueue<>(300);
    private Thread micThread, gameThread, mixThread;
    private volatile boolean stopping;
    private volatile long pausedTotal, pausedAt;
    private volatile boolean paused;
    private float limit = 1;
    // Detector aparte para la boca del modelo: corre en cuanto llega el micrófono, sin esperar la mezcla
    private final Denoiser mouth = new Denoiser(false, 0);
    private volatile float heardNow;
    /** Bloques extra que se atrasa el juego para compensar un micrófono que llega tarde (Bluetooth). */
    int lateMic;
    /** Microsegundos que se atrasa el audio respecto al video. */
    long delay;

    AudioEngine(AudioRecord mic, AudioRecord game, MediaCodec codec, Denoiser filter,
                float micGain, float gameGain, Output output) {
        this.mic = mic;
        this.game = game;
        this.codec = codec;
        this.filter = filter;
        this.micGain = micGain;
        this.gameGain = gameGain;
        this.output = output;
    }

    void start() {
        mic.startRecording();
        if (game != null) game.startRecording();
        micThread = capture(mic, 1, micQueue);
        if (game != null) gameThread = capture(game, 2, gameQueue);
        mixThread = new Thread(this::mix);
        mixThread.start();
    }

    void setPaused(boolean value) {
        long now = System.nanoTime() / 1000;
        if (value) pausedAt = now;
        else pausedTotal += now - pausedAt;
        paused = value;
    }

    private Thread capture(AudioRecord record, int channels, ArrayBlockingQueue<short[]> queue) {
        Thread t = new Thread(() -> {
            Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
            while (!stopping) {
                short[] data = new short[FRAME * channels];
                int filled = 0;
                while (filled < data.length && !stopping) {
                    int n = record.read(data, filled, data.length - filled);
                    if (n <= 0) return;
                    filled += n;
                }
                queue.offer(data);
                if (channels == 1) {
                    mouth.apply(data.clone(), heardNow, false);
                    RecorderService.level = mouth.speech ? mouth.level : 0;
                }
            }
        });
        t.start();
        return t;
    }

    private void mix() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] silence = new short[FRAME * 2], mixed = new short[FRAME * 2];
        short[][] gameDelay = new short[Denoiser.DELAY + lateMic][];
        float[] sum = new float[FRAME * 2];
        long base = 0, total = 0, blocks = 0;
        boolean stalled = false;
        float heard = 0;
        try {
            while (!stopping) {
                short[] voice = micQueue.poll(100, TimeUnit.MILLISECONDS);
                if (voice == null) continue;
                filter.apply(voice, heard, false);
                short[] internal = null;
                if (game != null) {
                    // Si se acumuló de más, se descarta lo viejo para que no se desfase
                    while (gameQueue.size() > micQueue.size() + 8) gameQueue.poll();
                    // Si el juego deja de entregar audio, no se le espera para no atrasar el micrófono
                    // Con atraso acumulado tampoco se espera: así nunca se van juntando segundos de retraso
                    internal = stalled || micQueue.size() > 4 ? gameQueue.poll()
                            : gameQueue.poll(30, TimeUnit.MILLISECONDS);
                    stalled = internal == null;
                }
                if (internal == null) internal = silence;
                heard = 0;
                if (internal != silence) {
                    double squares = 0;
                    for (short s : internal) squares += s * s;
                    heard = (float) Math.sqrt(squares / internal.length);
                }
                heardNow = heard;

                // El juego se retrasa lo mismo que el filtro retrasa al micrófono
                int slot = (int) (blocks++ % gameDelay.length);
                short[] ready = gameDelay[slot] == null ? silence : gameDelay[slot];
                gameDelay[slot] = internal;
                if (paused) continue;

                long now = System.nanoTime() / 1000;
                if (base == 0) base = now - (FRAME * (1 + gameDelay.length) * 1_000_000L / RATE) + delay;
                // Si aun así se perdieron muestras, se rellena el hueco y el audio no se adelanta
                long behind = (now + delay - base - pausedTotal) * RATE / 1_000_000 - total;
                if (behind > RATE / 4 && micQueue.isEmpty()) {
                    for (long missing = behind - FRAME * 4; missing >= FRAME; missing -= FRAME) {
                        encode(silence, base + total * 1_000_000 / RATE);
                        total += FRAME;
                    }
                }

                float peak = 0;
                for (int n = 0; n < FRAME * 2; n++) {
                    sum[n] = voice[n / 2] * micGain + ready[n] * gameGain;
                    peak = Math.max(peak, Math.abs(sum[n]));
                }
                // Limitador: baja un poco el volumen en vez de recortar y saturar
                float target = peak > 30000 ? 30000 / peak : 1;
                float next = target < limit ? target : limit + (target - limit) * .05f;
                for (int n = 0; n < FRAME * 2; n++) {
                    float g = n < 96 ? limit + (next - limit) * n / 96 : next;
                    mixed[n] = (short) Math.max(-32768, Math.min(32767, sum[n] * g));
                }
                limit = next;
                encode(mixed, base + total * 1_000_000 / RATE);
                total += FRAME;
            }
        } catch (InterruptedException ignored) { }
        int in = codec.dequeueInputBuffer(100_000);
        if (in >= 0) {
            codec.queueInputBuffer(in, 0, 0, base + total * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            output.drain(true);
        }
    }

    private void encode(short[] data, long time) {
        for (int tries = 0; tries < 20; tries++) {
            int in = codec.dequeueInputBuffer(5_000);
            if (in >= 0) {
                ByteBuffer b = codec.getInputBuffer(in);
                b.clear();
                b.order(ByteOrder.nativeOrder()).asShortBuffer().put(data);
                codec.queueInputBuffer(in, 0, data.length * 2, time, 0);
                break;
            }
            output.drain(false);
        }
        output.drain(false);
    }

    /** Detiene los hilos; devuelve true si ya nadie usa los micrófonos ni el filtro. */
    boolean stop() {
        stopping = true;
        // Detener la captura desbloquea las lecturas
        try { mic.stop(); } catch (Exception ignored) { }
        try { if (game != null) game.stop(); } catch (Exception ignored) { }
        boolean done = true;
        for (Thread t : new Thread[]{micThread, gameThread, mixThread}) {
            if (t == null) continue;
            try { t.join(3000); } catch (InterruptedException ignored) { }
            done &= !t.isAlive();
        }
        if (micThread == null || !micThread.isAlive()) mouth.release();
        return done;
    }
}
