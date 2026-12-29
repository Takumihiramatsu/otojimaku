package jp.otojimaku.core;

import java.util.Arrays;

/**
 * 倍速再生の音を、元の長さに伸ばし直す（効果音の判定用）。
 * 声用の Stretch は同じ波形を繰り返すので、雨や車のような雑音に、ないはずの高さが付いてしまう。
 * こちらは音の高さごとの強さの動きだけをゆっくりにするので、雑音の質感が残る（位相ボコーダー）。16kHz・モノラル用。
 */
public final class Spread {
    private static final int N = 512;
    private static final int HOP = N / 4;

    private final float[] window = new float[N];
    private final double[] cos = new double[N / 2], sin = new double[N / 2];
    private final double[] re = new double[N], im = new double[N];
    private final double[] ar = new double[N / 2 + 1], ai = new double[N / 2 + 1], angle = new double[N / 2 + 1];
    private final double[] power = new double[N / 2 + 1], phase = new double[N / 2 + 1], fresh = new double[N / 2 + 1];
    private final float[] sum = new float[N];
    private float[] in = new float[16000];
    private int size;
    private double at = HOP;   // 次に取り出す場所
    private boolean begun;

    public Spread() {
        for (int i = 0; i < N; i++) window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / N));
        for (int i = 0; i < N / 2; i++) {
            cos[i] = Math.cos(2 * Math.PI * i / N);
            sin[i] = -Math.sin(2 * Math.PI * i / N);
        }
    }

    /** @param speed この音の再生速度（2なら、2倍の長さにして返す） */
    public float[] add(float[] chunk, double speed) {
        speed = Math.max(0.5, speed);
        if (size + chunk.length > in.length) in = Arrays.copyOf(in, Math.max(in.length * 2, size + chunk.length));
        System.arraycopy(chunk, 0, in, size, chunk.length);
        size += chunk.length;
        float[] out = new float[(int) (size * speed) + N];
        int n = 0;
        while ((int) at + N <= size) {
            int p = (int) at;
            // 1つ前の音との位相の進み方を保ったまま、つなぐ間隔だけを広げる。2つを1回の変換で求める
            for (int i = 0; i < N; i++) {
                re[i] = in[p + i] * window[i];
                im[i] = in[p - HOP + i] * window[i];
            }
            transform(re, im);
            for (int k = 0; k <= N / 2; k++) {
                int m = (N - k) % N;
                ar[k] = (re[k] + re[m]) / 2;
                ai[k] = (im[k] - im[m]) / 2;
                angle[k] = Math.atan2((re[m] - re[k]) / 2, (im[k] + im[m]) / 2);
                power[k] = ar[k] * ar[k] + ai[k] * ai[k];
            }
            // 山ごとに同じだけ位相を回し、山の中の形を崩さない
            int from = 0;
            for (int peak = next(0); peak >= 0; ) {
                int after = next(peak + 1), to = after < 0 ? N / 2 : (peak + after) / 2;
                double turn = begun ? phase[peak] - angle[peak] : 0, c = Math.cos(turn), d = Math.sin(turn);
                for (int k = from; k <= to; k++) {
                    double x = ar[k] * c - ai[k] * d, y = ar[k] * d + ai[k] * c;
                    fresh[k] = Math.atan2(y, x);
                    if (k % (N / 2) == 0) y = 0;
                    re[k] = x;
                    im[k] = -y; // 逆変換は、虚部の向きを変えて同じ変換を使う
                    if (k > 0 && k < N / 2) {
                        re[N - k] = x;
                        im[N - k] = y;
                    }
                }
                from = to + 1;
                peak = after;
            }
            if (from == 0) { // 完全な無音
                Arrays.fill(re, 0);
                Arrays.fill(im, 0);
            }
            begun = from > 0;
            System.arraycopy(fresh, 0, phase, 0, phase.length);
            transform(re, im);
            for (int i = 0; i < N; i++) sum[i] += re[i] / N * window[i] / 1.5;
            System.arraycopy(sum, 0, out, n, HOP);
            n += HOP;
            System.arraycopy(sum, HOP, sum, 0, N - HOP);
            Arrays.fill(sum, N - HOP, N, 0f);
            at += HOP / speed;
        }
        int drop = Math.min(size, (int) at - HOP);
        if (drop > 0) {
            System.arraycopy(in, drop, in, 0, size - drop);
            size -= drop;
            at -= drop;
        }
        return Arrays.copyOf(out, n);
    }

    /** k以上で、両隣の2つずつより強い所。なければ -1 */
    private int next(int k) {
        for (; k <= N / 2; k++) {
            boolean top = power[k] > 1e-12;
            for (int d = -2; d <= 2 && top; d++) if (d != 0 && k + d >= 0 && k + d <= N / 2) top = d < 0 ? power[k] > power[k + d] : power[k] >= power[k + d];
            if (top) return k;
        }
        return -1;
    }

    private void transform(double[] re, double[] im) {
        for (int i = 1, j = 0; i < N; i++) {
            int bit = N >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i];
                re[i] = re[j];
                re[j] = t;
                t = im[i];
                im[i] = im[j];
                im[j] = t;
            }
        }
        for (int len = 2; len <= N; len *= 2) {
            int step = N / len;
            for (int i = 0; i < N; i += len) {
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k, b = a + len / 2;
                    double c = cos[k * step], s = sin[k * step];
                    double tr = re[b] * c - im[b] * s, ti = re[b] * s + im[b] * c;
                    re[b] = re[a] - tr;
                    im[b] = im[a] - ti;
                    re[a] += tr;
                    im[a] += ti;
                }
            }
        }
    }
}
