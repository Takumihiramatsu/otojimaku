package jp.otojimaku.core;

/** 48kHz・ステレオの音を、認識に使う16kHz・モノラルにする。 */
public final class Downsample {
    private static final int TAPS = 63;
    private static final float[] FIR = new float[TAPS];

    static {
        double sum = 0;
        for (int i = 0; i < TAPS; i++) {
            double x = i - (TAPS - 1) / 2.0, c = 2 * 7300 / 48000.0;
            double w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (TAPS - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (TAPS - 1));
            double v = w * (x == 0 ? c : Math.sin(Math.PI * c * x) / (Math.PI * x));
            FIR[i] = (float) v;
            sum += v;
        }
        for (int i = 0; i < TAPS; i++) FIR[i] /= (float) sum;
    }

    private final float[] past = new float[TAPS - 1];

    /** @param stereo 左右交互の音 @param frames 左右の組の数（3の倍数） */
    public float[] add(short[] stereo, int frames) {
        float[] x = new float[past.length + frames];
        System.arraycopy(past, 0, x, 0, past.length);
        for (int i = 0; i < frames; i++) x[past.length + i] = (stereo[2 * i] + stereo[2 * i + 1]) / 65536f;
        float[] out = new float[frames / 3];
        for (int i = 0; i < out.length; i++) {
            float s = 0;
            for (int k = 0; k < TAPS; k++) s += FIR[k] * x[3 * i + k];
            out[i] = s;
        }
        System.arraycopy(x, frames, past, 0, past.length);
        return out;
    }
}
