package jp.otojimaku.core;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;

/**
 * 端末に残す字幕。文字・時刻と、映像に合わせるための音量の記録（0.05秒ごと・4つの高さ）だけを持つ。
 * 音量の記録から元の音は作れない。音声と映像は持たない。
 */
public final class Kept {
    private static final int MARK = 0x4f544f31;  // 形式の印。形式を変えたら変える
    private static final int FINE = 256;         // 音量の記録の細かさ

    /** 一覧に出すための、先頭の部分。 */
    public static final class Head {
        /** 動画アプリが教えてくれた、作品を見分ける文字。なければ空文字 */
        public final String film;
        public final String title;
        public final double seconds;
        public final long made;

        public Head(String film, String title, double seconds, long made) {
            this.film = film;
            this.title = title;
            this.seconds = seconds;
            this.made = made;
        }
    }

    public final Head head;
    public final Follower.Trace trace;
    /** 使わない、始めの部分のこまの数 */
    public final int skip;
    /** {覚えた長さ, 作品での位置} */
    public final List<double[]> marks;
    public final List<Script.Line> lines;
    public final List<Script.Sound> sounds;

    public Kept(Head head, Follower.Trace trace, int skip, List<double[]> marks, List<Script.Line> lines, List<Script.Sound> sounds) {
        this.head = head;
        this.trace = trace;
        this.skip = skip;
        this.marks = marks;
        this.lines = lines;
        this.sounds = sounds;
    }

    public void write(OutputStream to) throws IOException {
        DataOutputStream o = new DataOutputStream(to);
        o.writeInt(MARK);
        o.writeUTF(head.film);
        o.writeUTF(head.title);
        o.writeDouble(head.seconds);
        o.writeLong(head.made);
        GZIPOutputStream zip = new GZIPOutputStream(o);
        DataOutputStream z = new DataOutputStream(new java.io.BufferedOutputStream(zip, 1 << 16));
        z.writeInt(skip);
        trace.write(z, skip, FINE);
        z.writeInt(marks.size());
        for (double[] m : marks) {
            z.writeDouble(m[0]);
            z.writeDouble(m[1]);
        }
        z.writeInt(lines.size());
        for (Script.Line l : lines) {
            z.writeDouble(l.start);
            z.writeDouble(l.end);
            z.writeInt(l.speaker);
            z.writeUTF(l.text);
        }
        z.writeInt(sounds.size());
        for (Script.Sound s : sounds) {
            z.writeDouble(s.start);
            z.writeDouble(s.end);
            z.writeUTF(s.caption.entry.id);
            z.writeInt(s.caption.level);
            z.writeInt(s.caption.trend);
        }
        z.flush();
        zip.finish();
        o.flush();
    }

    public static Head head(DataInputStream i) throws IOException {
        if (i.readInt() != MARK) throw new IOException("この版では読めない形式です");
        return new Head(i.readUTF(), i.readUTF(), i.readDouble(), i.readLong());
    }

    public static Kept read(InputStream from, SoundDictionary dict) throws IOException {
        DataInputStream i = new DataInputStream(from);
        Head head = head(i);
        DataInputStream z = new DataInputStream(new java.io.BufferedInputStream(new GZIPInputStream(i), 1 << 16));
        int skip = z.readInt();
        Follower.Trace trace = Follower.Trace.read(z, skip, FINE);
        List<double[]> marks = new ArrayList<>();
        for (int n = z.readInt(); n > 0; n--) marks.add(new double[] {z.readDouble(), z.readDouble()});
        List<Script.Line> lines = new ArrayList<>();
        for (int n = z.readInt(); n > 0; n--) {
            double start = z.readDouble(), end = z.readDouble();
            int speaker = z.readInt();
            Script.Line l = new Script.Line(start, end, z.readUTF(), speaker);
            l.end = end;
            lines.add(l);
        }
        List<Script.Sound> sounds = new ArrayList<>();
        for (int n = z.readInt(); n > 0; n--) {
            double start = z.readDouble(), end = z.readDouble();
            SoundDictionary.Entry e = dict.get(z.readUTF());
            Caption c = e == null ? null : new Caption(e, z.readInt(), z.readInt());
            if (c == null) z.skipBytes(8); // 一覧から外した音
            else sounds.add(new Script.Sound(start, end, c));
        }
        return new Kept(head, trace, skip, marks, lines, sounds);
    }
}
