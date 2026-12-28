package jp.otojimaku.app;

import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.util.Log;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import java.io.DataInputStream;
import java.io.EOFException;

import jp.otojimaku.core.SpeechFilter;
import jp.otojimaku.core.SpeechLine;

/** 実際の日本語音声を、アプリと同じ流れで文字にできることを確認する。 */
public class RealSpeechTest {
    @Test
    public void japaneseSpeechBecomesCaptions() throws Exception {
        Context app = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Context test = InstrumentationRegistry.getInstrumentation().getContext();
        StringBuilder all = new StringBuilder();
        int partial = 0, chunks = 0;
        long load = System.nanoTime(), began;
        try (Classifier classifier = new Classifier(app); SpeechCore core = new SpeechCore(app);
             DataInputStream in = new DataInputStream(test.getAssets().open("speech.pcm"))) {
            load = System.nanoTime() - load;
            Log.i("RealSpeechTest", String.format("性能テストの値 %.2f", core.measure()));
            began = System.nanoTime();
            byte[] bytes = new byte[Classifier.HOP * 2];
            short[] pcm = new short[Classifier.HOP];
            float[] audio = new float[Classifier.HOP];
            while (true) {
                try {
                    in.readFully(bytes);
                } catch (EOFException end) {
                    break;
                }
                for (int i = 0; i < pcm.length; i++) {
                    pcm[i] = (short) ((bytes[2 * i] & 0xff) | (bytes[2 * i + 1] << 8));
                    audio[i] = pcm[i] / 32768f;
                }
                for (SpeechLine l : core.accept(audio, SpeechFilter.speechScore(classifier.add(pcm)), false)) {
                    if (l.fin) {
                        all.append(l.text);
                        Log.i("RealSpeechTest", "確定 話者" + l.speakerName() + " " + l.text);
                    } else {
                        partial++;
                    }
                }
                chunks++;
            }
        }
        double seconds = chunks * Classifier.HOP / (double) Classifier.RATE;
        double ratio = (System.nanoTime() - began) / 1e9 / seconds;
        Log.i("RealSpeechTest", String.format("準備%.1f秒 途中表示%d回 音声%.1f秒に対する処理時間の割合%.2f",
                load / 1e9, partial, seconds, ratio));
        String text = all.toString();
        for (String word : new String[] {"ヤンバルクイナ", "十八歳", "打ち上げ", "高額であることが課題", "看板"}) {
            assertTrue(word + " がない: " + text, text.contains(word));
        }
        assertTrue("途中の表示が出ていない", partial > 0);
    }
}
