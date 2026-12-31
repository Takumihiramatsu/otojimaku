package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 字幕づくりの予約。上から順に、3件まで。 */
public final class Reserve {
    public static final int MOST = 3;

    public enum State { WAIT, MAKE, DONE }

    public static final class Item {
        /** 作品のリンク。空文字なら、動画アプリが次に流す作品 */
        public final String url;
        public final String title;
        public final State state;

        Item(String url, String title, State state) {
            this.url = url;
            this.title = title;
            this.state = state;
        }

        public boolean link() {
            return !url.isEmpty();
        }
    }

    private static final Pattern LINK = Pattern.compile("https://[^\\s\"<>「」（）、。]+");

    private final List<Item> items = new ArrayList<>();

    /** 保存した文字から戻す。読めない行は捨てる。 */
    public static Reserve read(String saved) {
        Reserve r = new Reserve();
        for (String line : saved.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 3 || r.items.size() == MOST) continue;
            try {
                r.items.add(new Item(f[1], f[2], State.valueOf(f[0])));
            } catch (IllegalArgumentException ignored) {
                // 読めない
            }
        }
        return r;
    }

    public String save() {
        StringBuilder b = new StringBuilder();
        for (Item i : items) b.append(i.state).append('\t').append(i.url).append('\t').append(i.title).append('\n');
        return b.toString();
    }

    /** 共有やコピーで届いた文字から、リンクを取り出す。なければnull */
    public static Item parse(String text) {
        Matcher m = LINK.matcher(text == null ? "" : text);
        if (!m.find()) return null;
        String rest = (text.substring(0, m.start()) + " " + text.substring(m.end())).replaceAll("[\\s\\u3000]+", " ").trim();
        return new Item(m.group(), rest.length() > 60 ? rest.substring(0, 60) + "…" : rest, State.WAIT);
    }

    public int size() {
        return items.size();
    }

    public Item get(int i) {
        return items.get(i);
    }

    /** まだ作っていない数。 */
    public int waiting() {
        int n = 0;
        for (Item i : items) if (i.state == State.WAIT) n++;
        return n;
    }

    /** リンクを足す。リンクの決まっていない順番があれば、そこに入れる。@return 何番目か（0から）。いっぱいなら-1 */
    public int add(Item link) {
        for (int i = 0; i < items.size(); i++) if (items.get(i).state != State.DONE && items.get(i).url.equals(link.url)) return i;
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).state != State.WAIT || items.get(i).link()) continue;
            items.set(i, link);
            return i;
        }
        if (items.size() == MOST) return -1;
        items.add(link);
        return items.size() - 1;
    }

    /** 件数を変える。作っているものと、作り終えたものは減らさない。 */
    public void count(int n) {
        while (items.size() < Math.min(n, MOST)) items.add(new Item("", "", State.WAIT));
        while (items.size() > n && items.get(items.size() - 1).state == State.WAIT) items.remove(items.size() - 1);
    }

    public void remove(int i) {
        if (i < items.size() && items.get(i).state == State.WAIT) items.remove(i);
    }

    /** @param title 分かった題名。空文字なら、前のまま */
    public void mark(int i, State state, String title) {
        if (i >= items.size()) return;
        Item old = items.get(i);
        items.set(i, new Item(old.url, title.isEmpty() ? old.title : title.replaceAll("[\\t\\n]", " "), state));
    }

    /** 作り終えたものを外し、途中で終わったものは待ちに戻す。 */
    public void tidy() {
        items.removeIf(i -> i.state == State.DONE);
        for (int i = 0; i < items.size(); i++) if (items.get(i).state == State.MAKE) mark(i, State.WAIT, "");
    }

    /** 一覧に出す名前。 */
    public String label(int i) {
        Item it = items.get(i);
        if (!it.title.isEmpty()) return it.title;
        return it.link() ? it.url.replaceFirst("^https://", "") : i == 0 ? "動画アプリで最初に再生する作品" : "続けて流れる次の話";
    }
}
