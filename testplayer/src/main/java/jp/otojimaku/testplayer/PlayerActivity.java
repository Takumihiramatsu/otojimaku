package jp.otojimaku.testplayer;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.os.Bundle;

/** 動画アプリの代わりに音を鳴らす。block=true なら、音の受け取りを禁じる。 */
public final class PlayerActivity extends Activity {
    private AudioTrack track;
    private MediaSession session;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        short[] x = new short[48000];
        for (int i = 0; i < x.length; i++) x[i] = (short) (8000 * Math.sin(2 * Math.PI * 440 * i / 48000));
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .setAllowedCapturePolicy(getIntent().getBooleanExtra("block", false)
                                ? AudioAttributes.ALLOW_CAPTURE_BY_NONE : AudioAttributes.ALLOW_CAPTURE_BY_ALL).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(x.length * 2).build();
        track.write(x, 0, x.length);
        track.setLoopPoints(0, x.length, -1);
        track.play();
        session = new MediaSession(this, "test");
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY_PAUSE | PlaybackState.ACTION_SEEK_TO | PlaybackState.ACTION_SET_PLAYBACK_SPEED)
                .setState(PlaybackState.STATE_PLAYING, 60000, 1f).build());
        session.setActive(true);
    }

    @Override
    protected void onDestroy() {
        track.release();
        session.release();
        super.onDestroy();
    }
}
