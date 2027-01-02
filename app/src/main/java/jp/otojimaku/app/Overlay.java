package jp.otojimaku.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.os.Build;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextPaint;
import android.text.style.CharacterStyle;
import android.text.style.RelativeSizeSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

import jp.otojimaku.core.Band;
import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundPicker;
import jp.otojimaku.core.SpeechLine;
import jp.otojimaku.core.SpeechScreen;

/**
 * 他のアプリの上に重ねる字幕。効果音は画面の上側、セリフは下側に出す。
 * 枠の大きさは固定する（中身に合わせると、字幕が0行の時に前の字幕が画面に残ることがある）。
 * 窓は1枚だけにする。2枚が重なった所は、Android 12以降、下の動画アプリにタッチが届かない
 * （スマホを横にすると、上の効果音と下のセリフの枠が画面の中央で重なり、再生ボタンが効かなくなっていた）。
 */
final class Overlay {
    private static final float[] SCALE = {0.9f, 1f, 1.15f};
    private final Context context;
    private final WindowManager wm;
    private final DisplayMetrics metrics;
    private final FrameLayout root;
    private final WindowManager.LayoutParams place;
    private final LinearLayout top;
    private final LinearLayout bottom;
    private final Line state;
    private final Line[] sounds = new Line[SoundPicker.MAX_LINES];
    private final Line[] speech = new Line[SpeechScreen.MAX_BURST];
    private final Settings settings;
    private final SharedPreferences.OnSharedPreferenceChangeListener changed;
    private Band band;
    private String lastState = "";
    private boolean quiet;
    private List<Caption> lastSounds = new ArrayList<>();
    private List<SpeechLine> lastSpeech = new ArrayList<>();

    /** @param front 前に出ているアプリが、全画面かどうかを知らせる */
    Overlay(Context context, Settings s, Consumer<Boolean> front) {
        this.context = context;
        settings = s;
        band = s.band();
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        metrics = context.getResources().getDisplayMetrics();
        int sp = Settings.SIZE_SP[s.size()];
        int side = s.place() == 0 ? Gravity.START : s.place() == 1 ? Gravity.END : Gravity.CENTER_HORIZONTAL;

        top = column(side);
        state = line(top, Math.round(sp * 0.7f), 3);
        for (int i = 0; i < sounds.length; i++) sounds[i] = line(top, sp, 1);
        bottom = column(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        for (int i = 0; i < speech.length; i++) speech[i] = line(bottom, sp, 2);

        root = new FrameLayout(context);
        FrameLayout.LayoutParams a = new FrameLayout.LayoutParams(Math.round(metrics.widthPixels * 0.7f), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP | side);
        a.topMargin = dp(28);
        if (side != Gravity.CENTER_HORIZONTAL) a.leftMargin = a.rightMargin = dp(40);
        root.addView(top, a);
        FrameLayout.LayoutParams b = new FrameLayout.LayoutParams(Math.round(metrics.widthPixels * 0.9f), FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        b.bottomMargin = dp(28);
        root.addView(bottom, b);
        place = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        place.alpha = 0;
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            front.accept(Build.VERSION.SDK_INT >= 30 ? !insets.isVisible(WindowInsets.Type.statusBars()) : insets.getSystemWindowInsetTop() == 0);
            return insets;
        });
        wm.addView(root, place);
        // 帯の色と透過は、字幕を見ながら変えられる
        changed = (p, key) -> {
            if (key == null || !key.startsWith("band")) return;
            band = settings.band();
            state.band(band);
            for (Line l : sounds) l.band(band);
            for (Line l : speech) l.band(band);
            state(lastState);
            showSounds(lastSounds);
            showSpeech(lastSpeech);
        };
        s.watch(changed);
    }

    /** 画面に重ねる窓の濃さ。これより濃いと、Android 12以降で下のアプリのタッチ操作が無効になる。 */
    static final float WINDOW = 0.8f;

    /** 何も出していない間は、窓を完全に透明にする。透明な窓は、Androidも「重なっていない」とみなし、操作をまったく妨げない。 */
    private void fit() {
        boolean any = state.getVisibility() == View.VISIBLE;
        for (Line l : sounds) any |= l.getVisibility() == View.VISIBLE;
        for (Line l : speech) any |= l.getVisibility() == View.VISIBLE;
        float want = any ? WINDOW : 0;
        if (place.alpha == want) return;
        place.alpha = want;
        wm.updateViewLayout(root, place);
    }

    void showSounds(List<Caption> captions) {
        lastSounds = captions;
        for (int i = 0; i < sounds.length; i++) {
            if (i >= captions.size()) {
                set(sounds[i], null);
                continue;
            }
            Caption c = captions.get(i);
            set(sounds[i], sound(band, c.entry.name, c.entry.isMusic(), c.word(), SCALE[c.level], c.trendText()));
        }
        fit();
    }

    void showSpeech(List<SpeechLine> lines) {
        lastSpeech = lines;
        for (int i = 0; i < speech.length; i++) {
            if (i >= lines.size()) {
                set(speech[i], null);
                continue;
            }
            SpeechLine l = lines.get(i);
            set(speech[i], speech(band, l.speaker, l.speaker < 0 ? "" : l.speakerName(), l.text + (l.fin ? "" : "…")));
        }
        fit();
    }

    static CharSequence sound(Band band, String name, boolean music, String word, float scale, String trend) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        add(sb, band, name + "  ", music ? band.music() : band.name(), 0.72f);
        add(sb, band, word, band.text(), scale);
        if (!trend.isEmpty()) add(sb, band, "  " + trend, band.trend(), 0.6f);
        return sb;
    }

    static CharSequence speech(Band band, int speaker, String name, String text) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        int color = band.speaker(speaker);
        if (speaker >= 0) add(sb, band, "話者" + name + "  ", color, 0.62f);
        add(sb, band, text, color, 1f);
        return sb;
    }

    /** 準備中や不具合のお知らせ。空文字なら消す。 */
    void state(String text) {
        lastState = text;
        set(state, text.isEmpty() || quiet ? null : speech(band, -1, "", "おとじまく：" + text));
        fit();
    }

    /** 「おとじまく」の画面を開いている間は、お知らせを重ねない（同じことが画面に書いてある）。 */
    void quiet(boolean on) {
        if (quiet == on) return;
        quiet = on;
        state(lastState);
    }

    /** 出しているのがこのお知らせなら消す。 */
    void clear(String text) {
        if (says(text)) state("");
    }

    boolean says(String text) {
        return lastState.equals(text);
    }

    /** 出ている字幕を引き継ぐ。 */
    void copy(Overlay old) {
        state(old.lastState);
        showSounds(old.lastSounds);
        showSpeech(old.lastSpeech);
    }

    void remove() {
        settings.unwatch(changed);
        wm.removeView(root);
    }

    private static void set(Line t, CharSequence text) {
        if (text == null) {
            t.setVisibility(View.GONE);
            return;
        }
        if (t.fresh || !TextUtils.equals(text, t.getText())) t.setText(text); // 帯の色を変えた後は、文字の色も変える
        t.fresh = false;
        t.setVisibility(View.VISIBLE);
    }

    private LinearLayout column(int gravity) {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(gravity);
        return l;
    }

    private Line line(LinearLayout parent, int sp, int maxLines) {
        Line t = new Line(context, sp, WINDOW);
        t.band(band);
        if (maxLines == 1) {
            t.setSingleLine(true);
        } else {
            t.setMaxLines(maxLines);
            t.setEllipsize(maxLines == 3 ? TextUtils.TruncateAt.END : TextUtils.TruncateAt.START);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        parent.addView(t, lp);
        t.setVisibility(View.GONE);
        return t;
    }

    private static boolean edging;

    /** 文字の色と縁取り。縁の太さは、文字の大きさに合わせる。 */
    private static final class Ink extends CharacterStyle {
        private final int color;
        private final int edge;

        Ink(int color, int edge) {
            this.color = color;
            this.edge = edge;
        }

        @Override
        public void updateDrawState(TextPaint p) {
            p.setStyle(edging ? Paint.Style.STROKE : Paint.Style.FILL);
            p.setStrokeWidth(edging ? p.getTextSize() * 0.13f : 0);
            p.setStrokeJoin(Paint.Join.ROUND);
            p.setColor(edging ? edge : color);
        }
    }

    /** 帯の付いた1行。文字は縁取りして、帯を薄くしても読めるようにする。 */
    static final class Line extends TextView {
        private final GradientDrawable face = new GradientDrawable();
        private final float window;
        private boolean fresh;

        Line(Context c, int sp, float window) {
            super(c);
            this.window = window;
            float d = c.getResources().getDisplayMetrics().density;
            setTypeface(Typeface.DEFAULT_BOLD);
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            setPadding(Math.round(14 * d), Math.round(4 * d), Math.round(14 * d), Math.round(5 * d));
            face.setCornerRadius(8 * d);
            setBackground(face);
        }

        void band(Band b) {
            face.setColor(b.fill(window));
            fresh = true;
            invalidate();
        }

        @Override
        protected void onDraw(Canvas canvas) {
            edging = true; // 先に縁だけを描き、その上に文字を重ねる
            super.onDraw(canvas);
            edging = false;
            super.onDraw(canvas);
        }
    }

    private static void add(SpannableStringBuilder sb, Band band, String s, int color, float scale) {
        int from = sb.length();
        sb.append(s);
        sb.setSpan(new RelativeSizeSpan(scale), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new Ink(color, band.edge()), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private int dp(int v) {
        return Math.round(v * metrics.density);
    }
}
