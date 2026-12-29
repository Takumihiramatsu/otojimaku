package jp.otojimaku.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 表示する音の一覧（sounds.tsv）。Chrome版と同じファイルを使う。 */
public final class SoundDictionary {
    public static final class Entry {
        public final String id;
        /** 1=主な音 2=標準 9=表示しない（取り違えを見分けるためだけ） */
        final int level;
        public final int priority;
        final float threshold;
        final boolean loop;
        public final String name;
        /** 弱い・ふつう・強い */
        public final String[] words;
        public final int[] classes;   // CEDの番号
        public final int[] classes2;  // YAMNetの番号
        final List<Entry> kinds = new ArrayList<>();

        private Entry(String id, int level, int priority, float threshold, boolean loop, String name, String[] words,
                      int[] classes, int[] classes2) {
            this.id = id;
            this.level = level;
            this.priority = priority;
            this.threshold = threshold;
            this.loop = loop;
            this.name = name;
            this.words = words;
            this.classes = classes;
            this.classes2 = classes2;
        }

        public boolean isMusic() {
            return id.equals("music");
        }
    }

    public final List<Entry> entries = new ArrayList<>();
    private final Map<String, Entry> byId = new HashMap<>();

    private SoundDictionary() {}

    public Entry get(String id) {
        return byId.get(id);
    }

    /** @param labels CEDのクラス名 @param labels2 YAMNetのクラス名（どちらも1行に1つ） */
    public static SoundDictionary load(InputStream tsv, InputStream labels, InputStream labels2) throws IOException {
        List<String> ced = lines(labels), yamnet = lines(labels2);
        SoundDictionary d = new SoundDictionary();
        for (String line : lines(tsv)) {
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            String[] c = line.split("\t", -1);
            if (c.length != 10) throw new IOException("sounds.tsv 列は10個必要です: " + line);
            String[] names = c[9].split(";");
            String[] words = Arrays.copyOfRange(c, 6, 9);
            int at = c[0].indexOf('>');
            Entry parent = at < 0 ? null : d.get(c[0].substring(0, at));
            if (at >= 0 && parent == null) throw new IOException("sounds.tsv 大きな名前の行がありません: " + c[0]);
            Entry e = parent == null
                    ? new Entry(c[0], Integer.parseInt(c[1]), Integer.parseInt(c[2]), Float.parseFloat(c[4]),
                            c[3].equals("loop"), c[5], words, index(names, ced), index(names, yamnet))
                    : new Entry(c[0], parent.level, parent.priority, parent.threshold, parent.loop, c[5], words,
                            index(names, ced), index(names, yamnet));
            (parent == null ? d.entries : parent.kinds).add(e);
            if (!e.name.isEmpty()) d.byId.put(e.id, e);
        }
        return d;
    }

    private static int[] index(String[] names, List<String> labels) throws IOException {
        int[] out = new int[names.length];
        for (int i = 0; i < names.length; i++) {
            out[i] = labels.indexOf(names[i]);
            if (out[i] < 0) throw new IOException("sounds.tsv 未知のクラス名 " + names[i]);
        }
        return out;
    }

    private static List<String> lines(InputStream in) throws IOException {
        List<String> out = new ArrayList<>();
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) out.add(line);
        }
        return out;
    }
}
