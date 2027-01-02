package jp.otojimaku.app;

import android.annotation.SuppressLint;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.os.SystemClock;

import jp.otojimaku.core.Downsample;

/**
 * 動画アプリが鳴らしている音を、マイクを通さず直接受け取る。録音はせず、その場で使って捨てる。
 * 相手のアプリが禁じている場合は無音になる（その制限は回避しない）。
 */
final class DirectInput implements AutoCloseable {
    static final int BLOCK = 1600;                 // 0.1秒（16kHz）
    private static final int FRAMES = BLOCK * 3;   // 48kHz

    private final AudioRecord record;
    private final Downsample down = new Downsample();
    private final short[] raw = new short[FRAMES * 2];
    private float[] rest = new float[0];
    private int used;

    DirectInput(MediaProjection projection) {
        record = start(projection);
    }

    /** 端末が混み合っていると、受け取り口を1度で開けないことがあるので、少し待ってやり直す。 */
    private static AudioRecord start(MediaProjection projection) {
        for (int k = 0; ; k++) {
            AudioRecord r = null;
            try {
                r = open(projection);
                r.startRecording();
                return r;
            } catch (IllegalStateException | UnsupportedOperationException e) {
                if (r != null) r.release();
                if (k >= 9) throw e;
                SystemClock.sleep(300);
            }
        }
    }

    @SuppressLint("MissingPermission") // 画面側で許可を確認してから開始する
    private static AudioRecord open(MediaProjection projection) {
        AudioPlaybackCaptureConfiguration c = new AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
        return new AudioRecord.Builder().setAudioPlaybackCaptureConfig(c)
                .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                .setBufferSizeInBytes(48000 * 4 * 2).build(); // 2秒分
    }

    /** 次の0.1秒。音が届くまで待つ。 */
    float[] block() {
        for (int got = 0; got < raw.length; ) {
            int n = record.read(raw, got, raw.length - got);
            if (n <= 0) throw new IllegalStateException("音を受け取れなくなりました（" + n + "）");
            got += n;
        }
        return down.add(raw, FRAMES);
    }

    /** AudioRecordと同じ形で読む。 */
    int read(short[] out, int from, int count) {
        if (used >= rest.length) {
            rest = block();
            used = 0;
        }
        int n = Math.min(count, rest.length - used);
        for (int i = 0; i < n; i++) out[from + i] = pcm(rest[used + i]);
        used += n;
        return n;
    }

    static short pcm(float v) {
        return (short) Math.max(-32768, Math.min(32767, Math.round(v * 32768)));
    }

    @Override
    public void close() {
        record.release();
    }
}
