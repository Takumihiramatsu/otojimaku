package jp.otojimaku.app;

import android.content.Context;

import com.k2fsa.sherpa.onnx.AudioEvent;
import com.k2fsa.sherpa.onnx.AudioTagging;
import com.k2fsa.sherpa.onnx.AudioTaggingConfig;
import com.k2fsa.sherpa.onnx.AudioTaggingModelConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;

/** 直近2秒の音の種類を、CEDという判定AIで調べる（527種類）。 */
final class Tagger implements AutoCloseable {
    static final boolean AVAILABLE = true;
    private static final int CLASSES = 527;

    private final AudioTagging model;

    Tagger(Context context) {
        AudioTaggingModelConfig m = new AudioTaggingModelConfig();
        m.setCed("tag/ced.onnx");
        m.setNumThreads(2);
        AudioTaggingConfig c = new AudioTaggingConfig();
        c.setModel(m);
        c.setLabels("tag/labels.csv");
        c.setTopK(CLASSES);
        model = new AudioTagging(context.getAssets(), c);
    }

    float[] run(float[] audio) {
        float[] out = new float[CLASSES];
        OfflineStream s = model.createStream();
        try {
            s.acceptWaveform(audio, Classifier.RATE);
            for (AudioEvent e : model.compute(s, CLASSES)) out[e.getIndex()] = e.getProb();
        } finally {
            s.release();
        }
        return out;
    }

    @Override
    public void close() {
        model.release();
    }
}
