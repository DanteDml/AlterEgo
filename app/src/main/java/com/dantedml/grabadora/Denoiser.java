package com.dantedml.grabadora;

/** Reducción de ruido con RNNoise (48 kHz, bloques de 480 muestras). */
class Denoiser {
    private static final int FRAME = 480;

    static {
        System.loadLibrary("denoise");
    }

    private static native long create();
    private static native void process(long state, float[] frame);
    private static native void destroy(long state);

    private final long state = create();
    private final float mix;
    private final float[] in = new float[FRAME], out = new float[FRAME], previous = new float[FRAME],
            work = new float[FRAME];
    private int position;

    /** strength: 0 = voz original, 1 = filtro completo.
     *  Nunca se usa el filtro al 100%: dejar algo de voz original evita el sonido robótico. */
    Denoiser(float strength) {
        mix = .2f + .6f * Math.max(0, Math.min(1, strength));
    }

    /** Filtra en el sitio, con un retraso fijo de 10 ms por bloque. */
    void apply(short[] data, int n) {
        for (int i = 0; i < n; i++) {
            in[position] = data[i];
            data[i] = (short) Math.max(-32768, Math.min(32767, out[position]));
            if (++position == FRAME) {
                System.arraycopy(in, 0, work, 0, FRAME);
                process(state, work);
                // RNNoise devuelve el audio un bloque después: se mezcla con el original de ese momento
                for (int k = 0; k < FRAME; k++) out[k] = work[k] * mix + previous[k] * (1 - mix);
                System.arraycopy(in, 0, previous, 0, FRAME);
                position = 0;
            }
        }
    }

    void release() {
        destroy(state);
    }
}
