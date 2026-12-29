package com.dantedml.grabadora;

/**
 * Filtro del micrófono y detector de voz (48 kHz, bloques de 10 ms).
 * Siempre quita golpes graves y baja un poco lo que no es voz, incluido lo que se cuela de la
 * bocina. Con la reducción de ruido activada usa además RNNoise para limpiar la voz.
 */
class Denoiser {
    static final int FRAME = 480, DELAY = 2;

    static {
        System.loadLibrary("denoise");
    }

    private static native long create();
    private static native float process(long state, float[] frame);
    private static native void destroy(long state);

    private final long state = create();
    private final boolean strong;
    private final float wetAmount, closed;
    private final float[] work = new float[FRAME];
    private final float[][] dry = new float[DELAY + 1][FRAME], wet = new float[DELAY][FRAME];
    private final float[] reference = new float[30];
    private int block, voiced, loud, hold, quick;
    private float gain, noise = 150, coupling = 1;
    // Filtro pasa altos (110 Hz): quita los golpes en el teléfono y el retumbo sin tocar la voz
    private final double b0, b1, b2, a1, a2;
    private double x1, x2, y1, y2;

    /** Hay voz en el último bloque que entró, y su volumen. Lo usa la boca del modelo. */
    boolean speech;
    int level;

    /** strength de 0 a 1; solo cuenta si strong. */
    Denoiser(boolean strong, float strength) {
        this.strong = strong;
        wetAmount = .25f + .45f * strength;
        // Sin reducción de ruido solo se bajan 8 dB; con ella, de 14 a 36 dB
        closed = (float) Math.pow(10, -(strong ? 14 + 22 * strength : 8) / 20);
        gain = closed;
        double w = 2 * Math.PI * 110 / 48000, alpha = Math.sin(w) / Math.sqrt(2), cos = Math.cos(w);
        double a0 = 1 + alpha;
        b0 = (1 + cos) / 2 / a0;
        b1 = -(1 + cos) / a0;
        b2 = b0;
        a1 = -2 * cos / a0;
        a2 = (1 - alpha) / a0;
    }

    /**
     * Procesa FRAME muestras en el sitio, con un retraso de DELAY bloques.
     * game es el volumen del audio interno de este momento (0 si no se conoce).
     */
    void apply(short[] data, float game, boolean someSound) {
        float[] input = dry[block % (DELAY + 1)];
        double sum = 0;
        for (int i = 0; i < FRAME; i++) {
            double x = data[i];
            double y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2;
            x2 = x1;
            x1 = x;
            y2 = y1;
            y1 = y;
            input[i] = work[i] = (float) y;
            sum += y * y;
        }
        float rms = (float) Math.sqrt(sum / FRAME);
        float voice = process(state, work);
        System.arraycopy(work, 0, wet[block % DELAY], 0, FRAME);

        // Ruido de fondo: baja rápido y sube muy despacio
        noise = rms < noise ? noise + (rms - noise) * .3f : noise * 1.002f;
        noise = Math.max(15, Math.min(1500, noise));

        // Cuánto del audio del juego vuelve a entrar por el micrófono cuando suena por la bocina
        reference[block % reference.length] = game;
        float peak = 0;
        for (float r : reference) peak = Math.max(peak, r);
        if (peak > 300) {
            float ratio = rms / peak;
            coupling += (ratio - coupling) * (ratio < coupling ? .1f : .0007f);
        }
        float echo = peak > 300 ? Math.min(3000, coupling * peak * 2.5f) : 0;

        boolean sound = rms > Math.max(60, Math.max(noise * 3, echo));
        voiced = sound && voice > (someSound ? .6f : .4f) ? voiced + 1 : 0;
        // Voz muy fuerte aunque el detector dude (gritos); un toque en la pantalla dura menos
        loud = rms > Math.max(1500, Math.max(noise * 8, echo * 1.5f)) ? loud + 1 : 0;
        // Camino rápido para la boca: 30 ms seguidos claramente sobre el fondo
        quick = rms > Math.max(250, Math.max(noise * 4, echo * 1.4f)) ? quick + 1 : 0;
        speech = voiced >= 1 && (voiced >= 2 || voice > .5f) || loud >= 4 || quick >= 3 && voice > .2f;
        level = (int) rms;

        boolean open = strong ? voiced >= 2 || loud >= 4 || hold > 0 && sound && voice > .25f : sound;
        if (open) hold = strong ? 25 : 30;
        else if (hold > 0) hold--;
        float target = hold > 0 ? 1 : closed;
        // Abre en un bloque y cierra suave, para que no se oigan saltos de volumen
        float next = gain + (target - gain) * (target > gain ? .9f : .08f);

        // Sale el audio de hace DELAY bloques: el detector se adelanta al inicio de cada palabra.
        // RNNoise entrega con un bloque de retraso, así que su salida del bloque anterior coincide.
        float[] original = dry[(block + 1) % (DELAY + 1)];
        float[] clean = wet[(block + 1) % DELAY];
        // Hablando se mezcla como siempre; en las pausas sale solo el audio ya limpio
        float openness = Math.max(0, Math.min(1, (next - closed) / (1 - closed)));
        float mix = strong ? 1 - (1 - wetAmount) * openness : 0;
        for (int k = 0; k < FRAME; k++) {
            float g = gain + (next - gain) * k / FRAME;
            float s = original[k] * (1 - mix) + clean[k] * mix;
            data[k] = (short) Math.max(-32768, Math.min(32767, g * s));
        }
        gain = next;
        block++;
    }

    void release() {
        destroy(state);
    }
}
