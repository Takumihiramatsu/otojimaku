package jp.otojimaku.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.annotation.SuppressLint;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 字幕を作っている間、動画アプリの小窓（ピクチャーインピクチャー）を黒く隠し、進み具合を出す。先の場面を見せないため。
 * 「ユーザー補助」の許可を、小窓の場所を知る・その上に重ねる・小窓を動かす・予約の次の話のボタンを押す、の4つだけに使う。
 * 画面の中身を見るのは、字幕づくりの間に動画が止まった時だけ。動画アプリの「もう一度観る」「次のエピソード」を探す。ほかのアプリの中身は見ない。
 */
public final class PipGuard extends AccessibilityService {
    /** 小窓に起きたことの知らせ先 */
    interface Owner {
        /** 小窓を押した。 */
        void pressed();
        /** 小窓だった動画が、全画面に戻った。 */
        void grown();
    }

    private static PipGuard now;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private Shade shade;             // 画面いっぱいの透明な窓。隠す所だけを黒く塗る。窓を動かさないので、ずれて見えることがない
    private View grip;               // 小窓と同じ場所の、触る所
    private WindowManager.LayoutParams gripPlace;
    private boolean wanted;
    private WindowManager.LayoutParams shadePlace;
    private Owner owner;
    private boolean locked;          // 画面の向きを縦に保つ。向きが変わる間は、重ねた窓がすべて消えるため
    private int rotation = -1;
    private long dropped;            // 覆いを外した時刻。この後に、画面の向きが戻る
    private long turned;             // 画面の向きが変わった時刻
    private int id = -1;             // 小窓の番号。全画面に戻っても変わらない
    private Rect at = new Rect();    // 小窓の場所
    private Rect before = new Rect();
    private long changed;            // 小窓が動いた時刻。動いている途中も見えないように、しばらくは前の場所も隠す
    private long moving;             // 小窓を動かしている間。この時刻までは、触っても受けない
    private long arrived;            // 動かした先に着いた時刻
    private long lost;
    private long back;               // 全画面に戻った時刻
    private long resting;
    private String word = "", note = "";
    private float part = -1;

    /** 使える時だけ返す。許可がない時はnull */
    static PipGuard now() {
        return now;
    }

    static boolean allowed(Context c) {
        String all = Settings.Secure.getString(c.getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        if (all == null) return false;
        ComponentName me = new ComponentName(c, PipGuard.class);
        for (String s : all.split(":")) if (me.equals(ComponentName.unflattenFromString(s))) return true;
        return false;
    }

    @Override
    protected void onServiceConnected() {
        wm = getSystemService(WindowManager.class);
        now = this;
        listen(false);
    }

    @Override
    public boolean onUnbind(android.content.Intent i) {
        uncover();
        open();
        now = null;
        return false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        if (wanted) follow();
    }

    @Override
    public void onInterrupt() {
    }

    /** 字幕を作っている間だけ、窓の動きの知らせを受け取る。 */
    private void listen(boolean on) {
        AccessibilityServiceInfo i = getServiceInfo();
        if (i == null) return;
        i.eventTypes = on ? AccessibilityEvent.TYPE_WINDOWS_CHANGED : 0;
        setServiceInfo(i);
    }

    /** 小窓があるか。 */
    boolean found() {
        return pip() != null;
    }

    /** 小窓が落ち着き、黒く塗り終わったか。 */
    boolean ready() {
        long t = SystemClock.elapsedRealtime();
        return shade != null && back == 0 && t >= moving && shade.drawn > 0 && t - Math.max(shade.drawn, changed) > 350 && still(400) && !large(at);
    }

    /** 画面の向きが、しばらく変わっていないか。 */
    private boolean still(long ms) {
        int r = wm.getDefaultDisplay().getRotation();
        long t = SystemClock.elapsedRealtime();
        if (r != rotation) {
            rotation = r;
            turned = t;
        }
        return t - turned > ms;
    }

    private Rect pip() {
        for (AccessibilityWindowInfo w : getWindows()) {
            if (!w.isInPictureInPictureMode()) continue;
            Rect r = new Rect();
            w.getBoundsInScreen(r);
            if (r.isEmpty()) continue;
            id = w.getId();
            return r;
        }
        return null;
    }

    /** 小窓だった動画が、全画面に戻ったか。 */
    private boolean full() {
        if (id >= 0) for (AccessibilityWindowInfo w : getWindows()) if (w.getId() == id && !w.isInPictureInPictureMode()) return true;
        return false;
    }

    /** 小窓でない所に、そのアプリの画面が出ているか。@return 分からなければnull（全面を覆う窓の下は、一覧に出ない） */
    Boolean shows(String app) {
        boolean any = false;
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || w.isInPictureInPictureMode()) continue;
            AccessibilityNodeInfo n = w.getRoot(); // どのアプリの画面かを知るためだけに使う
            if (n == null || n.getPackageName() == null) continue;
            any = true;
            if (app.contentEquals(n.getPackageName())) return true;
        }
        return any ? false : null;
    }

    /** 今見えている動画アプリの名前。小窓があれば、その持ち主。分からなければ空文字 */
    String video() {
        for (AccessibilityWindowInfo w : getWindows()) {
            if (!w.isInPictureInPictureMode()) continue;
            AccessibilityNodeInfo n = w.getRoot();
            if (n != null && n.getPackageName() != null) return n.getPackageName().toString();
        }
        AccessibilityNodeInfo n = getRootInActiveWindow();
        String p = n == null || n.getPackageName() == null ? "" : n.getPackageName().toString();
        android.content.pm.ResolveInfo home = getPackageManager().resolveActivity(new android.content.Intent(android.content.Intent.ACTION_MAIN)
                .addCategory(android.content.Intent.CATEGORY_HOME), 0);
        return p.equals(getPackageName()) || p.equals("com.android.systemui") || home != null && p.equals(home.activityInfo.packageName) ? "" : p;
    }

    private static final String[] AGAIN = {"もう一度観", "もう一度見", "もう一度再生", "もう一度視聴"};

    /** 動画アプリに、見終わった時の画面（「もう一度観る」など）が出ているか。 */
    boolean ended(String app) {
        List<AccessibilityNodeInfo> all = new ArrayList<>();
        for (AccessibilityWindowInfo w : getWindows()) {
            AccessibilityNodeInfo n = w.getType() == AccessibilityWindowInfo.TYPE_APPLICATION ? w.getRoot() : null;
            if (n != null && n.getPackageName() != null && app.contentEquals(n.getPackageName())) gather(n, all, 0);
        }
        for (AccessibilityNodeInfo n : all) if (n.isVisibleToUser() && has(label(n), AGAIN)) return true;
        return false;
    }

    private static final String[] NEXT = {"次のエピソード", "次の話", "次話", "次を再生"};
    private static final String[] NOT = {"しない", "キャンセル", "もう一度", "閉じる", "戻る"};

    /** 押し方の1つ。node がnullなら、その場所を指で触る。 */
    private static final class Way {
        final String name;
        final AccessibilityNodeInfo node;
        final int x, y;

        Way(String name, AccessibilityNodeInfo node, int x, int y) {
            this.name = name;
            this.node = node;
            this.x = x;
            this.y = y;
        }
    }

    /**
     * 動画アプリの「次のエピソード」を押す。ボタンの作りはアプリや版で違うので、呼ぶたびに別の押し方を試す。
     * @param turn 何回目か @return 押したか
     */
    boolean next(String app, int turn) {
        List<AccessibilityNodeInfo> roots = new ArrayList<>();
        boolean small = false;
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION) continue;
            AccessibilityNodeInfo n = w.getRoot();
            if (n == null || n.getPackageName() == null || !app.contentEquals(n.getPackageName())) continue;
            roots.add(n);
            small |= w.isInPictureInPictureMode();
        }
        if (roots.isEmpty()) {
            AccessibilityNodeInfo n = getRootInActiveWindow();
            if (n != null && n.getPackageName() != null && app.contentEquals(n.getPackageName())) roots.add(n);
        }
        List<AccessibilityNodeInfo> all = new ArrayList<>(), hits = new ArrayList<>();
        for (AccessibilityNodeInfo r : roots) gather(r, all, 0);
        StringBuilder seen = new StringBuilder();
        for (AccessibilityNodeInfo n : all) {
            String t = label(n);
            if (has(t, NEXT) && !has(t, NOT) && t.length() < 200) hits.add(n);
            if (n.isClickable() && seen.length() < 90) seen.append('[').append(t.length() > 10 ? t.substring(0, 10) : t).append(']');
        }
        String where = roots.isEmpty() ? "動画アプリの画面が見えない" : (small ? "小窓" : "全画面") + " 部品" + all.size() + " 「次」" + hits.size() + " 押せる物" + seen;
        List<Way> ways = new ArrayList<>();
        for (AccessibilityNodeInfo h : hits) ways(h, ways);
        if (ways.isEmpty()) {
            Trail.add(this, "次のボタンなし：" + where);
            return false;
        }
        Way w = ways.get(turn % ways.size());
        boolean ok = w.node != null ? w.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) : tap(w.x, w.y);
        Trail.add(this, "次のボタン" + (turn + 1) + "回目：" + w.name + (ok ? " 押した" : " 断られた") + "　" + where);
        return ok;
    }

    /** 文字で探す機能は、作り方によっては答えない画面があるので、部品を1つずつ見る。 */
    private static void gather(AccessibilityNodeInfo n, List<AccessibilityNodeInfo> out, int depth) {
        if (n == null || depth > 60 || out.size() > 1500) return;
        out.add(n);
        for (int i = 0; i < n.getChildCount(); i++) gather(n.getChild(i), out, depth + 1);
    }

    private static String label(AccessibilityNodeInfo n) {
        String t = n.getText() == null ? "" : n.getText().toString(), d = n.getContentDescription() == null ? "" : n.getContentDescription().toString();
        return t.isEmpty() ? d : d.isEmpty() || d.equals(t) ? t : t + " " + d;
    }

    private static boolean has(String s, String[] words) {
        for (String w : words) if (s.contains(w)) return true;
        return false;
    }

    /** 見つけた文字から、押し方を考える。①押せる部品（文字そのものか、それを包むカード） ②同じカードの中の押せる部品 ③文字とカードの真ん中を触る */
    private void ways(AccessibilityNodeInfo hit, List<Way> out) {
        Rect text = bounds(hit), screen = screen(), card = null;
        if (text.isEmpty() || !Rect.intersects(text, screen)) return;
        List<AccessibilityNodeInfo> boxes = new ArrayList<>();
        AccessibilityNodeInfo n = hit;
        for (int i = 0; n != null && i < 7; i++, n = n.getParent()) {
            Rect r = bounds(n);
            if ((long) r.width() * r.height() > (long) screen.width() * screen.height() * 2 / 5) break; // 画面いっぱいの部品は、押しても操作の表示が出るだけ
            boxes.add(n);
            if (card == null && r.height() > text.height() * 2) card = r;
            if (n.isClickable() && n.isEnabled()) out.add(new Way("部品" + i, n, 0, 0));
        }
        if (!boxes.isEmpty()) {
            List<AccessibilityNodeInfo> inside = new ArrayList<>();
            gather(boxes.get(boxes.size() - 1), inside, 0);
            for (AccessibilityNodeInfo k : inside) if (k.isClickable() && k.isEnabled() && !boxes.contains(k) && !has(label(k), NOT)) out.add(new Way("となり", k, 0, 0));
        }
        if (card != null) out.add(new Way("カードを触る", null, card.centerX(), card.centerY()));
        out.add(new Way("文字を触る", null, text.centerX(), text.centerY()));
        if (card == null) out.add(new Way("文字の上を触る", null, text.centerX(), Math.max(dp(8), text.top - dp(60))));
    }

    private static Rect bounds(AccessibilityNodeInfo n) {
        Rect r = new Rect();
        n.getBoundsInScreen(r);
        return r;
    }

    private boolean tap(int x, int y) {
        Path p = new Path();
        p.moveTo(x, y);
        return dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 60)).build(), null, null);
    }

    /** 小窓を隠す。@return 隠せているか（小窓がなければfalse） */
    boolean cover(String word, String note, float part, Owner owner) {
        this.owner = owner;
        this.word = word;
        this.note = note;
        this.part = part;
        if (!wanted) {
            wanted = true;
            listen(true);
            ui.post(watch);
        }
        follow();
        if (shade == null) return SystemClock.elapsedRealtime() < resting;
        grip.setContentDescription("おとじまく　" + word + (part >= 0 ? "　" + Math.round(part * 100) + "%" : ""));
        shade.invalidate();
        return true;
    }

    /** しばらく隠すのをやめ、小窓をそのまま操作できるようにする。 */
    void rest(long ms) {
        resting = SystemClock.elapsedRealtime() + ms;
        drop();
    }

    void uncover() {
        if (wanted) listen(false);
        wanted = false;
        ui.removeCallbacks(watch);
        drop();
        id = -1;
        resting = 0;
        locked = false;
    }

    // ---- 幕：画面が切り替わる間だけ、全体を黒くする ----
    // 向きが変わる間、重ねた窓はAndroidがすべて消してしまう。画面に直に付けた面は消えない（Android 14から）
    // Android 13までは、画面の向きを止めた黒い窓で代える。触る操作は、下の動画アプリへ通る

    private SurfaceControl curtain;
    private Surface paper;
    private boolean closed;
    private int act;

    private boolean sew() {
        if (Build.VERSION.SDK_INT < 34) return false;
        if (curtain != null) return true;
        try {
            SurfaceControl c = new SurfaceControl.Builder().setName("おとじまくの幕").setBufferSize(64, 64).setFormat(PixelFormat.RGBX_8888).setOpaque(true).setHidden(true).build();
            paper = new Surface(c);
            Canvas p = paper.lockCanvas(null);
            p.drawColor(Ui.GROUND);
            paper.unlockCanvasAndPost(p);
            attachAccessibilityOverlayToDisplay(Display.DEFAULT_DISPLAY, c);
            Rect s = screen();
            float side = Math.max(s.width(), s.height());
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) { // どちらの向きになっても、はみ出す大きさ
                t.setScale(c, side * 3 / 64, side * 3 / 64).setPosition(c, -side, -side).apply();
            }
            curtain = c;
            return true;
        } catch (RuntimeException e) {
            Log.w("Otojimaku", "幕", e);
            return false;
        }
    }

    private View sheet;

    /** 幕を閉め、画面が黒くなってから、次のことをする。 */
    void close(Runnable then) {
        final int mine = ++act;
        boolean[] once = {false};
        Runnable go = () -> {
            if (once[0]) return;
            once[0] = true;
            then.run();
        };
        closed = true;
        if (sew()) {
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                t.setVisibility(curtain, true).addTransactionCommittedListener(ui::post, go::run).apply();
            }
        } else if (sheet == null) {
            sheet = new View(this) {
                @Override
                protected void onDraw(Canvas c) {
                    if (!once[0]) getViewTreeObserver().registerFrameCommitCallback(() -> ui.post(go));
                }
            };
            sheet.setBackgroundColor(Ui.GROUND);
            WindowManager.LayoutParams p = layout(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
            p.width = p.height = WindowManager.LayoutParams.MATCH_PARENT;
            p.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_LOCKED;
            wm.addView(sheet, p);
        } else {
            ui.post(go);
        }
        ui.postDelayed(go, 300);
        ui.postDelayed(() -> {
            if (mine == act) open(); // 何があっても、黒いままにはしない
        }, 15000);
    }

    void open() {
        act++;
        if (!closed) return;
        closed = false;
        if (sheet != null) wm.removeView(sheet);
        sheet = null;
        if (curtain == null) return;
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            t.setVisibility(curtain, false).apply();
        }
    }

    /** 画面の切り替わりが落ち着いたら、幕を開ける。 */
    void openLater(long least) {
        if (!closed) return;
        final int mine = act;
        final long from = SystemClock.elapsedRealtime();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine != act) return;
                long t = SystemClock.elapsedRealtime() - from;
                boolean calm = still(700) && t > least && SystemClock.elapsedRealtime() - dropped > 1000 && (back == 0 || shade == null);
                if (calm || t > least + 5000) open();
                else ui.postDelayed(this, 60);
            }
        }, 60);
    }

    private void raise() {
        if (shade != null && !at.isEmpty() && back == 0 && !large(at) && at.bottom > floor()) moveTo(land(0, screen().height() / 5 - at.top));
    }

    /** 小窓を、画面の上半分へ動かしてから、幕を開ける。文字を打つ板が出た時に、小窓が動かされて見えないように。 */
    void settle() {
        if (shade == null || at.isEmpty()) {
            openLater(0);
            return;
        }
        if (tablet()) turn(ActivityInfo.SCREEN_ORIENTATION_LOCKED); // 大きな画面では、今の向きのままにする
        raise();
        ui.postDelayed(this::raise, 6000); // 幕が開いた後に向きが変わると、また下へ移ることがある
        final int mine = act;
        final long from = SystemClock.elapsedRealtime();
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (mine != act) return;
                if (ready() || SystemClock.elapsedRealtime() - from > 4000) open();
                else ui.postDelayed(this, 60);
            }
        }, 60);
    }

    /** 幕を閉めてから、小窓を全画面に戻す。@param other 小窓が受け付けない時にすること */
    void expand(Runnable other) {
        close(() -> {
            boolean told = false;
            for (AccessibilityWindowInfo w : getWindows()) {
                if (!w.isInPictureInPictureMode()) continue;
                AccessibilityNodeInfo n = w.getRoot();
                told |= n != null && n.performAction(AccessibilityNodeInfo.ACTION_EXPAND);
            }
            Log.i("Otojimaku", "全画面に戻す " + told);
            if (!told) other.run();
            else ui.postDelayed(() -> {
                Rect r = pip();
                if (r != null && !large(r)) other.run();
            }, 1500);
            openLater(6000);
        });
    }

    /** 作っている間、画面を縦向きに保つ。 */
    void lock() {
        locked = !tablet();
        if (locked) turn(ActivityInfo.SCREEN_ORIENTATION_PORTRAIT);
    }

    private boolean tablet() {
        return getResources().getConfiguration().smallestScreenWidthDp >= 600;
    }

    private void turn(int way) {
        if (shade == null) return;
        shadePlace.screenOrientation = way;
        wm.updateViewLayout(shade, shadePlace);
    }

    /** 知らせが届かなかった時のために、ときどき確かめる。動いている間は、こまかく見る。 */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            ui.removeCallbacks(this);
            follow();
            if (wanted) ui.postDelayed(this, SystemClock.elapsedRealtime() - changed < 1000 || back > 0 ? 40 : 200);
        }
    };

    private void drop() {
        if (shade != null) {
            wm.removeView(shade);
            dropped = SystemClock.elapsedRealtime();
            wm.removeView(grip);
        }
        shade = null;
        grip = null;
        at = new Rect();
        moving = back = lost = 0;
    }

    private Rect screen() {
        android.graphics.Point size = new android.graphics.Point();
        wm.getDefaultDisplay().getRealSize(size);
        return new Rect(0, 0, size.x, size.y);
    }

    /** 小窓になりきる前の、全画面に近い大きさか。 */
    private boolean large(Rect r) {
        Rect s = screen();
        return (long) r.width() * r.height() > (long) s.width() * s.height() / 2;
    }

    /** 小窓の今の場所に合わせる。 */
    private void follow() {
        long t = SystemClock.elapsedRealtime();
        if (t < resting) return;
        Rect r = pip();
        if (r == null) {
            if (shade == null) return;
            if (full()) { // 押して全画面に戻った。黒い画面が出るまで、全体を隠しておく
                if (back == 0) {
                    back = t;
                    Log.i("Otojimaku", "小窓から全画面へ");
                    shade.set(screen(), null);
                    if (owner != null) ui.post(owner::grown);
                } else if (closed || t - back > 700) { // 幕があれば、すぐに向きの固定を外す
                    drop();
                }
                return;
            }
            if (lost == 0) lost = t;
            if (t - lost > 1200) drop(); // 一覧から一瞬だけ消えることがある
            return;
        }
        lost = back = 0;
        if (!r.equals(at)) {
            boolean first = at.isEmpty();
            if (first) before = new Rect(r);
            else if (t >= moving) before = at; // 動かしている間は、行き先のまま
            at = r;
            if (first || changed == 0 || t - changed > 50) Log.i("Otojimaku", "小窓 " + r.toShortString());
            changed = t;
            if (!first && !closed && owner != null && large(r)) ui.post(owner::grown); // 全画面へ広がり始めた
        }
        if (t < moving && Math.abs(at.left - before.left) + Math.abs(at.top - before.top) < dp(24)) { // 着いて、落ち着いた
            if (arrived == 0) arrived = t;
            if (t - Math.max(arrived, changed) > 400) moving = 0;
        } else {
            arrived = 0;
        }
        Rect black = new Rect(at);
        if (t - changed < 600 || t < moving) black.union(before);
        int gap = dp(t < moving ? 48 : 3); // 動く間は、勢いで少し行き過ぎる
        black.inset(-gap, -gap); // 縁の影のすき間から見えないように
        boolean touch = t >= moving;
        int flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | (touch ? 0 : WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        if (shade == null) {
            shade = new Shade(this);
            WindowManager.LayoutParams all = shadePlace = layout(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                    | WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            all.width = all.height = WindowManager.LayoutParams.MATCH_PARENT;
            if (locked) all.screenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
            wm.addView(shade, all);
            gripPlace = layout(flags);
            put(gripPlace, at);
            grip = new Grip(this);
            Ui.tell(grip, "小窓の覆い");
            wm.addView(grip, gripPlace);
        } else if (gripPlace.x != at.left || gripPlace.y != at.top || gripPlace.width != at.width() || gripPlace.height != at.height() || gripPlace.flags != flags) {
            put(gripPlace, at);
            gripPlace.flags = flags;
            wm.updateViewLayout(grip, gripPlace);
        }
        shade.set(black, t < moving ? before : at);
    }

    private static WindowManager.LayoutParams layout(int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(0, 0, WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, flags, PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.layoutInDisplayCutoutMode = Build.VERSION.SDK_INT >= 30 ? WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
                : WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
        if (Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0);
        p.windowAnimations = 0;
        return p;
    }

    private static void put(WindowManager.LayoutParams p, Rect r) {
        p.x = r.left;
        p.y = r.top;
        p.width = r.width();
        p.height = r.height();
    }

    /** 小窓を置ける、いちばん下。これより下だと、文字を打つ板が出た時に動かされ、映像が一瞬見える。 */
    private int floor() {
        return Math.round(screen().height() * 0.54f);
    }

    /** 動かした先で、小窓が落ち着く場所。小窓は左右の端に付く。真ん中の下へ落とすと閉じてしまうので、端へ運ぶ。 */
    private Rect land(int x, int y) {
        Rect screen = screen();
        int half = at.width() / 2, gap = dp(8), high = at.height();
        int toX = at.centerX() + x < screen.centerX() ? half + gap : screen.width() - half - gap;
        int top = Math.max(dp(40), Math.min(floor() - high, at.top + y));
        return new Rect(toX - half, top, toX + half, top + high);
    }

    /** 下にある小窓を動かす。動いている間は、通り道ごと隠す。 */
    private void moveTo(Rect to) {
        before = to;
        int toX = to.centerX(), toY = to.centerY();
        moving = SystemClock.elapsedRealtime() + 5000; // 着くまで。長くても5秒
        arrived = 0;
        changed = 0;
        follow();
        Path way = new Path();
        way.moveTo(at.centerX(), at.centerY());
        way.lineTo(toX, toY);
        Path rest = new Path();
        rest.moveTo(toX, toY);
        GestureDescription.StrokeDescription go = new GestureDescription.StrokeDescription(way, 0, 300, true);
        ui.postDelayed(() -> dispatchGesture(new GestureDescription.Builder().addStroke(go).build(), new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription d) { // 止めてから離す。勢いで飛ばさないため
                dispatchGesture(new GestureDescription.Builder().addStroke(go.continueStroke(rest, 0, 120, false)).build(), null, null);
            }
        }, null), 150); // 覆いが、触れない状態に変わるのを待つ
    }

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    /** 隠す所を黒く塗り、進み具合を書く。 */
    private final class Shade extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final int[] origin = new int[2];
        private Rect black = new Rect();
        private Rect card;               // 進み具合を書く所
        private Rect goal;               // 動かしている間、移る先
        private long drawn;              // はじめて塗り終えた時刻

        Shade(Context c) {
            super(c);
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        }

        void set(Rect black, Rect card) {
            if (this.black.equals(black) && java.util.Objects.equals(this.card, card)) return;
            this.black = new Rect(black);
            this.card = card == null ? null : new Rect(card);
            invalidate();
        }

        void goal(Rect r) {
            goal = r;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas c) {
            getLocationOnScreen(origin);
            c.translate(-origin[0], -origin[1]);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(Ui.GROUND);
            c.drawRect(black, paint);
            if (card != null && !large(card)) write(c);
            if (goal != null) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(3));
                paint.setColor(Ui.AMBER);
                c.drawRoundRect(goal.left, goal.top, goal.right, goal.bottom, dp(14), dp(14), paint);
            }
            if (drawn == 0 && !black.isEmpty()) getViewTreeObserver().registerFrameCommitCallback(() -> ui.post(() -> {
                if (drawn == 0) drawn = SystemClock.elapsedRealtime();
            }));
        }

        private void write(Canvas c) {
            float w = card.width(), h = card.height(), u = Math.min(w / 228f, h / 128f), x = card.exactCenterX(), y = card.exactCenterY();
            paint.setTextAlign(Paint.Align.CENTER);
            line(c, word, x, y - (part >= 0 ? 34 : 6) * u, 14.5f * u, Color.WHITE, w - 16 * u);
            if (part >= 0) {
                line(c, Math.round(part * 100) + "%", x, y + 4 * u, 31 * u, Ui.AMBER, w);
                float half = Math.min(w / 2 - 18 * u, 90 * u), top = y + 15 * u, r = 3 * u;
                paint.setColor(Ui.LINE);
                c.drawRoundRect(x - half, top, x + half, top + 2 * r, r, r, paint);
                paint.setColor(Ui.AMBER);
                c.drawRoundRect(x - half, top, x - half + 2 * half * part, top + 2 * r, r, r, paint);
            }
            line(c, note, x, y + (part >= 0 ? 42 : 18) * u, 12.5f * u, Ui.SUB, w - 16 * u);
        }

        private void line(Canvas c, String s, float x, float y, float size, int color, float most) {
            paint.setTypeface(Typeface.DEFAULT_BOLD);
            paint.setColor(color);
            paint.setTextSize(size);
            float wide = paint.measureText(s);
            if (wide > most) paint.setTextSize(size * most / wide);
            c.drawText(s, x, y, paint);
        }
    }

    /** 押すと案内を開き、引くと小窓を動かす。 */
    private final class Grip extends View {
        private float downX, downY;
        private boolean moved;

        Grip(Context c) {
            super(c);
        }

        @SuppressLint("ClickableViewAccessibility") // performClickは、動かさなかった時に呼ぶ
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            int x = Math.round(e.getRawX() - downX), y = Math.round(e.getRawY() - downY);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    moved = false;
                    break;
                case MotionEvent.ACTION_MOVE:
                    moved |= Math.hypot(x, y) > ViewConfiguration.get(getContext()).getScaledTouchSlop();
                    if (moved && shade != null) {
                        shade.goal(land(x, y));
                    }
                    break;
                case MotionEvent.ACTION_UP:
                    if (shade != null) shade.goal(null);
                    if (moved && !at.isEmpty()) moveTo(land(x, y));
                    else performClick();
                    break;
                case MotionEvent.ACTION_CANCEL:
                    if (shade != null) shade.goal(null);
                    break;
                default:
            }
            return true;
        }

        @Override
        public boolean performClick() {
            super.performClick();
            if (owner != null) owner.pressed();
            return true;
        }
    }
}
