package jp.otojimaku.core;

/** 画面に出す1行分の音の情報。 */
public final class Caption {
    public final SoundDictionary.Entry entry;
    /** 0=弱い 1=ふつう 2=強い */
    public final int level;
    /** -1=遠のく 0=変化なし 1=大きくなる */
    public final int trend;

    public Caption(SoundDictionary.Entry entry, int level, int trend) {
        this.entry = entry;
        this.level = level;
        this.trend = trend;
    }

    public String word() {
        return entry.words[level];
    }

    public String trendText() {
        return trend > 0 ? "だんだん大きく" : trend < 0 ? "だんだん小さく" : "";
    }

    @Override
    public String toString() {
        String t = trendText();
        return "【" + entry.name + "】" + word() + (t.isEmpty() ? "" : "（" + t + "）");
    }
}
