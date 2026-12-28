package jp.otojimaku.app;

import android.content.Context;

import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;

import jp.otojimaku.core.SpeechLine;

/** 効果音の判定を待たせないように、セリフの認識を別スレッドで行う。 */
final class SpeechEngine extends Thread {
    interface Listener {
        void onSpeech(SpeechLine line);
        /** 空文字は正常。 */
        void onState(String state);
    }

    private static final class Chunk {
        final float[] audio;
        final float score;

        Chunk(float[] audio, float score) {
            this.audio = audio;
            this.score = score;
        }
    }

    private final Context context;
    private final Listener listener;
    private final ArrayBlockingQueue<Chunk> queue = new ArrayBlockingQueue<>(20); // 約10秒分
    private volatile boolean running = true;
    private volatile boolean ready;
    private volatile boolean dropped;

    SpeechEngine(Context context, Listener listener) {
        super("SpeechEngine");
        this.context = context;
        this.listener = listener;
    }

    void offer(short[] pcm, float speechScore) {
        if (!ready) return;
        float[] audio = new float[pcm.length];
        for (int i = 0; i < pcm.length; i++) audio[i] = pcm[i] / 32768f;
        if (!queue.offer(new Chunk(audio, speechScore))) {
            dropped = true;
            listener.onState("端末の処理が追いつかず、セリフが一部抜けています");
        }
    }

    void shutdown() {
        running = false;
    }

    @Override
    public void run() {
        listener.onState("セリフの認識を準備中（数秒かかります）");
        try (SpeechCore core = new SpeechCore(context)) {
            ready = true;
            listener.onState("");
            while (running) {
                Chunk c = queue.poll(500, TimeUnit.MILLISECONDS);
                if (c == null) continue;
                if (dropped && queue.size() <= 1) {
                    dropped = false;
                    listener.onState("");
                }
                for (SpeechLine line : core.accept(c.audio, c.score, queue.size() > 1)) listener.onSpeech(line);
            }
        } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
            listener.onState("セリフの認識を開始できませんでした: " + e.getMessage());
        } finally {
            ready = false;
        }
    }
}
