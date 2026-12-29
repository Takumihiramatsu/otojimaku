package jp.otojimaku.core;

import java.util.ArrayList;
import java.util.List;

/**
 * セリフを何行、いつまで出すかを決める。最新2発話を、読み切れる時間だけ残す。
 * 掛け合いが一度に届いた時は、読む前に消えないように4発話まで出す。
 */
public final class SpeechScreen {
    public static final int MAX_LINES = 2;
    public static final int MAX_BURST = 4;
    private static final long BURST = 1500;

    private static final class Item {
        SpeechLine line;
        long until;
        long born;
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
            item.born = now;
            items.add(item);
            while (items.size() > MAX_BURST || items.size() > MAX_LINES && now - items.get(0).born > BURST) close(0);
        }
        if (line.fin) item.born = now; // 確定した時から数える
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
