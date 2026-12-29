package jp.otojimaku.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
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

/** リモコンの上下と決定だけで操作できる設定画面。 */
public final class MainActivity extends Activity {
    private static final int PROBE = 2;
    private static final int DIRECT = 3;
    private static final int PREPARE = 4;
    private static final int WATCH = 5;
    private static final String ADB_ACCESS =
            "adb shell cmd notification allow_listener jp.otojimaku.app/jp.otojimaku.app.MediaAccess";
    private static final String ADB = "adb shell appops set jp.otojimaku.app SYSTEM_ALERT_WINDOW allow";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Settings settings;
    private LinearLayout root;
    private ScrollView scroll;
    private TextView statusView;
    private TextView micView;
    private TextView probeView;
    private Button size;
    private Button place;
    private Button sense;
    private Button rate;
    private Button nudge;
    private Button kept;
    private Button keep;
    private String keptFile;
    private int pendingMode;
    private boolean pendingSpeech;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            String text = "状態： " + CaptionService.status;
            if (!text.contentEquals(statusView.getText())) statusView.setText(text);
            String mic = "マイク： " + Mics.describe(MainActivity.this);
            if (!mic.contentEquals(micView.getText())) micView.setText(mic);
            String probe = settings.probe().isEmpty() ? "" : "前回の調査の結果\n" + settings.probe();
            if (!probe.contentEquals(probeView.getText())) probeView.setText(probe);
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(40), dp(24), dp(40), dp(24));
        scroll.addView(root);
        setContentView(scroll);

        text("おとじまく", 26, Color.WHITE);
        text("効果音をオノマトペで、字幕のない動画はセリフも表示します。音声は録音・保存・送信しません。", 14, Color.LTGRAY);
        statusView = text("", 16, Color.rgb(255, 201, 74));

        text("最初に確かめる", 14, Color.LTGRAY);
        button("表示テスト（約20秒）", v -> start(CaptionService.DEMO, false)).requestFocus();
        if (SpeechCore.AVAILABLE) {
            button("性能テスト（この端末でセリフの字幕が使えるか）", this::measure);
            text("A 動画アプリの音を直接受け取る（マイク不要。補聴器だけに音を出していても使える。Android 10以上）", 14, Color.LTGRAY);
            button("先に字幕化して見る（おすすめ）", v -> direct(PREPARE, true));
            kept = button("", v -> shelf());
            keep = button("", v -> {
                settings.next("keep", settings.keepChoice(), Settings.KEEPS.length);
                labels();
                if (settings.keep()) dialog("次に作る字幕から残します", "残すのは、字幕の文字と時刻、映像に合わせるための音量の記録だけです。音声と映像は残しません。\n\n"
                        + "動画サービスを契約している本人が、自分で見る時だけに使ってください。人には渡さないでください。");
            });
            rate = button("", v -> { settings.next("rate", settings.rate(), Settings.RATES.length); labels(); });
            button("すぐ見る（字幕は1〜2秒遅れる）", v -> direct(DIRECT, true));
            text("B マイクで聞く（Aが使えない時）", 14, Color.LTGRAY);
            button("効果音＋セリフ（字幕のない動画）", v -> start(CaptionService.HERE, true));
        } else {
            text("マイクで聞く", 14, Color.LTGRAY);
        }
        button("効果音だけ（公式字幕がある動画）", v -> start(CaptionService.HERE, false));
        micView = text("", 16, Color.WHITE);
        if (!SpeechCore.AVAILABLE) {
            text("この軽量版では、セリフの聞き取りはできません（otojimaku-android.apk で使えます）。", 14, Color.LTGRAY);
        }

        text("TVとスマホを組み合わせる ① TV側", 14, Color.LTGRAY);
        button("スマホで聞き取った字幕を表示する", v -> start(CaptionService.RECEIVE, false));
        String code = settings.myCode();
        text("スマホに入れる番号　合言葉 " + code.substring(0, 4) + " " + code.substring(4) + "　TVのIP " + myIp(),
                16, Color.WHITE);
        text("TVとスマホを組み合わせる ② スマホ側", 14, Color.LTGRAY);
        if (SpeechCore.AVAILABLE) button("効果音＋セリフを聞き取って、TVへ送る", v -> askTv(true));
        button("効果音だけを聞き取って、TVへ送る", v -> askTv(false));

        text("Aがうまくいかない時", 14, Color.LTGRAY);
        button("動画アプリの音と再生位置を受け取れるか調べる（約1分）", v -> probe(true));
        probeView = text("", 16, Color.WHITE);

        text("設定（次に開始した時から反映）", 14, Color.LTGRAY);
        size = button("", v -> { settings.next("size", settings.size(), Settings.SIZES.length); labels(); });
        place = button("", v -> { settings.next("place", settings.place(), Settings.PLACES.length); labels(); });
        sense = button("", v -> { settings.next("sense", settings.sense(), Settings.SENSES.length); labels(); });
        if (SpeechCore.AVAILABLE) nudge = button("", v -> { settings.next("nudge", settings.nudge(), Settings.NUDGES.length); labels(); });
        labels();
        button("停止する", v -> stopService(new Intent(this, CaptionService.class)));
    }

    /** 残した字幕の一覧。選んで見るか、消す。 */
    private void shelf() {
        List<Shelf.Item> all = new Shelf(this).list();
        if (all.isEmpty()) {
            dialog("残した字幕はありません", "下の「作った字幕」を「この端末に残す」にして「先に字幕化して見る」を使うと、次からは待たずに見られます。");
            return;
        }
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
                            labels();
                        })
                        .setNeutralButton("閉じる", null)
                        .show())
                .setNeutralButton("すべて消す", (d, w) -> new AlertDialog.Builder(this)
                        .setTitle("残した字幕をすべて消しますか")
                        .setMessage(all.size() + "作品分を消します。元には戻せません。")
                        .setPositiveButton("消す", (d2, w2) -> {
                            new Shelf(this).clear();
                            labels();
                        })
                        .setNegativeButton("やめる", null)
                        .show())
                .setNegativeButton("閉じる", null)
                .show();
    }

    /** マイクを用意する前に、処理の速さが足りるかを確かめる。 */
    private void measure(View v) {
        Button b = (Button) v;
        CharSequence label = b.getText();
        b.setText("測定中…（1分ほどかかることがあります）");
        b.setClickable(false);
        new Thread(() -> {
            String result;
            try (SpeechCore core = new SpeechCore(getApplicationContext())) {
                double r = core.measure();
                String speed = String.format(java.util.Locale.JAPAN, "10秒のセリフを約%.1f秒で処理しました。\n\n", r * 10);
                result = speed + (r < 0.2 ? "この端末だけで、セリフの字幕を快適に使えます。"
                        : r < 0.5 ? "この端末だけで、セリフの字幕を使えます。動画の再生中は、文字が出るまで待つことがあります。"
                        : "この端末だけでは、セリフの字幕が遅れます。スマホで聞き取る方法か、パソコンのChrome版を使ってください。"
                        + "効果音だけなら使えることがあります。");
            } catch (Exception | OutOfMemoryError | UnsatisfiedLinkError e) {
                result = "この端末ではセリフの認識を動かせませんでした。\n" + e.getMessage();
            }
            final String text = result;
            android.util.Log.i("Otojimaku", "性能テスト: " + text.replace('\n', ' '));
            ui.post(() -> {
                if (isFinishing() || isDestroyed()) return;
                b.setText(label);
                b.setClickable(true);
                dialog("性能テストの結果", text);
            });
        }, "Measure").start();
    }

    /** 動画アプリの音と再生位置を、マイクを使わずに受け取れるかを調べる。 */
    private void probe(boolean askAccess) {
        if (Build.VERSION.SDK_INT < 29) {
            dialog("この端末では使えません", "Android 10以上が必要です（この端末は Android " + Build.VERSION.RELEASE + "）。");
            return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            askOverlay();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, PROBE);
            return;
        }
        if (askAccess && !ProbeService.allowed(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("「通知へのアクセス」を許可してください")
                    .setMessage("動画の再生位置を知るために使います。通知の中身は読みません。\n"
                            + "次の画面で「おとじまく」をオンにして戻り、もう一度このボタンを押してください。\n\n"
                            + "設定画面が開かない場合は、パソコンから次のコマンドを実行してください。\n" + ADB_ACCESS)
                    .setPositiveButton("設定を開く", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                        } catch (ActivityNotFoundException e) {
                            dialog("この機種には設定画面がありません", "「許可せずに調べる」を選ぶか、パソコンから次のコマンドを実行してください。\n" + ADB_ACCESS);
                        }
                    })
                    .setNegativeButton("許可せずに調べる", (d, w) -> probe(false))
                    .show();
            return;
        }
        try {
            startActivityForResult(getSystemService(android.media.projection.MediaProjectionManager.class)
                    .createScreenCaptureIntent(), PROBE);
        } catch (ActivityNotFoundException e) {
            settings.saveProbe("音の受け取り：受け取れない（この機種には許可の画面がない）");
            dialog("この機種では使えません", "音を受け取るための許可の画面が、この機種にはありません。");
        }
    }

    /** 動画アプリの音を直接受け取って字幕にする。 */
    private void direct(int request, boolean askAccess) {
        if (Build.VERSION.SDK_INT < 29) {
            dialog("この端末では使えません", "Android 10以上が必要です（この端末は Android " + Build.VERSION.RELEASE + "）。「マイクで聞く」を使ってください。");
            return;
        }
        if (!android.provider.Settings.canDrawOverlays(this)) {
            askOverlay();
            return;
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, request);
            return;
        }
        if (request == PREPARE && askAccess && !ProbeService.allowed(this)) {
            new AlertDialog.Builder(this)
                    .setTitle("「通知へのアクセス」を許可すると、自動になります")
                    .setMessage("動画の再生速度と位置を自動で読み取り、終わったら最初に戻します。通知の中身は読みません。\n"
                            + "次の画面で「おとじまく」をオンにして戻り、もう一度このボタンを押してください。\n\n"
                            + "許可しない時は、先に動画アプリで再生速度を " + Settings.RATES[settings.rate()] + " にして、最初の場面で一時停止しておいてください。\n\n"
                            + "設定画面がない機種では、パソコンから次のコマンドで許可できます。\n" + ADB_ACCESS)
                    .setPositiveButton("設定を開く", (d, w) -> {
                        try {
                            startActivity(new Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
                        } catch (ActivityNotFoundException e) {
                            dialog("この機種には設定画面がありません", "「許可せずに進める」を選ぶか、パソコンから次のコマンドを実行してください。\n" + ADB_ACCESS);
                        }
                    })
                    .setNegativeButton("許可せずに進める", (d, w) -> direct(request, false))
                    .show();
            return;
        }
        android.media.projection.MediaProjectionManager m = getSystemService(android.media.projection.MediaProjectionManager.class);
        try {
            // 「1つのアプリ」を選ぶと、ほかのアプリの音を受け取れないことがあるので、画面全体に固定する
            startActivityForResult(Build.VERSION.SDK_INT >= 34 ? m.createScreenCaptureIntent(
                    android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()) : m.createScreenCaptureIntent(), request);
        } catch (ActivityNotFoundException e) {
            dialog("この機種では使えません", "音を受け取るための許可の画面が、この機種にはありません。パソコンから次のコマンドを実行すると使えることがあります。\n"
                    + "adb shell appops set jp.otojimaku.app PROJECT_MEDIA allow");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request == DIRECT || request == PREPARE || request == WATCH) {
            if (result != RESULT_OK || data == null) {
                dialog("許可されませんでした", "動画の音を受け取るには、画面の共有（録画・キャスト）の許可が必要です。使うのは音だけで、映像も音も保存しません。");
                return;
            }
            startForegroundService(new Intent(this, CaptionService.class)
                    .putExtra(CaptionService.MODE, request == DIRECT ? CaptionService.DIRECT
                            : request == PREPARE ? CaptionService.PREPARE : CaptionService.WATCH)
                    .putExtra(CaptionService.FILE, keptFile)
                    .putExtra(CaptionService.SPEECH, true)
                    .putExtra(CaptionService.CODE, result).putExtra(CaptionService.DATA, data));
            showStatus();
            Toast.makeText(this, "動画アプリに切り替えて、再生してください", Toast.LENGTH_LONG).show();
            return;
        }
        if (request != PROBE) return;
        if (result != RESULT_OK || data == null) {
            dialog("許可されませんでした", "調べるには、画面の共有（録画・キャスト）の許可が必要です。音の大きさを見るだけで、録画はしません。");
            return;
        }
        startForegroundService(new Intent(this, ProbeService.class)
                .putExtra(ProbeService.CODE, result).putExtra(ProbeService.DATA, data));
        showStatus();
        dialog("調べています", "ホームに戻り、U-NEXTでセリフのある場面を再生してください。画面の左上に結果が出ます。");
    }

    /** 始めた後は、上に出る状態（TVの合言葉など）が見えるようにする。 */
    private void showStatus() {
        scroll.post(() -> scroll.smoothScrollTo(0, 0));
    }

    private void labels() {
        size.setText("文字の大きさ： " + Settings.SIZES[settings.size()]);
        place.setText("表示する場所： " + Settings.PLACES[settings.place()]);
        sense.setText("効果音の量： " + Settings.SENSES[settings.sense()]);
        if (rate == null) return;
        int n = new Shelf(this).list().size();
        kept.setText("残した字幕で見る" + (n > 0 ? "（" + n + "作品）" : "（まだありません）"));
        keep.setText("作った字幕： " + Settings.KEEPS[settings.keepChoice()]);
        rate.setText("先に字幕化する時の再生速度： " + Settings.RATES[settings.rate()]);
        nudge.setText("先に作った字幕のタイミング： " + Settings.NUDGES[settings.nudge()]);
    }

    private void start(int mode, boolean speech) {
        if (mode != CaptionService.SEND && !android.provider.Settings.canDrawOverlays(this)) {
            askOverlay();
            return;
        }
        boolean mic = mode == CaptionService.HERE || mode == CaptionService.SEND;
        if (mic && checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            pendingMode = mode;
            pendingSpeech = speech;
            List<String> ask = new ArrayList<>();
            ask.add(Manifest.permission.RECORD_AUDIO);
            if (Build.VERSION.SDK_INT >= 33) ask.add(Manifest.permission.POST_NOTIFICATIONS);
            requestPermissions(ask.toArray(new String[0]), 1);
            return;
        }
        startForegroundService(new Intent(this, CaptionService.class)
                .putExtra(CaptionService.MODE, mode).putExtra(CaptionService.SPEECH, speech));
        showStatus();
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            if (code == PROBE) probe(true);
            else if (code == DIRECT || code == PREPARE || code == WATCH) direct(code, true);
            else start(pendingMode, pendingSpeech);
        } else {
            dialog("マイクの許可が必要です", "端末の設定 → アプリ → おとじまく → 権限 で、マイクを許可してください。");
        }
    }

    private void askOverlay() {
        Uri pkg = Uri.parse("package:" + getPackageName());
        String action = android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION;
        new AlertDialog.Builder(this)
                .setTitle("「他のアプリの上に重ねて表示」を許可してください")
                .setMessage("次の画面で「おとじまく」をオンにして、戻るボタンで戻ってください。\n\n"
                        + "設定画面が開かない場合は、パソコンから次のコマンドを実行してください。\n" + ADB)
                .setPositiveButton("設定を開く", (d, w) -> {
                    try {
                        startActivity(new Intent(action, pkg));
                    } catch (ActivityNotFoundException e) {
                        try {
                            startActivity(new Intent(action));
                        } catch (ActivityNotFoundException e2) {
                            dialog("この機種には設定画面がありません", "パソコンから次のコマンドを実行してください。\n" + ADB);
                        }
                    }
                })
                .setNegativeButton("閉じる", null)
                .show();
    }

    private void askTv(boolean speech) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(20), dp(8), dp(20), 0);
        EditText code = field(box, "TVに表示された合言葉（8桁）", settings.tvCode(), InputType.TYPE_CLASS_NUMBER);
        EditText ip = field(box, "TVのIP（届かない時だけ入力）", settings.tvIp(), InputType.TYPE_CLASS_PHONE);
        new AlertDialog.Builder(this)
                .setTitle("TVにつなぐ")
                .setView(box)
                .setPositiveButton("開始", (d, w) -> {
                    String c = code.getText().toString().replace(" ", "");
                    String i = ip.getText().toString().trim();
                    if (!c.matches("\\d{8}") || !(i.isEmpty() || i.matches("\\d{1,3}(\\.\\d{1,3}){3}"))) {
                        dialog("入力を確認してください", "合言葉は8桁の数字、IPは 192.168.1.20 のような形です。");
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

    private void dialog(String title, String message) {
        new AlertDialog.Builder(this).setTitle(title).setMessage(message).setPositiveButton("閉じる", null).show();
    }

    private TextView text(String s, int sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setPadding(0, dp(8), 0, dp(2));
        root.addView(t);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setTextSize(18);
        b.setAllCaps(false);
        // リモコンで選んでいるボタンが離れた所からも分かるように、色をはっきり変える
        b.setBackground(face(Color.rgb(42, 50, 66)));
        b.setTextColor(Color.WHITE);
        b.setOnFocusChangeListener((v, on) -> {
            v.setBackground(face(on ? Color.rgb(255, 201, 74) : Color.rgb(42, 50, 66)));
            ((Button) v).setTextColor(on ? Color.rgb(16, 20, 28) : Color.WHITE);
        });
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(6);
        root.addView(b, lp);
        return b;
    }

    private GradientDrawable face(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(8));
        return d;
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

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    protected void onResume() {
        super.onResume();
        labels(); // 残した字幕の数が変わっていることがある
        ui.post(refresh);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }
}
