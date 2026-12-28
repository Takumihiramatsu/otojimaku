package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;

/** セリフを何行、いつまで出すかを決める。最新2発話を、読み切れる時間だけ残す。 */
public final class SpeechScreen {
    public static final int MAX_LINES = 2;

    private static final class Item {
        SpeechLine line;
        long until;
    }

    private final List<Item> items = new ArrayList<>();
    private long closedId = Long.MIN_VALUE;

    public void update(SpeechLine line, long now) {
        if (line.id <= closedId) return; // 消えた発話が遅れて届いた
        Item item = null;
        for (Item i : items) if (i.line.id == line.id) item = i;
        if (item != null && item.line.fin) return; // 確定済み（通信の念押し分）
        if (line.text.isEmpty()) {
            if (item != null) items.remove(item);
            if (line.fin) closedId = Math.max(closedId, line.id);
            return;
        }
        if (item == null) {
            item = new Item();
            items.add(item);
            if (items.size() > MAX_LINES) close(0);
        }
        item.line = line;
        item.until = now + (line.fin ? Math.min(8000, 1800 + 150L * line.text.length()) : 5000);
    }

    public List<SpeechLine> visible(long now) {
        while (!items.isEmpty() && items.get(0).until <= now) close(0);
        List<SpeechLine> out = new ArrayList<>();
        for (Item i : items) out.add(i.line);
        return out;
    }

    private void close(int index) {
        closedId = Math.max(closedId, items.remove(index).line.id);
    }
}
