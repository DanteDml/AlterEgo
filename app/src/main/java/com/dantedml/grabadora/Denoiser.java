package com.dantedml.grabadora;

/**
 * Reducción de ruido pensada para que la voz suene natural (48 kHz, bloques de 10 ms):
 * mientras hablas se conserva sobre todo tu voz original, y en los silencios se baja casi todo
 * (ventilador, respiración, toques en la pantalla) usando el detector de voz de RNNoise.
 */
class Denoiser {
    private static final int FRAME = 480, DELAY = 3;

    static {
        System.loadLibrary("denoise");
    }

    private static native long create();
    private static native float process(long state, float[] frame);
    private static native void destroy(long state);

    private final long state = create();
    private final float wetAmount, floor;
    private final float[] in = new float[FRAME], out = new float[FRAME], work = new float[FRAME];
    private final float[][] dry = new float[DELAY + 1][FRAME], wet = new float[DELAY][FRAME];
    private int position, block, voiced, hold;
    private float gain;
    // Filtro pasa altos (110 Hz): quita los golpes en el teléfono y el retumbo sin tocar la voz
    private final double b0, b1, b2, a1, a2;
    private double x1, x2, y1, y2;

    /** strength de 0 a 1. */
    Denoiser(float strength) {
        wetAmount = .15f + .45f * strength;
        floor = (float) Math.pow(10, -(8 + 26 * strength) / 20);
        gain = floor;
        double w = 2 * Math.PI * 110 / 48000, alpha = Math.sin(w) / Math.sqrt(2), cos = Math.cos(w);
        double a0 = 1 + alpha;
        b0 = (1 + cos) / 2 / a0;
        b1 = -(1 + cos) / a0;
        b2 = b0;
        a1 = -2 * cos / a0;
        a2 = (1 - alpha) / a0;
    }

    /** Filtra en el sitio, con un retraso fijo de unos 40 ms. */
    void apply(short[] data, int n) {
        for (int i = 0; i < n; i++) {
            double x = data[i];
            double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            in[position] = (float) y;
            data[i] = (short) Math.max(-32768, Math.min(32767, out[position]));
            if (++position == FRAME) {
                processBlock();
                position = 0;
            }
        }
    }

    private void processBlock() {
        System.arraycopy(in, 0, dry[block % (DELAY + 1)], 0, FRAME);
        System.arraycopy(in, 0, work, 0, FRAME);
        float voice = process(state, work);
        System.arraycopy(work, 0, wet[block % DELAY], 0, FRAME);

        // Se abre con 30 ms seguidos de voz (un toque dura menos) y aguanta 300 ms en las pausas
        voiced = voice > .6f ? voiced + 1 : 0;
        if (voiced >= 3) hold = 30;
        else if (hold > 0) hold--;
        if (hold > 0 && voice > .3f) hold = Math.max(hold, 20);
        float target = hold > 0 ? 1 : floor;
        float next = gain + (target - gain) * (target > gain ? .8f : .15f);

        // Se emite el audio de hace 3 bloques, así el detector se adelanta al inicio de cada palabra.
        // RNNoise entrega con un bloque de retraso: su salida de ese mismo momento es la de hace 2.
        float[] original = dry[(block + 1) % (DELAY + 1)];
        float[] clean = wet[(block + 1) % DELAY];
        for (int k = 0; k < FRAME; k++) {
            float g = gain + (next - gain) * k / FRAME;
            float speech = original[k] * (1 - wetAmount) + clean[k] * wetAmount;
            out[k] = g * speech + (1 - g) * floor * clean[k];
        }
        gain = next;
        block++;
    }

    void release() {
        destroy(state);
    }
}
