package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 効果音の種類を決める（Chrome版の chrome/lib/sounds.js と同じ決まり）。
 * 間違った音は出ないより悪いので、確かな時だけ出す。
 * ・2種類のAI（CEDとYAMNet）が、どちらも「ある」と答えた　・約1秒ごとの判定で2回続いた　・ほかの種類の音よりはっきり強い
 */
public final class SoundPicker {
    public static final int MAX_LINES = 2;
    /** 主な音だけ・標準・多め */
    private static final int[] LEVEL = {1, 2, 2};
    private static final float[] FACTOR = {1.1f, 1f, 0.8f};
    private static final float[] SECOND = {0.1f, 0.1f, 0.07f};
    private static final float ALONE = 0.45f;       // YAMNetだけの時のしきい値
    private static final float SILENCE_DB = -62f;
    private static final long HOLD_MS = 1500;       // 読み終わるまで残す時間
    private static final Set<String> TREND = new HashSet<>(Arrays.asList("car", "air", "train", "siren"));

    private static final class State {
        int run;
        float max;
        int wait;
        Caption found;
        long until;
        Caption shown;
        float score;
        long from = -1;
    }

    private final SoundDictionary dict;
    private final int amount;
    private final float ease;
    private final State[] states;
    private float refDb = -30f;
    private float[] before;
    private final List<float[]> history = new ArrayList<>();

    /** @param amount 0=主な音だけ 1=標準 2=多め */
    public SoundPicker(SoundDictionary dict, int amount) {
        this(dict, amount, false);
    }

    /** @param fast 早送りで取り込んだ音か（点数が少し低めに出る分を補う） */
    public SoundPicker(SoundDictionary dict, int amount, boolean fast) {
        ease = fast ? 0.9f : 1f;
        this.dict = dict;
        this.amount = amount;
        states = new State[dict.entries.size()];
        for (int i = 0; i < states.length; i++) states[i] = new State();
        before = new float[states.length];
    }

    /**
     * 約1秒ごとに呼ぶ。
     * @param ced CEDの点数（直近2秒）。使えない端末では null（YAMNetだけで、より厳しく判定する）
     * @param yamnet YAMNetの点数（直近の数回で最大のもの）
     */
    public List<Caption> update(float[] ced, float[] yamnet, float db, long now) {
        return update(ced, yamnet, db, 0, now);
    }

    /** @param at 今回新しく届いた音の始まり（サンプル） */
    public List<Caption> update(float[] ced, float[] yamnet, float db, long at, long now) {
        refDb = db > refDb ? db : Math.max(-45f, refDb - 0.02f);
        int loud = db > refDb - 7f ? 2 : db > refDb - 18f ? 1 : 0;
        int trend = trend(db, now);
        float[] main = ced == null ? yamnet : ced;
        float[] s = new float[states.length];
        float top = 0f;
        for (int i = 0; i < s.length; i++) {
            SoundDictionary.Entry e = dict.entries.get(i);
            s[i] = peak(main, ced == null ? e.classes2 : e.classes);
            if (!e.isMusic()) top = Math.max(top, s[i]); // 音楽はほかの音と同時に鳴るので、比べない
        }
        List<Integer> shown = new ArrayList<>();
        for (int i = 0; i < s.length; i++) {
            SoundDictionary.Entry e = dict.entries.get(i);
            State st = states[i];
            if (e.level > LEVEL[amount]) continue;
            float need = ced == null ? ALONE : e.threshold * (e.isMusic() ? 1f : FACTOR[amount] * ease);
            // 一瞬の音は2回しか調べられないので、片方は弱くてもよい。直前に別の強い音があれば、その余韻とみなす
            float rival = e.isMusic() ? 0f : top;
            if (!e.loop) for (int j = 0; j < s.length; j++) if (j != i && !dict.entries.get(j).isMusic()) rival = Math.max(rival, before[j]);
            boolean heard = db > SILENCE_DB && s[i] >= (e.loop ? need : 0.6f * need) && s[i] >= 0.8f * rival;
            float second = peak(yamnet, e.classes2);
            // 確かになる前の弱い手がかりが続いていれば、そこを始まりとみなす（最大3秒前まで）
            boolean hint = heard || db > SILENCE_DB && s[i] >= 0.5f * need && s[i] >= 0.6f * top;
            if (hint) st.from = Math.max(st.from < 0 ? at : st.from, at - 48000);
            boolean fresh = false;
            st.run = heard ? st.run + 1 : 0;
            st.max = heard ? Math.max(st.max, s[i]) : 0f;
            if (heard && st.max >= need && (st.run >= 2 || (!e.loop && s[i] >= 1.5f * need && second >= 0.3f))) {
                st.wait = 2; // もう1つのAIは反応が遅れることがあるので、次の回まで同意を待つ
                st.found = new Caption(kind(e, main, ced == null, need), loud, TREND.contains(e.id) ? trend : 0, s[i], st.from, false);
                st.score = s[i];
            }
            if (st.wait > 0) {
                st.wait--;
                // 銃声・爆発・悲鳴は、間違えると物語を誤解させるので、もう1つのAIにも倍の確かさを求める
                // 早送りの音では、風の音などが爆発に聞こえやすい
                float agree = e.isMusic() ? 0.3f : ease < 1 && e.id.equals("boom") ? 0.5f : SECOND[amount] * (e.priority >= 10 ? 2 : 1);
                if (ced == null || second >= agree) {
                    st.wait = 0;
                    st.shown = st.found;
                    st.until = now + HOLD_MS;
                    fresh = true;
                }
            }
            if (!hint) st.from = -1;
            if (!fresh && st.shown != null && !st.shown.held) st.shown = st.shown.hold();
            if (st.shown != null && now < st.until) shown.add(i);
        }
        before = s;
        shown.sort((a, b) -> {
            int p = dict.entries.get(b).priority - dict.entries.get(a).priority;
            return p != 0 ? p : Float.compare(states[b].score, states[a].score);
        });
        List<Caption> out = new ArrayList<>();
        for (int i : shown) out.add(states[i].shown);
        return out;
    }

    /** 細かい名前は、ほかの候補よりはっきり強い時だけ使う。分からない時は大きな名前のまま。 */
    private static SoundDictionary.Entry kind(SoundDictionary.Entry e, float[] scores, boolean second, float need) {
        SoundDictionary.Entry best = null;
        float p = 0f;
        for (SoundDictionary.Entry k : e.kinds) {
            float v = peak(scores, second ? k.classes2 : k.classes);
            if (v > p) {
                p = v;
                best = k;
            }
        }
        if (best == null || p < need) return e;
        float rest = 0f;
        for (SoundDictionary.Entry k : e.kinds) if (k != best) rest = Math.max(rest, peak(scores, second ? k.classes2 : k.classes));
        int[] all = second ? e.classes2 : e.classes, own = second ? best.classes2 : best.classes;
        for (int c : all) {
            boolean mine = false;
            for (int o : own) mine |= o == c;
            if (!mine) rest = Math.max(rest, scores[c] * 0.6f);
        }
        return p >= 1.5f * rest ? best : e;
    }

    private static float peak(float[] scores, int[] classes) {
        float m = 0f;
        for (int c : classes) m = Math.max(m, scores[c]);
        return m;
    }

    private int trend(float db, long now) {
        history.add(new float[] {now, db});
        while (now - history.get(0)[0] > 5000) history.remove(0);
        int n = history.size(), half = n / 2;
        if (n < 4) return 0;
        float a = 0, b = 0;
        for (int i = 0; i < half; i++) a += history.get(i)[1];
        for (int i = n - half; i < n; i++) b += history.get(i)[1];
        float d = (b - a) / half;
        return d > 7f ? 1 : d < -7f ? -1 : 0;
    }

    /** セリフを読む邪魔をしないように、話している間は大事な音を1つだけにする。 */
    public static List<Caption> forScreen(List<Caption> sounds, boolean talking) {
        List<Caption> out = new ArrayList<>();
        for (Caption c : sounds) {
            if (talking && c.entry.priority < 5) continue;
            out.add(c);
            if (out.size() == (talking ? 1 : MAX_LINES)) break;
        }
        return out;
    }
}
