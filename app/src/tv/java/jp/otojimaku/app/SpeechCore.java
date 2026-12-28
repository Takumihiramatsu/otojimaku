package jp.otojimaku.app;

import android.content.Context;

import java.util.List;

import jp.otojimaku.core.SpeechLine;

/** 軽量版には、セリフの認識を入れていない（スマホ側で認識する）。 */
final class SpeechCore implements AutoCloseable {
    static final boolean AVAILABLE = false;

    SpeechCore(Context context) {
        throw new UnsupportedOperationException("セリフ対応版で使えます");
    }

    List<SpeechLine> accept(float[] chunk, float speechScore, boolean behind) {
        throw new UnsupportedOperationException();
    }

    double measure() {
        throw new UnsupportedOperationException();
    }

    @Override
    public void close() {}
}
