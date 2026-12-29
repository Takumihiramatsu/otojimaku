package jp.otojimaku.app;

import android.annotation.TargetApi;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.WindowManager;
import android.widget.TextView;

import java.util.List;
import java.util.Locale;

/**
 * 動画アプリの音と再生位置を、この端末の中で受け取れるかを調べる。
 * 音は大きさを見るだけで、録音も文字起こしもしない。相手のアプリが禁じている場合は「受け取れない」と出る。
 */
@TargetApi(29)
public final class ProbeService extends Service {
    static final String CODE = "code";
    static final String DATA = "data";
    static final int SECONDS = 90;
    /** 調べている間はtrue */
    static volatile boolean busy;
    private static final String CHANNEL = "probe";
    private static final boolean CAPTURE = android.os.Build.VERSION.SDK_INT >= 29;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private volatile boolean running;
    private volatile int heard;      // 音が入っていた回数（0.1秒ごと）
    private volatile String recordError = "";
    private MediaProjection projection;
    private WindowManager wm;
    private TextView view;
    private long began;
    private int active;              // 何かが再生中だった秒数
    private int heardWhileActive;
    private int moved;               // 再生位置が進んだ秒数
    private long lastPosition = -1;
    private String player = "";
    private long actions;
    private boolean session;

    @Override
    public IBinder onBind(Intent i) {
        return null;
    }

    @Override
    public int onStartCommand(Intent i, int flags, int id) {
        if (i == null || running) return START_NOT_STICKY;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CHANNEL, "調査", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, CHANNEL).setSmallIcon(R.mipmap.ic_launcher).setContentTitle("おとじまく：調査中").build();
        if (CAPTURE) startForeground(2, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        else startForeground(2, n);
        running = busy = true;
        began = SystemClock.elapsedRealtime();
        showOverlay();
        if (CAPTURE) { // Android 9までは、再生位置だけを調べる
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(i.getIntExtra(CODE, 0), i.getParcelableExtra(DATA));
            new Thread(this::listen, "Probe").start();
        }
        ui.post(tick);
        return START_NOT_STICKY;
    }

    /** 音の大きさだけを見る。 */
    private void listen() {
        AudioRecord r = null;
        try {
            AudioPlaybackCaptureConfiguration c = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN).build();
            r = new AudioRecord.Builder().setAudioPlaybackCaptureConfig(c)
                    .setAudioFormat(new AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_IN_STEREO).build())
                    .setBufferSizeInBytes(48000).build();
            r.startRecording();
            short[] buf = new short[9600]; // 0.1秒
            while (running) {
                int n = r.read(buf, 0, buf.length);
                if (n < 0) throw new IllegalStateException("read " + n);
                int max = 0;
                for (int k = 0; k < n; k++) max = Math.max(max, Math.abs(buf[k]));
                if (max > 30) heard++;
            }
        } catch (RuntimeException e) {
            recordError = String.valueOf(e.getMessage());
            Log.w("Otojimaku", "調査: 音を受け取れない", e);
        } finally {
            if (r != null) r.release();
        }
    }

    private final Runnable tick = new Runnable() {
        private int before;

        @Override
        public void run() {
            boolean playing = getSystemService(AudioManager.class).isMusicActive();
            int now = heard;
            if (playing) {
                active++;
                if (now > before) heardWhileActive++;
            }
            before = now;
            readPosition();
            int left = SECONDS - (int) ((SystemClock.elapsedRealtime() - began) / 1000);
            boolean enough = active >= 20 && (!CAPTURE || heardWhileActive >= 5 || active >= 40) && (moved >= 5 || active >= 40);
            if (left <= 0 || enough) {
                finish();
                return;
            }
            view.setText("おとじまく：調査中（あと" + left + "秒以内）\n"
                    + (active == 0 ? "動画アプリを開いて、セリフのある場面を再生してください" : "そのまま再生を続けてください")
                    + "\n音：" + sound(false) + "\n再生位置：" + position(false));
            ui.postDelayed(this, 1000);
        }
    };

    private void readPosition() {
        if (!allowed(this)) return;
        List<MediaController> all;
        try {
            all = getSystemService(MediaSessionManager.class).getActiveSessions(new ComponentName(this, MediaAccess.class));
        } catch (SecurityException e) {
            return;
        }
        for (MediaController c : all) {
            PlaybackState s = c.getPlaybackState();
            if (s == null || s.getState() != PlaybackState.STATE_PLAYING) continue;
            session = true;
            player = c.getPackageName();
            actions = s.getActions();
            long at = s.getPosition();
            if (at >= 0 && s.getLastPositionUpdateTime() > 0) {
                at += (long) ((SystemClock.elapsedRealtime() - s.getLastPositionUpdateTime()) * s.getPlaybackSpeed());
                if (lastPosition >= 0 && at > lastPosition) moved++;
                lastPosition = at;
            }
            return;
        }
    }

    private String sound(boolean end) {
        if (!CAPTURE) return "受け取れない（Android 10から。この端末は" + android.os.Build.VERSION.RELEASE + "）";
        if (heardWhileActive >= 3) return "受け取れる";
        if (!recordError.isEmpty()) return "受け取れない（" + recordError + "）";
        if (active >= 10) return end ? "受け取れない（再生中なのに無音）" : "まだ無音";
        return end ? "判定できない（再生中の動画が見つからない）" : "再生待ち";
    }

    private String position(boolean end) {
        if (!allowed(this)) return "判定できない（「通知へのアクセス」が未許可）";
        if (moved >= 3) return String.format(Locale.JAPAN, "分かる（%d分%02d秒）", lastPosition / 60000, lastPosition / 1000 % 60);
        if (session) return end ? "分からない（位置の情報がない）" : "確認中";
        return end ? "分からない（再生の情報がない）" : "再生待ち";
    }

    private void finish() {
        boolean seek = (actions & PlaybackState.ACTION_SEEK_TO) != 0;
        boolean speed = (actions & PlaybackState.ACTION_SET_PLAYBACK_SPEED) != 0;
        String text = "音の受け取り：" + sound(true) + "\n再生位置：" + position(true)
                + "\n位置の移動：" + (seek ? "できる" : "できない・不明") + "\n早送り：" + (speed ? "できる" : "できない・不明")
                + "\nアプリ：" + (player.isEmpty() ? "不明" : player);
        new Settings(this).saveProbe(text);
        Log.i("Otojimaku", "調査の結果: " + text.replace('\n', ' '));
        stopWork();
        view.setText("おとじまく：調査が終わりました\n" + text);
        ui.postDelayed(this::stopSelf, 15000);
    }

    private void stopWork() {
        running = busy = false;
        ui.removeCallbacks(tick);
        if (projection != null) projection.stop();
        projection = null;
    }

    private void showOverlay() {
        float d = getResources().getDisplayMetrics().density;
        view = new TextView(this);
        view.setTextColor(Color.WHITE);
        view.setBackgroundColor(Color.argb(205, 0, 0, 0));
        view.setTypeface(Typeface.DEFAULT_BOLD);
        view.setTextSize(18);
        view.setPadding((int) (16 * d), (int) (10 * d), (int) (16 * d), (int) (10 * d));
        wm = getSystemService(WindowManager.class);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = (int) (40 * d);
        p.y = (int) (28 * d);
        p.alpha = 0.8f;
        wm.addView(view, p);
    }

    /** 「通知へのアクセス」が許可されているか。 */
    static boolean allowed(Context c) {
        String on = android.provider.Settings.Secure.getString(c.getContentResolver(), "enabled_notification_listeners");
        return on != null && on.contains(new ComponentName(c, MediaAccess.class).flattenToString());
    }

    @Override
    public void onDestroy() {
        stopWork();
        ui.removeCallbacksAndMessages(null);
        if (view != null) wm.removeView(view);
        super.onDestroy();
    }
}
