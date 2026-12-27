package jp.otojimaku.app;

import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.List;

import jp.otojimaku.core.Caption;
import jp.otojimaku.core.SoundTracker;

/** 他のアプリの上に重ねる字幕。公式字幕（画面下）とぶつからないよう上側に出す。 */
final class Overlay {
    private static final int NAME = Color.rgb(255, 201, 74);
    private static final int MUSIC = Color.rgb(140, 210, 255);
    private static final float[] SCALE = {0.9f, 1f, 1.15f};

    private final Context context;
    private final WindowManager wm;
    private final LinearLayout box;
    private final TextView[] lines = new TextView[SoundTracker.MAX_LINES];
    private boolean attached;

    Overlay(Context context, Settings s) {
        this.context = context;
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        box = new LinearLayout(context);
        box.setOrientation(LinearLayout.VERTICAL);
        int side = s.place() == 0 ? Gravity.START : s.place() == 1 ? Gravity.END : Gravity.CENTER_HORIZONTAL;
        box.setGravity(side);
        for (int i = 0; i < lines.length; i++) {
            TextView t = new TextView(context);
            t.setTextColor(Color.WHITE);
            t.setTypeface(Typeface.DEFAULT_BOLD);
            t.setSingleLine(true);
            t.setTextSize(TypedValue.COMPLEX_UNIT_SP, Settings.SIZE_SP[s.size()]);
            t.setPadding(dp(14), dp(5), dp(14), dp(6));
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(Color.argb(190, 0, 0, 0));
            bg.setCornerRadius(dp(8));
            t.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(6);
            box.addView(t, lp);
            t.setVisibility(View.GONE);
            lines[i] = t;
        }
        // 枠の大きさは固定する。中身に合わせると、字幕が0行の時に前の字幕が画面に残ることがある。
        int width = Math.round(context.getResources().getDisplayMetrics().widthPixels * 0.7f);
        int height = Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP,
                Settings.SIZE_SP[s.size()] * 1.9f, context.getResources().getDisplayMetrics())
                + dp(17)) * lines.length;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(width, height,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | side;
        p.x = side == Gravity.CENTER_HORIZONTAL ? 0 : dp(40); // TVの端で切れないように余白を取る
        p.y = dp(28);
        wm.addView(box, p);
        attached = true;
    }

    void show(List<Caption> captions) {
        for (int i = 0; i < lines.length; i++) {
            if (i >= captions.size()) {
                lines[i].setVisibility(View.GONE);
                continue;
            }
            Caption c = captions.get(i);
            SpannableStringBuilder sb = new SpannableStringBuilder();
            add(sb, c.entry.name + "  ", new ForegroundColorSpan(c.entry.isMusic() ? MUSIC : NAME), 0.72f);
            add(sb, c.word(), null, SCALE[c.level]);
            if (!c.trendText().isEmpty()) add(sb, "  " + c.trendText(), new ForegroundColorSpan(Color.LTGRAY), 0.6f);
            if (!sb.toString().contentEquals(lines[i].getText())) lines[i].setText(sb);
            lines[i].setVisibility(View.VISIBLE);
        }
    }

    void message(String text) {
        lines[0].setText(text);
        lines[0].setVisibility(View.VISIBLE);
        for (int i = 1; i < lines.length; i++) lines[i].setVisibility(View.GONE);
    }

    void remove() {
        if (attached) wm.removeView(box);
        attached = false;
    }

    private static void add(SpannableStringBuilder sb, String s, Object color, float scale) {
        int from = sb.length();
        sb.append(s);
        sb.setSpan(new RelativeSizeSpan(scale), from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        if (color != null) sb.setSpan(color, from, sb.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
