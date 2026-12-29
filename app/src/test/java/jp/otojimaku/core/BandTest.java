package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** 字幕の帯：選んだ割合どおりに透けるか。どの色でも文字が読めるか。 */
public class BandTest {
    @Test
    public void clearIsWhatWasChosen() {
        assertEquals(0x80000000, new Band(0, 50).fill(1f));
        assertEquals(0xFF000000, new Band(0, 0).fill(1f));
        assertEquals(0, new Band(0, 100).fill(1f));
        // スマホの窓は0.8の濃さで重なるので、帯を濃くして合わせる。いちばん濃くて透過20%
        for (int clear = 20; clear <= 100; clear += 10) {
            assertEquals((100 - clear) / 100.0, (new Band(0, clear).fill(0.8f) >>> 24) / 255.0 * 0.8, 0.005);
        }
        assertEquals(0xFF, new Band(0, 0).fill(0.8f) >>> 24);
        assertEquals("黒・透過50%", new Band(0, Band.USUAL).label());
        assertEquals("黒・透過100%（帯なし）", new Band(99, 999).label());
    }

    @Test
    public void everyTextIsReadable() {
        for (int i = 0; i < Band.NAMES.length; i++) {
            Band b = new Band(i, 0);
            int back = b.fill(1f);
            for (int c : new int[] {b.text(), b.name(), b.music(), b.trend()}) assertTrue(Band.NAMES[i], contrast(back, c) >= 4.5);
            for (int n = -1; n < 8; n++) assertTrue(Band.NAMES[i] + n, contrast(back, b.speaker(n)) >= 4.5);
            assertTrue(contrast(b.edge(), b.text()) >= 15); // 帯がない時は、縁取りだけで読む
        }
    }

    private static double contrast(int a, int b) {
        double x = light(a), y = light(b);
        return (Math.max(x, y) + 0.05) / (Math.min(x, y) + 0.05);
    }

    private static double light(int rgb) {
        double sum = 0;
        double[] w = {0.2126, 0.7152, 0.0722};
        for (int i = 0; i < 3; i++) {
            double c = (rgb >> (16 - 8 * i) & 255) / 255.0;
            sum += w[i] * (c <= 0.04045 ? c / 12.92 : Math.pow((c + 0.055) / 1.055, 2.4));
        }
        return sum;
    }
}
