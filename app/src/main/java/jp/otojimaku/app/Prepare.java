package jp.otojimaku.app;

import android.content.Context;
import android.media.AudioManager;
import android.media.projection.MediaProjection;
import android.os.SystemClock;
import android.util.Log;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.Clock;
import jp.otojimaku.core.Follower;
import jp.otojimaku.core.Interruption;
import jp.otojimaku.core.Kept;
import jp.otojimaku.core.Script;
import jp.otojimaku.core.SoundDictionary;
import jp.otojimaku.core.SpeechFilter;
import jp.otojimaku.core.SpeechLine;
import jp.otojimaku.core.Stretch;

/**
 * 作品を早送りで1回流して先に字幕を作り、できあがったら、流れている音と照らし合わせて映像に合わせて出す。
 * 途中で動画を止めたら中断し、また再生したら、続きから作る。
 * 音は使ったらすぐ捨てる。字幕は、停止すると消える。「この端末に残す」を選んだ時だけ、文字と時刻を残す。
 */
final class Prepare {
    interface Listener {
        /** 画面の上に出すお知らせ。空文字なら消す。 */
        void banner(String text);

        /** 見ている間のお知らせ。映像の邪魔にならないように、しばらくで消す。 */
        void notice(String text, int seconds);
        /** 進み具合。partは0〜1、分からなければ-1。restingは、動画が止まっていて中断している時 */
        void progress(String title, String detail, float part, boolean resting);
        /** 映像を隠すのをやめる。 */
        void uncover();
        /** 字幕ができた。 */
        void ready(String text);
        void show(List<SpeechLine> speech, List<Caption> sounds);
        void failed(String message);
        /** 「（2/3件目）」のような、予約の中の順番。1件だけなら空文字 */
        String tag();
        /** 続けて作る予約があるか。 */
        boolean more();
        /** 続けて作る予約があり、この作品の字幕を残し終えた。 */
        void made();
        /** 次の作品へは、動画アプリが自分で進むか（リンクで開く時はfalse）。 */
        boolean flows();
        /** 動画アプリの「次のエピソード」のボタンを押す。 */
        void next();
        /** 小窓の動画が、長く止まっている。終わったのか、止めただけなのか分からない。 */
        void stuck();
        /** 動画が止まっている。終わりの画面が出ているかを見て、出ていればoverを呼ぶ。 */
        void look();
        /** 次の作品を、利用者に再生してもらう。 */
        void ask(String title, String detail);
    }

    /** 予約の2件目から：前に作った作品のこと。 */
    static final class Prior {
        final String film;
        final double end;    // 作り終えた所（秒）
        final String app;
        final boolean link;  // 次の作品を、リンクで開く
        final boolean hold;  // 勝手に進めず、利用者が開くのを待つ
        final int number;    // これから作るのが、何件目か
        final boolean stopped; // 終わりの直前で、動画を止めたか
        final int volume;    // 消してある音量の、元の大きさ。消していなければ-1
        final boolean sure;  // 動画アプリの「再生中」の申告が、正しいと分かっているか

        Prior(String film, double end, String app, boolean link, boolean hold, int number, boolean stopped, int volume, boolean sure) {
            this.sure = sure;
            this.stopped = stopped;
            this.volume = volume;
            this.film = film;
            this.end = end;
            this.app = app;
            this.link = link;
            this.hold = hold;
            this.number = number;
        }
    }

    /** 1作品分の、できあがった字幕。 */
    private static final class Reel {
        final String name;    // 残したファイルの名前。残していなければnull
        final String film;
        final String title;
        final List<double[]> marks;
        final List<Script.Line> lines;
        final List<Script.Sound> sounds;
        final Follower follower;
        final double length;
        volatile boolean watched;
        float score;

        Reel(String name, Kept k) {
            this.name = name;
            film = k.head.film;
            title = k.head.title;
            marks = k.marks;
            lines = k.lines;
            sounds = k.sounds;
            follower = new Follower(k.trace, k.skip);
            length = k.trace.seconds();
        }
    }

    private static final int RATE = Classifier.RATE;
    private static final int HOP = Classifier.HOP;
    private static final int FULL = 20 * 60 * RATE / HOP;   // 認識待ちが20分ぶんを超えたら、動画を待たせる
    private static final int FREE = 5 * 60 * RATE / HOP;
    private static final int HURRY = 2 * 60 * RATE / HOP;   // 遅れが2分ぶんを超えたら、効果音の判定を簡単にする
    private static final int BLOCKED = 150;                 // 再生中なのに15秒間ずっと無音なら、受け取れないとみなす

    private static final class Piece {
        final short[] audio;  // 元の長さに戻した音
        final long pos;
        final double speed;
        short[] raw;          // 早送りのままの音（効果音の判定が終わったら捨てる）
        float score;

        Piece(short[] audio, long pos, short[] raw, double speed) {
            this.audio = audio;
            this.pos = pos;
            this.raw = raw;
            this.speed = speed;
        }
    }

    private static final Piece END = new Piece(null, 0, null, 1);

    private final Context context;
    private volatile MediaProjection projection;
    private volatile int turn;    // 音を受け取り直した回数。古いスレッドを終わらせるため
    private Thread listening;
    private final SoundDictionary dict;
    private final Settings settings;
    private final Listener listener;
    private final AudioManager audio;
    private final Player player;
    private final double setSpeed;
    private final boolean debug;
    private final LinkedBlockingQueue<Piece> heardQueue = new LinkedBlockingQueue<>();
    private final LinkedBlockingQueue<Piece> speechQueue = new LinkedBlockingQueue<>();
    private volatile boolean running = true;
    private volatile boolean watching;
    private volatile boolean ending;
    private volatile String trouble = "";
    private final Interruption pause = new Interruption();
    private volatile boolean aside;  // 利用者が、ほかのアプリを使っている
    private volatile boolean front = true; // 動画が前に出ているか（分からない時もtrue）
    private static volatile boolean needSound; // 音量を0にすると、音を受け取れない機種

    // 準備（音を受け取るスレッドだけが使う）
    private final Stretch stretch = new Stretch();
    private final Follower.Trace trace = new Follower.Trace();
    private final List<double[]> marks = new ArrayList<>(); // {覚えた長さ, 作品での位置}
    private short[] piece = new short[HOP];
    private int filled;
    private short[] raw = new short[HOP * 2];
    private int rawCount;
    private long taken;
    private long base;             // これより前は、やり直しになって使わない部分
    private boolean heard;
    private int silent;
    private int idle;
    private int errors;
    private int blocks;
    private boolean covered;
    private volatile long peekUntil;
    private long heardAt;
    private volatile boolean holding;
    private int volume = -1;
    private int mutedAt;
    private int quietAfterMute;
    private double before = Double.NaN;
    private long closeAt;         // 作品の終わりの時刻。0なら、まだ
    private int drained;
    private String film = "";
    private String title = "";
    private final String keptName;  // 残した字幕で見る時の、ファイルの名前。準備する時はnull

    // 0.01秒ごとの音量（効果音の始まりを探すため）
    private float[] loud = new float[60000];
    private int loudCount;
    private double sum;
    private int summed;

    // できあがった字幕
    private final List<Script.Frame> frames = new ArrayList<>();
    private volatile Reel reel;
    private List<Reel> options = new ArrayList<>(); // 題名と長さが同じ作品がいくつもある時の候補。音で選ぶ
    private List<Reel> twins = new ArrayList<>();   // 選び直すために、候補を覚えておく
    private int choosing;
    private int doubt;            // 選んだ字幕が、音に合わない時間（0.1秒単位）
    private String seen;          // 最後に確かめた作品
    private double farthest;
    private Stretch back;
    private volatile double place = Double.NaN;
    private volatile long placeAt;
    private volatile boolean paused;
    private int unknown;
    private int lost;             // 再生しているのに、字幕が合わない時間（0.1秒単位）。音の切れ目では0に戻さない
    private int matched;          // 字幕が合い続けている時間（0.1秒単位）
    private int notified;         // 1＝探していると知らせた、2＝字幕がないと知らせた。字幕が合う所に戻るまで、もう知らせない
    private boolean same = true;  // 準備した作品を見ているか
    private double lag = -0.2;    // 動画アプリの時計と、音の時刻の差（秒）。見始めは、よくある値にしておく
    private double drawn = Double.NaN;
    private String shown = "";
    private String debugShown = "";

    Prepare(Context context, MediaProjection projection, SoundDictionary dict, Settings settings, String keptName, Prior prior, Listener listener) {
        this.context = context;
        this.keptName = keptName;
        this.projection = projection;
        this.dict = dict;
        this.settings = settings;
        this.listener = listener;
        audio = context.getSystemService(AudioManager.class);
        this.prior = prior;
        begun = prior == null;
        if (prior != null) {
            volume = prior.volume;
            pause.trust(prior.sure);
        }
        player = new Player(context, prior == null ? "" : prior.app);
        setSpeed = Settings.RATE_VALUES[settings.rate()];
        debug = (context.getApplicationInfo().flags & android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0;
    }

    void start() {
        if (keptName != null) {
            listener.banner("残しておいた字幕を読み込んでいます");
            new Thread(() -> {
                if (open()) hear();
            }, "KeptListen").start();
            return;
        }
        if (prior == null) listener.banner("準備しています（数秒かかります）");
        new Thread(this::judge, "PrepareSounds").start();
        new Thread(this::recognize, "PrepareSpeech").start();
        if (projection != null) hear(); // 音の受け取りが切れている時は、許可をもらい直してから
    }

    /** 前に残した字幕を読み、準備をせずに見る。 */
    private boolean open() {
        try {
            Kept k = new Shelf(context).load(keptName, dict);
            reel = new Reel(keptName, k);
            seen = listener.tag().isEmpty() ? reel.film : ""; // 利用者が選んだものを使う。予約の後なら、流れた作品に合わせる
            back = new Stretch();
            Log.i("Otojimaku", String.format(Locale.ROOT, "残した字幕 長さ%.1f秒 セリフ%d件 効果音%d件", k.head.seconds, k.lines.size(), k.sounds.size()));
            listener.notice("残しておいた字幕を読み込みました。動画を等速で再生すると、映像に合わせて出ます", 15);
            watching = true;
            return true;
        } catch (Exception | OutOfMemoryError e) {
            Log.w("Otojimaku", "残した字幕", e);
            fail("残した字幕を読み込めませんでした。もう一度「先に字幕化して見る」を使ってください");
            return false;
        }
    }

    void stop() {
        running = false;
        heardQueue.clear();
        heardQueue.offer(END);
        speechQueue.offer(END);
        restoreVolume();
        if (reel != null) forget(reel);
    }

    private synchronized void hear() {
        final Thread before = listening;
        final int mine = ++turn;
        listening = new Thread(() -> {
            try {
                if (before != null) before.join(3000); // 同じ記録を、2つのスレッドで触らない
            } catch (InterruptedException e) {
                return;
            }
            listen(mine);
        }, "PrepareListen");
        listening.start();
    }

    /** 画面の共有を止めるなどして、音の受け取りが切れた。作った字幕はそのまま残す。 */
    void cut() {
        turn++;
        restoreVolume();
        if (!watching && !done) pause.cut();
    }

    /** もう一度許可をもらって、続きから始める。 */
    void resume(MediaProjection p) {
        projection = p;
        hear();
    }

    /** @param on 利用者が、ほかのアプリを使っているか */
    void aside(boolean on) {
        aside = on;
    }

    /** @param on 動画が前に出ているか。出ていない時は、止めた場面の字幕を隠す */
    void front(boolean on) {
        front = on;
    }

    /** 小窓で止まっている動画を、続きから流す。 */
    void play() {
        player.play();
    }

    void pause() {
        player.pause();
    }

    /** 「次のエピソード」を押すのは、何回目か。 */
    int turn() {
        return presses;
    }

    /** 押せた。動画アプリが読み込むのを待つ。効かなければ、次は別の押し方をする。 */
    void pressed() {
        presses++;
        pressedAt = SystemClock.elapsedRealtime();
        atPress = player.seconds();
    }

    private volatile double atPress;

    /** 動画アプリの「再生中」の申告が、正しいと分かっているか。 */
    boolean sure() {
        return pause.trusted();
    }

    /** この話を、少し作り進めたか。始まってすぐ小窓にすると、読み込みが間に合わないことがある。 */
    boolean settled() {
        return begun && !done && seconds() - base / (double) RATE > 4;
    }

    /** 知らせた後で、もう一度、次の話へ進めてみる。 */
    /** @param quick ほかのアプリを使っている所に割り込む時。だめなら早めにあきらめる */
    void retry(boolean quick) {
        hurry = quick;
        again = true;
    }

    private volatile boolean hurry;

    boolean stopped() {
        return stopped;
    }

    /** 音を消したまま、次の作品に引き継ぐ。@return 元の音量。消していなければ-1 */
    synchronized int hand() {
        int v = volume;
        volume = -1;
        return v;
    }

    boolean holding() {
        return holding;
    }

    private volatile String guessed = "";
    private volatile boolean over;

    /** 動画アプリの名前（パッケージ名）。分からなければ空文字 */
    String app() {
        String a = player.app();
        return a.isEmpty() ? guessed : a;
    }

    /** 再生の情報を出さない動画アプリの時に、画面から分かった名前を覚える。 */
    void guess(String app) {
        guessed = app;
    }

    /** 「もう一度観る」などの、終わりの画面が出ている。 */
    void over() {
        over = true;
    }

    /** 作っている作品。分からなければ空文字 */
    String film() {
        return film;
    }

    String title() {
        return title;
    }

    /** 予約の次の作品が流れるのを待っているか */
    boolean arriving() {
        return !begun;
    }

    /** 作り終えた所（秒）。分からなければNaN */
    double end() {
        return pause.place();
    }

    /** 「ここまでで見る」 */
    void finish() {
        ending = true;
    }

    /** 再生速度を変えられるように、少しの間だけ映像を見せる。 */
    void peek() {
        peekUntil = SystemClock.elapsedRealtime() + 20000;
        listener.uncover();
        listener.banner("動画アプリの再生速度を " + Settings.RATES[settings.rate()] + " にしてください。20秒後にまた隠します");
    }

    boolean watching() {
        return watching;
    }

    // ---- 音を受け取る ----

    private void listen(int mine) {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_AUDIO);
        try (DirectInput in = new DirectInput(projection)) {
            while (running && mine == turn) {
                float[] x = in.block();
                if (mine != turn) return;
                if (blocks++ % 5 == 0) player.refresh();
                boolean zero = true;
                for (float v : x) if (v != 0) {
                    zero = false;
                    break;
                }
                try {
                    if (watching) watch(x, zero);
                    else if (reel == null && !done) prepare(x, zero);
                } catch (RuntimeException e) { // 0.1秒ぶんの失敗で、長い準備を無駄にしない
                    Log.w("Otojimaku", "音の処理", e);
                    if (++errors > 20) throw e;
                }
            }
        } catch (RuntimeException e) {
            if (!running) return; // 停止した
            Log.w("Otojimaku", "音の受け取り", e);
            SystemClock.sleep(1500); // 共有を止めて切れた時は、この間にcutが呼ばれる
            if (running && mine == turn) fail("動画アプリの音を受け取れませんでした: " + e.getMessage());
        }
    }

    private volatile boolean done;
    private double lastSpeed = 1;

    private void prepare(float[] x, boolean zero) {
        long now = SystemClock.elapsedRealtime();
        if (!trouble.isEmpty() || !arrive(now, zero)) return;
        if (ending || !pause.resting() && !pause.joining() && closing(now, zero)) {
            close();
            return;
        }
        boolean active = audio.isMusicActive();
        if (covered) {
            if (!goOn(now, zero, active)) return;
        } else if (zero && !active) { // 一時停止や読み込み待ち
            silent = 0;
            idle++;
            if (!heard && idle % 10 == 0) {
                listener.banner("動画アプリを開き、作品を最初から再生して、再生速度を " + Settings.RATES[settings.rate()] + " にしてください");
            }
            return;
        }
        if (zero && !heard) {
            if (++silent >= BLOCKED) fail("この動画アプリは、音の受け取りを許可していません。マイクで聞く方法を使ってください");
            return;
        }
        idle = 0;
        if (!heard) {
            heard = true;
            heardAt = now;
        }
        double told = player.speed(); // 呼ぶたびに変わりうるので、1回だけ読む
        if (told > 0) lastSpeed = told;
        else if (!player.known()) lastSpeed = setSpeed;
        double speed = lastSpeed;
        String known = blocks % 10 == 0 ? player.film() : "";
        // 終わり際に次の話の題名が届くことがあるので、始めのうちだけ読む
        if (!known.isEmpty() && (!covered || film.isEmpty() || seconds() - base / (double) RATE < 20)) {
            if (film.isEmpty() && prior == null) Trail.add(context, "始まり：" + player.describe());
            film = known;
            title = player.title();
            total = player.length() > 30 ? player.length() : 0;
        }
        if (!covered) pause.learn(!zero, player.playing(), player.seconds(), known);
        rewound(!covered || now < peekUntil + 3000);
        float[] y = stretch.add(x, speed);
        trace.add(y);
        for (float v : x) {
            if (rawCount == raw.length) raw = Arrays.copyOf(raw, rawCount * 2);
            raw[rawCount++] = DirectInput.pcm(v);
        }
        for (float v : y) {
            sum += v * v;
            if (++summed == RATE / 100) {
                if (loudCount == loud.length) loud = Arrays.copyOf(loud, loud.length * 2);
                loud[loudCount++] = (float) Math.log(sum / summed + 1e-8);
                sum = summed = 0;
            }
            piece[filled++] = DirectInput.pcm(v);
            if (filled == HOP) {
                offer(speed);
            }
        }
        double shownAt = blocks % 10 == 0 ? player.seconds() : Double.NaN;
        if (!Double.isNaN(shownAt)) marks.add(new double[] {seconds(), shownAt});
        muteCheck(zero);
        cover(now, speed);
        hold();
        if (blocks % 5 == 0) progress(now, Interruption.Step.RUN);
    }

    /** 動画が止まったら中断し、また流れたら、続きの場所から使う。@return この音を使うか */
    private boolean goOn(long now, boolean zero, boolean active) {
        boolean free = now < peekUntil + 3000, was = pause.resting();
        // 再生の情報を出さない動画アプリが、自動で次の話へ進む時は、切れ目が短い無音だけになる。終わりの画面が出ていないかを見る
        hush = zero ? hush + 1 : 0;
        if (hush >= 10 && now - looked > 6000 && !pause.trusted() && !was && !aside && !free && listener.flows()
                && seconds() - base / (double) RATE > (debug ? 40 : 480)) {
            looked = now;
            listener.look();
        }
        if (!free && (passed() || turned())) {
            close();
            return false;
        }
        if (!free && passing + turning > 0) return false; // 次の話へ移ったかを見極める間。続きの場所へ戻すと、次の話を終わりまで飛ばしてしまう
        if (over || ended()) {
            Trail.add(context, "話の終わり：" + (over ? "終わりの画面が出た" : "止まったまま") + "　" + player.describe());
            finished = true;
            close();
            return false;
        }
        Interruption.Step step = pause.step(player.playing(), player.loading(), !zero, active, player.seconds(), player.film(),
                player.length(), holding, aside, free);
        if (was != pause.resting()) {
            Log.i("Otojimaku", String.format(Locale.ROOT, "%s 位置%.1f 作り終えた所%.1f", was ? "続きから" : "中断", player.seconds(), pause.place()));
            if (was) {
                mute();
                if (setSpeed > 1.05 && player.speed() > 0 && player.speed() < 1.05) player.setSpeed((float) setSpeed); // 開き直すと、等速に戻るアプリがある
            } else {
                restoreVolume(); // 中断している間は、ほかのアプリの音が聞こえるようにする
            }
        }
        if (step == Interruption.Step.SEEK && !player.seek(pause.place())) pause.cannotSeek();
        if (pause.takeJoin() && !marks.isEmpty()) marks.add(new double[] {seconds(), Clock.JOIN});
        if (pause.takeGap()) listener.notice("続きより先から再生されたため、間の字幕は抜けます", 8);
        if (step == Interruption.Step.RUN) return true;
        idle = pause.resting() ? idle + 1 : 0;
        if (idle % 10 == 5) listener.look();
        double length = player.length();
        // 終わりの直前で止まったままなら、そこまでを字幕にする
        if (length > 30 && pause.place() > length - 20 && idle > 100 || !pause.trusted() && !aside && idle > 9000 && seconds() > 300) close();
        else if (blocks % 5 == 0) progress(now, step);
        return false;
    }

    private boolean finished;
    private int flowing;          // 続いている音（0.1秒単位）
    private int hush;             // 続いている無音（0.1秒単位）
    private long looked;

    /** 終わって止まったか。話の長さを教えない動画アプリがあるので、長さが分かる時の「終わりの直前で止まった」とは別に見る。 */
    private boolean ended() {
        if (!pause.resting() || seconds() - base / (double) RATE < (debug ? 20 : 300)) return false;
        if (player.stopped() && idle > 10) return true;
        if (idle == 200 && player.length() <= 30 && aside && PipGuard.now() != null) listener.stuck();
        return false;
    }

    /** 話の長さが分からないまま、次の話へ移ったか（位置が最初へ戻るか、題名が替わる）。 */
    private boolean turned() {
        if (total > 0 || !player.playing()) return false;
        double at = player.seconds(), was = pause.place();
        String now = player.film();
        boolean t = was > (debug ? 40 : 120) && (at < (debug ? 20 : 30) || listener.more() && at < was - 60 || !now.isEmpty() && !film.isEmpty() && Interruption.other(film, now));
        turning = t ? turning + 1 : 0;
        if (turning == 3) Trail.add(context, "次の話へ移った（長さは不明）：" + player.describe());
        return turning >= 3;
    }

    private int turning;

    /** エンディングを飛ばして、次の話へ移ったか。 */
    private boolean passed() {
        double at = player.seconds();
        String now = player.film();
        boolean end = total > 0 && pause.place() > total * 0.85 && player.playing() && !Double.isNaN(at);
        boolean gone = end && (!now.isEmpty() && !film.isEmpty() && Interruption.other(film, now) || at < total * 0.1);
        passing = gone ? passing + 1 : 0; // 申告は一瞬だけ乱れることがある
        return passing >= 3;
    }

    /** 予約の2件目から：次の作品が流れ始めるのを待つ。@return もう始まっているか */
    private boolean arrive(long now, boolean zero) {
        if (begun) return true;
        String name = player.film(), next = prior.number + "件目";
        double at = player.seconds();
        boolean other = !name.isEmpty() && !prior.film.isEmpty() && Interruption.other(prior.film, name);
        boolean moved = other || at < prior.end - 10; // 終わると、位置だけ0に戻る動画アプリもある
        if (again) {
            again = asked = false;
            waitFrom = now;
            triedAt = pressedAt = 0;
            tries = 0;
            mute();
            listener.progress(next + "へ進めています", "そのままお待ちください", -1, false);
        }
        if (waitFrom == 0) {
            waitFrom = now;
            if (!prior.hold) {
                mute();
                listener.progress(next + "へ進めています", "そのままお待ちください", -1, false);
            }
            if (!prior.link && prior.stopped) player.play(); // 終わりの直前で止めてあるので、流すと次の話へ進む
        }
        boolean blind = !player.known(); // 再生の情報を出さない動画アプリでは、止まった後に音が始まったことで決める
        if (zero) silence++;
        flowing = zero ? 0 : flowing + 1;
        // 前の話をまとめている間に、もう始まっていることもある。ほかのアプリを使っている間は、その音と見分けられない
        boolean sounding = blind && !aside && !zero && (silence >= 5 || flowing >= 15);
        if (!zero && !sounding) silence = 0;
        if (sounding || !blind && moved && player.playing()) {
            if (at > 3 && soughtAt == 0) { // 前に途中まで見た作品は、続きから始まることがある
                soughtAt = now;
                player.seek(0);
            }
            if (at > 3 && now - soughtAt < 4000) return false;
            begun = heard = covered = true;
            heardAt = now;
            player.keep();
            Trail.add(context, "次の話が始まった " + (now - waitFrom) / 1000 + "秒後");
            if (asked) mute();
            if (setSpeed > 1.05 && player.speed() < 1.05) player.setSpeed((float) setSpeed);
            Log.i("Otojimaku", String.format(Locale.ROOT, "予約の%d件目 位置%.1f 速さ%.1f %s", prior.number, at, player.speed(), name));
            return true;
        }
        long waited = now - waitFrom;
        // 押したのが効いて、読み込んでいる。重ねて押すと、読み込みがやり直しになったり、次の次の話へ進んだりする
        boolean loads = pressedAt > 0 && !blind && now - pressedAt < 25000 && (player.loading() || other || Math.abs(at - atPress) > 1);
        if (loads && !asked) {
            if (now - pressedAt > 6000 && !player.loading() && !player.playing() && now - triedAt > 6000) { // 読み込み終わったのに、止まっている
                triedAt = now;
                player.play();
            }
        } else if (!prior.link && !asked) {
            if (other) { // 次の話に替わったのに、止まっている
                if (waited > 3000 && now - triedAt > 4000) {
                    triedAt = now;
                    player.play();
                }
            } else if (now - Math.max(waitFrom, Math.max(triedAt, pressedAt + 1500)) > 2500) { // 終わりの画面で止まっている
                triedAt = now;
                tries++;
                if (tries == 1) Trail.add(context, "終わりの画面：" + player.describe());
                if (tries % 5 == (aside ? 1 : 4) && player.next()) Trail.add(context, "再生の操作で、次へを送った");
                else listener.next();
            }
        }
        if (!asked && (prior.hold || waited > (prior.link ? 15000 : loads || moved && player.playing() ? 60000 : hurry ? 22000 : pressedAt > 0 ? 60000 : aside ? 8000 : 22000))) { // 小窓の間は、ボタンが出ないので早めに知らせる
            asked = true;
            restoreVolume();
            if (!prior.link) Trail.add(context, "次の話が始まらないので、知らせた：" + player.describe());
            listener.ask(next + "を待っています", prior.hold ? "丸いボタンか通知を押すと、動画アプリで開きます" : prior.link ? "動画アプリで再生すると、自動で作り始めます" : "");
        }
        return false;
    }

    private void offer(double speed) {
        heardQueue.offer(new Piece(piece, taken, Arrays.copyOf(raw, rawCount), speed));
        taken += HOP;
        piece = new short[HOP];
        filled = rawCount = 0;
    }

    /** 作品の終わりまで受け取れたか。次の話が自動で始まる前に、動画を止める。 */
    private boolean closing(long now, boolean zero) {
        double at = player.seconds(), length = player.length();
        if (closeAt == 0) {
            if (!heard || length <= 30 || Double.isNaN(at) || at < length - 1.5) return false;
            closeAt = now + Math.max(0, Math.round((length - at) / Math.max(1, player.speed()) * 1000) - 150);
        }
        if (at < length - 10) return true; // もう次の話に移っている
        if (now < closeAt) return false;
        if (drained == 0) halt();
        return ++drained > 6 || drained > 1 && zero; // 途中にたまっている音も受け取る
    }

    /** 作品の終わりで動画を止める。次の話が自動で続く時は、止めずに流しておき、あとで最初に戻す。止めると、次の話へ進まない動画アプリがある。 */
    private void halt() {
        boolean flow = listener.flows() && player.seekable();
        if (listener.more() && !told) Trail.add(context, (flow ? "終わり：流したまま　" : "終わり：止めた　") + player.describe());
        told = true;
        if (flow || finished) return;
        stopped = player.playing();
        player.pause();
    }

    private volatile boolean stopped;
    private boolean told;

    /** 覚えた長さ（秒）。 */
    private double seconds() {
        return trace.seconds();
    }

    /** 始めてすぐに動画を最初へ戻した時は、そこから覚え直す。 */
    private void rewound(boolean free) {
        double at = player.seconds();
        if (free && !Double.isNaN(at) && !Double.isNaN(before) && at < before - 5 && seconds() - base / (double) RATE < 300) {
            base = Math.round(seconds() * RATE);
            marks.clear();
        }
        if (!Double.isNaN(at)) before = at;
    }

    private void cover(long now, double speed) {
        if (covered || now < peekUntil) return;
        boolean fast = player.speed() > 1.05 || !player.known();
        long waited = now - heardAt;
        // 速さが分かる時は、変えるまで待つ。30秒たっても等速なら、そのまま進める
        if (waited < 3000 || !fast && setSpeed > 1.05 && waited < 30000) {
            if (blocks % 5 == 0) {
                listener.banner(fast || setSpeed <= 1.05 ? "動画の音を受け取れました" : "動画の音を受け取れました。再生速度を " + Settings.RATES[settings.rate()] + " にして、最初に戻してください");
            }
            return;
        }
        covered = true;
        player.keep();
        listener.banner("");
        mute();
        progress(now, Interruption.Step.RUN);
    }

    private void progress(long now, Interruption.Step step) {
        if (now < peekUntil || !covered) return;
        if (peekUntil > 0) {
            peekUntil = 0;
            listener.banner("");
        }
        boolean rest = step == Interruption.Step.REST, seeking = pause.joining() && !rest;
        double got = seconds() - base / (double) RATE, length = player.length();
        double at = rest || seeking || Double.isNaN(player.seconds()) ? pause.place() : player.seconds();
        if (length > 30) span = length; // 中断中に動画アプリが閉じても、進み具合を出し続ける
        boolean knows = span > 30 && !Double.isNaN(at);
        float part = knows ? (float) Math.min(1, at / span) : -1;
        double told = player.speed(), speed = told > 0 ? told : setSpeed;
        int waiting = waiting() * HOP / RATE / 60;
        String many = knows ? String.format(Locale.JAPAN, "%d%%", Math.round(part * 100))
                : String.format(Locale.JAPAN, "%d分%02d秒ぶん", (int) got / 60, (int) got % 60);
        String title = (rest ? "字幕づくりを中断しています" : "字幕を準備しています") + listener.tag() + "　" + many;
        String detail = rest ? "動画アプリで再生すると、続きから作ります"
                : step == Interruption.Step.OTHER ? "別の作品が流れています。元の作品に戻すと、続きから作ります"
                : seeking ? "続きの場所へ進めています"
                : holding ? "処理が追いつくまで、動画を待たせています"
                : waiting() > FULL ? "認識が大きく遅れています。動画を一時停止して、少し待ってください"
                : (knows ? "あと約" + Math.max(1, Math.round((span - at) / speed / 60)) + "分　" : PipGuard.now() != null ? "話の終わりは、自動で見分けます　" : "終わったら「ここまでで見る」を押してください　")
                + String.format(Locale.JAPAN, "再生速度 %.1f倍", speed) + (waiting > 0 ? "　認識待ち " + waiting + "分ぶん" : "");
        listener.progress(title, detail, part, rest || step == Interruption.Step.OTHER);
    }

    private double span;

    // 予約の2件目から
    private final Prior prior;
    private volatile boolean begun;
    private boolean asked;
    private int tries;            // 次の話へ進めようとした回数
    private long triedAt;
    private volatile long pressedAt;
    private volatile boolean again;
    private int presses;
    private int silence;
    private long waitFrom;
    private long soughtAt;
    private double total;         // 作っている作品の長さ（秒）。分からなければ0
    private int passing;

    /** 認識が大きく遅れた時は、動画を待たせる。 */
    private void hold() {
        if (!holding && waiting() > FULL) holding = player.pause();
        if (waiting() > FULL * 2) fail("処理が追いつきません。再生速度を下げて、もう一度始めてください");
    }

    private int waiting() {
        return heardQueue.size() + speechQueue.size();
    }

    /** 遅れを取り戻したら、待たせていた動画を続ける。 */
    private void free() {
        if (!holding || waiting() >= FREE) return;
        holding = false;
        if (!pause.resting()) player.play();
    }

    /** 早送りの音を、スピーカーや補聴器から出さない。 */
    private void mute() {
        try {
            if (volume <= 0) volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC); // もう消してある時は、元の大きさを忘れない
            if (volume > 0) audio.setStreamVolume(AudioManager.STREAM_MUSIC, needSound ? 1 : 0, 0);
            mutedAt = needSound ? 0 : blocks;
            quietAfterMute = 0;
        } catch (SecurityException e) {
            volume = -1;
        }
    }

    /** 音量を0にすると受け取る音も消える機種では、音量を戻す。 */
    private void muteCheck(boolean zero) {
        if (volume <= 0 || mutedAt == 0) return;
        if (blocks - mutedAt > 5 && zero) quietAfterMute++;
        if (quietAfterMute >= 15) {
            Log.i("Otojimaku", "音量を0にすると音を受け取れないため、小さな音で続けます");
            needSound = true;
            try {
                audio.setStreamVolume(AudioManager.STREAM_MUSIC, 1, 0);
            } catch (SecurityException ignored) {
                // 元のまま続ける
            }
            mutedAt = 0;
        } else if (blocks - mutedAt > 40) {
            mutedAt = 0;
        }
    }

    private synchronized void restoreVolume() {
        if (volume <= 0) return;
        try {
            audio.setStreamVolume(AudioManager.STREAM_MUSIC, volume, 0);
        } catch (SecurityException ignored) {
            // 元のまま
        }
        volume = -1;
    }

    /** 音の受け取りを終えて、残りの認識を待つ。 */
    private void close() {
        done = true;
        halt();
        if (filled > 0) offer(lastSpeed); // 残りは無音のまま
        listener.progress("字幕を整えています" + listener.tag(), "まもなく終わります", 1, false);
        heardQueue.offer(END);
    }

    private void fail(String message) {
        trouble = message;
        restoreVolume();
        listener.uncover();
        listener.failed(message);
    }

    // ---- 認識する ----

    /** 認識が重くても、動画の再生と音の受け取りを妨げないようにする。 */
    private static void giveWay() {
        android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_BACKGROUND - 1);
    }

    private void judge() {
        giveWay();
        try (SoundJudge judge = new SoundJudge(context, dict, settings.sense(), true)) {
            while (running) {
                Piece p = heardQueue.take();
                if (p == END) {
                    speechQueue.offer(END);
                    return;
                }
                List<Caption> found = judge.add(p.audio, p.raw, p.speed, waiting() > HURRY, p.pos - HOP, p.pos * 1000 / RATE);
                p.raw = null;
                if (found != null) frames.add(new Script.Frame(p.pos, found));
                p.score = SpeechFilter.speechScore(judge.scores());
                speechQueue.offer(p);
                free();
            }
        } catch (Exception | OutOfMemoryError e) {
            Log.w("Otojimaku", "効果音の判定", e);
            fail("音の判定を開始できませんでした: " + e.getMessage());
        }
    }

    private void recognize() {
        giveWay();
        boolean more;
        try (SpeechCore core = new SpeechCore(context, true)) {
            float[] x = new float[HOP];
            while (running) {
                Piece p = speechQueue.take();
                if (!running) return;
                if (p == END) break;
                for (int i = 0; i < HOP; i++) x[i] = p.audio[i] / 32768f;
                core.accept(x, p.score, false);
                free();
            }
            if (!running) return;
            core.flush();
            more = compose(core.scenes());
        } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
            Log.w("Otojimaku", "セリフの認識", e);
            fail("セリフの認識を開始できませんでした: " + e.getMessage());
            return;
        }
        if (more) listener.made(); // 認識AIを片付けてから、次の作品に移る
    }

    /** @return 続けて作る予約があるか */
    private boolean compose(List<Script.Scene> scenes) {
        double from = base / (double) RATE;
        List<Script.Line> l = Script.speech(scenes);
        l.removeIf(c -> c.start < from - 0.3);
        List<Script.Sound> s = Script.sounds(frames, Arrays.copyOf(loud, loudCount), l);
        s.removeIf(c -> c.start < from - 0.3);
        if (debug) for (int i = 0; i < marks.size(); i += 5) {
            Log.i("OtojimakuClock", String.format(Locale.ROOT, "覚えた%.2f 位置%.2f 差%.2f", marks.get(i)[0], marks.get(i)[1], marks.get(i)[0] - marks.get(i)[1]));
        }
        Log.i("Otojimaku", String.format(Locale.ROOT, "準備完了 長さ%.1f秒 セリフ%d件 効果音%d件", seconds() - from, l.size(), s.size()));
        Kept k = new Kept(new Kept.Head(film, title, seconds() - from, System.currentTimeMillis()), trace, (int) (base / Follower.STEP), marks, l, s);
        boolean more = listener.more(), several = !listener.tag().isEmpty();
        String name = null, kept = "";
        if ((settings.keep() || several) && !(l.isEmpty() && s.isEmpty())) {
            try {
                name = new Shelf(context).save(k);
                if (!settings.keep()) settings.once(name, true);
                kept = "。字幕をこの端末に残しました";
            } catch (java.io.IOException | RuntimeException e) {
                Log.w("Otojimaku", "字幕を残す", e);
                kept = "。字幕は残せませんでした（空き容量を確かめてください）";
            }
        }
        if (more) return true;
        back = new Stretch();
        reel = new Reel(name, k);
        seen = several ? "" : film; // 予約して作った時は、流れた作品に合う字幕を、残した中から選ぶ
        restoreVolume();
        watching = true;
        if (!film.isEmpty() && Interruption.other(film, player.film())) { // もう次の話に移っている
            listener.ready("字幕の準備ができました。動画アプリで「" + title + "」を開き、最初から等速で再生してください" + kept);
            return false;
        }
        // できる時は、動画を最初に戻して等速にする
        boolean slow = player.setSpeed(1f), first = !marks.isEmpty() && player.seek(marks.get(0)[1] < 3 ? 0 : marks.get(0)[1]);
        listener.ready(l.isEmpty() && s.isEmpty() ? "字幕にできる音が見つかりませんでした"
                : "字幕の準備ができました。" + (first && slow ? "再生すると、映像に合わせて出ます"
                : (first ? "" : "動画を見たい所に戻し、") + (slow ? "" : "再生速度を1.0倍にして、") + "再生してください") + kept);
        return false;
    }

    // ---- 映像に合わせて出す ----

    private void watch(float[] x, boolean zero) {
        double speed = player.speed();
        float[] y = speed > 1.01 ? back.add(x, speed) : x;
        double at = player.seconds();
        boolean jumped = !Double.isNaN(at) && !Double.isNaN(before) && Math.abs(at - before) > 2.5;
        if (blocks % 10 == 0) change(player.film(), at);
        if (!options.isEmpty()) {
            choose(y, at);
            return;
        }
        Reel r = reel;
        Follower follower = r.follower;
        // 動画アプリの時計。音で確かめるまでの間も、これで字幕を出す
        double clock = same && player.playing() ? Clock.learned(r.marks, at) - lag : Double.NaN;
        if (!Double.isNaN(clock) && (jumped || !follower.found() && blocks % 20 == 0)) follower.hint(clock, jumped);
        if (!Double.isNaN(at)) before = at;
        follower.add(y, player.playing());
        paused = follower.paused();
        if (follower.found() && follower.score() >= 0.6 && Math.abs(clock - follower.seconds()) < 1.5) {
            lag += (clock - follower.seconds()) * 0.1;
        }
        matched = follower.found() && !follower.paused() && follower.score() >= 0.5 ? matched + 1 : 0;
        if (!same && matched >= 200) { // 題名は変わったが、音は同じ作品
            Log.i("Otojimaku", "題名は違うが、音が合い続けている");
            same = true;
        }
        // 題名の違う作品でも、雨や音楽が数秒だけ似ることがある。長く合い続けるまでは、字幕を出さない
        place = !same ? Double.NaN : follower.found() ? follower.seconds() : unknown < 250 ? clock : Double.NaN;
        if (debug && blocks % 10 == 0) {
            Log.i("OtojimakuClock", String.format(Locale.ROOT, "%d 音%.2f 時計%.2f 差%.2f 確かさ%.2f", SystemClock.elapsedRealtime(),
                    follower.seconds(), clock, lag, follower.score()));
        }
        placeAt = SystemClock.elapsedRealtime();
        if (follower.found() && follower.seconds() > r.length * 0.95) r.watched = true;
        unknown = follower.found() || zero ? 0 : unknown + 1;
        doubt = follower.found() && follower.score() >= 0.6 && !(Math.abs(follower.seconds() - clock) > 3) ? 0 : (player.playing() || blind == twins) && !zero ? doubt + 1 : doubt;
        if (doubt >= 100 && twins.size() > 1) {
            compare();
            return;
        }
        tellLost(same && follower.found(), zero, Double.isNaN(clock));
    }

    /** 字幕の合わない動画を見ている時は、そのことを1回だけ、短く知らせる。 */
    private void tellLost(boolean found, boolean zero, boolean blank) {
        lost = found ? 0 : !zero && (player.playing() || !player.known()) ? lost + 1 : lost;
        if (found && matched >= 50) notified = 0;
        if (found && matched == 1 || lost == 1) listener.banner(""); // 再生が始まった。または、字幕が合った
        if (lost >= 40 && notified < 1 && same && blank) {
            notified = 1;
            listener.notice("今の場面を探しています", 6);
        }
        if (lost >= (same ? 250 : 100) && matched < 30 && notified < 2) none();
    }

    private void none() {
        notified = 2;
        listener.notice((!same ? "この作品" : player.known() && !reel.film.isEmpty() ? "この場面" : "この作品か場面") + "の字幕は、まだ作っていません", 6);
    }

    /** 流れている作品が変わったら、その作品の字幕に替える。 */
    private void change(String now, double at) {
        Reel r = reel;
        // 題名と長さが同じまま、次の話に移ることもある
        boolean again = at < 30 && farthest > Math.max(60, player.length() * 0.85);
        if (!Double.isNaN(at)) farthest = again ? at : Math.max(farthest, at);
        if (now.isEmpty() && !player.known() && blind == null && player.length() == 0) { // 再生の情報がない。残した字幕の中から、音で選ぶ
            blind = new ArrayList<>();
            blind.add(r);
            Shelf shelf = new Shelf(context);
            for (Shelf.Item i : shelf.list()) {
                String name = i.file.getName();
                if (name.equals(r.name) || !i.head.film.isEmpty() || blind.size() >= 6) continue;
                try {
                    blind.add(new Reel(name, shelf.load(name, dict)));
                } catch (java.io.IOException | RuntimeException e) {
                    Log.w("Otojimaku", "残した字幕", e);
                }
            }
            twins = blind;
            if (blind.size() > 1) compare();
        }
        if (now.isEmpty() || now.equals(seen) && !again) return;
        seen = now;
        farthest = Double.isNaN(at) ? 0 : at;
        List<Reel> found = new ArrayList<>();
        if (r.film.isEmpty() || r.film.equals(now)) found.add(r);
        Shelf shelf = new Shelf(context);
        for (Shelf.Item i : shelf.list()) {
            String name = i.file.getName();
            if (!i.head.film.equals(now) || name.equals(r.name)) continue;
            try {
                found.add(new Reel(name, shelf.load(name, dict)));
            } catch (java.io.IOException | RuntimeException e) {
                Log.w("Otojimaku", "残した字幕", e);
            }
        }
        same = !found.isEmpty();
        options = new ArrayList<>();
        twins = found;
        if (found.size() == 1 && found.get(0) != r) use(found.get(0));
        if (found.size() > 1) compare();
    }

    private List<Reel> blind;

    private void compare() {
        options = twins;
        if (blind == twins) for (Reel o : twins) o.follower.restart();
        choosing = 0;
        place = Double.NaN;
    }

    /**
     * 題名と長さが同じ作品の中から、流れている音に合う字幕を選ぶ。オープニングの曲のように、どの話にも同じ音が
     * あるので、動画の位置とも合うことを条件にし、選んだ後も合わなくなったら選び直す。
     */
    private void choose(float[] y, double at) {
        Reel best = null;
        for (Reel o : options) {
            double clock = player.playing() ? Clock.learned(o.marks, at) - lag : Double.NaN;
            if (!Double.isNaN(clock) && (choosing == 0 || blocks % 20 == 0)) o.follower.hint(clock, choosing == 0);
            o.follower.add(y, player.playing());
            o.score = o.follower.found() && !(Math.abs(o.follower.seconds() - clock) > 3) ? o.follower.score() : 0;
            // 同じくらい合う時は、今の字幕、新しい字幕の順に選ぶ
            if (best == null || o.score > best.score + (best == reel ? 0.15f : 0.02f)) best = o;
        }
        if ((player.playing() || blind == twins) && ++choosing == 20 && notified < 1) {
            notified = 1;
            listener.notice("どの話の字幕かを、音で確かめています", 6);
        }
        if (choosing == 250 && notified < 2) none();
        if (best == null || best.score < 0.6) return;
        options = new ArrayList<>();
        doubt = 0;
        listener.banner("");
        if (best != reel) use(best);
    }

    private void use(Reel next) {
        Log.i("Otojimaku", "字幕を切り替え " + next.film);
        Reel old = reel;
        reel = next;
        forget(old);
        place = drawn = before = Double.NaN;
        lag = -0.2;
        unknown = notified = 0;
        lost = matched = 1; // 次のお知らせを、すぐに消さない
        listener.notice(next.title.isEmpty() ? "この作品の字幕に替えました" : "「" + next.title + "」の字幕に替えました", 5);
    }

    /** 予約で作り、最後まで見た字幕を消す（「見終わったら消す」の時）。 */
    private void forget(Reel r) {
        if (!r.watched || r.name == null || !settings.once(r.name)) return;
        new Shelf(context).delete(r.name);
        settings.once(r.name, false);
        Log.i("Otojimaku", "見終わった字幕を消した");
    }

    /** 0.05秒ごとに呼ぶ（画面のスレッド）。 */
    void draw() {
        Reel r = reel;
        if (!watching || r == null) return;
        double t = place;
        if (!Double.isNaN(t)) {
            if (!paused) t += Math.min(0.4, (SystemClock.elapsedRealtime() - placeAt) / 1000.0);
            t -= settings.shiftSeconds();
            if (drawn > t && drawn - t < 1) t = drawn; // 時刻の細かい直しで、字幕をちらつかせない
            drawn = t;
        }
        if (paused && !front) t = Double.NaN; // 止めてほかのアプリを使う時は、止めた場面の字幕を残さない
        List<SpeechLine> now = new ArrayList<>();
        List<Caption> tops = new ArrayList<>();
        StringBuilder key = new StringBuilder();
        if (!Double.isNaN(t)) {
            for (Script.Line c : r.lines) {
                if (c.start > t) break;
                if (t < c.end) now.add(new SpeechLine(Math.round(c.start * 1000), true, c.speaker, c.text));
            }
            while (now.size() > 2) now.remove(0);
            for (Script.Sound c : r.sounds) if (c.start <= t && t < c.end) tops.add(c.caption);
            tops.sort((a, b) -> b.entry.priority - a.entry.priority);
            tops = jp.otojimaku.core.SoundPicker.forScreen(tops, !now.isEmpty());
        }
        for (SpeechLine l : now) key.append(l.id).append('|');
        for (Caption c : tops) key.append(c).append('|');
        if (key.toString().equals(shown)) return;
        shown = key.toString();
        listener.show(now, tops);
        if (debug) { // 試験用の版だけ：出した時刻を、試験の道具に知らせる
            StringBuilder b = new StringBuilder();
            for (SpeechLine l : now) b.append(l.speakerName()).append(':').append(l.text).append(' ');
            for (Caption c : tops) b.append(c).append(' ');
            if (!b.toString().equals(debugShown)) Log.i("OtojimakuTest", SystemClock.elapsedRealtime() + " " + b);
            debugShown = b.toString();
        }
    }
}
