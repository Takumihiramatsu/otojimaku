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
import com.k2fsa.sherpa.onnx.Vad;
import com.k2fsa.sherpa.onnx.VadModelConfig;

import java.util.ArrayList;
import java.util.List;

import jp.otojimaku.core.Cast;
import jp.otojimaku.core.SpeechFilter;
import jp.otojimaku.core.SpeechLine;

/**
 * 日本語のセリフを端末内で文字にする。
 * 話している途中から約1秒ごとに文字を出し、話し終わると、話す人ごとに区切って認識し直す。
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
    private static final float VOICE_ON = 0.35f;
    private static final float VOICE_OFF = 0.2f;
    private static final int MIN_SPEECH = RATE / 4;
    private static final int PAUSE = RATE / 2;
    private static final int LONG = RATE * 5;        // 長いセリフは、短い息継ぎでも区切る
    private static final int SHORT_PAUSE = RATE * 15 / 100;
    private static final int MAX_SPEECH = RATE * 12;
    private static final int PAD = RATE * 3 / 10;    // 話す人が替わる所で切った音に足す無音
    private static final int SNAP = RATE / 5;        // 切る場所を、この範囲でいちばん静かな所に合わせる

    private final Vad vad;
    private final OfflineRecognizer recognizer;
    private final SpeakerEmbeddingExtractor voice;
    private final Cast cast = new Cast();

    private final float[] ring = new float[KEEP];
    private final float[] scores = new float[KEEP / Classifier.HOP + 1];
    private final float[] window = new float[VAD_WINDOW];
    private int windowFill;
    private long total;        // 受け取った音の長さ
    private long vadPos;       // そのうち発話の検出が済んだ位置
    private long lastEnd;      // 直前の発話の終わり
    private boolean speaking;
    private long start;
    private int quiet;         // 発話の後に続いている無音の長さ
    private long lastPartial;
    private long partialEvery = PARTIAL_EVERY;
    // 再起動しても番号が必ず大きくなるように、時刻から始める
    private long nextId = System.currentTimeMillis();

    SpeechCore(Context context) {
        AssetManager assets = context.getAssets();
        int threads = Math.max(2, Math.min(4, Runtime.getRuntime().availableProcessors() / 2));

        SileroVadModelConfig silero = new SileroVadModelConfig();
        silero.setModel("speech/vad.onnx");
        silero.setThreshold(VOICE_ON);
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
     * @param behind 処理が遅れている時はtrue。途中の表示を省いて追いつく
     */
    List<SpeechLine> accept(float[] chunk, float speechScore, boolean behind) {
        List<SpeechLine> out = new ArrayList<>();
        scores[(int) (total / Classifier.HOP % scores.length)] = speechScore;
        for (float v : chunk) {
            ring[(int) (total % KEEP)] = v;
            total++;
            window[windowFill++] = v;
            if (windowFill == VAD_WINDOW) {
                windowFill = 0;
                step(vad.compute(window.clone()), behind, out);
            }
        }
        if (speaking && !behind && total - lastPartial >= partialEvery && vadPos - quiet - start >= MIN_SPEECH) {
            long from = Math.max(lastEnd, start - BEFORE);
            long began = System.nanoTime();
            String text = recognize(cut(from, total));
            // 遅い端末では途中表示の間隔を自動で延ばし、処理が溜まらないようにする
            partialEvery = Math.max(PARTIAL_EVERY, (System.nanoTime() - began) * 2 / (1_000_000_000 / RATE));
            lastPartial = total;
            if (SpeechFilter.accept(text, score(from, total))) out.add(new SpeechLine(nextId, false, -1, SpeechFilter.tidy(text)));
        }
        return out;
    }

    private void step(float voiceProbability, boolean behind, List<SpeechLine> out) {
        vadPos += VAD_WINDOW;
        if (!speaking) {
            if (voiceProbability >= VOICE_ON) {
                speaking = true;
                start = vadPos - VAD_WINDOW;
                quiet = 0;
                lastPartial = vadPos;
            }
            return;
        }
        quiet = voiceProbability < VOICE_OFF ? quiet + VAD_WINDOW : 0;
        long length = vadPos - quiet - start;
        if (quiet >= (length >= LONG ? SHORT_PAUSE : PAUSE) || length >= MAX_SPEECH) {
            if (length >= MIN_SPEECH) finish(start, start + length, behind, out);
            speaking = false;
        }
    }

    /** 1つの発話を話す人ごとに分け、1人分ずつ文字にする（まとめて認識すると、2人目のセリフが抜けやすい）。 */
    private void finish(long begin, long end, boolean behind, List<SpeechLine> out) {
        long from = Math.max(lastEnd, begin - BEFORE);
        long to = Math.min(total, end + AFTER);
        lastEnd = end;
        float[] audio = cut(begin, end);
        List<Cast.Run> runs = Cast.hush(cast.part(voicesOf(audio, behind)), audio);
        long a = from;
        for (int i = 0; i < Math.max(1, runs.size()); i++) {
            boolean last = i + 1 >= runs.size();
            long b = last ? to : quietest(begin + runs.get(i).to * (long) Cast.GRID);
            String text = recognize(cut(a, b, i > 0 ? PAD : 0, last ? 0 : PAD));
            boolean ok = SpeechFilter.accept(text, score(a, b));
            int who = ok && i < runs.size() ? runs.get(i).speaker : -1;
            boolean stray = who < 0 && runs.size() > 1 && text.trim().length() <= 2; // 掛け合いの中の、声が分からない切れ端
            out.add(new SpeechLine(nextId++, true, who, ok && !stray ? SpeechFilter.tidy(text) : ""));
            a = b;
        }
    }

    /** 話す人が替わる所の近くで、いちばん静かな瞬間。 */
    private long quietest(long pos) {
        int step = RATE / 100;
        float[] x = cut(pos - SNAP - 2 * step, pos + SNAP + 2 * step);
        double best = Double.MAX_VALUE;
        long at = pos;
        for (int i = 0; i + 5 * step <= x.length; i += step) {
            double sum = 1e-6;
            for (int k = i; k < i + 5 * step; k++) sum += x[k] * x[k];
            sum *= 1 + Math.abs(i - SNAP) / (double) SNAP; // 同じ静かさなら、元の位置に近い方
            if (sum < best) {
                best = sum;
                at = pos - SNAP + i + step / 2;
            }
        }
        return at;
    }

    /** 声の特徴を0.25秒ごとに調べる。処理が遅れている時は、1つおきにして追いつく。 */
    private float[][] voicesOf(float[] audio, boolean behind) {
        if (audio.length < RATE / 4) return new float[0][];
        float[][] out = new float[Math.max(1, (audio.length - Cast.GRID / 2 + Cast.GRID - 1) / Cast.GRID)][];
        int wide = Math.min(audio.length, Cast.WIDE);
        for (int i = 0; i < out.length; i++) {
            if (behind && i % 2 == 1) {
                out[i] = out[i - 1];
                continue;
            }
            int at = Math.max(0, Math.min(audio.length - wide, i * Cast.GRID + Cast.GRID / 2 - wide / 2));
            out[i] = voiceOf(java.util.Arrays.copyOfRange(audio, at, at + wide));
        }
        return out;
    }

    /** この端末で、音の長さに対して認識に何倍の時間がかかるか（0.5なら5秒の音を2.5秒で処理）。 */
    double measure() {
        float[] noise = new float[RATE * 5];
        java.util.Random r = new java.util.Random(1);
        for (int i = 0; i < noise.length; i++) noise[i] = (r.nextFloat() - 0.5f) * 0.1f;
        recognize(noise); // 1回目は準備の時間が混ざるので捨てる
        voicesOf(noise, true);
        long began = System.nanoTime();
        for (int i = 0; i < 3; i++) {
            recognize(noise);
            voicesOf(noise, true);
        }
        return (System.nanoTime() - began) / 1e9 / 15;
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
        return cut(from, to, 0, 0);
    }

    /** 直近の音を取り出す。before, after: 前後に足す無音の長さ */
    private float[] cut(long from, long to, int before, int after) {
        long a = Math.max(Math.max(0, total - KEEP), from);
        int n = (int) Math.max(0, Math.min(to, total) - a);
        float[] out = new float[before + n + after];
        for (int i = 0; i < n; i++) out[before + i] = ring[(int) ((a + i) % KEEP)];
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
