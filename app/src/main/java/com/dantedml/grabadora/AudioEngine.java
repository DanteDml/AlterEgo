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
    /** Vuelve a abrir el micrófono (se cayó, o cambiaron los audífonos). */
    interface Opener { AudioRecord open(); }

    private static final int RATE = 48000, FRAME = Denoiser.FRAME;

    private volatile AudioRecord mic;
    private final AudioRecord game;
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
    /** Microsegundos que se atrasa el audio respecto al video. */
    long delay;
    /** Volumen que le queda al audio interno mientras hablas (modo streaming); 1 = no baja. */
    float duckTo = 1;
    private float duck = 1;
    private int duckHold, spoken;

    // Modo Bluetooth: la grabación sigue su propio reloj y el micrófono no puede frenarla
    private static final int CUSHION = RATE * 3 / 10;
    // Para el informe
    private int waits, lost, reopened, latest;
    private long queued, firstAt, lastAt;
    private Opener opener;
    private int sync;
    private Jitter micBuffer, gameBuffer;
    private volatile boolean reopen;

    // Estado de la mezcla
    private short[][] gameDelay;
    private final float[] sum = new float[FRAME * 2];
    private final short[] silence = new short[FRAME * 2], mixed = new short[FRAME * 2];
    private long base, total, blocks;
    private float heard;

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

    /** Usa el reloj propio; syncMs es cuánto tarda en llegar la voz por Bluetooth. */
    void bluetooth(Opener opener, int syncMs) {
        this.opener = opener;
        sync = syncMs * (RATE / 1000);
        micBuffer = new Jitter(1, CUSHION);
        gameBuffer = new Jitter(2, CUSHION + sync);
    }

    /** Cambió el micrófono: con audífonos (llega tarde) o el del teléfono. */
    void headset(boolean connected) {
        if (micBuffer == null) return;
        micBuffer.retarget(connected ? CUSHION : CUSHION + sync);
        reopen = true;
    }

    void start() {
        gameDelay = new short[Denoiser.DELAY][];
        mic.startRecording();
        if (game != null) game.startRecording();
        if (micBuffer != null) {
            micThread = new Thread(this::captureHeadset);
            micThread.start();
        } else {
            micThread = capture(mic, 1, micQueue);
        }
        if (game != null) gameThread = capture(game, 2, gameQueue);
        mixThread = new Thread(micBuffer != null ? this::mixByClock : this::mix);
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
                if (channels == 2 && gameBuffer != null) gameBuffer.write(data);
                else queue.offer(data);
                if (channels == 1) listen(data);
            }
        });
        t.start();
        return t;
    }

    private void listen(short[] data) {
        mouth.apply(data.clone(), heardNow, false);
        RecorderService.level = mouth.speech ? mouth.level : 0;
    }

    /**
     * Lee el micrófono de los audífonos sin quedarse esperando. Si deja de entregar, da error o
     * solo manda silencio digital, lo vuelve a abrir.
     */
    private void captureHeadset() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        short[] data = new short[FRAME];
        int filled = 0;
        long opened = System.nanoTime(), last = opened, sound = opened;
        while (!stopping) {
            int n = mic.read(data, filled, FRAME - filled, AudioRecord.READ_NON_BLOCKING);
            long now = System.nanoTime();
            if (n > 0) {
                last = now;
                filled += n;
                if (filled == FRAME) {
                    filled = 0;
                    for (short s : data) {
                        if (s != 0) {
                            sound = now;
                            break;
                        }
                    }
                    micBuffer.write(data);
                    listen(data);
                }
            } else {
                try { Thread.sleep(4); } catch (InterruptedException e) { return; }
            }
            boolean broken = n < 0 || now - last > 1_500_000_000L || now - sound > 5_000_000_000L;
            if (reopen || broken && now - opened > 3_000_000_000L) {
                reopen = false;
                filled = 0;
                try {
                    AudioRecord next = opener.open();
                    next.startRecording();
                    mic = next;
                } catch (Exception e) {
                    // Se reintenta en unos segundos
                }
                reopened++;
                opened = last = sound = System.nanoTime();
            }
        }
    }

    private void mix() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        boolean stalled = false;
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
                short[] ready = delayed(internal);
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
                write(voice, ready);
            }
        } catch (InterruptedException ignored) { }
        finishStream();
    }

    /** Un bloque cada 10 ms pase lo que pase: nada se corta, se adelanta ni se acumula. */
    private void mixByClock() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        long start = System.nanoTime(), tick = 0;
        long behind = (CUSHION + sync) * 1_000_000_000L / RATE, block = FRAME * 1_000_000_000L / RATE;
        base = start / 1000 + delay;
        short[] voice = new short[FRAME], internal = new short[FRAME * 2];
        long remaining = -1;
        while (true) {
            if (!stopping) {
                if (System.nanoTime() < start + behind + (tick + 1) * block) {
                    try { Thread.sleep(3); } catch (InterruptedException e) { break; }
                    continue;
                }
            } else {
                // Al detener, se vacía lo que quedaba en el colchón
                if (remaining < 0) remaining = behind / block;
                if (remaining-- == 0) break;
            }
            tick++;
            int delayMs = stopping ? 0 : (int) ((System.nanoTime() - (start + behind + tick * block)) / 1_000_000);
            latest = Math.max(latest, delayMs);
            micBuffer.read(voice, delayMs > 100);
            short[] data = voice.clone();
            filter.apply(data, heard, false);
            if (game != null) gameBuffer.read(internal, delayMs > 100);
            short[] ready = delayed(game != null ? internal.clone() : null);
            if (!paused) write(data, ready);
        }
        finishStream();
    }

    /** El juego se retrasa lo mismo que el filtro retrasa al micrófono. */
    private short[] delayed(short[] internal) {
        if (internal == null) internal = silence;
        heard = 0;
        if (internal != silence) {
            double squares = 0;
            for (short s : internal) squares += s * s;
            heard = (float) Math.sqrt(squares / internal.length);
        }
        heardNow = heard;
        int slot = (int) (blocks++ % gameDelay.length);
        short[] ready = gameDelay[slot] == null ? silence : gameDelay[slot];
        gameDelay[slot] = internal;
        return ready;
    }

    private void write(short[] voice, short[] ready) {
        // Modo streaming: el juego baja mientras hablas y sube suave al callar
        // Solo cuenta una voz clara y sostenida: los botones y golpes no lo activan
        spoken = filter.speech && filter.probability > .7f ? spoken + 1 : 0;
        if (spoken >= 5 && micGain > 0) duckHold = 70;
        else if (duckHold > 0) duckHold--;
        float goal = duckHold > 0 ? duckTo : 1;
        float ducked = duck + (goal - duck) * (goal < duck ? .15f : .025f);

        float peak = 0;
        for (int n = 0; n < FRAME * 2; n++) {
            float game = duck + (ducked - duck) * n / (FRAME * 2);
            sum[n] = voice[n / 2] * micGain + ready[n] * gameGain * game;
            peak = Math.max(peak, Math.abs(sum[n]));
        }
        duck = ducked;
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

    private void finishStream() {
        int in = codec.dequeueInputBuffer(100_000);
        if (in >= 0) {
            codec.queueInputBuffer(in, 0, 0, base + total * 1_000_000 / RATE, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            output.drain(true);
        }
    }

    /**
     * Entrega un bloque al codificador. Se insiste hasta que entre: cada bloque perdido adelanta
     * el audio respecto a la imagen, y el desfase se va sumando.
     */
    private void encode(short[] data, long time) {
        boolean sent = false;
        for (int tries = 0; tries < (stopping ? 100 : 1000); tries++) {
            int in = codec.dequeueInputBuffer(5_000);
            if (in >= 0) {
                ByteBuffer b = codec.getInputBuffer(in);
                b.clear();
                b.order(ByteOrder.nativeOrder()).asShortBuffer().put(data);
                codec.queueInputBuffer(in, 0, data.length * 2, time, 0);
                sent = true;
                break;
            }
            waits++;
            output.drain(false);
        }
        if (sent) {
            queued++;
            if (firstAt == 0) firstAt = time;
            lastAt = time;
        } else lost++;
        output.drain(false);
    }

    /** Resumen de cómo le fue al audio, para saber qué pasó si algo se oye mal. */
    String report() {
        String s = (micBuffer != null ? "Con Bluetooth" : "Sin Bluetooth")
                + "\nAudio guardado: " + queued / 100 + " s de " + (lastAt - firstAt) / 1_000_000 + " s"
                + "\nEsperas del codificador: " + waits + " · bloques perdidos: " + lost;
        if (micBuffer != null) {
            s += "\nMayor atraso de la mezcla: " + latest + " ms"
                    + "\nMicrófono sin datos: " + micBuffer.underruns + " · saltos: " + micBuffer.skips
                    + " · reaperturas: " + reopened
                    + "\nAudio interno sin datos: " + gameBuffer.underruns + " · saltos: " + gameBuffer.skips;
        }
        return s;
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
