package jp.otojimaku.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ReserveTest {
    private static Reserve.Item link(String id) {
        return Reserve.parse("作品" + id + "\nhttps://video.unext.jp/title/" + id);
    }

    @Test
    public void threeAtMost() {
        Reserve r = new Reserve();
        assertEquals(0, r.add(link("a")));
        assertEquals(1, r.add(link("b")));
        assertEquals(1, r.add(link("b"))); // 同じ作品は、2つ入れない
        assertEquals(2, r.add(link("c")));
        assertEquals(-1, r.add(link("d")));
        r.remove(1);
        assertEquals(2, r.add(link("d")));
        r.count(9);
        assertEquals(3, r.size());
    }

    /** 件数だけ決めた後でリンクを足すと、決まっていない順番に入る。 */
    @Test
    public void linksFillTheOpenPlaces() {
        Reserve r = new Reserve();
        r.count(3);
        assertEquals("動画アプリで最初に再生する作品", r.label(0));
        assertEquals("続けて流れる次の話", r.label(1));
        assertEquals(0, r.add(link("a")));
        assertEquals(3, r.size());
        assertEquals("作品a", r.label(0));
        assertTrue(r.get(0).link());
    }

    @Test
    public void whatIsMadeStays() {
        Reserve r = new Reserve();
        r.count(3);
        r.mark(0, Reserve.State.DONE, "第1話\tあ");
        r.mark(1, Reserve.State.MAKE, "");
        r.count(1);
        assertEquals(2, r.size());
        r.remove(0);
        r.remove(1);
        assertEquals(2, r.size());
        r = Reserve.read(r.save());
        assertEquals("第1話 あ", r.label(0));
        assertEquals(Reserve.State.MAKE, r.get(1).state);
        r.tidy();
        assertEquals(1, r.size());
        assertEquals(1, r.waiting());
        assertEquals(0, Reserve.read("").size());
        assertEquals(0, Reserve.read("こわれた\nx\ty\tz").size());
    }

    @Test
    public void readsSharedText() {
        Reserve.Item i = Reserve.parse("「ルパン三世」をU-NEXTで視聴　https://video.unext.jp/title/SID0017443?x=1 #unext");
        assertEquals("https://video.unext.jp/title/SID0017443?x=1", i.url);
        assertEquals("「ルパン三世」をU-NEXTで視聴 #unext", i.title);
        assertNull(Reserve.parse("リンクなし http://example.com"));
        assertNull(Reserve.parse(null));
    }
}
