package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Before;
import org.junit.Test;

import java.io.FileInputStream;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.List;

public class CoreTest {
    private SoundDictionary dict;
    private SoundPicker picker;
    private List<String> ced;
    private List<String> yamnet;
    private long now;

    @Before
    public void setUp() throws Exception {
        String dir = "src/main/assets/";
        dict = SoundDictionary.load(new FileInputStream(dir + "sounds.tsv"), new FileInputStream(dir + "ced_labels.txt"),
                new FileInputStream(dir + "yamnet_labels.txt"));
        ced = Files.readAllLines(Paths.get(dir + "ced_labels.txt"));
        yamnet = Files.readAllLines(Paths.get(dir + "yamnet_labels.txt"));
        picker = new SoundPicker(dict, 1);
    }

    private static float[] scores(List<String> labels, Object... nameAndScore) {
        float[] s = new float[labels.size()];
        for (int i = 0; i < nameAndScore.length; i += 2) s[labels.indexOf(nameAndScore[i])] = (Float) nameAndScore[i + 1];
        return s;
    }

    /** 2つのAIが同じ答えを出した1回分。 */
    private List<Caption> step(float db, Object... nameAndScore) {
        now += 976;
        return picker.update(scores(ced, nameAndScore), scores(yamnet, nameAndScore), db, now);
    }

    private static String names(List<Caption> c) {
        StringBuilder sb = new StringBuilder();
        for (Caption x : c) sb.append(x.entry.name).append(' ');
        return sb.toString().trim();
    }

    @Test
    public void onlyRepeatedSoundsAreShown() {
        assertTrue(step(-20f, "Rain", 0.8f).isEmpty());
        assertEquals("雨 どしゃあああ", names(step(-20f, "Rain", 0.8f)) + " " + picker.update(scores(ced, "Rain", 0.8f),
                scores(yamnet, "Rain", 0.8f), -20f, now + 976).get(0).word());
    }

    @Test
    public void bothModelsMustAgree() {
        for (int i = 0; i < 4; i++) {
            now += 976;
            assertTrue(picker.update(scores(ced, "Car", 0.9f), scores(yamnet, "Speech", 0.9f), -20f, now).isEmpty());
        }
    }

    @Test
    public void unclearKindUsesTheBroadName() {
        step(-20f, "Explosion", 0.5f, "Gunshot, gunfire", 0.45f);
        assertEquals("爆発・銃声", names(step(-20f, "Explosion", 0.5f, "Gunshot, gunfire", 0.45f)));
        for (int i = 0; i < 4; i++) step(-20f);
        step(-20f, "Explosion", 0.8f, "Gunshot, gunfire", 0.2f);
        assertEquals("爆発", names(step(-20f, "Explosion", 0.8f, "Gunshot, gunfire", 0.2f)));
    }

    @Test
    public void soundsThatAreEasilyMistakenAreNeverShown() {
        for (int i = 0; i < 4; i++) assertTrue(step(-20f, "Typing", 0.9f, "Vacuum cleaner", 0.9f, "Wind", 0.9f).isEmpty());
        // 掃除機のほうが強い時に、飛行機と間違えて出さない
        for (int i = 0; i < 4; i++) assertTrue(step(-20f, "Vacuum cleaner", 0.9f, "Aircraft", 0.4f).isEmpty());
    }

    @Test
    public void silenceShowsNothing() {
        for (int i = 0; i < 5; i++) assertTrue(step(-80f, "Rain", 0.9f).isEmpty());
    }

    @Test
    public void onlyMainSoundsWhenAsked() {
        picker = new SoundPicker(dict, 0);
        for (int i = 0; i < 3; i++) assertTrue(step(-20f, "Dog", 0.9f).isEmpty());
        for (int i = 0; i < 3; i++) step(-20f, "Car", 0.9f);
        assertEquals("車", names(step(-20f, "Car", 0.9f)));
    }

    @Test
    public void worksWithOneModelButMoreStrictly() {
        now = 0;
        for (int i = 0; i < 3; i++) assertTrue(picker.update(null, scores(yamnet, "Car", 0.3f), -20f, now += 976).isEmpty());
        for (int i = 0; i < 3; i++) picker.update(null, scores(yamnet, "Car", 0.7f), -20f, now += 976);
        assertEquals("車", names(picker.update(null, scores(yamnet, "Car", 0.7f), -20f, now + 976)));
    }

    @Test
    public void speechComesFirst() {
        List<Caption> c = null;
        for (int i = 0; i < 3; i++) c = step(-20f, "Rain", 0.8f, "Music", 0.9f, "Dog", 0.8f);
        assertEquals("犬 雨", names(SoundPicker.forScreen(c, false)));
        assertEquals("犬", names(SoundPicker.forScreen(c, true)));
    }

    @Test
    public void approachingCarIsMarked() {
        List<Caption> c = null;
        for (int i = 0; i < 8; i++) c = step(-55f + i * 5f, "Car", 0.8f);
        assertEquals(1, c.get(0).trend);
    }

    @Test
    public void soundsSurviveTheTripAndBrokenOnesAreRejected() {
        step(-25f, "Rain", 0.9f);
        String msg = Wire.sounds(step(-25f, "Rain", 0.9f));
        assertEquals("water>rain", Wire.readSounds(msg, dict).get(0).entry.id);
        assertNull(Wire.readSpeech(msg));
        assertNull(Wire.readSounds("S|dog,7,0", dict));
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
