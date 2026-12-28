package jp.otojimaku.core;

/** 雑音を「うん」「ハハ」などと聞き間違えた字幕を防ぐ。 */
public final class SpeechFilter {
    private static final int SPEECH_CLASSES = 6; // YAMNetの先頭6種類が人の話し声

    private SpeechFilter() {}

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
