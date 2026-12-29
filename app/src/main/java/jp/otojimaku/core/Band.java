package jp.otojimaku.core;

/** 字幕の帯（文字の後ろの色）。色と透過の割合を選べる。Mac版の chrome/band.js と同じ値にする。 */
public final class Band {
    public static final String[] NAMES = {"黒", "灰", "紺", "緑", "赤茶", "白"};
    private static final int[] COLORS = {0x000000, 0x3A3F47, 0x0B2350, 0x0B3D2A, 0x4A1218, 0xFFFFFF};
    /** 透過の割合（%）。0は透けない、100は帯なし。 */
    public static final int STEP = 10;
    public static final int USUAL = 50;

    // 話者の色。色だけに頼らないように、A・B…の文字も付ける
    private static final int[] ON_DARK = {0xFFE066, 0x7DD3FC, 0xFFA0B4, 0x96E696, 0xFFB464, 0xCDB4FF, 0x78E6D7, 0xE6E6E6};
    private static final int[] ON_LIGHT = {0x7A5A00, 0x005F9E, 0xB0143C, 0x1B6E2A, 0xA34A00, 0x6A35B5, 0x00695F, 0x444444};

    private final int color;
    private final int clear;
    private final boolean light;

    public Band(int color, int clear) {
        this.color = color < 0 || color >= COLORS.length ? 0 : color;
        this.clear = Math.max(0, Math.min(100, clear));
        light = this.color == COLORS.length - 1;
    }

    /** 帯の色。@param window 画面に重ねる窓そのものの濃さ（スマホは0.8）。合わせて、選んだ割合になるようにする */
    public int fill(float window) {
        int alpha = Math.round(255 * Math.min(1f, (100 - clear) / 100f / window));
        return alpha << 24 | COLORS[color];
    }

    public int text() { return opaque(light ? 0x111111 : 0xFFFFFF); }
    public int name() { return opaque(light ? 0x8A4B00 : 0xFFC94A); }
    public int music() { return opaque(light ? 0x005A8C : 0x8CD2FF); }
    public int trend() { return opaque(light ? 0x444444 : 0xCCCCCC); }
    public int speaker(int n) { return n < 0 ? text() : opaque((light ? ON_LIGHT : ON_DARK)[n % ON_DARK.length]); }

    /** 選ぶ画面に出す、それぞれの色。 */
    public static int[] fills() {
        int[] c = new int[COLORS.length];
        for (int i = 0; i < c.length; i++) c[i] = opaque(COLORS[i]);
        return c;
    }

    /** 文字の縁取り。帯が薄い時も、明るい場面と暗い場面の両方で読めるようにする。 */
    public int edge() { return opaque(light ? 0xFFFFFF : 0x000000); }

    public String label() {
        return NAMES[color] + "・透過" + clear + "%" + (clear == 0 ? "（透けない）" : clear == 100 ? "（帯なし）" : "");
    }

    private static int opaque(int rgb) {
        return 0xFF000000 | rgb;
    }
}
