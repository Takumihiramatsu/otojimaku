package jp.otojimaku.app;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.AccessibilityServiceInfo;
import android.accessibilityservice.GestureDescription;
import android.content.ComponentName;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Canvas;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.util.Log;
import android.view.Display;
import android.view.Gravity;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.View;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.accessibility.AccessibilityWindowInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * 予約の次の話へ進めるための、「ユーザー補助」の部分。使うのは次の3つだけ。
 * ①動画が止まった時に、動画アプリの終わりの画面（「もう一度観る」）が出ているかを見る ②「次のエピソード」を代わりに押す
 * ③小窓（ピクチャーインピクチャー）の間に話が終わった時、利用者が押したら全画面に戻して②を行い、また小窓にする
 * ほかのアプリの画面の中身は見ない。小窓そのものには何も重ねない（端へ隠す操作を妨げるため。2027-01-01の利用者の決定）。
 * 名前を変えると、利用者が済ませた許可が外れるので、変えない。
 */
public final class PipGuard extends AccessibilityService {
    private static PipGuard now;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private WindowManager wm;
    private Runnable grown;          // 小窓だった動画が、全画面に戻った時にすること
    private boolean small;           // 小窓があった
    private int id = -1;             // 小窓の番号。全画面に戻っても変わらない
    private int rotation = -1;
    private long turned;             // 画面の向きが変わった時刻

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
        track(null);
        open();
        now = null;
        return false;
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent e) {
        follow();
    }

    @Override
    public void onInterrupt() {
    }

    /** 小窓で作っている間だけ、窓の動きの知らせを受け取る。 */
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

    /** 今使っているアプリの名前。次の話を始めた後で、元の画面に戻すために使う。分からなければ空文字 */
    String front() {
        String first = "";
        for (AccessibilityWindowInfo w : getWindows()) {
            if (w.getType() != AccessibilityWindowInfo.TYPE_APPLICATION || w.isInPictureInPictureMode()) continue;
            AccessibilityNodeInfo n = w.getRoot();
            if (n == null || n.getPackageName() == null) continue;
            if (w.isFocused() || w.isActive()) return n.getPackageName().toString();
            if (first.isEmpty()) first = n.getPackageName().toString();
        }
        return first;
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

    /** 最後に押そうとした時の様子。知らせに書く */
    static final int PRESSED = 1, MISSING = 2, HIDDEN = 3;
    int result;

    private static final String[] NEXT = {"次のエピソード", "次の話", "次話", "次を再生"};
    private static final String[] NOT = {"しない", "キャンセル", "もう一度", "閉じる", "戻る"};

    /** 押し方の1つ。node がnullなら、その場所を指で触る。 */
    private static final class Way {
        final int rank;  // 小さいものから試す
        final String name;
        final AccessibilityNodeInfo node;
        final int x, y;

        Way(int rank, String name, AccessibilityNodeInfo node, int x, int y) {
            this.rank = rank;
            this.name = name;
            this.node = node;
            this.x = x;
            this.y = y;
        }

        /** 同じ部品か、同じ場所か。 */
        boolean same(Way o) {
            return node != null ? node.equals(o.node) : o.node == null && Math.abs(x - o.x) + Math.abs(y - o.y) < 12;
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
        // 「押した」と答えるのに何も起きない部品がある。指で触るのと同じ押し方を、早めに試す
        ways.sort((a, b) -> Integer.compare(a.rank, b.rank));
        for (int i = ways.size() - 1; i > 0; i--) for (int j = 0; j < i; j++) if (ways.get(i).same(ways.get(j))) {
            ways.remove(i);
            break;
        }
        boolean silent = true; // 画面の部品の名前を、何も教えない動画アプリ
        for (AccessibilityNodeInfo n : all) silent &= label(n).trim().isEmpty();
        if (ways.isEmpty() && !roots.isEmpty() && silent && !small) { // 終わりの画面の「次のエピソード」は、右下にある
            Rect s = screen();
            ways.add(new Way(0, "右下を触る", null, s.right - dp(110), s.bottom - dp(115)));
            ways.add(new Way(1, "右下の少し内側を触る", null, s.right - dp(156), s.bottom - dp(155)));
        }
        result = !ways.isEmpty() ? PRESSED : roots.isEmpty() ? HIDDEN : MISSING;
        if (ways.isEmpty()) {
            Trail.add(this, "次のボタンなし：" + where);
            return false;
        }
        Way w = ways.get(turn % ways.size());
        boolean ok = w.node != null ? w.node.performAction(AccessibilityNodeInfo.ACTION_CLICK) : tap(w.x, w.y);
        Trail.add(this, "次のボタン" + (turn + 1) + "回目（" + ways.size() + "通り）：" + w.name + (ok ? " 押した" : " 断られた") + "　" + where);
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
        int inner = 0;
        AccessibilityNodeInfo n = hit;
        for (int i = 0; n != null && i < 7; i++, n = n.getParent()) {
            Rect r = bounds(n);
            if ((long) r.width() * r.height() > (long) screen.width() * screen.height() * 2 / 5) break; // 画面いっぱいの部品は、押しても操作の表示が出るだけ
            boxes.add(n);
            if (card == null && r.height() > text.height() * 2) card = r;
            if (n.isClickable() && n.isEnabled()) out.add(new Way(inner++ == 0 ? 0 : 3, "部品" + i, n, 0, 0));
        }
        if (!boxes.isEmpty()) {
            List<AccessibilityNodeInfo> inside = new ArrayList<>();
            gather(boxes.get(boxes.size() - 1), inside, 0);
            for (AccessibilityNodeInfo k : inside) if (k.isClickable() && k.isEnabled() && !boxes.contains(k) && !has(label(k), NOT)) out.add(new Way(4, "となり", k, 0, 0));
        }
        if (card != null) out.add(new Way(1, "カードを触る", null, card.centerX(), card.centerY()));
        out.add(new Way(2, "文字を触る", null, text.centerX(), text.centerY()));
        if (card == null) out.add(new Way(1, "文字の上を触る", null, text.centerX(), Math.max(dp(8), text.top - dp(60))));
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

    /** 小窓だった動画が全画面に戻るのを見張る。すぐに黒い画面を出すため。@param then nullなら、やめる */
    void track(Runnable then) {
        if (then == null && grown == null) return;
        if (then != null && grown != null) {
            grown = then;
            return;
        }
        grown = then;
        small = false;
        listen(then != null);
        ui.removeCallbacks(watch);
        if (then != null) ui.post(watch);
    }

    /** 知らせが届かなかった時のために、ときどき確かめる。 */
    private final Runnable watch = new Runnable() {
        @Override
        public void run() {
            ui.removeCallbacks(this);
            follow();
            if (grown != null) ui.postDelayed(this, 200);
        }
    };

    private void follow() {
        if (grown == null) return;
        Rect r = pip();
        boolean large = r != null && large(r);
        if (r != null && !large) small = true;
        if (!small || r != null && !large || r == null && !full()) return;
        small = false;
        Log.i("Otojimaku", "小窓から全画面へ");
        ui.post(grown);
    }

    private Rect screen() {
        android.graphics.Point size = new android.graphics.Point();
        wm.getDefaultDisplay().getRealSize(size);
        return new Rect(0, 0, size.x, size.y);
    }

    /** 小窓になる途中や、全画面へ広がる途中の、大きな小窓か。 */
    private boolean large(Rect r) {
        Rect s = screen();
        return (long) r.width() * r.height() > (long) s.width() * s.height() / 2;
    }

    /** 小窓が端へ隠してあるか。@return -1 左、1 右、0 隠していない */
    int stashed() {
        Rect r = pip(), s = screen();
        Log.i("Otojimaku", "小窓の場所 " + r);
        if (r == null || !r.intersect(s) || r.width() >= r.height()) return 0; // 見えている部分が縦長なら、端に隠れている
        return r.right >= s.right - 2 ? 1 : r.left <= 2 ? -1 : 0;
    }

    /** 小窓が落ち着いたら、前と同じ端へ隠し直す。利用者が指で寄せるのと同じ動き。 */
    void stash(int side) {
        if (side == 0) return;
        final long from = SystemClock.elapsedRealtime();
        final Rect last = new Rect();
        final long[] calm = {from};
        ui.postDelayed(new Runnable() {
            @Override
            public void run() {
                long t = SystemClock.elapsedRealtime();
                Rect r = pip();
                if (r == null || !r.equals(last) || large(r)) calm[0] = t;
                last.set(r == null ? new Rect() : r);
                if (t - from > 12000) return;
                if (t - calm[0] < 900) {
                    ui.postDelayed(this, 100);
                    return;
                }
                Path p = new Path();
                p.moveTo(side > 0 ? r.left + r.width() / 8f : r.right - r.width() / 8f, r.centerY()); // 半分より多く外へ出すと、端に隠れる
                p.lineTo(side > 0 ? screen().right - 3 : 3, r.centerY());
                dispatchGesture(new GestureDescription.Builder().addStroke(new GestureDescription.StrokeDescription(p, 0, 700)).build(), null, null);
                ui.postDelayed(() -> Log.i("Otojimaku", "小窓を端へ隠し直した " + stashed()), 2500);
            }
        }, 100);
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
                if (still(700) && t > least || t > least + 5000) open();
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
            openLater(1800);
        });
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

    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
