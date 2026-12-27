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
    public void wireRoundTripAndRejectsWrongCode() {
        step(-25f, KNOCK, 0.9f);
        String msg = Wire.encode("1234", step(-25f, KNOCK, 0.9f));
        assertEquals("knock", Wire.decode(msg, "1234", dict).get(0).entry.id);
        assertNull(Wire.decode(msg, "9999", dict));
        assertNull(Wire.decode("OTO1|1234|knock,7,0", "1234", dict));
        assertNull(Wire.decode("garbage", "1234", dict));
    }
}
