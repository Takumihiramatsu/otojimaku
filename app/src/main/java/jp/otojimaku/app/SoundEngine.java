package jp.otojimaku.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.os.SystemClock;

import org.tensorflow.lite.Interpreter;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundTracker;

/** マイクの音をその場で判定する。音声は約1秒分だけメモリに置き、保存も送信もしない。 */
final class SoundEngine extends Thread {
    interface Listener {
        void onCaptions(List<Caption> captions);
        void onError(String message);
    }

    private static final int RATE = 16000;
    private static final int WINDOW = 15600;
    private static final int HOP = 7800;

    private final Context context;
    private final SoundDictionary dict;
    private final float sensitivity;
    private final Listener listener;
    private volatile boolean running = true;

    SoundEngine(Context context, SoundDictionary dict, float sensitivity, Listener listener) {
        super("SoundEngine");
        this.context = context;
        this.dict = dict;
        this.sensitivity = sensitivity;
        this.listener = listener;
    }

    void shutdown() {
        running = false;
    }

    @Override
    public void run() {
        AudioRecord rec = null;
        Interpreter tflite = null;
        try {
            tflite = new Interpreter(loadModel(), new Interpreter.Options().setNumThreads(2));
            rec = openMic();
            if (rec == null) {
                listener.onError("マイクが見つかりません。USBマイクの接続と、マイクの許可を確認してください。");
                return;
            }
            rec.startRecording();
            SoundTracker tracker = new SoundTracker(dict, sensitivity);
            short[] chunk = new short[HOP];
            float[] window = new float[WINDOW];
            float[][] scores = new float[1][521];
            ByteBuffer input = ByteBuffer.allocateDirect(WINDOW * 4).order(ByteOrder.nativeOrder());
            while (running) {
                int got = 0;
                while (got < HOP && running) {
                    int n = rec.read(chunk, got, HOP - got);
                    if (n <= 0) {
                        listener.onError("マイクの音を取得できなくなりました。接続を確認して、もう一度開始してください。");
                        return;
                    }
                    got += n;
                }
                if (!running) break;
                System.arraycopy(window, HOP, window, 0, WINDOW - HOP);
                double sum = 0;
                for (int i = 0; i < HOP; i++) {
                    float v = chunk[i] / 32768f;
                    window[WINDOW - HOP + i] = v;
                    sum += v * v;
                }
                float db = (float) (20 * Math.log10(Math.sqrt(sum / HOP) + 1e-9));
                input.rewind();
                input.asFloatBuffer().put(window);
                tflite.run(input, scores);
                listener.onCaptions(tracker.update(scores[0], db, SystemClock.elapsedRealtime()));
            }
        } catch (Exception e) {
            listener.onError("音の認識を開始できませんでした: " + e.getMessage());
        } finally {
            if (rec != null) rec.release();
            if (tflite != null) tflite.close();
        }
    }

    @SuppressLint("MissingPermission") // 画面側で許可を確認してから開始する
    private AudioRecord openMic() {
        int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        int size = Math.max(min, RATE * 4);
        // 自動音量調整やノイズ除去が弱い入力を優先（効果音が消されないように）
        int[] sources = {MediaRecorder.AudioSource.UNPROCESSED, MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC};
        for (int source : sources) {
            try {
                AudioRecord r = new AudioRecord(source, RATE, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, size);
                if (r.getState() == AudioRecord.STATE_INITIALIZED) return r;
                r.release();
            } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
                // 次の入力方式を試す
            }
        }
        return null;
    }

    private ByteBuffer loadModel() throws IOException {
        try (AssetFileDescriptor fd = context.getAssets().openFd("yamnet.tflite");
             FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            return in.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(), fd.getDeclaredLength());
        }
    }
}
