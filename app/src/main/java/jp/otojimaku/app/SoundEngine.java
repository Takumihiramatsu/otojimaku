package jp.otojimaku.app;

import android.annotation.SuppressLint;
import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.projection.MediaProjection;
import android.os.SystemClock;

import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SpeechFilter;

/** マイクの音をその場で判定する。音声は約2秒分だけメモリに置き、保存も送信もしない。 */
final class SoundEngine extends Thread {
    interface Listener {
        void onCaptions(List<Caption> captions, float db);
        /** セリフの認識用。chunkは次の音で上書きされるので、その場で写すこと。 */
        void onAudio(short[] chunk, float speechScore);
        void onError(String message);
    }

    private static final int RATE = Classifier.RATE;
    private static final int HOP = Classifier.HOP;

    private final Context context;
    private final SoundDictionary dict;
    private final int amount;
    private final Listener listener;
    private final MediaProjection projection; // nullならマイクで聞く
    private volatile boolean running = true;

    SoundEngine(Context context, SoundDictionary dict, int amount, MediaProjection projection, Listener listener) {
        super("SoundEngine");
        this.context = context;
        this.dict = dict;
        this.amount = amount;
        this.listener = listener;
        this.projection = projection;
    }

    void shutdown() {
        running = false;
    }

    @Override
    public void run() {
        AudioRecord rec = null;
        DirectInput direct = null;
        SoundJudge judge = null;
        try {
            judge = new SoundJudge(context, dict, amount);
            if (projection != null) direct = new DirectInput(projection);
            else rec = openMic();
            if (rec == null && direct == null) {
                listener.onError("マイクが見つかりません。USBマイクの接続と、マイクの許可を確認してください。");
                return;
            }
            if (rec != null) rec.startRecording();
            short[] chunk = new short[HOP];
            while (running) {
                int got = 0;
                while (got < HOP && running) {
                    int n = rec != null ? rec.read(chunk, got, HOP - got) : direct.read(chunk, got, HOP - got);
                    if (n <= 0) {
                        listener.onError("マイクの音を取得できなくなりました。接続を確認して、もう一度開始してください。");
                        return;
                    }
                    got += n;
                }
                if (!running) break;
                List<Caption> captions = judge.add(chunk, SystemClock.elapsedRealtime());
                listener.onAudio(chunk, SpeechFilter.speechScore(judge.scores()));
                if (captions != null) listener.onCaptions(captions, judge.db());
            }
        } catch (Exception e) {
            listener.onError("音の認識を開始できませんでした: " + e.getMessage());
        } finally {
            if (rec != null) rec.release();
            if (direct != null) direct.close();
            if (judge != null) judge.close();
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
                if (r.getState() == AudioRecord.STATE_INITIALIZED) {
                    AudioDeviceInfo usb = Mics.usb(context);
                    if (usb != null) r.setPreferredDevice(usb);
                    return r;
                }
                r.release();
            } catch (IllegalArgumentException | UnsupportedOperationException ignored) {
                // 次の入力方式を試す
            }
        }
        return null;
    }
}
