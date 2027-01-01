package jp.otojimaku.app;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Set;

import jp.otojimaku.core.Band;
import jp.otojimaku.core.Reserve;

/** 端末内だけに保存する設定。 */
final class Settings {
    static final String[] SIZES = {"小", "中", "大", "特大"};
    static final int[] SIZE_SP = {18, 23, 28, 34};
    static final String[] PLACES = {"左上", "右上", "中央上"};
    static final String[] SENSES = {"主な音だけ", "標準", "多め"};
    /** 先に字幕化する時の再生速度。2.0倍では話者の区別が大きく落ちるので、1.8倍までにする。 */
    static final String[] RATES = {"1.8倍", "1.6倍", "1.4倍", "1.0倍"};
    static final double[] RATE_VALUES = {1.8, 1.6, 1.4, 1.0};
    private static final int[] OLD_SHIFT = {0, 2, 4, -4, -2}; // v1.12までの設定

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
    /** 小窓の間に話が終わった時。0＝手が止まったら自動で次へ進める、1＝押すまで待つ */
    int carry() { return p.getInt("carry", 0); }
    /** 字幕のタイミング（0.1秒単位）。正の数は遅く */
    int shift() { return p.getInt("shift", OLD_SHIFT[p.getInt("nudge", 0)]); }
    void saveShift(int n) { save("shift", Math.max(-15, Math.min(15, n))); }
    double shiftSeconds() { return shift() / 10.0; }
    Band band() { return new Band(bandColor(), bandClear()); }
    int bandColor() { return p.getInt("bandColor", 0); }
    int bandClear() { return p.getInt("bandClear", Band.USUAL); }
    void saveBand(int color, int clear) { p.edit().putInt("bandColor", color).putInt("bandClear", clear).apply(); }
    /** 帯の設定が変わった時に知らせる。 */
    void watch(SharedPreferences.OnSharedPreferenceChangeListener l) { p.registerOnSharedPreferenceChangeListener(l); }
    void unwatch(SharedPreferences.OnSharedPreferenceChangeListener l) { p.unregisterOnSharedPreferenceChangeListener(l); }
    void save(String key, int n) { p.edit().putInt(key, n).apply(); }
    boolean flag(String key) { return p.getBoolean(key, false); }
    void set(String key) { p.edit().putBoolean(key, true).apply(); }

    /** 字幕づくりの予約。 */
    Reserve reserve() { return Reserve.read(p.getString("reserve", "")); }
    void saveReserve(Reserve r) { p.edit().putString("reserve", r.save()).apply(); }

    /** 予約で作り、見終わったら消す字幕（ファイルの名前）。 */
    boolean once(String name) { return p.getStringSet("once", new HashSet<>()).contains(name); }
    void once(String name, boolean on) {
        Set<String> all = new HashSet<>(p.getStringSet("once", new HashSet<>())); // 受け取った集まりは、直接変えてはいけない
        if (on) all.add(name);
        else all.remove(name);
        p.edit().putStringSet("once", all).apply();
    }

    /** 速さを測った結果。 */
    String speed() { return p.getString("speed", ""); }
    void saveSpeed(String text) { p.edit().putString("speed", text).apply(); }

    /** 前に「動画アプリを開く」で選んだアプリ。一覧の先頭に出すためだけに使う */
    String lastVideo() { return p.getString("lastVideo", ""); }
    void saveLastVideo(String pkg) { p.edit().putString("lastVideo", pkg).apply(); }

    /** 動画アプリの音と再生位置を調べた結果。 */
    String probe() { return p.getString("probe", ""); }
    void saveProbe(String text) { p.edit().putString("probe", text).apply(); }
}
