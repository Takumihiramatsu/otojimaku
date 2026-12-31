package jp.otojimaku.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.ApplicationInfo;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.function.IntConsumer;
import java.util.function.IntSupplier;

/** 画面の部品。 */
final class Ui {
    static final int GROUND = 0xFF10141C;
    static final int CARD = 0xFF1D2536;
    static final int LINE = 0xFF3A4660;
    static final int AMBER = 0xFFFFC94A;
    static final int DARK = 0xFF10141C;
    static final int SUB = 0xFFB9C3D6;
    static final int GOOD = 0xFF8FE3AE;

    final Activity a;

    Ui(Activity a) {
        this.a = a;
    }

    /** 試験用の版だけ：重ねたボタンの場所を、試験の道具に知らせる。 */
    static void tell(View v, String name) {
        if ((v.getContext().getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0) return;
        v.addOnLayoutChangeListener((w, a, b, c, d, e, f, g, h) -> w.post(() -> {
            if (!w.isAttachedToWindow()) return;
            int[] at = new int[2];
            w.getLocationOnScreen(at);
            Log.i("OtojimakuUi", (at[0] + w.getWidth() / 2) + " " + (at[1] + w.getHeight() / 2) + " " + name);
        }));
    }

    int dp(float v) {
        return Math.round(v * a.getResources().getDisplayMetrics().density);
    }

    LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    TextView text(ViewGroup parent, CharSequence s, float sp, int color, boolean bold) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        if (parent != null) parent.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    TextView head(ViewGroup parent, String s) {
        TextView t = text(parent, s, 13.5f, SUB, true);
        t.setPadding(dp(4), dp(18), 0, dp(6));
        if (android.os.Build.VERSION.SDK_INT >= 28) t.setAccessibilityHeading(true);
        return t;
    }

    static GradientDrawable shape(int fill, int edge, int width, float radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(fill);
        g.setCornerRadius(radius);
        if (width > 0) g.setStroke(width, edge);
        return g;
    }

    private Drawable touch(Drawable d) {
        return new RippleDrawable(ColorStateList.valueOf(0x40FFFFFF), d, null);
    }

    /** 押せる項目。1行目に名前、2行目に短い説明、右に今の設定。 */
    final class Row extends LinearLayout {
        final TextView title;
        final TextView sub;
        final TextView value;
        private final boolean main;

        private Row(String name, boolean main) {
            super(a);
            this.main = main;
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(dp(16), dp(10), dp(14), dp(10));
            setMinimumHeight(dp(58));
            setFocusable(true);
            setClickable(true);
            LinearLayout words = column();
            title = text(words, name, 17, Color.WHITE, true);
            sub = text(words, "", 13.5f, SUB, false);
            sub.setVisibility(GONE);
            addView(words, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
            value = new TextView(a);
            value.setTextSize(14.5f);
            value.setGravity(Gravity.END);
            value.setPadding(dp(10), 0, 0, 0);
            value.setMaxWidth(dp(150));
            addView(value);
            setOnFocusChangeListener((v, on) -> paint(on));
            paint(false);
        }

        private void paint(boolean on) {
            boolean lit = on || main;
            setBackground(touch(shape(lit ? AMBER : CARD, main ? AMBER : LINE, dp(main ? 2 : 1), dp(12))));
            title.setTextColor(lit ? DARK : Color.WHITE);
            sub.setTextColor(lit ? 0xFF3B3310 : SUB);
            value.setTextColor(lit ? DARK : AMBER);
        }

        Row sub(CharSequence s) {
            if (!android.text.TextUtils.equals(s, sub.getText())) sub.setText(s);
            sub.setVisibility(s.length() == 0 ? GONE : VISIBLE);
            return this;
        }

        Row value(CharSequence s) {
            if (!android.text.TextUtils.equals(s, value.getText())) value.setText(s);
            return this;
        }
    }

    Row row(ViewGroup parent, String name, boolean main, Runnable action) {
        Row r = new Row(name, main);
        r.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(8);
        parent.addView(r, lp);
        return r;
    }

    /** 横に並んだ選択肢。押すとすぐに変わる。 */
    void chips(ViewGroup parent, String name, String[] names, int[] fills, IntSupplier now, IntConsumer pick) {
        head(parent, name);
        LinearLayout row = null;
        TextView[] all = new TextView[names.length];
        int line = names.length > 4 ? 3 : names.length;
        Runnable show = () -> {
            for (int i = 0; i < all.length; i++) face(all[i], i == now.getAsInt(), fills == null ? 0 : fills[i]);
        };
        for (int i = 0; i < names.length; i++) {
            if (i % line == 0) parent.addView(row = new LinearLayout(a));
            int n = i;
            all[i] = chip(row, names[i], 1, () -> {
                pick.accept(n);
                show.run();
            }, show);
        }
        show.run();
    }

    /** 数を増減する。 */
    void stepper(ViewGroup parent, String name, String less, String more, java.util.function.Supplier<String> now, IntConsumer move) {
        head(parent, name);
        LinearLayout row = new LinearLayout(a);
        row.setGravity(Gravity.CENTER_VERTICAL);
        parent.addView(row);
        TextView value = new TextView(a);
        Runnable[] show = new Runnable[1];
        TextView l = chip(row, less, 1, () -> {
            move.accept(-1);
            value.setText(now.get());
        }, () -> show[0].run());
        value.setText(now.get());
        value.setTextSize(16);
        value.setTypeface(Typeface.DEFAULT_BOLD);
        value.setTextColor(Color.WHITE);
        value.setGravity(Gravity.CENTER);
        row.addView(value, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f));
        TextView m = chip(row, more, 1, () -> {
            move.accept(1);
            value.setText(now.get());
        }, () -> show[0].run());
        show[0] = () -> {
            face(l, false, 0);
            face(m, false, 0);
        };
        show[0].run();
    }

    TextView chip(LinearLayout row, String s, float weight, Runnable action, Runnable show) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(15);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(46));
        t.setPadding(dp(4), dp(4), dp(4), dp(4));
        t.setFocusable(true);
        t.setClickable(true);
        t.setOnClickListener(v -> action.run());
        t.setOnFocusChangeListener((v, on) -> show.run());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight);
        lp.setMargins(dp(3), dp(3), dp(3), dp(3));
        row.addView(t, lp);
        return t;
    }

    /** @param fill 色を選ぶ時の、その色。0ならふつうの色 */
    private void face(TextView t, boolean chosen, int fill) {
        int back = fill != 0 ? fill : chosen ? 0xFF4A3C12 : CARD;
        t.setBackground(touch(shape(back, chosen ? AMBER : LINE, dp(chosen ? 2 : 1), dp(10))));
        t.setTextColor(fill == Color.WHITE ? DARK : chosen && fill == 0 ? AMBER : Color.WHITE);
        t.setSelected(chosen);
        String s = t.getText().toString().replace("✓ ", "");
        t.setText(chosen ? "✓ " + s : s);
    }

    void dialog(String title, String message) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message).setPositiveButton("閉じる", null).show();
    }
}
