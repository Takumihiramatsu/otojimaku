package jp.otojimaku.core;

import java.util.Arrays;

/**
 * 動画アプリの倍速再生の音（声の高さはそのままで、時間だけ縮めたもの）を、元の長さに伸ばし直す。
 * 波形のよく似た所をつなぐので、声の高さは変わらない（WSOLA）。16kHz・モノラル用。
 */
public final class Stretch {
    private static final int FRAME = 480;          // 30ミリ秒
    private static final int HOP = FRAME / 2;
    private static final int REACH = 128;          // つなぐ場所を探す範囲（8ミリ秒）

    private final float[] window = new float[FRAME];
    private float[] in = new float[16000];
    private int size;            // inに入っている長さ
    private double at = REACH;   // 次に取り出す場所
    private int from = -1;       // 前に取り出した場所
    private final float[] tail = new float[HOP];

    public Stretch() {
        for (int i = 0; i < FRAME; i++) window[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / FRAME));
    }

    /** @param speed この音の再生速度（2なら、2倍の長さにして返す） */
    public float[] add(float[] chunk, double speed) {
        speed = Math.max(0.5, speed);
        if (size + chunk.length > in.length) in = Arrays.copyOf(in, Math.max(in.length * 2, size + chunk.length));
        System.arraycopy(chunk, 0, in, size, chunk.length);
        size += chunk.length;
        float[] out = new float[(int) (size * speed) + FRAME];
        int n = 0;
        while ((int) at + REACH + FRAME + HOP <= size) {
            int best = (int) at;
            if (from >= 0 && speed > 1.01) best = similar(from + HOP, (int) at);
            else if (from >= 0) best = from + HOP; // 等速なら、そのままつなぐ
            for (int i = 0; i < HOP; i++) {
                out[n++] = tail[i] + in[best + i] * window[i];
                tail[i] = in[best + HOP + i] * window[HOP + i];
            }
            from = best;
            at = (speed > 1.01 ? at : best) + HOP / speed;
        }
        int drop = Math.min(size, Math.min(from < 0 ? 0 : from, (int) at - REACH));
        if (drop > 0) {
            System.arraycopy(in, drop, in, 0, size - drop);
            size -= drop;
            at -= drop;
            from -= drop;
        }
        return Arrays.copyOf(out, n);
    }

    /** 前の続き（target）にいちばん似た波形の場所を、nearの近くから探す。 */
    private int similar(int target, int near) {
        int best = near;
        double top = -1;
        for (int step = 4, lo = near - REACH, hi = near + REACH; step > 0; step = step == 4 ? 1 : 0) {
            for (int p = lo; p <= hi; p += step) {
                double c = 0, e = 1e-9;
                for (int i = 0; i < FRAME; i += 2) {
                    c += in[target + i] * in[p + i];
                    e += in[p + i] * in[p + i];
                }
                double s = c / Math.sqrt(e);
                if (s > top) {
                    top = s;
                    best = p;
                }
            }
            lo = Math.max(near - REACH, best - 3);
            hi = Math.min(near + REACH, best + 3);
        }
        return best;
    }
}
