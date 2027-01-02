package jp.otojimaku.core;

/**
 * 字幕づくりの途中で動画が止まった時に、中断とみなすか、どこから続けるかを決める。
 * 0.1秒ごとに、動画アプリの様子を渡して使う。
 */
public final class Interruption {
    public enum Step {
        /** この音を使う */
        RUN,
        /** 少しの間だけ止まっている。または、続きの場所まで進むのを待っている */
        WAIT,
        /** 中断している */
        REST,
        /** 続きの場所（place）へ、動画を移してほしい */
        SEEK,
        /** 別の作品が流れている */
        OTHER
    }

    private static final int SOON = 10;       // 止まって1秒で、中断とみなす
    private static final int LOADING = 150;   // 読み込み待ちなら15秒
    private static final int SILENT = 50;     // 再生の状態が分からないアプリは、5秒の無音
    private static final int TAIL = 4;        // 止まった直後に届く、残りの音
    private static final double NEAR = 3;     // 続きの場所とみなす幅（秒）
    private static final double JUMP = 5;     // 再生中に、これだけ飛んだら戻す

    private int sounds;            // 音が入っていた回数と、その時に「再生中」と申告していた回数
    private int told;
    private int idle;
    private int strange;
    private int patience;
    private volatile boolean resting;
    private boolean joining;       // 続きの場所に着くのを待っている
    private boolean asked;
    private boolean seekable = true;
    private boolean gap;
    private boolean quiet;         // 続きの場所に着いてから、音が出るのを待っている
    private boolean joined;
    private int skip;
    private double reached = Double.NaN;
    private String film = "";
    private double last = Double.NaN; // 位置が進んでいるかを見るため
    private int rises;
    private int still;

    /** 前の話で、申告が正しいと分かっていれば引き継ぐ。次の話の出だしで止まっても、読み込み待ちと見分けられる。 */
    public void trust(boolean before) {
        if (before) sounds = told = 30;
    }

    /** 動画アプリの申告が正しいと分かっているか。正しくないアプリでは、音の有無だけで決める。 */
    public boolean trusted() {
        return told >= 30 && told > sounds * 0.8;
    }

    public boolean resting() {
        return resting;
    }

    public boolean joining() {
        return joining;
    }

    /** 字幕を作り終えた所（秒）。 */
    public double place() {
        return reached;
    }

    /** 今までに使った音と、その時の申告を覚える。中断を見分ける前（準備の始め）にも呼ぶ。 */
    public void learn(boolean sound, boolean playing, double at, String name) {
        if (sound) {
            sounds++;
            if (playing) told++;
        }
        if (!Double.isNaN(at)) reached = at;
        if (!name.isEmpty()) film = name;
    }

    /** 音の受け取りが切れた時。次に音が届いたら、続きの場所を確かめる。 */
    public void cut() {
        resting = true;
        joining = trusted() && !Double.isNaN(reached);
        asked = false;
        seekable = true;
        idle = 0;
    }

    /** 動画を移せないアプリだった時。 */
    public void cannotSeek() {
        patience = 0;
        asked = false;
        seekable = false;
    }

    /** 続きの場所へ戻せず、間が抜けたか。1回だけtrueを返す。 */
    public boolean takeGap() {
        boolean g = gap;
        gap = false;
        return g;
    }

    /** 続きの音が始まったか。1回だけtrueを返す。前の音とのつなぎ目を記録するため。 */
    public boolean takeJoin() {
        boolean j = joined;
        joined = false;
        return j;
    }

    /**
     * @param playing 動画アプリが「再生中」と申告しているか
     * @param loading 読み込み中と申告しているか
     * @param sound   音が入っているか
     * @param active  端末のどこかで音が鳴っているか
     * @param at      動画の位置（秒）。分からなければNaN
     * @param name    作品の名前。分からなければ空文字
     * @param length  作品の長さ（秒）。分からなければ0
     * @param holding 認識が追いつくのを待つために、こちらで止めているか
     * @param aside   利用者が、ほかのアプリを使っているか
     * @param free    利用者が動画を操作しているところか（位置が変わっても戻さない）
     */
    public Step step(boolean playing, boolean loading, boolean sound, boolean active, double at, String name,
                     double length, boolean holding, boolean aside, boolean free) {
        boolean trust = trusted();
        boolean goes = rising(at);
        boolean says = sound && (playing || goes); // 止まったと申告したまま、位置と音が進むアプリもある
        boolean live = trust ? playing || says || sound && !resting && idle < TAIL : sound || active;
        if (!trust && resting && aside) live = says; // 音だけでは、ほかのアプリの音と見分けられない
        if (!live) {
            if (holding) {
                idle = 0;
                return Step.WAIT;
            }
            idle++;
            if (!resting && !joining && Math.abs(at - reached) < NEAR) reached = at; // 止まった所の正しい位置
            if (!resting && idle >= (loading ? LOADING : trust ? SOON : SILENT)) {
                resting = true;
                if (trust && !free && !Double.isNaN(reached)) {
                    joining = true;
                    asked = false;
                    seekable = true;
                }
            }
            return resting ? Step.REST : Step.WAIT;
        }
        resting = false;
        idle = 0;
        if (free) joining = false;
        else if (trust && !joining && Math.abs(at - reached) > JUMP) { // 位置の申告は一瞬だけ乱れることがある
            if (++strange > 5) {
                joining = true;
                asked = false;
            }
        } else {
            strange = 0;
        }
        if (joining) {
            if (other(film, name) || length > 30 && reached > length + 5) return Step.OTHER;
            double ahead = at - reached;
            if (ahead > -0.3 && ahead < NEAR) {
                joining = false;
            } else if (!asked && seekable) {
                asked = true;
                patience = 30;
                return Step.SEEK;
            } else if (patience > 0) {
                patience--;
                return Step.WAIT;
            } else if (ahead < 0) {
                return Step.WAIT;
            } else {
                gap = ahead >= NEAR; // 位置が分からなくなった時は、そのまま続ける
                joining = false;
            }
            strange = 0;
            quiet = true;
            skip = asked ? 2 : 0; // 飛ぶ前の音が、少しだけ残っていることがある
        }
        if (quiet) { // 飛んだ直後の読み込み待ちの無音を、作品の音として覚えない
            if (!Double.isNaN(at)) reached = at;
            if (skip > 0) skip--;
            else if (sound) quiet = false;
            if (quiet) return Step.WAIT;
            joined = true;
        }
        if (strange == 0) learn(sound, playing, at, name);
        return Step.RUN;
    }

    /** 位置が、少しずつ進み続けているか。 */
    private boolean rising(double at) {
        double d = at - last;
        last = at;
        if (d > 0.01 && d < 5) {
            rises++;
            still = 0;
        } else if (Double.isNaN(d) || d >= 5 || d < -0.3 || ++still > 20) {
            rises = 0;
        }
        return rises >= 3;
    }

    /** 「題名/長さ」が別の作品を指すか。どちらかが分からない時は、同じとみなす。 */
    public static boolean other(String a, String b) {
        int i = a.lastIndexOf('/'), j = b.lastIndexOf('/');
        if (i < 0 || j < 0) return false;
        String x = a.substring(0, i), y = b.substring(0, j);
        if (!x.equals(y)) return !x.equals("null") && !y.equals("null");
        try {
            long m = Long.parseLong(a.substring(i + 1)), n = Long.parseLong(b.substring(j + 1));
            return m > 0 && n > 0 && Math.abs(m - n) > 2;
        } catch (NumberFormatException e) {
            return false;
        }
    }
}
