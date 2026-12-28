package jp.otojimaku.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundTracker;
import jp.otojimaku.core.SpeechLine;
import jp.otojimaku.core.SpeechScreen;

/**
 * 他のアプリの上に重ねる字幕。効果音は画面の上側、セリフは下側に出す。
 * 枠の大きさは固定する（中身に合わせると、字幕が0行の時に前の字幕が画面に残ることがある）。
 */
final class Overlay {
    private static final int NAME = Color.rgb(255, 201, 74);
    private static final int MUSIC = Color.rgb(140, 210, 255);
    private static final float[] SCALE = {0.9f, 1f, 1.15f};
    /** 話者の色。色だけに頼らないように、A・B…の文字も付ける。 */
    private static final int[] SPEAKERS = {
            Color.rgb(255, 224, 102), Color.rgb(125, 211, 252), Color.rgb(255, 160, 180), Color.rgb(150, 230, 150),
            Color.rgb(255, 180, 100), Color.rgb(205, 180, 255), Color.rgb(120, 230, 215), Color.rgb(230, 230, 230)};

    private final Context context;
    private final WindowManager wm;
    private final DisplayMetrics metrics;
    private final LinearLayout top;
    private final LinearLayout bottom;
    private final TextView[] sounds = new TextView[SoundTracker.MAX_LINES];
    private final TextView[] speech = new TextView[SpeechScreen.MAX_LINES];

    Overlay(Context context, Settings s) {
        this.context = context;
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        metrics = context.getResources().getDisplayMetrics();
        int sp = Settings.SIZE_SP[s.size()];
        int side = s.place() == 0 ? Gravity.START : s.place() == 1 ? Gravity.END : Gravity.CENTER_HORIZONTAL;

        top = column(side);
        for (int i = 0; i < sounds.length; i++) sounds[i] = line(top, sp, 1);
        bottom = column(Gravity.CENTER_HORIZONTAL | Gravity.BOTTOM);
        for (int i = 0; i < speech.length; i++) speech[i] = line(bottom, sp, 2);

        wm.addView(bottom, params(0.9f, height(sp, 1.45f, 2) * speech.length, Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL, 0));
        wm.addView(top, params(0.7f, height(sp, 1.9f, 1) * sounds.length, Gravity.TOP | side,
                side == Gravity.CENTER_HORIZONTAL ? 0 : dp(40))); // TVの端で切れないように余白を取る
    }

    void showSounds(List<Caption> captions) {
        for (int i = 0; i < sounds.length; i++) {
            if (i >= captions.size()) {
                set(sounds[i], null);
                continue;
            }
            Caption c = captions.get(i);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            add(sb, c.entry.name + "  ", c.entry.isMusic() ? MUSIC : NAME, 0.72f);
            add(sb, c.word(), Color.WHITE, SCALE[c.level]);
            if (!c.trendText().isEmpty()) add(sb, "  " + c.trendText(), Color.LTGRAY, 0.6f);
            set(sounds[i], sb);
        }
    }

    void showSpeech(List<SpeechLine> lines) {
        for (int i = 0; i < speech.length; i++) {
            if (i >= lines.size()) {
                set(speech[i], null);
                continue;
            }
            SpeechLine l = lines.get(i);
            int color = l.speaker < 0 ? Color.WHITE : SPEAKERS[l.speaker];
            SpannableStringBuilder sb = new SpannableStringBuilder();
            if (l.speaker >= 0) add(sb, "話者" + l.speakerName() + "  ", color, 0.62f);
            add(sb, l.text + (l.fin ? "" : "…"), color, 1f);
            set(speech[i], sb);
        }
    }

    void message(String text) {
        SpannableStringBuilder sb = new SpannableStringBuilder();
        add(sb, text, Color.WHITE, 0.72f);
        set(sounds[0], sb);
        for (int i = 1; i < sounds.length; i++) set(sounds[i], null);
    }

    void remove() {
        wm.removeView(top);
        wm.removeView(bottom);
    }

    private static void set(TextView t, CharSequence text) {
        if (text == null) {
            t.setVisibility(View.GONE);
            return;
        }
        if (!TextUtils.equals(text, t.getText())) t.setText(text);
        t.setVisibility(View.VISIBLE);
    }

    private LinearLayout column(int gravity) {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(gravity);
        return l;
    }

    private TextView line(LinearLayout parent, int sp, int maxLines) {
        TextView t = new TextView(context);
        t.setTextColor(Color.WHITE);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setPadding(dp(14), dp(4), dp(14), dp(5));
        if (maxLines == 1) {
            t.setSingleLine(true);
        } else {
            t.setMaxLines(maxLines);
            t.setEllipsize(TextUtils.TruncateAt.START);
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.argb(190, 0, 0, 0));
        bg.setCornerRadius(dp(8));
        t.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(6);
        parent.addView(t, lp);
        t.setVisibility(View.GONE);
        return t;
    }

    private int height(int sp, float lineHeight, int lines) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, sp * lineHeight, metrics) * lines) + dp(17);
    }

    private WindowManager.LayoutParams params(float widthRatio, int height, int gravity, int x) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                Math.round(metrics.widthPixels * widthRatio), height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = gravity;
        p.x = x;
        p.y = dp(28);
        if (context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)) {
            p.alpha = 0.8f; // これより濃いと、Android 12以降のスマホで下のアプリのタッチ操作が無効になる
        }
        return p;
    }

    private static void add(SpannableStringBuilder sb, String s, int color, float scale) {
        int from = sb.length();
        sb.append(s);
        sb.setSpan(new RelativeSizeSpan(scale), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        sb.setSpan(new ForegroundColorSpan(color), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private int dp(int v) {
        return Math.round(v * metrics.density);
    }
}
