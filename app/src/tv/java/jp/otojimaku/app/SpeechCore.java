package jp.otojimaku.app;

import android.content.Context;

import java.util.List;

import jp.otojimaku.core.SpeechLine;

/** TV用の小さいアプリには、セリフの認識を入れていない（スマホ側で認識する）。 */
final class SpeechCore implements AutoCloseable {
    static final boolean AVAILABLE = false;

    SpeechCore(Context context) {
        throw new UnsupportedOperationException("スマホ用アプリで使えます");
    }

    List<SpeechLine> accept(float[] chunk, float speechScore) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void close() {}
}
