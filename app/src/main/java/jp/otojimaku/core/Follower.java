package jp.otojimaku.core;

import java.util.Arrays;

/**
 * 今流れている音を、準備の時に覚えた音の動きと照らし合わせ、作品のどこを見ているかを求める。
 * 覚えるのは4つの高さごとの音量（0.05秒ごと）だけで、元の音には戻せない。一時停止・巻き戻し・飛ばしても、数秒で見つけ直す。
 */
public final class Follower {
    public static final int STEP = 800;              // 0.05秒
    private static final int RATE = 16000;
    private static final int BANDS = 4;
    private static final int FFT = 1024;
    private static final int[] EDGE = {100, 400, 1000, 2500, 6000};
    private static final float FLOOR = (float) Math.log(1e-7);
    private static final int KEEP = 240;             // 直近12秒
    private static final int COARSE = 4;             // 全体から探す時は、0.2秒ごとに粗く見る

    /** 音から、4つの高さの音量の動きを取り出す。 */
    public static final class Trace {
        private float[] values = new float[BANDS * 1200];
        private int frames;
        private final float[] block = new float[STEP];
        private int filled;

        public void add(float[] audio) {
            for (float v : audio) {
                block[filled++] = v;
                if (filled < STEP) continue;
                filled = 0;
                if ((frames + 1) * BANDS > values.length) values = Arrays.copyOf(values, values.length * 2);
                bands(block, values, frames++ * BANDS);
            }
        }

        private void push(Trace from, int frame) {
            if ((frames + 1) * BANDS > values.length) values = Arrays.copyOf(values, values.length * 2);
            System.arraycopy(from.values, frame * BANDS, values, frames++ * BANDS, BANDS);
        }

        public float seconds() {
            return frames * (float) STEP / RATE;
        }

        void write(java.io.DataOutputStream o, int skip, int fine) throws java.io.IOException {
            o.writeInt(frames);
            for (int i = skip * BANDS; i < frames * BANDS; i++) o.writeShort(Math.round(values[i] * fine));
        }

        static Trace read(java.io.DataInputStream in, int skip, int fine) throws java.io.IOException {
            Trace t = new Trace();
            t.frames = in.readInt();
            if (t.frames < 0 || t.frames > 20 * 3600 * 12) throw new java.io.IOException("長さが正しくありません");
            t.values = new float[Math.max(1, t.frames) * BANDS];
            for (int i = skip * BANDS; i < t.frames * BANDS; i++) t.values[i] = in.readShort() / (float) fine;
            return t;
        }
    }

    private final float[] whole;
    private final int skip;
    private final int length;
    private final float[] coarse;
    private final Trace fresh = new Trace();
    private final Trace live = new Trace();
    private int used;                 // liveのうち、使い終わった数
    private double place = Double.NaN; // liveの最後のこまが、作品のどのこまに当たるか
    private int quiet;                // 完全な無音（一時停止など）が続いているこまの数
    private int lost;
    private int since;                // 見失ってから届いたこまの数
    private float sure;

    public Follower(Trace whole) {
        this(whole, 0);
    }

    /** @param skip 使わない、始めの部分のこまの数 */
    public Follower(Trace whole, int skip) {
        this.skip = Math.min(skip, whole.frames);
        this.whole = Arrays.copyOfRange(whole.values, this.skip * BANDS, whole.frames * BANDS);
        length = whole.frames - this.skip;
        coarse = shrink(this.whole, length);
    }

    /** 見つかっているか。 */
    public boolean found() {
        return !Double.isNaN(place);
    }

    /** 今届いた音の、作品での時刻（秒）。見つかっていなければ NaN。 */
    public double seconds() {
        return (place + 1 + skip) * STEP / RATE;
    }

    /** 完全な無音が続いているか（一時停止の時は、時計も止める）。 */
    public boolean paused() {
        return quiet >= 3;
    }

    public float score() {
        return sure;
    }

    /** 動画アプリが教えてくれた、おおよその時刻。見失った時の手がかりにする。 */
    public void hint(double seconds) {
        hint(seconds, true);
    }

    /** @param moved 別の場面へ飛んだ時はtrue。falseなら、それまでに聞いた音も手がかりに使う */
    public void hint(double seconds, boolean moved) {
        if (Double.isNaN(seconds) || found() && Math.abs(seconds - seconds()) < 3) return;
        place = seconds * RATE / STEP - 1 - skip;
        lost = 2; // 音で確かめられなければ、すぐ全体から探し直す
        sure = 0; // 前の場所で確かめた値を、新しい場所の確かさと取り違えない
        if (moved) since = 0;
    }

    /** 場所の見当を捨てて、最近の数秒の音だけで、全体から探し直す。 */
    public void restart() {
        place = Double.NaN;
        sure = 0;
        since = Math.min(since, 80);
    }

    /** 新しく届いた、等速の音。 */
    public void add(float[] audio) {
        add(audio, false);
    }

    /** @param playing 再生中だと分かっている時はtrue。無音でも、止まったとはみなさない */
    public void add(float[] audio, boolean playing) {
        fresh.add(audio);
        for (int f = 0; f < fresh.frames; f++) {
            boolean silent = !playing && silent(fresh.values, f);
            // 作品そのものが無音の場面なら、止まったとはみなさない
            int next = found() ? (int) Math.round(place + 1) : length;
            if (silent && next < length && (next < 0 || silent(whole, next))) silent = false;
            quiet = silent ? quiet + 1 : 0;
            if (found()) {
                if (quiet == 3) { // 止まったと分かったら、その前の無音も数えない
                    live.frames = Math.max(0, live.frames - 2);
                    since = Math.max(0, since - 2);
                    place -= 2;
                }
                if (quiet >= 3) continue;
            } else if (quiet > 60) { // 探している間の短い無音は、作品の中の静けさかもしれないので残す
                since = 0;
                continue;
            }
            live.push(fresh, f);
            since++;
            if (found()) place++;
            if (++used % 10 == 0) check();
        }
        fresh.frames = 0;
        if (live.frames > KEEP * 2) { // 古い分は忘れる
            int drop = live.frames - KEEP;
            System.arraycopy(live.values, drop * BANDS, live.values, 0, KEEP * BANDS);
            live.frames = KEEP;
        }
    }

    private static boolean silent(float[] x, int frame) {
        for (int b = 0; b < BANDS; b++) if (x[frame * BANDS + b] > FLOOR + 1e-3f) return false;
        return true;
    }

    private void check() {
        int n = Math.min(120, Math.min(live.frames, since));
        if (found()) {
            if (n < 40) return;
            double[] near = search(n, (int) Math.round(place) - 30, (int) Math.round(place) + 30);
            sure = (float) near[1];
            if (near[1] >= 0.6) {
                // 小さな揺れは少しずつ、大きなずれはすぐに直す
                double gap = near[0] - place;
                place += Math.abs(gap) > 2 ? gap : gap * 0.3;
                lost = 0;
                return;
            }
            if (near[1] < 0 || ++lost < 4) return; // 静かで比べられない時は、時計のまま進める
            place = Double.NaN;
            since = Math.min(since, 60); // 飛ばした後の音だけで探す
            n = Math.min(n, since);
        }
        if (n < 60) return;
        double[] all = everywhere(n);
        // 似た場面が2つある時は、もう少し聞いてから決める
        if (all[1] >= (n >= 100 ? 0.78 : 0.85) && all[1] - all[2] >= 0.08) {
            place = all[0];
            sure = (float) all[1];
            lost = 0;
        }
    }

    /** @return {終わりのこま, 似ている度合い（比べられなければ-1）} */
    private double[] search(int n, int from, int to) {
        float[] q = Arrays.copyOfRange(live.values, (live.frames - n) * BANDS, live.frames * BANDS);
        int lo = Math.max(n - 1, from), hi = Math.min(length - 1, to), best = -1;
        if (lo > hi) return new double[] {0, 0};
        double[] s = new double[hi - lo + 1];
        double power = centre(q, n);
        if (power < 0.15 * n * BANDS) return new double[] {0, -1};
        for (int e = lo; e <= hi; e++) {
            s[e - lo] = alike(q, power, n, whole, e - n + 1);
            if (best < 0 || s[e - lo] > s[best]) best = e - lo;
        }
        double at = best;
        if (best > 0 && best < s.length - 1) { // こまの間の、いちばん合う所
            double a = s[best - 1], b = s[best], c = s[best + 1], d = a - 2 * b + c;
            if (d < -1e-9) at += 0.5 * (a - c) / d;
        }
        return new double[] {lo + at, s[best]};
    }

    /** 作品全体から探す。@return {終わりのこま, 似ている度合い, 2番目に似た場所の度合い} */
    private double[] everywhere(int n) {
        n -= n % COARSE;
        float[] q = shrink(Arrays.copyOfRange(live.values, (live.frames - n) * BANDS, live.frames * BANDS), n);
        int m = n / COARSE, total = length / COARSE;
        double power = centre(q, m);
        if (power < 0.15 * m * BANDS || total <= m) return new double[] {0, 0, 0};
        double[] s = new double[total - m + 1];
        int best = 0;
        for (int e = 0; e < s.length; e++) {
            s[e] = alike(q, power, m, coarse, e);
            if (s[e] > s[best]) best = e;
        }
        double second = 0;
        for (int e = 0; e < s.length; e++) if (Math.abs(e - best) > 10) second = Math.max(second, s[e]);
        double[] fine = search(n, (best + m) * COARSE - 1 - 8, (best + m) * COARSE - 1 + 8);
        return new double[] {fine[0], fine[1], second};
    }

    /** それぞれの高さの平均を引く。@return ばらつきの合計 */
    private static double centre(float[] q, int n) {
        double power = 0;
        for (int b = 0; b < BANDS; b++) {
            float mean = 0;
            for (int i = 0; i < n; i++) mean += q[i * BANDS + b];
            mean /= n;
            for (int i = 0; i < n; i++) {
                q[i * BANDS + b] -= mean;
                power += q[i * BANDS + b] * q[i * BANDS + b];
            }
        }
        return power;
    }

    private static double alike(float[] q, double power, int n, float[] x, int from) {
        double c = 0, v = 0;
        for (int b = 0; b < BANDS; b++) {
            double sum = 0, sq = 0;
            for (int i = 0, k = from * BANDS + b, j = b; i < n; i++, k += BANDS, j += BANDS) {
                c += q[j] * x[k];
                sum += x[k];
                sq += x[k] * x[k];
            }
            v += sq - sum * sum / n;
        }
        return v <= 1e-6 ? 0 : c / Math.sqrt(power * v);
    }

    private static float[] shrink(float[] x, int n) {
        float[] out = new float[n / COARSE * BANDS];
        for (int i = 0; i < n / COARSE * COARSE; i++) {
            for (int b = 0; b < BANDS; b++) out[i / COARSE * BANDS + b] += x[i * BANDS + b] / COARSE;
        }
        return out;
    }

    private static void bands(float[] x, float[] out, int at) {
        float[] re = new float[FFT], im = new float[FFT];
        for (int i = 0; i < x.length; i++) re[i] = x[i] * (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / x.length));
        for (int i = 1, j = 0; i < FFT; i++) {
            int bit = FFT >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                float t = re[i];
                re[i] = re[j];
                re[j] = t;
            }
        }
        for (int size = 2; size <= FFT; size *= 2) {
            double a = -2 * Math.PI / size;
            for (int k = 0; k < size / 2; k++) {
                float c = (float) Math.cos(a * k), s = (float) Math.sin(a * k);
                for (int i = k; i < FFT; i += size) {
                    int j = i + size / 2;
                    float tr = re[j] * c - im[j] * s, ti = re[j] * s + im[j] * c;
                    re[j] = re[i] - tr;
                    im[j] = im[i] - ti;
                    re[i] += tr;
                    im[i] += ti;
                }
            }
        }
        for (int b = 0; b < BANDS; b++) {
            double e = 0;
            for (int k = EDGE[b] * FFT / RATE; k < EDGE[b + 1] * FFT / RATE; k++) e += re[k] * re[k] + im[k] * im[k];
            out[at + b] = (float) Math.log(Math.exp(FLOOR) + e / (FFT * (double) STEP));
        }
    }
}
