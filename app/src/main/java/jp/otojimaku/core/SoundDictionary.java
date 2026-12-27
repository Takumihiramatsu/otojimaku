package jp.otojimaku.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** onomatopoeia.tsv を読み込む「音 → オノマトペ」の辞書。 */
public final class SoundDictionary {
    public static final class Entry {
        public final String id;
        public final int priority;
        public final float threshold;
        public final boolean loop;
        public final String name;
        /** 弱い・ふつう・強い */
        public final String[] words;
        final int[] classes;

        Entry(String id, int priority, float threshold, boolean loop, String name, String[] words, int[] classes) {
            this.id = id;
            this.priority = priority;
            this.threshold = threshold;
            this.loop = loop;
            this.name = name;
            this.words = words;
            this.classes = classes;
        }

        public boolean isMusic() {
            return name.startsWith("♪");
        }
    }

    public final List<Entry> entries;
    private final Map<String, Entry> byId = new HashMap<>();

    private SoundDictionary(List<Entry> entries) {
        this.entries = entries;
        for (Entry e : entries) byId.put(e.id, e);
    }

    public Entry get(String id) {
        return byId.get(id);
    }

    public static SoundDictionary load(InputStream tsv, InputStream labels) throws IOException {
        Map<String, Integer> index = new HashMap<>();
        for (String label : lines(labels)) index.put(label, index.size());
        List<Entry> out = new ArrayList<>();
        int lineNo = 0;
        for (String line : lines(tsv)) {
            lineNo++;
            if (line.trim().isEmpty() || line.startsWith("#")) continue;
            String[] c = line.split("\t", -1);
            if (c.length != 9) throw new IOException("onomatopoeia.tsv " + lineNo + "行目: 列は9個必要です");
            String[] names = c[8].split(";");
            int[] classes = new int[names.length];
            for (int i = 0; i < names.length; i++) {
                Integer idx = index.get(names[i]);
                if (idx == null) throw new IOException("onomatopoeia.tsv " + lineNo + "行目: 未知のクラス名 " + names[i]);
                classes[i] = idx;
            }
            out.add(new Entry(c[0], Integer.parseInt(c[1]), Float.parseFloat(c[2]), c[3].equals("loop"),
                    c[4], new String[] {c[5], c[6], c[7]}, classes));
        }
        return new SoundDictionary(out);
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
