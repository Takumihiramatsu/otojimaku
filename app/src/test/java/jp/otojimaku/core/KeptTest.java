package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** 残した字幕を読み戻しても、同じ文字が同じ時刻に出て、映像にも合うか。 */
public class KeptTest {
    @Test
    public void keepsTextTimesAndSync() throws IOException {
        SoundDictionary dict = SoundDictionary.load(new FileInputStream("src/main/assets/sounds.tsv"),
                new FileInputStream("src/main/assets/ced_labels.txt"), new FileInputStream("src/main/assets/yamnet_labels.txt"));
        float[] film = new float[16000 * 90];
        Random r = new Random(4);
        float level = 0;
        for (int i = 0; i < film.length; i++) {
            if (i % 2400 == 0) level = r.nextFloat() * 0.3f;
            film[i] = level * (float) (Math.sin(i * 0.12) + 0.5 * r.nextGaussian());
        }
        Follower.Trace t = new Follower.Trace();
        t.add(film);
        List<Script.Line> lines = new ArrayList<>();
        Script.Line l = new Script.Line(12.25, 13, "急いで帰ろう", 1);
        l.end = 15.5;
        lines.add(l);
        lines.add(new Script.Line(20, 21, "そうだね", -1));
        List<Script.Sound> sounds = new ArrayList<>();
        sounds.add(new Script.Sound(41.9, 46, new Caption(dict.get("dog"), 2, 1)));
        int skip = 100; // 始めの5秒は、やり直しになって使わない
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        new Kept(new Kept.Head("映画/1200", "映画", 85, 123L), t, skip, Arrays.asList(new double[] {5, 0}, new double[] {6, 1}), lines, sounds).write(o);
        assertTrue("1時間で1MBより小さい: " + o.size(), o.size() * 40 < 1_000_000);

        Kept.Head h = Kept.head(new DataInputStream(new ByteArrayInputStream(o.toByteArray())));
        assertEquals("映画", h.title);
        assertEquals(123L, h.made);
        Kept k = Kept.read(new ByteArrayInputStream(o.toByteArray()), dict);
        assertEquals("映画/1200", k.head.film);
        assertEquals(1, k.marks.get(1)[1], 0);
        assertEquals("急いで帰ろう", k.lines.get(0).text);
        assertEquals(12.25, k.lines.get(0).start, 0);
        assertEquals(15.5, k.lines.get(0).end, 0);
        assertEquals(-1, k.lines.get(1).speaker);
        assertEquals(new Caption(dict.get("dog"), 2, 1).toString(), k.sounds.get(0).caption.toString());

        Follower f = new Follower(k.trace, k.skip);
        for (int i = 16000 * 40; i < 16000 * 55; i += 1600) f.add(Arrays.copyOfRange(film, i, i + 1600));
        assertTrue(f.found());
        assertEquals(55, f.seconds(), 0.11);
    }

    @Test(expected = IOException.class)
    public void refusesOtherFiles() throws IOException {
        Kept.read(new ByteArrayInputStream(new byte[200]), null);
    }
}
