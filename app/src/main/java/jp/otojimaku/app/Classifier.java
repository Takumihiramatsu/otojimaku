package jp.otojimaku.app;

import android.content.Context;
import android.content.res.AssetFileDescriptor;

import org.tensorflow.lite.Interpreter;

import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;

/** 16kHzの音を0.49秒ずつ受け取り、直近0.98秒の音の種類を判定する。 */
final class Classifier implements AutoCloseable {
    static final int RATE = 16000;
    static final int HOP = 7800;
    private static final int WINDOW = 15600;

    private final Interpreter tflite;
    private final float[] window = new float[WINDOW];
    private final float[][] scores = new float[1][521];
    private final ByteBuffer input = ByteBuffer.allocateDirect(WINDOW * 4).order(ByteOrder.nativeOrder());
    private float db;

    Classifier(Context context) throws IOException {
        try (AssetFileDescriptor fd = context.getAssets().openFd("yamnet.tflite");
             FileInputStream in = new FileInputStream(fd.getFileDescriptor())) {
            ByteBuffer model = in.getChannel().map(FileChannel.MapMode.READ_ONLY, fd.getStartOffset(),
                    fd.getDeclaredLength());
            tflite = new Interpreter(model, new Interpreter.Options().setNumThreads(2));
        }
    }

    /** @param chunk 長さHOPの新しい音 */
    float[] add(short[] chunk) {
        System.arraycopy(window, HOP, window, 0, WINDOW - HOP);
        double sum = 0;
        for (int i = 0; i < HOP; i++) {
            float v = chunk[i] / 32768f;
            window[WINDOW - HOP + i] = v;
            sum += v * v;
        }
        db = (float) (20 * Math.log10(Math.sqrt(sum / HOP) + 1e-9));
        return run(window);
    }

    /** 渡された音の、最後の0.98秒を判定する。 */
    float[] run(float[] audio) {
        input.rewind();
        input.asFloatBuffer().put(audio, audio.length - WINDOW, WINDOW);
        tflite.run(input, scores);
        return scores[0];
    }

    /** 直近のかたまりの音量（dB、最大0）。 */
    float db() {
        return db;
    }

    @Override
    public void close() {
        tflite.close();
    }
}
