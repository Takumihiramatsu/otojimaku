package jp.otojimaku.app;

import android.content.Context;
import android.content.SharedPreferences;

import jp.otojimaku.core.Band;

import java.security.SecureRandom;
import java.util.Locale;

/** 端末内だけに保存する設定。 */
final class Settings {
    static final String[] SIZES = {"小", "中", "大", "特大"};
    static final int[] SIZE_SP = {18, 23, 28, 34};
    static final String[] PLACES = {"左上", "右上", "中央上"};
    static final String[] SENSES = {"主な音だけ", "標準", "多め"};
    /** 先に字幕化する時の再生速度。2.0倍では話者の区別が大きく落ちるので、1.8倍までにする。 */
    static final String[] RATES = {"1.8倍", "1.6倍", "1.4倍", "1.0倍"};
    static final double[] RATE_VALUES = {1.8, 1.6, 1.4, 1.0};
    static final String[] NUDGES = {"自動のまま", "0.2秒遅く", "0.4秒遅く", "0.4秒早く", "0.2秒早く"};
    static final String[] KEEPS = {"見終わったら消す", "この端末に残す"};
    private static final double[] NUDGE_VALUES = {0, 0.2, 0.4, -0.4, -0.2};

    private final SharedPreferences p;

    Settings(Context c) {
        p = c.getSharedPreferences("settings", Context.MODE_PRIVATE);
    }

    int size() { return p.getInt("size", 1); }
    int place() { return p.getInt("place", 0); }
    int sense() { return p.getInt("sense", 1); }
    int rate() { return p.getInt("rate", 0); }
    int keepChoice() { return p.getInt("keep", 0); }
    boolean keep() { return keepChoice() == 1; }
    int nudge() { return p.getInt("nudge", 0); }
    double nudgeSeconds() { return NUDGE_VALUES[nudge()]; }
    Band band() { return new Band(bandColor(), bandClear()); }
    int bandColor() { return p.getInt("bandColor", 0); }
    int bandClear() { return p.getInt("bandClear", Band.USUAL); }
    void saveBand(int color, int clear) { p.edit().putInt("bandColor", color).putInt("bandClear", clear).apply(); }
    /** 帯の設定が変わった時に知らせる。 */
    void watch(SharedPreferences.OnSharedPreferenceChangeListener l) { p.registerOnSharedPreferenceChangeListener(l); }
    void unwatch(SharedPreferences.OnSharedPreferenceChangeListener l) { p.unregisterOnSharedPreferenceChangeListener(l); }
    void next(String key, int current, int count) { p.edit().putInt(key, (current + 1) % count).apply(); }

    /** TV側の合言葉（初回に自動生成）。 */
    String myCode() {
        String code = p.getString("myCode8", null);
        if (code == null) {
            code = String.format(Locale.ROOT, "%08d", new SecureRandom().nextInt(100000000));
            p.edit().putString("myCode8", code).apply();
        }
        return code;
    }

    /** 動画アプリの音と再生位置を調べた結果。 */
    String probe() { return p.getString("probe", ""); }
    void saveProbe(String text) { p.edit().putString("probe", text).apply(); }

    /** スマホ側で入力した送信先。 */
    String tvCode() { return p.getString("tvCode8", ""); }
    String tvIp() { return p.getString("tvIp", ""); }
    void saveTv(String code, String ip) { p.edit().putString("tvCode8", code).putString("tvIp", ip).apply(); }
}
