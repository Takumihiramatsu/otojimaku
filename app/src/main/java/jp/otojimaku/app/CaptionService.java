package jp.otojimaku.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;

import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.Wire;

/** 字幕の表示・聞き取り・送受信を、他のアプリの利用中も続ける。 */
public final class CaptionService extends Service {
    static final String MODE = "mode";
    static final int MIC_TO_SCREEN = 1; // この端末で聞き、この画面に出す
    static final int NET_TO_SCREEN = 2; // スマホから受け取り、この画面に出す
    static final int MIC_TO_NET = 3;    // この端末で聞き、TVへ送る
    static final int DEMO = 4;          // 表示の確認

    static volatile String status = "停止中";

    private static final int NOTE_ID = 1;
    private static final long NET_TIMEOUT_MS = 2500;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SoundDictionary dict;
    private Settings settings;
    private Overlay overlay;
    private SoundEngine engine;
    private DatagramSocket socket;
    private WifiManager.MulticastLock multicast;
    private PowerManager.WakeLock wake;
    /** 開始し直した後に、古いスレッドの結果が表示されるのを防ぐ番号。 */
    private volatile int session;

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new Settings(this);
        try (InputStream a = getAssets().open("onomatopoeia.tsv"); InputStream b = getAssets().open("yamnet_labels.txt")) {
            dict = SoundDictionary.load(a, b);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int mode = intent == null ? 0 : intent.getIntExtra(MODE, 0);
        if (mode == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        stopWork();
        boolean mic = mode == MIC_TO_SCREEN || mode == MIC_TO_NET;
        foreground(mic);
        final int id = session;
        if (mode != MIC_TO_NET) overlay = new Overlay(this, settings);
        if (mode == MIC_TO_SCREEN) {
            status = "このTVのマイクで聞き取り中";
            overlay.message("おとじまく：聞き取りを開始しました");
            startEngine(id, c -> onUi(id, () -> overlay.show(c)));
        } else if (mode == NET_TO_SCREEN) {
            status = "スマホからの受信待ち";
            overlay.message("おとじまく：スマホからの受信を待っています");
            startReceiver(id);
        } else if (mode == MIC_TO_NET) {
            status = "このスマホで聞き取り、TVへ送信中";
            wake = ((PowerManager) getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "otojimaku:mic");
            wake.acquire(6 * 60 * 60 * 1000L);
            startSender(id);
        } else {
            status = "表示テスト中";
            demo(id, 0);
        }
        return START_NOT_STICKY;
    }

    /** スマホやマイクの置き場所を決めるための目安。 */
    private static String meter(float db) {
        int n = db > -20 ? 5 : db > -30 ? 4 : db > -40 ? 3 : db > -50 ? 2 : db > -62 ? 1 : 0;
        return "■■■■■".substring(0, n) + "□□□□□".substring(n) + (n == 0 ? "（音が入っていません）" : "");
    }

    private interface Sink {
        void accept(List<Caption> captions);
    }

    private void startEngine(int id, Sink sink) {
        engine = new SoundEngine(this, dict, Settings.SENSE_VALUES[settings.sense()], new SoundEngine.Listener() {
            @Override
            public void onCaptions(List<Caption> captions, float db) {
                if (id == session) status = "聞き取り中　マイク音量 " + meter(db);
                sink.accept(captions);
            }

            @Override
            public void onError(String message) {
                onUi(id, () -> {
                    status = message;
                    if (overlay != null) overlay.message(message);
                });
            }
        });
        engine.start();
    }

    private void startSender(int id) {
        final String code = settings.tvCode();
        final String ip = settings.tvIp();
        try {
            socket = new DatagramSocket();
            socket.setBroadcast(true);
        } catch (SocketException e) {
            status = "送信を開始できません: " + e.getMessage();
            return;
        }
        final DatagramSocket out = socket;
        startEngine(id, c -> {
            byte[] data = Wire.encode(code, c).getBytes(StandardCharsets.UTF_8);
            try {
                InetAddress to = InetAddress.getByName(ip.isEmpty() ? "255.255.255.255" : ip);
                out.send(new DatagramPacket(data, data.length, to, Wire.PORT));
                if (id == session) status += "　→ TVへ送信中" + (c.isEmpty() ? "" : "： " + c.get(0));
            } catch (IOException e) {
                if (id == session) status = "TVに送れません。同じWi-Fiにつながっているか確認してください。";
            }
        });
    }

    private void startReceiver(int id) {
        final String code = settings.myCode();
        WifiManager wifi = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        if (wifi != null) {
            multicast = wifi.createMulticastLock("otojimaku");
            multicast.acquire();
        }
        try {
            socket = new DatagramSocket(null);
            socket.setReuseAddress(true);
            socket.bind(new InetSocketAddress(Wire.PORT));
        } catch (SocketException e) {
            status = "受信を開始できません: " + e.getMessage();
            overlay.message(status);
            return;
        }
        final DatagramSocket in = socket;
        final Runnable clear = () -> {
            if (id == session && overlay != null) overlay.show(Collections.emptyList());
        };
        new Thread(() -> {
            byte[] buf = new byte[512];
            while (!in.isClosed()) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    in.receive(p);
                } catch (IOException e) {
                    break;
                }
                String msg = new String(p.getData(), 0, p.getLength(), StandardCharsets.UTF_8);
                List<Caption> captions = Wire.decode(msg, code, dict);
                if (captions == null) continue;
                onUi(id, () -> {
                    status = "スマホから受信中";
                    overlay.show(captions);
                    // 通信が途切れた時に、古い字幕を残さない
                    ui.removeCallbacks(clear);
                    ui.postDelayed(clear, NET_TIMEOUT_MS);
                });
            }
        }, "Receiver").start();
    }

    private void demo(int id, int step) {
        if (id != session) return;
        String[][] steps = {
                {"rain,0,0"}, {"rain,1,1", "footsteps,1,0"}, {"thunder,2,0", "rain,2,0", "m_scary,1,0"},
                {"knock,1,0", "rain,1,-1"}, {"dog,1,0", "laugh,0,0"}, {"explosion,2,0", "scream,2,0"}};
        if (step == steps.length) {
            status = "表示テストが終わりました";
            stopSelf();
            return;
        }
        List<Caption> list = new ArrayList<>();
        for (String s : steps[step]) {
            String[] f = s.split(",");
            list.add(new Caption(dict.get(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2])));
        }
        overlay.show(list);
        ui.postDelayed(() -> demo(id, step + 1), 3000);
    }

    private void onUi(int id, Runnable r) {
        ui.post(() -> {
            if (id == session) r.run();
        });
    }

    private void foreground(boolean mic) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("run", "動作中", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "run")
                .setContentTitle("おとじまく 動作中")
                .setContentText("音声は保存していません")
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_ID, n, mic ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else if (mic && Build.VERSION.SDK_INT >= 30) {
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTE_ID, n);
        }
    }

    private void stopWork() {
        session++;
        ui.removeCallbacksAndMessages(null);
        if (engine != null) engine.shutdown();
        engine = null;
        if (socket != null) socket.close();
        socket = null;
        if (multicast != null && multicast.isHeld()) multicast.release();
        multicast = null;
        if (wake != null && wake.isHeld()) wake.release();
        wake = null;
        if (overlay != null) overlay.remove();
        overlay = null;
    }

    @Override
    public void onDestroy() {
        stopWork();
        if (!status.startsWith("表示テストが")) status = "停止中";
        super.onDestroy();
    }
}
