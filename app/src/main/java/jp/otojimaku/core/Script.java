package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 先に字幕化した結果を、映像の時刻に合った読みやすい字幕に整える（Chrome版の chrome/lib/captions.js と同じ決まり）。 */
public final class Script {
    private static final int RATE = 16000;
    private static final double LEAD = 0.05;   // 話し始めの少し前に出す
    private static final double READ = 7;      // 1秒に読める文字数
    private static final int LONG = 24;        // 1つの字幕の文字数の目安
    private static final Pattern TURN = Pattern.compile("(?<![ァ-ヶー])・|・(?![ァ-ヶー])");
    private static final Pattern KANA = Pattern.compile("^[ぁ-んー]+$");
    private static final Pattern SENTENCE_END = Pattern.compile("(だよ|だね|だな|だぞ|だろう|でしょう|です|ます|でした|ました|ません|ですか|ますか|よね|のか|のよ|のさ|んだ|った|ない|くれ)$");
    // 1〜2文字でも、それだけで言葉になる返事や掛け声
    private static final Set<String> WORDS = new HashSet<>(Arrays.asList(("あ え お ん あっ ああ あれ いや いえ うん うわ えっ ええ おい おっ おお おや くそ こら さあ そう だめ どう なあ なに ねえ はい はっ はあ "
            + "ふう ふん へえ ほう ほら まあ やあ よし わあ わっ ハハ フフ ヘヘ 何 誰 嫌 今 早く 誰だ 何だ 行け 来た 来い 待て 逃げ 嘘 うそ").split(" ")));

    /** 1文字と、その位置（サンプル）。 */
    public static final class Ch {
        final String c;
        public final long pos;

        public Ch(String c, long pos) {
            this.c = c;
            this.pos = pos;
        }

        @Override
        public String toString() {
            return c;
        }
    }

    /** 1人分の文字。 */
    public static final class Part {
        final List<Ch> chars;
        final long end;

        public Part(List<Ch> chars, long end) {
            this.chars = chars;
            this.end = end;
        }
    }

    /** 1つの発話。voicesとlevelsは、0.25秒ごとの声の特徴と音量。 */
    public static final class Scene {
        final long start;
        final float[][] voices;
        final float[] levels;
        final List<Part> parts;

        public Scene(long start, float[][] voices, float[] levels, List<Part> parts) {
            this.start = start;
            this.voices = voices;
            this.levels = levels;
            this.parts = parts;
        }
    }

    /** できあがったセリフ。時刻は秒。 */
    public static final class Line {
        public final double start;
        public double end;
        public final String text;
        public final int speaker;
        private final double heard;

        Line(double start, double heard, String text, int speaker) {
            this.start = start;
            this.heard = heard;
            this.text = text;
            this.speaker = speaker;
        }
    }

    /** できあがった効果音。 */
    public static final class Sound {
        public final double start;
        public final double end;
        public final Caption caption;

        Sound(double start, double end, Caption caption) {
            this.start = start;
            this.end = end;
            this.caption = caption;
        }
    }

    /** 約1秒ごとの、効果音の判定。 */
    public static final class Frame {
        final long pos;
        final List<Caption> sounds;

        public Frame(long pos, List<Caption> sounds) {
            this.pos = pos;
            this.sounds = sounds;
        }
    }

    private static final class Turn {
        List<Ch> chars;
        long end;
        final int speaker;

        Turn(List<Ch> chars, long end, int speaker) {
            this.chars = chars;
            this.end = end;
            this.speaker = speaker;
        }
    }

    private Script() {}

    public static String text(List<Ch> chars) {
        StringBuilder b = new StringBuilder();
        for (Ch c : chars) b.append(c.c);
        return b.toString().trim();
    }

    /** 言葉にならない切れ端か。 */
    static boolean isScrap(List<Ch> chars) {
        String t = text(chars);
        return t.length() <= 2 && !WORDS.contains(t);
    }

    /** 認識した文字を、話す人が替わる所（「・」）で分ける。 */
    static List<List<Ch>> splitTurns(List<Ch> chars) {
        StringBuilder b = new StringBuilder();
        for (Ch c : chars) b.append(c.c);
        List<List<Ch>> out = new ArrayList<>();
        Matcher m = TURN.matcher(b);
        int from = 0;
        while (m.find()) {
            add(out, chars.subList(from, m.start()));
            from = m.start() + 1;
        }
        add(out, chars.subList(from, chars.size()));
        return out;
    }

    private static void add(List<List<Ch>> out, List<Ch> t) {
        while (!t.isEmpty() && t.get(0).c.trim().isEmpty()) t = t.subList(1, t.size());
        while (!t.isEmpty() && t.get(t.size() - 1).c.trim().isEmpty()) t = t.subList(0, t.size() - 1);
        if (!t.isEmpty()) out.add(new ArrayList<>(t));
    }

    /** 早く出すぎた最初の1〜2文字や、遅れた最後の1〜2文字を、本来の文に寄せる。 */
    static List<Ch> gather(List<Ch> chars) {
        List<Ch> out = new ArrayList<>(chars);
        int size = out.size();
        for (int n = 2; n >= 1; n--) {
            if (size < n + 2) continue;
            if (far(out, n) && isScrap(out.subList(0, n))) {
                for (int i = n - 1; i >= 0; i--) out.set(i, new Ch(out.get(i).c, out.get(i + 1).pos - RATE / 10));
            }
            int k = size - n;
            if (far(out, k) && isScrap(out.subList(k, size))) {
                for (int i = k; i < size; i++) out.set(i, new Ch(out.get(i).c, out.get(i - 1).pos + RATE / 10));
            }
        }
        return out;
    }

    private static boolean far(List<Ch> c, int i) {
        return c.get(i).pos - c.get(i - 1).pos > RATE * 0.9;
    }

    private static boolean ended(List<Ch> chars, int i) {
        return SENTENCE_END.matcher(text(chars.subList(Math.max(0, i - 5), i))).find();
    }

    /** 長いセリフを、間の空いた所や文の終わりで区切る。 */
    static List<List<Ch>> splitLong(List<Ch> chars) {
        int cut = -1, n = chars.size();
        double best = 0;
        for (int i = 1; i < n; i++) {
            double g = (chars.get(i).pos - chars.get(i - 1).pos) / (double) RATE;
            // 長い間は必ず区切る。文字数が多い時は、中央に近い一番大きな間で区切る
            int edge = Math.min(i, n - i);
            boolean whole = !isScrap(chars.subList(0, i)) && !isScrap(chars.subList(i, n));
            double w = g > 0.9 && whole ? 10 + g : n > LONG && edge >= 4 ? g + 0.1 * edge / n + (ended(chars, i) ? 0.3 : 0) : 0;
            if (w > best) {
                best = w;
                cut = i;
            }
        }
        List<List<Ch>> out = new ArrayList<>();
        if (cut < 0) {
            out.add(chars);
            return out;
        }
        out.addAll(splitLong(chars.subList(0, cut)));
        out.addAll(splitLong(chars.subList(cut, n)));
        return out;
    }

    /** 声が替わった時刻に合わせて、文字を分ける場所。なければ-1 */
    private static int splitAt(List<Ch> chars, long at) {
        double best = 0.45;
        int cut = -1;
        for (int i = 1; i < chars.size(); i++) {
            if (isScrap(chars.subList(0, i)) || isScrap(chars.subList(i, chars.size()))) continue;
            double gap = (chars.get(i).pos - chars.get(i - 1).pos) / (double) RATE;
            double cost = Math.abs(chars.get(i).pos - at) / (double) RATE - Math.min(gap, 0.6) * 0.5 - (ended(chars, i) ? 0.15 : 0);
            if (cost < best) {
                best = cost;
                cut = i;
            }
        }
        return cut;
    }

    /** 1つの発話を、話す人ごとのセリフにする。 */
    private static List<Turn> turns(Scene s, List<Cast.Run> runs) {
        List<Turn> out = new ArrayList<>();
        for (Part part : s.parts) {
            boolean first = true;
            for (List<Ch> turn : splitTurns(part.chars)) {
                List<List<Ch>> pieces = new ArrayList<>();
                List<Ch> rest = turn;
                for (int k = 1; k < runs.size(); k++) {
                    // 名前の分からない声の境目では、文字を分けない
                    if (runs.get(k).speaker < 0 || runs.get(k - 1).speaker < 0 || rest.size() <= 3) continue;
                    int cut = splitAt(rest, s.start + runs.get(k).from * (long) Cast.GRID);
                    if (cut < 0) continue;
                    pieces.add(rest.subList(0, cut));
                    rest = rest.subList(cut, rest.size());
                }
                pieces.add(rest);
                for (List<Ch> p : pieces) {
                    boolean last = p == rest && turn.get(turn.size() - 1) == part.chars.get(part.chars.size() - 1);
                    long from = p.get(0).pos;
                    long to = Math.max(from + RATE / 5, last ? part.end : p.get(p.size() - 1).pos + RATE / 5);
                    // その間にいちばん長く聞こえた声の人とする
                    Map<Integer, Long> amount = new HashMap<>();
                    int speaker = -1;
                    long most = 0;
                    for (Cast.Run r : runs) {
                        long n = Math.min(s.start + r.to * (long) Cast.GRID, Math.min(to, p.get(p.size() - 1).pos + RATE * 2 / 5)) - Math.max(s.start + r.from * (long) Cast.GRID, from);
                        if (n <= 0) continue;
                        long sum = amount.merge(r.speaker, n, Long::sum);
                        if (sum > most) {
                            most = sum;
                            speaker = r.speaker;
                        }
                    }
                    if (speaker < 0 && s.parts.size() > 1 && p.size() <= 2) continue; // 掛け合いの中の、声が分からない切れ端
                    Turn before = out.isEmpty() ? null : out.get(out.size() - 1);
                    // 同じ人の短いセリフが分かれてしまった時は、つなぎ直す
                    if (first && before != null && speaker >= 0 && before.speaker == speaker && from - before.end < RATE * 0.4
                            && before.chars.size() + p.size() <= LONG) {
                        before.chars = new ArrayList<>(before.chars);
                        before.chars.addAll(p);
                        before.end = to;
                    } else {
                        out.add(new Turn(p, to, speaker));
                    }
                }
                first = false;
            }
        }
        return out;
    }

    public static List<Line> speech(List<Scene> scenes) {
        List<float[][]> voices = new ArrayList<>();
        for (Scene s : scenes) voices.add(s.voices);
        List<List<Cast.Run>> cast = Cast.whole(voices);
        List<Line> out = new ArrayList<>();
        for (int k = 0; k < scenes.size(); k++) {
            for (Turn t : turns(scenes.get(k), Cast.hush(cast.get(k), scenes.get(k).levels))) {
                if (isScrap(t.chars) && (t.chars.size() == 1 || KANA.matcher(text(t.chars)).find())) continue; // 雑音から出た切れ端
                List<List<Ch>> pieces = splitLong(gather(t.chars));
                for (int i = 0; i < pieces.size(); i++) {
                    List<Ch> p = pieces.get(i);
                    double heard = (i + 1 < pieces.size() ? p.get(p.size() - 1).pos + RATE / 4 : t.end) / (double) RATE;
                    out.add(new Line(Math.max(0, p.get(0).pos / (double) RATE - LEAD), heard, text(p), t.speaker));
                }
            }
        }
        out.sort((a, b) -> Double.compare(a.start, b.start));
        for (int i = 0; i < out.size(); i++) {
            Line c = out.get(i);
            double need = 0.6 + c.text.length() / READ;
            double end = Math.max(c.heard + 0.25, c.start + Math.max(1.1, need));
            Line next = i + 1 < out.size() ? out.get(i + 1) : null, after = i + 2 < out.size() ? out.get(i + 2) : null;
            // 同じ人が続けて話す時は、読む時間が取れていれば次の字幕に替える
            if (next != null && next.speaker == c.speaker && end > next.start && next.start - c.start >= need * 0.75) end = next.start;
            if (after != null) end = Math.min(end, Math.max(after.start, c.start + 0.5)); // 同時に出すのは2つまで
            c.end = end;
        }
        return out;
    }

    /** 判定した範囲の中で、音量がいちばん急に上がった所を、音の始まりとみなす。values: 0.01秒ごとの音量 */
    private static double onset(float[] values, long pos, int back) {
        int at = Math.round(pos / (RATE / 100f)), found = at;
        float best = 0.7f; // 3デシベル以上の変化だけを使う
        for (int i = Math.max(20, at - back); i < Math.min(values.length - 10, at + 100); i++) {
            float rise = mean(values, i, i + 10) - mean(values, i - 20, i);
            if (rise > best) {
                best = rise;
                found = i;
            }
        }
        return found / 100.0;
    }

    private static float mean(float[] v, int a, int b) {
        float s = 0;
        for (int i = a; i < b; i++) s += v[i];
        return s / (b - a);
    }

    private static final class Event {
        final List<Caption> list = new ArrayList<>();
        int last;
        long pos;
    }

    /** 約1秒ごとの判定を、映像に合った効果音の字幕にまとめる。 */
    public static List<Sound> sounds(List<Frame> frames, float[] values, List<Line> speech) {
        Map<String, Event> open = new HashMap<>();
        List<Event> events = new ArrayList<>();
        for (int i = 0; i < frames.size(); i++) {
            for (Caption s : frames.get(i).sounds) {
                if (s.held) continue;
                Event g = open.get(s.group());
                if (g == null || i - g.last > 2) {
                    g = new Event();
                    open.put(s.group(), g);
                    events.add(g);
                }
                g.last = i;
                g.pos = frames.get(i).pos;
                g.list.add(s);
            }
        }
        List<Sound> out = new ArrayList<>();
        Map<String, double[]> before = new HashMap<>(); // {終わり, 強さ}
        for (Event g : events) {
            Caption sure = g.list.get(0), loud = g.list.get(0); // 名前はいちばん確かな時のもの、強さは鳴り始めの大きさ
            int trends = 0, trend = 0;
            for (int i = 0; i < g.list.size(); i++) {
                Caption c = g.list.get(i);
                if (c.score > sure.score) sure = c;
                if (i < 3 && c.level > loud.level) loud = c;
                if (c.trend != 0) {
                    trends++;
                    trend = c.trend;
                }
            }
            SoundDictionary.Entry e = sure.entry;
            Caption shown = new Caption(e, loud.level, trends > g.list.size() / 2.0 ? trend : 0);
            double start = onset(values, g.list.get(0).from, e.isMusic() ? 120 : e.loop ? 300 : 200), heard = (g.pos + 7800) / (double) RATE;
            double end = e.loop ? Math.min(Math.max(heard - 0.8, start + 1.5), start + 5) : start + 2;
            // 同じ続く音を、何度も知らせない
            double[] last = before.get(sure.group());
            if (e.loop && last != null && start - last[0] < (e.isMusic() ? 30 : 8) && !(shown.level == 2 && last[1] < 2 && !e.isMusic())) {
                last[0] = Math.max(last[0], heard);
                continue;
            }
            before.put(sure.group(), new double[] {Math.max(end, heard), shown.level});
            // 大事でない音は、セリフの合間にだけ出す
            if (e.priority < 5) {
                boolean talking = false;
                Line next = null;
                for (Line c : speech) {
                    talking |= c.start <= start && start < c.end;
                    if (next == null && c.start > start) next = c;
                }
                if (talking || next != null && next.start - start < 1.2) continue;
                if (next != null) end = Math.min(end, next.start);
            }
            out.add(new Sound(start, end, shown));
        }
        out.sort((a, b) -> Double.compare(a.start, b.start));
        return out;
    }
}
