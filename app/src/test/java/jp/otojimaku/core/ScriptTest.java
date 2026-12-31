package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Random;

/** 先に字幕化する方式の、整え方と時刻合わせの試験（chrome/test/unit.mjs と同じ例を含む）。 */
public class ScriptTest {
    private static final int R = 16000;

    /** 'か@1 んだのは@8' のように、語と始まりの秒から文字の列を作る（1文字0.12秒）。 */
    private static List<Script.Ch> chars(String s) {
        List<Script.Ch> out = new ArrayList<>();
        for (String w : s.split(" ")) {
            String[] p = w.split("@");
            for (int i = 0; i < p[0].length(); i++) {
                out.add(new Script.Ch(p[0].substring(i, i + 1), Math.round((Double.parseDouble(p[1]) + i * 0.12) * R)));
            }
        }
        return out;
    }

    private static Script.Scene scene(String s, String who) {
        List<Script.Ch> c = chars(s);
        float[][] v = new float[who.length()][32];
        float[] level = new float[who.length()];
        for (int i = 0; i < v.length; i++) for (int k = 0; k < 32; k++) {
            v[i][k] = (k == who.charAt(i) - 'A' ? 1 : 0) + 0.12f * (float) Math.sin(i * 7.3 + k * 3.1);
        }
        return new Script.Scene(c.get(0).pos, v, level, Arrays.asList(new Script.Part(c, c.get(c.size() - 1).pos + R / 5)));
    }

    private static String told(Script.Scene... scenes) {
        StringBuilder b = new StringBuilder();
        for (Script.Line l : Script.speech(Arrays.asList(scenes))) {
            b.append(l.speaker < 0 ? "" : String.valueOf((char) ('A' + l.speaker))).append(l.text).append('/');
        }
        return b.toString();
    }

    @Test
    public void strayFirstAndLastCharactersReturnToTheirLine() {
        List<Script.Line> l = Script.speech(Arrays.asList(scene("か@1 んだのはただの弾じゃねえぞ@8", "")));
        assertEquals(1, l.size());
        assertEquals("かんだのはただの弾じゃねえぞ", l.get(0).text);
        assertEquals(7.9, l.get(0).start, 0.11);
        assertEquals("傘が風で舞い/", told(scene("傘が風で舞@2 い@5", "")));
    }

    @Test
    public void longLinesAreCutAtTheEndOfASentence() {
        assertEquals("人口三千五百世界で一番小さな国連加盟国だよ/それがどうかしたのか/",
                told(scene("人口三千五百世界で一番小さな国連加盟国だよそれがどうかしたのか@1", "")));
        assertEquals("おい/どこへ行くんだ/", told(scene("おい@1 どこへ行くんだ@4", "")));
        assertEquals("", told(scene("で@3", ""), scene("った@5", "")));
    }

    @Test
    public void quickExchangeIsSplitAndNamedOverTheWholeFilm() {
        assertEquals("Aどうするルパン/B決まってんだろうが/Aやれやれだぜ/",
                told(scene("どうするルパン@1 決まってんだろうが@2.5", "AAAAAABBBBBBBB"), scene("やれやれだぜ@6", "AAAAAA")));
        assertEquals("Aどうするんだいこれから/", told(scene("どうするんだいこれから@1", "AAAAAAAA")));
    }

    @Test
    public void nameSeparatorIsNotAChangeOfSpeaker() {
        assertEquals("行くぞ/ああ/", told(scene("行くぞ・ああ@1", "")));
        assertEquals("レオナルド・ダ・ヴィンチ/", told(scene("レオナルド・ダ・ヴィンチ@1", "")));
    }

    /** 話し声のように、高さと大きさが変わり続ける音。 */
    private static float[] voice(int seconds, long seed) {
        Random r = new Random(seed);
        float[] x = new float[seconds * R];
        double phase = 0, f = 150, level = 0;
        int change = 0;
        for (int i = 0; i < x.length; i++) {
            if (i >= change) {
                change = i + 1600 + r.nextInt(6400);
                f = 100 + 180 * r.nextDouble();
                level = r.nextInt(4) == 0 ? 0 : 0.05 + 0.3 * r.nextDouble();
            }
            phase += 2 * Math.PI * f / R;
            double s = 0;
            for (int k = 1; k <= 12; k++) s += Math.sin(k * phase) / k;
            x[i] = (float) (level * s * 0.4 + 0.001 * r.nextGaussian());
        }
        return x;
    }

    @Test
    public void spedUpSoundReturnsToItsLengthAndPitch() {
        float[] tone = new float[R * 4];
        for (int i = 0; i < tone.length; i++) tone[i] = (float) (0.3 * Math.sin(2 * Math.PI * 220 * i / R));
        for (double speed : new double[] {1, 1.4, 1.8}) {
            Stretch s = new Stretch();
            int n = 0, cross = 0;
            float before = 0;
            for (int i = 0; i + 1600 <= tone.length; i += 1600) {
                for (float v : s.add(Arrays.copyOfRange(tone, i, i + 1600), speed)) {
                    if (before < 0 && v >= 0) cross++;
                    before = v;
                    n++;
                }
            }
            assertEquals(4 * speed, n / (double) R, 0.12);
            assertEquals(220, cross / (n / (double) R), 4);
        }
    }

    @Test
    public void followsTheFilmThroughJumpsAndPauses() {
        float[] film = voice(300, 5);
        Follower.Trace t = new Follower.Trace();
        t.add(film);
        Follower f = new Follower(t);
        for (int from : new int[] {0, 200, 30}) {
            for (int i = 0; i < 120; i++) f.add(play(film, from * R + i * 1600));
            assertTrue(f.found());
            assertEquals(from + 12, f.seconds(), 0.1);
            for (int i = 0; i < 50; i++) f.add(new float[1600]); // 一時停止
            assertTrue(f.paused());
            assertEquals(from + 12, f.seconds(), 0.2);
            for (int i = 120; i < 150; i++) f.add(play(film, from * R + i * 1600));
            assertEquals(from + 15, f.seconds(), 0.1);
        }
    }

    /** 位置の手がかりをもらった直後は、音で確かめるまで「合っている」と言わない。似た音のある別の話の字幕を選ばないため。 */
    @Test
    public void aHintIsNotSureUntilHeard() {
        float[] film = voice(120, 5);
        Follower.Trace t = new Follower.Trace();
        t.add(film);
        Follower f = new Follower(t);
        for (int i = 0; i < 120; i++) f.add(play(film, 60 * R + i * 1600));
        assertTrue(f.score() >= 0.6);
        f.hint(10, false);
        assertEquals(10, f.seconds(), 0.1);
        assertTrue(f.score() < 0.6);
    }

    private static float[] play(float[] film, int at) {
        float[] x = Arrays.copyOfRange(film, at, at + 1600);
        for (int i = 0; i < x.length; i++) x[i] *= 0.4f; // 音量が違っても合う
        return x;
    }

    @Test
    public void spreadKeepsLengthPitchAndLoudness() {
        float[] fast = new float[48000];
        for (int i = 0; i < fast.length; i++) fast[i] = 0.3f * (float) Math.sin(2 * Math.PI * 440 * i / 16000);
        Spread s = new Spread();
        int n = 0, cross = 0;
        float before = 0, top = 0;
        for (int i = 0; i + 1600 <= fast.length; i += 1600) {
            for (float v : s.add(java.util.Arrays.copyOfRange(fast, i, i + 1600), 1.8)) {
                if (++n < 8000) continue;
                if (before < 0 && v >= 0) cross++;
                before = v;
                top = Math.max(top, v);
            }
        }
        assertEquals(48000 * 1.8, n, 1200);
        assertEquals(440, cross * 16000.0 / (n - 8000), 8);
        assertEquals(0.3, top, 0.06);
    }

    @Test
    public void filmStartingWithSilenceIsFollowedFromTheStart() {
        // 覚えたのは音が出始めた2秒目から。動画アプリの時計で、0秒から見ていると分かっている時
        float[] film = voice(60, 5);
        Follower.Trace t = new Follower.Trace();
        t.add(film);
        Follower f = new Follower(t);
        f.hint(-2);
        for (int i = 0; i < 20; i++) f.add(new float[1600]);
        assertEquals(0, f.seconds(), 0.11);
        assertFalse(f.paused());
        for (int i = 0; i < 80; i++) f.add(java.util.Arrays.copyOfRange(film, i * 1600, (i + 1) * 1600));
        assertEquals(8, f.seconds(), 0.11);
    }

    @Test
    public void anotherFilmIsNotMistaken() {
        Follower.Trace t = new Follower.Trace();
        t.add(voice(300, 5));
        Follower f = new Follower(t);
        float[] other = voice(60, 77);
        int wrong = 0;
        for (int i = 0; i + 1600 <= other.length; i += 1600) {
            f.add(Arrays.copyOfRange(other, i, i + 1600));
            if (f.found()) wrong++;
        }
        assertTrue("誤って合った回数 " + wrong, wrong < 30);
    }

    @Test
    public void captureIsReducedTo16kHz() {
        Downsample d = new Downsample();
        short[] stereo = new short[9600];
        int cross = 0, n = 0;
        float before = 0;
        for (int b = 0; b < 20; b++) {
            for (int i = 0; i < 4800; i++) {
                double p = (b * 4800 + i) / 48000.0;
                stereo[2 * i] = (short) (9000 * Math.sin(2 * Math.PI * 440 * p) + 9000 * Math.sin(2 * Math.PI * 11000 * p));
                stereo[2 * i + 1] = stereo[2 * i];
            }
            for (float v : d.add(stereo, 4800)) {
                if (before < 0 && v >= 0) cross++;
                before = v;
                n++;
            }
        }
        assertEquals(32000, n);
        assertEquals(880, cross, 3); // 16kHzで扱えない高い音は消え、440Hzだけが残る
    }
}
