package jp.otojimaku.app;

import android.content.Context;
import android.content.res.AssetManager;

import com.k2fsa.sherpa.onnx.OfflineRecognizer;
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig;
import com.k2fsa.sherpa.onnx.OfflineStream;
import com.k2fsa.sherpa.onnx.OnlineStream;
import com.k2fsa.sherpa.onnx.SileroVadModelConfig;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractor;
import com.k2fsa.sherpa.onnx.SpeakerEmbeddingExtractorConfig;
import com.k2fsa.sherpa.onnx.SpeechSegment;
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.util.ArrayList;
import java.util.List;

import jp.otojimaku.core.SpeakerTracker;
import jp.otojimaku.core.SpeechFilter;
import jp.otojimaku.core.SpeechLine;

/**
 * 日本語のセリフを端末内で文字にする。
 * 話している途中から約1秒ごとに文字を出し、話し終わると認識し直して話者を付ける。
 * 音は直近20秒だけメモリに置き、文字と一緒に捨てる。
 */
final class SpeechCore implements AutoCloseable {
    static final boolean AVAILABLE = true;

    private static final int RATE = Classifier.RATE;
    private static final int VAD_WINDOW = 512;
    private static final int KEEP = RATE * 20;
    private static final int BEFORE = RATE / 2;      // 発話の出だしが欠けないように足す
    private static final int AFTER = RATE * 15 / 100;
    private static final int PARTIAL_EVERY = RATE * 9 / 10;

    private final Vad vad;
    private final OfflineRecognizer recognizer;
    private final SpeakerEmbeddingExtractor voice;
    private final SpeakerTracker speakers = new SpeakerTracker();

    private final float[] ring = new float[KEEP];
    private final float[] scores = new float[KEEP / Classifier.HOP + 1];
    private final float[] window = new float[VAD_WINDOW];
    private int windowFill;
    private long total;        // 受け取った音の長さ
    private long vadPos;       // そのうち発話の検出が済んだ位置
    private long lastEnd;      // 直前の発話の終わり
    private boolean speaking;
    private long start;
    private long lastPartial;
    // 再起動しても番号が必ず大きくなるように、時刻から始める
    private long nextId = System.currentTimeMillis();

    SpeechCore(Context context) {
        AssetManager assets = context.getAssets();
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));

        SileroVadModelConfig silero = new SileroVadModelConfig();
        silero.setModel("speech/vad.onnx");
        silero.setThreshold(0.35f);
        silero.setMinSilenceDuration(0.5f);
        silero.setMinSpeechDuration(0.25f);
        silero.setMaxSpeechDuration(8f);
        silero.setWindowSize(VAD_WINDOW);
        VadModelConfig vc = new VadModelConfig();
        vc.setSileroVadModelConfig(silero);
        vc.setSampleRate(RATE);
        vc.setNumThreads(1);
        vad = new Vad(assets, vc);

        OfflineRecognizerConfig rc = new OfflineRecognizerConfig();
        rc.getModelConfig().getTransducer().setEncoder("speech/encoder.onnx");
        rc.getModelConfig().getTransducer().setDecoder("speech/decoder.onnx");
        rc.getModelConfig().getTransducer().setJoiner("speech/joiner.onnx");
        rc.getModelConfig().setTokens("speech/tokens.txt");
        rc.getModelConfig().setModelType("transducer");
        rc.getModelConfig().setNumThreads(threads);
        recognizer = new OfflineRecognizer(assets, rc);

        voice = new SpeakerEmbeddingExtractor(assets,
                new SpeakerEmbeddingExtractorConfig("speech/speaker.onnx", threads, false, "cpu"));
    }

    /**
     * @param chunk 長さClassifier.HOPの新しい音
     * @param speechScore その音が人の話し声である度合い（0〜1）
     */
    List<SpeechLine> accept(float[] chunk, float speechScore) {
        List<SpeechLine> out = new ArrayList<>();
        scores[(int) (total / Classifier.HOP % scores.length)] = speechScore;
        for (float v : chunk) {
            ring[(int) (total % KEEP)] = v;
            total++;
            window[windowFill++] = v;
            if (windowFill == VAD_WINDOW) {
                windowFill = 0;
                vad.acceptWaveform(window.clone());
                vadPos += VAD_WINDOW;
                step(out);
            }
        }
        if (speaking && total - lastPartial >= PARTIAL_EVERY) {
            lastPartial = total;
            String text = recognize(cut(start, total));
            if (SpeechFilter.accept(text, score(start, total))) out.add(new SpeechLine(nextId, false, -1, text));
        }
        return out;
    }

    private void step(List<SpeechLine> out) {
        while (!vad.empty()) {
            SpeechSegment seg = vad.front();
            int length = seg.getSamples().length;
            long from = Math.max(lastEnd, seg.getStart() - BEFORE);
            lastEnd = seg.getStart() + length;
            long to = Math.min(total, lastEnd + AFTER);
            vad.pop();
            float[] audio = cut(from, to);
            String text = recognize(audio);
            boolean ok = SpeechFilter.accept(text, score(from, to));
            float seconds = length / (float) RATE;
            int who = ok && SpeakerTracker.longEnough(seconds) ? speakers.assign(voiceOf(audio), seconds) : -1;
            out.add(new SpeechLine(nextId++, true, who, ok ? text : ""));
            speaking = false;
        }
        if (vad.isSpeechDetected()) {
            if (!speaking) {
                speaking = true;
                start = Math.max(lastEnd, vadPos - BEFORE - RATE / 4);
                lastPartial = vadPos;
            }
        } else {
            speaking = false;
        }
    }

    private String recognize(float[] audio) {
        OfflineStream s = recognizer.createStream();
        try {
            s.acceptWaveform(audio, RATE);
            recognizer.decode(s);
            return recognizer.getResult(s).getText();
        } finally {
            s.release();
        }
    }

    private float[] voiceOf(float[] audio) {
        OnlineStream s = voice.createStream();
        try {
            s.acceptWaveform(audio, RATE);
            s.inputFinished();
            return voice.compute(s);
        } finally {
            s.release();
        }
    }

    private float[] cut(long from, long to) {
        long a = Math.max(Math.max(0, total - KEEP), from);
        float[] out = new float[(int) Math.max(0, to - a)];
        for (int i = 0; i < out.length; i++) out[i] = ring[(int) ((a + i) % KEEP)];
        return out;
    }

    private float score(long from, long to) {
        float max = 0;
        long last = (total - 1) / Classifier.HOP;
        long begin = Math.max(Math.max(0, last - scores.length + 1), from / Classifier.HOP);
        for (long k = begin; k <= Math.min(last, to / Classifier.HOP + 1); k++) {
            max = Math.max(max, scores[(int) (k % scores.length)]);
        }
        return max;
    }

    @Override
    public void close() {
        vad.release();
        recognizer.release();
        voice.release();
    }
}
