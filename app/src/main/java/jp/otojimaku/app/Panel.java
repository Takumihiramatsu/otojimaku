package jp.otojimaku.app;

import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.List;

/**
 * ほかのアプリの上に出す、字幕づくりの画面。
 * 全面（早送りの映像を隠す黒い画面）と、小さなカード（丸いボタンを押した時の案内）の2通りで使う。
 */
final class Panel {
    /** ボタン1つ。sureが空でなければ、2回目に押した時に行う。 */
    static final class Choice {
        final String name;
        final String sure;
        final Runnable action;

        Choice(String name, String sure, Runnable action) {
            this.name = name;
            this.sure = sure;
            this.action = action;
        }
    }

    private final Context context;
    private final WindowManager wm;
    private final View root;
    private final LinearLayout words;
    private final TextView title;
    private final TextView detail;
    private final ProgressBar bar;
    private final WindowManager.LayoutParams place;

    /** @param whole 全面に出すか @param close カードの外側を押した時 */
    Panel(Context context, boolean whole, String note, List<Choice> choices, Runnable close) {
        this.context = context;
        wm = (WindowManager) context.getSystemService(Context.WINDOW_SERVICE);
        int width = context.getResources().getDisplayMetrics().widthPixels;
        // 動画は横向きで見ることが多い。縦に並べると入りきらないので、左に様子、右にボタンを置く
        boolean wide = whole && width > context.getResources().getDisplayMetrics().heightPixels;
        words = column();
        LinearLayout acts = wide ? column() : words;
        title = text(whole ? 22 : 19, Color.WHITE, true);
        bar = new ProgressBar(context, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(1000);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(10));
        lp.setMargins(0, dp(12), 0, dp(12));
        words.addView(bar, lp);
        detail = text(15, 0xFFD5DCEA, false);
        detail.setPadding(0, dp(6), 0, dp(4));
        if (wide) hint(note);
        for (int i = 0; i < choices.size(); i++) {
            button(acts, choices.get(i), i == 0);
            if (i == 0 && !wide) hint(note);
        }
        LinearLayout ground = new LinearLayout(context);
        ground.setGravity(Gravity.CENTER);
        ground.setBackgroundColor(whole ? Ui.GROUND : 0x99000000);
        int part = wide ? Math.min(dp(400), (width - dp(48)) / 2) : Math.min(dp(440), width - dp(32));
        for (LinearLayout box : wide ? new LinearLayout[]{words, acts} : new LinearLayout[]{words}) {
            ScrollView scroll = new ScrollView(context); // 文字を大きくしている時は、入りきらないことがある
            scroll.addView(box);
            ground.addView(scroll, new LinearLayout.LayoutParams(part, ViewGroup.LayoutParams.WRAP_CONTENT));
            if (whole) continue;
            scroll.setBackground(Ui.shape(Ui.GROUND, Ui.LINE, dp(1), dp(18)));
            box.setClickable(true);
            ground.setOnClickListener(v -> close.run());
        }
        root = ground;
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT, context instanceof PipGuard // 小窓の覆いより手前に出すため
                ? WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY : WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | (whole ? WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS : 0),
                whole ? PixelFormat.OPAQUE : PixelFormat.TRANSLUCENT);
        if (whole && android.os.Build.VERSION.SDK_INT >= 30) p.setFitInsetsTypes(0); // 下の帯が出た時も、縮まずに覆う
        if (whole) p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES; // カメラの穴の横も隠す
        if (whole && wide && PipGuard.now() != null) { // 向きが変わる間、重ねた窓は消えてしまう。ホームへ出ても、横向きのまま覆い続ける
            p.screenOrientation = wm.getDefaultDisplay().getRotation() == android.view.Surface.ROTATION_270
                    ? ActivityInfo.SCREEN_ORIENTATION_REVERSE_LANDSCAPE : ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        }
        place = p;
        wm.addView(root, p);
    }

    void show(String heading, String note, float part) {
        if (!TextUtils.equals(heading, title.getText())) title.setText(heading);
        if (!TextUtils.equals(note, detail.getText())) detail.setText(note);
        bar.setVisibility(part < 0 ? View.GONE : View.VISIBLE);
        bar.setProgress(Math.round(part * 1000));
    }

    /** 画面の向きを、横に保っているか。 */
    boolean fixed() {
        return place.screenOrientation != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;
    }

    void remove() {
        wm.removeView(root);
    }

    private TextView text(float sp, int color, boolean bold) {
        TextView t = new TextView(context);
        t.setTextSize(sp);
        t.setTextColor(color);
        t.setGravity(Gravity.CENTER);
        t.setLineSpacing(0, 1.2f);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        words.addView(t, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        return t;
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(context);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.CENTER_HORIZONTAL);
        l.setPadding(dp(24), dp(16), dp(24), dp(16));
        return l;
    }

    private void hint(String note) {
        if (note.isEmpty()) return;
        TextView t = text(13.5f, Ui.SUB, false);
        t.setText(note);
        t.setPadding(0, dp(6), 0, dp(4));
    }

    private void button(LinearLayout parent, Choice c, boolean main) {
        Button b = new Button(context);
        b.setText(c.name);
        b.setTextSize(main ? 18 : 16);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setBackground(Ui.shape(main ? Ui.AMBER : 0xFF2A3242, 0, 0, dp(10)));
        b.setTextColor(main ? Ui.DARK : Color.WHITE);
        b.setPadding(dp(16), dp(10), dp(16), dp(10));
        b.setMinHeight(dp(50));
        b.setOnClickListener(v -> {
            if (c.sure.isEmpty() || c.sure.contentEquals(b.getText())) c.action.run();
            else b.setText(c.sure);
        });
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        parent.addView(b, lp);
        Ui.tell(b, c.name);
    }

    private int dp(float v) {
        return Math.round(v * context.getResources().getDisplayMetrics().density);
    }
}
