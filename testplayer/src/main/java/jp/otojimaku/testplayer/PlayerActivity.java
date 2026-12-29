package jp.otojimaku.testplayer;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.PlaybackParams;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 動画アプリの代わりに音を鳴らす。block=true なら、音の受け取りを禁じる。
 * talk=true なら会話の音を流し、再生速度・位置の移動・一時停止ができる（声の高さは変えない）。
 */
public final class PlayerActivity extends Activity {
    private static final int RATE = 48000;
    private AudioTrack track;
    private MediaSession session;
    private final Handler ui = new Handler();
    private short[] talk;
    private volatile int next;       // 次に書き込む場所
    private volatile boolean alive = true;
    private int start;               // trackの先頭が、音のどこに当たるか
    private float speed = 1;
    private boolean playing;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean block = getIntent().getBooleanExtra("block", false);
        AudioTrack.Builder t = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .setAllowedCapturePolicy(block ? AudioAttributes.ALLOW_CAPTURE_BY_NONE : AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build());
        session = new MediaSession(this, "test");
        if (getIntent().getBooleanExtra("talk", false)) {
            try (DataInputStream in = new DataInputStream(getAssets().open("talk.pcm"))) {
                byte[] raw = new byte[in.available()];
                in.readFully(raw);
                talk = new short[raw.length / 2];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(talk);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            track = t.setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(RATE).build();
            session.setMetadata(new MediaMetadata.Builder().putLong(MediaMetadata.METADATA_KEY_DURATION, talk.length * 1000L / RATE).build());
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    play(true);
                }

                @Override
                public void onPause() {
                    play(false);
                }

                @Override
                public void onSeekTo(long ms) {
                    seek(ms);
                }

                @Override
                public void onSetPlaybackSpeed(float v) {
                    speed(v);
                }
            });
            session.setActive(true);
            command(getIntent());
            new Thread(this::feed).start();
            report.run();
            return;
        }
        short[] x = new short[RATE];
        for (int i = 0; i < x.length; i++) x[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * i / RATE));
        track = t.setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(x.length * 2).build();
        track.write(x, 0, x.length);
        track.setLoopPoints(0, x.length, -1);
        track.play();
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SET_PLAYBACK_SPEED)
                .setState(PlaybackState.STATE_PLAYING, 60000, 1f).build());
        session.setActive(true);
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        if (talk != null) command(i);
    }

    /** 人の操作の代わり。 */
    private void command(Intent i) {
        if (i.hasExtra("speed")) speed(i.getFloatExtra("speed", 1));
        if (i.hasExtra("at")) seek(i.getIntExtra("at", 0) * 1000L);
        if (i.hasExtra("play")) play(i.getBooleanExtra("play", true));
    }

    private void feed() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); // 実際の動画アプリと同じ
        while (alive) {
            short[] part;
            synchronized (this) {
                int n = playing ? Math.min(RATE / 50, talk.length - next) : 0;
                part = n > 0 ? java.util.Arrays.copyOfRange(talk, next, next + n) : null;
                if (part != null) {
                    int done = track.write(part, 0, part.length, AudioTrack.WRITE_NON_BLOCKING);
                    if (done > 0) next += done;
                }
            }
            SystemClock.sleep(5);
        }
    }

    private synchronized void speed(float v) {
        speed = v;
        track.setPlaybackParams(new PlaybackParams().setSpeed(v).setPitch(1f).setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_DEFAULT));
        if (!playing) track.pause();
        state();
    }

    private synchronized void seek(long ms) {
        track.pause();
        track.flush();
        start = next = (int) Math.min(talk.length, ms * RATE / 1000);
        if (playing) track.play();
        state();
    }

    private synchronized void play(boolean on) {
        playing = on;
        if (on) track.play();
        else track.pause();
        state();
    }

    private long position() {
        return Math.min(talk.length, start + (track.getPlaybackHeadPosition() & 0xffffffffL)) * 1000L / RATE;
    }

    private void state() {
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SET_PLAYBACK_SPEED)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), speed).build());
    }

    private final Runnable report = new Runnable() {
        @Override
        public void run() {
            long at = position();
            if (playing && at >= talk.length * 1000L / RATE - 50) play(false);
            Log.i("OtojimakuPlayer", SystemClock.elapsedRealtime() + " " + at + " " + (playing ? speed : 0) + " 途切れ" + track.getUnderrunCount());
            state();
            ui.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onDestroy() {
        alive = false;
        ui.removeCallbacks(report);
        synchronized (this) {
            track.release();
        }
        session.release();
        super.onDestroy();
    }
}
