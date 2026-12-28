package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/** 雑音を「うん」「ハハ」などと聞き間違えた字幕を防ぐ。 */
public final class SpeechFilter {
    private static final int SPEECH_CLASSES = 6; // YAMNetの先頭6種類が人の話し声

    private static final Pattern TURN = Pattern.compile("(?<![ァ-ヶー])・|・(?![ァ-ヶー])");

    private SpeechFilter() {}

    /** 認識モデルは話す人が替わる所に「・」を入れる。そこで改行して「－」を付ける。 */
    public static String tidy(String text) {
        List<String> parts = new ArrayList<>();
        for (String t : TURN.split(text)) if (!t.trim().isEmpty()) parts.add(t.trim());
        if (parts.size() < 2) return parts.isEmpty() ? "" : parts.get(0);
        return "－" + String.join("\n－", parts);
    }

    public static boolean manySpeakers(String tidied) {
        return tidied.indexOf('\n') >= 0;
    }

    public static float speechScore(float[] scores) {
        float max = 0;
        for (int i = 0; i < SPEECH_CLASSES; i++) max = Math.max(max, scores[i]);
        return max;
    }

    public static boolean accept(String text, float speechScore) {
        int n = text.trim().length();
        return n > 0 && speechScore >= (n <= 4 ? 0.5f : 0.15f);
    }
}
