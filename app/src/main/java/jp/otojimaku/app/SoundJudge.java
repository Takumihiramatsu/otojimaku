package jp.otojimaku.app;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundPicker;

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
        float[] max = new float[scores.length];
        for (float[] r : recent) if (r != null) for (int i = 0; i < max.length; i++) max[i] = Math.max(max[i], r[i]);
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
        float db = -99f;
        for (float v : loud) db = Math.max(db, v);
        return picker.update(tags, max, db, at, now);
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
