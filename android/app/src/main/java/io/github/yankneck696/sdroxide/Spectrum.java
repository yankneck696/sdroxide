package io.github.yankneck696.sdroxide;

/** Turns the IQ stream into waterfall lines and a signal level. No Android in here. */
final class Spectrum {
    static final int SIZE = 1024;
    private static final int LINES_PER_SECOND = 15;

    private final float[] window = new float[SIZE];
    private final float[] cos = new float[SIZE / 2];
    private final float[] sin = new float[SIZE / 2];
    private final float[] re = new float[SIZE];
    private final float[] im = new float[SIZE];
    private final double[] sum = new double[SIZE];
    private final double scale;
    private int filled;
    private int blocks;
    private int rate;

    Spectrum() {
        double energy = 0;
        for (int i = 0; i < SIZE; i++) {
            window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / SIZE));
            energy += window[i] * window[i];
        }
        for (int i = 0; i < SIZE / 2; i++) {
            cos[i] = (float) Math.cos(2 * Math.PI * i / SIZE);
            sin[i] = (float) -Math.sin(2 * Math.PI * i / SIZE);
        }
        // Makes the bins of a signal add up to its power, full scale being 0 dB.
        scale = 1 / (SIZE * energy);
    }

    /** Takes samples; returns a line of bin powers, lowest frequency first, when one is due. */
    double[] add(int newRate, float[] iq) {
        if (newRate != rate) {
            rate = newRate;
            filled = 0;
            blocks = 0;
            java.util.Arrays.fill(sum, 0);
        }
        double[] line = null;
        for (int i = 0; i + 1 < iq.length; i += 2) {
            re[filled] = iq[i] * window[filled];
            im[filled] = iq[i + 1] * window[filled];
            if (++filled < SIZE) continue;
            filled = 0;
            transform();
            for (int k = 0; k < SIZE; k++) sum[k] += re[k] * re[k] + im[k] * im[k];
            if (++blocks < Math.max(1, rate / SIZE / LINES_PER_SECOND)) continue;
            line = new double[SIZE];
            for (int k = 0; k < SIZE; k++) line[(k + SIZE / 2) % SIZE] = sum[k] * scale / blocks;
            java.util.Arrays.fill(sum, 0);
            blocks = 0;
        }
        return line;
    }

    private void transform() {
        for (int i = 1, j = 0; i < SIZE; i++) {
            int bit = SIZE >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= SIZE; len <<= 1) {
            int half = len / 2;
            int step = SIZE / len;
            for (int i = 0; i < SIZE; i += len) {
                for (int k = 0; k < half; k++) {
                    int p = i + k;
                    int q = p + half;
                    float wr = cos[k * step];
                    float wi = sin[k * step];
                    float xr = re[q] * wr - im[q] * wi;
                    float xi = re[q] * wi + im[q] * wr;
                    re[q] = re[p] - xr;
                    im[q] = im[p] - xi;
                    re[p] += xr;
                    im[p] += xi;
                }
            }
        }
    }

    /** The passband a mode usually has, in Hz either side of the dial. */
    static int[] passband(String mode) {
        switch (mode) {
            case "lsb": return new int[] {-2850, -150};
            case "digl": return new int[] {-3000, 0};
            case "digu": return new int[] {0, 3000};
            case "cw": return new int[] {-250, 250};
            case "am": case "sam": case "dsb": return new int[] {-4000, 4000};
            case "nfm": return new int[] {-6000, 6000};
            case "wfm": return new int[] {-90000, 90000};
            default: return new int[] {150, 2850};
        }
    }

    /** Power inside the passband in dB below full scale, or NaN if it is out of view. */
    static double level(double[] line, int rate, double centerHz, double dialHz, String mode) {
        int[] band = passband(mode);
        double bin = (double) rate / SIZE;
        int from = (int) Math.round((dialHz + band[0] - centerHz) / bin) + SIZE / 2;
        int to = (int) Math.round((dialHz + band[1] - centerHz) / bin) + SIZE / 2;
        if (to < 0 || from >= SIZE) return Double.NaN;
        double power = 1e-20;
        for (int k = Math.max(from, 0); k <= Math.min(to, SIZE - 1); k++) power += line[k];
        return 10 * Math.log10(power);
    }

    /** The narrowest rate that shows the dial, or 0 if none that suits a phone does. */
    static int rateFor(double centerHz, double dialHz) {
        double need = 2.2 * (Math.abs(dialHz - centerHz) + 3000);
        for (int r : new int[] {48000, 96000, 192000}) if (r >= need) return r;
        return 0;
    }
}
