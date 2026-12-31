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
        /** 進み具合。partは0〜1、分からなければ-1。restingは、動画が止まっていて中断している時 */
        void progress(String title, String detail, float part, boolean resting);
        /** 映像を隠すのをやめる。 */
        void uncover();
        /** 字幕ができた。 */
        void ready(String text);
        void show(List<SpeechLine> speech, List<Caption> sounds);
        void failed(String message);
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
    private boolean needSound;       // 音量を0にすると、音を受け取れない機種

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
    private volatile List<Script.Line> lines;
    private volatile List<Script.Sound> sounds;
    private Follower follower;
    private Stretch back;
    private volatile double place = Double.NaN;
    private volatile long placeAt;
    private volatile boolean paused;
    private int unknown;
    private boolean same = true;  // 準備した作品を見ているか
    private double lag = -0.2;    // 動画アプリの時計と、音の時刻の差（秒）。見始めは、よくある値にしておく
    private double drawn = Double.NaN;
    private String shown = "";
    private String debugShown = "";

    Prepare(Context context, MediaProjection projection, SoundDictionary dict, Settings settings, String keptName, Listener listener) {
        this.context = context;
        this.keptName = keptName;
        this.projection = projection;
        this.dict = dict;
        this.settings = settings;
        this.listener = listener;
        audio = context.getSystemService(AudioManager.class);
        player = new Player(context);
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
        listener.banner("準備しています（数秒かかります）");
        new Thread(this::judge, "PrepareSounds").start();
        new Thread(this::recognize, "PrepareSpeech").start();
        hear();
    }

    /** 前に残した字幕を読み、準備をせずに見る。 */
    private boolean open() {
        try {
            Kept k = new Shelf(context).load(keptName, dict);
            marks.addAll(k.marks);
            film = k.head.film;
            sounds = k.sounds;
            lines = k.lines;
            follower = new Follower(k.trace, k.skip);
            back = new Stretch();
            Log.i("Otojimaku", String.format(Locale.ROOT, "残した字幕 長さ%.1f秒 セリフ%d件 効果音%d件", k.head.seconds, lines.size(), sounds.size()));
            listener.banner("残しておいた字幕を読み込みました。動画を等速で再生すると、映像に合わせて出ます");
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

    boolean holding() {
        return holding;
    }

    /** 動画アプリの名前（パッケージ名）。分からなければ空文字 */
    String app() {
        return player.app();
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
                    else if (lines == null && !done) prepare(x, zero);
                } catch (RuntimeException e) { // 0.1秒ぶんの失敗で、長い準備を無駄にしない
                    Log.w("Otojimaku", "音の処理", e);
                    if (++errors > 20) throw e;
                }
            }
        } catch (RuntimeException e) {
            Log.w("Otojimaku", "音の受け取り", e);
            SystemClock.sleep(1500); // 共有を止めて切れた時は、この間にcutが呼ばれる
            if (running && mine == turn) fail("動画アプリの音を受け取れませんでした: " + e.getMessage());
        }
    }

    private volatile boolean done;
    private double lastSpeed = 1;

    private void prepare(float[] x, boolean zero) {
        long now = SystemClock.elapsedRealtime();
        if (!trouble.isEmpty()) return;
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
        if (!known.isEmpty()) {
            film = known;
            title = player.title();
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
        if (pause.takeGap()) listener.banner("続きより先から再生されたため、間の字幕は抜けます");
        if (step == Interruption.Step.RUN) return true;
        idle = pause.resting() ? idle + 1 : 0;
        double length = player.length();
        // 終わりの直前で止まったままなら、そこまでを字幕にする
        if (length > 30 && pause.place() > length - 20 && idle > 100 || !pause.trusted() && !aside && idle > 9000 && seconds() > 300) close();
        else if (blocks % 5 == 0) progress(now, step);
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
        if (drained == 0) player.pause();
        return ++drained > 6 || drained > 1 && zero; // 途中にたまっている音も受け取る
    }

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
        String title = (rest ? "字幕づくりを中断しています　" : "字幕を準備しています　") + many;
        String detail = rest ? "動画アプリで再生すると、続きから作ります"
                : step == Interruption.Step.OTHER ? "別の作品が流れています。元の作品に戻すと、続きから作ります"
                : seeking ? "続きの場所へ進めています"
                : holding ? "処理が追いつくまで、動画を待たせています"
                : waiting() > FULL ? "認識が大きく遅れています。動画を一時停止して、少し待ってください"
                : (knows ? "あと約" + Math.max(1, Math.round((span - at) / speed / 60)) + "分　" : "終わったら「ここまでで見る」を押してください　")
                + String.format(Locale.JAPAN, "再生速度 %.1f倍", speed) + (waiting > 0 ? "　認識待ち " + waiting + "分ぶん" : "");
        listener.progress(title, detail, part, rest || step == Interruption.Step.OTHER);
    }

    private double span;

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
            volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC);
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
        player.pause();
        if (filled > 0) offer(lastSpeed); // 残りは無音のまま
        listener.progress("字幕を整えています", "まもなく終わります", 1, false);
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
            compose(core.scenes());
        } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
            Log.w("Otojimaku", "セリフの認識", e);
            fail("セリフの認識を開始できませんでした: " + e.getMessage());
        }
    }

    private void compose(List<Script.Scene> scenes) {
        double from = base / (double) RATE;
        List<Script.Line> l = Script.speech(scenes);
        l.removeIf(c -> c.start < from - 0.3);
        List<Script.Sound> s = Script.sounds(frames, Arrays.copyOf(loud, loudCount), l);
        s.removeIf(c -> c.start < from - 0.3);
        sounds = s;
        lines = l;
        if (debug) for (int i = 0; i < marks.size(); i += 5) {
            Log.i("OtojimakuClock", String.format(Locale.ROOT, "覚えた%.2f 位置%.2f 差%.2f", marks.get(i)[0], marks.get(i)[1], marks.get(i)[0] - marks.get(i)[1]));
        }
        Log.i("Otojimaku", String.format(Locale.ROOT, "準備完了 長さ%.1f秒 セリフ%d件 効果音%d件", seconds() - from, l.size(), s.size()));
        follower = new Follower(trace, (int) (base / Follower.STEP));
        back = new Stretch();
        String kept = keep(from);
        restoreVolume();
        // できる時は、動画を最初に戻して等速にする
        boolean slow = player.setSpeed(1f), first = !marks.isEmpty() && player.seek(marks.get(0)[1] < 3 ? 0 : marks.get(0)[1]);
        listener.ready(l.isEmpty() && s.isEmpty() ? "字幕にできる音が見つかりませんでした"
                : "字幕の準備ができました。" + (first && slow ? "再生すると、映像に合わせて出ます"
                : (first ? "" : "動画を見たい所に戻し、") + (slow ? "" : "再生速度を1.0倍にして、") + "再生してください") + kept);
        watching = true;
    }

    /** 「この端末に残す」を選んでいれば残し、結果を伝える文を返す。 */
    private String keep(double from) {
        if (!settings.keep() || lines.isEmpty() && sounds.isEmpty()) return "";
        try {
            new Shelf(context).save(new Kept(new Kept.Head(film, title, seconds() - from, System.currentTimeMillis()),
                    trace, (int) (base / Follower.STEP), marks, lines, sounds));
            return "。字幕をこの端末に残しました";
        } catch (java.io.IOException | RuntimeException e) {
            Log.w("Otojimaku", "字幕を残す", e);
            return "。字幕は残せませんでした（空き容量を確かめてください）";
        }
    }

    // ---- 映像に合わせて出す ----

    private void watch(float[] x, boolean zero) {
        double speed = player.speed();
        float[] y = speed > 1.01 ? back.add(x, speed) : x;
        double at = player.seconds();
        boolean jumped = !Double.isNaN(at) && !Double.isNaN(before) && Math.abs(at - before) > 2.5;
        // 動画アプリの時計。音で確かめるまでの間も、これで字幕を出す
        if (blocks % 10 == 0) {
            String now = player.film();
            same = film.isEmpty() || now.isEmpty() || film.equals(now);
        }
        double clock = same && player.playing() ? Clock.learned(marks, at) - lag : Double.NaN;
        if (!Double.isNaN(clock) && (jumped || !follower.found() && blocks % 20 == 0)) follower.hint(clock, jumped);
        if (!Double.isNaN(at)) before = at;
        follower.add(y, player.playing());
        paused = follower.paused();
        if (follower.found() && follower.score() >= 0.6 && Math.abs(clock - follower.seconds()) < 1.5) {
            lag += (clock - follower.seconds()) * 0.1;
        }
        place = follower.found() ? follower.seconds() : unknown < 250 ? clock : Double.NaN;
        if (debug && blocks % 10 == 0) {
            Log.i("OtojimakuClock", String.format(Locale.ROOT, "%d 音%.2f 時計%.2f 差%.2f 確かさ%.2f", SystemClock.elapsedRealtime(),
                    follower.seconds(), clock, lag, follower.score()));
        }
        placeAt = SystemClock.elapsedRealtime();
        unknown = follower.found() || zero ? 0 : unknown + 1;
        if (follower.found() && !paused || unknown == 1) listener.banner("");
        if (unknown == 40 && Double.isNaN(clock)) listener.banner("今の場面を探しています");
        if (unknown == 250) listener.banner("字幕を準備していない所か、別の作品です");
    }

    /** 0.05秒ごとに呼ぶ（画面のスレッド）。 */
    void draw() {
        if (!watching) return;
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
            for (Script.Line c : lines) {
                if (c.start > t) break;
                if (t < c.end) now.add(new SpeechLine(Math.round(c.start * 1000), true, c.speaker, c.text));
            }
            while (now.size() > 2) now.remove(0);
            for (Script.Sound c : sounds) if (c.start <= t && t < c.end) tops.add(c.caption);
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
