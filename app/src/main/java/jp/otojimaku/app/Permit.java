package jp.otojimaku.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ComponentName;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 「重ねて表示」と「通知へのアクセス」を許可してもらう案内。
 * Google Playの外から入れたアプリは「制限付き設定」で止められるので、断られた時は解除のしかたを順に見せる。
 */
final class Permit {
    static final String ADB = "adb shell appops set jp.otojimaku.app SYSTEM_ALERT_WINDOW allow";
    static final String ADB_LISTENER = "adb shell cmd notification allow_listener jp.otojimaku.app/jp.otojimaku.app.MediaAccess";
    private static final int OVERLAY = 1;
    private static final int LISTENER = 2;
    private static final int GUARD = 3;
    static final String ADB_GUARD = "adb shell settings put secure enabled_accessibility_services jp.otojimaku.app/jp.otojimaku.app.PipGuard";

    private final Activity a;
    private int asking;        // 設定画面でオンにしてもらっている許可。0はなし
    private boolean unlocking; // 「制限付き設定」を解除しに行っている
    private Runnable next;     // 許可された後に続けること

    Permit(Activity a, Bundle saved) {
        this.a = a;
        if (saved == null) return;
        asking = saved.getInt("asking");
        unlocking = saved.getBoolean("unlocking");
    }

    void save(Bundle b) {
        b.putInt("asking", asking);
        b.putBoolean("unlocking", unlocking);
    }

    /** 「重ねて表示」を許可してもらう。@param then 許可された後に続けること */
    void overlay(Runnable then) {
        next = then;
        new AlertDialog.Builder(a)
                .setTitle("「他のアプリの上に重ねて表示」を許可してください")
                .setMessage(howTo(OVERLAY))
                .setPositiveButton("設定を開く", (d, w) -> openSwitch(OVERLAY))
                .setNegativeButton("閉じる", null)
                .show();
    }

    /** 再生位置を読むための「通知へのアクセス」を許可してもらう。なくても使える。 */
    void listener(String title, String why, String without, Runnable then, Runnable skip) {
        next = then;
        new AlertDialog.Builder(a)
                .setTitle(title)
                .setMessage(why + "\n\n" + howTo(LISTENER))
                .setPositiveButton("設定を開く", (d, w) -> openSwitch(LISTENER))
                .setNegativeButton(without, (d, w) -> skip.run())
                .show();
    }

    /** 予約の次の話へ進めるための「ユーザー補助」を許可してもらう。なくても使える。 */
    void guard(Runnable then) {
        next = then;
        new AlertDialog.Builder(a)
                .setTitle("次の話へ自動で進めるようにします")
                .setMessage(howTo(GUARD) + "\n\n確認画面の「フル コントロール」は、この種の許可でいつも出る言葉です。「おとじまく」が使うのは、次の3つだけです。"
                        + "\n・動画が止まった時に、動画アプリの終わりの画面（「もう一度観る」）を見つける\n・「次のエピソード」を押す\n・知らせを押した時に、小窓を全画面に戻し、始まったらまた小窓にする"
                        + "\nほかのアプリの画面の中身は読みません。\n\n銀行などのアプリが警告を出す時は、同じ画面でオフにしてください。")
                .setPositiveButton("設定を開く", (d, w) -> openSwitch(GUARD))
                .setNegativeButton("閉じる", null)
                .show();
    }

    private String howTo(int what) {
        return (what == GUARD ? "次の画面で「おとじまく」を選び、「おとじまくを使用」をオンにして「許可」を押します。"
                : what == OVERLAY ? "次の画面の一覧で「おとじまく」を選び、「他のアプリの上に重ねて表示できるようにする」をオンにします。"
                : "次の画面で「通知へのアクセスを許可」をオンにします。") + "\n終わったら、戻るボタンで、この画面まで戻ってください。"
                + (guarded() ? "\n\n「アクセスを拒否されました」と出た時は、「閉じる」を押し、この画面まで戻ってください。続けて、解除のしかたを案内します。" : "");
    }

    /** オン・オフを切り替える設定画面を開く。 */
    private void openSwitch(int what) {
        List<Intent> ways = new ArrayList<>();
        if (what == OVERLAY) {
            ways.add(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + a.getPackageName())));
            ways.add(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION));
        } else if (what == GUARD) {
            ways.add(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS));
        } else {
            if (Build.VERSION.SDK_INT >= 30) {
                ways.add(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                        .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, new ComponentName(a, MediaAccess.class).flattenToString()));
            }
            ways.add(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS));
        }
        if (open(a, ways)) {
            asking = what;
            unlocking = false;
        } else {
            new AlertDialog.Builder(a).setTitle("この機種には設定画面がありません")
                    .setMessage("パソコンから次のコマンドを実行してください。\n" + (what == OVERLAY ? ADB : what == GUARD ? ADB_GUARD : ADB_LISTENER))
                    .setPositiveButton("閉じる", null).show();
        }
    }

    /** 開ける画面を、前から順に試す。 */
    static boolean open(Activity a, List<Intent> ways) {
        for (Intent i : ways) {
            try {
                a.startActivity(i);
                return true;
            } catch (ActivityNotFoundException | SecurityException e) {
                // 次の開き方を試す
            }
        }
        return false;
    }

    /** 設定画面から戻った時に、許可されたかを見て、続きを案内する。 */
    void back() {
        int what = asking;
        if (what == 0) return;
        asking = 0;
        if (what == OVERLAY ? Settings.canDrawOverlays(a) : what == GUARD ? PipGuard.allowed(a) : ProbeService.allowed(a)) {
            Runnable then = next;
            next = null;
            if (then != null) then.run();
            else Toast.makeText(a, "許可できました。もう一度ボタンを押してください", Toast.LENGTH_LONG).show();
            return;
        }
        if (!guarded()) return;
        if (unlocking) {
            unlocking = false;
            new AlertDialog.Builder(a)
                    .setTitle("もう一度「おとじまく」をオンにします")
                    .setMessage(howTo(what).split("\n\n")[0]
                            + "\n\n︙ や「制限付き設定を許可」が見つからなかった時も、こちらへ進んでください。「アクセスを拒否されました」を1回出すと、現れます。")
                    .setPositiveButton("設定を開く", (d, w) -> openSwitch(what))
                    .setNegativeButton("閉じる", null)
                    .show();
            return;
        }
        // 1度断られるまでは、アプリ情報の ︙ に「制限付き設定を許可」が出ない。断られたかどうかは、アプリからは分からない
        new AlertDialog.Builder(a)
                .setTitle("まだオンになっていません")
                .setMessage("さきほどの画面で、「アプリはアクセスを拒否されました」と出ましたか？")
                .setPositiveButton("出た", (d, w) -> unlock(what))
                .setNegativeButton("出ていない", (d, w) -> new AlertDialog.Builder(a)
                        .setTitle("もう一度「おとじまく」をオンにします")
                        .setMessage(howTo(what))
                        .setPositiveButton("設定を開く", (d2, w2) -> openSwitch(what))
                        .setNegativeButton("閉じる", null)
                        .show())
                .show();
    }

    private void unlock(int what) {
        new AlertDialog.Builder(a)
                .setTitle("「制限付き設定」を解除します")
                .setMessage("Google Playの外から入れたアプリは、最初は止められています。解除は1回だけです。\n\n"
                        + "① 下の「アプリ情報を開く」を押す\n"
                        + "② 画面の右上の ︙ を押す\n"
                        + "③「制限付き設定を許可」を押す\n"
                        + "④ 戻るボタンで、ここへ戻る\n\n"
                        + "③の後に、指紋や暗証番号を聞かれることがあります。")
                .setPositiveButton("アプリ情報を開く", (d, w) -> {
                    if (!open(a, Collections.singletonList(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + a.getPackageName()))))) return;
                    asking = what;
                    unlocking = true;
                })
                .setNegativeButton("閉じる", null)
                .show();
    }

    /** 「制限付き設定」があり得る機種か（Android 13以上）。 */
    private boolean guarded() {
        return Build.VERSION.SDK_INT >= 33;
    }
}
