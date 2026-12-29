package jp.otojimaku.app;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

/** 準備の間、早送りの映像を隠す画面（先の話が見えないように）。 */
final class Cover {
    interface Listener {
        void finish();
        void peek();
        void cancel();
    }

    private final Context context;
    private final WindowManager wm;
    private final LinearLayout root;
    private final TextView title;
    private final TextView detail;
    private final ProgressBar bar;

    Cover(Context context, Listener l) {
        this.context = context;
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setGravity(Gravity.CENTER);
        root.setBackgroundColor(Color.rgb(16, 20, 28));
        root.setPadding(dp(32), dp(24), dp(32), dp(24));
        title = text(24, Color.WHITE);
        bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(10));
        lp.setMargins(0, dp(16), 0, dp(16));
        root.addView(bar, lp);
        detail = text(16, Color.LTGRAY);
        Button first = button("ここまでで見る", v -> l.finish());
        button("動画の画面を20秒見せる（再生速度を変える時）", v -> l.peek());
        button("やめる", v -> l.cancel());

        boolean tv = context.getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                        // TVはリモコンでボタンを選べるように、操作を受け取る
                        | (tv ? 0 : WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE), PixelFormat.OPAQUE);
        wm.addView(root, p);
        first.requestFocus();
    }

    void show(String heading, String note, float part) {
        if (!TextUtils.equals(heading, title.getText())) title.setText(heading);
        if (!TextUtils.equals(note, detail.getText())) detail.setText(note);
        bar.setVisibility(part < 0 ? View.INVISIBLE : View.VISIBLE);
        bar.setProgress(Math.round(part * 1000));
    }

    void remove() {
        wm.removeView(root);
    }

    private TextView text(int sp, int color) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(t);
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(context);
        b.setText(s);
        b.setTextSize(17);
        b.setAllCaps(false);
        face(b, false);
        b.setOnFocusChangeListener((v, on) -> face(b, on));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        root.addView(b, lp);
        return b;
    }

    private void face(Button b, boolean on) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(on ? Color.rgb(255, 201, 74) : Color.rgb(42, 50, 66));
        d.setCornerRadius(dp(8));
        b.setBackground(d);
        b.setTextColor(on ? Color.rgb(16, 20, 28) : Color.WHITE);
        b.setPadding(dp(20), dp(8), dp(20), dp(8));
    }

    private int dp(int v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
