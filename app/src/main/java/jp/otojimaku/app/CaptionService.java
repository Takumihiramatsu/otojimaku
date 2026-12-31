package jp.otojimaku.app;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.media.AudioManager;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.Reserve;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SoundPicker;
import jp.otojimaku.core.SpeechLine;
import jp.otojimaku.core.SpeechScreen;

/** 字幕の表示と聞き取りを、他のアプリの利用中も続ける。 */
public final class CaptionService extends Service {
    static final String MODE = "mode";
    static final String SPEECH = "speech";
    static final int HERE = 1;    // この端末で聞き、この画面に出す
    static final int DEMO = 4;    // 表示の確認
    static final int DIRECT = 5;  // 動画アプリの音を直接受け取り、聞きながら出す
    static final int PREPARE = 6; // 動画アプリの音を直接受け取り、先に字幕を作ってから出す
    static final int WATCH = 7;   // 前に残した字幕を、動画アプリの音に合わせて出す
    static final int NEXT = 9;    // 予約の次の話へ進める（通知を押した時）
    static final int RESUME = 8;  // 音の受け取りが切れた後、許可をもらい直して続ける
    static final String FILE = "file";
    static final String CODE = "code";
    static final String DATA = "data";

    static volatile String status = "停止中";
    /** 動いている方法。止まっていれば0 */
    static volatile int mode;
    /** 「おとじまく」の画面が開いているか */
    static volatile boolean inside;
    /** 画面の共有を止めた時などに音の受け取りが切れ、続けるには許可がもう一度要る */
    static volatile boolean cut;
    /** 先に字幕化する時の段階。0=動画を待っている 1=作っている 2=できた */
    static volatile int phase;
    /** 今回、作り終えた件数 */
    static volatile int finished;
    private final android.content.SharedPreferences.OnSharedPreferenceChangeListener looks = (p, key) -> {
        if ("size".equals(key) || "place".equals(key)) rebuild();
    };

    private static final int NOTE_ID = 1;
    private static final int DONE_ID = 3;
    private static final int NEXT_ID = 4;
    private static final long TICK_MS = 300;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SoundDictionary dict;
    private Settings settings;
    private Overlay overlay;
    private SpeechScreen speechScreen = new SpeechScreen();
    private SoundEngine engine;
    private SpeechEngine speechEngine;
    private volatile String speechState = "";
    private MediaProjection projection;
    private Prepare prepare;
    private Panel cover;         // 早送りの映像を隠す、全面の黒い画面
    private Panel card;          // 丸いボタンを押した時の案内
    private Bubble bubble;
    private Step step;           // 字幕づくりの今の様子。作っていない時はnull
    private boolean made;        // 字幕ができて、まだ見始めていない
    private boolean away;        // 利用者が、ほかのアプリを使っている。黒い画面を出さない
    private boolean left;        // 動画の全画面から離れた
    private boolean full = true; // 前に出ているアプリが、全画面で動いているか
    private boolean wasFull;
    private boolean indoors;     // 「おとじまく」の画面が開いている
    private String noted = "";
    private int number;          // 予約の何件目を作っているか（0から）
    private volatile boolean last; // 残りの予約は作らず、見始める
    private boolean asking;      // 次の作品を、利用者に再生してもらうのを待っている
    private int maker;           // 前の作品のスレッドから、遅れて届いた知らせを捨てるため

    private static final class Step {
        final String title;
        final String detail;
        final float part;
        final boolean resting;

        Step(String title, String detail, float part, boolean resting) {
            this.title = title;
            this.detail = detail;
            this.part = part;
            this.resting = resting;
        }
    }
    private String banner = "";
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
        if (intent != null && intent.getIntExtra(MODE, 0) == NEXT) {
            if (mode == 0) stopSelf();
            else carry();
            return START_NOT_STICKY;
        }
        if (intent != null && intent.getIntExtra(MODE, 0) == RESUME) {
            again(intent);
            return START_NOT_STICKY;
        }
        mode = intent == null ? 0 : intent.getIntExtra(MODE, 0);
        if (mode == 0) {
            stopSelf();
            return START_NOT_STICKY;
        }
        stopWork();
        boolean speech = SpeechCore.AVAILABLE && intent.getBooleanExtra(SPEECH, false);
        boolean mic = mode == HERE;
        boolean direct = mode == DIRECT || mode == PREPARE || mode == WATCH;
        foreground(direct ? 2 : mic ? 1 : 0);
        final int id = session;
        overlay = new Overlay(this, settings, this::front);
        tick(id);
        if (direct && !project(intent, id)) return START_NOT_STICKY;
        if (mic || direct) {
            wake = ((PowerManager) getSystemService(Context.POWER_SERVICE))
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "otojimaku:mic");
            wake.acquire(10 * 60 * 60 * 1000L);
        }
        if (mode == PREPARE || mode == WATCH) {
            number = finished = phase = 0;
            last = false;
            if (mode == PREPARE) { // 予約がなければ、1件だけの予約として扱う。作っている間に足せる
                Reserve r = settings.reserve();
                r.tidy();
                r.count(Math.max(1, r.size()));
                r.mark(0, Reserve.State.MAKE, "");
                settings.saveReserve(r);
            }
            prepare(id, mode == WATCH ? String.valueOf(intent.getStringExtra(FILE)) : null, null);
        } else if (mode == HERE || direct) {
            status = "聞き取りを開始しています";
            overlay.state(speech ? "セリフの認識を準備しています" : "聞き取りを開始しました");
            if (!speech) ui.postDelayed(() -> onUi(id, () -> {
                if (status.startsWith("聞き取り中")) overlay.state("");
            }), 4000);
            startEngines(id, c -> onUi(id, () -> showSounds(c)),
                    speech ? l -> onUi(id, () -> showSpeech(l)) : null);
        } else {
            status = "表示テスト中";
            demo(id, 0);
        }
        return START_NOT_STICKY;
    }

    /** 動画アプリの音を受け取る許可を使う。 */
    private boolean project(Intent intent, int id) {
        try {
            final MediaProjection now = projection = getSystemService(MediaProjectionManager.class)
                    .getMediaProjection(intent.getIntExtra(CODE, 0), intent.getParcelableExtra(DATA));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override
                public void onStop() {
                    onUi(id, () -> lost(now));
                }
            }, ui);
            return true;
        } catch (RuntimeException e) {
            if (cut) say("音を受け取る許可を使えませんでした。もう一度お試しください", 8000);
            else trouble("音を受け取る許可を使えませんでした: " + e.getMessage());
            return false;
        }
    }

    /** 音の受け取りが切れた。利用者が「共有を停止」を押した時や、機種によっては画面をロックした時。作った字幕は残して、続きを待つ。 */
    private void lost(MediaProjection which) {
        if (which != projection) return;
        projection = null;
        if (prepare == null) {
            trouble("音の受け取りが止まりました。もう一度始めてください");
            return;
        }
        cut = true;
        prepare.cut();
        android.util.Log.i("Otojimaku", "音の受け取りが切れた");
        status = prepare.watching() ? "音の受け取りが止まったため、字幕を止めています" : "音の受け取りが止まったため、字幕づくりを中断しています";
        if (step == null) step = new Step(status, "", -1, true);
        else step = new Step(status, step.detail, step.part, true);
        paint();
    }

    /** 許可をもらい直して、続きから始める。 */
    private void again(Intent intent) {
        if (prepare == null) {
            if (mode == 0) stopSelf();
            return;
        }
        foreground(2);
        final int id = session;
        if (!project(intent, id)) return;
        cut = false;
        prepare.resume(projection);
        if (prepare.watching()) {
            step = null;
            say("動画を再生すると、字幕が続きから出ます", 8000);
        } else {
            status = "字幕づくりを続けられます。動画アプリで再生してください";
            step = new Step("字幕づくりを中断しています", "動画アプリで再生すると、続きから作ります", step == null ? -1 : step.part, true);
        }
        paint();
    }

    /** 続けられなくなった時：理由を20秒見せて終わる。 */
    private void trouble(String message) {
        closeAll();
        if (prepare != null) prepare.stop();
        prepare = null;
        status = message;
        if (overlay != null) overlay.state(message);
        final int id = session;
        ui.postDelayed(() -> onUi(id, this::stopSelf), 20000);
    }

    /** 「（2/3件目）」。1件だけなら空文字 */
    private String tag() {
        int all = mode == PREPARE ? settings.reserve().size() : 1;
        return all < 2 ? "" : "（" + Math.min(all, number + 1) + "/" + all + "件目）";
    }

    /** 予約の次の作品に移る。 */
    private void advance(int id) {
        Prepare old = prepare;
        Reserve r = settings.reserve();
        r.mark(number, Reserve.State.DONE, old.title());
        finished++;
        if (number + 1 >= r.size()) { // 直前に、残りの予約が外された
            settings.saveReserve(r);
            enough();
            return;
        }
        r.mark(++number, Reserve.State.MAKE, "");
        settings.saveReserve(r);
        int volume = old.hand();
        old.stop();
        boolean link = r.get(number).link();
        // ほかのアプリを使っている間は、勝手に画面を切り替えない
        prepare(id, null, new Prepare.Prior(old.film(), old.end(), old.app(), link, link && away, number + 1, old.stopped(), volume));
        if (link && !away) open(r.get(number).url);
    }

    /** 予約したリンクを、動画アプリで開く。 */
    private void open(String url) {
        Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        String app = prepare == null ? "" : prepare.app();
        try {
            if (app.isEmpty()) throw new ActivityNotFoundException();
            startActivity(new Intent(i).setPackage(app));
        } catch (ActivityNotFoundException e) {
            try {
                startActivity(i);
            } catch (RuntimeException e2) {
                android.util.Log.w("Otojimaku", "リンクを開けません", e2);
            }
        }
    }

    /** 残りの予約をやめて、できた字幕で見る。 */
    private void enough() {
        List<Shelf.Item> all = new Shelf(this).list();
        if (all.isEmpty()) {
            stopSelf();
            return;
        }
        asking = false;
        step = null;
        made = true;
        phase = 2;
        prepare.stop();
        prepare(session, all.get(0).file.getName(), null);
        paint();
    }

    private void prepare(int id, String kept, Prepare.Prior prior) {
        final int mine = ++maker;
        status = kept != null ? "残した字幕を表示しています" : "先に字幕化しています";
        prepare = new Prepare(this, projection, dict, settings, kept, prior, new Prepare.Listener() {
            private void onUi(int id, Runnable r) {
                CaptionService.this.onUi(id, () -> {
                    if (mine == maker) r.run();
                });
            }

            @Override
            public String tag() {
                return CaptionService.this.tag();
            }

            @Override
            public boolean more() {
                return !last && mode == PREPARE && number + 1 < settings.reserve().size();
            }

            @Override
            public void made() {
                onUi(id, () -> advance(id));
            }

            @Override
            public boolean flows() {
                Reserve r = settings.reserve();
                return more() && !r.get(number + 1).link();
            }

            @Override
            public void next() {
                onUi(id, () -> pressNext());
            }

            @Override
            public void look() {
                onUi(id, () -> {
                    PipGuard guard = PipGuard.now();
                    if (guard != null && prepare != null && !between && !prepare.app().isEmpty() && guard.ended(prepare.app())) prepare.over();
                });
            }

            @Override
            public void ask(String title, String detail) {
                onUi(id, () -> {
                    asking = true;
                    phase = 1;
                    status = title;
                    step = new Step(title, detail, -1, true);
                    paint();
                    say(title + "。" + detail, 9000);
                    call(NEXT_ID, title, detail, openNext());
                });
            }

            @Override
            public void banner(String text) {
                onUi(id, () -> {
                    banner = text;
                    if (!text.isEmpty()) status = text;
                    overlay.state(text);
                });
            }

            @Override
            public void progress(String title, String detail, float part, boolean resting) {
                onUi(id, () -> {
                    if (prepare == null || cut) return;
                    if (asking && !resting) {
                        asking = false;
                        getSystemService(NotificationManager.class).cancel(NEXT_ID);
                    }
                    boolean stopped = resting && (step == null || !step.resting);
                    step = new Step(title, detail, part, resting);
                    phase = 1;
                    status = title;
                    if (!resting && prepare.app().isEmpty() && PipGuard.now() != null) prepare.guess(PipGuard.now().video());
                    if (carrying && !resting && !prepare.arriving() && !away) { // 次の話が始まった
                        carrying = false;
                        ui.postDelayed(() -> onUi(id, () -> {
                            if (!away && !between && step != null && !step.resting) leave();
                        }), 2500);
                    }
                    if (away && left && !between && !resting && returned()) back(); // 動画の全画面に戻って再生した
                    paint();
                    if (stopped) say("字幕づくりを中断しました。動画アプリで再生すると、続きから作ります", 6000);
                });
            }

            @Override
            public void uncover() {
                onUi(id, () -> {
                    step = null;
                    paint();
                });
            }

            @Override
            public void ready(String text) {
                onUi(id, () -> {
                    boolean several = !CaptionService.this.tag().isEmpty(), elsewhere = several || away || !video() && wasFull;
                    Reserve r = settings.reserve();
                    if (mode == PREPARE && prepare != null) {
                        r.mark(number, Reserve.State.DONE, prepare.title());
                        settings.saveReserve(r);
                    }
                    finished++;
                    phase = 2;
                    step = null;
                    away(false);
                    made = elsewhere;
                    paint();
                    if (elsewhere) finished();
                    banner(finished > 1 ? finished + "件の字幕ができました。動画アプリで作品を等速で再生すると、その作品の字幕が出ます" : text);
                });
            }

            @Override
            public void show(List<SpeechLine> speech, List<Caption> sounds) {
                if (overlay == null) return;
                overlay.showSpeech(speech);
                overlay.showSounds(sounds);
                if (made && !speech.isEmpty()) { // 見始めた
                    made = false;
                    paint();
                }
            }

            @Override
            public void failed(String message) {
                onUi(id, () -> trouble(message));
            }
        });
        prepare.aside(away); // 次の作品に移っても、ほかのアプリを使っていることは変わらない
        prepare.start();
        if (!drawing) draw(id);
        drawing = true;
    }

    /** 今の様子に合わせて、黒い画面・丸いボタン・通知を出し分ける。 */
    private void paint() {
        boolean hide = step != null && !step.resting && !indoors && !away;
        boolean veiled = veil() || between; // 小窓を先に隠してから、黒い画面を外す
        if (hide) {
            if (cover == null) cover = new Panel(this, true, elsewhere(), coverChoices(), null);
            cover.show(step.title, step.detail, step.part);
        } else if (cover != null) {
            cover.remove();
            cover = null;
        }
        boolean round = !hide && !indoors && !veiled && (step != null || made || cut); // 「おとじまく」の画面には、同じことが書いてある
        if (round) {
            if (bubble == null) bubble = new Bubble(this, this::openCard);
            boolean rest = step != null && step.resting;
            bubble.show(made ? "完成" : asking ? "次へ" : rest ? "中断中" : "作成中", made ? 1 : step == null ? -1 : step.part, made ? Ui.GOOD : rest ? 0xFFFF9F6B : Ui.AMBER, !rest && !made);
        } else if (bubble != null) {
            bubble.remove();
            bubble = null;
        }
        if (card != null) {
            if (round || veiled || shownCard == 9 && hide) fillCard();
            else closeCard();
        }
        note();
    }

    /** 作っている間は、動画アプリの小窓も隠す。@return 隠せているか */
    private boolean veil() {
        PipGuard guard = PipGuard.now();
        if (guard == null) return false;
        if (step == null) {
            guard.uncover();
            return false;
        }
        String word = asking ? "次の作品を待っています" : step.title.split("　")[0];
        return guard.cover(word, asking ? "押すと、次へ進められます" : step.resting ? "押すと、続け方を選べます" : step.detail.split("　")[0], step.part, watcher);
    }

    private final PipGuard.Owner watcher = new PipGuard.Owner() {
        @Override
        public void pressed() {
            openCard();
        }

        @Override
        public void grown() {
            back();
        }
    };

    /** 小窓だった動画が、全画面に戻った。作っている途中なら、すぐに黒い画面を出す。 */
    private void back() {
        if (step == null || step.resting || prepare == null || between || !away) return;
        PipGuard guard = PipGuard.now();
        if (guard == null) {
            away(false);
            paint();
            return;
        }
        guard.close(() -> {
        });
        away(false);
        paint();
        guard.openLater(1000);
    }

    /** 予約の次の話が始まらない時に、動画アプリの「次のエピソード」を押す。黒い画面の下は見えないので、幕を閉めて、少しの間だけ外す。 */
    private void pressNext() {
        PipGuard guard = PipGuard.now();
        if (guard == null) {
            Trail.add(this, PipGuard.allowed(this) ? "次のボタン：小窓を隠す機能が止まっている（許可を入れ直すと直る）" : "次のボタン：「作成中の小窓を隠す」の許可がないので、押せない");
            return;
        }
        if (prepare == null || prepare.app().isEmpty() || between) return;
        final Prepare p = prepare;
        if (cover == null) {
            if (guard.next(p.app(), p.turn())) p.pressed();
            return;
        }
        final int id = session;
        between = true;
        guard.close(() -> onUi(id, () -> {
            if (cover != null) cover.remove();
            cover = null;
            ui.postDelayed(() -> onUi(id, () -> { // 窓の一覧が新しくなるのを待つ
                boolean ok = guard.next(p.app(), p.turn());
                if (ok) p.pressed();
                ui.postDelayed(() -> onUi(id, () -> {
                    between = false;
                    paint();
                    guard.openLater(300);
                }), ok ? 900 : 50);
            }), 450);
        }));
    }

    private boolean carrying; // 次の話が始まったら、ホームへ戻って小窓にする

    /** 利用者が「次の話へ進める」を押した：小窓なら全画面に戻して「次のエピソード」を押す。始まったら、元のとおり小窓にする。 */
    private void carry() {
        closeCard();
        if (prepare == null || !asking) return;
        PipGuard guard = PipGuard.now();
        carrying = away;
        prepare.retry();
        Trail.add(this, "「次の話へ進める」が押された" + (away ? "（ほかのアプリを使用中）" : ""));
        Runnable open = () -> {
            Intent video = prepare == null ? null : getPackageManager().getLaunchIntentForPackage(prepare.app());
            if (video != null) startActivity(video.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        };
        if (!away) return;
        if (guard != null && guard.found()) guard.expand(open);
        else open.run();
    }

    private boolean between; // ほかのアプリへ移っている途中。幕を閉めてあるので、黒い画面は外してよい

    /** 動画が小窓になり、その上を隠し終えるまで、幕を閉めておく。移る途中の映像を見せないため。@param go 幕を閉めた後にすること */
    private void slip(Runnable go) {
        PipGuard guard = PipGuard.now();
        if (guard == null || between) {
            paint();
            if (go != null) go.run();
            return;
        }
        final int id = session;
        final long from = SystemClock.elapsedRealtime();
        between = true;
        boolean[] seen = {false}; // 小窓は、向きが変わる間、数秒だけ一覧から消えることがある
        guard.close(() -> onUi(id, () -> {
            paint(); // 全面を覆う窓があると、その下の小窓の場所が分からない
            guard.lock();
            if (go != null) go.run();
            ui.postDelayed(new Runnable() {
                @Override
                public void run() {
                    if (id != session || !between) return;
                    long t = SystemClock.elapsedRealtime() - from;
                    boolean found = guard.found(), end = step == null || PipGuard.now() != guard;
                    seen[0] |= found;
                    boolean none = !found && t > (step != null && step.resting ? 1500 : seen[0] ? 11000 : 5000);
                    boolean wrong = !found && t > (go == null ? 1500 : 3000) && Boolean.TRUE.equals(guard.shows(prepare.app())); // 動画の画面から離れていない
                    if (!end && !none && !wrong && !guard.ready() && t < 12000) {
                        ui.postDelayed(this, 60);
                        return;
                    }
                    android.util.Log.i("Otojimaku", "移るまで " + t + "ミリ秒 小窓" + found + " 動画のまま" + wrong);
                    between = false;
                    left = true;
                    if (wrong && !step.resting) away(false);
                    paint();
                    if (found && !end) guard.settle();
                    else guard.openLater(300);
                }
            }, 60);
        }));
    }

    private String elsewhere() {
        String how = "jp.unext.mediaplayer".equals(prepare == null ? "" : prepare.app())
                ? "U-NEXTの「アプリ設定」→「プレーヤー設定」で、ピクチャーインピクチャーをオンにしておくと" : "動画アプリが小窓（ピクチャーインピクチャー）に対応していれば";
        return "LINEやメールを使えます。" + how + "、作りながら使えます。小窓にならない時は中断し、戻って再生すると続きから作ります。";
    }

    private List<Panel.Choice> coverChoices() {
        List<Panel.Choice> l = new ArrayList<>();
        l.add(new Panel.Choice("ほかのアプリを使う", "", this::leave));
        l.add(new Panel.Choice("ここまでで見る", "", this::finish));
        l.add(new Panel.Choice("動画の画面を20秒見せる（再生速度を変える時）", "", () -> prepare.peek()));
        l.add(new Panel.Choice("やめる", sure(), this::stopSelf));
        return l;
    }

    private String sure() {
        return finished > 0 ? "もう一度押すと終わります。できた" + finished + "件の字幕は残ります" : "もう一度押すと、作った字幕を消して終わります";
    }

    /** 今の作品はここまでにして、見始める。残りの予約は作らない。 */
    private void finish() {
        last = true;
        prepare.finish();
    }

    /** 黒い画面を外して、ホーム画面へ出る。動画が小窓になれば、そのまま作り続ける。 */
    private void leave() {
        if (PipGuard.now() == null && !settings.flag("seePip")) {
            warn();
            return;
        }
        away(true);
        slip(() -> {
            try {
                startActivity(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (RuntimeException e) {
                android.util.Log.w("Otojimaku", "ホーム画面", e);
            }
        });
        tellAway();
    }

    /** 小窓を隠す許可がない時は、映像が見えてしまうことを先に伝える。 */
    private void warn() {
        if (card != null) return;
        List<Panel.Choice> l = new ArrayList<>();
        l.add(new Panel.Choice("隠せるように設定する（最初の1回だけ）", "", () -> {
            closeCard();
            prepare.pause(); // 設定の間に、先の場面を見せない
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.GUARD, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        l.add(new Panel.Choice("映像が見えてもよい", "", () -> {
            closeCard();
            settings.set("seePip");
            leave();
        }));
        l.add(new Panel.Choice("戻る", "", this::closeCard));
        card = new Panel(this, false, "", l, this::closeCard);
        shownCard = 9;
        card.show("小窓に、早送りの映像が映ります", "先の場面が見えてしまいます。小窓を黒く隠すには、許可が1つ要ります。設定の間は、動画を一時停止します", -1);
    }

    private void tellAway() {
        final int id = session;
        ui.postDelayed(() -> onUi(id, () -> {
            if (away && step != null && !step.resting && !prepare.arriving()) say(PipGuard.now() == null ? "小窓のまま、字幕を作り続けています。映像を見たくない時は、小窓を画面の端へ寄せてください"
                    : "小窓を隠したまま、字幕を作り続けています。黒い小窓は、画面の上半分の中で動かせます", 7000);
        }), 4000);
    }

    private void away(boolean on) {
        away = on;
        left = on && !video();
        if (prepare != null) prepare.aside(on);
    }

    /** 動画の画面が前に出ているとみなせるか。止めた時に時計の帯が出る動画アプリもあるので、横向きの間も動画とみなす。 */
    private boolean video() {
        if (cover != null && cover.fixed()) return full; // 横向きなのは、黒い画面が保っているため
        return full || getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
    }

    private boolean returned() {
        PipGuard guard = PipGuard.now();
        return guard == null ? video() : Boolean.TRUE.equals(guard.shows(prepare.app()));
    }

    /** 前に出ているアプリが、全画面かどうかが変わった。動画の全画面から離れたら、ほかのアプリを使えるようにする。 */
    private void front(boolean on) {
        full = on;
        ui.removeCallbacks(settle);
        ui.postDelayed(settle, 700);
    }

    private final Runnable settle = () -> {
        if (prepare == null || between) return;
        if (video()) {
            wasFull = true;
        } else {
            if (away) left = true;
            else if (wasFull && cover != null && !prepare.holding()) {
                away(true);
                slip(null);
                tellAway();
            }
        }
        prepare.front(video() || !wasFull); // ほかのアプリの上に、止めた場面の字幕を残さない
    };

    /** 丸いボタンを押した時の案内。 */
    private void openCard() {
        if (card != null) return;
        List<Panel.Choice> l = new ArrayList<>();
        PipGuard guard = PipGuard.now();
        boolean small = guard != null && step != null && guard.found();
        if (small && step.resting && !cut && !asking) l.add(new Panel.Choice("続きを作る", "", () -> {
            closeCard();
            prepare.play();
        }));
        if (step != null && step.resting && !cut && !asking && number + 1 < settings.reserve().size()) l.add(new Panel.Choice("この話は終わり。次の話へ進める", "", () -> {
            closeCard();
            prepare.finish();
        }));
        if (cut) l.add(new Panel.Choice("続ける（もう一度許可する）", "", () -> {
            closeCard();
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.AGAIN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        else if (step != null && !step.resting && video()) l.add(new Panel.Choice("映像を隠して続ける", "", () -> {
            closeCard();
            away(false);
            paint();
        }));
        else if (asking && settings.reserve().size() > number && settings.reserve().get(number).link()) {
            l.add(new Panel.Choice((number + 1) + "件目を開く", "", () -> {
                closeCard();
                open(settings.reserve().get(number).url);
            }));
        } else if (asking) {
            l.add(new Panel.Choice("次の話へ進める", "", this::carry));
        }
        if (!(asking && settings.reserve().size() > number && settings.reserve().get(number).link()) && !cut && (made || step != null && step.resting)) {
            Intent video = prepare == null || prepare.app().isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(prepare.app());
            if (video != null) l.add(new Panel.Choice("動画アプリを開く", "", () -> {
                closeCard();
                startActivity(video.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            }));
        }
        if (small && !cut && !step.resting) l.add(new Panel.Choice("動画の画面に戻る（黒い画面のまま）", "", () -> {
            closeCard();
            guard.expand(() -> {
                Intent video = prepare == null ? null : getPackageManager().getLaunchIntentForPackage(prepare.app());
                if (video != null) startActivity(video.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            });
        }));
        if (small && !cut && step.resting && !asking) l.add(new Panel.Choice("小窓を操作する（10秒間、映像が見えます）", "", () -> {
            closeCard();
            guard.rest(10000);
        }));
        l.add(new Panel.Choice(step != null && !step.resting && !cut ? "閉じて、ほかのアプリを使う" : "閉じる", "", this::closeCard));
        if (step != null && !cut) l.add(asking ? new Panel.Choice("残りはやめて、できた字幕で見る", "", () -> {
            closeCard();
            enough();
        }) : new Panel.Choice("ここまでで見る", "", () -> {
            closeCard();
            finish();
        }));
        if (step != null && !cut) l.add(new Panel.Choice("予約を見る・足す", "", () -> {
            closeCard();
            startActivity(new Intent(this, MainActivity.class).putExtra(MainActivity.RESERVED, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        }));
        l.add(made && finished > 1 ? new Panel.Choice("終わる", "", this::stopSelf)
                : new Panel.Choice(made ? "字幕を消して終わる" : "やめる", sure(), this::stopSelf));
        card = new Panel(small ? guard : this, false, "", l, this::closeCard);
        shownCard = cardKind();
        fillCard();
    }

    private int shownCard;

    private int cardKind() {
        return cut ? 1 : made ? 2 : asking ? 5 : step != null && step.resting ? 3 : 4;
    }

    private void fillCard() {
        if (shownCard == 9) return;
        if (shownCard != cardKind()) { // 出しているボタンが、今の様子と合わなくなった
            closeCard();
            return;
        }
        if (cut) card.show(status, "画面の共有を止めると、音の受け取りも止まります。作った字幕は残っています", step == null ? -1 : step.part);
        else if (made) card.show(finished > 1 ? finished + "件の字幕ができました" : "字幕ができました", "動画アプリで最初から再生すると、映像に合わせて出ます", 1);
        else if (step.resting) card.show(step.title, step.detail, step.part);
        else card.show(step.title, step.detail + "\n早送りの音を消しているので、ほかのアプリの音も出ません", step.part);
    }

    private void closeCard() {
        if (card != null) card.remove();
        card = null;
    }

    private void closeAll() {
        closeCard();
        if (cover != null) cover.remove();
        cover = null;
        if (bubble != null) bubble.remove();
        bubble = null;
        step = null;
        between = carrying = false;
        if (PipGuard.now() != null) {
            PipGuard.now().uncover();
            PipGuard.now().open();
        }
        made = away = left = wasFull = cut = asking = drawing = false;
        noted = "";
    }

    /** 短いお知らせを、しばらく出す。 */
    private void say(String text, long ms) {
        if (overlay == null) return;
        overlay.state(text);
        final int id = session;
        ui.postDelayed(() -> onUi(id, () -> overlay.clear(text)), ms);
    }

    /** ほかのアプリを使っている間に字幕ができたことを、振動と通知で知らせる。 */
    private void finished() {
        call(DONE_ID, finished > 1 ? finished + "件の字幕ができました" : "字幕ができました", "動画アプリで最初から再生すると、映像に合わせて出ます", openMain());
    }

    /** 通知を押した時に、次の作品を開く。 */
    private PendingIntent openNext() {
        Reserve r = settings.reserve();
        String app = prepare == null ? "" : prepare.app();
        if (asking && number < r.size() && !r.get(number).link()) return PendingIntent.getService(this, 3, new Intent(this, CaptionService.class).putExtra(MODE, NEXT),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        Intent i = number < r.size() && r.get(number).link() ? new Intent(Intent.ACTION_VIEW, Uri.parse(r.get(number).url)).setPackage(app.isEmpty() ? null : app)
                : app.isEmpty() ? null : getPackageManager().getLaunchIntentForPackage(app);
        return i == null ? openMain() : PendingIntent.getActivity(this, 2, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void call(int which, String title, String text, PendingIntent open) {
        NotificationManager nm = getSystemService(NotificationManager.class);
        NotificationChannel c = new NotificationChannel("done", "字幕ができた時", NotificationManager.IMPORTANCE_HIGH);
        c.enableVibration(true);
        nm.createNotificationChannel(c);
        nm.notify(which, new Notification.Builder(this, "done").setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle(title).setContentText(text).setStyle(new Notification.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build());
    }

    private PendingIntent openMain() {
        return PendingIntent.getActivity(this, 0, new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
    }

    /** 先に作った字幕を、映像に合わせて出す。 */
    private boolean drawing;

    private void draw(int id) {
        if (id != session || prepare == null) return;
        overlay.quiet(inside);
        if (indoors != inside) {
            indoors = inside;
            paint();
        }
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
        overlay.quiet(inside);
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
        List<Caption> tops = new ArrayList<>();
        for (String one : sounds[step].split(";")) {
            String[] f = one.split(",");
            tops.add(new Caption(dict.get(f[0]), Integer.parseInt(f[1]), Integer.parseInt(f[2])));
        }
        overlay.showSounds(tops);
        showSpeech(speech[step]);
        ui.postDelayed(() -> demo(id, step + 1), 3000);
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        rebuild(); // スマホの縦横が変わったら、画面の幅に合わせて作り直す
        front(full);
    }

    /** 画面の幅や、文字の大きさ・場所に合わせて作り直す。出ている字幕はそのまま残す。 */
    private void rebuild() {
        if (overlay == null) return;
        Overlay old = overlay;
        old.remove();
        overlay = new Overlay(this, settings, this::front);
        overlay.copy(old);
        if (prepare == null) return;
        closeCard();
        if (cover != null) cover.remove();
        cover = null;
        if (bubble != null) bubble.remove();
        bubble = null;
        paint();
    }

    private void onUi(int id, Runnable r) {
        ui.post(() -> {
            if (id == session) r.run();
        });
    }

    private Notification running() {
        Notification.Builder b = new Notification.Builder(this, "run")
                .setContentTitle(step == null ? "おとじまく 動作中" : step.title)
                .setContentText(step == null ? "押すと操作の画面が開きます。音声は保存していません" : step.detail)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentIntent(openMain())
                .setOnlyAlertOnce(true)
                .setOngoing(true);
        if (step != null && step.part >= 0) b.setProgress(100, Math.round(step.part * 100), false);
        return b.addAction(new Notification.Action.Builder(null, "停止する", PendingIntent.getService(this, 1,
                new Intent(this, CaptionService.class).putExtra(MODE, 0), PendingIntent.FLAG_IMMUTABLE)).build()).build();
    }

    /** 通知の中身を、進み具合に合わせる。 */
    private void note() {
        String now = step == null ? "" : step.title + step.resting;
        if (now.equals(noted)) return;
        noted = now;
        getSystemService(NotificationManager.class).notify(NOTE_ID, running());
    }

    /** @param kind 0=表示だけ 1=マイク 2=動画アプリの音 */
    private void foreground(int kind) {
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("run", "動作中", NotificationManager.IMPORTANCE_LOW));
        Notification n = running();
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
        if (prepare != null) {
            prepare.stop();
            Reserve r = settings.reserve();
            r.tidy();
            settings.saveReserve(r);
        }
        prepare = null;
        maker++;
        closeAll();
        banner = "";
        if (projection != null) projection.stop();
        projection = null;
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
