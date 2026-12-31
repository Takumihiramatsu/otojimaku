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

    static synchronized void add(Context c, String s) {
        Log.i("Otojimaku", "記録 " + s);
        String all = read(c) + new SimpleDateFormat("HH:mm:ss ", Locale.JAPAN).format(new Date()) + s + "\n";
        String[] lines = all.split("\n");
        StringBuilder b = new StringBuilder();
        for (int i = Math.max(0, lines.length - 50); i < lines.length; i++) b.append(lines[i]).append('\n');
        file(c).edit().putString("text", b.toString()).apply();
    }

    static String read(Context c) {
        return file(c).getString("text", "");
    }
}
