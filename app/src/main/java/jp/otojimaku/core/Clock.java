package jp.otojimaku.core;

import java.util.Arrays;
import java.util.List;

/**
 * 動画アプリの時計（作品での位置）を、覚えた音の中の位置に直す。
 * marksは {覚えた長さ, 作品での位置}。途中で中断して続きから作った所には、つなぎ目（JOIN）が入る。
 */
public final class Clock {
    /** 作品での位置がこの値なら、つなぎ目の印 */
    public static final double JOIN = -1;
    private static final double AROUND = 30;

    private Clock() {
    }

    /** 動画アプリの申告は揺れるので、前後30秒のずれの中央を使う。つなぎ目の向こう側は混ぜない。 */
    public static double learned(List<double[]> marks, double at) {
        int near = -1;
        for (int i = 0; i < marks.size(); i++) {
            double p = marks.get(i)[1];
            if (p == JOIN || !(Math.abs(p - at) < AROUND)) continue;
            if (near < 0 || Math.abs(p - at) <= Math.abs(marks.get(near)[1] - at)) near = i;
        }
        if (near < 0) return Double.NaN;
        int from = near, to = near + 1;
        while (from > 0 && marks.get(from - 1)[1] != JOIN) from--;
        while (to < marks.size() && marks.get(to)[1] != JOIN) to++;
        double[] gaps = new double[to - from];
        int n = 0;
        for (double[] m : marks.subList(from, to)) if (Math.abs(m[1] - at) < AROUND) gaps[n++] = m[0] - m[1];
        Arrays.sort(gaps, 0, n);
        return at + gaps[n / 2];
    }
}
