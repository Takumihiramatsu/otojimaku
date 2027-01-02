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
 * series=3 なら3話の作品で、終わると次の話へ進む（auto=falseなら進まない。skipend=trueなら、終わりの1割を飛ばして進む）。
 * リンク https://film.example/play/2?at=20 でも開く。末尾の数字が何話目か、atが前に見た所。
 * fragile=true なら、終わり際に外から止められると、次の話へ自動で進まず、「次のエピソード」のボタンを出して待つ。auto=falseでもボタンを出す。
 * count=6 なら、終わりの画面を6秒出してから、自動で次の話へ進む。
 * lag=8 なら、次の話が始まってlagat（ミリ秒、初めは1200）たった所で、8秒の読み込み待ちになる（通信が遅い時と同じ）。
 * other=true なら、音も題名も違う「別の作品」を流す（逆から鳴らす）。
 * full=true なら横向きの全画面。ホームへ出た時は、pip=true なら小窓になり、そうでなければ止まる（実際の動画アプリと同じ）。
 */
public final class PlayerActivity extends Activity {
    private static final int RATE = 48000;
    private AudioTrack track;
    private MediaSession session;
    private final Handler ui = new Handler();
    private short[] whole;           // 1話目の音。2話目からは、途中で入れ替えた音にする
    private static final double[] TURN = {0, 24.2, 40.0};
    private int episode = 1;
    private int series = 1;
    private boolean auto = true;
    private boolean same;            // どの話も、同じ題名にする
    private boolean skipend;
    private boolean other;
    private boolean fragile;
    private int count;
    private int lag;
    private int lagat = 1200;
    private boolean loading;
    private final Runnable counted = this::pressed;
    private boolean stuck;
    private String info = ""; // none＝再生の情報をいっさい出さない、nolength＝話の長さと題名を出さない
    private String kind = ""; // 終わりの画面の作り。空なら、ふつうのボタン。小窓の間は出さない
    private View button; // 終わりの画面の、次の話へ進むボタン
    private boolean slow;            // 次の話で、等速に戻る
    private boolean leaving;
    private long lastAt;
    private volatile short[] talk;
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
        if (getIntent().getBooleanExtra("talk", false) || getIntent().getData() != null) {
            try (DataInputStream in = new DataInputStream(getAssets().open("talk.pcm"))) {
                byte[] raw = new byte[in.available()];
                in.readFully(raw);
                talk = whole = new short[raw.length / 2];
                ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(whole);
            } catch (IOException e) {
                throw new IllegalStateException(e);
            }
            track = t.setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(RATE).build();
            session.setCallback(new MediaSession.Callback() {
                @Override
                public void onPlay() {
                    if (fragile && position() >= talk.length * 1000L / RATE - 300) seek(0); // 終わりで再生を押すと、同じ話が最初から流れる
                    play(true);
                }

                @Override
                public void onPause() {
                    if (fragile && position() > talk.length * 900L / RATE) stuck = true;
                    play(false);
                }

                @Override
                public void onSkipToNext() {
                    if (episode < series) go(episode + 1, 0);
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
        android.net.Uri link = i.getData();
        series = i.getIntExtra("series", series);
        auto = i.getBooleanExtra("auto", auto);
        same = i.getBooleanExtra("same", same);
        skipend = i.getBooleanExtra("skipend", skipend);
        slow = i.getBooleanExtra("slow", slow);
        fragile = i.getBooleanExtra("fragile", fragile);
        count = i.getIntExtra("count", count);
        lag = i.getIntExtra("lag", lag);
        lagat = i.getIntExtra("lagat", lagat);
        if (i.hasExtra("info")) info = i.getStringExtra("info");
        if (i.hasExtra("card")) kind = i.getStringExtra("card");
        boolean swap = i.getBooleanExtra("other", other) != other;
        other ^= swap;
        pip = i.getBooleanExtra("pip", pip || link != null);
        full = i.getBooleanExtra("full", full || link != null);
        if (link != null) {
            series = 3;
            auto = false;
            String at = link.getQueryParameter("at");
            go(Integer.parseInt(link.getLastPathSegment()), at == null ? 0 : Integer.parseInt(at) * 1000L);
        } else {
            go(i.getIntExtra("episode", episode), swap ? 0 : -1);
        }
        if (full) {
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            getWindow().getDecorView().setBackgroundColor(0xFFB4007A);
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                    | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        if (i.hasExtra("speed")) speed(i.getFloatExtra("speed", 1));
        if (i.hasExtra("at")) seek(i.getIntExtra("at", 0) * 1000L);
        if (i.hasExtra("play")) play(i.getBooleanExtra("play", true));
    }

    /** 別の話に替える。@param ms -1なら、位置と再生の様子はそのまま */
    private synchronized void go(int to, long ms) {
        if (to != episode || ms >= 0) {
            int turn = (int) (TURN[to - 1] * RATE);
            short[] x = new short[whole.length];
            System.arraycopy(whole, turn, x, 0, x.length - turn);
            System.arraycopy(whole, 0, x, x.length - turn, turn);
            if (other) for (int i = 0, j = x.length - 1; i < j; i++, j--) {
                short v = x[i];
                x[i] = x[j];
                x[j] = v;
            }
            episode = to;
            stuck = false;
            ui.removeCallbacks(counted);
            if (button != null) button.setVisibility(View.GONE);
            if (button instanceof EndCard) getWindow().getDecorView().setBackgroundColor(0xFFB4007A);
            talk = x;
            leaving = false;
            if (slow) speed = 1;
            seek(Math.max(0, ms));
        }
        if (info.equals("none")) session.setActive(false);
        if (!info.isEmpty()) session.setMetadata(null);
        else session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, (other ? "別の作品" : "試験の作品") + (series == 1 || same ? "" : " 第" + episode + "話"))
                .putLong(MediaMetadata.METADATA_KEY_DURATION, talk.length * 1000L / RATE).build());
        if (ms >= 0) play(true);
        if (ms >= 0 && lag > 0 && episode > 1) ui.postDelayed(() -> {
            load(true);
            ui.postDelayed(() -> load(false), lag * 1000L);
        }, lagat);
    }

    /** 読み込み待ち。小窓になれるように、再生中の扱いは変えない。 */
    private synchronized void load(boolean on) {
        loading = on;
        Log.i("OtojimakuTest", on ? "読み込み待ち" : "読み込み終わり");
        if (on) track.pause();
        else if (playing) track.play();
        state();
    }

    private void feed() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_AUDIO); // 実際の動画アプリと同じ
        while (alive) {
            synchronized (this) {
                if (playing && !loading && ready == null) ready = more();
                if (playing && !loading && ready != null) {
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
        if (playing && !loading) track.play();
        state();
    }

    private synchronized void play(boolean on) {
        playing = on;
        if (on && !loading) track.play();
        else track.pause();
        state();
    }

    private long position() {
        return (long) Math.min(talk.length, start + (track.getPlaybackHeadPosition() & 0xffffffffL) * (double) speed) * 1000L / RATE;
    }

    private void state() {
        if (info.equals("none")) return;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SET_PLAYBACK_SPEED)
                .setState(playing ? loading ? PlaybackState.STATE_BUFFERING : PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, position(), speed).build());
    }

    private final Runnable report = new Runnable() {
        @Override
        public void run() {
            long at = position();
            long end = talk.length * 1000L / RATE;
            if (playing && skipend && episode < series && at >= end * 9 / 10) {
                go(episode + 1, 0);
            } else if (playing && !loading && (at >= end - 50 || ended && ready == null && at == lastAt)) { // 早送りでは、位置が終わりの少し手前で止まる
                play(false);
                if (episode < series && (!auto || stuck) || episode == series && !kind.isEmpty()) {
                    if (button == null && kind.isEmpty()) {
                        android.widget.Button b = new android.widget.Button(PlayerActivity.this);
                        b.setText("次のエピソード");
                        b.setOnClickListener(v -> pressed());
                        addContentView(button = b, new android.widget.FrameLayout.LayoutParams(600, 200, android.view.Gravity.CENTER));
                    } else if (button == null) {
                        button = new EndCard(PlayerActivity.this, kind, PlayerActivity.this::pressed, () -> {
                            Log.i("OtojimakuTest", "もう一度観る");
                            button.setVisibility(View.GONE);
                            seek(0);
                            play(true);
                        });
                        addContentView(button, new android.widget.FrameLayout.LayoutParams(-1, -1));
                    }
                    if (button instanceof EndCard) {
                        ((EndCard) button).last = episode == series;
                        button.invalidate();
                        getWindow().getDecorView().setBackgroundColor(0xFF00050C); // 終わりの画面には、映像を残さない
                    }
                    if (!kind.isEmpty()) { // 終わると、再生の情報は0秒に戻る
                        start = next = 0;
                        track.flush();
                        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED); // 縦向きに戻る動画アプリもある
                    }
                    button.setVisibility(isInPictureInPictureMode() ? View.GONE : View.VISIBLE);
                    if (count > 0 && episode < series) ui.postDelayed(counted, count * 1000L);
                } else if (episode < series && !leaving) {
                    leaving = true;
                    ui.postDelayed(() -> {
                        if (leaving) go(episode + 1, 0);
                    }, 2000);
                }
            }
            lastAt = at;
            at = position();
            Log.i("OtojimakuPlayer", SystemClock.elapsedRealtime() + " " + at + " " + (playing ? speed : 0) + " 途切れ" + track.getUnderrunCount() + " 第" + episode + "話");
            state();
            // 小窓から戻った知らせが、届かないことがある
            if (button != null && !kind.isEmpty() && !playing) button.setVisibility(isInPictureInPictureMode() ? View.GONE : View.VISIBLE);
            ui.postDelayed(this, 1000);
        }
    };

    /** 画面に触ったことが、この動画アプリまで届いたか。 */
    @Override
    public boolean dispatchTouchEvent(android.view.MotionEvent e) {
        if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN)
            Log.i("OtojimakuTest", "触られた " + Math.round(e.getRawX()) + "," + Math.round(e.getRawY()) + " 覆い" + (e.getFlags() & 3));
        return super.dispatchTouchEvent(e);
    }

    private void pressed() {
        Log.i("OtojimakuTest", "ボタンで次の話へ");
        if (full) setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        go(episode + 1, 0);
    }

    @Override
    public void onPictureInPictureModeChanged(boolean on, android.content.res.Configuration c) {
        super.onPictureInPictureModeChanged(on, c);
        if (button != null && !kind.isEmpty() && !playing) button.setVisibility(on ? View.GONE : View.VISIBLE);
    }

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
