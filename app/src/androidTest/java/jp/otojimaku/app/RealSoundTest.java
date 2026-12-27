package jp.otojimaku.app;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.util.TreeSet;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundTracker;

/** 実際の音をAndroid上で判定し、正しい字幕になることを確認する（音源はCIが取得し、リポジトリには置かない）。 */
public class RealSoundTest {
    @Test public void rain() throws Exception { check("rain"); }
    @Test public void dog() throws Exception { check("dog"); }
    @Test public void knock() throws Exception { check("knock"); }
    @Test public void glass() throws Exception { check("glass"); }

    private static void check(String expected) throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        SoundDictionary dict = SoundDictionary.load(app.getAssets().open("onomatopoeia.tsv"),
                app.getAssets().open("yamnet_labels.txt"));
        SoundTracker tracker = new SoundTracker(dict, 1f);
        TreeSet<String> ids = new TreeSet<>();
        TreeSet<String> texts = new TreeSet<>();
        long began = System.nanoTime();
        int count = 0;
        try (Classifier c = new Classifier(app); InputStream raw = test.getAssets().open(expected + ".pcm");
             DataInputStream in = new DataInputStream(raw)) {
            byte[] bytes = new byte[Classifier.HOP * 2];
            short[] chunk = new short[Classifier.HOP];
            while (true) {
                try {
                    in.readFully(bytes);
                } catch (EOFException end) {
                    break;
                }
                for (int i = 0; i < chunk.length; i++) {
                    chunk[i] = (short) ((bytes[2 * i] & 0xff) | (bytes[2 * i + 1] << 8));
                }
                float[] scores = c.add(chunk);
                for (Caption x : tracker.update(scores, c.db(), count * 488L)) {
                    ids.add(x.entry.id);
                    texts.add(x.toString());
                }
                count++;
            }
        }
        Log.i("RealSoundTest", expected + " -> " + texts + " 1回あたり"
                + (System.nanoTime() - began) / 1_000_000 / Math.max(1, count) + "ms");
        assertTrue(expected + " が字幕に出ない: " + texts, ids.contains(expected));
    }
}
