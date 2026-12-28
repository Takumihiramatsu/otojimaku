package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.FileInputStream;
import java.util.List;

public class CoreTest {
    private static final int RAIN = 283, KNOCK = 353, MUSIC = 132, SCARY = 276;
    private SoundDictionary dict;
    private SoundTracker tracker;
    private long now;

    @Before
    public void setUp() throws Exception {
        dict = SoundDictionary.load(new FileInputStream("src/main/assets/onomatopoeia.tsv"),
                new FileInputStream("src/main/assets/yamnet_labels.txt"));
        tracker = new SoundTracker(dict, 1f);
    }

    private List<Caption> step(float db, Object... classAndScore) {
        float[] s = new float[521];
        for (int i = 0; i < classAndScore.length; i += 2) s[(Integer) classAndScore[i]] = (Float) classAndScore[i + 1];
        now += 488;
        return tracker.update(s, db, now);
    }

    @Test
    public void loudRainAndQuietRainUseDifferentWords() {
        for (int i = 0; i < 4; i++) step(-20f, RAIN, 0.8f);
        assertEquals("どしゃあああ", step(-20f, RAIN, 0.8f).get(0).word());
        List<Caption> c = null;
        for (int i = 0; i < 12; i++) c = step(-45f, RAIN, 0.8f);
        assertEquals("しとしと", c.get(0).word());
    }

    @Test
    public void shortSoundStaysLongEnoughToRead() {
        assertEquals("knock", step(-25f, KNOCK, 0.9f).get(0).entry.id);
        for (int i = 0; i < 4; i++) assertEquals(1, step(-50f).size());
        assertTrue(step(-50f).isEmpty());
    }

    @Test
    public void silenceShowsNothing() {
        for (int i = 0; i < 5; i++) assertTrue(step(-80f, RAIN, 0.9f).isEmpty());
    }

    @Test
    public void musicTakesOneLineAndPrefersMood() {
        List<Caption> c = null;
        for (int i = 0; i < 4; i++) c = step(-25f, MUSIC, 0.9f, SCARY, 0.4f);
        assertEquals(1, c.size());
        assertEquals("m_scary", c.get(0).entry.id);
    }

    @Test
    public void growingSoundIsMarked() {
        List<Caption> c = null;
        for (int i = 0; i < 10; i++) c = step(-55f + i * 4f, RAIN, 0.8f);
        assertEquals(1, c.get(0).trend);
    }

    @Test
    public void soundsSurviveTheTripAndBrokenOnesAreRejected() {
        step(-25f, KNOCK, 0.9f);
        String msg = Wire.sounds(step(-25f, KNOCK, 0.9f));
        assertEquals("knock", Wire.readSounds(msg, dict).get(0).entry.id);
        assertNull(Wire.readSpeech(msg));
        assertNull(Wire.readSounds("S|knock,7,0", dict));
        assertNull(Wire.readSounds("garbage", dict));
    }

    @Test
    public void speechSurvivesTheTrip() {
        SpeechLine l = Wire.readSpeech(Wire.speech(new SpeechLine(42, true, 1, "右|左、どっち？\n")));
        assertEquals("右|左、どっち？", l.text);
        assertEquals("B", l.speakerName());
        assertEquals(42, l.id);
        assertTrue(l.fin);
        assertNull(Wire.readSpeech("T|x|1|0|a"));
        assertNull(Wire.readSpeech("T|1|1|99|a"));
    }

    @Test
    public void longestSpeechFitsInOnePacket() throws Exception {
        char[] c = new char[500];
        java.util.Arrays.fill(c, '漢');
        String msg = Wire.speech(new SpeechLine(Long.MAX_VALUE, true, 7, new String(c)));
        assertTrue(new Seal("12345678").seal(msg).length <= Wire.MAX_PACKET);
    }

    @Test
    public void onlyTheSameCodeCanRead() throws Exception {
        byte[] data = new Seal("12345678").seal("S|rain,1,0");
        assertEquals("S|rain,1,0", new Seal("12345678").open(data, data.length));
        assertNull(new Seal("12345679").open(data, data.length));
        data[20] ^= 1;
        assertNull(new Seal("12345678").open(data, data.length));
        assertNull(new Seal("12345678").open(new byte[5], 5));
    }

    @Test
    public void speechGrowsThenStaysLongEnoughToRead() {
        SpeechScreen s = new SpeechScreen();
        s.update(new SpeechLine(1, false, -1, "おじい"), 0);
        s.update(new SpeechLine(1, true, 0, "おじいさんに会った"), 900);
        assertEquals("おじいさんに会った", s.visible(3900).get(0).text);
        assertTrue(s.visible(5000).isEmpty());
        s.update(new SpeechLine(1, true, 0, "おじいさんに会った"), 5001); // 念押しの2通目
        assertTrue(s.visible(5002).isEmpty());
    }

    @Test
    public void onlyTwoSpeechLinesAndNoiseIsRemoved() {
        SpeechScreen s = new SpeechScreen();
        for (int i = 1; i <= 3; i++) s.update(new SpeechLine(i, true, 0, "発話" + i), 0);
        assertEquals(2, s.visible(1).size());
        assertEquals("発話2", s.visible(1).get(0).text);
        s.update(new SpeechLine(9, false, -1, "うん"), 1);
        s.update(new SpeechLine(9, true, -1, ""), 2);
        for (SpeechLine l : s.visible(3)) assertTrue(l.id != 9);
    }

    @Test
    public void similarVoicesGetTheSameSpeaker() {
        SpeakerTracker t = new SpeakerTracker();
        assertEquals(0, t.assign(new float[] {1, 0.1f, 0}, 2f));
        assertEquals(1, t.assign(new float[] {0, 1, 0.2f}, 2f));
        assertEquals(0, t.assign(new float[] {3, 0.5f, 0.1f}, 1.2f));
        assertEquals(-1, t.assign(new float[] {0, 0, 1}, 1.2f)); // 短いと新しい話者にしない
        assertEquals(-1, t.assign(new float[] {1, 0, 0}, 0.5f));
    }

    @Test
    public void shortTextNeedsAClearVoice() {
        assertTrue(!SpeechFilter.accept("うん", 0.3f));
        assertTrue(SpeechFilter.accept("うん", 0.8f));
        assertTrue(SpeechFilter.accept("危ないから下がって", 0.3f));
        assertTrue(!SpeechFilter.accept("", 1f));
    }

    @Test
    public void twoSpeakersAreSplitButNamesAreKept() {
        assertEquals("－消えてもらおう\n－簡単に消せるかな", SpeechFilter.tidy("・消えてもらおう・簡単に消せるかな"));
        assertEquals("それまでだ", SpeechFilter.tidy("・それまでだ"));
        assertEquals("レオナルド・ダ・ヴィンチの絵", SpeechFilter.tidy("レオナルド・ダ・ヴィンチの絵"));
        assertEquals("－a\n－b", Wire.readSpeech(Wire.speech(new SpeechLine(1, true, -1, "－a\n－b"))).text);
    }
}
