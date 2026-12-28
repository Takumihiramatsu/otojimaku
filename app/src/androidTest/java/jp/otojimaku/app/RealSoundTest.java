package jp.otojimaku.app;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.EOFException;
import java.io.InputStream;
import java.util.List;
import java.util.TreeSet;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;

/** 実際の音をAndroid上で判定し、正しい字幕になることを確認する（音源はCIが取得し、リポジトリには置かない）。 */
public class RealSoundTest {
    @Test public void rain() throws Exception { check("rain", "water"); }
    @Test public void dog() throws Exception { check("dog", "dog"); }
    @Test public void glass() throws Exception { check("glass", "crash"); }

    private static void check(String file, String expected) throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        SoundDictionary dict = SoundJudge.dictionary(app);
        TreeSet<String> ids = new TreeSet<>();
        TreeSet<String> texts = new TreeSet<>();
        long began = System.nanoTime();
        int count = 0;
        try (SoundJudge judge = new SoundJudge(app, dict, 1); InputStream raw = test.getAssets().open(file + ".pcm");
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
                List<Caption> now = judge.add(chunk, count * 488L);
                if (now != null) for (Caption x : now) {
                    ids.add(x.entry.id.split(">")[0]);
                    texts.add(x.toString());
                }
                count++;
            }
        }
        Log.i("RealSoundTest", file + " -> " + texts + " 1回あたり"
                + (System.nanoTime() - began) / 1_000_000 / Math.max(1, count) + "ms");
        assertTrue(expected + " が字幕に出ない: " + texts, ids.contains(expected));
    }
}
