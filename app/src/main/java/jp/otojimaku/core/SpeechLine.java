package jp.otojimaku.core;

/** 1つの発話。同じidのまま、話している途中(fin=false)から確定(fin=true)へ更新される。 */
public final class SpeechLine {
    public static final int MAX_CHARS = 120;

    public final long id;
    public final boolean fin;
    /** 0=話者A、1=話者B…。-1は判定できない（短い発話など）。 */
    public final int speaker;
    /** 空文字は「セリフではなかったので消す」の意味。 */
    public final String text;

    public SpeechLine(long id, boolean fin, int speaker, String text) {
        this.id = id;
        this.fin = fin;
        this.speaker = speaker;
        String t = text.replace('\n', ' ').trim();
        this.text = t.length() > MAX_CHARS ? t.substring(t.length() - MAX_CHARS) : t;
    }

    public String speakerName() {
        return speaker < 0 ? "" : String.valueOf((char) ('A' + speaker));
    }
}
