package jp.otojimaku.app;

import android.content.Context;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import jp.otojimaku.core.Kept;
import jp.otojimaku.core.SoundDictionary;

/**
 * 「この端末に残す」を選んだ時の、字幕の置き場所。ほかのアプリからは見えず、
 * 端末のバックアップや機種変更の引っ越しでも外へ出ない場所に置く。書き出す・送る機能は作らない。
 */
final class Shelf {
    private static final int MOST = 50; // 多すぎる時は、古いものから消す

    static final class Item {
        final File file;
        final Kept.Head head;

        Item(File file, Kept.Head head) {
            this.file = file;
            this.head = head;
        }

        String label() {
            int m = (int) Math.round(head.seconds / 60);
            String when = new SimpleDateFormat("M月d日 H:mm", Locale.JAPAN).format(new Date(head.made));
            return (head.title.isEmpty() ? "題名の分からない作品" : head.title) + "\n" + when + "に作成・約" + Math.max(1, m) + "分";
        }
    }

    private final File dir;

    Shelf(Context c) {
        dir = new File(c.getNoBackupFilesDir(), "captions");
    }

    /** 新しい順。 */
    List<Item> list() {
        List<Item> all = new ArrayList<>();
        File[] files = dir.listFiles((d, name) -> name.endsWith(".oto"));
        if (files == null) return all;
        for (File f : files) {
            try (DataInputStream i = new DataInputStream(new BufferedInputStream(new FileInputStream(f)))) {
                all.add(new Item(f, Kept.head(i)));
            } catch (IOException e) {
                android.util.Log.w("Otojimaku", "残した字幕を読めません", e);
            }
        }
        all.sort((a, b) -> Long.compare(b.head.made, a.head.made));
        return all;
    }

    /** @return 残したファイルの名前 */
    String save(Kept k) throws IOException {
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("保存場所を作れません");
        File part = new File(dir, k.head.made + ".part");
        try (OutputStream o = new BufferedOutputStream(new FileOutputStream(part))) {
            k.write(o);
        } catch (IOException e) {
            part.delete();
            throw e;
        }
        if (!part.renameTo(new File(dir, k.head.made + ".oto"))) throw new IOException("保存できません");
        List<Item> all = list();
        for (int i = MOST; i < all.size(); i++) all.get(i).file.delete();
        return k.head.made + ".oto";
    }

    Kept load(String name, SoundDictionary dict) throws IOException {
        // 置き場所の外のファイルは開かない
        try (InputStream i = new BufferedInputStream(new FileInputStream(new File(dir, new File(name).getName())))) {
            return Kept.read(i, dict);
        }
    }

    void delete(String name) {
        new File(dir, new File(name).getName()).delete();
    }

    void clear() {
        File[] files = dir.listFiles();
        if (files != null) for (File f : files) f.delete();
    }
}
