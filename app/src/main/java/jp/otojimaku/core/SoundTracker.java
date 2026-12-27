package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 約0.5秒ごとの認識スコアを、ちらつかない字幕に変換する。
 * 続く音は鳴っている間だけ、一瞬の音は読み切れる時間だけ表示する。
 */
public final class SoundTracker {
    public static final int MAX_LINES = 3;
    private static final long HIT_HOLD_MS = 2200;
    private static final long LOOP_HOLD_MS = 1500;
    private static final long TREND_SPAN_MS = 4000;
    private static final float SILENCE_DB = -62f;

    private static final class State {
        float smooth;
        boolean active;
        long lastHeard;
        int level;
        long levelSince;
    }

    private final SoundDictionary dict;
    private final State[] states;
    private final float sensitivity;
    private float refDb = -30f;
    private final List<float[]> history = new ArrayList<>();

    /** @param sensitivity 1.0が標準。大きいほど小さな音も拾う。 */
    public SoundTracker(SoundDictionary dict, float sensitivity) {
        this.dict = dict;
        this.sensitivity = sensitivity;
        states = new State[dict.entries.size()];
        for (int i = 0; i < states.length; i++) states[i] = new State();
    }

    public List<Caption> update(float[] scores, float db, long now) {
        // 直近の最大音量を基準に「弱い・ふつう・強い」を決める（TVの音量設定に左右されない）
        refDb = db > refDb ? db : Math.max(-45f, refDb - 0.01f);
        int level = db > refDb - 7f ? 2 : db > refDb - 18f ? 1 : 0;
        int trend = trend(db, now);
        boolean silent = db < SILENCE_DB;

        List<Integer> shown = new ArrayList<>();
        for (int i = 0; i < states.length; i++) {
            SoundDictionary.Entry e = dict.entries.get(i);
            State s = states[i];
            float raw = 0f;
            if (!silent) for (int c : e.classes) raw = Math.max(raw, scores[c]);
            s.smooth = e.loop ? s.smooth * 0.5f + raw * 0.5f : raw;
            float on = e.threshold / sensitivity;
            boolean heard = s.smooth >= (s.active && e.loop ? on * 0.6f : on);
            if (heard) {
                if (!s.active) {
                    s.level = level;
                    s.levelSince = now;
                } else if (e.loop ? now - s.levelSince >= 1500 : level > s.level) {
                    // 続く音は1.5秒ごとに、一瞬の音は強くなった時だけ言い換える
                    if (level != s.level) s.levelSince = now;
                    s.level = level;
                }
                s.active = true;
                s.lastHeard = now;
            } else if (s.active && now - s.lastHeard >= (e.loop ? LOOP_HOLD_MS : HIT_HOLD_MS)) {
                s.active = false;
            }
            if (s.active) shown.add(i);
        }

        Collections.sort(shown, (a, b) -> {
            int p = dict.entries.get(b).priority - dict.entries.get(a).priority;
            return p != 0 ? p : Float.compare(states[b].smooth, states[a].smooth);
        });
        List<Caption> out = new ArrayList<>();
        boolean music = false;
        for (int i : shown) {
            SoundDictionary.Entry e = dict.entries.get(i);
            if (e.isMusic()) {
                if (music) continue; // 音楽は1行だけ
                music = true;
            }
            out.add(new Caption(e, states[i].level, e.loop ? trend : 0));
            if (out.size() == MAX_LINES) break;
        }
        return out;
    }

    private int trend(float db, long now) {
        history.add(new float[] {now, db});
        while (now - history.get(0)[0] > TREND_SPAN_MS) history.remove(0);
        int n = history.size();
        if (n < 6) return 0;
        float a = 0, b = 0;
        int half = n / 2;
        for (int i = 0; i < half; i++) a += history.get(i)[1];
        for (int i = n - half; i < n; i++) b += history.get(i)[1];
        float d = (b - a) / half;
        return d > 7f ? 1 : d < -7f ? -1 : 0;
    }
}
