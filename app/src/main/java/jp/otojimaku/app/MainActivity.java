package jp.otojimaku.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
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

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** リモコンの上下と決定だけで操作できる設定画面。 */
public final class MainActivity extends Activity {
    private static final String ADB = "adb shell appops set jp.otojimaku.app SYSTEM_ALERT_WINDOW allow";

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Settings settings;
    private LinearLayout root;
    private TextView statusView;
    private Button size;
    private Button place;
    private Button sense;
    private int pendingMode;
    private boolean pendingSpeech;

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            String text = "状態： " + CaptionService.status;
            if (!text.contentEquals(statusView.getText())) statusView.setText(text);
            ui.postDelayed(this, 700);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        settings = new Settings(this);
        ScrollView scroll = new ScrollView(this);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setPadding(dp(40), dp(24), dp(40), dp(24));
        scroll.addView(root);
        setContentView(scroll);

        text("おとじまく", 26, Color.WHITE);
        text("効果音をオノマトペで、字幕のない動画はセリフも表示します。音声は録音・保存・送信しません。", 14, Color.LTGRAY);
        statusView = text("", 16, Color.rgb(255, 201, 74));

        text("TVで使う", 14, Color.LTGRAY);
        button("表示テスト（約20秒）", v -> start(CaptionService.DEMO, false)).requestFocus();
        button("スマホで聞き取った字幕を表示する", v -> start(CaptionService.RECEIVE, false));
        String code = settings.myCode();
        text("スマホに入れる番号　合言葉 " + code.substring(0, 4) + " " + code.substring(4) + "　TVのIP " + myIp(),
                16, Color.WHITE);

        text("聞き取って、TVへ送る（スマホで使う）", 14, Color.LTGRAY);
        button("効果音だけ（公式字幕がある動画）", v -> askTv(false));
        if (SpeechCore.AVAILABLE) button("効果音＋セリフ（字幕のない動画）", v -> askTv(true));

        text("聞き取って、この画面に出す（スマホだけで使う・TVにUSBマイクを挿して使う）", 14, Color.LTGRAY);
        button("効果音だけ", v -> start(CaptionService.HERE, false));
        if (SpeechCore.AVAILABLE) {
            button("効果音＋セリフ", v -> start(CaptionService.HERE, true));
        } else {
            text("セリフの聞き取りは、スマホ用アプリ（otojimaku-sumaho.apk）で使えます。", 14, Color.LTGRAY);
        }

        text("設定（次に開始した時から反映）", 14, Color.LTGRAY);
        size = button("", v -> { settings.next("size", settings.size(), Settings.SIZES.length); labels(); });
        place = button("", v -> { settings.next("place", settings.place(), Settings.PLACES.length); labels(); });
        sense = button("", v -> { settings.next("sense", settings.sense(), Settings.SENSES.length); labels(); });
        labels();
        button("停止する", v -> stopService(new Intent(this, CaptionService.class)));
    }

    private void labels() {
        size.setText("文字の大きさ： " + Settings.SIZES[settings.size()]);
        place.setText("表示する場所： " + Settings.PLACES[settings.place()]);
        sense.setText("音の拾いやすさ： " + Settings.SENSES[settings.sense()]);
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
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] permissions, int[] results) {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            start(pendingMode, pendingSpeech);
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
        b.setOnClickListener(l);
        root.addView(b, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        return b;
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
        ui.post(refresh);
    }

    @Override
    protected void onPause() {
        ui.removeCallbacks(refresh);
        super.onPause();
    }
}
