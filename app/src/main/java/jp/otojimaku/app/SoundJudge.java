package jp.otojimaku.app;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundPicker;
import jp.otojimaku.core.Spread;

/** 0.49秒ごとの音を受け取り、2種類のAIで音の種類を決める。 */
final class SoundJudge implements AutoCloseable {
    private static final int HOP = Classifier.HOP;
    private static final int WINDOW = Classifier.RATE * 2;
    private static final int KEEP = 4;               // YAMNetは、直近2秒分の最大を見る
    private static final long TOO_SLOW_MS = 700;     // 約1秒ごとの判定に間に合わない端末

    private final Classifier yamnet;
    private Tagger ced;
    private final SoundPicker picker;
    private final float[] window = new float[WINDOW];
    private final float[][] recent = new float[KEEP][];
    private final float[] loud = {-99f, -99f, -99f, -99f}; // 一瞬の音の直後が無音でも、音があったと分かるようにする
    private final boolean whole;
    // 早送りの音の判定に使う
    private final float[] fast = new float[WINDOW];
    private final float[] soft = new float[WINDOW];
    private final Spread spread = new Spread();
    private final ArrayDeque<float[]> fastScores = new ArrayDeque<>();
    private final ArrayDeque<float[]> softScores = new ArrayDeque<>();
    private final boolean[] voice = new boolean[527];
    private final boolean[] voice2 = new boolean[521];
    private int count;
    private int slow;
    private float[] scores;

    static SoundDictionary dictionary(Context c) throws IOException {
        try (InputStream a = c.getAssets().open("sounds.tsv"); InputStream b = c.getAssets().open("ced_labels.txt");
             InputStream d = c.getAssets().open("yamnet_labels.txt")) {
            return SoundDictionary.load(a, b, d);
        }
    }

    SoundJudge(Context context, SoundDictionary dict, int amount) throws IOException {
        this(context, dict, amount, false);
    }

    /** @param whole 先に字幕化する時はtrue。遅い端末でも、判定を省かずに時間をかける */
    SoundJudge(Context context, SoundDictionary dict, int amount, boolean whole) throws IOException {
        this.whole = whole;
        yamnet = new Classifier(context);
        picker = new SoundPicker(dict, amount, whole);
        for (SoundDictionary.Entry e : dict.entries) {
            if (!e.id.equals("laugh") && !e.id.equals("cry")) continue;
            for (int i : e.classes) voice[i] = true;
            for (int i : e.classes2) voice2[i] = true;
        }
        if (Tagger.AVAILABLE) {
            try {
                ced = new Tagger(context);
            } catch (RuntimeException | UnsatisfiedLinkError | OutOfMemoryError e) {
                Log.w("Otojimaku", "2つ目の判定AIを使えないため、YAMNetだけで判定します", e);
            }
        }
    }

    /** @return 新しい判定。まだ判定する時でなければ null */
    List<Caption> add(short[] chunk, long now) {
        return add(chunk, 0, now);
    }

    /** @param at 今回の判定で新しく見る音の始まり（サンプル） */
    List<Caption> add(short[] chunk, long at, long now) {
        scores = yamnet.add(chunk).clone();
        recent[count % KEEP] = scores;
        loud[count % KEEP] = yamnet.db();
        System.arraycopy(window, HOP, window, 0, WINDOW - HOP);
        for (int i = 0; i < HOP; i++) window[WINDOW - HOP + i] = chunk[i] / 32768f;
        if (++count % 2 != 0) return null;
        float[] max = max(Arrays.asList(recent));
        float[] tags = null;
        if (ced != null) {
            long began = SystemClock.elapsedRealtime();
            tags = ced.run(window);
            slow = SystemClock.elapsedRealtime() - began > TOO_SLOW_MS ? slow + 1 : 0;
            if (slow >= 5 && !whole) {
                Log.w("Otojimaku", "2つ目の判定AIが間に合わないため、YAMNetだけで判定します");
                ced.close();
                ced = null;
            }
        }
        return picker.update(tags, max, level(), at, now);
    }

    /**
     * 早送りで受け取った音の判定。雨や車のような雑音は、元の長さに伸ばすと別の音に聞こえるので、早送りのまま調べる。
     * 笑い声と泣き声は、早口になると鳥などに聞こえるので、伸ばした音で調べる。
     * @param chunk 元の長さに戻した音（セリフ用） @param raw 同じ所の、早送りのままの音
     * @param hurry 処理が遅れている時はtrue。笑い声と泣き声のための2回目の判定を省く
     */
    List<Caption> add(short[] chunk, short[] raw, double speed, boolean hurry, long at, long now) {
        float[] x = new float[raw.length];
        for (int i = 0; i < x.length; i++) x[i] = raw[i] / 32768f;
        push(fast, x);
        push(soft, speed > 1.05 ? spread.add(x, speed) : x);
        if (speed <= 1.05 || ced == null) return add(chunk, at, now);
        scores = yamnet.add(chunk).clone();
        loud[count % KEEP] = yamnet.db();
        if (++count % 2 != 0) return null;
        fastScores.add(yamnet.run(fast).clone());
        while (fastScores.size() > Math.ceil(WINDOW * speed / (HOP * 2))) fastScores.remove();
        float[] tags = ced.run(fast), max = max(fastScores);
        if (!hurry) {
            softScores.add(yamnet.run(soft).clone());
            while (softScores.size() > 2) softScores.remove();
            float[] t = ced.run(soft), m = max(softScores);
            for (int i = 0; i < tags.length; i++) if (voice[i]) tags[i] = t[i];
            for (int i = 0; i < max.length; i++) if (voice2[i]) max[i] = Math.max(max[i], m[i]);
        }
        return picker.update(tags, max, level(), at, now);
    }

    private static void push(float[] window, float[] x) {
        int n = Math.min(x.length, window.length);
        System.arraycopy(window, n, window, 0, window.length - n);
        System.arraycopy(x, x.length - n, window, window.length - n, n);
    }

    private static float[] max(Iterable<float[]> all) {
        float[] max = new float[521];
        for (float[] r : all) if (r != null) for (int i = 0; i < max.length; i++) max[i] = Math.max(max[i], r[i]);
        return max;
    }

    private float level() {
        float db = -99f;
        for (float v : loud) db = Math.max(db, v);
        return db;
    }

    /** YAMNetの直近の点数（セリフの判定用）。 */
    float[] scores() {
        return scores;
    }

    float db() {
        return yamnet.db();
    }

    @Override
    public void close() {
        yamnet.close();
        if (ced != null) ced.close();
    }
}
