package jp.otojimaku.app;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.StatFs;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import jp.otojimaku.core.Band;
import jp.otojimaku.core.Reserve;

/**
 * 操作する画面。「見る」を最初に置き、準備・見た目・設定は1段下に分ける。
 * 動画アプリへは自動で移らない。利用者が、自分で開く。
 */
public final class MainActivity extends Activity {
    private static final int HOME = 0;
    private static final int CHECK = 1;
    private static final int OTHER = 2;
    private static final int LOOK = 3;
    private static final int TUNE = 4;
    private static final int LINE = 5;
    private static final String[] TITLES = {"おとじまく", "準備と確認", "ほかの見方", "字幕の見た目", "設定", "字幕づくりの予約"};

    private static final int ASK_MIC = 1;
    private static final int PROBE = 2;
    private static final int DIRECT = 3;
    private static final int PREPARE = 4;
    private static final int WATCH = 5;
    private static final int RESUME = 6;
    private static final int ASK_NOTE = 7;
    /** 音の受け取りが切れた後、続けるために開かれた */
    static final String AGAIN = "again";
    /** 予約の画面を開く */
    static final String RESERVED = "reserved";
    /** 「次の話へ自動で進める」の許可の案内を開く。 */
    static final String PERMIT = "permit";
    private static final String UNEXT = "jp.unext.mediaplayer";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Settings settings;
    private Ui parts;
    private Permit permit;
    private int page;
    private int shownMode = -1;
    private LinearLayout list;
    private Overlay.Line[] sample;
    private FrameLayout stage;
    /** 0.7秒ごとに、表示を今の状態に合わせる */
    private final List<Runnable> live = new ArrayList<>();
    private String keptFile;
    private int pendingMode;
    private boolean pendingSpeech;
    private String speedText = "";

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (page == HOME && shownMode != state()) show(HOME, null);
            for (Runnable r : live) r.run();
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        parts = new Ui(this);
        permit = new Permit(this, b);
        show(b == null ? HOME : b.getInt("page"), null);
        if (b == null) again(getIntent());
    }

    @Override
    protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        again(i);
    }

    /** ほかの画面や、動画アプリの「共有」から開かれた時。 */
    private void again(Intent i) {
        if (Intent.ACTION_SEND.equals(i.getAction())) {
            i.setAction(Intent.ACTION_MAIN); // 画面を作り直した時に、2回足さない
            CharSequence text = i.getCharSequenceExtra(Intent.EXTRA_TEXT);
            show(LINE, null);
            reserve(text == null ? "" : text.toString(), i.getStringExtra(Intent.EXTRA_SUBJECT));
            return;
        }
        if (i.getBooleanExtra(RESERVED, false)) {
            i.removeExtra(RESERVED);
            show(LINE, null);
        }
        if (i.getBooleanExtra(PERMIT, false)) {
            i.removeExtra(PERMIT);
            show(CHECK, null);
            guard();
        }
        if (!i.getBooleanExtra(AGAIN, false) || !CaptionService.cut) return;
        i.removeExtra(AGAIN);
        ask(RESUME);
    }

    @Override
    protected void onSaveInstanceState(Bundle b) {
        super.onSaveInstanceState(b);
        permit.save(b);
        b.putInt("page", page);
    }

    @Override
    protected void onResume() {
        super.onResume();
        show(page, null); // 残した字幕の数や、許可の状態が変わっていることがある
        ui.post(refresh);
        CaptionService.inside = true;
        permit.back();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        CaptionService.inside = false;
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (page == HOME) super.onBackPressed();
        else show(HOME, TITLES[page]);
    }

    /** 最初の画面に出すものが変わる状態。 */
    private static int state() {
        return CaptionService.mode + (CaptionService.cut ? 100 : 0) + (making() ? 200 : 0);
    }

    /** 字幕を作っている途中か。別の見方を始めると、作りかけが消えてしまう */
    private static boolean making() {
        return CaptionService.mode == CaptionService.PREPARE && CaptionService.phase == 1;
    }

    // ---- 画面の組み立て ----

    /** @param focus 最初に選んでおく項目の名前。nullなら、今選んでいる項目か先頭 */
    private void show(int to, String focus) {
        boolean same = page == to && list != null;
        if (focus == null && same && getCurrentFocus() instanceof Ui.Row) focus = ((Ui.Row) getCurrentFocus()).title.getText().toString();
        page = to;
        live.clear();
        sample = null;
        shownMode = state();

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (to != HOME) {
            TextView back = parts.text(null, "‹", 30, Ui.AMBER, true);
            back.setGravity(Gravity.CENTER);
            back.setMinWidth(parts.dp(48));
            back.setMinHeight(parts.dp(48));
            back.setContentDescription("戻る");
            back.setOnClickListener(v -> onBackPressed());
            top.addView(back);
        }
        TextView name = parts.text(null, TITLES[to], to == HOME ? 24 : 21, Color.WHITE, true);
        top.addView(name, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1));
        if (to == HOME) top.addView(parts.text(null, "版 " + version(), 12.5f, Ui.SUB, false));

        LinearLayout root = new LinearLayout(this);
        root.setBackgroundColor(Ui.GROUND);
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        list = parts.column();
        scroll.addView(list);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setFitsSystemWindows(true);
        top.setPadding(parts.dp(to == HOME ? 20 : 8), parts.dp(12), parts.dp(20), 0);
        root.addView(top);
        if (to == LOOK) { // 見本は、下の項目を動かしても見えるように、上に固定する
            FrameLayout box = new FrameLayout(this);
            box.setPadding(parts.dp(20), parts.dp(10), parts.dp(20), 0);
            box.addView(scene());
            root.addView(box);
        }
        scroll.setPadding(parts.dp(20), parts.dp(4), parts.dp(20), parts.dp(32));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1));

        if (to == HOME) home();
        else if (to == CHECK) check();
        else if (to == OTHER) other();
        else if (to == LOOK) look();
        else if (to == LINE) line();
        else tune();
        setContentView(root);

        for (View v : list.getFocusables(View.FOCUS_DOWN)) {
            if (focus != null && v instanceof Ui.Row && ((Ui.Row) v).title.getText().toString().equals(focus)) v.requestFocus();
        }
        for (Runnable r : live) r.run();
    }

    private Ui.Row row(String name, String sub, boolean main, Runnable action) {
        return parts.row(list, name, main, action).sub(sub);
    }

    private void home() {
        if (CaptionService.mode != 0) running();
        boolean todo = unfinished() > 0 && !settings.flag("later"), busy = CaptionService.mode != 0;
        if (todo) row("準備と確認", "あと" + unfinished() + "つ。はじめに1回だけ、3分ほどです", !busy, () -> show(CHECK, null));
        int kept = making() ? 0 : new Shelf(this).list().size();
        if (kept > 0) row("残した字幕で見る", kept + "作品。待たずに見られます", !todo && !busy, this::shelf);
        if (!making()) row("先に字幕化して見る", "おすすめ。映像にぴったり合います。はじめに、作品の長さの半分ほど待ちます", !todo && !busy && kept == 0, () -> begin(false));
        if (!making()) row("すぐ見る", "待たずに始まります。字幕は1〜2秒遅れます", false, () -> direct(DIRECT, true));
        if (CaptionService.mode == 0) tidy();
        if (CaptionService.mode != CaptionService.PREPARE) row("予約して続けて作る", "最大3件。連続ドラマも、別々の映画も、順に作ります", false, () -> show(LINE, null)).value(brief(settings.reserve()));
        if (!making()) row("ほかの見方", "マイクで聞く", false, () -> show(OTHER, null));
        row("字幕の見た目", "文字の大きさ・帯の色と透過・場所", false, () -> show(LOOK, null))
                .value(Settings.SIZES[settings.size()] + "・" + Band.NAMES[settings.bandColor()] + settings.bandClear() + "%");
        row("設定", "タイミング・残し方・再生速度", false, () -> show(TUNE, null));
        if (!todo) row("準備と確認", "許可・音の受け取り・端末の速さ", false, () -> show(CHECK, null));
        TextView note = parts.text(list, "音声と映像は、保存も送信もしません。", 12.5f, Ui.SUB, false);
        note.setPadding(parts.dp(4), parts.dp(14), 0, 0);
    }

    /** 動いている間に、いちばん上に出す。 */
    private void running() {
        int mode = CaptionService.mode;
        LinearLayout card = parts.column();
        card.setBackground(Ui.shape(0xFF172A22, Ui.GOOD, parts.dp(1), parts.dp(12)));
        card.setPadding(parts.dp(16), parts.dp(12), parts.dp(16), parts.dp(12));
        TextView now = parts.text(card, "", 16, Ui.GOOD, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = parts.dp(10);
        list.addView(card, lp);
        live.add(() -> {
            String s = "状態：" + CaptionService.status;
            if (!s.contentEquals(now.getText())) now.setText(s);
        });
        if (CaptionService.cut) {
            row("続ける", "許可の画面で、もう一度「画面全体を共有」を選びます", true, () -> ask(RESUME));
        } else if (mode == CaptionService.PREPARE || mode == CaptionService.WATCH || mode == CaptionService.DIRECT) {
            boolean link = mode == CaptionService.PREPARE && settings.reserve().size() > 0 && settings.reserve().get(0).link();
            TextView next = parts.text(card, mode == CaptionService.PREPARE
                    ? "① 動画アプリを開き、作品を最初から再生します\n② 再生速度を" + Settings.RATES[settings.rate()] + "にして、最初に戻します\n③ 画面が隠れたら、字幕ができるまで待ちます"
                    : mode == CaptionService.WATCH ? "動画アプリを開き、作品を等速（1.0倍）で再生します" : "動画アプリを開いて、再生します", 14, Color.WHITE, false);
            next.setPadding(0, parts.dp(8), 0, 0);
            CharSequence first = next.getText();
            if (mode == CaptionService.PREPARE) live.add(() -> {
                CharSequence s = CaptionService.phase == 0 ? first : CaptionService.phase == 2 ? "動画アプリを開き、作品を最初から、等速（1.0倍）で再生します"
                        : !CaptionService.hint.isEmpty() ? CaptionService.hint : "作っている間は、ほかのアプリを使えます。動画の小窓は閉じないでください";
                if (!android.text.TextUtils.equals(s, next.getText())) next.setText(s);
            });
            if (link && settings.reserve().get(0).state == Reserve.State.MAKE) row("1件目を開く", settings.reserve().label(0), true, () -> openLink(settings.reserve().get(0).url));
            row("動画アプリを開く", "ここから選んでも、ホーム画面から自分で開いても構いません", !link, this::openVideo);
        }
        if (mode == CaptionService.PREPARE) {
            Ui.Row line = row("予約", "次の作品も、続けて作れます。最大3件", false, () -> show(LINE, null));
            live.add(() -> line.value(brief(settings.reserve())));
        }
        if (mode == CaptionService.PREPARE || mode == CaptionService.WATCH) timing(card);
        Ui.Row end = row("停止する", "", false, () -> stopService(new Intent(this, CaptionService.class)));
        live.add(() -> end.sub(CaptionService.mode == CaptionService.PREPARE && CaptionService.finished > 1 || making() && CaptionService.finished > 0
                ? "終わります。できた" + CaptionService.finished + "件の字幕は残ります" : "字幕を消して終わります"));
    }

    private void timing(ViewGroup parent) {
        parts.stepper(parent, "字幕のタイミング", "− 早く", "＋ 遅く", () -> settings.shift() == 0 ? "自動のまま"
                        : String.format(Locale.JAPAN, "%.1f秒 %s", Math.abs(settings.shift()) / 10.0, settings.shift() > 0 ? "遅く" : "早く"),
                way -> settings.saveShift(settings.shift() + way));
    }

    /** 終わっていない準備の数。 */
    private int unfinished() {
        return (android.provider.Settings.canDrawOverlays(this) ? 0 : 1) + (settings.probe().isEmpty() ? 1 : 0);
    }

    // ---- 準備と確認 ----

    private void check() {
        boolean drawn = android.provider.Settings.canDrawOverlays(this);
        row("1　字幕を動画に重ねる", drawn ? "許可できています。押すと、見本の字幕を約20秒出します" : "まだです。押すと、許可の画面へ案内します", !drawn,
                () -> start(CaptionService.DEMO, false)).value(drawn ? "済み" : "まだ");
        String probe = settings.probe();
        row("2　動画アプリの音と再生位置", probe.isEmpty() ? "まだです。動画を再生しながら、約1分調べます" : brief(probe),
                drawn && probe.isEmpty(), () -> probe(true))
                .value(probe.isEmpty() ? "まだ" : probe.contains("音の受け取り：受け取れる") ? "使える" : probe.contains("再生位置：分かる") ? "位置だけ" : "使えない");
        boolean guarded = PipGuard.allowed(this);
        Ui.Row third = row("3　次の話へ自動で進める（予約を使う時だけ）", guarded ? "許可できています。話が終わると、動画アプリの「次のエピソード」を代わりに押します" : "話が終わったら、動画アプリの「次のエピソード」を代わりに押します",
                false, this::guard).value(guarded ? "済み" : "まだ");
        int[] dead = {0};
        live.add(() -> {
            dead[0] = guarded && PipGuard.now() == null ? dead[0] + 1 : 0;
            if (dead[0] == 6) third.sub("許可が止まっています。押して開いた画面で、一度オフにして、もう一度オンにしてください").value("止まっている");
        });
        Ui.Row speed = row("この端末の速さ", settings.speed().isEmpty() ? "セリフの字幕に足りる速さかを測ります。1分ほどです" : settings.speed(), false, this::measure);
        live.add(() -> {
            if (!speedText.isEmpty()) speed.sub(speedText);
        });
        if (!Trail.read(this).isEmpty()) row("うまく動かない時の記録", "予約の次の話へ進めなかった時などに、写真に撮ってClaudeに送ると、原因を調べられます", false,
                () -> parts.dialog("記録（この端末の中だけ）", about() + "\n\n" + recent(Trail.read(this))));
        TextView me = parts.text(list, about(), 13.5f, Ui.SUB, false);
        me.setPadding(parts.dp(4), parts.dp(16), 0, 0);
        if (unfinished() > 0 && !settings.flag("later")) {
            row("この案内を最初の画面から消す", "あとで「準備と確認」から続けられます", false, () -> {
                settings.set("later");
                show(HOME, null);
            });
        }
    }

    private void guard() {
        permit.guard(() -> {
            show(page, null);
            parts.dialog("次の話へ進められるようになりました", CaptionService.hint.isEmpty() ? "予約して続けて作る時に、話が終わると、次の話を代わりに始めます。" : "動画アプリに戻り、丸いボタン→「次の話へ進める」を押すと、続きを作ります。");
        });
    }

    /** 新しいものから20行。1枚の写真に収まるように。 */
    private static String recent(String all) {
        String[] l = all.trim().split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = l.length - 1; i >= Math.max(0, l.length - 20); i--) b.append(l[i]).append('\n');
        return b.toString();
    }

    private static String brief(String probe) {
        StringBuilder b = new StringBuilder();
        for (String l : probe.split("\n")) {
            if (l.startsWith("音の受け取り") || l.startsWith("再生位置")) b.append(b.length() > 0 ? "\n" : "").append(l.replace("音の受け取り", "音"));
        }
        return b.toString();
    }

    /** この端末のこと。写真に撮って送れば、機種に合わせて直せる。 */
    private String about() {
        ActivityManager.MemoryInfo m = new ActivityManager.MemoryInfo();
        getSystemService(ActivityManager.class).getMemoryInfo(m);
        double free = new StatFs(Environment.getDataDirectory().getPath()).getAvailableBytes() / 1e9;
        return String.format(Locale.JAPAN, "この端末：%s %s　Android %s\nメモリ %.1fGB　空き容量 %.1fGB　アプリの版 %s",
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, m.totalMem / 1073741824.0, free, version());
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "不明";
        }
    }

    // ---- ほかの見方 ----

    private void other() {
        TextView need = parts.text(list, "動画の音をスピーカーから出し、このスマホのマイクで聞き取ります。TVやパソコンで流れている動画にも使えます。字幕は、このスマホの画面に1〜2秒遅れて出ます。\n\n補聴器だけに音を出していると、字幕は出ません。", 13.5f, Ui.SUB, false);
        need.setPadding(parts.dp(4), parts.dp(8), 0, 0);
        row("マイクで聞く：セリフと効果音", "字幕のない動画に", false, () -> start(CaptionService.HERE, true));
        row("マイクで聞く：効果音だけ", "公式の字幕がある動画に、効果音を足します", false, () -> start(CaptionService.HERE, false));
        TextView mic = parts.text(list, "", 13.5f, Ui.SUB, false);
        mic.setPadding(parts.dp(4), parts.dp(10), 0, 0);
        live.add(() -> {
            String s = "使うマイク： " + Mics.describe(this);
            if (!s.contentEquals(mic.getText())) mic.setText(s);
        });
    }

    // ---- 見た目 ----

    /** 見本。動画の明るい所と暗い所の両方で、読みやすさが分かるようにする。 */
    private View scene() {
        stage = new FrameLayout(this);
        stage.setBackground(new GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{Color.rgb(214, 236, 247), Color.rgb(120, 150, 150), Color.rgb(16, 20, 32)}));
        stage.setMinimumHeight(parts.dp(190));
        sample = new Overlay.Line[3];
        paintScene();
        return stage;
    }

    private void paintScene() {
        if (stage == null) return;
        stage.removeAllViews();
        Band b = settings.band();
        int sp = Math.round(Settings.SIZE_SP[settings.size()] * 0.68f);
        LinearLayout top = parts.column(), bottom = parts.column();
        int side = settings.place() == 0 ? Gravity.START : settings.place() == 1 ? Gravity.END : Gravity.CENTER_HORIZONTAL;
        bottom.setGravity(Gravity.CENTER_HORIZONTAL);
        CharSequence[] words = {Overlay.sound(b, "車", false, "ぶろろろ", 1f, ""), Overlay.speech(b, 0, "A", "雨が降ってきたね"), Overlay.speech(b, 1, "B", "急いで帰ろう")};
        for (int i = 0; i < sample.length; i++) {
            sample[i] = new Overlay.Line(this, sp, 1f);
            sample[i].setSingleLine(true);
            sample[i].band(b);
            sample[i].setText(words[i]);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.topMargin = parts.dp(4);
            (i == 0 ? top : bottom).addView(sample[i], lp);
        }
        FrameLayout.LayoutParams a = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP | side);
        a.setMargins(parts.dp(10), parts.dp(8), parts.dp(10), 0);
        stage.addView(top, a);
        FrameLayout.LayoutParams c = new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        c.setMargins(parts.dp(10), 0, parts.dp(10), parts.dp(10));
        stage.addView(bottom, c);
    }

    private void look() {
        int least = 20; // 動画アプリのタッチ操作を残すため、少し透ける
        parts.chips(list, "文字の大きさ", Settings.SIZES, null, settings::size, n -> pick("size", n));
        parts.chips(list, "帯の色", Band.NAMES, Band.fills(), settings::bandColor, n -> {
            settings.saveBand(n, settings.bandClear());
            paintScene();
        });
        parts.stepper(list, "帯の透過（20%から）", "− 濃く", "＋ 薄く",
                () -> Math.max(least, settings.bandClear()) + "%", way -> {
                    settings.saveBand(settings.bandColor(), Math.max(least, Math.min(100, Math.max(least, settings.bandClear()) + way * Band.STEP)));
                    paintScene();
                });
        parts.chips(list, "効果音の場所", Settings.PLACES, null, settings::place, n -> pick("place", n));
        parts.chips(list, "効果音の量（次に始めた時から）", Settings.SENSES, null, settings::sense, n -> pick("sense", n));
    }

    private void pick(String key, int n) {
        settings.save(key, n);
        paintScene();
    }

    // ---- 設定 ----

    @Override
    public void onUserInteraction() {
        CaptionService.touched = android.os.SystemClock.elapsedRealtime();
    }

    private void tune() {
        timing(list);
        parts.chips(list, "作った字幕", new String[]{"見終わったら消す", "この端末に残す"}, null, settings::keepChoice, n -> {
            settings.save("keep", n);
            if (n == 1) parts.dialog("次に作る字幕から残します", "残すのは、字幕の文字と時刻、映像に合わせるための音量の記録だけです。音声と映像は残しません。\n\n"
                    + "動画サービスを契約している本人が、自分で見る時だけに使ってください。人には渡さないでください。");
        });
        parts.chips(list, "小窓の間に話が終わった時（予約）", new String[]{"自動で次へ進める", "押すまで待つ"}, null, settings::carry, n -> settings.save("carry", n));
        parts.chips(list, "先に字幕化する時の再生速度", Settings.RATES, null, settings::rate, n -> settings.save("rate", n));
    }

    // ---- 予約 ----

    private static String brief(Reserve r) {
        int done = 0;
        for (int i = 0; i < r.size(); i++) if (r.get(i).state == Reserve.State.DONE) done++;
        return r.size() == 0 || r.size() == 1 && !r.get(0).link() ? "" : done > 0 ? done + "/" + r.size() + "件 完了" : r.size() + "件";
    }

    /** 動いていない時に、前の続きや作り終えたものを片付ける。 */
    private void tidy() {
        Reserve r = settings.reserve();
        String before = r.save();
        r.tidy();
        if (!r.save().equals(before)) settings.saveReserve(r);
    }

    private void line() {
        boolean making = CaptionService.mode == CaptionService.PREPARE;
        if (!making) tidy();
        Reserve r = settings.reserve();
        TextView head = parts.text(list, "上から順に作ります。できた字幕は、見るまでこの端末に残します（文字と時刻だけ）。", 14, Ui.SUB, false);
        head.setPadding(parts.dp(4), parts.dp(8), 0, 0);
        parts.chips(list, "続けて作る件数", new String[]{"1件", "2件", "3件"}, null, () -> settings.reserve().size() - 1, n -> {
            Reserve now = settings.reserve();
            now.count(n + 1);
            settings.saveReserve(now);
            ui.post(() -> show(LINE, null));
        });
        for (int i = 0; i < r.size(); i++) {
            int n = i;
            Ui.Row one = row((i + 1) + "件目", r.label(i), false, () -> place(n));
            live.add(() -> {
                Reserve now = settings.reserve();
                if (n >= now.size()) return;
                Reserve.Item it = now.get(n);
                one.sub(now.label(n)).value(it.state == Reserve.State.DONE ? "できました" : it.state == Reserve.State.MAKE ? "作成中" : it.link() ? "リンク" : n == 0 ? "" : "自動で続く");
            });
        }
        if (serial(r) && !PipGuard.allowed(this)) row("次の話へ自動で進める許可をする", "今のままだと、話が終わるたびに、自分で「次のエピソード」を押すことになります", false, this::guard).value("まだ");
        if (!making && CaptionService.mode == 0) row("この順に作り始める", r.size() < 2 ? "1件だけ作ります" : r.size() + "件を続けて作ります", true, () -> begin(true));
        parts.head(list, "連続ドラマ");
        parts.text(list, "件数を選ぶだけです。話が終わると、動画アプリの「次のエピソード」を代わりに押して、続けて作ります（「準備と確認」の「3」の許可が要ります）。U-NEXTの「再生終了後に次話を再生」は、オフのままで大丈夫です。", 14, Color.WHITE, false);
        parts.head(list, "別々の作品");
        parts.text(list, "動画アプリやブラウザーで作品のページを開き、「共有」→「おとじまく」を選ぶと、ここに入ります。", 14, Color.WHITE, false);
        row("コピーしたリンクを足す", "作品のページのリンクをコピーしてから押します", false, () -> {
            android.content.ClipData c = getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
            CharSequence text = c == null || c.getItemCount() == 0 ? null : c.getItemAt(0).coerceToText(this);
            reserve(text == null ? "" : text.toString(), null);
        });
    }

    /** 予約の1つを押した時。 */
    private void place(int n) {
        Reserve r = settings.reserve();
        if (n >= r.size() || r.get(n).state != Reserve.State.WAIT) return;
        new AlertDialog.Builder(this).setTitle((n + 1) + "件目").setMessage(r.label(n))
                .setPositiveButton("予約から外す", (d, w) -> {
                    Reserve now = settings.reserve();
                    now.remove(n);
                    settings.saveReserve(now);
                    show(LINE, null);
                })
                .setNegativeButton("閉じる", null).show();
    }

    /** 届いた文字の中のリンクを、予約に足す。 */
    private void reserve(String text, String subject) {
        Reserve.Item it = Reserve.parse(text);
        if (it == null) {
            parts.dialog("作品のリンクが見つかりません", "作品のページを開いて、「共有」から「おとじまく」を選ぶか、リンクをコピーしてください。");
            return;
        }
        if (it.title.isEmpty() && subject != null) it = Reserve.parse(subject + " " + it.url);
        if (CaptionService.mode == 0) tidy();
        Reserve r = settings.reserve();
        int n = r.add(it);
        if (n < 0) {
            parts.dialog("予約は3件までです", "1つ外してから、もう一度足してください。");
            return;
        }
        settings.saveReserve(r);
        show(LINE, null);
        Toast.makeText(this, (n + 1) + "件目に入れました", Toast.LENGTH_SHORT).show();
    }

    /** 予約の順に作り始める。@param all falseなら、予約があるかを確かめてから */
    private void begin(boolean all) {
        int n = settings.reserve().size();
        if (all && serial(settings.reserve()) && !PipGuard.allowed(this)) {
            new AlertDialog.Builder(this).setTitle("次の話へ自動で進める許可が、まだです")
                    .setMessage("話が終わった時に、動画アプリの「次のエピソード」を代わりに押すための許可です。なくても作れますが、話が終わるたびに、自分で押すことになります。")
                    .setPositiveButton("許可する", (d, w) -> guard())
                    .setNegativeButton("許可なしで作り始める", (d, w) -> direct(PREPARE, true)).show();
            return;
        }
        if (all || n < 2 && !(n == 1 && settings.reserve().get(0).link())) {
            direct(PREPARE, true);
            return;
        }
        new AlertDialog.Builder(this).setTitle("予約が" + n + "件あります")
                .setMessage("予約の順に続けて作りますか。")
                .setPositiveButton("予約の順に作る", (d, w) -> begin(true))
                .setNegativeButton("予約を消して、1件だけ作る", (d, w) -> {
                    settings.saveReserve(new Reserve());
                    direct(PREPARE, true);
                }).show();
    }

    /** 「次のエピソード」で続ける話があるか。 */
    private static boolean serial(Reserve r) {
        for (int i = 1; i < r.size(); i++) if (!r.get(i).link() && r.get(i).state == Reserve.State.WAIT) return true;
        return false;
    }

    private void openLink(String url) {
        android.net.Uri page = android.net.Uri.parse(url);
        Intent i = new Intent(Intent.ACTION_VIEW, page);
        try {
            if ("video.unext.jp".equals(page.getHost())) { // ブラウザーではなく、アプリで開く
                try {
                    startActivity(new Intent(i).setPackage(UNEXT));
                    return;
                } catch (ActivityNotFoundException ignored) {
                    // アプリが入っていない
                }
            }
            startActivity(i);
        } catch (ActivityNotFoundException e) {
            parts.dialog("リンクを開けません", "動画アプリで作品を開いて、再生してください。");
        }
    }

    /** 動画アプリを、利用者が選んで開く。自動では開かない。 */
    private void openVideo() {
        PackageManager m = getPackageManager();
        List<ResolveInfo> all = m.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0);
        all.removeIf(r -> r.activityInfo.packageName.equals(getPackageName()));
        // 前に選んだアプリ、動画のアプリ、そのほかの順に並べる
        String last = settings.lastVideo();
        java.util.function.ToIntFunction<ResolveInfo> order = r -> r.activityInfo.packageName.equals(last) ? 0
                : r.activityInfo.packageName.equals(UNEXT) ? 1
                : r.activityInfo.applicationInfo.category == ApplicationInfo.CATEGORY_VIDEO ? 2 : 3;
        all.sort((x, y) -> order.applyAsInt(x) != order.applyAsInt(y) ? order.applyAsInt(x) - order.applyAsInt(y)
                : x.loadLabel(m).toString().compareToIgnoreCase(y.loadLabel(m).toString()));
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).loadLabel(m).toString();
        new AlertDialog.Builder(this).setTitle("どのアプリで見ますか").setItems(names, (d, n) -> {
            String pkg = all.get(n).activityInfo.packageName;
            settings.saveLastVideo(pkg);
            Intent i = m.getLaunchIntentForPackage(pkg);
            if (i != null) startActivity(i);
        }).setNegativeButton("閉じる", null).show();
    }

    /** 始めた後に、次にすることを伝える。 */
    private void next(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton("動画アプリを開く", (d, w) -> openVideo())
                .setNegativeButton("自分で開く", null).show();
    }

    // ---- 始める ----

    /** 残した字幕の一覧。選んで見るか、消す。 */
    private void shelf() {
        List<Shelf.Item> all = new Shelf(this).list();
        if (all.isEmpty()) return;
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).label() + (settings.once(all.get(i).file.getName()) ? "・見終わったら消えます" : "");
        new AlertDialog.Builder(this)
                .setTitle("見る作品を選んでください")
                .setItems(names, (d, n) -> new AlertDialog.Builder(this)
                        .setTitle("残した字幕")
                        .setMessage(names[n])
                        .setPositiveButton("見る", (d2, w) -> {
                            keptFile = all.get(n).file.getName();
                            direct(WATCH, false);
                        })
                        .setNegativeButton("消す", (d2, w) -> {
                            all.get(n).file.delete();
                            show(HOME, null);
                        })
                        .setNeutralButton("閉じる", null)
                        .show())
                .setNeutralButton("すべて消す", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("残した字幕をすべて消しますか")
                        .setMessage(all.size() + "作品分を消します。元には戻せません。")
                        .setPositiveButton("消す", (d2, w2) -> {
                            new Shelf(this).clear();
                            show(HOME, null);
                        })
                        .setNegativeButton("やめる", null)
                        .show())
                .setNegativeButton("閉じる", null)
                .show();
    }

    /** セリフの認識に、処理の速さが足りるかを測る。 */
    private void measure() {
        if (!speedText.isEmpty() && speedText.startsWith("測っています")) return;
        speedText = "測っています…（1分ほどかかることがあります）";
        for (Runnable r : live) r.run();
        new Thread(() -> {
            String result;
            try (SpeechCore core = new SpeechCore(getApplicationContext())) {
                double r = core.measure();
                result = String.format(Locale.JAPAN, "%s 10秒のセリフを約%.1f秒で処理。%s", r < 0.2 ? "○" : r < 0.5 ? "△" : "×", r * 10,
                        r < 0.2 ? "快適に使えます" : r < 0.5 ? "使えますが、待つことがあります" : "この端末だけでは遅れます。Macかスマホを使ってください");
            } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
                result = "× この端末では、セリフの認識を動かせません";
                Log.w("Otojimaku", "性能テスト", e);
            }
            final String text = result;
            Log.i("Otojimaku", "性能テスト: " + text);
            settings.saveSpeed(text);
            ui.post(() -> speedText = text);
        }, "Measure").start();
    }

    /** 動画アプリの音と再生位置を、マイクを使わずに受け取れるかを調べる。 */
    private void probe(boolean askAccess) {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            permit.overlay(() -> probe(askAccess));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PROBE);
            return;
        }
        if (askAccess && !ProbeService.allowed(this)) {
            permit.listener("「通知へのアクセス」を許可してください", "動画の再生位置を知るために使います。通知の中身は読みません。",
                    "許可せずに調べる", () -> probe(true), () -> probe(false));
            return;
        }
        ask(PROBE);
    }

    /** 動画アプリの音を直接受け取って字幕にする。 */
    private void direct(int request, boolean askAccess) {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            permit.overlay(() -> direct(request, askAccess));
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, request);
            return;
        }
        if (Build.VERSION.SDK_INT >= 33 && !settings.flag("askedNote") // 字幕ができた時に知らせるため。断られても使える
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            settings.set("askedNote");
            pendingMode = request;
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, ASK_NOTE);
            return;
        }
        if (request == PREPARE && askAccess && !ProbeService.allowed(this)) {
            permit.listener("「通知へのアクセス」を許可すると、自動になります",
                    "動画の再生速度と位置を自動で読み取り、終わったら最初に戻します。通知の中身は読みません。\n\n"
                            + "許可しない時は、先に動画アプリで再生速度を " + Settings.RATES[settings.rate()] + " にして、最初の場面で一時停止しておいてください。",
                    "許可せずに進める", () -> direct(request, true), () -> direct(request, false));
            return;
        }
        ask(request);
    }

    /** 音を受け取る許可（画面の共有）を求める。 */
    private void ask(int request) {
        MediaProjectionManager m = getSystemService(MediaProjectionManager.class);
        try {
            // 「1つのアプリ」を選ぶと、ほかのアプリの音を受け取れないことがあるので、画面全体に固定する
            startActivityForResult(Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(
                    MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent(), request);
        } catch (ActivityNotFoundException e) {
            if (request == PROBE) settings.saveProbe("音の受け取り：受け取れない（この機種には許可の画面がない）");
            parts.dialog("この機種では使えません", "音を受け取るための許可の画面が、この機種にはありません。パソコンから次のコマンドを実行すると使えることがあります。\n"
                    + "adb shell appops set jp.otojimaku.app PROJECT_MEDIA allow");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != DIRECT && request != PREPARE && request != WATCH && request != PROBE && request != RESUME) return;
        if (result != RESULT_OK || data == null) {
            parts.dialog("許可されませんでした", "動画の音を受け取るには、画面の共有（録画・キャスト）の許可が必要です。使うのは音だけで、映像も音も保存しません。");
            return;
        }
        if (request == PROBE) {
            startForegroundService(new Intent(this, ProbeService.class).putExtra(ProbeService.CODE, result).putExtra(ProbeService.DATA, data));
            next("調べ始めました（約1分）", "動画アプリを開いて、セリフのある場面を再生してください。結果は画面の上に出ます。");
        } else {
            startForegroundService(new Intent(this, CaptionService.class)
                    .putExtra(CaptionService.MODE, request == RESUME ? CaptionService.RESUME : request == DIRECT ? CaptionService.DIRECT
                            : request == PREPARE ? CaptionService.PREPARE : CaptionService.WATCH)
                    .putExtra(CaptionService.FILE, keptFile)
                    .putExtra(CaptionService.SPEECH, true)
                    .putExtra(CaptionService.CODE, result).putExtra(CaptionService.DATA, data));
        }
        if (request != PROBE) ui.postDelayed(() -> show(HOME, null), 400); // 次にすることと、停止ボタンを見せる
    }

    private void start(int mode, boolean speech) {
        if (!android.provider.Settings.canDrawOverlays(this)) {
            permit.overlay(() -> start(mode, speech));
            return;
        }
        boolean mic = mode == CaptionService.HERE;
        if (mic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingMode = mode;
            pendingSpeech = speech;
            List<String> ask = new ArrayList<>();
            ask.add(Manifest.permission.RECORD_AUDIO);
            if (Build.VERSION.SDK_INT >= 33) ask.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(ask.toArray(new String[0]), ASK_MIC);
            return;
        }
        startForegroundService(new Intent(this, CaptionService.class)
                .putExtra(CaptionService.MODE, mode).putExtra(CaptionService.SPEECH, speech));
        if (mode == CaptionService.DEMO) Toast.makeText(this, "見本の字幕を約20秒出します。ほかのアプリの上にも出ます", Toast.LENGTH_LONG).show();
        else ui.postDelayed(() -> show(HOME, null), 300); // 状態と、停止ボタンを見せる
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (code == ASK_NOTE) {
            direct(pendingMode, pendingMode != WATCH);
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (code == PROBE) probe(true);
            else if (code == DIRECT || code == PREPARE || code == WATCH) direct(code, code != WATCH);
            else start(pendingMode, pendingSpeech);
        } else {
            parts.dialog("マイクの許可が必要です", "Androidの決まりで、動画の音を受け取る時にも「マイク」の許可を使います。\n\n端末の設定 → アプリ → おとじまく → 権限 で、マイクを許可してください。");
        }
    }
}
