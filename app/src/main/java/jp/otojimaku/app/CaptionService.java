package jp.otojimaku.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.IOException;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.security.GeneralSecurityException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.Seal;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundPicker;
import jp.otojimaku.core.SpeechLine;
import jp.otojimaku.core.SpeechScreen;
import jp.otojimaku.core.Wire;

/** 字幕の表示・聞き取り・送受信を、他のアプリの利用中も続ける。 */
public final class CaptionService extends Service {
    static final String MODE = "mode";
    static final String SPEECH = "speech";
    static final int HERE = 1;    // この端末で聞き、この画面に出す
    static final int RECEIVE = 2; // スマホから受け取り、この画面に出す
    static final int SEND = 3;    // この端末で聞き、TVへ送る
    static final int DEMO = 4;    // 表示の確認
    static final int DIRECT = 5;  // 動画アプリの音を直接受け取り、聞きながら出す
    static final int PREPARE = 6; // 動画アプリの音を直接受け取り、先に字幕を作ってから出す
    static final int WATCH = 7;   // 前に残した字幕を、動画アプリの音に合わせて出す
    static final String FILE = "file";
    static final String CODE = "code";
    static final String DATA = "data";

    static volatile String status = "停止中";
    /** 動いている方法。止まっていれば0 */
    static volatile int mode;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener looks = (p, key) -> {
        if ("size".equals(key) || "place".equals(key)) rebuild();
    };

    private static final int NOTE_ID = 1;
    private static final long NET_TIMEOUT_MS = 2500;
    private static final long TICK_MS = 300;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SoundDictionary dict;
    private Settings settings;
    private Overlay overlay;
    private SpeechScreen speechScreen = new SpeechScreen();
    private SoundEngine engine;
    private SpeechEngine speechEngine;
    private volatile String speechState = "";
    private DatagramSocket socket;
    private MediaProjection projection;
    private Prepare prepare;
    private Cover cover;
    private String banner = "";
    private WifiManager.MulticastLock multicast;
    private PowerManager.WakeLock wake;
    /** 開始し直した後に、古いスレッドの結果が表示されるのを防ぐ番号。 */
    private volatile int session;

    private interface SoundSink {
        void accept(List<Caption> captions);
    }

    private interface SpeechSink {
        void accept(SpeechLine line);
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onCreate() {
        super.onCreate();
        settings = new Settings(this);
        settings.watch(looks);
        try {
            dict = SoundJudge.dictionary(this);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        mode = intent == null ? 0 : intent.getIntExtra(MODE, 0);
        if (mode == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        stopWork();
        boolean speech = SpeechCore.AVAILABLE && intent.getBooleanExtra(SPEECH, false);
        boolean mic = mode == HERE || mode == SEND;
        boolean direct = mode == DIRECT || mode == PREPARE || mode == WATCH;
        foreground(direct ? 2 : mic ? 1 : 0);
        final int id = session;
        if (mode != SEND) {
            overlay = new Overlay(this, settings);
            tick(id);
        }
        if (direct && !project(intent, id)) return START_NOT_STICKY;
        if (mic || direct) {
            wake = ((PowerManager) getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "otojimaku:mic");
            wake.acquire(6 * 60 * 60 * 1000L);
        }
        if (mode == PREPARE || mode == WATCH) {
            prepare(id, mode == WATCH ? String.valueOf(intent.getStringExtra(FILE)) : null);
        } else if (mode == HERE || direct) {
            status = "聞き取りを開始しています";
            overlay.state(speech ? "セリフの認識を準備しています" : "聞き取りを開始しました");
            if (!speech) ui.postDelayed(() -> onUi(id, () -> {
                if (status.startsWith("聞き取り中")) overlay.state("");
            }), 4000);
            startEngines(id, c -> onUi(id, () -> showSounds(c)),
                    speech ? l -> onUi(id, () -> showSpeech(l)) : null);
        } else if (mode == RECEIVE) {
            String code = settings.myCode();
            status = "スマホからの受信待ち　合言葉 " + code.substring(0, 4) + " " + code.substring(4);
            overlay.state("スマホからの受信を待っています");
            startReceiver(id);
        } else if (mode == SEND) {
            status = "聞き取りを開始しています";
            startSender(id, speech);
        } else {
            status = "表示テスト中";
            demo(id, 0);
        }
        return START_NOT_STICKY;
    }

    /** 動画アプリの音を受け取る許可を使う。 */
    private boolean project(Intent intent, int id) {
        try {
            projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(intent.getIntExtra(CODE, 0), intent.getParcelableExtra(DATA));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    onUi(id, () -> trouble("音の受け取りが終わりました。続ける時は、もう一度始めてください"));
                }
            }, ui);
            return true;
        } catch (RuntimeException e) {
            trouble("音を受け取る許可を使えませんでした: " + e.getMessage());
            return false;
        }
    }

    /** 続けられなくなった時：理由を20秒見せて終わる。 */
    private void trouble(String message) {
        if (cover != null) cover.remove();
        cover = null;
        if (prepare != null) prepare.stop();
        prepare = null;
        status = message;
        if (overlay != null) overlay.state(message);
        final int id = session;
        ui.postDelayed(() -> onUi(id, this::stopSelf), 20000);
    }

    private void prepare(int id, String kept) {
        status = kept != null ? "残した字幕を表示しています" : "先に字幕化しています";
        prepare = new Prepare(this, projection, dict, settings, kept, new Prepare.Listener() {
            @Override
            public void banner(String text) {
                onUi(id, () -> {
                    banner = text;
                    if (!text.isEmpty()) status = text;
                    overlay.state(text);
                });
            }

            @Override
            public void cover(String title, String detail, float part) {
                onUi(id, () -> {
                    if (prepare == null) return;
                    if (cover == null) cover = new Cover(CaptionService.this, new Cover.Listener() {
                        @Override
                        public void finish() {
                            prepare.finish();
                        }

                        @Override
                        public void peek() {
                            prepare.peek();
                        }

                        @Override
                        public void cancel() {
                            stopSelf();
                        }
                    });
                    cover.show(title, detail, part);
                    status = title;
                });
            }

            @Override
            public void uncover() {
                onUi(id, () -> {
                    if (cover != null) cover.remove();
                    cover = null;
                });
            }

            @Override
            public void show(List<SpeechLine> speech, List<Caption> sounds) {
                if (overlay == null) return;
                overlay.showSpeech(speech);
                overlay.showSounds(sounds);
            }

            @Override
            public void failed(String message) {
                onUi(id, () -> trouble(message));
            }
        });
        prepare.start();
        draw(id);
    }

    /** 先に作った字幕を、映像に合わせて出す。 */
    private void draw(int id) {
        if (id != session || prepare == null) return;
        prepare.draw();
        ui.postDelayed(() -> draw(id), 50);
    }

    private void startEngines(int id, SoundSink sounds, SpeechSink speech) {
        if (speech != null) {
            speechEngine = new SpeechEngine(this, new SpeechEngine.Listener() {
                @Override
                public void onSpeech(SpeechLine line) {
                    speech.accept(line);
                }

                @Override
                public void onState(String state) {
                    onUi(id, () -> {
                        speechState = state;
                        if (overlay != null) overlay.state(state);
                    });
                }
            });
            speechEngine.start();
        }
        final SpeechEngine se = speechEngine;
        final AudioManager audio = getSystemService(AudioManager.class);
        engine = new SoundEngine(this, dict, settings.sense(), projection, new SoundEngine.Listener() {
            private int blocked;

            @Override
            public void onCaptions(List<Caption> captions, float db) {
                if (id == session) {
                    // 再生中なのに完全な無音が続く時は、動画アプリが受け取りを禁じている
                    blocked = projection != null && db < -170 && audio.isMusicActive() ? blocked + 1 : 0;
                    if (blocked == 15) onUi(id, () -> trouble("この動画アプリは、音の受け取りを許可していません。マイクで聞く方法を使ってください"));
                    status = "聞き取り中　" + (projection != null ? "動画の音 " : "マイク音量 ") + meter(db) + (speechState.isEmpty() ? "" : "　" + speechState);
                }
                sounds.accept(captions);
            }

            @Override
            public void onAudio(short[] chunk, float speechScore) {
                if (se != null) se.offer(chunk, speechScore);
            }

            @Override
            public void onError(String message) {
                onUi(id, () -> {
                    status = message;
                    if (overlay != null) overlay.state(message);
                });
            }
        });
        engine.start();
    }

    /** スマホやマイクの置き場所を決めるための目安。 */
    private static String meter(float db) {
        int n = db > -20 ? 5 : db > -30 ? 4 : db > -40 ? 3 : db > -50 ? 2 : db > -62 ? 1 : 0;
        return "■■■■■".substring(0, n) + "□□□□□".substring(n) + (n == 0 ? "（音が入っていません）" : "");
    }

    private void startSender(int id, boolean speech) {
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
        new Thread(() -> {
            try {
                final Seal seal = new Seal(code);
                final InetAddress to = InetAddress.getByName(ip.isEmpty() ? "255.255.255.255" : ip);
                ui.post(() -> {
                    if (id != session) return;
                    startEngines(id, c -> send(id, out, to, seal, Wire.sounds(c), 1),
                            // 確定したセリフは、通信の取りこぼしに備えて2回送る（TV側は1回だけ表示する）
                            speech ? l -> send(id, out, to, seal, Wire.speech(l), l.fin ? 2 : 1) : null);
                });
            } catch (GeneralSecurityException | IOException e) {
                if (id == session) status = "送信を開始できません: " + e.getMessage();
            }
        }, "Sender").start();
    }

    private void send(int id, DatagramSocket out, InetAddress to, Seal seal, String text, int times) {
        try {
            for (int i = 0; i < times; i++) {
                byte[] data = seal.seal(text);
                out.send(new DatagramPacket(data, data.length, to, Wire.PORT));
            }
        } catch (GeneralSecurityException | IOException e) {
            if (id == session) status = "TVに送れません。同じWi-Fiにつながっているか確認してください。";
        }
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
            overlay.state(status);
            return;
        }
        final DatagramSocket in = socket;
        final Runnable clear = () -> {
            if (id == session && overlay != null) overlay.showSounds(Collections.emptyList());
        };
        new Thread(() -> {
            final Seal seal;
            try {
                seal = new Seal(code);
            } catch (GeneralSecurityException e) {
                if (id == session) status = "受信を開始できません: " + e.getMessage();
                return;
            }
            byte[] buf = new byte[Wire.MAX_PACKET];
            while (!in.isClosed()) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                try {
                    in.receive(p);
                } catch (IOException e) {
                    break;
                }
                String msg = seal.open(p.getData(), p.getLength());
                if (msg == null) {
                    if (id == session && status.startsWith("スマホからの受信待ち") && !status.endsWith("います")) {
                        status += "　※合言葉が違うスマホから届いています";
                    }
                    continue;
                }
                final List<Caption> captions = Wire.readSounds(msg, dict);
                final SpeechLine line = Wire.readSpeech(msg);
                onUi(id, () -> {
                    status = "スマホから受信中";
                    overlay.state("");
                    if (line != null) showSpeech(line);
                    if (captions != null) {
                        showSounds(captions);
                        // 通信が途切れた時に、古い字幕を残さない
                        ui.removeCallbacks(clear);
                        ui.postDelayed(clear, NET_TIMEOUT_MS);
                    }
                });
            }
        }, "Receiver").start();
    }

    private void showSounds(List<Caption> captions) {
        boolean talking = !speechScreen.visible(SystemClock.elapsedRealtime()).isEmpty();
        if (overlay != null) overlay.showSounds(SoundPicker.forScreen(captions, talking));
    }

    private void showSpeech(SpeechLine line) {
        long now = SystemClock.elapsedRealtime();
        speechScreen.update(line, now);
        if (overlay != null) overlay.showSpeech(speechScreen.visible(now));
    }

    /** 読み終わる時間が過ぎたセリフを消す。 */
    private void tick(int id) {
        if (id != session || overlay == null || prepare != null) return;
        overlay.showSpeech(speechScreen.visible(SystemClock.elapsedRealtime()));
        ui.postDelayed(() -> tick(id), TICK_MS);
    }

    private void demo(int id, int step) {
        if (id != session) return;
        String[] sounds = {"water>rain,0,0", "car,1,1", "thunder,2,0;water>rain,2,0",
                "phone,1,0", "dog,1,0;laugh,0,0", "boom>explosion,2,0;scream,2,0"};
        SpeechLine[] speech = {new SpeechLine(1, true, 0, "雨が降ってきたね"), new SpeechLine(2, false, -1, "急いで"),
                new SpeechLine(2, true, 1, "急いで帰ろう"), new SpeechLine(3, true, 0, "誰か来たみたいだ"),
                new SpeechLine(4, true, 2, "こんばんは、道に迷ってしまって"), new SpeechLine(5, true, 1, "危ない、伏せて")};
        if (step == sounds.length) {
            status = "表示テストが終わりました";
            stopSelf();
            return;
        }
        overlay.showSounds(Wire.readSounds("S|" + sounds[step], dict));
        showSpeech(speech[step]);
        ui.postDelayed(() -> demo(id, step + 1), 3000);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        rebuild(); // スマホの縦横が変わったら、画面の幅に合わせて作り直す
    }

    /** 画面の幅や、文字の大きさ・場所に合わせて作り直す。出ている字幕はそのまま残す。 */
    private void rebuild() {
        if (overlay == null) return;
        Overlay old = overlay;
        old.remove();
        overlay = new Overlay(this, settings);
        overlay.copy(old);
    }

    private void onUi(int id, Runnable r) {
        ui.post(() -> {
            if (id == session) r.run();
        });
    }

    /** @param kind 0=表示だけ 1=マイク 2=動画アプリの音 */
    private void foreground(int kind) {
        NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        nm.createNotificationChannel(new NotificationChannel("run", "動作中", NotificationManager.IMPORTANCE_LOW));
        Notification n = new Notification.Builder(this, "run")
                .setContentTitle("おとじまく 動作中")
                .setContentText("押すと操作の画面が開きます。音声は保存していません")
                .addAction(new Notification.Action.Builder(null, "停止する", PendingIntent.getService(this, 1,
                        new Intent(this, CaptionService.class).putExtra(MODE, 0), PendingIntent.FLAG_IMMUTABLE)).build())
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class),
                        PendingIntent.FLAG_IMMUTABLE))
                .setOngoing(true)
                .build();
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTE_ID, n, kind == 2 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    : kind == 1 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
        } else if (kind == 2) {
            startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);
        } else if (kind == 1 && Build.VERSION.SDK_INT >= 30) {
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
        if (speechEngine != null) speechEngine.shutdown();
        speechEngine = null;
        speechState = "";
        speechScreen = new SpeechScreen();
        if (prepare != null) prepare.stop();
        prepare = null;
        if (cover != null) cover.remove();
        cover = null;
        banner = "";
        if (projection != null) projection.stop();
        projection = null;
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
        settings.unwatch(looks);
        mode = 0;
        if (!status.startsWith("表示テストが")) status = "停止中";
        super.onDestroy();
    }
}
