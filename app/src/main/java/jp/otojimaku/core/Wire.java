package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;

/** スマホ→TVの通信形式。送るのは「音の種類の番号札」だけで、音声や文章は送らない。 */
public final class Wire {
    public static final int PORT = 48710;

    private Wire() {}

    public static String encode(String code, List<Caption> captions) {
        StringBuilder sb = new StringBuilder("OTO1|").append(code).append('|');
        for (int i = 0; i < captions.size(); i++) {
            Caption c = captions.get(i);
            if (i > 0) sb.append(';');
            sb.append(c.entry.id).append(',').append(c.level).append(',').append(c.trend);
        }
        return sb.toString();
    }

    /** 合言葉が違う・壊れている場合は null。 */
    public static List<Caption> decode(String msg, String code, SoundDictionary dict) {
        String[] p = msg.split("\\|", -1);
        if (p.length != 3 || !p[0].equals("OTO1") || !p[1].equals(code)) return null;
        List<Caption> out = new ArrayList<>();
        if (p[2].isEmpty()) return out;
        for (String item : p[2].split(";")) {
            String[] f = item.split(",");
            if (f.length != 3) return null;
            SoundDictionary.Entry e = dict.get(f[0]);
            if (e == null) continue;
            try {
                int level = Integer.parseInt(f[1]);
                int trend = Integer.parseInt(f[2]);
                if (level < 0 || level > 2 || trend < -1 || trend > 1) return null;
                out.add(new Caption(e, level, trend));
            } catch (NumberFormatException ex) {
                return null;
            }
            if (out.size() == SoundTracker.MAX_LINES) break;
        }
        return out;
    }
}
