package jp.otojimaku.core;

/** 画面に出す1行分の音の情報。 */
public final class Caption {
    public final SoundDictionary.Entry entry;
    /** 0=弱い 1=ふつう 2=強い */
    public final int level;
    /** -1=遠のく 0=変化なし 1=大きくなる */
    public final int trend;

    /** 確かさと、音の始まり（サンプル）。先に字幕化する時だけ使う。 */
    final float score;
    final long from;
    /** 前の判定を、読み終わるまで残しているだけの時はtrue。 */
    final boolean held;

    public Caption(SoundDictionary.Entry entry, int level, int trend) {
        this(entry, level, trend, 0, 0, false);
    }

    Caption(SoundDictionary.Entry entry, int level, int trend, float score, long from, boolean held) {
        this.entry = entry;
        this.level = level;
        this.trend = trend;
        this.score = score;
        this.from = from;
        this.held = held;
    }

    Caption hold() {
        return new Caption(entry, level, trend, score, from, true);
    }

    /** 「水の音」と「雨」のように、名前の細かさだけが違う音は同じ組。 */
    String group() {
        int at = entry.id.indexOf('>');
        return at < 0 ? entry.id : entry.id.substring(0, at);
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
