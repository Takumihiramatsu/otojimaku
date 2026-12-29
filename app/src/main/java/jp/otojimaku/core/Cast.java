package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * 誰が話しているかを、0.25秒ごとの声の特徴で見分け、1つの発話を話す人ごとに区切る。
 * 特徴はメモリ上だけで、終了すると消える。Chrome版の chrome/lib/turns.js と同じ計算。
 */
public final class Cast {
    public static final int MAX_SPEAKERS = 8;
    public static final int GRID = 4000;     // 声を調べる間隔（0.25秒）
    public static final int WIDE = 14400;    // 1回に聞く長さ（0.9秒）
    private static final int RATE = 16000;
    private static final int SIDE = 2;             // 前後を比べる時に離す数（0.5秒）
    private static final float FAR = 0.25f;        // 前後の声がこれより遠ければ、別の人とみなす
    private static final float SAME = 0.48f;       // 同じ話者とみなす声の近さ
    private static final float SWITCH = 0.4f;      // 話者を切り替えるのに必要な確かさ
    private static final float UNKNOWN = 0.3f;     // どの話者にも近くない声には、名前を付けない
    private static final float HUSH = 9;           // まわりより9dB以上小さい、1.5秒未満の区間は、語尾の余韻や息とみなす
    private static final int SHORT = 6;
    private static final float LEARN = 1.2f;       // 声を覚えるのに必要な秒数

    /** 0.25秒単位の、話した範囲と話者。speakerは-1なら不明。 */
    public static final class Run {
        public final int from;
        public final int to;
        public int speaker;

        Run(int from, int to, int speaker) {
            this.from = from;
            this.to = to;
            this.speaker = speaker;
        }

        public float seconds() {
            return (to - from) * (float) GRID / RATE;
        }
    }

    private final List<float[]> known = new ArrayList<>();

    /** @param voices 0.25秒ごとの声の特徴 */
    public List<Run> part(float[][] voices) {
        if (voices.length == 0) return new ArrayList<>();
        float[][] vs = new float[voices.length][];
        for (int i = 0; i < vs.length; i++) vs[i] = unit(voices[i]);
        List<float[]> centers = new ArrayList<>();
        for (float[] k : known) centers.add(unit(k));
        int old = centers.size();
        List<Integer> cuts = rough(vs);
        for (int i = 1; i < cuts.size(); i++) { // 初めて聞く声も、候補に加える
            int a = cuts.get(i - 1), b = cuts.get(i);
            float[] v = unit(sum(vs, a, b));
            boolean heard = b - a < 2;
            for (float[] c : centers) heard |= dot(c, v) >= SAME;
            if (!heard) centers.add(v);
        }
        List<Run> runs = retrace(vs, centers);
        Map<Integer, Integer> names = new HashMap<>();
        for (Run r : runs) {
            if (r.speaker < 0 || r.seconds() < LEARN) continue;
            float[] v = sum(vs, r.from, r.to);
            Integer name = r.speaker < old ? Integer.valueOf(r.speaker) : names.get(r.speaker);
            if (name == null) {
                known.add(v);
                names.put(r.speaker, known.size() - 1);
            } else {
                float[] k = known.get(name);
                for (int i = 0; i < v.length; i++) k[i] += v[i];
            }
        }
        for (Run r : runs) {
            if (r.speaker >= old) r.speaker = names.containsKey(r.speaker) ? names.get(r.speaker) : -1;
            if (r.speaker >= MAX_SPEAKERS) r.speaker = -1; // 色が足りない端役には名前を付けない
        }
        return runs;
    }

    /** 語尾の余韻や息を、別の人の声と間違えた区間を、隣に戻す。 */
    public static List<Run> hush(List<Run> runs, float[] audio) {
        if (runs.size() < 2) return runs;
        float[] level = new float[runs.get(runs.size() - 1).to];
        for (int i = 0; i < level.length; i++) {
            int a = i * GRID, b = i + 1 < level.length ? a + GRID : audio.length;
            double sum = 0;
            for (int k = a; k < b; k++) sum += audio[k] * audio[k];
            level[i] = (float) (20 * Math.log10(Math.sqrt(sum / Math.max(1, b - a)) + 1e-9));
        }
        float[] sorted = level.clone();
        Arrays.sort(sorted);
        float loud = sorted[sorted.length - 1 - sorted.length / 10];
        List<Run> out = new ArrayList<>();
        for (Run r : runs) {
            float top = -999;
            for (int i = r.from; i < r.to; i++) top = Math.max(top, level[i]);
            Run before = out.isEmpty() ? null : out.get(out.size() - 1);
            boolean quiet = r.to - r.from < SHORT && top < loud - HUSH;
            if (before != null && (quiet || before.speaker == r.speaker)) out.set(out.size() - 1, new Run(before.from, r.to, before.speaker));
            else if (!quiet) out.add(new Run(before == null ? 0 : r.from, r.to, r.speaker)); // 最初の区間なら、次の区間に付ける
        }
        return out;
    }

    /** 声が大きく変わる所。 */
    private static List<Integer> rough(float[][] vs) {
        int n = vs.length;
        float[] near = new float[n + 1];
        for (int i = 1; i < n; i++) near[i] = dot(vs[Math.max(0, i - SIDE)], vs[Math.min(n - 1, i - 1 + SIDE)]);
        List<Integer> cuts = new ArrayList<>(Arrays.asList(0, n));
        while (true) {
            int at = -1;
            float best = Float.MAX_VALUE;
            for (int i = 1; i < n; i++) {
                if (near[i] >= FAR) continue;
                // 声の替わり目では近さの低い所が続くので、その真ん中を選ぶ
                float wide = near[i] + ((i > 1 ? near[i - 1] : near[i]) + (i + 1 < n ? near[i + 1] : near[i])) / 2;
                if (wide < best) {
                    best = wide;
                    at = i;
                }
            }
            if (at < 0) break;
            cuts.add(at);
            for (int i = Math.max(1, at - 2); i <= Math.min(n - 1, at + 2); i++) near[i] = 9;
        }
        cuts.sort(null);
        return cuts;
    }

    /** 覚えた話者の声をもとに、発話の中で誰がいつ話したかを決め直す。 */
    private static List<Run> retrace(float[][] vs, List<float[]> centers) {
        int states = centers.size() + 1, n = vs.length;
        int[][] back = new int[n][states];
        float[] score = new float[states];
        for (int k = 0; k < states; k++) score[k] = fit(vs[0], centers, k);
        for (int i = 1; i < n; i++) {
            int top = max(score);
            float moved = score[top] - SWITCH;
            float[] next = new float[states];
            for (int k = 0; k < states; k++) {
                back[i][k] = moved > score[k] ? top : k;
                next[k] = Math.max(score[k], moved) + fit(vs[i], centers, k);
            }
            score = next;
        }
        int[] path = new int[n];
        path[n - 1] = max(score);
        for (int i = n - 1; i > 0; i--) path[i - 1] = back[i][path[i]];
        List<Run> runs = new ArrayList<>();
        for (int i = 0, from = 0; i < n; i++) {
            if (i + 1 < n && path[i + 1] == path[i]) continue;
            runs.add(new Run(from, i + 1, path[i] < centers.size() ? path[i] : -1));
            from = i + 1;
        }
        return runs;
    }

    private static float fit(float[] v, List<float[]> centers, int k) {
        return k < centers.size() ? dot(v, centers.get(k)) : UNKNOWN;
    }

    private static int max(float[] x) {
        int best = 0;
        for (int i = 1; i < x.length; i++) if (x[i] > x[best]) best = i;
        return best;
    }

    private static float[] sum(float[][] vs, int from, int to) {
        float[] s = new float[vs[0].length];
        for (int i = from; i < to; i++) for (int k = 0; k < s.length; k++) s[k] += vs[i][k];
        return s;
    }

    private static float[] unit(float[] v) {
        float n = (float) Math.sqrt(dot(v, v));
        float[] u = v.clone();
        if (n > 0) for (int i = 0; i < u.length; i++) u[i] /= n;
        return u;
    }

    private static float dot(float[] a, float[] b) {
        float d = 0;
        for (int i = 0; i < a.length; i++) d += a[i] * b[i];
        return d;
    }
}
