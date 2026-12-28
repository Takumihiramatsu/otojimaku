package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;

/** 声の特徴が近い発話を同じ話者にまとめる。特徴はメモリ上だけで、終了すると消える。 */
public final class SpeakerTracker {
    public static final int MAX_SPEAKERS = 8;
    private static final float SAME = 0.40f;
    private static final float MIN_SECONDS = 1.0f;
    private static final float MIN_SECONDS_NEW = 1.5f;

    private final List<float[]> sums = new ArrayList<>();

    public static boolean longEnough(float seconds) {
        return seconds >= MIN_SECONDS;
    }

    /** 話者番号。自信がない時は -1。 */
    public int assign(float[] voice, float seconds) {
        if (!longEnough(seconds)) return -1;
        float[] v = voice.clone();
        float norm = (float) Math.sqrt(dot(v, v));
        if (norm == 0) return -1;
        for (int i = 0; i < v.length; i++) v[i] /= norm;
        int best = -1;
        float bestScore = -1;
        for (int k = 0; k < sums.size(); k++) {
            float[] s = sums.get(k);
            float score = dot(s, v) / (float) Math.sqrt(dot(s, s));
            if (score > bestScore) {
                bestScore = score;
                best = k;
            }
        }
        if (best >= 0 && bestScore >= SAME) {
            float[] s = sums.get(best);
            for (int i = 0; i < v.length; i++) s[i] += v[i];
            return best;
        }
        if (seconds < MIN_SECONDS_NEW || sums.size() >= MAX_SPEAKERS) return -1;
        sums.add(v);
        return sums.size() - 1;
    }

    private static float dot(float[] a, float[] b) {
        float d = 0;
        for (int i = 0; i < a.length; i++) d += a[i] * b[i];
        return d;
    }
}
