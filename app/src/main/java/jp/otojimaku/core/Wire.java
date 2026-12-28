package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;

/** スマホ→TVで送る中身。効果音は種類の番号札、セリフは文字だけで、音声は送らない。 */
public final class Wire {
    public static final int PORT = 48710;
    public static final int MAX_PACKET = 1024;

    private static final int MAX_SOUNDS = 4;

    private Wire() {}

    public static String sounds(List<Caption> captions) {
        StringBuilder sb = new StringBuilder("S|");
        for (int i = 0; i < captions.size(); i++) {
            Caption c = captions.get(i);
            if (i > 0) sb.append(';');
            sb.append(c.entry.id).append(',').append(c.level).append(',').append(c.trend);
        }
        return sb.toString();
    }

    public static String speech(SpeechLine l) {
        return "T|" + l.id + '|' + (l.fin ? 1 : 0) + '|' + l.speaker + '|' + l.text;
    }

    /** 効果音でない・壊れている場合は null。 */
    public static List<Caption> readSounds(String msg, SoundDictionary dict) {
        if (msg == null || !msg.startsWith("S|")) return null;
        List<Caption> out = new ArrayList<>();
        String body = msg.substring(2);
        if (body.isEmpty()) return out;
        for (String item : body.split(";")) {
            String[] f = item.split(",");
            if (f.length != 3) return null;
            SoundDictionary.Entry e = dict.get(f[0]);
            if (e == null) continue; // 新しい版のスマホから、知らない音が届いた
            try {
                int level = Integer.parseInt(f[1]);
                int trend = Integer.parseInt(f[2]);
                if (level < 0 || level > 2 || trend < -1 || trend > 1) return null;
                out.add(new Caption(e, level, trend));
            } catch (NumberFormatException ex) {
                return null;
            }
            if (out.size() == MAX_SOUNDS) break;
        }
        return out;
    }

    /** セリフでない・壊れている場合は null。 */
    public static SpeechLine readSpeech(String msg) {
        if (msg == null || !msg.startsWith("T|")) return null;
        String[] f = msg.split("\\|", 5);
        if (f.length != 5) return null;
        try {
            int speaker = Integer.parseInt(f[3]);
            if (speaker < -1 || speaker >= SpeakerTracker.MAX_SPEAKERS) return null;
            return new SpeechLine(Long.parseLong(f[1]), f[2].equals("1"), speaker, f[4]);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
