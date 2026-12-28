package jp.otojimaku.app;

import android.content.Context;

/** 軽量版には、2つ目の判定AIを入れていない。YAMNetだけで、より厳しく判定する。 */
final class Tagger implements AutoCloseable {
    static final boolean AVAILABLE = false;

    Tagger(Context context) {
        throw new UnsupportedOperationException();
    }

    float[] run(float[] audio) {
        throw new UnsupportedOperationException();
    }

    @Override
    public void close() {}
}
