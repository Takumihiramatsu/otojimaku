package jp.otojimaku.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * 予約の次の話へ進めなかった時などに、理由を調べるための記録。この端末の中だけに、最近の50行を残す。
 * 書くのは、動画アプリの状態と、終わりの画面にあるボタンの名前の先頭だけ。字幕は書かない。送る機能はない。
 */
final class Trail {
    private Trail() {
    }

    private static SharedPreferences file(Context c) {
        return c.getSharedPreferences("trail", Context.MODE_PRIVATE);
    }

    private static final java.util.concurrent.ExecutorService LATER = java.util.concurrent.Executors.newSingleThreadExecutor();

    /** 音を受け取るスレッドからも呼ぶので、ここでは待たせない。待たせると、その間の音が抜けて字幕がずれる。 */
    static void add(Context c, String s) {
        Log.i("Otojimaku", "記録 " + s);
        final Date now = new Date();
        LATER.execute(() -> write(c, new SimpleDateFormat("HH:mm:ss ", Locale.JAPAN).format(now) + s + "\n"));
    }

    private static void write(Context c, String line) {
        String all = read(c) + line;
        String[] lines = all.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, lines.length - 50); i < lines.length; i++) b.append(lines[i]).append('\n');
        file(c).edit().putString("text", b.toString()).apply();
    }

    /** 案内に添える、最近の3行。1枚の写真で、原因を調べられるように。 */
    static String last(Context c) {
        String[] l = read(c).trim().split("\n");
        StringBuilder b = new StringBuilder("止まった理由を調べるための記録");
        for (int i = Math.max(0, l.length - 3); i < l.length; i++) b.append('\n').append(l[i].length() > 110 ? l[i].substring(0, 110) + "…" : l[i]);
        return b.toString();
    }

    static String read(Context c) {
        return file(c).getString("text", "");
    }
}
