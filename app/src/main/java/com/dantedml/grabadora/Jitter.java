package com.dantedml.grabadora;

/**
 * Colchón entre una fuente de audio irregular (como un micrófono Bluetooth) y el reloj de la
 * grabación. Siempre entrega un bloque: si la fuente se atrasa, funde a silencio y se rellena; si
 * su reloj va un poco más rápido o lento, lo corrige sin que se note (máximo 0.4 %). Así el
 * retraso es siempre el mismo y nunca se acumula.
 */
class Jitter {
    private static final int RATE = 48000;
    private final int channels, size = RATE * 4;
    /** Veces que se quedó sin audio y veces que tuvo que saltarse lo atrasado. */
    int underruns, skips;
    private final short[] ring;
    private long written;
    private double position, average;
    private int target;
    private boolean primed;

    Jitter(int channels, int target) {
        this.channels = channels;
        this.target = target;
        ring = new short[size * channels];
    }

    /** Cambia el retraso deseado (en muestras); se vuelve a llenar antes de seguir. */
    synchronized void retarget(int value) {
        target = value;
        primed = false;
    }

    synchronized void write(short[] data) {
        for (int i = 0; i < data.length / channels; i++) {
            int at = (int) (written % size);
            for (int c = 0; c < channels; c++) ring[at * channels + c] = data[i * channels + c];
            written++;
        }
    }

    /** Llena out con el siguiente bloque. late: la mezcla va atrasada y no hay que tirar lo pendiente. */
    synchronized void read(short[] out, boolean late) {
        int frames = out.length / channels;
        double fill = written - position;
        boolean fadeIn = false;
        // Recién empezado, después de un corte o con demasiado acumulado: se salta al punto justo
        if (!primed || fill > target + (late ? RATE * 2 : RATE / 4)) {
            if (primed) skips++;
            if (fill < target) {
                java.util.Arrays.fill(out, (short) 0);
                return;
            }
            position = written - target;
            fill = average = target;
            primed = fadeIn = true;
        }
        average += (fill - average) * .02;
        double step = 1 + Math.max(-.004, Math.min(.004, (average - target) / RATE * .05));
        if (fill < frames * step + 2) {
            // Se acabó: lo que queda baja suave a cero para que no truene
            int left = Math.max(0, (int) fill);
            for (int i = 0; i < frames; i++) {
                for (int c = 0; c < channels; c++) {
                    out[i * channels + c] = i < left
                            ? (short) (sample((long) position + i, c) * (1 - (float) i / left)) : 0;
                }
            }
            position = written;
            primed = false;
            underruns++;
            return;
        }
        for (int i = 0; i < frames; i++) {
            long whole = (long) position;
            float part = (float) (position - whole);
            float gain = fadeIn ? (float) i / frames : 1;
            for (int c = 0; c < channels; c++) {
                float a = sample(whole, c), b = sample(whole + 1, c);
                out[i * channels + c] = (short) ((a + (b - a) * part) * gain);
            }
            position += step;
        }
    }

    private short sample(long frame, int c) {
        return ring[(int) (frame % size) * channels + c];
    }
}
