package jp.otojimaku.app;

import android.Manifest;
import android.app.Activity;
import android.app.ActivityManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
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
import android.text.InputType;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import jp.otojimaku.core.Band;

/**
 * 操作する画面。「見る」を最初に置き、準備・見た目・設定は1段下に分ける。
 * この端末で使えない方法は出さない。リモコンの上下左右と決定だけでも、指でも使える。
 */
public final class MainActivity extends Activity {
    private static final int HOME = 0;
    private static final int CHECK = 1;
    private static final int OTHER = 2;
    private static final int LOOK = 3;
    private static final int TUNE = 4;
    private static final int SOUND = 5;
    private static final String[] TITLES = {"おとじまく", "準備と確認", "ほかの見方", "字幕の見た目", "設定", "補聴器とスピーカー"};

    private static final int ASK_MIC = 1;
    private static final int PROBE = 2;
    private static final int DIRECT = 3;
    private static final int PREPARE = 4;
    private static final int WATCH = 5;
    /** 動画アプリの音を直接受け取れるか（Android 10から） */
    private static final boolean CAPTURE = Build.VERSION.SDK_INT >= 29;
    private static final boolean FULL = SpeechCore.AVAILABLE;
    private static final String UNEXT = "jp.unext.mediaplayer";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Settings settings;
    private Ui parts;
    private Permit permit;
    private SoundCheck sound;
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
    private Boolean soundBoth;  // 鳴らした方法。まだならnull
    private String speedText = "";

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            if (page == HOME && shownMode != CaptionService.mode) show(HOME, null);
            for (Runnable r : live) r.run();
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        parts = new Ui(this);
        permit = new Permit(this, !parts.tv, b);
        sound = new SoundCheck(this);
        show(b == null ? HOME : b.getInt("page"), null);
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
        permit.back();
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        sound.stop();
        super.onPause();
    }

    @Override
    public void onBackPressed() {
        if (page == HOME) super.onBackPressed();
        else if (page == SOUND) show(CHECK, "補聴器とスピーカー");
        else show(HOME, TITLES[page]);
    }

    // ---- 画面の組み立て ----

    /** @param focus 最初に選んでおく項目の名前。nullなら、今選んでいる項目か先頭 */
    private void show(int to, String focus) {
        boolean same = page == to && list != null;
        if (focus == null && same && getCurrentFocus() instanceof Ui.Row) focus = ((Ui.Row) getCurrentFocus()).title.getText().toString();
        if (!same) sound.stop();
        page = to;
        live.clear();
        sample = null;
        shownMode = CaptionService.mode;

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        if (to != HOME && !parts.tv) {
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
        if (parts.tv) {
            list.addView(top);
            // 左に項目、右に選んでいる項目の説明（または見本）
            scroll.setPadding(parts.dp(48), parts.dp(24), parts.dp(16), parts.dp(24));
            root.addView(scroll, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1.1f));
            LinearLayout side = parts.column();
            side.setGravity(Gravity.CENTER_VERTICAL);
            side.setPadding(parts.dp(24), parts.dp(24), parts.dp(48), parts.dp(24));
            root.addView(side, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1));
            if (to == LOOK) side.addView(scene());
            TextView hint = parts.text(side, "", 17, 0xFFE4E9F2, false);
            hint.setLineSpacing(0, 1.35f);
            hint.setPadding(0, parts.dp(16), 0, 0);
            parts.hint = hint::setText;
        } else {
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
        }

        if (to == HOME) home();
        else if (to == CHECK) check();
        else if (to == OTHER) other();
        else if (to == LOOK) look();
        else if (to == TUNE) tune();
        else soundPage();
        setContentView(root);

        View first = null, wanted = null;
        List<View> able = list.getFocusables(View.FOCUS_DOWN);
        for (View v : able) {
            if (!(v instanceof Ui.Row) && to != LOOK && to != TUNE) continue;
            if (first == null) first = v;
            if (focus != null && v instanceof Ui.Row && ((Ui.Row) v).title.getText().toString().equals(focus)) wanted = v;
        }
        if (wanted != null) wanted.requestFocus();
        else if (first != null && parts.tv) first.requestFocus();
        for (Runnable r : live) r.run();
    }

    private Ui.Row row(String name, String sub, boolean main, Runnable action) {
        return parts.row(list, name, main, action).sub(sub);
    }

    private void home() {
        if (CaptionService.mode != 0) running();
        boolean todo = unfinished() > 0 && !settings.flag("later");
        if (todo) {
            row("準備と確認", "あと" + unfinished() + "つ。はじめに1回だけ、3分ほどです", true, () -> show(CHECK, null))
                    .detail("字幕を動画に重ねる許可と、この端末でできることを確かめます。\n\n終わると、この項目は下へ移ります。");
        }
        if (FULL && CAPTURE) {
            int kept = new Shelf(this).list().size();
            if (kept > 0) {
                row("残した字幕で見る", kept + "作品。待たずに見られます", !todo, this::shelf)
                        .detail("前に作って残した字幕を使います。\n\n作品を選んで、動画アプリで等速で再生するだけです。");
            }
            row("先に字幕化して見る", "おすすめ。映像にぴったり合います。はじめに、作品の長さの半分ほど待ちます", !todo && kept == 0, () -> direct(PREPARE, true))
                    .detail("① このボタンを押し、動画アプリで作品を最初から再生します\n② 再生速度を" + Settings.RATES[settings.rate()]
                            + "にして、終わるまで待ちます\n　 100分の映画で約56分です\n③ 等速に戻して、最初から見ます\n\n補聴器だけに音を出していても使えます。");
            row("すぐ見る", "待たずに始まります。字幕は1〜2秒遅れます", false, () -> direct(DIRECT, true))
                    .detail("動画アプリの音を聞きながら、その場で字幕にします。\n\n補聴器だけに音を出していても使えます。");
        } else if (parts.tv) {
            phoneToTv(!todo);
            macToTv();
        } else if (FULL) {
            micRows(true);
        }
        row("ほかの見方", parts.tv ? CAPTURE && FULL ? "スマホで聞く・マイクで聞く" : "マイクで聞く" : "TVに字幕を送る・マイクで聞く", false, () -> show(OTHER, null))
                .detail("音を直接受け取れない時や、公式の字幕に効果音だけを足したい時に使います。");
        row("字幕の見た目", "文字の大きさ・帯の色と透過・場所", false, () -> show(LOOK, null))
                .value(Settings.SIZES[settings.size()] + "・" + Band.NAMES[settings.bandColor()] + settings.bandClear() + "%")
                .detail("見本を見ながら変えられます。\n\n字幕を出している間に変えると、画面の字幕もすぐに変わります。");
        if (FULL && CAPTURE) {
            row("設定", "タイミング・残し方・開く動画アプリ", false, () -> show(TUNE, null))
                    .detail("字幕が早い・遅い時の調整、作った字幕を残すかどうか、続けて開く動画アプリを決めます。");
        }
        if (!todo) {
            row("準備と確認", "許可・音の受け取り・補聴器とスピーカー", false, () -> show(CHECK, null))
                    .detail("この端末でできることを確かめ直します。\n\n困った時は、この画面を写真に撮って送ると、原因が分かりやすくなります。");
        }
        TextView note = parts.text(list, "音声と映像は、保存も送信もしません。", 12.5f, Ui.SUB, false);
        note.setPadding(parts.dp(4), parts.dp(14), 0, 0);
    }

    /** 動いている間に、いちばん上に出す。 */
    private void running() {
        LinearLayout card = parts.column();
        card.setBackground(Ui.shape(0xFF172A22, Ui.GOOD, parts.dp(1), parts.dp(12)));
        card.setPadding(parts.dp(16), parts.dp(12), parts.dp(16), parts.dp(12));
        TextView now = parts.text(card, "", CaptionService.mode == CaptionService.RECEIVE ? 19 : 16, Ui.GOOD, true);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = parts.dp(10);
        list.addView(card, lp);
        live.add(() -> {
            String s = "状態：" + CaptionService.status.replace("　合言葉", "\n合言葉");
            if (!s.contentEquals(now.getText())) now.setText(s);
        });
        if (CaptionService.mode == CaptionService.PREPARE || CaptionService.mode == CaptionService.WATCH) timing(card);
        row("停止する", "字幕を消して終わります", false, () -> stopService(new Intent(this, CaptionService.class)))
                .detail("字幕の表示と、音の受け取りを止めます。");
    }

    private void timing(ViewGroup parent) {
        parts.stepper(parent, "字幕のタイミング", "− 早く", "＋ 遅く", () -> settings.shift() == 0 ? "自動のまま"
                        : String.format(Locale.JAPAN, "%.1f秒 %s", Math.abs(settings.shift()) / 10.0, settings.shift() > 0 ? "遅く" : "早く"),
                way -> settings.saveShift(settings.shift() + way),
                "「先に字幕化して見る」で、字幕が早い・遅いと感じる時に、0.1秒ずつ合わせます。すぐに変わります。");
    }

    /** 終わっていない準備の数。 */
    private int unfinished() {
        return (android.provider.Settings.canDrawOverlays(this) ? 0 : 1) + (settings.probe().isEmpty() ? 1 : 0);
    }

    // ---- 準備と確認 ----

    private void check() {
        boolean drawn = android.provider.Settings.canDrawOverlays(this);
        row("1　字幕を動画に重ねる", drawn ? "許可できています。押すと、見本の字幕を約20秒出します" : "まだです。押すと、許可の画面へ案内します", !drawn,
                () -> start(CaptionService.DEMO, false)).value(drawn ? "済み" : "まだ")
                .detail("見本の字幕を約20秒出します。その間に動画アプリへ切り替え、動画の上に文字が重なるかを見てください。");
        String probe = settings.probe();
        Ui.Row two = row(CAPTURE ? "2　動画アプリの音と再生位置" : "2　動画アプリの再生位置", probe.isEmpty() ? "まだです。動画を再生しながら、約1分調べます" : brief(probe),
                drawn && probe.isEmpty(), () -> probe(true));
        two.value(probe.isEmpty() ? "まだ" : probe.contains("音の受け取り：受け取れる") ? "使える" : probe.contains("再生位置：分かる") ? "位置だけ" : "使えない")
                .detail((CAPTURE ? "音を直接受け取れるアプリなら、マイクなしで字幕を作れます。\n" : "このTVはAndroid " + Build.VERSION.RELEASE + "なので、音は直接受け取れません（Android 10から）。\n再生位置が分かれば、ほかの機器で作った字幕を、映像に合わせて出せる可能性があります。\n")
                        + "\n押した後に、動画アプリでセリフのある場面を再生してください。" + (probe.isEmpty() ? "" : "\n\n前回の結果\n" + probe));
        Ui.Row three = row("補聴器とスピーカー", settings.soundCheck().isEmpty() ? "両方から同時に音を出せるかを確かめます" : settings.soundCheck(), false, () -> show(SOUND, null));
        three.value(settings.soundCheck().isEmpty() ? "" : settings.soundCheck().substring(0, 1))
                .detail("Bluetoothの補聴器につないだまま、TVのスピーカーからも音が出るかを確かめます。\n\nスマホやマイクで聞く方法では、スピーカーの音が必要です。");
        if (FULL) {
            Ui.Row four = row("この端末の速さ", settings.speed().isEmpty() ? "セリフの字幕に足りる速さかを測ります。1分ほどです" : settings.speed(), false, this::measure);
            four.value("");
            live.add(() -> {
                if (!speedText.isEmpty()) four.sub(speedText);
            });
        }
        TextView me = parts.text(list, about(), 13.5f, Ui.SUB, false);
        me.setPadding(parts.dp(4), parts.dp(16), 0, 0);
        if (unfinished() > 0 && !settings.flag("later")) {
            row("この案内を最初の画面から消す", "あとで「準備と確認」から続けられます", false, () -> {
                settings.set("later");
                show(HOME, null);
            }).detail("準備が終わっていなくても、使える方法は使えます。");
        }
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
        return String.format(Locale.JAPAN, "この端末：%s %s　Android %s\nメモリ %.1fGB　空き容量 %.1fGB　アプリの版 %s%s",
                Build.MANUFACTURER, Build.MODEL, Build.VERSION.RELEASE, m.totalMem / 1073741824.0, free, version(), FULL ? "" : "（軽量版）");
    }

    private String version() {
        try {
            return getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
        } catch (PackageManager.NameNotFoundException e) {
            return "不明";
        }
    }

    /** 補聴器とスピーカーから、同時に音を出せるかを確かめる。 */
    private void soundPage() {
        String detail = "音は「ピッ、ピッ」と6秒鳴ります。補聴器の音量を、ふだんの大きさにしてから押してください。\n\n"
                + "スピーカーの音は、TVやスマホに手を当てると震えで分かります。近くの人に聞いてもらっても構いません。";
        TextView outs = parts.text(list, "", 15, Color.WHITE, false);
        outs.setPadding(parts.dp(4), parts.dp(8), 0, 0);
        live.add(() -> {
            android.media.AudioDeviceInfo aid = sound.aid();
            String s = "補聴器（Bluetooth）： " + (aid == null ? "つながっていません" : "つながっています（" + aid.getProductName() + "）")
                    + "\nスピーカー： " + (sound.speaker() == null ? "見つかりません" : "あります");
            if (!s.contentEquals(outs.getText())) outs.setText(s);
        });
        if (!parts.tv) parts.text(list, detail, 13.5f, Ui.SUB, false).setPadding(parts.dp(4), parts.dp(10), 0, 0);
        row("1　今の設定のまま鳴らす", "まずこちらを押します", soundBoth == null, () -> beep(false)).detail(detail);
        row("2　両方に向けて鳴らす", "1で片方だけの時に試します", false, () -> beep(true)).detail(detail);
        row("音の設定を開く", "「オーディオ出力」で「Bluetooth ＋ 内蔵スピーカー」に近い名前を選びます", false, () -> {
            List<Intent> ways = new ArrayList<>();
            ways.add(new Intent(android.provider.Settings.ACTION_SOUND_SETTINGS));
            ways.add(new Intent(android.provider.Settings.ACTION_SETTINGS));
            if (!Permit.open(this, ways)) parts.dialog("設定画面を開けません", "TVのリモコンの設定ボタンから開いてください。");
        }).detail("TCLの例：設定 → ディスプレイとサウンド（または 音声）→ オーディオ出力\n\n機種によって名前が違います。項目がない機種もあります。");
        if (soundBoth != null) {
            String[] names = {"両方", "補聴器だけ", "スピーカーだけ", "聞こえない"};
            parts.chips(list, "どこから聞こえましたか？（" + (soundBoth ? "2" : "1") + "の結果）", names, null, () -> settings.heard(), n -> {
                settings.saveSound(n, SoundCheck.verdict(soundBoth, n));
                Log.i("Otojimaku", "補聴器とスピーカー: " + (soundBoth ? "両方に向けて " : "今の設定 ") + names[n]);
                show(SOUND, null);
            }, "聞こえ方を選ぶと、次にすることが出ます。");
        }
        if (!settings.soundCheck().isEmpty()) {
            TextView v = parts.text(list, settings.soundCheck(), 16, Ui.GOOD, true);
            v.setPadding(parts.dp(4), parts.dp(14), 0, 0);
        }
    }

    private void beep(boolean both) {
        if (sound.aid() == null) {
            new AlertDialog.Builder(this).setTitle("補聴器がつながっていません")
                    .setMessage("Bluetoothの設定で補聴器につないでから、もう一度押してください。\n\n補聴器を「ペアリング」の状態にする方法は、補聴器の説明書で確かめてください。")
                    .setPositiveButton("Bluetoothの設定を開く", (d, w) -> {
                        List<Intent> ways = new ArrayList<>();
                        ways.add(new Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS));
                        ways.add(new Intent(android.provider.Settings.ACTION_SETTINGS));
                        Permit.open(this, ways);
                    })
                    .setNegativeButton("閉じる", null).show();
            return;
        }
        sound.play(both);
        soundBoth = both;
        settings.saveSound(-1, "");
        show(SOUND, null);
        Toast.makeText(this, "6秒間、鳴らしています", Toast.LENGTH_LONG).show();
    }

    // ---- ほかの見方 ----

    private void other() {
        if (parts.tv) {
            if (CAPTURE && FULL) phoneToTv(false);
        } else {
            row("このスマホで聞いて、TVに出す", "セリフと効果音。TVの近くにスマホを置きます", false, () -> askTv(true));
            row("TVに効果音だけを出す", "公式の字幕がある動画に、効果音を足します", false, () -> askTv(false));
        }
        micRows(false);
    }

    /** 動画アプリの音を直接受け取れないTVで、いちばん確実な見方。 */
    private void macToTv() {
        row("MacをHDMIでつないで見る", "おすすめ。Mac版の字幕が、そのままTVに出ます", false, () -> parts.dialog("MacをHDMIでつないで見る",
                "① MacとTVをHDMIケーブルでつなぐ\n② TVの入力をHDMIに切り替える\n③ MacのBrave（またはChrome）で動画を開き、「おとじまく」→「先に字幕化して見る」\n\n"
                        + "このTVのアプリを使わずに見られます。補聴器は、MacかTVのどちらかにつなぎます。"))
                .detail("このTVはAndroid " + Build.VERSION.RELEASE + "なので、動画アプリの音を直接受け取れません（Android 10から）。\n\nMacで字幕を作り、画面ごとTVに映す方法が、いちばん確実です。");
    }

    private void phoneToTv(boolean main) {
        String code = settings.myCode();
        row("スマホで聞き取った字幕を出す", "合言葉 " + code.substring(0, 4) + " " + code.substring(4) + "　TVのIP " + myIp(), main, () -> start(CaptionService.RECEIVE, false))
                .detail("① このボタンを押します\n② スマホの「おとじまく」で「このスマホで聞いて、TVに出す」を押し、左の合言葉を入れます\n③ スマホをTVのスピーカーの近くに置きます\n\nTVのスピーカーから音を出す必要があります。補聴器と同時に出せるかは「準備と確認」で確かめられます。");
    }

    private void micRows(boolean main) {
        String need = "動画の音を、スピーカーから出して使います。" + (parts.tv ? "USBマイクが必要です。" : "") + "\n\n補聴器だけに音を出していると、字幕は出ません。";
        if (FULL) {
            row("マイクで聞く：セリフと効果音", "字幕のない動画に。字幕は1〜2秒遅れます", main, () -> start(CaptionService.HERE, true)).detail(need);
        }
        row("マイクで聞く：効果音だけ", "公式の字幕がある動画に、効果音を足します", false, () -> start(CaptionService.HERE, false)).detail(need);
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
        int least = Overlay.window(this) < 1f ? 20 : 0; // スマホでは、動画アプリのタッチ操作を残すため、少し透ける
        parts.chips(list, "文字の大きさ", Settings.SIZES, null, settings::size, n -> pick("size", n), "TVから離れて見る時は「大」か「特大」が読みやすくなります。");
        parts.chips(list, "帯の色", Band.NAMES, Band.fills(), settings::bandColor, n -> {
            settings.saveBand(n, settings.bandClear());
            paintScene();
        }, "文字の後ろの色です。");
        parts.stepper(list, "帯の透過" + (least > 0 ? "（スマホは20%から）" : ""), "− 濃く", "＋ 薄く",
                () -> Math.max(least, settings.bandClear()) + "%", way -> {
                    settings.saveBand(settings.bandColor(), Math.max(least, Math.min(100, Math.max(least, settings.bandClear()) + way * Band.STEP)));
                    paintScene();
                }, "0%は透けません。100%は帯なしです。文字には縁取りがあるので、薄くしても読めます。");
        parts.chips(list, "効果音の場所", Settings.PLACES, null, settings::place, n -> pick("place", n), "動画に入っている文字と重なる時に変えます。");
        parts.chips(list, "効果音の量", Settings.SENSES, null, settings::sense, n -> pick("sense", n), "関係のない音が気になる時は「主な音だけ」にします。次に始めた時から変わります。");
    }

    private void pick(String key, int n) {
        settings.save(key, n);
        paintScene();
    }

    // ---- 設定 ----

    private void tune() {
        timing(list);
        parts.chips(list, "作った字幕", new String[]{"見終わったら消す", "この端末に残す"}, null, settings::keepChoice, n -> {
            settings.save("keep", n);
            if (n == 1) parts.dialog("次に作る字幕から残します", "残すのは、字幕の文字と時刻、映像に合わせるための音量の記録だけです。音声と映像は残しません。\n\n"
                    + "動画サービスを契約している本人が、自分で見る時だけに使ってください。人には渡さないでください。");
        }, "「残す」にすると、同じ作品を次から待たずに見られます。残すのは文字と時刻だけで、音声と映像は残しません。");
        parts.chips(list, "先に字幕化する時の再生速度", Settings.RATES, null, settings::rate, n -> settings.save("rate", n),
                "動画アプリで選ぶ速度と同じにします。1.8倍がいちばん早く終わります。処理が追いつかない時や、間違いが多い時は下げます。");
        parts.head(list, "続けて開く動画アプリ");
        Ui.Row app = row(appName(videoApp()), "字幕を始めると、このアプリへ自動で切り替わります", false, this::chooseApp);
        app.detail("字幕を始めた後に、開くアプリです。\n\n「開かない」を選ぶと、自分で切り替えます。");
    }

    /** 続けて開く動画アプリ。決めていない時は、U-NEXTが入っていればU-NEXT。開かない時は空文字 */
    private String videoApp() {
        String p = settings.videoApp();
        if (p == null) p = UNEXT;
        return launch(p) == null ? "" : p;
    }

    private Intent launch(String pkg) {
        if (pkg.isEmpty()) return null;
        Intent i = parts.tv ? getPackageManager().getLeanbackLaunchIntentForPackage(pkg) : null;
        return i != null ? i : getPackageManager().getLaunchIntentForPackage(pkg);
    }

    private String appName(String pkg) {
        try {
            if (!pkg.isEmpty()) return getPackageManager().getApplicationLabel(getPackageManager().getApplicationInfo(pkg, 0)).toString();
        } catch (PackageManager.NameNotFoundException e) {
            // 消されたアプリ
        }
        return "開かない（自分で切り替える）";
    }

    private void chooseApp() {
        List<String> ids = new ArrayList<>(), names = new ArrayList<>();
        for (String c : new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER}) {
            for (ResolveInfo r : getPackageManager().queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(c), 0)) {
                String id = r.activityInfo.packageName;
                if (!ids.contains(id) && !id.equals(getPackageName())) ids.add(id);
            }
        }
        Collections.sort(ids, (x, y) -> x.equals(UNEXT) ? -1 : y.equals(UNEXT) ? 1 : appName(x).compareToIgnoreCase(appName(y)));
        ids.add(0, "");
        for (String i : ids) names.add(appName(i));
        new AlertDialog.Builder(this).setTitle("続けて開く動画アプリ").setItems(names.toArray(new String[0]), (d, n) -> {
            settings.saveVideoApp(ids.get(n));
            show(TUNE, null);
        }).setNegativeButton("閉じる", null).show();
    }

    /** 動画アプリへ切り替える。@param wait 始まった字幕が見えてから切り替えるための待ち時間（ミリ秒） */
    private void goToVideo(long wait) {
        String pkg = videoApp();
        if (pkg.isEmpty()) {
            Toast.makeText(this, "動画アプリに切り替えて、再生してください", Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, appName(pkg) + "を開きます", Toast.LENGTH_SHORT).show();
        ui.postDelayed(() -> {
            if (!isDestroyed() && CaptionService.mode + (ProbeService.busy ? 1 : 0) != 0) startActivity(launch(pkg));
        }, wait);
    }

    // ---- 始める ----

    /** 残した字幕の一覧。選んで見るか、消す。 */
    private void shelf() {
        List<Shelf.Item> all = new Shelf(this).list();
        if (all.isEmpty()) return;
        String[] names = new String[all.size()];
        for (int i = 0; i < names.length; i++) names[i] = all.get(i).label();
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
        if (CAPTURE && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PROBE);
            return;
        }
        if (askAccess && !ProbeService.allowed(this)) {
            permit.listener("「通知へのアクセス」を許可してください", "動画の再生位置を知るために使います。通知の中身は読みません。",
                    "許可せずに調べる", () -> probe(true), () -> probe(false));
            return;
        }
        if (!CAPTURE) {
            startForegroundService(new Intent(this, ProbeService.class));
            goToVideo(1500);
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
        if (request != DIRECT && request != PREPARE && request != WATCH && request != PROBE) return;
        if (result != RESULT_OK || data == null) {
            parts.dialog("許可されませんでした", "動画の音を受け取るには、画面の共有（録画・キャスト）の許可が必要です。使うのは音だけで、映像も音も保存しません。");
            return;
        }
        if (request == PROBE) {
            startForegroundService(new Intent(this, ProbeService.class).putExtra(ProbeService.CODE, result).putExtra(ProbeService.DATA, data));
        } else {
            startForegroundService(new Intent(this, CaptionService.class)
                    .putExtra(CaptionService.MODE, request == DIRECT ? CaptionService.DIRECT
                            : request == PREPARE ? CaptionService.PREPARE : CaptionService.WATCH)
                    .putExtra(CaptionService.FILE, keptFile)
                    .putExtra(CaptionService.SPEECH, true)
                    .putExtra(CaptionService.CODE, result).putExtra(CaptionService.DATA, data));
        }
        goToVideo(1200);
    }

    private void start(int mode, boolean speech) {
        if (mode != CaptionService.SEND && !android.provider.Settings.canDrawOverlays(this)) {
            permit.overlay(() -> start(mode, speech));
            return;
        }
        boolean mic = mode == CaptionService.HERE || mode == CaptionService.SEND;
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
        if (mode == CaptionService.DEMO || mode == CaptionService.HERE) goToVideo(2500);
        if (mode != CaptionService.DEMO) ui.postDelayed(() -> show(HOME, null), 300); // 合言葉や状態と、停止ボタンを見せる
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (code == PROBE) probe(true);
            else if (code == DIRECT || code == PREPARE || code == WATCH) direct(code, code != WATCH);
            else start(pendingMode, pendingSpeech);
        } else {
            parts.dialog("マイクの許可が必要です", "Androidの決まりで、動画の音を受け取る時にも「マイク」の許可を使います。\n\n端末の設定 → アプリ → おとじまく → 権限 で、マイクを許可してください。");
        }
    }

    private void askTv(boolean speech) {
        LinearLayout box = parts.column();
        box.setPadding(parts.dp(20), parts.dp(8), parts.dp(20), 0);
        EditText code = field(box, "TVに表示された合言葉（8桁）", settings.tvCode(), InputType.TYPE_CLASS_NUMBER);
        EditText ip = field(box, "TVのIP（届かない時だけ入力）", settings.tvIp(), InputType.TYPE_CLASS_PHONE);
        new AlertDialog.Builder(this)
                .setTitle("TVにつなぐ")
                .setView(box)
                .setPositiveButton("開始", (d, w) -> {
                    String c = code.getText().toString().replace(" ", "");
                    String i = ip.getText().toString().trim();
                    if (!c.matches("\\d{8}") || !(i.isEmpty() || i.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) {
                        parts.dialog("入力を確認してください", "合言葉は8桁の数字、IPは 192.168.1.20 のような形です。");
                        return;
                    }
                    settings.saveTv(c, i);
                    start(CaptionService.SEND, speech);
                })
                .setNegativeButton("やめる", null)
                .show();
    }

    private EditText field(LinearLayout box, String hint, String value, int type) {
        EditText e = new EditText(this);
        e.setHint(hint);
        e.setText(value);
        e.setInputType(type);
        box.addView(e);
        return e;
    }

    private static String myIp() {
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress a : Collections.list(n.getInetAddresses())) {
                    if (a instanceof Inet4Address && a.isSiteLocalAddress()) return a.getHostAddress();
                }
            }
        } catch (SocketException e) {
            return "不明";
        }
        return "未接続";
    }
}
