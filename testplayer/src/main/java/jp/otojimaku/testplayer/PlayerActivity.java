package jp.otojimaku.testplayer;

import android.app.Activity;
import android.app.PictureInPictureParams;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaMetadata;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;
import android.os.Handler;
import android.os.SystemClock;
import android.util.Log;
import android.util.Rational;
import android.view.View;

import java.io.DataInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * 動画アプリの代わりに音を鳴らす。block=true なら、音の受け取りを禁じる。
 * talk=true なら会話の音を流し、再生速度・位置の移動・一時停止ができる（声の高さは変えない）。
 * full=true なら横向きの全画面。ホームへ出た時は、pip=true なら小窓になり、そうでなければ止まる（実際の動画アプリと同じ）。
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
    private sonic.Sonic sonic;
    private short[] ready;           // 書き込みを待っている音
    private int sent;
    private boolean ended;
    private boolean playing;
    private boolean pip;
    private boolean full;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        boolean block = getIntent().getBooleanExtra("block", false);
        AudioAttributes.Builder kind = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE);
        if (android.os.Build.VERSION.SDK_INT >= 29) {
            kind.setAllowedCapturePolicy(block ? AudioAttributes.ALLOW_CAPTURE_BY_NONE : AudioAttributes.ALLOW_CAPTURE_BY_ALL);
        }
        AudioTrack.Builder t = new AudioTrack.Builder()
                .setAudioAttributes(kind.build())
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
            session.setMetadata(new MediaMetadata.Builder().putString(MediaMetadata.METADATA_KEY_TITLE, "試験の作品")
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, talk.length * 1000L / RATE).build());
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
        pip = i.getBooleanExtra("pip", pip);
        full = i.getBooleanExtra("full", full);
        if (full) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().getDecorView().setBackgroundColor(0xFF2B5A7A);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        if (i.hasExtra("speed")) speed(i.getFloatExtra("speed", 1));
        if (i.hasExtra("at")) seek(i.getIntExtra("at", 0) * 1000L);
        if (i.hasExtra("play")) play(i.getBooleanExtra("play", true));
    }

    private void feed() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); // 実際の動画アプリと同じ
        while (alive) {
            synchronized (this) {
                if (playing && ready == null) ready = more();
                if (playing && ready != null) {
                    int done = track.write(ready, sent, ready.length - sent, AudioTrack.WRITE_NON_BLOCKING);
                    if (done > 0) sent += done;
                    if (sent >= ready.length) ready = null;
                }
            }
            SystemClock.sleep(5);
        }
    }

    /** 次の約0.02秒。早送りは、多くの動画アプリが使うExoPlayerと同じく、アプリの中でSonicを使って行う。 */
    private short[] more() {
        int n = Math.min((int) (RATE / 50 * speed), talk.length - next);
        if (n <= 0 && ended) return null;
        sent = 0;
        if (speed == 1) {
            if (n <= 0) return null;
            next += n;
            return java.util.Arrays.copyOfRange(talk, next - n, next);
        }
        if (n > 0) {
            sonic.writeShortToStream(java.util.Arrays.copyOfRange(talk, next, next + n), n);
            next += n;
        } else {
            ended = true;
            sonic.flushStream();
        }
        short[] out = new short[sonic.samplesAvailable()];
        int got = out.length == 0 ? 0 : sonic.readShortFromStream(out, out.length);
        return got == 0 ? null : java.util.Arrays.copyOf(out, got);
    }

    private synchronized void speed(float v) {
        long at = position();
        speed = v;
        seek(at);
    }

    private synchronized void seek(long ms) {
        track.pause();
        track.flush();
        start = next = (int) Math.min(talk.length, ms * RATE / 1000);
        ready = null;
        ended = false;
        sonic = new sonic.Sonic(RATE, 1);
        sonic.setSpeed(speed);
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
        return (long) Math.min(talk.length, start + (track.getPlaybackHeadPosition() & 0xffffffffL) * (double) speed) * 1000L / RATE;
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
    protected void onUserLeaveHint() {
        super.onUserLeaveHint();
        if (pip && playing) enterPictureInPictureMode(new PictureInPictureParams.Builder().setAspectRatio(new Rational(16, 9)).build());
    }

    @Override
    protected void onStop() {
        super.onStop();
        if (full && talk != null && playing) play(false);
    }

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
